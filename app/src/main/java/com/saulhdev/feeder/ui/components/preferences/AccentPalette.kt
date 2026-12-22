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

package com.saulhdev.feeder.ui.components.preferences

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.entity.NeoTheme
import com.saulhdev.feeder.ui.icons.Phosphor
import com.saulhdev.feeder.ui.icons.phosphor.Check
import com.saulhdev.feeder.ui.theme.presetColors

/**
 * The accent colours, as their own row in Settings rather than only inside the theme dialog.
 *
 * Picking one keeps the rest of the theme as it is (night mode, palette style, contrast, dark
 * background) and rebuilds the whole colour scheme from the chosen seed, so the accent tints the
 * app's surfaces instead of sitting on grey ones.
 */
@Composable
fun AccentPalette(prefs: FeedPreferences) {
    val theme by prefs.appTheme.get().collectAsState(initial = prefs.appTheme.getValue())

    PreferenceGroup(heading = stringResource(id = R.string.seed_color)) {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(presetColors.toList()) { (seed, nameId) ->
                val selected = !theme.dynamicColor && theme.seedColor == seed
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable {
                        prefs.appTheme.setValue(
                            NeoTheme.CustomTheme(
                                resId = R.style.AppTheme,
                                nightMode = theme.nightMode,
                                dynamicColor = false,
                                seedColor = seed,
                                paletteStyle = theme.paletteStyle,
                                blackOnDark = theme.blackOnDark,
                                contrast = theme.contrast,
                            )
                        )
                    },
                ) {
                    Icon(
                        imageVector = Phosphor.Check,
                        contentDescription = null,
                        tint =
                            if (selected) {
                                Color.White
                            } else {
                                Color.Transparent
                            },
                        modifier =
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color(seed))
                                .then(
                                    if (selected) {
                                        Modifier.border(
                                            3.dp,
                                            MaterialTheme.colorScheme.onSurface,
                                            CircleShape,
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(8.dp),
                    )
                    Text(
                        text = stringResource(id = nameId),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}
