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

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.saulhdev.feeder.ui.page.FeedPageView

/**
 * The feed screen.
 *
 * The page itself is [FeedPageView], the same view the launcher's side pane shows, so the app and
 * the pane are one implementation: same header, same search, same cards, same list, same empty
 * state. This composable only gives it a place on the screen.
 */
@Composable
fun ArticleListPage() {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context -> FeedPageView(context) },
        onRelease = { view -> view.destroy() },
    )
}
