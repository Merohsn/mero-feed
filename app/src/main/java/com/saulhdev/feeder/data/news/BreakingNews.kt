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

import com.saulhdev.feeder.data.db.dao.FeedSourceDao
import com.saulhdev.feeder.data.repository.SourcesRepository
import com.saulhdev.feeder.utils.sloppyLinkToStrictURL

/**
 * The two sources the breaking cards used, one Egyptian and one international.
 *
 * The cards are gone, so these are only named here to find the rows an older build put in his
 * database and take them out. Both addresses were fetched and read before they were written:
 * each answered with a real RSS document and items from the last few hours.
 */
object BreakingNews {
    /** The tag both sources carry. Nothing else in the app uses it, and the lists hide it. */
    const val TAG = "breaking"

    data class Source(val title: String, val address: String)

    val SOURCES = listOf(
        // Egyptian, English, WordPress RSS, ten items and seven of them inside the last hour.
        Source("Egypt Independent", "https://www.egyptindependent.com/feed/"),
        // The BBC's world section: thirty items, a new one every few minutes.
        Source("BBC World", "https://feeds.bbci.co.uk/news/world/rss.xml"),
    )
}

/**
 * Takes the two hidden sources out of a database that a build before this one put them in.
 *
 * The cards that read them are gone, so nothing wants the sources any more, and leaving them
 * would keep two feeds syncing for no one. They were never shown in his lists, so nothing he
 * chose disappears with them; their articles go with the sources.
 */
class BreakingNewsRepository(
    private val feedsDao: FeedSourceDao,
    private val sourcesRepository: SourcesRepository,
) {

    suspend fun removeSources() {
        for (source in BreakingNews.SOURCES) {
            val feed = feedsDao.getFeedByURL(sloppyLinkToStrictURL(source.address)) ?: continue
            if (feed.tag != BreakingNews.TAG) continue
            // Through the source repository, so the articles and their stored text go with the
            // row rather than being left behind as files nothing points at.
            sourcesRepository.deleteFeed(feed.id)
        }
    }
}
