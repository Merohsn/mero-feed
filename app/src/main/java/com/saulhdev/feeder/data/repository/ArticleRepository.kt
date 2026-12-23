/*
 * This file is part of Neo Feed
 * Copyright (c) 2022   Neo Feed Team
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
import com.saulhdev.feeder.data.account.AccountConfig
import com.saulhdev.feeder.data.account.AccountStorage
import com.saulhdev.feeder.data.db.NeoFeedDb
import com.saulhdev.feeder.data.db.models.Article
import com.saulhdev.feeder.data.db.models.ArticleIdWithLink
import com.saulhdev.feeder.data.db.models.Feed
import com.saulhdev.feeder.data.db.models.FeedItem
import com.saulhdev.feeder.data.db.models.SyncActionEntity
import com.saulhdev.feeder.data.db.models.SyncActionType
import com.saulhdev.feeder.utils.blobFile
import com.saulhdev.feeder.utils.blobInputStream
import com.saulhdev.feeder.data.news.BreakingNews
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ArticleRepository(
    db: NeoFeedDb,
    private val accountStorage: AccountStorage,
    private val context: Context,
) {
    private val cc = Dispatchers.IO
    private val jcc = Dispatchers.IO + SupervisorJob()
    private val articlesDao = db.feedArticleDao()
    private val feedSourceDao = db.feedSourceDao()
    private val syncQueueDao = db.syncQueueDao()

    suspend fun getArticlesMissingImages(limit: Int): List<Article> = withContext(jcc) {
        articlesDao.loadArticlesMissingImages(limit)
    }

    /**
     * Deals with articles whose source is gone, without throwing away anything he marked.
     *
     * A row can lose its source two ways. Either he deleted the source, in which case the
     * articles go with it, or an import re-created a duplicate address under a new id, which left
     * the old copies pointing at an id that no longer exists even though he still has that
     * source. The second case is not a deletion he asked for, so:
     *
     * - where the same item is already stored under a live source (same id in the feed and same
     *   address), the old copy is stale: its read and bookmark state move onto the live row and
     *   the copy goes with its stored text;
     * - where there is no live copy and he bookmarked or pinned it, the row stays, and the
     *   bookmark list shows it with its source marked as gone;
     * - otherwise the row goes with its stored text.
     *
     * Returns how many rows were removed.
     */
    suspend fun purgeOrphanArticles(): Int = withContext(jcc) {
        val orphans = runCatching { articlesDao.loadOrphanArticles() }.getOrDefault(emptyList())
        if (orphans.isEmpty()) return@withContext 0
        var removed = 0
        for (article in orphans) {
            val twin = runCatching {
                articlesDao.loadLiveTwin(article.guid, article.link)
            }.getOrNull()
            if (twin != null) {
                runCatching {
                    articlesDao.updateFeedArticle(
                        twin.copy(
                            bookmarked = twin.bookmarked || article.bookmarked,
                            pinned = twin.pinned || article.pinned,
                            isRead = twin.isRead || article.isRead,
                        )
                    )
                }
            } else if (article.bookmarked || article.pinned) {
                continue
            }
            runCatching {
                val file = blobFile(itemId = article.uuid, filesDir = context.filesDir)
                if (file.isFile) {
                    file.delete()
                }
            }
            runCatching { articlesDao.deleteArticles(listOf(article.uuid)) }
            removed++
        }
        removed
    }

    suspend fun setArticleImage(article: Article, imageUrl: String) = withContext(jcc) {
        articlesDao.updateFeedArticle(article.copy(imageUrl = imageUrl))
    }

    suspend fun deleteArticles(ids: List<String>) = withContext(jcc) {
        articlesDao.deleteArticles(ids)
    }

    suspend fun deleteArticlesForFeed(feedId: Long) = withContext(jcc) {
        articlesDao.deleteFeedArticle(feedId)
    }

    suspend fun deleteArticlesMatchingWords(words: Set<String>, filesDir: File) = withContext(jcc) {
        val blocked = words.map { it.lowercase() }.filter { it.isNotBlank() }
        if (blocked.isEmpty()) return@withContext
        val articles = articlesDao.loadAllEnabledArticles()
        val toDelete = articles.mapNotNull { article ->
            val haystack = buildString {
                append(article.title)
                append(article.plainTitle)
                append(article.description)
                append(article.plainSnippet)
                article.author?.let { append(it) }
                article.link?.let { append(it) }
                try {
                    blobInputStream(article.uuid, filesDir).bufferedReader().use { append(it.readText()) }
                } catch (_: Throwable) {
                }
            }.lowercase()
            if (blocked.any { haystack.contains(it) }) article.uuid else null
        }
        if (toDelete.isNotEmpty()) {
            articlesDao.deleteArticles(toDelete)
        }
    }

    suspend fun getArticleByGuid(guid: String, feedId: Long): Article? {
        return withContext(jcc) {
            articlesDao.loadArticle(guid = guid, feedId = feedId)
        }
    }

    fun getArticleById(articleId: String): Flow<Article?> =
        articlesDao.loadArticleById(id = articleId)
            .flowOn(cc)

    /**
     * Every story the page shows. The breaking sources behind the two news cards are in the
     * database like any other source, and their stories are reachable from those cards, so they
     * are left out of the list itself.
     */
    fun getEnabledFeedItems(): Flow<List<FeedItem>> =
        articlesDao.getAllEnabledFeedItems().map { items ->
            items.filterNot { it.feed?.tag == BreakingNews.TAG }
        }
        .flowOn(cc)

    fun getFeedItemsByTags(tags: Set<String>): Flow<List<FeedItem>> =
        articlesDao.getFeedItemsByTagsSimple(tags)
            .flowOn(cc)

    suspend fun updateOrInsertArticle(
        itemsWithText: List<Pair<Article, String>>,
        block: suspend (Article, String) -> Unit
    ) = withContext(jcc) {
        articlesDao.insertOrUpdate(itemsWithText, block)
    }

    suspend fun bookmarkArticle(
        articleId: String,
        bookmark: Boolean,
    ) = withContext(jcc) {
        articlesDao.getArticleById(articleId)?.let { article ->
            articlesDao.updateFeedArticle(article.copy(bookmarked = bookmark, pinned = bookmark))
            val feed = feedSourceDao.loadFeedById(article.feedId)
            if (feed?.sourceType == "nextcloud_news" || feed?.sourceType == "miniflux") {
                val remoteId = article.guid.toLongOrNull()
                if (remoteId != null) {
                    val accountId = resolveAccountId(feed)
                    syncQueueDao.insertAction(
                        SyncActionEntity(
                            accountId = accountId,
                            remoteItemId = remoteId,
                            actionType = if (bookmark) SyncActionType.STAR else SyncActionType.UNSTAR
                        )
                    )
                }
            }
        }
    }

    suspend fun markArticleAsRead(
        articleId: String,
        isRead: Boolean,
    ) = withContext(jcc) {
        articlesDao.getArticleById(articleId)?.let { article ->
            articlesDao.updateFeedArticle(article.copy(isRead = isRead))
            val feed = feedSourceDao.loadFeedById(article.feedId)
            if (feed?.sourceType == "nextcloud_news" || feed?.sourceType == "miniflux") {
                val remoteId = article.guid.toLongOrNull()
                if (remoteId != null) {
                    val accountId = resolveAccountId(feed)
                    syncQueueDao.insertAction(
                        SyncActionEntity(
                            accountId = accountId,
                            remoteItemId = remoteId,
                            actionType = if (isRead) SyncActionType.MARK_READ else SyncActionType.MARK_UNREAD
                        )
                    )
                }
            }
        }
    }

    private fun resolveAccountId(feed: Feed): String {
        val accounts = accountStorage.loadAccounts()
        val feedHost = feed.url.host ?: ""
        val matching = when (feed.sourceType) {
            "nextcloud_news" -> {
                accounts.filterIsInstance<AccountConfig.NextcloudNewsAccount>().firstOrNull {
                    feedHost.isNotBlank() && it.serverUrl.contains(feedHost)
                } ?: accounts.filterIsInstance<AccountConfig.NextcloudNewsAccount>().firstOrNull()
            }

            "miniflux" -> {
                accounts.filterIsInstance<AccountConfig.MinifluxAccount>().firstOrNull {
                    feedHost.isNotBlank() && it.serverUrl.contains(feedHost)
                } ?: accounts.filterIsInstance<AccountConfig.MinifluxAccount>().firstOrNull()
            }

            else -> null
        }
        return matching?.id ?: feed.url.host ?: "account"
    }

    suspend fun unpinArticle(
        articleId: String,
        pin: Boolean = false,
    ) = withContext(jcc) {
        articlesDao.getArticleById(articleId)?.let {
            articlesDao.updateFeedArticle(it.copy(pinned = pin))
        }
    }

    suspend fun getItemsToBeCleanedFromFeed(feedId: Long, minKeptPubDate: Long) = withContext(jcc) {
        articlesDao.getItemsToBeCleanedFromFeed(
            feedId = feedId,
            minKeptPubDate = minKeptPubDate
        )
    }

    fun getFeedsItemsWithDefaultFullTextParse(): Flow<List<ArticleIdWithLink>> =
        articlesDao.getArticleIdLinks()
            .flowOn(cc)

    fun getBookmarkedFeedItems(): Flow<List<FeedItem>> = articlesDao.getAllBookmarkedFeedItems()
        .flowOn(cc)

    fun getPinnedFeedItems(): Flow<List<FeedItem>> = articlesDao.getPinnedFeedItems()
        .flowOn(cc)
}