package com.avi.mikud.domain.engine

import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.Schedule
import com.avi.mikud.domain.model.TimeRange
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * Calendar settings that influence "today" and "this week".
 * [dayStartMinute] lets a day start at e.g. 04:00 instead of midnight.
 */
data class CalendarSpec(
    val zone: ZoneId = ZoneId.systemDefault(),
    val dayStartMinute: Int = 0,
    val weekStart: DayOfWeek = DayOfWeek.SUNDAY,
)

object Periods {
    /** Start (inclusive) of the period containing [now], in epoch millis. */
    fun start(period: LimitPeriod, now: Long, cal: CalendarSpec): Long {
        val z = Instant.ofEpochMilli(now).atZone(cal.zone)
        return when (period) {
            LimitPeriod.HOUR -> z.truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()
            LimitPeriod.DAY -> dayStart(z, cal).toInstant().toEpochMilli()
            LimitPeriod.WEEK -> {
                val ds = dayStart(z, cal)
                val logicalDate = ds.toLocalDate()
                val weekDate = logicalDate.with(TemporalAdjusters.previousOrSame(cal.weekStart))
                atMinute(weekDate, cal.dayStartMinute, cal.zone).toInstant().toEpochMilli()
            }
        }
    }

    /** End (exclusive) of the period containing [now] = when budgets reset. */
    fun end(period: LimitPeriod, now: Long, cal: CalendarSpec): Long {
        val s = Instant.ofEpochMilli(start(period, now, cal)).atZone(cal.zone)
        return when (period) {
            LimitPeriod.HOUR -> s.plusHours(1).toInstant().toEpochMilli()
            LimitPeriod.DAY -> atMinute(s.toLocalDate().plusDays(1), cal.dayStartMinute, cal.zone).toInstant().toEpochMilli()
            LimitPeriod.WEEK -> atMinute(s.toLocalDate().plusDays(7), cal.dayStartMinute, cal.zone).toInstant().toEpochMilli()
        }
    }

    /** The "logical" date for [now] taking the configured day start into account. */
    fun logicalDate(now: Long, cal: CalendarSpec): LocalDate =
        dayStart(Instant.ofEpochMilli(now).atZone(cal.zone), cal).toLocalDate()

    fun dayStartOf(date: LocalDate, cal: CalendarSpec): Long =
        atMinute(date, cal.dayStartMinute, cal.zone).toInstant().toEpochMilli()

    private fun dayStart(z: ZonedDateTime, cal: CalendarSpec): ZonedDateTime {
        val today = atMinute(z.toLocalDate(), cal.dayStartMinute, cal.zone)
        return if (z.isBefore(today)) atMinute(z.toLocalDate().minusDays(1), cal.dayStartMinute, cal.zone) else today
    }

    private fun atMinute(date: LocalDate, minute: Int, zone: ZoneId): ZonedDateTime =
        LocalDateTime.of(date, LocalTime.of(minute / 60, minute % 60)).atZone(zone)
}

/** Schedule math. All calculations use local wall-clock time, so DST/time-zone changes are handled. */
object ScheduleMath {

    fun dayAllowed(s: Schedule, date: LocalDate): Boolean {
        if (s.startDate != null && date < LocalDate.parse(s.startDate)) return false
        if (s.endDate != null && date > LocalDate.parse(s.endDate)) return false
        if (s.dates.isNotEmpty()) return s.dates.contains(date.toString())
        return s.days and (1 shl (date.dayOfWeek.value - 1)) != 0
    }

    private fun isAllDay(r: TimeRange) = r.startMin == r.endMin

    fun isActive(s: Schedule, now: Long, zone: ZoneId): Boolean {
        val z = Instant.ofEpochMilli(now).atZone(zone)
        val date = z.toLocalDate()
        val minute = z.hour * 60 + z.minute
        if (s.ranges.isEmpty()) return dayAllowed(s, date)
        return s.ranges.any { r -> rangeActive(s, r, date, minute) }
    }

    private fun rangeActive(s: Schedule, r: TimeRange, date: LocalDate, minute: Int): Boolean {
        if (isAllDay(r)) return dayAllowed(s, date)
        return if (!r.crossesMidnight) {
            dayAllowed(s, date) && minute >= r.startMin && minute < r.endMin
        } else {
            // e.g. 22:00-06:00: the part after midnight belongs to the day the window started.
            (dayAllowed(s, date) && minute >= r.startMin) ||
                (dayAllowed(s, date.minusDays(1)) && minute < r.endMin)
        }
    }

    /**
     * When the currently active window ends (epoch ms), following adjacent windows.
     * Returns null if the schedule never ends within two weeks (effectively "always").
     * Returns [now] if the schedule is not active.
     */
    fun activeUntil(s: Schedule, now: Long, zone: ZoneId): Long? {
        if (!isActive(s, now, zone)) return now
        var t = now
        repeat(40) {
            val end = nextBoundary(s, t, zone) ?: return null
            if (!isActive(s, end, zone)) return end
            t = end
        }
        return null
    }

    /** The next start of a window after [now] (epoch ms), or null if none within 15 days. */
    fun nextStart(s: Schedule, now: Long, zone: ZoneId): Long? {
        if (isActive(s, now, zone)) return now
        val z = Instant.ofEpochMilli(now).atZone(zone)
        var best: Long? = null
        for (d in 0..15) {
            val date = z.toLocalDate().plusDays(d.toLong())
            if (!dayAllowed(s, date)) continue
            val starts = if (s.ranges.isEmpty()) listOf(0) else s.ranges.map { if (isAllDay(it)) 0 else it.startMin }
            for (m in starts) {
                val t = LocalDateTime.of(date, LocalTime.of(m / 60, m % 60)).atZone(zone).toInstant().toEpochMilli()
                if (t > now && (best == null || t < best)) best = t
            }
            if (best != null) return best
        }
        return best
    }

    /** Next moment after [t] where the active state of the current window could change. */
    private fun nextBoundary(s: Schedule, t: Long, zone: ZoneId): Long? {
        val z = Instant.ofEpochMilli(t).atZone(zone)
        val date = z.toLocalDate()
        val minute = z.hour * 60 + z.minute
        val candidates = mutableListOf<ZonedDateTime>()
        // Midnight is always a candidate (day-of-week changes).
        candidates += date.plusDays(1).atStartOfDay(zone)
        for (r in s.ranges) {
            if (isAllDay(r)) continue
            val endToday = LocalDateTime.of(date, LocalTime.of(r.endMin / 60, r.endMin % 60)).atZone(zone)
            if (r.endMin > minute) candidates += endToday
            else candidates += LocalDateTime.of(date.plusDays(1), LocalTime.of(r.endMin / 60, r.endMin % 60)).atZone(zone)
        }
        return candidates.map { it.toInstant().toEpochMilli() }.filter { it > t }.minOrNull()
    }
}
