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

package com.saulhdev.feeder.utils

import com.saulhdev.feeder.data.db.models.FeedItem

/**
 * What the search field looks for in an article it already holds: the title, the snippet, and the
 * name of the source it came from.
 *
 * The app's page and the side pane both call this, so a word that finds a story in one finds it in
 * the other.
 */
fun FeedItem.matchesQuery(needle: String): Boolean =
    needle.isEmpty() ||
        contentTitle.contains(needle, ignoreCase = true) ||
        article.plainSnippet.contains(needle, ignoreCase = true) ||
        feedTitle.contains(needle, ignoreCase = true)
