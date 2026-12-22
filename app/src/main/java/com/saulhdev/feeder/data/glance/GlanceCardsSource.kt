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

package com.saulhdev.feeder.data.glance

import android.content.Context
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.events.EventsRepository
import com.saulhdev.feeder.data.prayer.PrayerTimesRepository
import com.saulhdev.feeder.data.weather.WeatherRepository
import com.saulhdev.feeder.data.weather.WeatherState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** One card in the row: a label, a big value, a line beside it, and an optional badge. */
data class GlanceCard(
    val key: String,
    val label: String,
    val value: String,
    val secondary: String? = null,
    val badge: String? = null,
)

/**
 * The five cards the feed page shows above the stories.
 *
 * Both the page and the side pane draw from this, so the two rows carry the same cards with the
 * same words and the same numbers: the page renders them with Compose, the pane with views, and
 * neither holds its own copy of what a card says or how it is worked out.
 */
class GlanceCardsSource(
    private val context: Context,
    private val weatherRepo: WeatherRepository,
    private val prayerRepo: PrayerTimesRepository,
    private val eventsRepo: EventsRepository,
) {
    suspend fun cards(unreadCount: Int, savedCount: Int): List<GlanceCard> = buildList {
        (weatherRepo.weatherState.value as? WeatherState.Success)?.weather?.let { weather ->
            add(
                GlanceCard(
                    key = "weather",
                    label = weather.cityName,
                    value = "${weather.temperature.roundToInt()}${weather.unit}",
                    secondary = context.getString(
                        R.string.glance_precip_mm,
                        weather.precipitation.roundToInt(),
                    ),
                )
            )
        }
        add(prayerCard())
        add(eventsCard())
        add(
            GlanceCard(
                key = "unread",
                label = context.getString(R.string.glance_unread),
                value = unreadCount.toString(),
                secondary = context.getString(R.string.glance_stories),
            )
        )
        add(
            GlanceCard(
                key = "saved",
                label = context.getString(R.string.glance_saved),
                value = savedCount.toString(),
                secondary = context.getString(R.string.glance_bookmarks),
            )
        )
    }

    private suspend fun prayerCard(): GlanceCard {
        val current = runCatching { prayerRepo.state() }.getOrNull()
        return if (current == null) {
            GlanceCard(
                key = "prayer",
                label = context.getString(R.string.prayer_card_title),
                value = "\u2014",
                secondary = context.getString(R.string.prayer_card_no_place),
            )
        } else {
            GlanceCard(
                key = "prayer",
                badge = context.getString(R.string.prayer_badge_next),
                label = context.getString(current.nextLabelRes),
                value = clock(current.nextAtMillis),
                secondary = current.placeName,
            )
        }
    }

    private suspend fun eventsCard(): GlanceCard {
        val event = runCatching { eventsRepo.nextEvent() }.getOrNull()
        if (event == null) {
            // Holidays need nothing from him; fixtures and school dates do. Say so plainly rather
            // than showing an empty box.
            return GlanceCard(
                key = "events",
                label = context.getString(R.string.events_card_title),
                value = context.getString(R.string.events_card_empty),
                secondary = context.getString(R.string.events_card_empty_hint),
            )
        }
        val days = runCatching { eventsRepo.daysUntil(event.dateMillis) }.getOrDefault(0)
        return GlanceCard(
            key = "events",
            badge = when {
                days <= 0 -> context.getString(R.string.events_today)
                days == 1 -> context.getString(R.string.events_tomorrow)
                else -> context.getString(R.string.events_in_days_short, days)
            },
            label = event.title,
            value = date(event.dateMillis),
            secondary = context.getString(R.string.events_card_title),
        )
    }

    private fun clock(millis: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

    private fun date(millis: Long): String =
        SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(millis))
}
