package com.avi.mikud.domain.engine

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * Shabbat / Yom Tov lock times. A holy day D runs from 40 minutes before sunset on the evening before
 * until 40 minutes after sunset on D (a generous margin around candle lighting and nightfall).
 * Sunset uses the NOAA approximation (±2 minutes), for Jerusalem unless another place is given.
 */
object Shabbat {
    const val JERUSALEM_LAT = 31.778
    const val JERUSALEM_LON = 35.235
    private const val BEFORE_MIN = 40L
    private const val AFTER_MIN = 40L

    /** Sunset on [date] as epoch millis. */
    fun sunset(date: LocalDate, lat: Double = JERUSALEM_LAT, lon: Double = JERUSALEM_LON): Long {
        val n = date.dayOfYear
        val g = 2 * Math.PI / 365.0 * (n - 1)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) -
            0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val latR = Math.toRadians(lat)
        val x = (cos(Math.toRadians(90.833)) / (cos(latR) * cos(decl)) - tan(latR) * tan(decl)).coerceIn(-1.0, 1.0)
        val ha = Math.toDegrees(acos(x))
        val minutesUtc = 720 - 4 * (lon - ha) - eqTime
        return date.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli() + (minutesUtc * 60_000).toLong()
    }

    /**
     * If a holy day (Shabbat or a day for which [isYomTov] is true) is on now, when the lock ends
     * (after any directly following holy days too). Null = not now.
     */
    fun lockedUntil(now: Long, zone: ZoneId, isYomTov: (LocalDate) -> Boolean = { false },
                    lat: Double = JERUSALEM_LAT, lon: Double = JERUSALEM_LON): Long? {
        fun holy(d: LocalDate) = d.dayOfWeek.value == 6 || isYomTov(d)
        fun start(d: LocalDate) = sunset(d.minusDays(1), lat, lon) - BEFORE_MIN * 60_000
        fun end(d: LocalDate) = sunset(d, lat, lon) + AFTER_MIN * 60_000
        val today = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone).toLocalDate()
        for (d in listOf(today, today.plusDays(1))) {
            if (!holy(d) || now < start(d) || now >= end(d)) continue
            var last = d
            while (holy(last.plusDays(1))) last = last.plusDays(1)
            return end(last)
        }
        return null
    }
}
