package com.avi.mikud.data.system

import android.icu.util.GregorianCalendar
import android.icu.util.HebrewCalendar
import android.icu.util.TimeZone
import java.time.LocalDate

/** Yom Tov days (as kept in Israel) from Android's Hebrew calendar. */
object JewishHolidays {
    private val cache = HashMap<LocalDate, Boolean>()

    fun isYomTov(date: LocalDate): Boolean = synchronized(cache) {
        cache.getOrPut(date) {
            runCatching {
                val g = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply { clear(); set(date.year, date.monthValue - 1, date.dayOfMonth, 12, 0) }
                val h = HebrewCalendar(TimeZone.getTimeZone("UTC")).apply { timeInMillis = g.timeInMillis }
                val m = h.get(HebrewCalendar.MONTH)
                val d = h.get(HebrewCalendar.DAY_OF_MONTH)
                when (m) {
                    HebrewCalendar.TISHRI -> d == 1 || d == 2 || d == 10 || d == 15 || d == 22
                    HebrewCalendar.NISAN -> d == 15 || d == 21
                    HebrewCalendar.SIVAN -> d == 6
                    else -> false
                }
            }.getOrDefault(false)
        }
    }
}
