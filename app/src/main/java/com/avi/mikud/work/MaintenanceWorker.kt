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
    private val parentAlerts: ParentAlerts,
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val snap = rules.awaitLoaded()
        // Parent mode: keep the backup password and any open request in sync.
        if (snap.settings.familyRole == "child") {
            // The blocking service was switched off: tell the parent (once until it is back on).
            val a11y = perms.accessibility()
            if (!a11y && store.getString("fam_a11y_off") == null) { parentControl.report("a11y_off"); store.putString("fam_a11y_off", "1") }
            if (a11y) store.putString("fam_a11y_off", null)
            parentControl.startLoop()
            parentControl.sync()
        }
        if (snap.settings.familyRole == "parent") runCatching { parentAlerts.check() }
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
