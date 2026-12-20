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
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.koin.java.KoinJavaComponent.inject
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

/**
 * Fills in a picture for articles whose feed carried none.
 *
 * Some feeds (Google News, Al-Masry Al-Youm, Masrawy) send a headline and a link but no image, so
 * their cards look bare next to feeds that do. For those articles only, this opens the linked page
 * and reads its og:image, falling back to twitter:image and image_src, and stores the result on the
 * article. Because the image is written to the article row, it is fetched once and never again.
 *
 * This is the only part of the app that opens pages the user did not pick, so it is kept on a short
 * leash:
 * - only http and https URLs, checked on the article link and again on every redirect hop
 * - no cookies and no authorization headers, whatever the shared client carries
 * - hosts that resolve to a loopback, private, link-local or multicast address are refused, and the
 *   check runs per hop and per DNS lookup, so a redirect cannot walk into the local network
 * - redirects are followed by hand, at most [MAX_REDIRECTS] hops
 * - at most [MAX_PAGE_BYTES] of each page is read
 * - the setting is read before every article, so turning it off stops a pass that is already queued
 * - [MAX_PER_SYNC] articles per sync, [PARALLELISM] at a time, [TIME_BUDGET_MS] in total, and every
 *   failure is swallowed: a slow or hostile site can only cost that one card its picture
 *
 * Google News article links answer with Google's own wrapper page rather than a redirect, so they
 * are skipped instead of costing a request.
 */
object ArticleImageResolver {

    private const val TAG = "ArticleImageResolver"

    /** How many articles one sync will look up. */
    private const val MAX_PER_SYNC = 12

    /** Requests in flight at once. */
    private const val PARALLELISM = 3

    /** Total time this pass may take before it gives up for this sync. */
    private const val TIME_BUDGET_MS = 20_000L

    /** Redirects followed by hand, each one re-checked. */
    private const val MAX_REDIRECTS = 3

    /** How much of a page is read; enough for the head, never the whole article. */
    private const val MAX_PAGE_BYTES = 256 * 1024L

    private class Page(val url: String, val html: String)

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
        val safeClient = hardenedClient(client)
        var filled = 0

        withTimeoutOrNull(TIME_BUDGET_MS) {
            for (chunk in articles.chunked(PARALLELISM)) {
                if (!prefs.fetchArticleImages.getValue()) break
                val resolved = coroutineScope {
                    chunk.map { article ->
                        async(Dispatchers.IO) { resolve(safeClient, article) }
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

    /**
     * A copy of the app's client that cannot carry credentials and cannot reach the local network.
     */
    private fun hardenedClient(base: OkHttpClient): OkHttpClient =
        base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .dns(PublicOnlyDns)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .removeHeader("Cookie")
                    .removeHeader("Authorization")
                    .removeHeader("Proxy-Authorization")
                    .build()
                chain.proceed(request)
            }
            .build()

    private fun resolve(client: OkHttpClient, article: Article): Pair<Article, String>? {
        val link = article.link?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (link.contains("news.google.com/")) return null
        return try {
            val page = fetchPage(client, link) ?: return null
            val document = Jsoup.parse(page.html, page.url)
            val candidate =
                document.selectFirst("meta[property=og:image]")?.attr("content")
                    ?: document.selectFirst("meta[property=og:image:url]")?.attr("content")
                    ?: document.selectFirst("meta[name=twitter:image]")?.attr("content")
                    ?: document.selectFirst("meta[name=twitter:image:src]")?.attr("content")
                    ?: document.selectFirst("link[rel=image_src]")?.attr("href")
            val image = candidate
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.startsWith("data:") }
                ?.let { absolute(page.url, it) }
            if (image != null) article to image else null
        } catch (t: Throwable) {
            Log.d(TAG, "image lookup failed for $link", t)
            null
        }
    }

    /** Follows redirects by hand so every hop is checked before it is requested. */
    private fun fetchPage(client: OkHttpClient, link: String): Page? {
        var current = link
        var hops = 0
        while (hops <= MAX_REDIRECTS) {
            if (!isAllowedUrl(current)) return null
            val request = Request.Builder()
                .url(current)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    val location = response.header("Location") ?: return null
                    current = URI(current).resolve(location).toString()
                    hops++
                    return@use
                }
                if (!response.isSuccessful) return null
                val html = response.peekBody(MAX_PAGE_BYTES).string()
                return Page(response.request.url.toString(), html)
            }
        }
        return null
    }

    private fun isAllowedUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.scheme == "http" || parsed.scheme == "https"
    }

    private fun absolute(baseUrl: String, maybeRelative: String): String? =
        runCatching { URI(baseUrl).resolve(maybeRelative).toString() }
            .getOrNull()
            ?.takeIf { isAllowedUrl(it) }

    /** Resolves names but refuses anything that points back at the device or its network. */
    private object PublicOnlyDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = Dns.SYSTEM.lookup(hostname)
            if (addresses.isEmpty()) throw UnknownHostException(hostname)
            if (addresses.any { isLocalAddress(it) }) {
                throw UnknownHostException("$hostname resolves to a local address")
            }
            return addresses
        }
    }

    private fun isLocalAddress(address: InetAddress): Boolean =
        address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
}
