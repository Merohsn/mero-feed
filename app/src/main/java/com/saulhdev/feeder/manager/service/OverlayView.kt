/*
 * This file is part of Neo Feed
 * Copyright (c) 2024   NeoApplications Team
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as
 *  published by the Free Software Foundation, either version 3 of the
 *  License, or (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 */

package com.saulhdev.feeder.manager.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.libraries.gsa.d.a.OverlayController
import com.saulhdev.feeder.NeoApp
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.weather.WeatherRepository
import com.saulhdev.feeder.ui.page.FeedPageView
import com.saulhdev.feeder.ui.theme.CardTheme
import com.saulhdev.feeder.ui.theme.OverlayThemeHolder
import com.saulhdev.feeder.ui.theme.paletteOf
import com.saulhdev.feeder.ui.theme.schemeFor
import com.saulhdev.feeder.ui.views.AbstractFloatingView
import com.saulhdev.feeder.utils.extensions.setCustomTheme
import org.koin.core.component.KoinComponent
import org.koin.java.KoinJavaComponent.inject

/**
 * The launcher's side pane.
 *
 * The pane is a window with no activity behind it, so this class owns only what belongs to the
 * window: its background and transparency, the system bar insets, the panel's back handling and
 * the bridge the launcher talks to. What the pane shows is [FeedPageView], the same view the app
 * shows on its feed screen, so the two are the same page rather than two that look alike.
 */
class OverlayView(val context: Context) :
    OverlayController(context, R.style.AppTheme, R.style.WindowTheme),
    KoinComponent,
    OverlayBridge.OverlayBridgeCallback {
    private lateinit var themeHolder: OverlayThemeHolder
    private val prefs: FeedPreferences by inject(FeedPreferences::class.java)
    private val weatherRepo: WeatherRepository by inject(WeatherRepository::class.java)

    var bookmarkVisible = false
    private var pendingCloseOnResume = false
    private var drawerPanelBackgroundEnabled = false

    private lateinit var rootView: View
    private lateinit var page: FeedPageView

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
                R.layout.overlay_window,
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

        // The context this controller was made with comes from the service's configuration and has
        // no Material theme, so the page is given one that does.
        page = FeedPageView(ContextThemeWrapper(this, R.style.AppTheme))
        page.setPageTheme(themeHolder.currentTheme)
        mainContainer.addView(
            page,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        initInsets()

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
        if (::page.isInitialized) {
            page.setPageTheme(themeHolder.currentTheme)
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

    /**
     * The pane is the app's own page, so it is drawn with the app's own colours: the theme he
     * chose in Settings, through the same scheme the app's screen uses. It used to take the app's
     * built-in card palette instead, whose accent is a fixed blue, which is why a purple theme
     * still showed blue in the pane.
     */
    private fun setUpdatedTheme() {
        val theme = prefs.appTheme.getValue()
        val isDark =
            when (theme.nightMode) {
                AppCompatDelegate.MODE_NIGHT_YES -> true
                AppCompatDelegate.MODE_NIGHT_NO -> false
                else ->
                    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                        Configuration.UI_MODE_NIGHT_YES
            }
        themeHolder.setTheme(paletteOf(schemeFor(context, theme, isDark)))
        setCustomTheme()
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
        if (!::page.isInitialized) return
        page.applyInsets(
            maxOf(statusBarTop, getStatusBarHeight()),
            maxOf(navBarBottom, getNavigationBarHeight()),
            left,
            right,
        )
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

    override fun onDestroy() {
        if (::page.isInitialized) {
            page.destroy()
        }
        try {
            context.unregisterReceiver(closeSystemDialogsReceiver)
        } catch (_: Exception) {}
        super.onDestroy()
        NeoApp.bridge.setCallback(null)
    }

    override fun onClientMessage(action: String) {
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

    /** The card style is the page's own now; the pane no longer keeps a second adapter. */
    override fun applyCompactCard(value: Boolean) = Unit
}
