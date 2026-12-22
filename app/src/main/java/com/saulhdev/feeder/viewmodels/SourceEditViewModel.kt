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

package com.saulhdev.feeder.viewmodels

import androidx.lifecycle.viewModelScope
import com.saulhdev.feeder.data.db.models.Feed
import com.saulhdev.feeder.data.entity.SourceEditViewState
import com.saulhdev.feeder.data.repository.ArticleRepository
import com.saulhdev.feeder.data.repository.SourcesRepository
import com.saulhdev.feeder.manager.localrss.requestFeedSync
import com.saulhdev.feeder.manager.models.FeedParser
import com.saulhdev.feeder.utils.extensions.NeoViewModel
import com.saulhdev.feeder.utils.sloppyLinkToStrictURL
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.java.KoinJavaComponent.inject
import java.io.File

/** What came back when a typed address was fetched before being accepted. */
data class AddressCheck(
    val ok: Boolean,
    val reason: String? = null,
    val title: String? = null,
    val iconUrl: String? = null,
    val itemGuids: List<String> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class SourceEditViewModel : NeoViewModel() {
    private val repository: SourcesRepository by inject(SourcesRepository::class.java)
    private val articleRepository: ArticleRepository by inject(ArticleRepository::class.java)

    private val _feedId: MutableSharedFlow<Long> = MutableSharedFlow(replay = 1)

    fun setFeedId(value: Long) {
        _feedId.tryEmit(value)
    }

    suspend fun loadFeed(feedId: Long): Feed? = repository.loadFeedById(feedId)

    private val feed = _feedId.mapLatest {
        repository.loadFeedById(it) ?: Feed()
    }.stateIn(
        viewModelScope,
        SharingStarted.Lazily,
        Feed()
    )

    suspend fun updateFeed(state: SourceEditViewState) {
        val feedId = _feedId.replayCache.firstOrNull() ?: -1L
        val currentFeed = repository.loadFeedById(feedId) ?: return
        val filtersChanged = currentFeed.sourceType == "mastodon" &&
                (currentFeed.requireLink != state.requireLink
                        || currentFeed.requireImage != state.requireImage
                        || currentFeed.excludeReplies != state.excludeReplies)
        val needsResync = currentFeed.fullTextByDefault != state.fullTextByDefault
                || currentFeed.isEnabled != state.isEnabled
                || filtersChanged

        repository.updateSource(
            feed = currentFeed.copy(
                title = state.title,
                url = sloppyLinkToStrictURL(state.url),
                tag = state.tag,
                fullTextByDefault = state.fullTextByDefault,
                isEnabled = state.isEnabled,
                requireLink = state.requireLink,
                requireImage = state.requireImage,
                excludeReplies = state.excludeReplies,
            ),
            resync = needsResync
        )

        if (filtersChanged) {
            articleRepository.deleteArticlesForFeed(currentFeed.id)
            requestFeedSync(feedId = currentFeed.id, forceNetwork = true)
        }
    }

    /**
     * Fetches a typed address before it is accepted.
     *
     * A feed has to answer and carry at least one item to count: an address that 404s, returns a
     * web page, or returns a feed with nothing in it is refused here, and the source keeps the
     * address it has.
     */
    suspend fun checkAddress(rawUrl: String): AddressCheck {
        val url =
            runCatching { sloppyLinkToStrictURL(rawUrl.trim()) }.getOrNull()
                ?: return AddressCheck(false, "That is not a web address.")
        val protocol = url.protocol.lowercase()
        if (protocol != "http" && protocol != "https") {
            return AddressCheck(false, "Only http and https addresses can be used.")
        }
        return try {
            val feed = FeedParser().parseFeedUrl(url)
            if (feed == null) {
                AddressCheck(false, "Nothing came back from that address.")
            } else {
                val items = feed.items ?: emptyList()
                if (items.isEmpty()) {
                    AddressCheck(false, "That address answered, but it carries no items.")
                } else {
                    AddressCheck(
                        ok = true,
                        title = feed.title,
                        iconUrl = feed.icon,
                        itemGuids = items.mapNotNull { (it.id ?: it.url)?.toString() },
                    )
                }
            }
        } catch (t: Throwable) {
            AddressCheck(false, t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName)
        }
    }

    /** Swaps the address, keeping the source's place, and its name unless the new feed names it. */
    suspend fun replaceAddress(state: SourceEditViewState, check: AddressCheck, filesDir: File) {
        val feedId = _feedId.replayCache.firstOrNull() ?: return
        val current = repository.loadFeedById(feedId) ?: return
        val oldHost = current.url.host?.removePrefix("www.").orEmpty()
        // A name is worth replacing only when the old one was a placeholder worked out from the
        // old address; a name the user typed is kept.
        val betterTitle =
            check.title?.takeIf { candidate ->
                candidate.isNotBlank() &&
                    (current.title.isBlank() || current.title == oldHost)
            }
        repository.replaceSourceAddress(
            feed =
                current.copy(
                    url = sloppyLinkToStrictURL(state.url.trim()),
                    title = betterTitle ?: state.title,
                    tag = state.tag,
                    feedImage = check.iconUrl?.let { sloppyLinkToStrictURL(it) } ?: current.feedImage,
                    fullTextByDefault = state.fullTextByDefault,
                    isEnabled = state.isEnabled,
                    requireLink = state.requireLink,
                    requireImage = state.requireImage,
                    excludeReplies = state.excludeReplies,
                ),
            keepGuids = check.itemGuids,
            filesDir = filesDir,
        )
    }

    fun deleteFeed(feedId: Long) {
        viewModelScope.launch {
            repository.deleteFeed(feedId)
        }
    }

    val viewState = feed.map { feed: Feed ->
        SourceEditViewState(
            title = feed.title,
            url = feed.url.toString(),
            tag = feed.tag,
            fullTextByDefault = feed.fullTextByDefault,
            isEnabled = feed.isEnabled,
            sourceType = feed.sourceType,
            requireLink = feed.requireLink,
            requireImage = feed.requireImage,
            excludeReplies = feed.excludeReplies,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.Lazily,
        SourceEditViewState()
    )
}