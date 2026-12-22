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

package com.saulhdev.feeder.data.prayer

import com.saulhdev.feeder.R
import com.saulhdev.feeder.data.content.FeedPreferences
import com.saulhdev.feeder.data.weather.WeatherRepository
import java.util.Calendar

/**
 * What the prayer card shows: the prayer that comes next and when, for the place the weather is
 * already set to. Nothing is fetched and nothing is stored; it is worked out each time it is asked.
 */
class PrayerTimesRepository(
    private val weatherRepository: WeatherRepository,
    private val prefs: FeedPreferences,
) {

    data class State(
        val placeName: String,
        val nextLabelRes: Int,
        val nextAtMillis: Long,
        val today: PrayerDay,
    )

    /**
     * The next prayer after [now]. After Isha it rolls to tomorrow's Fajr rather than showing
     * nothing. Returns null only when the app has no place yet, which means the weather card has
     * not been set up either.
     */
    fun state(now: Long = System.currentTimeMillis()): State? {
        val place = weatherRepository.pinnedPlace() ?: return null
        val method = PrayerMethod.fromKey(prefs.prayerMethod.getValue())

        val today = Calendar.getInstance()
        today.timeInMillis = now
        val day =
            PrayerTimesCalculator.forDate(
                year = today.get(Calendar.YEAR),
                month = today.get(Calendar.MONTH) + 1,
                day = today.get(Calendar.DAY_OF_MONTH),
                latitude = place.latitude,
                longitude = place.longitude,
                method = method,
            ) ?: return null

        val ordered =
            listOf(
                R.string.prayer_fajr to day.fajr,
                R.string.prayer_sunrise to day.sunrise,
                R.string.prayer_dhuhr to day.dhuhr,
                R.string.prayer_asr to day.asr,
                R.string.prayer_maghrib to day.maghrib,
                R.string.prayer_isha to day.isha,
            )

        ordered.firstOrNull { it.second > now }?.let { next ->
            return State(place.cityName, next.first, next.second, day)
        }

        val tomorrow = Calendar.getInstance()
        tomorrow.timeInMillis = now
        tomorrow.add(Calendar.DAY_OF_MONTH, 1)
        val nextDay =
            PrayerTimesCalculator.forDate(
                year = tomorrow.get(Calendar.YEAR),
                month = tomorrow.get(Calendar.MONTH) + 1,
                day = tomorrow.get(Calendar.DAY_OF_MONTH),
                latitude = place.latitude,
                longitude = place.longitude,
                method = method,
            ) ?: return null
        return State(place.cityName, R.string.prayer_fajr, nextDay.fajr, day)
    }
}
