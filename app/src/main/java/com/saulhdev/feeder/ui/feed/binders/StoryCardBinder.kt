package com.saulhdev.feeder.ui.feed.binders

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.format.DateFormat
import android.text.Html
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.SparseIntArray
import android.view.View
import android.widget.PopupMenu
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import coil.load
import com.google.android.material.button.MaterialButton
import com.saulhdev.feeder.MainActivity
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.db.models.FeedItem
import com.saulhdev.feeder.data.repository.ArticleRepository
import com.saulhdev.feeder.databinding.FeedCardStoryLargeBinding
import com.saulhdev.feeder.ui.navigation.Routes
import com.saulhdev.feeder.ui.theme.CardTheme
import com.saulhdev.feeder.utils.ApplicationCoroutineScope
import com.saulhdev.feeder.utils.extensions.launchView
import com.saulhdev.feeder.utils.extensions.safeShareIntent
import com.saulhdev.feeder.utils.extensions.safeStartActivity
import com.saulhdev.feeder.utils.openLinkInCustomTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.java.KoinJavaComponent.get
import java.util.Date
import org.koin.java.KoinJavaComponent.inject

object StoryCardBinder : FeedBinder {
    private val appScope: ApplicationCoroutineScope by inject(ApplicationCoroutineScope::class.java)

    override fun bind(theme: SparseIntArray?, item: FeedItem, view: View) {
        val context = view.context
        val content = item.toStoryCardContent()
        val binding = FeedCardStoryLargeBinding.bind(view)
        val prefs = get<FeedPreferences>(FeedPreferences::class.java)
        val repository: ArticleRepository by inject(ArticleRepository::class.java)
        var bookmarked = item.bookmarked

        binding.storyTitle.text = content.title
        binding.storySource.text = content.source.title
        val posted = shortTime(context, item.timeMillis)
        binding.storyDate.text = if (posted.isEmpty()) "" else "· $posted"

        // The source's own icon, as the feed lays it out beside the source name.
        val sourceIcon = content.source.serverIcon
        if (sourceIcon.isNullOrBlank() || sourceIcon == "null") {
            binding.storyFavicon.visibility = View.GONE
        } else {
            binding.storyFavicon.visibility = View.VISIBLE
            binding.storyFavicon.load(sourceIcon) {
                crossfade(true)
                placeholder(R.drawable.ic_news)
                error(R.drawable.ic_news)
            }
        }

        val summaryText = if (item.article.plainSnippet.isNotBlank()) {
            item.article.plainSnippet
        } else if (content.text.isEmpty()) {
            ""
        } else if (content.text.contains('<') && content.text.contains('>')) {
            Html.fromHtml(content.text, 0).toString()
        } else {
            content.text
        }

        // The snippet gets two lines and ends in "See more" when it does not fit, the way the
        // feed marks a story that carries on.
        binding.storySummary.tag = item.id
        if (summaryText.isBlank()) {
            binding.storySummary.visibility = View.GONE
        } else {
            binding.storySummary.visibility = View.VISIBLE
            binding.storySummary.text = summaryText
            binding.storySummary.post { markSeeMore(binding.storySummary, summaryText, item.id) }
        }

        if (
            content.backgroundUrl.isEmpty() ||
            content.backgroundUrl == "null" ||
            content.backgroundUrl.contains(".rss")
        ) {
            binding.storyPic.visibility = View.GONE
        } else {
            binding.storyPic.visibility = View.VISIBLE
            binding.storyPic.load(content.backgroundUrl) {
                crossfade(true)
                crossfade(500)
            }
        }

        updateSaveIcon(binding.saveButton, bookmarked)
        binding.saveButton.setOnClickListener {
            appScope.launch {
                repository.bookmarkArticle(item.id, !bookmarked)
                bookmarked = !bookmarked
                withContext(Dispatchers.Main) {
                    updateSaveIcon(binding.saveButton, bookmarked)
                }
            }
        }

        binding.shareButton.setOnClickListener {
            context.safeShareIntent(content.link, content.title)
        }

        binding.moreButton.setOnClickListener { anchor ->
            showMoreMenu(anchor, repository, item.id, content.link, content.title, bookmarked) {
                bookmarked = it
                updateSaveIcon(binding.saveButton, bookmarked)
            }
        }

        binding.root.setOnClickListener {
            if (prefs.openInBrowser.getValue()) {
                view.context.launchView(content.link)
            } else {
                appScope.launch {
                    val isOffline = prefs.offlineReader.getValue()
                    withContext(Dispatchers.Main) {
                        if (isOffline) {
                            view.context.safeStartActivity(
                                MainActivity.navigateIntent(
                                    view.context,
                                    "${Routes.ARTICLE_VIEW}/${item.id}"
                                )
                            )
                        } else {
                            openLinkInCustomTab(
                                context,
                                content.link
                            )
                        }
                    }
                }
            }
        }

        // The colours the page handed down, used as given. This used to swap in the app's fixed
        // card palette here, which is why the stories never followed his accent while the rest of
        // the app did.
        theme ?: return
        val primary = theme.get(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal)
        val secondary = theme.get(CardTheme.Colors.TEXT_COLOR_SECONDARY.ordinal)
        binding.storyTitle.setTextColor(primary)
        binding.storySource.setTextColor(secondary)
        binding.storyDate.setTextColor(secondary)
        binding.storySummary.setTextColor(secondary)
        binding.shareButton.iconTint = ColorStateList.valueOf(primary)
        binding.saveButton.iconTint = ColorStateList.valueOf(primary)
        binding.moreButton.iconTint = ColorStateList.valueOf(primary)
        // The hairline around the card follows the same palette, at the faint weight the shape
        // drawable has always drawn it.
        binding.root.backgroundTintList =
            ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(
                    theme.get(CardTheme.Colors.CARD_STROKE.ordinal),
                    0x22,
                )
            )
    }

    /**
     * The time the feed prints beside the source: "12m", "3h", "2d", and the date once a story is
     * more than a week old.
     */
    private fun shortTime(context: Context, millis: Long): String {
        if (millis <= 0L) return ""
        val minutes = (System.currentTimeMillis() - millis) / 60_000L
        return when {
            minutes < 1L -> context.getString(R.string.date_ago_now)
            minutes < 60L -> context.getString(R.string.time_short_minutes, minutes)
            minutes < 60L * 24L -> context.getString(R.string.time_short_hours, minutes / 60L)
            minutes < 60L * 24L * 7L ->
                context.getString(R.string.time_short_days, minutes / (60L * 24L))

            else -> DateFormat.getMediumDateFormat(context).format(Date(millis))
        }
    }

    /**
     * Cuts the snippet where the second line runs out and puts "See more" in its place. Runs after
     * the text has been laid out, and only for the story that is still bound to the view.
     */
    private fun markSeeMore(summary: TextView, text: String, itemId: String) {
        if (summary.tag != itemId) return
        val layout = summary.layout ?: return
        val lastLine = summary.lineCount - 1
        if (lastLine < 0 || layout.getEllipsisCount(lastLine) == 0) return

        val visible = layout.getLineEnd(lastLine).coerceIn(0, text.length)
        val cut = text.substring(0, visible).trimEnd().trimEnd('…', '.', ',', '،', ' ')
        if (cut.isEmpty()) return

        val more = summary.context.getString(R.string.see_more)
        val spanned = SpannableString("$cut… $more")
        spanned.setSpan(
            StyleSpan(Typeface.BOLD),
            cut.length + 2,
            spanned.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        summary.setText(spanned, TextView.BufferType.SPANNABLE)
    }

    /** The overflow the feed puts at the end of the source row. */
    private fun showMoreMenu(
        anchor: View,
        repository: ArticleRepository,
        itemId: String,
        link: String,
        title: String,
        bookmarked: Boolean,
        onBookmarkChanged: (Boolean) -> Unit,
    ) {
        val context = anchor.context
        val popup = PopupMenu(context, anchor)
        popup.menu.add(0, OPEN_IN_BROWSER, 0, context.getString(R.string.open_in_browser))
        popup.menu.add(
            0,
            TOGGLE_BOOKMARK,
            1,
            context.getString(if (bookmarked) R.string.bookmark_remove else R.string.bookmark)
        )
        popup.menu.add(0, SHARE, 2, context.getString(R.string.share))
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                OPEN_IN_BROWSER -> context.launchView(link)
                SHARE -> context.safeShareIntent(link, title)
                TOGGLE_BOOKMARK -> {
                    val next = !bookmarked
                    appScope.launch {
                        repository.bookmarkArticle(itemId, next)
                        withContext(Dispatchers.Main) { onBookmarkChanged(next) }
                    }
                }
            }
            true
        }
        popup.show()
    }

    private fun updateSaveIcon(button: MaterialButton, bookmarked: Boolean) {
        if (bookmarked) {
            button.setIconResource(R.drawable.ic_heart_fill)
        } else {
            button.setIconResource(R.drawable.ic_heart)
        }
    }

    private const val OPEN_IN_BROWSER = 1
    private const val TOGGLE_BOOKMARK = 2
    private const val SHARE = 3
}
