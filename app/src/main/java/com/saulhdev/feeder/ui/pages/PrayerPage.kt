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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.prayer.PrayerDay
import com.saulhdev.feeder.data.prayer.PrayerMethod
import com.saulhdev.feeder.data.prayer.PrayerTimesCalculator
import com.saulhdev.feeder.data.prayer.PrayerTimesRepository
import com.saulhdev.feeder.data.weather.WeatherRepository
import com.saulhdev.feeder.ui.components.ViewWithActionBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import androidx.compose.ui.res.stringResource

/**
 * The prayers for the place the weather is set to: today's five, the next one and how long until
 * it, the month ahead, and the calculation method he is using, which he can change here.
 *
 * Everything is worked out on the phone by [PrayerTimesCalculator]; nothing is fetched. The screen
 * is opened from the prayer card and is the only way to it for now.
 */
@Composable
fun PrayerPage(
    prefs: FeedPreferences = koinInject(),
    weatherRepo: WeatherRepository = koinInject(),
    prayerRepo: PrayerTimesRepository = koinInject(),
    onBack: () -> Unit,
) {
    val methodKey by prefs.prayerMethod.getState()
    val method = PrayerMethod.fromKey(methodKey)
    val place = remember(weatherRepo) { weatherRepo.pinnedPlace() }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var pickingMethod by remember { mutableStateOf(false) }
    var nextPrayer by remember { mutableStateOf<PrayerTimesRepository.Next?>(null) }
    var loaded by remember { mutableStateOf(false) }

    // The card and this screen ask the same repository which prayer is next, so the time here is
    // the time on the card. It is worked out off the main thread and again on every tick.
    LaunchedEffect(now, methodKey) {
        nextPrayer = withContext(Dispatchers.IO) { prayerRepo.next(now) }
        loaded = true
    }

    // The next prayer and the countdown move on their own, so the screen keeps time while it is
    // open without asking anything of the phone.
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = System.currentTimeMillis()
        }
    }

    ViewWithActionBar(title = stringResource(R.string.prayer_screen_title), onBackAction = onBack) { padding ->
        if (place == null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.prayer_card_no_place),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            return@ViewWithActionBar
        }

        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        val year = calendar.get(Calendar.YEAR)
        val month = calendar.get(Calendar.MONTH) + 1
        val dayOfMonth = calendar.get(Calendar.DAY_OF_MONTH)

        val nextNow = nextPrayer
        val today = nextNow?.today

        val prayers =
            today?.let {
                listOf(
                    R.string.prayer_fajr to it.fajr,
                    R.string.prayer_sunrise to it.sunrise,
                    R.string.prayer_dhuhr to it.dhuhr,
                    R.string.prayer_asr to it.asr,
                    R.string.prayer_maghrib to it.maghrib,
                    R.string.prayer_isha to it.isha,
                )
            } ?: emptyList()

        // Sunrise is a row on this screen but never the next prayer; the repository decides that.
        val next = nextNow?.takeIf { !it.tomorrow }

        val daysInMonth = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
        val monthDays =
            remember(year, month, daysInMonth, method, place) {
                (1..daysInMonth).map { day ->
                    day to
                        PrayerTimesCalculator.forDate(
                            year = year,
                            month = month,
                            day = day,
                            latitude = place.latitude,
                            longitude = place.longitude,
                            method = method,
                        )
                }
            }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "where") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = place.cityName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = gregorianDate(now),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = hijriDate(now),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item(key = "method") {
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { pickingMethod = true },
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.pref_prayer_method),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = prefs.prayerMethod.entries[method.key].orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = stringResource(R.string.prayer_change),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            item(key = "today") {
                Text(
                    text = stringResource(R.string.today),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (loaded && prayers.isEmpty()) {
                item(key = "none") {
                    Text(
                        text = stringResource(R.string.prayer_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (nextNow != null && nextNow.tomorrow) {
                // After Isha the next one is tomorrow's Fajr, on this screen as on the card.
                item(key = "next_tomorrow") {
                    PrayerRow(
                        label = stringResource(nextNow.labelRes),
                        time = timeOf(nextNow.atMillis),
                        nextIn = untilText(nextNow.atMillis, now),
                        highlighted = true,
                        passed = false,
                    )
                }
            }

            items(prayers.size) { index ->
                val (labelRes, at) = prayers[index]
                val isNext = next != null && next.atMillis == at
                PrayerRow(
                    label = stringResource(labelRes),
                    time = timeOf(at),
                    nextIn = if (isNext) untilText(at, now) else null,
                    highlighted = isNext,
                    passed = at < now,
                )
            }

            item(key = "month_title") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HorizontalDivider(modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                    Text(
                        text = stringResource(R.string.prayer_month),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item(key = "month_header") {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "",
                        modifier = Modifier.weight(0.8f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    listOf(
                        R.string.prayer_fajr,
                        R.string.prayer_dhuhr,
                        R.string.prayer_asr,
                        R.string.prayer_maghrib,
                        R.string.prayer_isha,
                    ).forEach { label ->
                        Text(
                            text = stringResource(label),
                            modifier = Modifier.weight(1.1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            items(monthDays.size) { index ->
                val (day, times) = monthDays[index]
                MonthRow(day = day, times = times, isToday = day == dayOfMonth)
            }
        }
    }

    if (pickingMethod) {
        AlertDialog(
            onDismissRequest = { pickingMethod = false },
            title = { Text(text = stringResource(R.string.pref_prayer_method)) },
            text = {
                Column {
                    prefs.prayerMethod.entries.forEach { (key, label) ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            color =
                                if (key == method.key) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            modifier =
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        prefs.prayerMethod.setValue(key)
                                        pickingMethod = false
                                    }
                                    .padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingMethod = false }) {
                    Text(text = stringResource(R.string.prayer_close))
                }
            },
        )
    }
}

@Composable
private fun PrayerRow(
    label: String,
    time: String,
    nextIn: String?,
    highlighted: Boolean,
    passed: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (highlighted) colors.primaryContainer else colors.surfaceContainer
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color =
                    when {
                        highlighted -> colors.onPrimaryContainer
                        passed -> colors.onSurfaceVariant
                        else -> colors.onSurface
                    },
            )
            if (nextIn != null) {
                Text(
                    text = nextIn,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onPrimaryContainer,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
            Text(
                text = time,
                style = MaterialTheme.typography.titleMedium,
                color =
                    when {
                        highlighted -> colors.onPrimaryContainer
                        passed -> colors.onSurfaceVariant
                        else -> colors.onSurface
                    },
            )
        }
    }
}

@Composable
private fun MonthRow(day: Int, times: PrayerDay?, isToday: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(
            text = day.toString(),
            modifier = Modifier.weight(0.8f),
            style = MaterialTheme.typography.labelMedium,
            color = if (isToday) colors.primary else colors.onSurfaceVariant,
        )
        listOf(
            times?.fajr,
            times?.dhuhr,
            times?.asr,
            times?.maghrib,
            times?.isha,
        ).forEach { at ->
            Text(
                text = if (at == null) "\u2014" else timeOf(at),
                modifier = Modifier.weight(1.1f),
                style = MaterialTheme.typography.labelMedium,
                color = if (isToday) colors.primary else colors.onSurface,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun timeOf(millis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

private fun gregorianDate(millis: Long): String =
    DateFormat.getDateInstance(DateFormat.LONG, Locale.getDefault()).format(Date(millis))

/**
 * The Hijri date as the phone's own calendar data gives it, in the Umm al-Qura reckoning. It can
 * differ by a day from a local sighting, which is why the screen says which reckoning it is.
 */
private fun hijriDate(millis: Long): String {
    val base = android.icu.util.ULocale.getDefault()
    // The keyword is set on the locale itself: the static three-argument form is not part of
    // Android's ICU surface, and the instance form returns a new locale with the keyword added.
    val locale =
        runCatching { base.setKeywordValue("ca", "islamic-umalqura") ?: base }.getOrDefault(base)
    val calendar = android.icu.util.Calendar.getInstance(android.icu.util.TimeZone.getDefault(), locale)
    calendar.timeInMillis = millis
    return android.icu.text.DateFormat.getDateInstance(android.icu.text.DateFormat.LONG, locale)
        .format(calendar.time)
}

@Composable
private fun untilText(target: Long, now: Long): String {
    val total = ((target - now).coerceAtLeast(0L)) / 60_000L
    val hours = (total / 60).toInt()
    val minutes = (total % 60).toInt()
    val span =
        if (hours > 0) {
            stringResource(R.string.time_short_hours, hours) +
                " " +
                stringResource(R.string.time_short_minutes, minutes)
        } else {
            stringResource(R.string.time_short_minutes, minutes)
        }
    return stringResource(R.string.prayer_next_in, span)
}
