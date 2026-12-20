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

package com.saulhdev.feeder.manager.images

import android.util.Log
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.db.models.Article
import com.saulhdev.feeder.data.repository.ArticleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.koin.java.KoinJavaComponent.inject
import java.net.URI

/**
 * Fills in a picture for articles whose feed carried none.
 *
 * Some feeds (Google News, Al-Masry Al-Youm, Masrawy) send a headline and a link but no image, so
 * their cards look bare next to feeds that do. For those articles only, this opens the linked page
 * and reads its og:image, falling back to twitter:image and image_src, and stores the result on the
 * article. Because the image is written to the article row, it is fetched once and never again.
 *
 * Real HTTP redirects are followed, so a shortened link is parsed at its publisher. Google News
 * article links are not HTTP redirects any more: they answer with Google's own wrapper page, so
 * those items are skipped instead of wasting a request.
 *
 * The pass is bounded on purpose: a fixed number of articles per sync, three requests at a time and
 * a total time budget. Every failure is swallowed, so a slow or hostile site can only cost the card
 * its picture, never the sync.
 */
object ArticleImageResolver {

    private const val TAG = "ArticleImageResolver"

    /** How many articles one sync will look up. */
    private const val MAX_PER_SYNC = 12

    /** Requests in flight at once. */
    private const val PARALLELISM = 3

    /** Total time this pass may take before it gives up for this sync. */
    private const val TIME_BUDGET_MS = 20_000L

    /**
     * Resolves pictures for up to [MAX_PER_SYNC] recent articles that have none.
     * Returns how many articles were given a picture.
     */
    suspend fun backfill(): Int = withContext(Dispatchers.IO) {
        val prefs: FeedPreferences by inject(FeedPreferences::class.java)
        if (!prefs.fetchArticleImages.getValue()) return@withContext 0

        val repo: ArticleRepository by inject(ArticleRepository::class.java)
        val articles = try {
            repo.getArticlesMissingImages(MAX_PER_SYNC)
        } catch (t: Throwable) {
            Log.d(TAG, "could not read articles without images", t)
            return@withContext 0
        }
        if (articles.isEmpty()) return@withContext 0

        val client: OkHttpClient by inject(OkHttpClient::class.java)
        var filled = 0

        withTimeoutOrNull(TIME_BUDGET_MS) {
            articles.chunked(PARALLELISM).forEach { chunk ->
                val resolved = coroutineScope {
                    chunk.map { article ->
                        async(Dispatchers.IO) { resolve(client, article) }
                    }.awaitAll()
                }
                resolved.filterNotNull().forEach { (article, imageUrl) ->
                    runCatching { repo.setArticleImage(article, imageUrl) }
                        .onSuccess { filled++ }
                        .onFailure { Log.d(TAG, "could not store image for ${article.uuid}", it) }
                }
            }
        }

        Log.d(TAG, "filled $filled of ${articles.size} articles")
        filled
    }

    private fun resolve(client: OkHttpClient, article: Article): Pair<Article, String>? {
        val link = article.link?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (link.contains("news.google.com/")) return null
        return try {
            val request = Request.Builder()
                .url(link)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body.string()
                val finalUrl = response.request.url.toString()
                val document = Jsoup.parse(body, finalUrl)
                val candidate =
                    document.selectFirst("meta[property=og:image]")?.attr("content")
                        ?: document.selectFirst("meta[property=og:image:url]")?.attr("content")
                        ?: document.selectFirst("meta[name=twitter:image]")?.attr("content")
                        ?: document.selectFirst("meta[name=twitter:image:src]")?.attr("content")
                        ?: document.selectFirst("link[rel=image_src]")?.attr("href")
                val image = candidate
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && !it.startsWith("data:") }
                    ?.let { absolute(finalUrl, it) }
                if (image != null) article to image else null
            }
        } catch (t: Throwable) {
            Log.d(TAG, "image lookup failed for $link", t)
            null
        }
    }

    private fun absolute(baseUrl: String, maybeRelative: String): String? =
        runCatching { URI(baseUrl).resolve(maybeRelative).toString() }
            .getOrNull()
            ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
}
