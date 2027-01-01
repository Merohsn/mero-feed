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

package com.saulhdev.feeder.ui.page

import android.content.Context
import android.util.SparseIntArray
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.saulhdev.feeder.MainActivity
import com.saulhdev.feeder.NeoApp
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.db.models.FeedItem
import com.saulhdev.feeder.data.entity.MenuItem
import com.saulhdev.feeder.data.prayer.PrayerTimesRepository
import com.saulhdev.feeder.data.weather.WeatherCode
import com.saulhdev.feeder.data.weather.WeatherData
import com.saulhdev.feeder.data.weather.WeatherRepository
import com.saulhdev.feeder.data.weather.WeatherState
import com.saulhdev.feeder.manager.localrss.SyncRestClient
import com.saulhdev.feeder.ui.feed.FeedAdapter
import com.saulhdev.feeder.ui.navigation.Routes
import com.saulhdev.feeder.ui.theme.CardTheme
import com.saulhdev.feeder.ui.views.DialogMenu
import com.saulhdev.feeder.ui.views.FilterBottomSheet
import com.saulhdev.feeder.ui.weather.WeatherDialogHelper
import com.saulhdev.feeder.utils.ApplicationCoroutineScope
import com.saulhdev.feeder.utils.LinearLayoutManagerWrapper
import com.saulhdev.feeder.utils.crash.CrashReporter
import com.saulhdev.feeder.utils.extensions.safeStartActivity
import com.saulhdev.feeder.utils.matchesQuery
import com.saulhdev.feeder.viewmodels.ArticleListViewModel
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.koin.core.component.KoinComponent
import org.koin.java.KoinJavaComponent.inject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * How long a burst of list updates is allowed to gather before the page redraws for it. A sync
 * updates the list once per feed; without this, every one of those updates redrew the cards and
 * the stories, which is what made a refresh feel slow.
 */
private const val RENDER_COALESCE_MS = 250L

/** The five prayers in the order the weather card lists them. Sunrise is not a prayer. */
private val PRAYER_LABELS =
    listOf(
        R.string.prayer_fajr,
        R.string.prayer_dhuhr,
        R.string.prayer_asr,
        R.string.prayer_maghrib,
        R.string.prayer_isha,
    )

/** How many sources a pull refreshes: the ones behind the stories in front of him. */
private const val PULL_SOURCE_LIMIT = 24

/** How often the card asks for a new reading while the page is on screen. */
private const val WEATHER_REFRESH_INTERVAL_MS = 15 * 60 * 1000L

/**
 * How much of the accent the page's own surfaces carry. The page gets a trace, the cards get
 * enough to read as tinted: at these amounts the text on both stays well above the contrast
 * the theme's own text colours are chosen for, in light and in dark.
 */
private const val PAGE_TINT = 0.06f
private const val CARD_TINT = 0.12f

/**
 * The feed page: header, search, weather card, the card row, the stories, the empty state, the
 * refresh and the way back to the top.
 *
 * This is the page in both places it appears. The app shows it inside its own screen and the
 * launcher's side pane shows the same view in its window, so the two cannot drift: there is one
 * header, one search, one row of cards and one list, and both hosts draw them.
 *
 * Everything the page needs comes from the same view model, repositories and preferences the app
 * already uses, so a story marked read in one place is read in the other.
 */
class FeedPageView(context: Context) : FrameLayout(context), KoinComponent {
    private val viewModel: ArticleListViewModel by inject(ArticleListViewModel::class.java)
    private val syncClient: SyncRestClient by inject(SyncRestClient::class.java)
    private val appScope: ApplicationCoroutineScope by inject(ApplicationCoroutineScope::class.java)
    private val weatherRepo: WeatherRepository by inject(WeatherRepository::class.java)
    private val prayerRepo: PrayerTimesRepository by inject(PrayerTimesRepository::class.java)
    private val prefs: FeedPreferences by inject(FeedPreferences::class.java)

    private val pageScope = CoroutineScope(Dispatchers.IO) + CoroutineName("FeedPageView")
    private val mainScope = CoroutineScope(Dispatchers.Main)

    private lateinit var adapter: FeedAdapter
    private lateinit var recyclerView: RecyclerView

    /**
     * The weather card, as the first item of the feed rather than part of the app bar.
     *
     * It used to sit in the collapsing bar, where a drag that started on it moved nothing: the
     * card covers most of the top of the page, so most drags start there, and the list under it
     * never saw them. As a list item it scrolls up and away with the stories and a drag on it
     * scrolls the feed, which is the rule he has stated twice.
     *
     * Null only if the card could not be built at all, in which case the feed still opens without
     * it. Build 2048 died on launch because the card was inflated into a list that had no
     * LayoutManager yet; see [inflateWeatherCard].
     */
    private var weatherCard: View? = null
    private lateinit var emptyState: View
    private lateinit var searchInput: EditText
    private lateinit var titleView: TextView
    private lateinit var fab: FloatingActionButton

    // What the page holds right now: both lists as they arrive, the text in the search field and
    // whether it is showing saved stories. The list is filtered from these.
    private var latestArticles: List<FeedItem> = emptyList()
    private var latestBookmarks: List<FeedItem> = emptyList()
    private var query: String = ""
    private var bookmarkVisible = false
    private var bookmarkJob: Job? = null
    private var syncing = false

    /** Whether the way back to the top is showing, so the scroll listener does not fight itself. */
    private var fabShown = false

    /** The render waiting for the current burst of updates to settle. */
    private var renderJob: Job? = null

    /** False until the page has drawn a list once, so the first draw is not held back. */
    private var hasRendered = false

    /** The stories the list is showing, so a pull knows which sources are in front of him. */
    private var shownArticles: List<FeedItem> = emptyList()

    /** The last reading drawn, so the card can say how old it is, failed refresh or not. */
    private var lastWeather: WeatherData? = null

    /** Whether the last attempt to refresh failed, so the card can say that instead of pretending. */
    private var weatherRefreshFailed = false

    /**
     * Failures already written to the crash area, so one broken row does not fill it.
     *
     * Declared above the init block on purpose. Kotlin assigns fields in the order they are
     * written, so a field written below the init block is still null while the constructor runs,
     * and this one is read from inside the constructor: the row is added to the list there, and
     * the guard writes the failure down there. A null recorder is what closed 2029 and 2030: the
     * guard caught the row's failure, then died on its own field, so the app stopped and the real
     * reason was never written.
     */
    private val rowFailuresRecorded = mutableSetOf<String>()

    private var pageTheme: SparseIntArray = CardTheme.defaultLightThemeColors

    /**
     * The context every part of the page is inflated with.
     *
     * The launcher's window hands over a context made from the service's configuration, which
     * carries no Material theme, and Material views refuse to inflate under a theme that is not
     * Material: that is what crashed the pane. Inflating the page with the app's own theme fixes
     * it for every Material view inside, including the ones the list creates later, because they
     * inherit the context of the views they are added to.
     */
    private val inflaterContext: Context = ContextThemeWrapper(context, R.style.AppTheme)

    init {
        LayoutInflater.from(inflaterContext).inflate(R.layout.view_feed_page, this, true)
        // The page itself takes the focus on open, so the search field does not pull the keyboard
        // up when the app or the pane appears. It takes focus when he taps it, and not before.
        findViewById<View>(R.id.feed_page_root).apply {
            isFocusableInTouchMode = true
            requestFocus()
        }
        pageTheme = themeForPrefs()
        initHeader()
        initSearchBar()
        initList()
        initWeather()
        initInsets()
        initHeaderPlacement()

        pageScope.launch {
            viewModel.articleListState.collect { state ->
                latestArticles = state.articles
                syncing = state.isSyncing
                // The spinner is the pull's own work now, not every pass the app runs: a
                // background refresh of a hundred and ninety five sources used to turn it for
                // minutes, which is what he reported.
                scheduleRender()
            }
        }
        pageScope.launch {
            viewModel.bookmarksState.collect { state ->
                latestBookmarks = state.bookmarkedArticles
                scheduleRender()
            }
        }
    }

    private fun swipe(): SwipeRefreshLayout = findViewById(R.id.swipe_to_refresh)

    /** The spinner only turns over when the state really changes, not once per update. */
    private fun setRefreshing(refreshing: Boolean) {
        if (swipe().isRefreshing != refreshing) {
            swipe().isRefreshing = refreshing
        }
    }

    /**
     * Draws the page once for a burst of updates instead of once per update.
     *
     * A sync writes its feeds one at a time, and each write reaches the page as a new list, so a
     * refresh used to redraw the cards and the stories a hundred and sixty odd times. The last
     * state still wins, and the first draw is immediate, so nothing is lost and the page is never
     * left blank while the burst settles.
     */
    private fun scheduleRender() {
        renderJob?.cancel()
        val first = !hasRendered
        renderJob =
            pageScope.launch {
                if (!first) delay(RENDER_COALESCE_MS)
                mainScope.launch {
                    hasRendered = true
                    renderList()
                }
            }
    }

    private fun themeForPrefs(): SparseIntArray {
        val theme = prefs.appTheme.getValue()
        return when {
            theme.nightMode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM && theme.blackOnDark ->
                CardTheme.getThemeBySystem(context, true)

            theme.nightMode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM ->
                CardTheme.getThemeBySystem(context, false)

            theme.nightMode == AppCompatDelegate.MODE_NIGHT_YES && theme.blackOnDark ->
                CardTheme.defaultBlackThemeColors

            theme.nightMode == AppCompatDelegate.MODE_NIGHT_YES ->
                CardTheme.defaultDarkThemeColors

            else -> CardTheme.defaultLightThemeColors
        }
    }

    /** Lets a host with its own palette, the launcher's pane, hand it to the cards. */
    fun setPageTheme(theme: SparseIntArray) {
        // A host that hands over the same colours again must not make the page redraw for nothing.
        if (::adapter.isInitialized && sameColors(theme, pageTheme)) return
        pageTheme = theme
        if (::adapter.isInitialized) {
            adapter.setTheme(theme)
            applyThemeToChrome()
            applyPageColors()
            renderPrayerTimes()
        }
    }

    private fun sameColors(a: SparseIntArray, b: SparseIntArray): Boolean =
        CardTheme.Colors.entries.all { a.get(it.ordinal) == b.get(it.ordinal) }

    /** One colour out of the palette the page is drawn with. */
    private fun color(key: CardTheme.Colors): Int = pageTheme.get(key.ordinal)

    /** A surface of the scheme carried toward the accent, so a surface is tinted, not grey. */
    private fun tinted(base: Int, amount: Float): Int =
        androidx.core.graphics.ColorUtils.blendARGB(
            base,
            color(CardTheme.Colors.ACCENT_COLOR),
            amount,
        )

    /**
     * The same frame on every card the page draws: the accent for the outline, the scheme's card
     * surface for the fill, one radius, one weight, so the weather card and the mini cards read as
     * one family.
     *
     * The outline is the accent on purpose. If it comes out grey, the palette never reached the
     * page; if it comes out his colour, it did.
     */
    private fun frameCard(card: MaterialCardView) {
        val density = resources.displayMetrics.density
        card.radius = 28 * density
        card.strokeWidth = (2 * density).toInt().coerceAtLeast(1)
        card.strokeColor = color(CardTheme.Colors.ACCENT_COLOR)
        card.setCardBackgroundColor(tinted(color(CardTheme.Colors.CARD_BG), CARD_TINT))
    }

    /** The faint hairline every card on the page is outlined with, at the weight it always had. */
    private fun hairline(): Int =
        androidx.core.graphics.ColorUtils.setAlphaComponent(
            pageTheme.get(CardTheme.Colors.CARD_STROKE.ordinal),
            0x22,
        )

    /**
     * A pull refreshes what he can see.
     *
     * It used to force a pass over every source he has, and the spinner was tied to that pass, so
     * a pull spun for minutes on a list of a hundred and ninety five. Now the sources behind the
     * stories on the page are fetched first and the spinner clears when they are done; everything
     * else follows in a background pass that nothing waits for.
     *
     * The work runs on the app's scope rather than the page's: closing the pane mid-pull should
     * not cut a sync in half.
     */
    fun refresh() {
        val visible =
            shownArticles.map { it.article.feedId }.distinct().take(PULL_SOURCE_LIMIT)
        appScope.launch {
            if (visible.isEmpty()) {
                // Nothing on the page yet, so there is nothing to put first: fetch everything.
                runCatching { syncClient.syncAllFeeds(forceNetwork = true) }
                mainScope.launch { setRefreshing(false) }
                return@launch
            }
            runCatching { syncClient.syncVisibleFeeds(visible) }
            mainScope.launch { setRefreshing(false) }
            // The rest of his sources, from behind him, with the ones just fetched left alone.
            runCatching { syncClient.syncAllFeeds(forceNetwork = false) }
        }
        // A pull is him asking for what is on the page to be current, and the weather is on the
        // page: it is the gesture he reaches for when the card looks stuck, so it renews that too
        // rather than leaving the card to wait for its own hour.
        weatherRepo.refreshWeather(force = true)
    }

    /** Insets the page's own bars, so both hosts leave the system bars alone in the same way. */
    fun applyInsets(top: Int, bottom: Int, left: Int, right: Int) {
        if (!::recyclerView.isInitialized) return
        findViewById<View>(R.id.app_bar)?.updatePadding(top = top)
        recyclerView?.updatePadding(left = left, right = right, bottom = bottom)
        fab?.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            val density = context.resources.displayMetrics.density
            bottomMargin = (64 * density).toInt() + bottom
            rightMargin = (24 * density).toInt() + right
        }
    }

    /**
     * The page leaves room for the system bars itself, so it is right in the app's screen and in
     * the launcher's window without either host arranging it.
     */
    private fun initInsets() {
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(this) { _, windowInsets ->
            val bars =
                windowInsets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                        androidx.core.view.WindowInsetsCompat.Type.displayCutout()
                )
            applyInsets(bars.top, bars.bottom, bars.left, bars.right)
            windowInsets
        }
        addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    androidx.core.view.ViewCompat.requestApplyInsets(v)
                }

                override fun onViewDetachedFromWindow(v: View) {}
            }
        )
    }

    /**
     * Puts the list exactly under the header, measured rather than assumed.
     *
     * The bar's height and the list's top disagreed on his phone: the list was placed under the
     * search bar, so the weather card was drawn across it. Every number here comes from views that
     * are laid out: the header's own content, the bar's padding, and the gap between the bar's
     * bottom and the list's top. The bar is given exactly the height of what it holds, and any gap
     * left over is applied to the list. Both steps are idempotent, so a bigger system font, a
     * rotation or a new inset is measured again instead of being remembered.
     *
     * This is why the first frame used to show the card over the search bar: the list was placed
     * before the header's final height was known, and only a later layout (a refresh) put it
     * right. Now the placement runs as soon as the header is laid out, and the card is only shown
     * once that has happened.
     */
    private fun initHeaderPlacement() {
        val appBar = findViewById<View>(R.id.app_bar)
        val content = findViewById<View>(R.id.header_content)
        if (appBar != null && content != null) {
            val align =
                View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignHeaderAndList() }
            appBar.addOnLayoutChangeListener(align)
            content.addOnLayoutChangeListener(align)
        }
        // The card is out of sight until the header has been placed, so no frame can show it drawn
        // across the search bar. A card the weather switch has already hidden stays hidden.
        weatherCardOrNull()?.let { if (it.visibility == View.VISIBLE) it.visibility = View.INVISIBLE }
        post { alignHeaderAndList() }
    }

    /** The bar height the gap was last measured at: measured once per size, never per scroll. */
    private var headerGapFor = -1

    private fun alignHeaderAndList() {
        val appBar = findViewById<View>(R.id.app_bar)
        val content = findViewById<View>(R.id.header_content)
        if (appBar == null || content == null) {
            showWeatherCard()
            return
        }
        val list = swipe()
        val wanted = content.height + appBar.paddingTop + appBar.paddingBottom
        if (wanted > 0 && appBar.height != wanted) {
            appBar.updateLayoutParams { height = wanted }
            return
        }
        if (headerGapFor != appBar.height) {
            headerGapFor = appBar.height
            val gap = appBar.bottom - list.top
            val limit = (200 * resources.displayMetrics.density).toInt()
            list.translationY = if (gap in -limit..limit) gap.toFloat() else 0f
        }
        showWeatherCard()
    }

    /** Undoes the wait-for-the-header invisibility, and leaves the weather switch's own hiding alone. */
    private fun showWeatherCard() {
        val card = weatherCardOrNull() ?: return
        if (card.visibility == View.INVISIBLE) card.visibility = View.VISIBLE
    }

    fun destroy() {
        bookmarkJob?.cancel()
        pageScope.cancel()
        mainScope.cancel()
    }

    private fun initHeader() {
        titleView = findViewById(R.id.header_title)
        titleView.text = context.getString(R.string.app_name)
        applyThemeToChrome()

        val toggle = findViewById<MaterialButton>(R.id.header_bookmark)
        toggle.isChecked = bookmarkVisible
        toggle.setOnClickListener {
            bookmarkJob?.cancel()
            bookmarkVisible = !bookmarkVisible
            toggle.isChecked = bookmarkVisible
            updateToggleColor(toggle, bookmarkVisible)
            titleView.text =
                context.getString(
                    if (bookmarkVisible) R.string.title_bookmarks else R.string.app_name
                )
            renderList()
        }

        findViewById<MaterialButton>(R.id.header_filter).setOnClickListener {
            FilterBottomSheet.show(inflaterContext, true)
        }

        findViewById<MaterialButton>(R.id.header_settings).setOnClickListener { anchor ->
            openMenu(anchor)
        }
    }

    private fun applyThemeToChrome() {
        val textColor = pageTheme.get(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal)
        if (::titleView.isInitialized) {
            titleView.setTextColor(textColor)
        }
        // The page's own controls carry the accent, so the colour is visible on the page itself
        // and not only in the frame around the cards.
        val accent = color(CardTheme.Colors.ACCENT_COLOR)
        findViewById<MaterialButton>(R.id.header_settings).iconTint =
            android.content.res.ColorStateList.valueOf(accent)
        findViewById<MaterialButton>(R.id.header_filter).iconTint =
            android.content.res.ColorStateList.valueOf(accent)
        findViewById<MaterialButton>(R.id.header_bookmark).iconTint =
            android.content.res.ColorStateList.valueOf(accent)

        val secondary = color(CardTheme.Colors.TEXT_COLOR_SECONDARY)
        findViewById<TextView>(R.id.overlay_search_input)?.apply {
            setTextColor(textColor)
            setHintTextColor(secondary)
        }
        findViewById<ImageButton>(R.id.overlay_search_clear)?.imageTintList =
            android.content.res.ColorStateList.valueOf(secondary)
        // The search bar is framed like the cards under it, so the top of the page is one family.
        (findViewById<View>(R.id.overlay_search_card) as? MaterialCardView)?.let { card ->
            frameCard(card)
        }
        findViewById<TextView>(R.id.feed_empty_title)?.setTextColor(textColor)
        findViewById<TextView>(R.id.feed_empty_body)?.setTextColor(secondary)
        findViewById<MaterialButton>(R.id.header_bookmark)?.let { toggle ->
            updateToggleColor(toggle, bookmarkVisible)
        }
    }

    /**
     * The page's own surfaces and the weather card, on the same palette as the stories: the page
     * background, the card fills and the hairline all come from the one set of colours, so the top
     * of the page and the list under it cannot disagree.
     */
    private fun applyPageColors() {
        val background = tinted(color(CardTheme.Colors.OVERLAY_BG), PAGE_TINT)
        findViewById<View>(R.id.feed_page_root)?.setBackgroundColor(background)
        findViewById<View>(R.id.recycler)?.setBackgroundColor(background)

        // These two are plain views, so they take their colours from the app's theme, and that
        // theme is Material's dynamic one: the wallpaper's palette. That is where a blue button
        // and a blue spinner came from on a page whose accent is purple. They take the page's
        // colours now, like everything else on it.
        if (::fab.isInitialized) {
            fab.backgroundTintList =
                android.content.res.ColorStateList.valueOf(
                    tinted(color(CardTheme.Colors.CARD_BG), CARD_TINT)
                )
            fab.imageTintList =
                android.content.res.ColorStateList.valueOf(color(CardTheme.Colors.ACCENT_COLOR))
        }
        swipe().setColorSchemeColors(color(CardTheme.Colors.ACCENT_COLOR))

        val weather = weatherCardOrNull() ?: return
        (weather as? MaterialCardView)?.let { card -> frameCard(card) }
        weather.findViewById<TextView>(R.id.weather_city_text)
            ?.setTextColor(color(CardTheme.Colors.TEXT_COLOR_PRIMARY))
        weather.findViewById<TextView>(R.id.weather_temp_text)
            ?.setTextColor(color(CardTheme.Colors.TEXT_COLOR_PRIMARY))
        weather.findViewById<TextView>(R.id.weather_range_text)
            ?.setTextColor(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
        weather.findViewById<TextView>(R.id.weather_desc_text)
            ?.setTextColor(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
        weather.findViewById<TextView>(R.id.weather_humidity_text)
            ?.setTextColor(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
        weather.findViewById<TextView>(R.id.weather_wind_text)
            ?.setTextColor(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
        weather.findViewById<ImageView>(R.id.weather_location_icon)?.imageTintList =
            android.content.res.ColorStateList.valueOf(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
    }

    /**
     * The saved toggle sits on the accent when it is on, so its icon takes the surface colour:
     * an accent icon on an accent background would vanish. It used to take a fixed purple that
     * was not his at all.
     */
    private fun updateToggleColor(button: MaterialButton, isChecked: Boolean) {
        button.backgroundTintList =
            android.content.res.ColorStateList.valueOf(
                if (isChecked) {
                    color(CardTheme.Colors.ACCENT_COLOR)
                } else {
                    android.graphics.Color.TRANSPARENT
                }
            )
        button.iconTint =
            android.content.res.ColorStateList.valueOf(
                if (isChecked) {
                    color(CardTheme.Colors.CARD_BG)
                } else {
                    color(CardTheme.Colors.ACCENT_COLOR)
                }
            )
    }

    private fun openMenu(anchor: View) {
        val popup = DialogMenu(anchor)
        popup.show(menuItems()) {
            popup.dismiss()
            when (it.id) {
                "config" -> mainScope.launch {
                    anchor.context.safeStartActivity(
                        MainActivity.navigateIntent(anchor.context, "${Routes.MAIN}/1")
                    )
                }

                "reload" -> {
                    recyclerView.recycledViewPool.clear()
                    refresh()
                }

                "restart" -> {
                    val application: NeoApp by inject(NeoApp::class.java)
                    application.restart(false)
                }
            }
        }
    }

    private fun menuItems(): List<MenuItem> =
        listOf(
            MenuItem(R.drawable.ic_arrow_clockwise, R.string.action_reload, 0, "reload"),
            MenuItem(R.drawable.ic_gear, R.string.title_settings, 2, "config"),
            MenuItem(R.drawable.ic_power, R.string.action_restart, 2, "restart"),
        )

    private fun initSearchBar() {
        searchInput = findViewById(R.id.overlay_search_input)
        val clear = findViewById<ImageButton>(R.id.overlay_search_clear)
        searchInput.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(
                    text: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) = Unit

                override fun onTextChanged(
                    text: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                ) = Unit

                override fun afterTextChanged(text: android.text.Editable?) {
                    query = text?.toString().orEmpty()
                    clear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                    renderList()
                }
            }
        )
        clear.setOnClickListener { searchInput.setText("") }
        searchInput.clearFocus()
    }

    private fun initWeather() {
        val weatherView = weatherCardOrNull() ?: return

        pageScope.launch {
            prefs.weatherProvider.get().collect { enabled ->
                mainScope.launch {
                    weatherView.visibility = if (enabled) View.VISIBLE else View.GONE
                }
            }
        }

        // The prayer times follow the method he picks, and they move on by themselves as the day
        // does, without waiting for the next weather reading to change.
        pageScope.launch {
            prefs.prayerMethod.get().collect {
                mainScope.launch { renderPrayerTimes() }
            }
        }
        pageScope.launch {
            while (true) {
                delay(60_000L)
                mainScope.launch {
                    // The reading does not change on its own, but its age does, and the next
                    // prayer moves on the same clock.
                    renderWeatherAge()
                    renderPrayerTimes()
                }
            }
        }
        // A reading that is only ever asked for on a resume sits there for days when the resume
        // does not come: the pane does not always report one, and the app can stay in the
        // background. So the card asks on a clock as well. The repository's own hour cache means
        // this reaches the network at most once an hour, which is what the provider asks for.
        pageScope.launch {
            while (true) {
                delay(WEATHER_REFRESH_INTERVAL_MS)
                weatherRepo.refreshWeather(force = false)
            }
        }

        pageScope.launch {
            weatherRepo.weatherState.collect { state ->
                mainScope.launch {
                    renderPrayerTimes()
                    if (!prefs.weatherProvider.getValue()) {
                        weatherView.visibility = View.GONE
                        return@launch
                    }
                    when (state) {
                        is WeatherState.Success -> {
                            val weather = state.weather
                            lastWeather = weather
                            weatherRefreshFailed = false
                            weatherView.visibility = View.VISIBLE
                            weatherView.findViewById<TextView>(R.id.weather_city_text)?.text =
                                weather.cityName
                            weatherView.findViewById<TextView>(R.id.weather_range_text)?.text =
                                context.getString(
                                    R.string.weather_max_min,
                                    "${weather.maxTemp.roundToInt()}${weather.unit}",
                                    "${weather.minTemp.roundToInt()}${weather.unit}",
                                )
                            weatherView
                                .findViewById<ImageView>(R.id.weather_condition_icon)
                                ?.setImageResource(
                                    WeatherCode.getIconRes(weather.weatherCode, weather.isDay)
                                )
                            weatherView.findViewById<TextView>(R.id.weather_temp_text)?.text =
                                "${weather.temperature.roundToInt()}${weather.unit}"
                            weatherView
                                .findViewById<TextView>(R.id.weather_desc_text)
                                ?.setText(WeatherCode.getDescriptionRes(weather.weatherCode))
                            weatherView.findViewById<TextView>(R.id.weather_humidity_text)?.text =
                                "${weather.humidity}%"
                            weatherView.findViewById<TextView>(R.id.weather_wind_text)?.text =
                                "${weather.windSpeed.roundToInt()} km/h"
                            weatherView.findViewById<View>(R.id.weather_progress)?.visibility =
                                View.GONE
                            weatherView.setOnClickListener {
                                WeatherDialogHelper.showDetails(context, weather, weatherView)
                            }
                            renderWeatherAge()
                        }

                        is WeatherState.Loading -> {
                            if (weatherView.visibility == View.VISIBLE) {
                                weatherView.findViewById<View>(R.id.weather_progress)?.visibility =
                                    View.VISIBLE
                            }
                        }

                        is WeatherState.Error -> {
                            weatherView.findViewById<View>(R.id.weather_progress)?.visibility =
                                View.GONE
                            weatherRefreshFailed = true
                            weatherView.setOnClickListener {
                                weatherRepo.refreshWeather(force = true)
                            }
                            renderWeatherAge()
                        }

                        is WeatherState.LocationPermissionRequired -> {
                            weatherView.visibility = View.VISIBLE
                            weatherView
                                .findViewById<TextView>(R.id.weather_city_text)
                                ?.setText(R.string.weather_location_permission_required)
                            weatherView.findViewById<TextView>(R.id.weather_temp_text)?.text = "--"
                            weatherView
                                .findViewById<TextView>(R.id.weather_desc_text)
                                ?.setText(R.string.weather_enable_location)
                            weatherView.findViewById<View>(R.id.weather_progress)?.visibility =
                                View.GONE
                            weatherView
                                .findViewById<TextView>(R.id.weather_updated_text)
                                ?.visibility = View.GONE
                            weatherView.setOnClickListener {
                                val intent =
                                    android.content.Intent(context, MainActivity::class.java).apply {
                                        flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                context.startActivity(intent)
                            }
                        }

                        is WeatherState.Idle -> {
                            weatherRepo.refreshWeather(false)
                        }
                    }
                }
            }
        }

        initPrayerBlock(weatherView)

        // The card's own refresh button: the reading he can see, renewed when he asks rather
        // than when the hour is up. Its tint is set here rather than in the layout so it follows
        // the palette the page is drawn with.
        weatherView.findViewById<ImageButton>(R.id.weather_refresh)?.apply {
            imageTintList =
                android.content.res.ColorStateList.valueOf(
                    color(CardTheme.Colors.TEXT_COLOR_SECONDARY)
                )
            setOnClickListener { weatherRepo.refreshWeather(force = true) }
        }

        // A page that has just been built is a page he is looking at, in the app or in the pane.
        // Ask once here rather than waiting for a resume that may not come.
        weatherRepo.refreshWeather(force = false)
    }

    /**
     * Says how old the reading on the card is, or that the last attempt to renew it failed.
     *
     * A card that shows numbers without saying when they were taken cannot be told apart from a
     * card that stopped working: that is exactly how a reading from days ago sat there looking
     * current. The age moves on every minute by itself, so a card that has stopped renewing says
     * so without him having to guess.
     */
    private fun renderWeatherAge() {
        val view = weatherCardOrNull() ?: return
        val ageView = view.findViewById<TextView>(R.id.weather_updated_text) ?: return
        val weather = lastWeather
        if (weather == null) {
            ageView.visibility = View.GONE
            return
        }
        ageView.visibility = View.VISIBLE
        val age =
            weatherAgeText(
                (System.currentTimeMillis() - weather.lastUpdatedMillis).coerceAtLeast(0L)
            )
        ageView.text =
            when {
                // A failed attempt keeps the reading, so it has to say how old what he is looking
                // at is: a card that only says it could not refresh hides the thing that matters.
                weatherRefreshFailed -> context.getString(R.string.weather_refresh_failed, age)
                // The reading came from the other source because his own would not answer: name
                // it, so a fallback is never passed off as his choice.
                weather.sourceName.isNotBlank() ->
                    context.getString(R.string.weather_from_source, weather.sourceName, age)
                else -> age
            }
    }

    /**
     * "Just now", "12 min ago", "3 h ago", "2 d ago", and the same in Arabic, which needs a
     * different word for the count: one, two, three to ten, and eleven and up all take a different
     * form, so these are plurals rather than strings.
     */
    private fun weatherAgeText(ageMillis: Long): String {
        val minutes = ageMillis / 60_000L
        val res = context.resources
        return when {
            minutes < 2L -> context.getString(R.string.weather_updated_now)
            minutes < 60L -> {
                val count = minutes.toInt()
                res.getQuantityString(R.plurals.weather_updated_minutes, count, count)
            }
            minutes < 48L * 60L -> {
                val count = (minutes / 60L).toInt()
                res.getQuantityString(R.plurals.weather_updated_hours, count, count)
            }
            else -> {
                val count = (minutes / (24L * 60L)).toInt()
                res.getQuantityString(R.plurals.weather_updated_days, count, count)
            }
        }
    }

    /**
     * The prayer times inside the weather card: the next one named above, today's five below it.
     *
     * The five columns are built once and then only re-labelled, so a change of method or a
     * passing hour does not rebuild the card. The whole block opens the prayer screen, which is
     * where the month table and the calculation method live.
     */
    private fun initPrayerBlock(weatherView: View) {
        val block = weatherView.findViewById<View>(R.id.weather_prayer_block) ?: return
        val row = weatherView.findViewById<LinearLayout>(R.id.weather_prayer_row) ?: return
        if (row.childCount == 0) {
            for (labelRes in PRAYER_LABELS) {
                val column =
                    LayoutInflater.from(inflaterContext)
                        .inflate(R.layout.item_weather_prayer, row, false)
                column.findViewById<TextView>(R.id.weather_prayer_name)?.text =
                    context.getString(labelRes)
                row.addView(column)
            }
        }
        block.setOnClickListener {
            runCatching {
                context.safeStartActivity(MainActivity.navigateIntent(context, Routes.PRAYER))
            }.onFailure { recordRowFailure("the prayer times", it) }
        }
        renderPrayerTimes()
    }

    /**
     * What the prayer block says right now, worked out from the one place that decides it, so the
     * card and the prayer screen can never disagree. Cheap enough to run on the minute.
     */
    private fun renderPrayerTimes() {
        val weatherView = weatherCardOrNull() ?: return
        val row = weatherView.findViewById<LinearLayout>(R.id.weather_prayer_row) ?: return
        val nextView = weatherView.findViewById<TextView>(R.id.weather_prayer_next) ?: return
        val next = runCatching { prayerRepo.next() }.getOrNull()
        if (next == null) {
            // No place yet, which means the weather card has none either: say what to do, quietly.
            nextView.text = context.getString(R.string.prayer_card_no_place)
            for (index in 0 until row.childCount) {
                bindPrayerColumn(row.getChildAt(index), null, false)
            }
            return
        }
        val day = next.today
        val times = listOf(day.fajr, day.dhuhr, day.asr, day.maghrib, day.isha)
        // After Isha the next prayer is tomorrow's Fajr: the row shows today's times, so nothing
        // in it is marked and the line above says which one is coming, and that it is tomorrow.
        val nextIndex = if (next.tomorrow) -1 else PRAYER_LABELS.indexOf(next.labelRes)
        for (index in 0 until row.childCount) {
            bindPrayerColumn(
                column = row.getChildAt(index),
                time = times.getOrNull(index)?.let { clock(it) },
                next = index == nextIndex,
            )
        }
        nextView.text =
            context.getString(
                if (next.tomorrow) R.string.weather_prayer_next_tomorrow
                else R.string.weather_prayer_next,
                context.getString(next.labelRes),
                clock(next.atMillis),
            )
    }

    /** The card, once the list has built it. */
    private fun weatherCardOrNull(): View? = weatherCard

    /**
     * Builds the weather card for the feed's list.
     *
     * A RecyclerView that is asked to make a child's LayoutParams while it has no LayoutManager
     * throws, and it is the parent that is asked, not the child: that is what took 2048 down on
     * every launch, because the card was inflated before the list had a manager. The manager is
     * set first where this is called, and this sets one itself if it is ever handed a bare list,
     * so the order cannot break it again, on this page or on any other host that reuses it.
     * A card that still fails to build costs the feed its card, not the page.
     */
    private fun inflateWeatherCard(parent: RecyclerView): View? {
        if (parent.layoutManager == null) {
            parent.layoutManager =
                LinearLayoutManagerWrapper(context, LinearLayoutManager.VERTICAL, false)
        }
        return runCatching {
                LayoutInflater.from(inflaterContext)
                    .inflate(R.layout.widget_weather_header, parent, false)
            }
            .onFailure { recordRowFailure("the weather card", it) }
            .getOrNull()
    }

    /** One prayer in the row: its time, in the accent colour when it is the one coming next. */
    private fun bindPrayerColumn(column: View, time: String?, next: Boolean) {
        val name = column.findViewById<TextView>(R.id.weather_prayer_name) ?: return
        val value = column.findViewById<TextView>(R.id.weather_prayer_time) ?: return
        name.setTextColor(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
        value.setTextColor(
            if (next) color(CardTheme.Colors.ACCENT_COLOR)
            else color(CardTheme.Colors.TEXT_COLOR_PRIMARY)
        )
        if (time == null) {
            value.visibility = View.GONE
        } else {
            value.text = time
            value.visibility = View.VISIBLE
        }
    }

    private fun clock(millis: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

    private fun recordRowFailure(where: String, throwable: Throwable) {
        // Writing a failure down must never become a failure of its own.
        runCatching {
            if (rowFailuresRecorded.add(where)) {
                CrashReporter.record(where, throwable)
            }
        }
    }

    private fun initList() {
        recyclerView = findViewById(R.id.recycler)
        emptyState = findViewById(R.id.feed_empty_state)
        fab = findViewById(R.id.button_return_to_top)

        adapter = FeedAdapter()
        adapter.setTheme(pageTheme)
        recyclerView.layoutManager =
            LinearLayoutManagerWrapper(context, LinearLayoutManager.VERTICAL, false)
        // Built here rather than by the adapter's first bind, so the card exists from the moment
        // the page is put together: the weather code binds to it in the same construction. The
        // list must have its LayoutManager before this line, never after.
        weatherCard = inflateWeatherCard(recyclerView)
        weatherCard?.let { adapter.headerView = it }
        recyclerView.adapter = adapter

        fab.setOnClickListener {
            // The first item is the card row, so the cards come back into view with the stories.
            runCatching {
                fabShown = false
                fab.hide()
                recyclerView.smoothScrollToPosition(0)
            }.onFailure { recordRowFailure("the way back to the top", it) }
        }
        recyclerView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    // Shows once the cards have gone off the top, hides again at the top.
                    runCatching {
                        val down = recyclerView.computeVerticalScrollOffset() > scrollUpAt()
                        if (down != fabShown) {
                            fabShown = down
                            if (down) fab.show() else fab.hide()
                        }
                    }.onFailure { recordRowFailure("the way back to the top", it) }
                }
            }
        )
        swipe().setOnRefreshListener {
            recyclerView.recycledViewPool.clear()
            refresh()
        }
    }

    /**
     * How far down the list has to be before the way back to the top is worth showing: past the
     * header, the search and the weather card, and a little more, so it appears once all of that
     * is out of sight and not before.
     */
    private fun scrollUpAt(): Int {
        val density = resources.displayMetrics.density
        val bar = findViewById<View>(R.id.app_bar)?.height ?: 0
        val card = weatherCardOrNull()?.height ?: 0
        return (bar + card + (64 * density).toInt()).coerceAtLeast((200 * density).toInt())
    }

    /** Draws whichever list the page is showing, through the search the field holds. */
    private fun renderList() {
        val source = if (bookmarkVisible) latestBookmarks else latestArticles
        val needle = query.trim()
        val shown = if (needle.isEmpty()) source else source.filter { it.matchesQuery(needle) }
        shownArticles = shown
        adapter.replace(shown)
        val empty = shown.isEmpty() && !syncing
        emptyState.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) {
            // The card is the list's first row, so the message starts under it instead of on top
            // of it. With no stories the list cannot scroll, so the one offset stays right.
            emptyState.translationY = (weatherCardOrNull()?.height ?: 0).toFloat()
            emptyState.post { emptyState.translationY = (weatherCardOrNull()?.height ?: 0).toFloat() }
        }
    }
}
