package com.saulhdev.feeder.utils

import com.saulhdev.feeder.data.db.models.FeedItem

/**
 * Shuffles the feed page across sources, so no one channel can own the top of it.
 *
 * The page is still ordered by publication time in six hour windows, and every article in a newer
 * window still sits above every article in an older one. Inside a window the order is a shuffle
 * done per source rather than per article:
 *
 *  - each source's own articles for the window are shuffled, so a channel that posted fifteen
 *    times is not fifteen in a row;
 *  - the sources themselves are shuffled, so which channel leads changes from window to window;
 *  - the window is filled by taking one article from every source first, in that shuffled order,
 *    and only then going back round for the ones that have more.
 *
 * That first pass is the part that answers 168 channels posting at wildly different rates: every
 * source with anything in the window puts one article into the first N slots, so a channel that
 * posts once a week lands near the top of its window exactly as often as one that posts hourly.
 * The remaining articles are then spread by whichever source is furthest behind its own share, so
 * a busy channel's extras are spaced through the window instead of stacked at the end.
 *
 * The order is a pure function of the articles: the seeds come from the window's own number and
 * the source's id, never from the clock or a random source. So the page is the same on every
 * render, the same after a scroll and a return, and the same after a refresh that brings nothing
 * new. A refresh that does bring something new only disturbs the window those articles fall into.
 */
object FeedMixer {

    /** Height of the window that is mixed on its own. Six hours keeps the page in time order. */
    const val BUCKET_MILLIS = 6L * 60L * 60L * 1000L

    /**
     * Returns the articles newest first, shuffled across sources inside each window.
     * With a single source, or a window holding one article, this is plain time order.
     */
    fun mix(items: List<FeedItem>, bucketMillis: Long = BUCKET_MILLIS): List<FeedItem> {
        if (items.size < 2) return items

        val chronological =
            items.sortedWith(compareByDescending<FeedItem> { it.timeMillis }.thenBy { it.id })
        if (bucketMillis <= 0L) return mixWindow(chronological, 0L)

        val mixed = ArrayList<FeedItem>(chronological.size)
        var start = 0
        while (start < chronological.size) {
            val bucket = Math.floorDiv(chronological[start].timeMillis, bucketMillis)
            var end = start + 1
            while (end < chronological.size &&
                Math.floorDiv(chronological[end].timeMillis, bucketMillis) == bucket
            ) {
                end++
            }
            mixed += mixWindow(chronological.subList(start, end), bucket)
            start = end
        }
        return mixed
    }

    /** One window, shuffled across its sources, one article per source first. */
    private fun mixWindow(window: List<FeedItem>, bucket: Long): List<FeedItem> {
        if (window.size < 2) return window

        val bySource = window.groupBy { it.article.feedId }
        if (bySource.size == 1) {
            return shuffledBySeed(window, seedOf(bucket, 1L))
        }

        // Each source's own articles for this window, shuffled on its own seed.
        val lanes =
            bySource.entries
                .sortedBy { it.key }
                .map { (sourceId, articles) -> shuffledBySeed(articles, seedOf(bucket, sourceId)) }

        // And the sources themselves, shuffled, so the channel that leads changes every window.
        val laneOrder = shuffledBySeed(lanes.indices.toList(), seedOf(bucket, 7L))

        val out = ArrayList<FeedItem>(window.size)
        val taken = IntArray(lanes.size)

        // First pass: one from every source that has anything here.
        for (index in laneOrder) {
            out.add(lanes[index][0])
            taken[index] = 1
        }

        // Then the rest, taken from whichever source is furthest behind its own share, so a busy
        // channel's remaining articles are spaced out rather than run together.
        val step = DoubleArray(lanes.size) { 1.0 / lanes[it].size }
        val pass = DoubleArray(lanes.size) { step[it] }
        while (out.size < window.size) {
            var next = -1
            for (i in lanes.indices) {
                if (taken[i] >= lanes[i].size) continue
                if (next == -1 || pass[i] < pass[next]) next = i
            }
            if (next == -1) break
            out.add(lanes[next][taken[next]])
            taken[next]++
            pass[next] += step[next]
        }
        return out
    }

    /** Fisher-Yates over a copy, driven by a seed of our own so nothing depends on timing. */
    private fun <T> shuffledBySeed(items: List<T>, seed: Long): List<T> {
        if (items.size < 2) return items
        val out = items.toMutableList()
        var state = if (seed == 0L) 0x2545F4914F6CDD1DL else seed
        for (i in out.size - 1 downTo 1) {
            state = nextState(state)
            val j = ((state ushr 1) % (i + 1)).toInt()
            val held = out[i]
            out[i] = out[j]
            out[j] = held
        }
        return out
    }

    /** xorshift64: small, deterministic, and the same on every device. */
    private fun nextState(seed: Long): Long {
        var x = seed
        x = x xor (x shl 13)
        x = x xor (x ushr 7)
        x = x xor (x shl 17)
        return if (x == 0L) 0x2545F4914F6CDD1DL else x
    }

    /** A stable, well-scattered seed for a window and a source. */
    private fun seedOf(bucket: Long, source: Long): Long {
        var z = bucket * -0x61c8864680b583ebL + source * -0x7a1435957f0e2b3dL + 0x5deece66dL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        // Keep it positive so the ordering is the same wherever it is read.
        return (z xor (z ushr 31)) and Long.MAX_VALUE
    }
}
