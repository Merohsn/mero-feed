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

package com.saulhdev.feeder.ui.pages

import android.util.SparseIntArray
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.saulhdev.feeder.ui.page.FeedPageView
import com.saulhdev.feeder.ui.theme.CardTheme

/**
 * The feed screen.
 *
 * The page itself is [FeedPageView], the same view the launcher's side pane shows, so the app and
 * the pane are one implementation: same header, same search, same cards, same list, same empty
 * state. This composable only gives it a place on the screen.
 */
@Composable
fun ArticleListPage() {
    // The page is a plain view, so it cannot read the Compose scheme on its own. It is handed the
    // same colours the rest of the app is drawn with, which are the ones his accent produces.
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { paletteOf(scheme) }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context -> FeedPageView(context).also { it.setPageTheme(palette) } },
        update = { view -> view.setPageTheme(palette) },
        onRelease = { view -> view.destroy() },
    )
}

/** The page's colours, taken from the scheme the app is using right now. */
private fun paletteOf(scheme: ColorScheme): SparseIntArray = SparseIntArray().apply {
    put(CardTheme.Colors.CARD_BG.ordinal, scheme.surfaceContainer.toArgb())
    put(CardTheme.Colors.CARD_STROKE.ordinal, scheme.outlineVariant.toArgb())
    put(CardTheme.Colors.TEXT_COLOR_PRIMARY.ordinal, scheme.onSurface.toArgb())
    put(CardTheme.Colors.TEXT_COLOR_SECONDARY.ordinal, scheme.onSurfaceVariant.toArgb())
    put(CardTheme.Colors.ACCENT_COLOR.ordinal, scheme.primary.toArgb())
    put(CardTheme.Colors.OVERLAY_BG.ordinal, scheme.background.toArgb())
    put(CardTheme.Colors.IS_LIGHT.ordinal, if (scheme.surface.luminance() > 0.5f) 1 else 0)
}
