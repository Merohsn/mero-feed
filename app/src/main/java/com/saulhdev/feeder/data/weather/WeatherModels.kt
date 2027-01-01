/*
 * This file is part of Neo Feed
 * Copyright (c) 2026   NeoApplications Team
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

package com.saulhdev.feeder.data.weather

import kotlinx.serialization.Serializable

@Serializable
data class WeatherData(
    val cityName: String,
    val temperature: Double,
    val apparentTemperature: Double,
    val weatherCode: Int,
    val humidity: Int,
    val windSpeed: Double,
    val precipitation: Double,
    val isDay: Boolean,
    val maxTemp: Double,
    val minTemp: Double,
    val unit: String = "°C",
    val hourly: List<HourlyWeather> = emptyList(),
    val lastUpdatedMillis: Long = System.currentTimeMillis(),
    /**
     * The source that answered, when it was not the one he chose. Empty on a normal reading, so
     * the card only names a source when a fallback served.
     */
    val sourceName: String = ""
)

@Serializable
data class HourlyWeather(
    val time: String,
    val temperature: Double,
    val weatherCode: Int,
    val isDay: Boolean = true
)

sealed interface WeatherState {
    data object Idle : WeatherState
    data object Loading : WeatherState
    data class Success(val weather: WeatherData) : WeatherState
    data class Error(val message: String) : WeatherState
    data object LocationPermissionRequired : WeatherState
}
