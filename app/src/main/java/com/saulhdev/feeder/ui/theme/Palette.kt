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

package com.saulhdev.feeder.ui.theme

import android.content.Context
import android.os.Build
import android.util.SparseIntArray
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import com.saulhdev.feeder.data.entity.NeoTheme

/**
 * The colours the feed page is drawn with, built in one place for both places it appears.
 *
 * The app's own screen and the launcher's pane show the same page, so they are handed the same
 * colours from the same source: the theme he chose in Settings. Neither of them keeps a palette of
 * its own, and neither takes one from the launcher.
 */
fun paletteOf(scheme: ColorScheme): SparseIntArray = SparseIntArray().apply {
    put(CardTheme.Colors.CARD_BG.ordinal, scheme.surfaceContainer.toArgb())
    put(CardTheme.Colors.CARD_STROKE.ordinal, scheme.outlineVariant.toArgb())
    put(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal, scheme.onSurface.toArgb())
    put(CardTheme.Colors.TEXT_COLOR_SECONDARY.ordinal, scheme.onSurfaceVariant.toArgb())
    put(CardTheme.Colors.ACCENT_COLOR.ordinal, scheme.primary.toArgb())
    put(CardTheme.Colors.OVERLAY_BG.ordinal, scheme.background.toArgb())
    put(CardTheme.Colors.IS_LIGHT.ordinal, if (scheme.surface.luminance() > 0.5f) 1 else 0)
}

/**
 * The scheme the app draws itself with for these settings: his wallpaper's colours when he asked
 * for dynamic colour, otherwise the palette generated from the colour he picked.
 *
 * This is the same decision the Compose theme makes, written out so a plain view with no Compose
 * around it, the launcher's pane, can arrive at the same colours.
 */
fun schemeFor(context: Context, theme: NeoTheme, isDark: Boolean): ColorScheme =
    if (theme.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        wallpaperScheme(context, isDark)
    } else {
        dynamicColorScheme(
            seedColor = Color(theme.seedColor),
            isDark = isDark,
            isAmoled = theme.blackOnDark,
            style = PaletteStyle.entries[theme.paletteStyle],
            contrastLevel = theme.contrast,
            specVersion = ColorSpec.SpecVersion.SPEC_2025,
        )
    }

@RequiresApi(Build.VERSION_CODES.S)
private fun wallpaperScheme(context: Context, isDark: Boolean): ColorScheme =
    if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
