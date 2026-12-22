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

package com.saulhdev.feeder.manager.models

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import com.saulhdev.feeder.data.db.ID_ALL
import com.saulhdev.feeder.data.db.dao.FeedSourceDao
import com.saulhdev.feeder.data.db.models.Feed
import com.saulhdev.feeder.data.repository.SourcesRepository
import com.saulhdev.feeder.manager.localrss.requestFeedSync
import com.saulhdev.feeder.utils.sloppyLinkToStrictURL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent.inject
import java.io.ByteArrayOutputStream
import java.net.URL
import kotlin.time.Instant

private const val TAG = "FeedImport"
private const val MAX_IMPORT_BYTES = 2 * 1024 * 1024

/** One feed the picked file offers, before the user has said yes to it. */
data class ImportCandidate(
    val title: String,
    val url: URL,
    val tag: String = "",
    /** True when the line named the feed, false when the title is only the host worked out from it. */
    val hasTitle: Boolean = false,
)

/** A line that matches a feed already in the app and names it better than it is named now. */
data class ImportUpdate(
    val url: URL,
    val title: String,
    val tag: String,
)

/** What a picked file would add, counted without touching the database. */
data class ImportPlan(
    val candidates: List<ImportCandidate>,
    val updates: List<ImportUpdate>,
    val duplicates: Int,
    val invalid: Int,
) {
    val newCount: Int get() = candidates.size
    val updateCount: Int get() = updates.size
}

private data class Parsed(val candidates: List<ImportCandidate>, val invalid: Int)

/**
 * Reads a picked file and works out what it would add. Writes nothing: the
 * caller shows the plan and adds it only if the user agrees.
 *
 * The file can be an OPML export or a plain text list, one feed per line. A
 * line can be a bare URL, "Title | URL", "URL | Title", or "URL Title". Blank
 * lines and lines starting with # or // are ignored. Feeds already in the app,
 * and repeats inside the file itself, are counted as duplicates so they are
 * never added twice.
 */
suspend fun ContentResolver.readFeedImportPlan(uri: Uri): ImportPlan =
    withContext(Dispatchers.IO) {
        val dao: FeedSourceDao by inject(FeedSourceDao::class.java)
        val text = readCappedText(uri)
        val parsed = if (looksLikeOpml(text)) parseOpml(text) else parseTextLines(text)
        val stored = dao.loadAllFeeds().associateBy { normalize(it.url) }
        val seen = HashSet<String>()
        val fresh = ArrayList<ImportCandidate>(parsed.candidates.size)
        val updates = ArrayList<ImportUpdate>()
        var duplicates = 0
        for (candidate in parsed.candidates) {
            val key = normalize(candidate.url)
            // The same line twice in one file is not a second feed.
            if (!seen.add(key)) continue
            val existing = stored[key]
            if (existing == null) {
                fresh.add(candidate)
            } else {
                duplicates++
                // Already here, so it is not inserted again, but a line that names it refreshes
                // the name: importing by bare URL left every row titled with the host.
                if (candidate.hasTitle &&
                    candidate.title.isNotBlank() &&
                    candidate.title != existing.title
                ) {
                    updates.add(
                        ImportUpdate(
                            url = candidate.url,
                            title = candidate.title,
                            tag = candidate.tag,
                        )
                    )
                }
            }
        }
        Log.d(
            TAG,
            "plan: ${fresh.size} new, ${updates.size} to rename, $duplicates already here, " +
                "${parsed.invalid} skipped",
        )
        ImportPlan(fresh, updates, duplicates, parsed.invalid)
    }

/** What an import actually did. */
data class ImportResult(
    val added: Int,
    val updated: Int,
    val failed: Int,
    val syncQueued: Boolean,
)

/**
 * Adds the feeds the user approved, then asks for one sync of everything stale.
 *
 * Each feed used to be inserted and given a sync of its own, so a 168 line list started 168
 * separate background jobs from one tap, each with a full sync and a picture pass behind it.
 * The insert is now one pass and the sync is one job. A feed that cannot be inserted is counted
 * and skipped, never fatal.
 */
suspend fun applyFeedImport(plan: ImportPlan): ImportResult =
    withContext(Dispatchers.IO) {
        val repository: SourcesRepository by inject(SourcesRepository::class.java)
        var added = 0
        var failed = 0
        for (candidate in plan.candidates) {
            val id =
                runCatching {
                        repository.insertSourceQuiet(
                            Feed(
                                title = candidate.title,
                                url = candidate.url,
                                tag = candidate.tag,
                                // A feed that has never been fetched is stale, so the sync that
                                // follows picks it up. Saved as "now" it was skipped instead.
                                lastSync = Instant.fromEpochMilliseconds(0L),
                            )
                        )
                    }
                    .getOrDefault(-1L)
            if (id > 0) added++ else failed++
        }
        var updated = 0
        for (update in plan.updates) {
            val renamed =
                runCatching {
                        repository.renameSource(
                            url = update.url,
                            title = update.title,
                            tag = update.tag,
                        )
                    }
                    .getOrDefault(false)
            if (renamed) updated++
        }
        // One sync for everything stale, which also re-reads each source's own image.
        val syncQueued =
            (added > 0 || updated > 0) &&
                runCatching { requestFeedSync(feedId = ID_ALL) }.isSuccess
        Log.d(TAG, "added $added, renamed $updated, failed $failed, sync queued: $syncQueued")
        ImportResult(added = added, updated = updated, failed = failed, syncQueued = syncQueued)
    }

private suspend fun parseOpml(text: String): Parsed {
    val feeds =
        runCatching { OPMLParser(SourceToRoom()).parseFeeds(text.byteInputStream()) }
            .getOrNull()
            ?: return Parsed(emptyList(), 1)
    val candidates = ArrayList<ImportCandidate>(feeds.size)
    var invalid = 0
    for (feed in feeds) {
        val url = usableUrl(feed.url.toString())
        if (url == null) {
            invalid++
        } else {
            candidates.add(
                ImportCandidate(
                    title = feed.title.ifBlank { titleFor(url) },
                    url = url,
                    tag = feed.tag,
                    hasTitle = feed.title.isNotBlank(),
                )
            )
        }
    }
    return Parsed(candidates, invalid)
}

private fun parseTextLines(text: String): Parsed {
    val candidates = ArrayList<ImportCandidate>()
    var invalid = 0
    text.lineSequence().forEach { rawLine ->
        var line = rawLine.trim().removePrefix("\uFEFF").trim()
        if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEach
        var title = ""
        val bar = line.indexOf('|')
        if (bar > 0) {
            val left = line.substring(0, bar).trim()
            val right = line.substring(bar + 1).trim()
            when {
                looksLikeUrl(left) -> {
                    title = right
                    line = left
                }
                looksLikeUrl(right) -> {
                    title = left
                    line = right
                }
            }
        }
        if (title.isEmpty()) {
            val space = line.indexOfFirst { it.isWhitespace() }
            if (space > 0) {
                title = line.substring(space).trim()
                line = line.substring(0, space)
            }
        }
        val url = usableUrl(line)
        if (url == null) {
            invalid++
        } else {
            candidates.add(
                ImportCandidate(
                    title = title.ifBlank { titleFor(url) },
                    url = url,
                    hasTitle = title.isNotBlank(),
                )
            )
        }
    }
    return Parsed(candidates, invalid)
}

private fun looksLikeOpml(text: String): Boolean {
    val head = text.take(2048).lowercase()
    return head.contains("<opml") || (head.contains("<?xml") && head.contains("outline"))
}

private fun looksLikeUrl(text: String): Boolean = usableUrl(text) != null

private fun usableUrl(raw: String): URL? {
    val cleaned = raw.trim().trim('"', '\'', '<', '>').trim()
    if (cleaned.isEmpty()) return null
    val url = runCatching { sloppyLinkToStrictURL(cleaned) }.getOrNull() ?: return null
    val protocol = url.protocol.lowercase()
    if (protocol != "http" && protocol != "https") return null
    val host = url.host ?: return null
    if (!host.contains('.')) return null
    return url
}

private fun titleFor(url: URL): String = url.host.removePrefix("www.")

private fun normalize(url: URL): String = url.toString().trimEnd('/')

private fun ContentResolver.readCappedText(uri: Uri): String {
    val buffer = ByteArrayOutputStream()
    openInputStream(uri)?.use { input ->
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(chunk)
            if (read <= 0) break
            total += read
            if (total > MAX_IMPORT_BYTES) {
                buffer.write(chunk, 0, read - (total - MAX_IMPORT_BYTES))
                break
            }
            buffer.write(chunk, 0, read)
        }
    }
        ?: return ""
    return buffer.toByteArray().toString(Charsets.UTF_8).removePrefix("\uFEFF")
}
