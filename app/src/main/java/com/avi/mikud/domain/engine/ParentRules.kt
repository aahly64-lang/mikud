package com.avi.mikud.domain.engine

import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.ParentPolicy
import com.avi.mikud.domain.model.TimeWindow
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** The parent's rules on a supervised child's phone. Everything needed is precomputed, the checks are pure. */
data class ParentState(
    val policy: ParentPolicy,
    /** Free time approved from a request (in addition to [ParentPolicy.freeUntil]). */
    val requestFreeUntil: Long = 0,
    /** Shabbat / Yom Tov lock is on until then (null = not now). */
    val shabbatUntil: Long? = null,
    /** Installed after the parent turned on "new apps need approval", and not approved yet. */
    val unapprovedApps: Set<String> = emptySet(),
    /** Logical date for the daily bonus (yyyy-MM-dd). */
    val today: String = "",
    /** Friday, Saturday or Yom Tov: [ParentPolicy.freeDayLimitMin] applies. */
    val freeDay: Boolean = false,
) {
    fun freeUntil() = maxOf(policy.freeUntil, requestFreeUntil)

    /** Free time is shown/used only while no lock is on. */
    fun locked(now: Long) = now < policy.lockUntil
}

object ParentRules {

    /** Whether the parent's rules block [pkg] now, and why. Protected packages are handled by the caller. */
    fun match(pkg: String, essential: Boolean, st: EngineState, ps: ParentState? = st.parent): Match? {
        ps ?: return null
        val p = ps.policy
        val now = st.now
        // The parent's own choices win over the child's "essential" list.
        if (pkg in p.blockedApps) return Match(BlockReason.PARENT_APP, null, null, null)
        if (pkg in p.allowedApps) return null
        if (pkg in ps.unapprovedApps) return Match(BlockReason.PARENT_NEW_APP, null, null, null)
        if (p.blockedCategories.isNotEmpty() && st.categoryOf(pkg).name in p.blockedCategories) return Match(BlockReason.PARENT_APP, null, null, null)
        if (p.blockBrowsers && pkg in st.allBrowsers) return Match(BlockReason.PARENT_APP, null, null, null)
        if (essential) return null
        // "Lock now" always wins, also over free time that was approved earlier.
        if (now < p.lockUntil) return Match(BlockReason.PARENT_LOCK, null, null, p.lockUntil.takeIf { it < ParentPolicy.FOREVER })
        if (now < ps.freeUntil()) return null
        ps.shabbatUntil?.let { return Match(BlockReason.SHABBAT, null, null, it) }
        activeWindow(p.windows, now, st.calendar.zone)?.let { (w, end) -> return Match(BlockReason.PARENT_SCHEDULE, null, w.name.ifBlank { null }, end) }
        p.appLimits[pkg]?.let { lim ->
            val used = st.usage.usageMs(LimitPeriod.DAY)[pkg] ?: 0
            if (used >= lim * 60_000L) return Match(BlockReason.PARENT_LIMIT, null, null, null, pkg)
        }
        if (p.categoryLimits.isNotEmpty()) {
            val cat = st.categoryOf(pkg).name
            p.categoryLimits[cat]?.let { lim ->
                val used = st.usage.usageMs(LimitPeriod.DAY).filterKeys { st.categoryOf(it).name == cat }.values.sum()
                if (used >= lim * 60_000L) return Match(BlockReason.PARENT_LIMIT, null, null, null, cat)
            }
        }
        if (limitMin(ps) > 0 && totalUsedMs(st) >= allowedMs(ps)) return Match(BlockReason.PARENT_LIMIT, null, null, null)
        return null
    }

    /** Today's daily limit in minutes (0 = none): the free-day limit on Friday / Saturday / Yom Tov. */
    fun limitMin(ps: ParentState): Int =
        if (ps.freeDay && ps.policy.freeDayLimitMin > 0) ps.policy.freeDayLimitMin else ps.policy.dailyLimitMin

    /** Minutes left today under the daily limit (null = no limit). */
    fun remainingMs(st: EngineState, ps: ParentState? = st.parent): Long? {
        ps ?: return null
        if (limitMin(ps) <= 0) return null
        return (allowedMs(ps) - totalUsedMs(st)).coerceAtLeast(0)
    }

    fun allowedMs(ps: ParentState): Long {
        val bonus = if (ps.policy.bonusDate == ps.today) ps.policy.bonusMin else 0
        return (limitMin(ps) + bonus).coerceAtLeast(0) * 60_000L
    }

    fun totalUsedMs(st: EngineState): Long =
        st.usage.usageMs(LimitPeriod.DAY).filterKeys { it !in st.protectedPackages && it !in st.essentialApps }.values.sum()

    /** The window that covers [now] and when it ends. */
    fun activeWindow(windows: List<TimeWindow>, now: Long, zone: ZoneId): Pair<TimeWindow, Long>? {
        if (windows.isEmpty()) return null
        val t = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        val minute = t.hour * 60 + t.minute
        val today = t.dayOfWeek.value
        val yesterday = if (today == 1) 7 else today - 1
        for (w in windows) {
            if (w.startMin == w.endMin) continue
            val cross = w.endMin < w.startMin
            // Started today
            if (today in w.days && minute >= w.startMin && (cross || minute < w.endMin)) {
                val endDay = if (cross) t.toLocalDate().plusDays(1) else t.toLocalDate()
                return w to endDay.atStartOfDay(zone).plusMinutes(w.endMin.toLong()).toInstant().toEpochMilli()
            }
            // Started yesterday and crosses midnight
            if (cross && yesterday in w.days && minute < w.endMin) {
                return w to t.toLocalDate().atStartOfDay(zone).plusMinutes(w.endMin.toLong()).toInstant().toEpochMilli()
            }
        }
        return null
    }

    /** Short state for the parent's screen: "lock" / "free" / "shabbat" / "window" / "limit" / "normal". */
    fun stateName(st: EngineState, ps: ParentState? = st.parent): String {
        ps ?: return "normal"
        val now = st.now
        return when {
            now < ps.policy.lockUntil -> "lock"
            ps.policy.releaseAll -> "open"
            now < ps.freeUntil() -> "free"
            ps.shabbatUntil != null -> "shabbat"
            activeWindow(ps.policy.windows, now, st.calendar.zone) != null -> "window"
            limitMin(ps) > 0 && totalUsedMs(st) >= allowedMs(ps) -> "limit"
            else -> "normal"
        }
    }
}
