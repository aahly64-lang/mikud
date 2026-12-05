package com.avi.mikud.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.avi.mikud.R
import com.avi.mikud.data.db.DailyDeviceEntity
import com.avi.mikud.data.db.DailyUsageEntity
import com.avi.mikud.data.db.EventDao
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.data.db.UsageDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.model.NotifKind
import com.avi.mikud.domain.model.notifEnabled
import com.avi.mikud.enforcement.BlockAccessibilityService
import com.avi.mikud.widget.WidgetUpdater
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.LocalDate
import java.time.LocalTime

/**
 * Runs every ~30 min (WorkManager respects Doze and battery saver):
 *  - stores daily usage snapshots so statistics outlive Android's own short history
 *  - warns if the blocking service is off while rules are active
 *  - daily/weekly report notifications, pruning old data, rescheduling alarms
 */
@HiltWorker
class MaintenanceWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val rules: RuleStore,
    private val usage: UsageRepository,
    private val usageDao: UsageDao,
    private val events: EventDao,
    private val misc: MiscDao,
    private val store: StateStore,
    private val perms: PermissionChecker,
    private val notifier: Notifier,
    private val scheduler: Scheduler,
    private val widgets: WidgetUpdater,
    private val clock: ClockGuard,
    private val apps: com.avi.mikud.data.system.AppsRepository,
    private val family: com.avi.mikud.data.family.FamilyRepository,
    private val parentControl: com.avi.mikud.enforcement.ParentControl,
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val snap = rules.awaitLoaded()
        // Parent mode: keep the backup password and any open request in sync.
        if (snap.settings.familyRole == "child") {
            // The blocking service was switched off: tell the parent (once until it is back on).
            val a11y = perms.accessibility()
            if (!a11y && store.getString("fam_a11y_off") == null) { parentControl.report("a11y_off"); store.putString("fam_a11y_off", "1") }
            if (a11y) store.putString("fam_a11y_off", null)
            parentControl.sync()
        }
        if (snap.settings.familyRole == "parent") runCatching { parentAlerts() }
        val st = rules.engineState(snap = snap)
        val cal = st.calendar
        val now = st.now
        clock.anchor()

        if (perms.usageAccess()) {
            val today = Periods.logicalDate(now, cal)
            for (date in listOf(today.minusDays(1), today)) snapshotDay(date, cal)
        }

        val rulesActive = snap.profiles.any { it.enabled } || snap.quickBlock != null || snap.pomodoro != null
        if (rulesActive && !perms.accessibility()) notifier.serviceMissing(rules.engine.strictActive(snap.strict, now))
        else if (BlockAccessibilityService.isRunning) notifier.cancelServiceWarning()

        reports(now, cal)
        goalAlerts(now, cal, snap.settings.statsExcluded)
        events.prune(now - 400L * 86_400_000L)
        misc.pruneLog(now - 60L * 86_400_000L)
        notifier.check()
        scheduler.reschedule()
        widgets.updateAll()
        return Result.success()
    }

    /** Parent phone: a notification for new requests, attempts to get around Mikud and a child that went silent. */
    private suspend fun parentAlerts() {
        val o = family.overview() ?: return
        val ctx = applicationContext
        val seenReq = store.getString("pa_req").orEmpty().split(',').toSet()
        val newReq = o.requests.filter { it.id !in seenReq }
        newReq.firstOrNull()?.let { r ->
            notifier.post(Notifier.CH_ALERTS, 41, ctx.getString(R.string.pc_n_request, r.childName, r.minutes), r.reason.ifBlank { null },
                action = com.avi.mikud.MainActivity.ACTION_PARENT)
        }
        store.putString("pa_req", o.requests.joinToString(",") { it.id })
        val lastEv = store.getString("pa_ev")?.toLongOrNull() ?: System.currentTimeMillis()
        var maxEv = lastEv
        for (c in o.children) {
            val fresh = c.events.filter { it.at > lastEv }
            fresh.maxOfOrNull { it.at }?.let { maxEv = maxOf(maxEv, it) }
            fresh.lastOrNull()?.let { e ->
                notifier.post(Notifier.CH_ALERTS, 42, ctx.getString(R.string.pc_n_event, c.name), com.avi.mikud.ui.screens.eventText(ctx, e.type),
                    action = com.avi.mikud.MainActivity.ACTION_PARENT)
            }
            // Today's time is used up – once a day.
            val rep = c.report
            if (c.policy?.alertTimeUp != false && rep != null && rep.st == "limit") {
                val day = java.time.LocalDate.now().toString()
                val k = "pa_lim_${c.id}"
                if (store.getString(k) != day) {
                    notifier.post(Notifier.CH_ALERTS, 44, ctx.getString(R.string.pc_n_time_up, c.name), null, action = com.avi.mikud.MainActivity.ACTION_PARENT)
                    store.putString(k, day)
                }
            }
            // Silent for 12 hours (phone off, no internet, or Mikud removed) – once per silence.
            val seen = c.seen ?: continue
            val key = "pa_off_${c.id}"
            if (System.currentTimeMillis() - seen > 12 * 3_600_000L) {
                if (store.getString(key) != seen.toString()) {
                    notifier.post(Notifier.CH_ALERTS, 43, ctx.getString(R.string.pc_n_offline, c.name), ctx.getString(R.string.pc_n_offline_body),
                        action = com.avi.mikud.MainActivity.ACTION_PARENT)
                    store.putString(key, seen.toString())
                }
            }
        }
        store.putString("pa_ev", maxEv.toString())
    }

    private suspend fun snapshotDay(date: LocalDate, cal: com.avi.mikud.domain.engine.CalendarSpec) {
        val from = Periods.dayStartOf(date, cal)
        val to = Periods.dayStartOf(date.plusDays(1), cal)
        val s = usage.summarize(from, to)
        val rows = s.perApp.filter { it.value.foregroundMs > 0 || it.value.opens > 0 }
            .map { (pkg, u) -> DailyUsageEntity(date.toString(), pkg, u.foregroundMs, u.opens) }
        usageDao.deleteDate(date.toString())
        if (rows.isNotEmpty()) usageDao.upsert(rows)
        usageDao.upsertDevice(DailyDeviceEntity(date.toString(), s.unlocks, s.longestScreenSessionMs, s.longestBreakMs))
    }

    /** Notify once a day when a "less than X minutes" goal has been exceeded. */
    private suspend fun goalAlerts(now: Long, cal: com.avi.mikud.domain.engine.CalendarSpec, excludedStats: Set<String>) {
        if (!perms.usageAccess()) return
        val goals = misc.goals().mapNotNull { e -> runCatching { com.avi.mikud.util.AppJson.decodeFromString(com.avi.mikud.domain.model.Goal.serializer(), e.json).copy(id = e.id) }.getOrNull() }
            .filter { it.type == com.avi.mikud.domain.model.GoalType.TOTAL_SCREEN_TIME || it.type == com.avi.mikud.domain.model.GoalType.CATEGORY_TIME }
        if (goals.isEmpty()) return
        val today = Periods.logicalDate(now, cal).toString()
        val sent = store.getString("goal_alerts")?.takeIf { it.startsWith("$today|") }?.substringAfter('|')?.split(',')?.toMutableSet() ?: mutableSetOf()
        val s = usage.summarize(Periods.dayStartOf(Periods.logicalDate(now, cal), cal), now)
        val excluded = usage.ignored + excludedStats
        for (g in goals) {
            if (g.id.toString() in sent) continue
            val used = s.perApp.filterKeys { it !in excluded && (g.category == null || apps.categoryOf(it) == g.category) }.values.sumOf { it.foregroundMs }
            if (used > g.target * 60_000L) {
                notifier.goalExceeded(g.id, applicationContext.getString(R.string.n_goal_exceeded_body, g.target))
                sent += g.id.toString()
            }
        }
        store.putString("goal_alerts", "$today|" + sent.joinToString(","))
    }

    private suspend fun reports(now: Long, cal: com.avi.mikud.domain.engine.CalendarSpec) {
        val settings = store.settingsNow()
        val today = Periods.logicalDate(now, cal)
        val nowTime = LocalTime.now()
        val ctx = applicationContext
        if (settings.notifEnabled(NotifKind.DAILY_REPORT) && nowTime.hour >= 21 && store.getString("daily_report") != today.toString()) {
            val from = Periods.dayStartOf(today, cal)
            val s = usage.summarize(from, now)
            val total = s.totalMs(usage.ignored + settings.statsExcluded)
            val blocked = events.count("APP", from, now) + events.count("WEB", from, now)
            notifier.report(ctx.getString(R.string.n_daily_title), ctx.getString(R.string.n_daily_body, notifier.durationText(total), blocked, s.unlocks))
            store.putString("daily_report", today.toString())
        }
        val weekStart = Periods.logicalDate(Periods.start(com.avi.mikud.domain.model.LimitPeriod.WEEK, now, cal), cal)
        if (settings.notifEnabled(NotifKind.WEEKLY_REPORT) && today == weekStart && nowTime.hour >= 9 && store.getString("weekly_report") != today.toString()) {
            val rows = usageDao.sumByDate(today.minusDays(7).toString(), today.minusDays(1).toString())
            val total = rows.sumOf { it.ms }
            notifier.report(ctx.getString(R.string.n_weekly_title), ctx.getString(R.string.n_weekly_body, notifier.durationText(total), notifier.durationText(total / 7)))
            store.putString("weekly_report", today.toString())
        }
    }
}
