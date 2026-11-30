package com.avi.mikud.data.system

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.avi.mikud.domain.engine.CalendarSpec
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.engine.UsageSource
import com.avi.mikud.domain.model.LimitPeriod
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class AppUsage(
    var foregroundMs: Long = 0,
    var opens: Int = 0,
    var lastUsed: Long = 0,
    var longestSessionMs: Long = 0,
)

data class UsageSummary(
    val from: Long,
    val to: Long,
    val perApp: Map<String, AppUsage>,
    /** Foreground time per hour of day (0..23). */
    val hourly: LongArray,
    val unlocks: Int,
    val longestScreenSessionMs: Long,
    val longestBreakMs: Long,
) {
    fun totalMs(exclude: Set<String> = emptySet()) = perApp.filterKeys { it !in exclude }.values.sumOf { it.foregroundMs }
}

/**
 * Measures real foreground usage from UsageStatsManager events (ACTIVITY_RESUMED/PAUSED), which only
 * counts time an app is actually on screen – background time is not counted.
 * Launch counting uses a debounce so moving between screens of the same app is one launch.
 */
@Singleton
class UsageRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)

    @Volatile var calendar: CalendarSpec = CalendarSpec()
    @Volatile var ignored: Set<String> = emptySet()

    fun summarize(from: Long, to: Long, now: Long = System.currentTimeMillis()): UsageSummary {
        val perApp = HashMap<String, AppUsage>()
        val hourly = LongArray(24)
        var unlocks = 0
        var longestScreen = 0L
        var longestBreak = 0L
        val zone = calendar.zone
        val end = minOf(to, now)
        if (usm == null || end <= from) return UsageSummary(from, to, perApp, hourly, 0, 0, 0)

        val events = runCatching { usm.queryEvents(from, end) }.getOrNull()
            ?: return UsageSummary(from, to, perApp, hourly, 0, 0, 0)
        val e = UsageEvents.Event()
        var current: String? = null
        var currentStart = 0L
        val lastEnd = HashMap<String, Long>()
        var seenAny = false
        var screenOnAt: Long? = null
        var screenOffAt: Long? = null

        fun close(at: Long) {
            val p = current ?: return
            val s = currentStart
            if (at > s) {
                val u = perApp.getOrPut(p) { AppUsage() }
                val d = at - s
                u.foregroundMs += d
                u.lastUsed = maxOf(u.lastUsed, at)
                u.longestSessionMs = maxOf(u.longestSessionMs, d)
                addHourly(hourly, s, at, zone)
            }
            lastEnd[p] = at
            current = null
        }

        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val ts = e.timeStamp
            val pkg = e.packageName ?: continue
            when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    seenAny = true
                    if (pkg in ignored) { close(ts); continue }
                    if (current != pkg) {
                        close(ts)
                        val le = lastEnd[pkg]
                        val u = perApp.getOrPut(pkg) { AppUsage() }
                        if (le == null || ts - le > OPEN_DEBOUNCE_MS) u.opens++
                        u.lastUsed = maxOf(u.lastUsed, ts)
                        current = pkg; currentStart = ts
                    }
                }
                UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                    if (current == pkg) close(ts)
                    else if (!seenAny && current == null && pkg !in ignored && e.eventType == UsageEvents.Event.ACTIVITY_PAUSED) {
                        // Session started before the range: count it from the start of the range.
                        current = pkg; currentStart = from; close(ts)
                    }
                    seenAny = true
                }
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> {
                    close(ts)
                    val on = screenOnAt ?: if (!seenAny) from else null
                    if (on != null) longestScreen = maxOf(longestScreen, ts - on)
                    screenOnAt = null; screenOffAt = ts
                    seenAny = true
                }
                UsageEvents.Event.SCREEN_INTERACTIVE -> {
                    screenOffAt?.let { longestBreak = maxOf(longestBreak, ts - it) }
                    screenOnAt = ts; screenOffAt = null
                    seenAny = true
                }
                UsageEvents.Event.KEYGUARD_HIDDEN -> { unlocks++; seenAny = true }
            }
        }
        if (current != null) close(end)
        screenOnAt?.let { longestScreen = maxOf(longestScreen, end - it) }
        screenOffAt?.let { longestBreak = maxOf(longestBreak, end - it) }
        return UsageSummary(from, to, perApp, hourly, unlocks, longestScreen, longestBreak)
    }

    private fun addHourly(bins: LongArray, start: Long, end: Long, zone: ZoneId) {
        var s = start
        var guard = 0
        while (s < end && guard++ < 48) {
            val z = Instant.ofEpochMilli(s).atZone(zone)
            val nextHour = z.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant().toEpochMilli()
            val chunkEnd = minOf(end, nextHour)
            bins[z.hour] += chunkEnd - s
            s = chunkEnd
        }
    }

    // ---------------------------------------------------------------- engine source with a short cache

    private data class Cached(val at: Long, val periodStart: Long, val summary: UsageSummary)
    private val cache = HashMap<LimitPeriod, Cached>()

    fun invalidate() = synchronized(cache) { cache.clear() }

    fun current(period: LimitPeriod, now: Long = System.currentTimeMillis()): UsageSummary {
        val start = Periods.start(period, now, calendar)
        synchronized(cache) {
            cache[period]?.let { if (it.periodStart == start && now - it.at < CACHE_MS && now >= it.at) return it.summary }
        }
        val s = summarize(start, Periods.end(period, now, calendar), now)
        synchronized(cache) { cache[period] = Cached(now, start, s) }
        return s
    }

    val source: UsageSource = object : UsageSource {
        override fun usageMs(period: LimitPeriod): Map<String, Long> = current(period).perApp.mapValues { it.value.foregroundMs }
        override fun opens(period: LimitPeriod): Map<String, Int> = current(period).perApp.mapValues { it.value.opens }
    }

    companion object {
        const val OPEN_DEBOUNCE_MS = 10_000L
        const val CACHE_MS = 15_000L
    }
}
