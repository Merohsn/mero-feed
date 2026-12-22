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

package com.saulhdev.feeder.data.weather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * MET Norway, the service behind yr.no. Free and keyless: it asks only that the request says who
 * is making it, which the User-Agent below does, and that nobody polls it more than every third
 * hour outside the Nordics, which the app's one hour weather cache already respects.
 *
 * It answers in Celsius and metres per second whatever the app's unit setting is, so the values
 * are converted here. It also names the weather as a symbol ("clearsky_day", "lightrain") rather
 * than a number, so the symbols are mapped onto the same codes the other providers return.
 */
class MetNoProvider : WeatherProvider() {

    override suspend fun fetchWeather(
        latitude: Double,
        longitude: Double,
        cityName: String,
    ): WeatherData = withContext(Dispatchers.IO) {
        val url =
            "https://api.met.no/weatherapi/locationforecast/2.0/compact" +
                "?lat=" + String.format(Locale.US, "%.4f", latitude) +
                "&lon=" + String.format(Locale.US, "%.4f", longitude)

        val request =
            Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("MET Norway HTTP error: ${response.code}")
            }
            val json = JSONObject(response.body.string())
            val series = json.getJSONObject("properties").getJSONArray("timeseries")
            if (series.length() == 0) {
                throw IllegalStateException("MET Norway returned no forecast")
            }

            val fahrenheit = prefs.weatherUnit.getValue() == "fahrenheit"
            val unit = if (fahrenheit) "°F" else "°C"
            val toUnit: (Double) -> Double =
                if (fahrenheit) {
                    { celsius -> celsius * 9.0 / 5.0 + 32.0 }
                } else {
                    { celsius -> celsius }
                }

            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            parser.timeZone = TimeZone.getTimeZone("UTC")
            val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
            val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

            val now = System.currentTimeMillis()
            val todayKey = dayFormat.format(java.util.Date(now))

            val first = series.getJSONObject(0)
            val details = first.getJSONObject("data").getJSONObject("instant").getJSONObject("details")
            val celsius = details.optDouble("air_temperature", 0.0)
            val humidity = details.optDouble("relative_humidity", 0.0).roundToInt()
            // The compact endpoint reports metres per second; the rest of the app works in km/h.
            val wind = details.optDouble("wind_speed", 0.0) * 3.6
            val symbol = symbolOf(first)
            val precipitation = precipitationOf(first)
            val isDay = !symbol.endsWith("_night")

            var maxTemp = celsius
            var minTemp = celsius
            val hourly = ArrayList<HourlyWeather>()

            for (i in 0 until series.length()) {
                val step = series.getJSONObject(i)
                val stepDetails =
                    step.getJSONObject("data").getJSONObject("instant").getJSONObject("details")
                val stepCelsius = stepDetails.optDouble("air_temperature", celsius)
                val stepTime = parseTime(parser, step.optString("time")) ?: continue

                if (dayFormat.format(java.util.Date(stepTime)) == todayKey) {
                    if (stepCelsius > maxTemp) maxTemp = stepCelsius
                    if (stepCelsius < minTemp) minTemp = stepCelsius
                }

                if (hourly.size < 16 && stepTime >= now) {
                    val stepSymbol = symbolOf(step)
                    hourly.add(
                        HourlyWeather(
                            time = clock.format(java.util.Date(stepTime)),
                            temperature = toUnit(stepCelsius),
                            weatherCode = codeFor(stepSymbol),
                            isDay = !stepSymbol.endsWith("_night"),
                        )
                    )
                }
            }

            WeatherData(
                cityName = cityName,
                temperature = toUnit(celsius),
                // This endpoint carries no "feels like", so the air temperature stands in for it
                // rather than inventing a number.
                apparentTemperature = toUnit(celsius),
                weatherCode = codeFor(symbol),
                humidity = humidity,
                windSpeed = wind,
                precipitation = precipitation,
                isDay = isDay,
                maxTemp = toUnit(maxTemp),
                minTemp = toUnit(minTemp),
                unit = unit,
                hourly = hourly,
                lastUpdatedMillis = now,
            )
        }
    }

    private fun symbolOf(step: JSONObject): String {
        val data = step.optJSONObject("data") ?: return ""
        val window =
            data.optJSONObject("next_1_hours")
                ?: data.optJSONObject("next_6_hours")
                ?: data.optJSONObject("next_12_hours")
                ?: return ""
        return window.optJSONObject("summary")?.optString("symbol_code").orEmpty()
    }

    private fun precipitationOf(step: JSONObject): Double {
        val data = step.optJSONObject("data") ?: return 0.0
        data.optJSONObject("next_1_hours")?.let { window ->
            val amount = window.optJSONObject("details")?.optDouble("precipitation_amount", -1.0) ?: -1.0
            if (amount >= 0.0) return amount
        }
        data.optJSONObject("next_6_hours")?.let { window ->
            val amount = window.optJSONObject("details")?.optDouble("precipitation_amount", -1.0) ?: -1.0
            if (amount >= 0.0) return amount / 6.0
        }
        return 0.0
    }

    private fun parseTime(parser: SimpleDateFormat, value: String): Long? =
        runCatching { parser.parse(value)?.time }.getOrNull()

    /** MET Norway's symbol names onto the same weather codes the other providers return. */
    private fun codeFor(symbol: String): Int {
        val base = symbol.substringBeforeLast('_')
        return when (base) {
            "clearsky" -> 0
            "fair" -> 1
            "partlycloudy" -> 2
            "cloudy" -> 3
            "fog" -> 45
            "lightrain" -> 61
            "rain" -> 63
            "heavyrain" -> 65
            "lightrainshowers" -> 80
            "rainshowers" -> 80
            "heavyrainshowers" -> 82
            "lightrainandthunder", "rainandthunder", "heavyrainandthunder" -> 95
            "lightssleet", "lightsleet" -> 66
            "sleet" -> 67
            "heavysleet" -> 67
            "lightsleetshowers", "lightssleetshowers" -> 66
            "sleetshowers", "heavysleetshowers" -> 67
            "lightsnow" -> 71
            "snow" -> 73
            "heavysnow" -> 75
            "lightsnowshowers" -> 85
            "snowshowers", "heavysnowshowers" -> 86
            "sleetandthunder", "snowandthunder", "lightsleetandthunder", "lightsnowandthunder" -> 95
            else -> 2
        }
    }

    private companion object {
        /**
         * MET Norway asks for a User-Agent that identifies the application and how to reach it.
         * Their terms say a request without one can be refused.
         */
        const val USER_AGENT = "MeroFeed/1.0 github.com/Merohsn/mero-feed"
    }
}
