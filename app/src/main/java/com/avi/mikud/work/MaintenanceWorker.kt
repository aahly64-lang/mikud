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
) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val snap = rules.awaitLoaded()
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
