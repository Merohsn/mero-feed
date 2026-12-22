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

package com.saulhdev.feeder.ui.weather

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * The colours the weather card can take.
 *
 * A tint laid over the card's own surface rather than a flat colour, so the text keeps the
 * contrast the theme already worked out, in light and in dark, whatever tone is chosen.
 */
object WeatherTone {

    fun of(key: String?): Color? =
        when (key) {
            "sky" -> Color(0xFF4A90D9)
            "sunset" -> Color(0xFFE0703A)
            "sand" -> Color(0xFFC9A15B)
            "mint" -> Color(0xFF3AA88C)
            "plum" -> Color(0xFF7B5BA8)
            "rose" -> Color(0xFFD05F79)
            else -> null
        }

    @Composable
    fun container(key: String?): Color {
        val base = MaterialTheme.colorScheme.surfaceContainerHigh
        val tint = of(key) ?: return base
        return tint.copy(alpha = 0.22f).compositeOver(base)
    }
}
