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

    /**
     * The next prayer, from the one place that decides it: the card and the prayer screen both read
     * this, so the time on the card is the time the screen shows.
     */
    data class Next(
        val placeName: String,
        /** The prayer's name. Sunrise is never the next prayer; it is only ever a row on the screen. */
        val labelRes: Int,
        val atMillis: Long,
        /** Today's times, whichever day [atMillis] falls on. */
        val today: PrayerDay,
        /** True when the next prayer is tomorrow's Fajr, which is the case after Isha. */
        val tomorrow: Boolean,
    )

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
    fun next(now: Long = System.currentTimeMillis()): Next? {
        val place = weatherRepository.pinnedPlace() ?: return null
        val method = PrayerMethod.fromKey(prefs.prayerMethod.getValue())

        val calendar = Calendar.getInstance()
        calendar.timeInMillis = now
        val day = dayOf(calendar, place.latitude, place.longitude, method) ?: return null

        // Sunrise is in the day's times but it is not a prayer: it is never named as the next one.
        val prayers =
            listOf(
                R.string.prayer_fajr to day.fajr,
                R.string.prayer_dhuhr to day.dhuhr,
                R.string.prayer_asr to day.asr,
                R.string.prayer_maghrib to day.maghrib,
                R.string.prayer_isha to day.isha,
            )

        prayers.firstOrNull { it.second > now }?.let { next ->
            return Next(place.cityName, next.first, next.second, day, tomorrow = false)
        }

        calendar.add(Calendar.DAY_OF_MONTH, 1)
        val nextDay = dayOf(calendar, place.latitude, place.longitude, method) ?: return null
        return Next(place.cityName, R.string.prayer_fajr, nextDay.fajr, day, tomorrow = true)
    }

    /** What the card shows. Kept as the shape the card already read. */
    fun state(now: Long = System.currentTimeMillis()): State? {
        val next = next(now) ?: return null
        return State(next.placeName, next.labelRes, next.atMillis, next.today)
    }

    private fun dayOf(
        calendar: Calendar,
        latitude: Double,
        longitude: Double,
        method: PrayerMethod,
    ): PrayerDay? =
        PrayerTimesCalculator.forDate(
            year = calendar.get(Calendar.YEAR),
            month = calendar.get(Calendar.MONTH) + 1,
            day = calendar.get(Calendar.DAY_OF_MONTH),
            latitude = latitude,
            longitude = longitude,
            method = method,
        )
}
