/*
 * This file is part of Mero Feed, a fork of Neo Feed.
 * Copyright (c) 2026   Mero Feed contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.saulhdev.feeder.data.events

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Where a date on the events card came from. */
enum class EventKind { HOLIDAY, FIXTURE, SCHOOL }

data class UpcomingEvent(
    val title: String,
    val dateMillis: Long,
    val kind: EventKind,
)

/**
 * The dates that go on the events card.
 *
 * Holidays come from Nager.Date, which is free, needs no key and publishes every country's public
 * holidays, Egypt included, in Arabic and English. It is asked for the next holidays rather than a
 * whole year, so the answer stays right across New Year, and it is cached for a day because the
 * dates do not change within a day.
 *
 * Fixtures and school dates are the other two kinds the card knows about, and both need something
 * only the user can give: which teams or leagues he follows, and his school's calendar. Until he
 * gives one, nothing is shown for them. Nothing is invented to fill the card.
 */
class EventsRepository(private val context: Context) {

    /**
     * The country the holidays are asked for. Egypt, because that is where the app's place is.
     * The device locale is not used: his phone is set to en_GB, which would put British bank
     * holidays on his home screen.
     */
    private val country: String = "EG"

    suspend fun nextEvent(now: Long = System.currentTimeMillis()): UpcomingEvent? =
        withContext(Dispatchers.IO) {
            val holidays = holidays()
            holidays.firstOrNull { it.dateMillis + DAY_MILLIS >= now }
        }

    /** The next few holidays, soonest first. Empty when the service could not be reached. */
    suspend fun holidays(): List<UpcomingEvent> = withContext(Dispatchers.IO) {
        val cached = readCache()
        if (cached != null) return@withContext cached

        val request =
            Request.Builder()
                .url("https://date.nager.at/api/v3/NextPublicHolidays/$country")
                .header("Accept", "application/json")
                .build()

        val parsed =
            runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext emptyList()
                    parse(response.body.string())
                }
            }
                .getOrElse { emptyList() }

        if (parsed.isNotEmpty()) writeCache(parsed)
        parsed
    }

    private fun parse(body: String): List<UpcomingEvent> {
        val array = JSONArray(body)
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val events = ArrayList<UpcomingEvent>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val date = item.optString("date")
            val millis = runCatching { format.parse(date)?.time }.getOrNull() ?: continue
            val local = item.optString("localName").takeIf { it.isNotBlank() }
            val english = item.optString("name").takeIf { it.isNotBlank() }
            val title = local ?: english ?: continue
            events.add(UpcomingEvent(title = title, dateMillis = millis, kind = EventKind.HOLIDAY))
        }
        return events.sortedBy { it.dateMillis }
    }

    private fun readCache(): List<UpcomingEvent>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedAt = prefs.getLong(KEY_SAVED_AT, 0L)
        if (savedAt == 0L) return null
        if (System.currentTimeMillis() - savedAt > CACHE_MILLIS) return null
        val raw = prefs.getString(KEY_EVENTS, null) ?: return null
        return runCatching { parse(raw) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun writeCache(events: List<UpcomingEvent>) {
        val array = JSONArray()
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        events.forEach { event ->
            array.put(
                JSONObject()
                    .put("date", format.format(java.util.Date(event.dateMillis)))
                    .put("localName", event.title)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_EVENTS, array.toString())
            .putLong(KEY_SAVED_AT, System.currentTimeMillis())
            .apply()
    }

    /** Whole days from today to [dateMillis], in local calendar days. */
    fun daysUntil(dateMillis: Long, now: Long = System.currentTimeMillis()): Int {
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val target = Calendar.getInstance().apply { timeInMillis = dateMillis }
        val strip = { c: Calendar ->
            c.set(Calendar.HOUR_OF_DAY, 0)
            c.set(Calendar.MINUTE, 0)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            c.timeInMillis
        }
        val diff = strip(target) - strip(today)
        return (diff / DAY_MILLIS).toInt()
    }

    private companion object {
        const val PREFS = "events_cache"
        const val KEY_EVENTS = "events"
        const val KEY_SAVED_AT = "saved_at"
        const val CACHE_MILLIS = 24L * 60L * 60L * 1000L
        const val DAY_MILLIS = 24L * 60L * 60L * 1000L
        val client: okhttp3.OkHttpClient = okhttp3.OkHttpClient()
    }
}
