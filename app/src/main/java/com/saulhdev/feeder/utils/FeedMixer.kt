package com.saulhdev.feeder.utils

import androidx.compose.ui.unit.LayoutDirection
import com.saulhdev.feeder.data.db.models.FeedItem

/**
 * Interleaves the feed page across sources so that one language does not fill the top of the page
 * and the other one fill the bottom.
 *
 * The page is ordered by publication time, which is right, but sources do not publish at the same
 * rate: a news feed can put out several articles an hour while another puts out a few a day, and a
 * feed that carries no date at all gives every one of its articles the sync time, so all of them
 * land together. Time order alone therefore reads as one source or one language for a long stretch
 * and then another.
 *
 * The mix keeps the page readable as news:
 *  - articles are grouped into windows of [BUCKET_MILLIS] by publication time, and every article
 *    in a newer window still sits above every article in an older one;
 *  - inside a window the languages alternate and, inside a language, the sources alternate, while
 *    each source keeps its own articles in publication order;
 *  - the order of the languages and sources inside a window comes from a hash of the window and
 *    the source id, so it looks shuffled from window to window but is the same every time.
 *
 * Because the result is a pure function of the articles, a refresh that brings nothing new gives
 * back exactly the same page, and a refresh that brings something new only disturbs the window
 * those articles fall into.
 */
object FeedMixer {

    /** Height of the window that is mixed on its own. Six hours keeps the page in time order. */
    const val BUCKET_MILLIS = 6L * 60L * 60L * 1000L

    /**
     * Returns the articles newest first, mixed across languages and sources inside each window.
     * The input order does not matter. With a single source, or a single window that holds one
     * article, this is plain reverse-chronological order.
     */
    fun mix(items: List<FeedItem>, bucketMillis: Long = BUCKET_MILLIS): List<FeedItem> {
        if (items.size < 2) return items

        val chronological = items.sortedWith(
            compareByDescending<FeedItem> { it.timeMillis }.thenBy { it.id }
        )
        if (bucketMillis <= 0L) return interleaveLanguages(chronological, 0L)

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
            mixed += interleaveLanguages(chronological.subList(start, end), bucket)
            start = end
        }
        return mixed
    }

    /** Alternates the languages of one window, each language already mixed across its sources. */
    private fun interleaveLanguages(window: List<FeedItem>, bucket: Long): List<FeedItem> {
        if (window.size < 2) return window

        // A source belongs to the language most of its articles are written in, so one source's
        // articles are never split between the two lanes and always stay in publication order.
        val bySource = window.groupBy { it.feed.id }
        val sourceLanguage = bySource.mapValues { (_, articles) ->
            val arabic = articles.count { languageKey(it) == RTL }
            if (arabic * 2 >= articles.size) RTL else LTR
        }

        val byLanguage = bySource.entries
            .groupBy { sourceLanguage[it.key] ?: LTR }
            .entries
            .sortedBy { shuffleKey(bucket, it.key) }
            .map { (_, sources) ->
                interleave(sources.sortedBy { shuffleKey(bucket, it.key) }.map { it.value }, bucket)
            }
        return interleave(byLanguage, bucket)
    }

    /**
     * Walks the lanes in step so that each lane is spread evenly across the whole run instead of
     * being spent in one go: the lane that is furthest behind (smallest share of its articles
     * used) goes next, and a lane that runs out simply drops out. Two lanes of equal size
     * alternate; a lane with twice as many articles appears twice as often. The spacing of a lane
     * is nudged by a hash of the window so the page does not fall into a visible rhythm, without
     * changing the share each lane gets.
     */
    private fun <T> interleave(lanes: List<List<T>>, bucket: Long): List<T> {
        if (lanes.size < 2) return lanes.firstOrNull().orEmpty()

        val total = lanes.sumOf { it.size }
        val taken = IntArray(lanes.size)
        val pass = DoubleArray(lanes.size)
        val step = DoubleArray(lanes.size) { 1.0 / lanes[it].size }
        val mixed = ArrayList<T>(total)

        while (mixed.size < total) {
            var next = -1
            for (i in lanes.indices) {
                if (taken[i] >= lanes[i].size) continue
                if (next == -1 || pass[i] < pass[next]) next = i
            }
            if (next == -1) break
            mixed += lanes[next][taken[next]]
            val nudge = fraction(shuffleKey(bucket, next * 1000003L + taken[next]))
            taken[next]++
            pass[next] += step[next] * (1.0 - NUDGE + 2.0 * NUDGE * nudge)
        }
        return mixed
    }

    /**
     * Arabic script against everything else, using the same test the card uses for its layout
     * direction. A source is put in the lane most of its articles fall in.
     */
    private fun languageKey(item: FeedItem): Long {
        val text = item.contentTitle.ifBlank { item.article.plainSnippet }
        return if (textDirectionFor(text) == LayoutDirection.Rtl) RTL else LTR
    }

    /** The low bits of a hash as a number in [0, 1), used to nudge the spacing of a lane. */
    private fun fraction(hash: Long): Double = ((hash ushr 11) and 0xfffffL).toDouble() / 1048576.0

    /** A stable, well-scattered number for a window and a lane, so the order never changes. */
    private fun shuffleKey(bucket: Long, lane: Long): Long {
        var z = bucket * -0x61c8864680b583ebL + lane * -0x7a1435957f0e2b3dL + 0x5deece66dL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        // Keep it positive so the ordering is the same wherever it is read.
        return (z xor (z ushr 31)) and Long.MAX_VALUE
    }

    /** How far the spacing between one lane's cards may drift from even, as a share of a step. */
    private const val NUDGE = 0.3

    private const val RTL = 1L
    private const val LTR = 2L
}
