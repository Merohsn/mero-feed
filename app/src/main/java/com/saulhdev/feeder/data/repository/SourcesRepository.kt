/*
 * This file is part of Neo Feed
 * Copyright (c) 2025   Neo Feed Team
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

package com.saulhdev.feeder.data.repository

import android.content.Context
import androidx.room.withTransaction
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.saulhdev.feeder.data.db.ID_ALL
import com.saulhdev.feeder.data.db.NeoFeedDb
import com.saulhdev.feeder.data.db.models.Feed
import com.saulhdev.feeder.manager.localrss.FeedSyncer
import com.saulhdev.feeder.manager.localrss.requestFeedSync
import com.saulhdev.feeder.manager.models.scheduleFullTextParse
import com.saulhdev.feeder.utils.blobFile
import com.saulhdev.feeder.data.news.BreakingNews
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent.inject
import java.io.File
import java.net.URL

class SourcesRepository(
    private val db: NeoFeedDb,
    private val context: Context,
) {
    private val cc = Dispatchers.IO
    private val jcc = Dispatchers.IO + SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO) + CoroutineName("FeedSourceRepository")
    private val feedsDao = db.feedSourceDao()
    private val articlesDao = db.feedArticleDao()
    private val workManager: WorkManager by inject(WorkManager::class.java)

    suspend fun insertSource(feed: Feed) = withContext(jcc) {
        val id = feedsDao.insert(feed)
        // The insert ignores a duplicate address and reports -1. The stored row is the source
        // then, so return its id: a caller that attaches articles to the returned id must never
        // be given one that does not exist.
        val sourceId = if (id > 0) id else feedsDao.getFeedByURL(feed.url)?.id
        if (sourceId != null && sourceId > 0) requestFeedSync(sourceId)
        sourceId ?: id
    }

    /**
     * Inserts without starting a sync for that feed. An import adds every feed it was given and
     * then asks for one sync, instead of one background job per line.
     */
    suspend fun insertSourceQuiet(feed: Feed): Long = withContext(jcc) {
        val id = feedsDao.insert(feed)
        // Same as above: an address already stored is a source that is already there, not a
        // failure to add it.
        if (id > 0) id else feedsDao.getFeedByURL(feed.url)?.id ?: id
    }

    /**
     * Gives an existing source the name a re-import carries for it. It is not inserted again and
     * nothing else about it is touched; the sync that follows re-reads its own image.
     */
    suspend fun renameSource(url: URL, title: String, tag: String): Boolean = withContext(jcc) {
        val existing = feedsDao.getFeedByURL(url) ?: return@withContext false
        if (existing.title == title && (tag.isEmpty() || existing.tag == tag)) {
            return@withContext false
        }
        feedsDao.update(
            existing.copy(
                title = title,
                tag = if (tag.isNotEmpty()) tag else existing.tag,
            )
        )
        true
    }

    suspend fun updateSource(feed: Feed, resync: Boolean = false) {
        withContext(jcc) {
            if (feedsDao.existsById(feed.id)) {
                feedsDao.update(feed)
                if (resync) requestFeedSync(feed.id)
                if (feed.fullTextByDefault) scheduleFullTextParse()
            }
        }
    }

    /** The source list he manages. The breaking cards' two sources are not his to manage. */
    fun getAllSourcesFlow(): Flow<List<Feed>> =
        feedsDao.getAllFeeds().map { feeds -> feeds.filterNot { it.tag == BreakingNews.TAG } }
        .flowOn(cc)

    suspend fun getAllSources(): List<Feed> = withContext(jcc) {
        feedsDao.loadAllFeeds()
    }

    suspend fun getEnabledSourcesList(): List<Feed> = withContext(jcc) {
        feedsDao.loadFeeds()
    }

    fun getEnabledSources(): Flow<List<Feed>> =
        feedsDao.getEnabledFeeds().map { feeds -> feeds.filterNot { it.tag == BreakingNews.TAG } }
        .flowOn(cc)

    fun getSourceById(id: Long): Flow<Feed?> = feedsDao.getFeedById(id)
        .flowOn(cc)

    suspend fun loadFeedsByTag(tag: String): List<Feed> = withContext(jcc) {
        feedsDao.loadFeedsByTag(tag)
    }

    suspend fun loadFeedById(feedId: Long): Feed? = withContext(jcc) {
        feedsDao.loadFeedById(feedId)
    }

    suspend fun loadFeedIfStale(feedId: Long, staleTime: Long): List<Feed> = withContext(jcc) {
        if (feedId == ID_ALL)
            feedsDao.loadFeedIfStale(staleTime)
        else
            feedsDao.loadFeedIfStale(feedId, staleTime)?.let { listOf(it) } ?: emptyList()
    }

    suspend fun getAllTags(): List<String> {
        return feedsDao.getAllTags()
    }

    fun getAllTagsFlow(): Flow<List<String>> =
        feedsDao.getAllTagsFlow().map { tags -> tags.filterNot { it == BreakingNews.TAG } }
        .map { rawTags ->
            rawTags.flatMap { tagString ->
                tagString.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            }.distinct()
        }
        .flowOn(cc)

    suspend fun loadFeedIds(): List<Long> = withContext(jcc) {
        feedsDao.loadFeedIds()
    }

    @OptIn(FlowPreview::class)
    val isSyncing: StateFlow<Boolean> =
        workManager.getWorkInfosByTagFlow(FeedSyncer::class.qualifiedName!!)
            .map {
                workManager.pruneWork()
                it.any { work ->
                    work.state == WorkInfo.State.RUNNING || work.state == WorkInfo.State.BLOCKED
                }
            }
            .debounce(1000L)
            .stateIn(
                scope,
                SharingStarted.Lazily,
                false
            )

    fun setCurrentlySyncingOn(feedId: Long, syncing: Boolean) {
        scope.launch {
            feedsDao.setCurrentlySyncingOn(feedId, syncing)
        }
    }

    fun setCurrentlySyncingOn(feedId: Long, syncing: Boolean, lastSync: kotlin.time.Instant) {
        scope.launch {
            feedsDao.setCurrentlySyncingOn(feedId, syncing, lastSync)
        }
    }

    /**
     * Deletes one source and its articles.
     *
     * This used to delete the source row and leave the articles behind. Nothing points at them
     * afterwards, so reading one as an article with its source threw, and the sync or the page
     * died with it. The articles and their stored text go with the source now.
     */
    fun deleteFeed(feedId: Long) {
        scope.launch {
            deleteSourceRows(listOf(feedId), context.filesDir)
        }
    }

    /**
     * Points a source at a different address.
     *
     * The articles the new address does not carry are removed, with their stored text, because
     * they belonged to the old feed and would otherwise sit under a source that no longer
     * publishes them. Articles the new address does carry are kept as they are, so replacing an
     * address with one that returns the same articles changes nothing about them.
     */
    suspend fun replaceSourceAddress(
        feed: Feed,
        keepGuids: List<String>,
        filesDir: File,
    ) = withContext(jcc) {
        val keep = keepGuids.toHashSet()
        val articles = runCatching { articlesDao.loadArticles(feed.id) }.getOrDefault(emptyList())
        val stale = articles.filter { it.guid !in keep }
        for (article in stale) {
            runCatching {
                val file = blobFile(itemId = article.uuid, filesDir = filesDir)
                if (file.isFile) {
                    file.delete()
                }
            }
        }
        if (stale.isNotEmpty()) {
            articlesDao.deleteArticles(stale.map { it.uuid })
        }
        feedsDao.update(feed)
        requestFeedSync(feedId = feed.id, forceNetwork = true)
    }

    /**
     * Deletes the given sources, and their articles with them.
     *
     * The article rows go on their own, because the table cascades on the source's id. Their
     * stored text does not, so it is removed here as well; otherwise every deleted source would
     * leave its articles' files behind on the phone with nothing pointing at them. This is what
     * the confirmation says, and it is the same whether one source goes or twenty.
     */
    suspend fun deleteSources(feedIds: List<Long>, filesDir: File) {
        deleteSourceRows(feedIds, filesDir)
    }

    private suspend fun deleteSourceRows(feedIds: List<Long>, filesDir: File) {
        if (feedIds.isEmpty()) return
        // Stop any sync of these sources before their rows go. Cancellation is cooperative, so
        // the transaction below is what actually guarantees it: a sync that was mid-write cannot
        // insert an article for a source that no longer exists.
        withContext(jcc) {
            for (feedId in feedIds) {
                runCatching { workManager.cancelUniqueWork("feeder_sync_onetime_$feedId") }
            }
            runCatching { workManager.cancelUniqueWork("feeder_sync_onetime_$ID_ALL") }
        }
        db.withTransaction {
            for (feedId in feedIds) {
                val articles =
                    runCatching { articlesDao.loadArticles(feedId) }.getOrDefault(emptyList())
                // The articles go first and by name, so the stored text can be removed with them
                // rather than cascading silently.
                if (articles.isNotEmpty()) {
                    articlesDao.deleteArticles(articles.map { it.uuid })
                }
                for (article in articles) {
                    runCatching {
                        val file = blobFile(itemId = article.uuid, filesDir = filesDir)
                        if (file.isFile) {
                            file.delete()
                        }
                    }
                }
                feedsDao.deleteFeedById(feedId)
            }
        }
    }
}