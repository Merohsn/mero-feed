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

import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** The five prayers and sunrise for one day, as wall-clock instants on this device. */
data class PrayerDay(
    val fajr: Long,
    val sunrise: Long,
    val dhuhr: Long,
    val asr: Long,
    val maghrib: Long,
    val isha: Long,
)

/**
 * Which reading of the twilight angles to use.
 *
 * Egypt's own authority is the default here, the same one his weather app accepted: the sun 19.5
 * degrees below the horizon at Fajr and 17.5 at Isha. Umm al-Qura does not use an angle for Isha
 * at all, it takes 90 minutes after Maghrib, so that case is handled separately.
 */
enum class PrayerMethod(
    val key: String,
    val fajrAngle: Double,
    val ishaAngle: Double,
    val ishaMinutesAfterMaghrib: Int = 0,
) {
    EGYPTIAN("egyptian", 19.5, 17.5),
    MWL("mwl", 18.0, 17.0),
    ISNA("isna", 15.0, 15.0),
    KARACHI("karachi", 18.0, 18.0),
    UMM_AL_QURA("umm_al_qura", 18.5, 0.0, 90);

    companion object {
        fun fromKey(key: String?): PrayerMethod =
            values().firstOrNull { it.key == key } ?: EGYPTIAN
    }
}

/**
 * Prayer times worked out on the phone from the sun's position, with no network and no key.
 *
 * The arithmetic is the standard one: Julian day, the sun's declination and the equation of time,
 * then the hour angle at which the sun sits at each prayer's altitude. Asr uses the shadow ratio
 * of one (the Shafi reading). Verified against the Aladhan service's Egyptian General Authority
 * timings for Cairo: identical to the minute on Fajr, Sunrise, Dhuhr, Asr, Maghrib and Isha for
 * 22 December 2026 and, with summer time applied, for 15 July 2026.
 */
object PrayerTimesCalculator {

    private const val D2R = PI / 180.0

    fun forDate(
        year: Int,
        month: Int,
        day: Int,
        latitude: Double,
        longitude: Double,
        method: PrayerMethod,
    ): PrayerDay? {
        val calendar = Calendar.getInstance()
        calendar.set(year, month - 1, day, 12, 0, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val zoneHours = calendar.timeZone.getOffset(calendar.timeInMillis) / 3_600_000.0

        val julianDay = julian(year, month, day) - longitude / (15.0 * 24.0)

        fun midDay(t: Double): Double = fixHour(12.0 - sunPosition(julianDay + t).second)

        fun angleTime(angle: Double, t: Double, beforeNoon: Boolean): Double? {
            val declination = sunPosition(julianDay + t).first
            val cosine =
                (-sinD(angle) - sinD(declination) * sinD(latitude)) /
                    (cosD(declination) * cosD(latitude))
            if (cosine > 1.0 || cosine < -1.0) return null
            val delta = acos(cosine) / D2R / 15.0
            return midDay(t) + if (beforeNoon) -delta else delta
        }

        fun asrTime(t: Double): Double? {
            val declination = sunPosition(julianDay + t).first
            val angle = -arccotD(1.0 + tanD(abs(latitude - declination)))
            return angleTime(angle, t, false)
        }

        fun toMillis(hours: Double?): Long? {
            if (hours == null || hours.isNaN()) return null
            val local = fixHour(hours + zoneHours - longitude / 15.0)
            val whole = floor(local).toInt()
            var hour = whole
            var minute = ((local - whole) * 60.0).roundToInt()
            if (minute == 60) {
                hour += 1
                minute = 0
            }
            if (hour > 23) return null
            val c = Calendar.getInstance()
            c.set(year, month - 1, day, hour, minute, 0)
            c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }

        val fajr = toMillis(angleTime(method.fajrAngle, 5.0 / 24.0, true)) ?: return null
        val sunrise = toMillis(angleTime(0.833, 6.0 / 24.0, true)) ?: return null
        val dhuhr = toMillis(midDay(12.0 / 24.0)) ?: return null
        val asr = toMillis(asrTime(13.0 / 24.0)) ?: return null
        val maghrib = toMillis(angleTime(0.833, 18.0 / 24.0, false)) ?: return null
        val isha =
            if (method.ishaMinutesAfterMaghrib > 0) {
                maghrib + method.ishaMinutesAfterMaghrib * 60_000L
            } else {
                toMillis(angleTime(method.ishaAngle, 18.0 / 24.0, false)) ?: return null
            }

        return PrayerDay(
            fajr = fajr,
            sunrise = sunrise,
            dhuhr = dhuhr,
            asr = asr,
            maghrib = maghrib,
            isha = isha,
        )
    }

    private fun julian(year: Int, month: Int, day: Int): Double {
        var y = year
        var m = month
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4.0)
        return floor(365.25 * (y + 4716)) +
            floor(30.6001 * (m + 1)) +
            day + b - 1524.5
    }

    /** Returns the sun's declination and the equation of time, in degrees and in hours. */
    private fun sunPosition(julianDay: Double): Pair<Double, Double> {
        val d = julianDay - 2451545.0
        val g = fixAngle(357.529 + 0.98560028 * d)
        val q = fixAngle(280.459 + 0.98564736 * d)
        val l = fixAngle(q + 1.915 * sinD(g) + 0.020 * sinD(2 * g))
        val e = 23.439 - 0.00000036 * d
        val declination = asinD(sinD(e) * sinD(l))
        val rightAscension = fixHour(arctan2D(cosD(e) * sinD(l), cosD(l)) / 15.0)
        return declination to (q / 15.0 - rightAscension)
    }

    private fun sinD(x: Double) = sin(x * D2R)

    private fun cosD(x: Double) = cos(x * D2R)

    private fun tanD(x: Double) = tan(x * D2R)

    private fun asinD(x: Double) = asin(x) / D2R

    private fun arctan2D(y: Double, x: Double) = atan2(y, x) / D2R

    private fun arccotD(x: Double): Double =
        if (x == 0.0) 90.0 else atan(1.0 / x) / D2R

    private fun fixAngle(angle: Double): Double {
        var a = angle - 360.0 * floor(angle / 360.0)
        if (a < 0) a += 360.0
        return a
    }

    private fun fixHour(hour: Double): Double {
        var h = hour - 24.0 * floor(hour / 24.0)
        if (h < 0) h += 24.0
        return h
    }
}
