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

package com.saulhdev.feeder.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saulhdev.feeder.data.glance.GlanceCard
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.glance.GlanceCardsSource
import com.saulhdev.feeder.data.weather.WeatherRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/**
 * The row of cards above the stories: weather, next prayer, next event, unread, saved.
 *
 * What each card says comes from [GlanceCardsSource], which the side pane reads too, so the row
 * in the app and the row in the pane cannot drift apart. This file only draws them.
 */
@Composable
fun GlanceCardsRow(
    unreadCount: Int,
    savedCount: Int,
    modifier: Modifier = Modifier,
) {
    val source: GlanceCardsSource = koinInject()
    val weatherRepo: WeatherRepository = koinInject()
    val prefs: FeedPreferences = koinInject()
    val weather by weatherRepo.weatherState.collectAsState()
    // The prayer card is worked out from this, so changing the method rebuilds the row too.
    val prayerMethod by prefs.prayerMethod.getState()
    var cards by remember { mutableStateOf<List<GlanceCard>>(emptyList()) }

    // The weather card is one of the row's cards, so a new reading rebuilds the row. The prayer
    // card's next prayer changes as the day goes on, so the row is also rebuilt every minute: the
    // card must not sit on Dhuhr at half past twelve.
    LaunchedEffect(unreadCount, savedCount, weather, prayerMethod) {
        while (true) {
            cards = withContext(Dispatchers.IO) { source.cards(unreadCount, savedCount) }
            delay(60_000L)
        }
    }

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(cards, key = { it.key }) { card ->
            GlanceCardView(card)
        }
    }
}

/**
 * One card, in the shape of the row: a label on top, a badge when there is a state, one big value
 * with a short line beside it, and nothing else. Same size for every card so the row reads evenly.
 */
@Composable
private fun GlanceCardView(card: GlanceCard) {
    Card(
        // A minimum rather than a fixed height: a two line label grows the card instead of
        // clipping it, which matters at a large system font.
        modifier = Modifier.width(168.dp).heightIn(min = 93.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = card.label,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (card.badge != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    GlanceBadge(text = card.badge)
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = card.value,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (card.secondary != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = card.secondary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // The prayer card puts the place name here, and half a place name is
                        // worse than a taller card.
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GlanceBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
