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
import com.saulhdev.feeder.data.glance.GlanceCard
import com.saulhdev.feeder.data.glance.GlanceCardsSource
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
import kotlin.math.roundToInt

/**
 * How long a burst of list updates is allowed to gather before the page redraws for it. A sync
 * updates the list once per feed; without this, every one of those updates redrew the cards and
 * the stories, which is what made a refresh feel slow.
 */
private const val RENDER_COALESCE_MS = 250L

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
    private val glanceSource: GlanceCardsSource by inject(GlanceCardsSource::class.java)
    private val prefs: FeedPreferences by inject(FeedPreferences::class.java)

    private val pageScope = CoroutineScope(Dispatchers.IO) + CoroutineName("FeedPageView")
    private val mainScope = CoroutineScope(Dispatchers.Main)

    private lateinit var adapter: FeedAdapter
    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyState: View
    private lateinit var searchInput: EditText
    private lateinit var cardsContainer: LinearLayout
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
    private var downX = 0f
    private var downY = 0f

    /** Whether the way back to the top is showing, so the scroll listener does not fight itself. */
    private var fabShown = false

    /** The render waiting for the current burst of updates to settle. */
    private var renderJob: Job? = null

    /** False until the page has drawn a list once, so the first draw is not held back. */
    private var hasRendered = false

    /** What the five cards last said, so an update that changes nothing does not redraw them. */
    private var lastCards: List<String>? = null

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

    /**
     * The card row, as the first item of the feed list: it scrolls off the top with the stories
     * and still scrolls sideways inside the list.
     *
     * Declared above the init block, like everything else the constructor reads. Kotlin assigns
     * fields in the order they are written, so a property written below the block is still null
     * while the constructor runs, and the list is built in there: it reads this. The same
     * ordering mistake is behind the crash in 2028, 2029, 2030 and 2031.
     *
     * A `by lazy` property is two fields: the delegate is created with the other fields, and the
     * value is made on first use. So the delegate has to be above the block as well, not just the
     * property, or reading it during construction throws on a null delegate.
     */
    private val rowAdapter: RecyclerView.Adapter<RecyclerView.ViewHolder> by lazy {
        buildRowAdapter()
    }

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
        initWeather()
        initList()
        initInsets()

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
                val unread = latestArticles.count { !it.article.isRead }
                val cards =
                    runCatching { glanceSource.cards(unread, latestBookmarks.size) }
                        .getOrDefault(emptyList())
                mainScope.launch {
                    hasRendered = true
                    renderGlanceCards(cards)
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
        // A host that hands over the same colours again must not make the row redraw for nothing.
        if (::adapter.isInitialized && sameColors(theme, pageTheme)) return
        pageTheme = theme
        if (::adapter.isInitialized) {
            adapter.setTheme(theme)
            applyThemeToChrome()
            applyPageColors()
            refreshGlanceRow()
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

        val weather = findViewById<View>(R.id.weather_card) ?: return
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
        val weatherView = findViewById<View>(R.id.weather_card) ?: return

        pageScope.launch {
            prefs.weatherProvider.get().collect { enabled ->
                mainScope.launch {
                    weatherView.visibility = if (enabled) View.VISIBLE else View.GONE
                }
            }
        }

        // The prayer card follows the method he picks, and a headline's age moves on by itself:
        // both refresh the row without waiting for the next weather reading to change.
        pageScope.launch {
            prefs.prayerMethod.get().collect {
                mainScope.launch { refreshGlanceRow() }
            }
        }
        pageScope.launch {
            while (true) {
                delay(60_000L)
                mainScope.launch {
                    refreshGlanceRow()
                    // The reading does not change on its own, but its age does.
                    renderWeatherAge()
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
                    refreshGlanceRow()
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
        val view = findViewById<View>(R.id.weather_card) ?: return
        val ageView = view.findViewById<TextView>(R.id.weather_updated_text) ?: return
        val weather = lastWeather
        if (weather == null) {
            ageView.visibility = View.GONE
            return
        }
        ageView.visibility = View.VISIBLE
        ageView.text =
            if (weatherRefreshFailed) {
                context.getString(R.string.weather_refresh_failed)
            } else {
                weatherAgeText(
                    (System.currentTimeMillis() - weather.lastUpdatedMillis).coerceAtLeast(0L)
                )
            }
    }

    /**
     * "Updated just now", "Updated 12 min ago", "Updated 3 h ago", "Updated 2 d ago", and the same
     * in Arabic, which needs a different word for the count: one, two, three to ten, and eleven
     * and up all take a different form, so these are plurals rather than strings.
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

    private fun buildRowAdapter() =
        object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(
                parent: ViewGroup,
                viewType: Int,
            ): RecyclerView.ViewHolder {
                // The row is never allowed to take the page down with it. If it cannot be built,
                // the list shows the stories without it and the reason is written where he can
                // copy it from Settings.
                val row =
                    try {
                        LayoutInflater.from(inflaterContext)
                            .inflate(R.layout.view_glance_row, parent, false)
                            .also { view ->
                                cardsContainer = view.findViewById(R.id.feed_cards_container)
                                // A new row starts empty, so what was drawn before no longer counts.
                                lastCards = null
                                initRowScrolling(view.findViewById(R.id.feed_cards_row))
                                // After the list has laid the row out, not while it is laying it out.
                                view.post { refreshGlanceRow() }
                            }
                    } catch (throwable: Throwable) {
                        recordRowFailure("the card row", throwable)
                        View(parent.context).apply {
                            layoutParams = ViewGroup.LayoutParams(0, 0)
                        }
                    }
                return object : RecyclerView.ViewHolder(row) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit

            override fun getItemCount(): Int = 1
        }

    private fun recordRowFailure(where: String, throwable: Throwable) {
        // Writing a failure down must never become a failure of its own.
        runCatching {
            if (rowFailuresRecorded.add(where)) {
                CrashReporter.record(where, throwable)
            }
        }
    }

    private fun initRowScrolling(row: android.widget.HorizontalScrollView) {
        // A sideways drag belongs to the row. The launcher's panel closes itself on a horizontal
        // drag and the list takes vertical ones, so the row claims the gesture as soon as it is
        // clearly sideways rather than losing it to whatever is around it.
        row.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                }

                android.view.MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.x - downX) > kotlin.math.abs(event.y - downY)) {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }

                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            false
        }
    }

    private fun refreshGlanceRow() {
        if (!::cardsContainer.isInitialized) return
        pageScope.launch {
            val unread = latestArticles.count { !it.article.isRead }
            val cards =
                runCatching { glanceSource.cards(unread, latestBookmarks.size) }
                    .getOrDefault(emptyList())
            mainScope.launch { renderGlanceCards(cards) }
        }
    }

    private fun renderGlanceCards(cards: List<GlanceCard>) {
        if (!::cardsContainer.isInitialized) return
        // Five cards that say what the five on screen already say do not need drawing again.
        val signature =
            cards.map {
                "${it.key}|${it.label}|${it.value}|${it.secondary}|${it.badge}|" +
                    "${it.headline}|${it.articleUuid}"
            }
        if (signature == lastCards) return
        lastCards = signature
        try {
            drawGlanceCards(cards)
        } catch (throwable: Throwable) {
            recordRowFailure("the cards in the row", throwable)
        }
    }

    private fun cardShape(card: GlanceCard): String = "${card.key}|${card.headline}"

    private fun drawGlanceCards(cards: List<GlanceCard>) {
        val inflater = LayoutInflater.from(inflaterContext)
        // The same cards in the same order are updated where they are, so a headline's age moving
        // on does not send the row back to its first card.
        val sameShape =
            cardsContainer.childCount == cards.size &&
                cards.indices.all { cardsContainer.getChildAt(it).tag == cardShape(cards[it]) }
        if (!sameShape) {
            cardsContainer.removeAllViews()
            for (card in cards) {
                val view = inflater.inflate(
                    if (card.headline) {
                        R.layout.overlay_glance_news_card
                    } else {
                        R.layout.overlay_glance_card
                    },
                    cardsContainer,
                    false,
                )
                view.tag = cardShape(card)
                (view as? MaterialCardView)?.let { mini -> frameCard(mini) }
                view.findViewById<TextView>(R.id.glance_card_label)
                    .setTextColor(color(CardTheme.Colors.TEXT_COLOR_PRIMARY))
                view.findViewById<TextView>(R.id.glance_card_value)
                    .setTextColor(color(CardTheme.Colors.TEXT_COLOR_PRIMARY))
                view.findViewById<TextView>(R.id.glance_card_secondary)
                    .setTextColor(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
                view.findViewById<TextView>(R.id.glance_card_badge).apply {
                    setTextColor(color(CardTheme.Colors.TEXT_COLOR_SECONDARY))
                    backgroundTintList =
                        android.content.res.ColorStateList.valueOf(
                            androidx.core.graphics.ColorUtils.setAlphaComponent(
                                color(CardTheme.Colors.ACCENT_COLOR),
                                0x1F,
                            )
                        )
                }
                cardsContainer.addView(view)
            }
            equaliseCardHeights()
        }
        cards.forEachIndexed { index, card ->
            bindGlanceCard(cardsContainer.getChildAt(index), card)
        }
    }

    /** What one card says, and what a tap on it does. Runs on the views already in the row. */
    private fun bindGlanceCard(view: View, card: GlanceCard) {
        view.findViewById<TextView>(R.id.glance_card_label).text = card.label
        val badge = view.findViewById<TextView>(R.id.glance_card_badge)
        if (card.badge == null) {
            badge.visibility = View.GONE
        } else {
            badge.text = card.badge
            badge.visibility = View.VISIBLE
        }
        view.findViewById<TextView>(R.id.glance_card_value).text = card.value
        val secondary = view.findViewById<TextView>(R.id.glance_card_secondary)
        if (card.secondary == null) {
            secondary.visibility = View.GONE
        } else {
            secondary.text = card.secondary
            secondary.visibility = View.VISIBLE
        }
        // A card takes a tap only when it has somewhere to go: the prayer card its screen, a
        // story card the story it is showing. The events card has no page yet, a news card with
        // nothing fresh has nothing to open, and the unread and saved counts are numbers with no
        // page behind them, so none of those takes a tap. A tap that goes nowhere is worse than
        // no tap: it swallows the press with a ripple and looks like the page ignored him.
        val opens = card.key == "prayer" || card.articleUuid != null
        view.isClickable = opens
        view.setOnClickListener(if (opens) View.OnClickListener { openCard(card) } else null)
    }

    // The cards size themselves to their content at his font scale, then every card in the row is
    // given the tallest card's height, so the row lines up without any of them being cut.
    private fun equaliseCardHeights() {
        cardsContainer.post {
            var tallest = 0
            for (index in 0 until cardsContainer.childCount) {
                tallest = maxOf(tallest, cardsContainer.getChildAt(index).height)
            }
            if (tallest > 0) {
                for (index in 0 until cardsContainer.childCount) {
                    val card = cardsContainer.getChildAt(index)
                    if (card.height != tallest) {
                        card.layoutParams =
                            (card.layoutParams as ViewGroup.MarginLayoutParams).apply {
                                height = tallest
                            }
                    }
                }
            }
        }
    }

    /**
     * A card opens what it stands for: the prayer card the prayer screen, a news card the story it
     * is showing. Only those two reach here; [bindGlanceCard] leaves every card without somewhere
     * to go untappable, so there is no branch here for one. A tap may never be able to close the
     * page, so a failure here is written down and the page carries on.
     */
    private fun openCard(card: GlanceCard) {
        runCatching {
            when {
                card.key == "prayer" -> mainScope.launch {
                    context.safeStartActivity(
                        MainActivity.navigateIntent(context, Routes.PRAYER)
                    )
                }

                card.articleUuid != null -> mainScope.launch {
                    context.safeStartActivity(
                        MainActivity.navigateIntent(
                            context,
                            "${Routes.ARTICLE_VIEW}/${card.articleUuid}",
                        )
                    )
                }
            }
        }.onFailure { recordRowFailure("the ${card.key} card", it) }
    }

    private fun initList() {
        recyclerView = findViewById(R.id.recycler)
        emptyState = findViewById(R.id.feed_empty_state)
        fab = findViewById(R.id.button_return_to_top)

        adapter = FeedAdapter()
        adapter.setTheme(pageTheme)
        recyclerView.apply {
            layoutManager = LinearLayoutManagerWrapper(context, LinearLayoutManager.VERTICAL, false)
            adapter = listAdapterWithRow()
        }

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
     * cards and a little more, so it appears once they are out of sight and not before.
     */
    private fun scrollUpAt(): Int {
        val density = resources.displayMetrics.density
        val cards = if (::cardsContainer.isInitialized) cardsContainer.height else 0
        return (cards + (64 * density).toInt()).coerceAtLeast((200 * density).toInt())
    }

    /**
     * The list's adapter: the card row first, then the stories. If the row cannot be added to the
     * list at all, the stories are shown on their own rather than the page failing to open.
     */
    private fun listAdapterWithRow(): RecyclerView.Adapter<out RecyclerView.ViewHolder> =
        try {
            androidx.recyclerview.widget.ConcatAdapter(rowAdapter, adapter)
        } catch (throwable: Throwable) {
            recordRowFailure("the card row in the list", throwable)
            adapter
        }

    /** Draws whichever list the page is showing, through the search the field holds. */
    private fun renderList() {
        val source = if (bookmarkVisible) latestBookmarks else latestArticles
        val needle = query.trim()
        val shown = if (needle.isEmpty()) source else source.filter { it.matchesQuery(needle) }
        shownArticles = shown
        adapter.replace(shown)
        emptyState.visibility = if (shown.isEmpty() && !syncing) View.VISIBLE else View.GONE
    }
}
