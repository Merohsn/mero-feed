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
import com.saulhdev.feeder.data.news.BreakingNews
import com.saulhdev.feeder.data.news.BreakingNewsRepository
import com.saulhdev.feeder.data.prayer.PrayerTimesRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One card in the row: a label, a big value, a line beside it, and an optional badge. */
data class GlanceCard(
    val key: String,
    val label: String,
    val value: String,
    val secondary: String? = null,
    val badge: String? = null,
    /** A headline is a sentence, not a number, so its card is drawn with room for three lines. */
    val headline: Boolean = false,
    /** The story this card opens in the reader. Null means the card has nothing to open. */
    val articleUuid: String? = null,
)

/**
 * The cards the feed page shows above the stories: two breaking headlines, the next prayer, the
 * next event, and what is unread and saved.
 *
 * The page and the side pane draw them from here, so the two rows carry the same cards with the
 * same words and the same numbers, and neither holds its own copy of what a card says.
 */
class GlanceCardsSource(
    private val context: Context,
    private val prayerRepo: PrayerTimesRepository,
    private val eventsRepo: EventsRepository,
    private val breakingNewsRepo: BreakingNewsRepository,
) {
    suspend fun cards(unreadCount: Int, savedCount: Int): List<GlanceCard> = buildList {
        val now = System.currentTimeMillis()
        add(breakingCard(BreakingNews.LOCAL, now))
        add(breakingCard(BreakingNews.WORLD, now))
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

    /**
     * One breaking card. A story inside the fresh window is the card: its headline, the outlet it
     * came from, and how long ago it landed. An older story is not breaking any more, so the card
     * says there is nothing new and only marks how old the last one was instead of dressing it up
     * as today's news. With no story at all it says that too, quietly.
     */
    private suspend fun breakingCard(key: String, now: Long): GlanceCard {
        val kind = context.getString(
            if (key == BreakingNews.LOCAL) R.string.breaking_local else R.string.breaking_world
        )
        val story = runCatching { breakingNewsRepo.story(key, now) }.getOrNull()
            ?: return GlanceCard(
                key = key,
                label = kind,
                value = context.getString(R.string.breaking_no_news),
                headline = true,
            )
        val age = story.ageMillis
        if (age == null || age > BreakingNews.FRESH_WINDOW_MILLIS) {
            return GlanceCard(
                key = key,
                label = kind,
                value = context.getString(R.string.breaking_nothing_new),
                secondary = age?.let { context.getString(R.string.breaking_last_seen, ageText(it)) },
                headline = true,
            )
        }
        return GlanceCard(
            key = key,
            label = kind,
            value = story.headline,
            secondary = story.source,
            badge = ageText(age),
            headline = true,
            articleUuid = story.uuid,
        )
    }

    /** "20m", "3h", "2d": how long ago a headline landed, short enough for a badge. */
    private fun ageText(millis: Long): String {
        val minutes = millis / 60_000L
        return when {
            minutes < 60L -> context.getString(R.string.time_short_minutes, minutes.toInt())
            minutes < 24L * 60L -> context.getString(R.string.time_short_hours, (minutes / 60L).toInt())
            else -> context.getString(R.string.time_short_days, (minutes / (24L * 60L)).toInt())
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
