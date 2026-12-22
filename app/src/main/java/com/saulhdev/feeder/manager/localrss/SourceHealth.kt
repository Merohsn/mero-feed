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

package com.saulhdev.feeder.manager.localrss

import android.content.Context
import com.saulhdev.feeder.data.db.models.Feed
import org.json.JSONObject
import kotlin.time.Clock

/**
 * Remembers which sources failed and why.
 *
 * A feed that cannot be fetched or parsed is skipped so the rest of the sync carries on, but a
 * skipped feed used to leave no trace at all: the app looked like it had synced while one source
 * had been failing for days. This keeps the last failure per source and how many times in a row,
 * in shared preferences so nothing has to migrate, and Report a problem lists them.
 */
object SourceHealth {

    private const val PREFS = "source_health"
    private const val KEY = "failures"

    data class Failure(
        val url: String,
        val title: String,
        val whenMillis: Long,
        val reason: String,
        val count: Int,
    )

    @Synchronized
    fun record(context: Context, feed: Feed, error: Throwable) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = root(prefs.getString(KEY, "{}"))
        val url = feed.url.toString()
        val previous = root.optJSONObject(url)
        val entry =
            JSONObject()
                .put("title", feed.title)
                .put("when", Clock.System.now().toEpochMilliseconds())
                .put("reason", reasonOf(error))
                .put("count", (previous?.optInt("count", 0) ?: 0) + 1)
        root.put(url, entry)
        prefs.edit().putString(KEY, root.toString()).apply()
    }

    @Synchronized
    fun clear(context: Context, url: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = root(prefs.getString(KEY, "{}"))
        if (root.has(url)) {
            root.remove(url)
            prefs.edit().putString(KEY, root.toString()).apply()
        }
    }

    fun failures(context: Context): List<Failure> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = root(prefs.getString(KEY, "{}"))
        val failures = ArrayList<Failure>()
        val keys = root.keys()
        while (keys.hasNext()) {
            val url = keys.next()
            val entry = root.optJSONObject(url) ?: continue
            failures.add(
                Failure(
                    url = url,
                    title = entry.optString("title", url),
                    whenMillis = entry.optLong("when", 0L),
                    reason = entry.optString("reason", ""),
                    count = entry.optInt("count", 1),
                )
            )
        }
        return failures.sortedByDescending { it.whenMillis }
    }

    private fun root(raw: String?): JSONObject =
        runCatching { JSONObject(raw ?: "{}") }.getOrElse { JSONObject() }

    private fun reasonOf(error: Throwable): String {
        val name = error.javaClass.simpleName.ifBlank { "Error" }
        val message = error.message?.takeIf { it.isNotBlank() }
        val text = if (message == null) name else "$name: $message"
        return text.take(200)
    }
}
