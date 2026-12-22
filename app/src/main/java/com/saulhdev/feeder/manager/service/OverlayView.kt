package com.saulhdev.feeder.manager.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.libraries.gsa.d.a.OverlayController
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.saulhdev.feeder.MainActivity
import com.saulhdev.feeder.NeoApp
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.db.models.FeedItem
import com.saulhdev.feeder.data.entity.MenuItem
import com.saulhdev.feeder.data.weather.WeatherCode
import com.saulhdev.feeder.data.weather.WeatherRepository
import com.saulhdev.feeder.data.weather.WeatherState
import com.saulhdev.feeder.manager.localrss.SyncRestClient
import com.saulhdev.feeder.ui.components.GlanceCardsRow
import com.saulhdev.feeder.ui.components.NewsSearchBar
import com.saulhdev.feeder.ui.feed.FeedAdapter
import com.saulhdev.feeder.ui.navigation.Routes
import com.saulhdev.feeder.ui.theme.AppTheme
import com.saulhdev.feeder.ui.theme.CardTheme
import com.saulhdev.feeder.ui.theme.OverlayThemeHolder
import com.saulhdev.feeder.ui.views.AbstractFloatingView
import com.saulhdev.feeder.ui.views.DialogMenu
import com.saulhdev.feeder.ui.views.FilterBottomSheet
import com.saulhdev.feeder.ui.weather.WeatherDialogHelper
import com.saulhdev.feeder.utils.Android
import com.saulhdev.feeder.utils.crash.CrashReporter
import com.saulhdev.feeder.utils.matchesQuery
import com.saulhdev.feeder.utils.LinearLayoutManagerWrapper
import com.saulhdev.feeder.utils.extensions.isDark
import com.saulhdev.feeder.utils.extensions.safeStartActivity
import com.saulhdev.feeder.utils.extensions.setCustomTheme
import com.saulhdev.feeder.viewmodels.ArticleListViewModel
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.java.KoinJavaComponent.inject
import kotlin.math.roundToInt

class OverlayView(val context: Context) :
    OverlayController(context, R.style.AppTheme, R.style.WindowTheme),
    KoinComponent,
    OverlayBridge.OverlayBridgeCallback {
    private lateinit var themeHolder: OverlayThemeHolder
    private val syncScope = CoroutineScope(Dispatchers.IO) + CoroutineName("NeoFeedSync")
    private val mainScope = CoroutineScope(Dispatchers.Main)
    private val viewModel: ArticleListViewModel by inject(ArticleListViewModel::class.java)
    private val articles: SyncRestClient by inject(SyncRestClient::class.java)
    private val weatherRepo: WeatherRepository by inject(WeatherRepository::class.java)
    val prefs: FeedPreferences by inject()

    var bookmarkVisible = false
    private var bookmarkCollectJob: Job? = null
    private var pendingCloseOnResume = false
    private var drawerPanelBackgroundEnabled = false

    private lateinit var rootView: View
    private lateinit var adapter: FeedAdapter

    // What the pane holds right now: both lists as they arrive, the text in the search field, and
    // the counts the card row shows. The list is filtered from these, with the same predicate the
    // app's page uses, so a word that finds a story in one finds it in the other.
    private var latestArticles: List<FeedItem> = emptyList()
    private var latestBookmarks: List<FeedItem> = emptyList()
    private var query: String = ""
    private val queryState = mutableStateOf("")
    private val unreadCountState = mutableStateOf(0)
    private val savedCountState = mutableStateOf(0)
    private var composeOwners: OverlayComposeOwners? = null

    private val closeSystemDialogsReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_CLOSE_SYSTEM_DIALOGS) {
                    closePanelIfNeeded(1)
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootView =
            View.inflate(
                ContextThemeWrapper(this, R.style.AppTheme),
                R.layout.overlay_layout,
                this.container,
            )
        val mainContainer = rootView.findViewById<ViewGroup>(R.id.overlay_root)
        AbstractFloatingView.container = mainContainer
        AbstractFloatingView.closeAllOpenViews(context)

        themeHolder = OverlayThemeHolder(this)
        setUpdatedTheme()
        val bgColor = themeHolder.currentTheme.get(CardTheme.Colors.OVERLAY_BG.ordinal)
        val color =
            (prefs.overlayTransparency.getValue() * 255.0f).toInt() shl
                24 or
                (bgColor and 0x00ffffff)
        getWindow().setBackgroundDrawable(color.toDrawable())
        setPanelBackgroundEnabled(false)

        initInsets()
        initRecyclerView()
        initHeader()
        initWeather()
        initComposeStrip()

        syncScope.launch {
            viewModel.articleListState.collect { state ->
                mainScope.launch {
                    latestArticles = state.articles
                    unreadCountState.value = state.articles.count { !it.article.isRead }
                    if (!bookmarkVisible) {
                        renderList()
                        rootView
                            .findViewById<SwipeRefreshLayout>(R.id.swipe_to_refresh)
                            .isRefreshing = state.isSyncing
                    }
                }
            }
        }
        syncScope.launch {
            viewModel.bookmarksState.collect { state ->
                mainScope.launch {
                    latestBookmarks = state.bookmarkedArticles
                    savedCountState.value = state.bookmarkedArticles.size
                    if (bookmarkVisible) {
                        renderList()
                    }
                }
            }
        }
        syncScope.launch {
            prefs.appTheme.get().collect { theme ->
                mainScope.launch {
                    applyNewTheme()
                }
            }
        }
        NeoApp.bridge.setCallback(this)

        val filter = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(closeSystemDialogsReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(closeSystemDialogsReceiver, filter)
        }
    }

    override fun closePanelIfNeeded(flags: Int) {
        if (AbstractFloatingView.isAnyOpen()) {
            AbstractFloatingView.closeAllOpenViews(context)
        }
        super.closePanelIfNeeded(flags)
    }

    override fun onBackPressed() {
        if (AbstractFloatingView.isAnyOpen()) {
            AbstractFloatingView.closeAllOpenViews(context)
            return
        } else {
            super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        if (pendingCloseOnResume) {
            pendingCloseOnResume = false
            closePanelIfNeeded(1)
        }
        if (prefs.weatherProvider.getValue()) {
            weatherRepo.refreshWeather(force = false)
        }
    }

    private fun updateTheme() {
        setUpdatedTheme()
        applyPanelBackground()
        updateStubUi()
        adapter.setTheme(themeHolder.currentTheme)
        // The search field and the card row are Compose, so they are redrawn with the new theme.
        if (composeOwners != null) {
            initComposeStrip()
        }
    }

    private fun applyPanelBackground(opacity: Float = prefs.overlayTransparency.getValue()) {
        val color =
            if (drawerPanelBackgroundEnabled) {
                val bgColor = themeHolder.currentTheme.get(CardTheme.Colors.OVERLAY_BG.ordinal)
                val alpha = opacity.coerceIn(0f, 1f)
                ((alpha * 255.0f).toInt() shl 24) or (bgColor and 0x00ffffff)
            } else {
                Color.TRANSPARENT
            }
        rootView.findViewById<View>(R.id.overlay_root).setBackgroundColor(color)
    }

    override fun setPanelBackgroundEnabled(enabled: Boolean) {
        drawerPanelBackgroundEnabled = enabled
        applyPanelBackground()
    }

    private fun setUpdatedTheme() {
        val theme = prefs.appTheme.getValue()
        val isSystemTheme = theme.nightMode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        val isDarkTheme = theme.nightMode == AppCompatDelegate.MODE_NIGHT_YES
        themeHolder.setTheme(
            when {
                isSystemTheme && theme.blackOnDark -> CardTheme.getThemeBySystem(context, true)
                isSystemTheme -> CardTheme.getThemeBySystem(context, false)
                isDarkTheme && theme.blackOnDark -> CardTheme.defaultBlackThemeColors
                isDarkTheme -> CardTheme.defaultDarkThemeColors
                else -> CardTheme.defaultLightThemeColors
            }
        )
        setCustomTheme()
    }

    private fun updateStubUi() {
        val theme =
            if (themeHolder.currentTheme.get(CardTheme.Colors.OVERLAY_BG.ordinal).isDark())
                CardTheme.defaultDarkThemeColors
            else CardTheme.defaultLightThemeColors
        rootView.findViewById<MaterialButton>(R.id.header_settings).iconTint =
            ColorStateList.valueOf(theme.get(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal))

        rootView.findViewById<MaterialButton>(R.id.header_filter).iconTint =
            ColorStateList.valueOf(theme.get(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal))

        rootView.findViewById<MaterialButton>(R.id.header_bookmark).iconTint =
            ColorStateList.valueOf(theme.get(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal))

        rootView
            .findViewById<TextView>(R.id.header_title)
            .setTextColor(theme.get(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal))

        val cardBg = themeHolder.currentTheme.get(CardTheme.Colors.CARD_BG.ordinal)
        val textPrimary = theme.get(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal)
        val textSecondary = theme.get(CardTheme.Colors.TEXT_COLOR_SECONDARY.ordinal)
        val weatherCard = rootView.findViewById<MaterialCardView>(R.id.weather_card)
        weatherCard?.let { card ->
            card.setCardBackgroundColor(cardBg)
            card.findViewById<TextView>(R.id.weather_city_text)?.setTextColor(textPrimary)
            card.findViewById<TextView>(R.id.weather_temp_text)?.setTextColor(textPrimary)
            card.findViewById<TextView>(R.id.weather_desc_text)?.setTextColor(textSecondary)
            card.findViewById<TextView>(R.id.weather_range_text)?.setTextColor(textSecondary)
            card.findViewById<TextView>(R.id.weather_humidity_text)?.setTextColor(textSecondary)
            card.findViewById<TextView>(R.id.weather_wind_text)?.setTextColor(textSecondary)
        }
    }

    private fun getStatusBarHeight(): Int {
        val resourceId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resourceId > 0) context.resources.getDimensionPixelSize(resourceId) else 0
    }

    private fun getNavigationBarHeight(): Int {
        val resourceId =
            context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (resourceId > 0) context.resources.getDimensionPixelSize(resourceId) else 0
    }

    private fun applyInsets(statusBarTop: Int, navBarBottom: Int, left: Int = 0, right: Int = 0) {
        val top = maxOf(statusBarTop, getStatusBarHeight())
        val bottom = maxOf(navBarBottom, getNavigationBarHeight())
        val density = context.resources.displayMetrics.density

        rootView.findViewById<View>(R.id.app_bar)?.updatePadding(top = top)

        rootView
            .findViewById<RecyclerView>(R.id.recycler)
            ?.updatePadding(
                left = left,
                right = right,
                bottom = bottom,
            )

        rootView.findViewById<FloatingActionButton>(R.id.button_return_to_top)?.let { fab ->
            fab.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = (64 * density).toInt() + bottom
                rightMargin = (24 * density).toInt() + right
            }
        }
    }

    private fun initInsets() {
        applyInsets(getStatusBarHeight(), getNavigationBarHeight())

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, windowInsets ->
            val insets =
                windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
            applyInsets(insets.top, insets.bottom, insets.left, insets.right)
            windowInsets
        }

        rootView.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    ViewCompat.requestApplyInsets(v)
                }

                override fun onViewDetachedFromWindow(v: View) {}
            }
        )
    }

    private fun initRecyclerView() {
        val recyclerView = rootView.findViewById<RecyclerView>(R.id.recycler)
        val buttonReturnToTop =
            rootView.findViewById<FloatingActionButton>(R.id.button_return_to_top).apply {
                visibility = View.GONE
                setOnClickListener {
                    visibility = View.GONE
                    recyclerView.smoothScrollToPosition(0)
                }
            }

        rootView.findViewById<SwipeRefreshLayout>(R.id.swipe_to_refresh).setOnRefreshListener {
            rootView.findViewById<RecyclerView>(R.id.recycler).recycledViewPool.clear()
            refreshNotifications()
        }

        adapter = FeedAdapter()
        recyclerView.apply {
            layoutManager = LinearLayoutManagerWrapper(context, LinearLayoutManager.VERTICAL, false)
            adapter = this@OverlayView.adapter
        }

        recyclerView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    if (
                        (recyclerView.layoutManager as LinearLayoutManager)
                            .findFirstCompletelyVisibleItemPosition() < 5
                    ) {
                        buttonReturnToTop.visibility = View.GONE
                    } else if (
                        (recyclerView.layoutManager as LinearLayoutManager)
                            .findFirstCompletelyVisibleItemPosition() > 5
                    ) {
                        buttonReturnToTop.visibility = View.VISIBLE
                    }
                }
            }
        )
    }

    private fun updateToggleColor(button: MaterialButton, isChecked: Boolean) {
        val context = button.context
        val darkTheme = themeHolder.currentTheme.get(CardTheme.Colors.OVERLAY_BG.ordinal).isDark()
        val a14 = Android.sdk(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        val a12 = Android.sdk(Build.VERSION_CODES.S)
        val backgroundTint =
            when {
                !isChecked -> Color.TRANSPARENT

                a14 && darkTheme ->
                    ContextCompat.getColor(
                        context,
                        android.R.color.system_on_primary_container_dark,
                    )

                a14 ->
                    ContextCompat.getColor(
                        context,
                        android.R.color.system_primary_container_light,
                    )

                a12 ->
                    ContextCompat.getColor(
                        context,
                        android.R.color.system_accent1_400,
                    )

                else ->
                    ContextCompat.getColor(
                        context,
                        R.color.md_theme_primary,
                    )
            }
        button.backgroundTintList = ColorStateList.valueOf(backgroundTint)
    }

    private fun initHeader() {
        val toggleButton = rootView.findViewById<MaterialButton>(R.id.header_bookmark)

        updateToggleColor(toggleButton, bookmarkVisible)
        toggleButton.setOnClickListener {
            bookmarkCollectJob?.cancel()
            bookmarkVisible = !bookmarkVisible
            toggleButton.isChecked = bookmarkVisible
            updateToggleColor(toggleButton, bookmarkVisible)
            renderList()
        }

        rootView.findViewById<MaterialButton>(R.id.header_filter).apply {
            setOnClickListener {
                if (AbstractFloatingView.isAnyOpen()) {
                    AbstractFloatingView.closeAllOpenViews(context)
                    return@setOnClickListener
                } else {
                    FilterBottomSheet.show(context, true)
                }
            }
        }

        rootView.findViewById<MaterialButton>(R.id.header_settings).apply {
            setOnClickListener {
                openMenu(it)
            }
        }
    }

    private fun openMenu(view: View) {
        val popup = DialogMenu(view)
        popup.show(createMenuList()) {
            popup.dismiss()
            when (it.id) {
                "config" -> {
                    mainScope.launch {
                        view.context.safeStartActivity(
                            MainActivity.navigateIntent(
                                view.context,
                                "${Routes.MAIN}/1",
                            )
                        )
                    }
                }

                "reload" -> {
                    rootView.findViewById<RecyclerView>(R.id.recycler).recycledViewPool.clear()
                    refreshNotifications()
                }

                "restart" -> {
                    val application: NeoApp by inject(NeoApp::class.java)
                    application.restart(false)
                }
            }
        }
    }

    override fun onDestroy() {
        bookmarkCollectJob?.cancel()
        composeOwners?.stop()
        composeOwners = null
        syncScope.cancel()
        mainScope.cancel()
        try {
            context.unregisterReceiver(closeSystemDialogsReceiver)
        } catch (_: Exception) {}
        super.onDestroy()
        NeoApp.bridge.setCallback(null)
    }

    override fun onClientMessage(action: String) {
        if (prefs.debugging.getValue()) {
            Log.d("OverlayView", "New message by OverlayBridge: $action")
        }
        if (action == "openContentView") {
            pendingCloseOnResume = true
        }
    }

    override fun applyNewTheme() {
        updateTheme()
    }

    override fun applyNewTransparency(value: Float) {
        themeHolder.prefs.overlayTransparency.setValue(value)
        applyPanelBackground(value)
    }

    override fun applyCompactCard(value: Boolean) {
        adapter = FeedAdapter()
        adapter.setTheme(themeHolder.currentTheme)
        rootView.findViewById<RecyclerView>(R.id.recycler).adapter = adapter
        renderList()
        refreshNotifications()
    }

    /** Draws whichever list the pane is showing, through the search the field holds. */
    private fun renderList() {
        val source = if (bookmarkVisible) latestBookmarks else latestArticles
        val needle = query.trim()
        adapter.replace(if (needle.isEmpty()) source else source.filter { it.matchesQuery(needle) })
    }

    /**
     * The search field and the card row, drawn by the same composables the app's page uses, in a
     * Compose host inside the overlay.
     *
     * The pane used to show the weather card and then straight into the stories, because it is
     * built from views and those two pieces only existed in the app's Compose page. Rather than
     * write a second copy of them here, the page's own composables are hosted. Nothing else about
     * the pane changes: the header, the weather card, the list, its refresh and the menu stay as
     * they are.
     *
     * A window like this one has no activity behind it, so the lifecycle, saved state and view
     * model owners Compose expects are attached to the host views. If that fails on some build,
     * the two pieces are hidden and the pane keeps working as it did, rather than going blank.
     */
    private fun initComposeStrip() {
        val searchHost = rootView.findViewById<ComposeView>(R.id.overlay_search_host) ?: return
        val cardsHost = rootView.findViewById<ComposeView>(R.id.overlay_cards_host) ?: return
        val themePref = prefs.appTheme.getValue()
        runCatching {
            if (composeOwners == null) {
                val owners = OverlayComposeOwners()
                owners.start()
                composeOwners = owners
                for (host in listOf(searchHost, cardsHost)) {
                    host.setViewTreeLifecycleOwner(owners)
                    host.setViewTreeSavedStateRegistryOwner(owners)
                    host.setViewTreeViewModelStoreOwner(owners)
                }
            }
            searchHost.setContent {
                AppTheme(themePref) {
                    NewsSearchBar(
                        query = queryState.value,
                        onQueryChange = {
                            queryState.value = it
                            query = it
                            renderList()
                        },
                        modifier =
                            Modifier.padding(
                                start = 8.dp,
                                end = 8.dp,
                                top = 4.dp,
                                bottom = 4.dp,
                            ),
                    )
                }
            }
            cardsHost.setContent {
                AppTheme(themePref) {
                    GlanceCardsRow(
                        unreadCount = unreadCountState.value,
                        savedCount = savedCountState.value,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
        }.onFailure { error ->
            CrashReporter.note("overlay search and cards unavailable: ${error.message}")
            searchHost.visibility = View.GONE
            cardsHost.visibility = View.GONE
        }
    }

    private fun refreshNotifications() {
        syncScope.launch {
            articles.syncAllFeeds()
        }
    }

    private fun initWeather() {
        val weatherView = rootView.findViewById<View>(R.id.weather_card) ?: return

        syncScope.launch {
            prefs.weatherProvider.get().collect { enabled ->
                mainScope.launch {
                    weatherView.visibility = if (enabled) View.VISIBLE else View.GONE
                }
            }
        }

        syncScope.launch {
            weatherRepo.weatherState.collect { state ->
                mainScope.launch {
                    if (!prefs.weatherProvider.getValue()) {
                        weatherView.visibility = View.GONE
                        return@launch
                    }

                    when (state) {
                        is WeatherState.Success -> {
                            weatherView.visibility = View.VISIBLE
                            val weather = state.weather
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
                                WeatherDialogHelper.showDetails(
                                    this@OverlayView,
                                    weather,
                                    weatherView,
                                )
                            }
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
                            weatherView.setOnClickListener {
                                weatherRepo.refreshWeather(force = true)
                            }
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
                            weatherView.findViewById<TextView>(R.id.weather_range_text)?.text = ""
                            weatherView.findViewById<TextView>(R.id.weather_humidity_text)?.text =
                                "--"
                            weatherView.findViewById<TextView>(R.id.weather_wind_text)?.text = "--"
                            weatherView.findViewById<View>(R.id.weather_progress)?.visibility =
                                View.GONE
                            weatherView.setOnClickListener {
                                val intent =
                                    Intent(context, MainActivity::class.java).apply {
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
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
    }

    private fun createMenuList(): List<MenuItem> {
        return listOf(
            MenuItem(R.drawable.ic_arrow_clockwise, R.string.action_reload, 0, "reload"),
            MenuItem(R.drawable.ic_gear, R.string.title_settings, 2, "config"),
            MenuItem(R.drawable.ic_power, R.string.action_restart, 2, "restart"),
        )
    }
}

/**
 * The owners Compose looks for on the view tree. An overlay window has no activity behind it, so
 * there is nothing above the host view to provide them.
 */
private class OverlayComposeOwners :
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val viewModelStore = ViewModelStore()

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    fun start() {
        savedStateController.performAttach()
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun stop() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
