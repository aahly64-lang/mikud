package com.avi.mikud.engine

import com.avi.mikud.domain.engine.CalendarSpec
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.engine.ScheduleMath
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.Schedule
import com.avi.mikud.domain.model.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleMathTest {
    private val tlv = ZoneId.of("Asia/Jerusalem")
    private fun t(s: String, zone: ZoneId = tlv) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    // Spec example: Sun–Thu 08:00–17:00 and 22:00–06:00
    private val social = Schedule(days = Schedule.SUN_TO_THU, ranges = listOf(TimeRange(8 * 60, 17 * 60), TimeRange(22 * 60, 6 * 60)))

    @Test fun workHoursOnSunday() {
        // 2026-11-29 is a Sunday
        assertTrue(ScheduleMath.isActive(social, t("2026-11-29T09:30"), tlv))
        assertFalse(ScheduleMath.isActive(social, t("2026-11-29T17:00"), tlv))
        assertFalse(ScheduleMath.isActive(social, t("2026-11-29T07:59"), tlv))
    }

    @Test fun nightWindowCrossesMidnight() {
        assertTrue(ScheduleMath.isActive(social, t("2026-11-29T23:00"), tlv))
        // Monday 02:00 belongs to Sunday's night window
        assertTrue(ScheduleMath.isActive(social, t("2026-11-30T02:00"), tlv))
        // Thursday night -> Friday 03:00 is still blocked (started Thursday)
        assertTrue(ScheduleMath.isActive(social, t("2026-12-04T03:00"), tlv))
        // Saturday 03:00 not blocked (Friday not in schedule)
        assertFalse(ScheduleMath.isActive(social, t("2026-12-05T03:00"), tlv))
        // Sunday 03:00 not blocked (Saturday night not in schedule)
        assertFalse(ScheduleMath.isActive(social, t("2026-12-06T03:00"), tlv))
    }

    @Test fun untilFollowsMidnight() {
        assertEquals(t("2026-11-30T06:00"), ScheduleMath.activeUntil(social, t("2026-11-29T23:00"), tlv))
        assertEquals(t("2026-11-29T17:00"), ScheduleMath.activeUntil(social, t("2026-11-29T10:00"), tlv))
    }

    @Test fun adjacentRangesMerge() {
        val s = Schedule(ranges = listOf(TimeRange(8 * 60, 12 * 60), TimeRange(12 * 60, 14 * 60)))
        assertEquals(t("2026-11-29T14:00"), ScheduleMath.activeUntil(s, t("2026-11-29T09:00"), tlv))
    }

    @Test fun alwaysHasNoEnd() {
        assertNull(ScheduleMath.activeUntil(Schedule(), t("2026-11-29T09:00"), tlv))
    }

    @Test fun specificDatesAndRange() {
        val s = Schedule(dates = listOf("2026-12-01"), ranges = listOf(TimeRange(10 * 60, 11 * 60)))
        assertTrue(ScheduleMath.isActive(s, t("2026-12-01T10:30"), tlv))
        assertFalse(ScheduleMath.isActive(s, t("2026-12-02T10:30"), tlv))
        val r = Schedule(startDate = "2026-12-01", endDate = "2026-12-03")
        assertFalse(ScheduleMath.isActive(r, t("2026-11-30T12:00"), tlv))
        assertTrue(ScheduleMath.isActive(r, t("2026-12-03T23:59"), tlv))
        assertFalse(ScheduleMath.isActive(r, t("2026-12-04T00:00"), tlv))
    }

    @Test fun dstSpringForwardInNewYork() {
        val ny = ZoneId.of("America/New_York")
        // 2026-03-08 02:00 -> 03:00 in New York. Window 01:00-04:00 is 2 real hours that day.
        val s = Schedule(ranges = listOf(TimeRange(60, 240)))
        val start = t("2026-03-08T01:30", ny)
        val until = ScheduleMath.activeUntil(s, start, ny)!!
        assertEquals(t("2026-03-08T04:00", ny), until)
        assertEquals(90 * 60_000L, until - start)
    }

    @Test fun nextStart() {
        val s = Schedule(days = Schedule.SUN_TO_THU, ranges = listOf(TimeRange(8 * 60, 17 * 60)))
        // Friday 10:00 -> next start Sunday 08:00
        assertEquals(t("2026-12-06T08:00"), ScheduleMath.nextStart(s, t("2026-12-04T10:00"), tlv))
    }

    @Test fun customDayStart() {
        val cal = CalendarSpec(zone = tlv, dayStartMinute = 4 * 60)
        // At 02:00 the logical day still is yesterday, it started yesterday 04:00
        assertEquals(t("2026-11-29T04:00"), Periods.start(LimitPeriod.DAY, t("2026-11-30T02:00"), cal))
        assertEquals(t("2026-11-30T04:00"), Periods.end(LimitPeriod.DAY, t("2026-11-30T02:00"), cal))
        // Week starts Sunday 04:00
        assertEquals(t("2026-11-29T04:00"), Periods.start(LimitPeriod.WEEK, t("2026-12-02T12:00"), cal))
    }
}
