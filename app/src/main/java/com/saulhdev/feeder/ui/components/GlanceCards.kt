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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.events.EventsRepository
import com.saulhdev.feeder.data.events.UpcomingEvent
import com.saulhdev.feeder.data.prayer.PrayerTimesRepository
import com.saulhdev.feeder.data.weather.WeatherData
import com.saulhdev.feeder.data.weather.WeatherRepository
import com.saulhdev.feeder.data.weather.WeatherState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The row of small cards under the weather card, in the shape he sent: one idea per card, the same
 * size and corner radius all the way along, a short label on top, one big value, and a small badge
 * when the card has a state to show. It scrolls sideways.
 *
 * Everything here is real data or a plain statement that there is none. Nothing is filled in to
 * make the row look busy.
 */
@Composable
fun GlanceCardsRow(
    unreadCount: Int,
    savedCount: Int,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "weather_card") { CompactWeatherCard() }
        item(key = "prayer_card") { PrayerCard() }
        item(key = "events_card") { EventsCard() }
        item(key = "unread_card") {
            GlanceCard(
                label = stringResource(R.string.glance_unread),
                value = unreadCount.toString(),
                secondary = stringResource(R.string.glance_stories),
            )
        }
        item(key = "saved_card") {
            GlanceCard(
                label = stringResource(R.string.glance_saved),
                value = savedCount.toString(),
                secondary = stringResource(R.string.glance_bookmarks),
            )
        }
    }
}

@Composable
private fun CompactWeatherCard(modifier: Modifier = Modifier) {
    val weatherRepo: WeatherRepository = koinInject()
    val state by weatherRepo.weatherState.collectAsState()
    val weather: WeatherData = (state as? WeatherState.Success)?.weather ?: return

    GlanceCard(
        modifier = modifier,
        label = weather.cityName,
        value = "${weather.temperature.roundToInt()}${weather.unit}",
        secondary = stringResource(R.string.glance_precip_mm, weather.precipitation.roundToInt()),
    )
}

@Composable
private fun PrayerCard(modifier: Modifier = Modifier) {
    val repository: PrayerTimesRepository = koinInject()
    var state by remember { mutableStateOf<PrayerTimesRepository.State?>(null) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        state = withContext(Dispatchers.IO) { repository.state() }
        loaded = true
    }
    if (!loaded) return

    val current = state
    if (current == null) {
        GlanceCard(
            modifier = modifier,
            label = stringResource(R.string.prayer_card_title),
            value = "—",
            secondary = stringResource(R.string.prayer_card_no_place),
        )
    } else {
        GlanceCard(
            modifier = modifier,
            badge = stringResource(R.string.prayer_badge_next),
            label = stringResource(current.nextLabelRes),
            value = clock(current.nextAtMillis),
            secondary = current.placeName,
        )
    }
}

@Composable
private fun EventsCard(modifier: Modifier = Modifier) {
    val repository: EventsRepository = koinInject()
    var next by remember { mutableStateOf<UpcomingEvent?>(null) }
    var days by remember { mutableStateOf(0) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val event = withContext(Dispatchers.IO) { repository.nextEvent() }
        next = event
        days = event?.let { withContext(Dispatchers.IO) { repository.daysUntil(it.dateMillis) } } ?: 0
        loaded = true
    }
    if (!loaded) return

    val event = next
    if (event == null) {
        // Holidays need nothing from him; fixtures and school dates do. Say so plainly rather
        // than showing an empty box.
        GlanceCard(
            modifier = modifier,
            label = stringResource(R.string.events_card_title),
            value = stringResource(R.string.events_card_empty),
            secondary = stringResource(R.string.events_card_empty_hint),
        )
    } else {
        GlanceCard(
            modifier = modifier,
            badge =
                when {
                    days <= 0 -> stringResource(R.string.events_today)
                    days == 1 -> stringResource(R.string.events_tomorrow)
                    else -> stringResource(R.string.events_in_days_short, days)
                },
            label = event.title,
            value = date(event.dateMillis),
            secondary = stringResource(R.string.events_card_title),
        )
    }
}

/**
 * One card, in the shape of the row: a label on top, a badge when there is a state, one big value
 * with a short line beside it, and nothing else. Same size for every card so the row reads evenly.
 */
@Composable
private fun GlanceCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    secondary: String? = null,
    badge: String? = null,
) {
    Card(
        // A minimum rather than a fixed height: a two line label grows the card instead of
        // clipping it, which matters at a large system font.
        modifier = modifier.width(168.dp).heightIn(min = 93.dp),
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
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (badge != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    GlanceBadge(text = badge)
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (secondary != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = secondary,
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

private fun clock(millis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

private fun date(millis: Long): String =
    SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(millis))
