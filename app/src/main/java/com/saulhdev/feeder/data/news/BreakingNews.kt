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

package com.saulhdev.feeder.data.news

import com.saulhdev.feeder.data.db.dao.FeedArticleDao
import com.saulhdev.feeder.data.db.dao.FeedSourceDao
import com.saulhdev.feeder.data.db.models.Feed
import com.saulhdev.feeder.utils.sloppyLinkToStrictURL
import kotlin.time.Instant

/**
 * The two sources behind the breaking cards, one Egyptian and one international.
 *
 * Both addresses were fetched and read before they were written here: each answers with a real
 * RSS document and a handful of items from the last few hours. They are ordinary sources in the
 * database, so the app's own sync fetches them, the app's own reader opens their stories and
 * nothing new is needed to store them. They are kept out of the source list, out of the story
 * list and out of the tag list by [BreakingNews.TAG], so the only place they show up is the row.
 */
object BreakingNews {
    /** The tag both sources carry. Nothing else in the app uses it, and the lists hide it. */
    const val TAG = "breaking"

    const val LOCAL = "breaking_local"
    const val WORLD = "breaking_world"

    /** A headline older than this is not breaking any more, and the card says so instead. */
    const val FRESH_WINDOW_MILLIS = 3 * 60 * 60 * 1000L

    data class Source(val key: String, val title: String, val address: String)

    val SOURCES = listOf(
        // Egyptian, English, WordPress RSS, ten items and seven of them inside the last hour.
        Source(LOCAL, "Egypt Independent", "https://www.egyptindependent.com/feed/"),
        // The BBC's world section: thirty items, a new one every few minutes.
        Source(WORLD, "BBC World", "https://feeds.bbci.co.uk/news/world/rss.xml"),
    )

    fun sourceOf(key: String): Source? = SOURCES.firstOrNull { it.key == key }
}

/**
 * Reads the newest story of one breaking source, and puts the two sources in place on a build that
 * has never seen them.
 */
class BreakingNewsRepository(
    private val feedsDao: FeedSourceDao,
    private val articlesDao: FeedArticleDao,
) {

    data class Story(
        val key: String,
        /** The outlet's own name for itself, as its feed gives it. */
        val source: String,
        val headline: String,
        /** The story in the database, so a tap opens it in the app's reader. */
        val uuid: String,
        /** How long ago it landed. Null when the feed gave no date at all. */
        val ageMillis: Long?,
    )

    /**
     * Adds the two sources if they are not there yet. They are ordinary enabled sources, so the
     * normal sync keeps them fresh; their tag is what keeps them out of the lists. The first
     * sight of them is marked as never synced, so the next pass fetches them instead of waiting.
     */
    suspend fun ensureSources() {
        for (source in BreakingNews.SOURCES) {
            val address = sloppyLinkToStrictURL(source.address)
            if (feedsDao.getFeedByURL(address) != null) continue
            feedsDao.insert(
                Feed(
                    title = source.title,
                    url = address,
                    tag = BreakingNews.TAG,
                    lastSync = Instant.DISTANT_PAST,
                )
            )
        }
    }

    /** The newest story from that source, or null when it has none yet. */
    suspend fun story(key: String, now: Long = System.currentTimeMillis()): Story? {
        val source = BreakingNews.sourceOf(key) ?: return null
        val feed = feedsDao.getFeedByURL(sloppyLinkToStrictURL(source.address)) ?: return null
        val article = articlesDao.newestForFeed(feed.id) ?: return null
        val headline = article.plainTitle.ifBlank { article.title }.trim()
        if (headline.isEmpty()) return null
        return Story(
            key = key,
            source = feed.title.ifBlank { source.title },
            headline = headline,
            uuid = article.uuid,
            ageMillis = if (article.pubDate > 0L) (now - article.pubDate).coerceAtLeast(0L) else null,
        )
    }
}
