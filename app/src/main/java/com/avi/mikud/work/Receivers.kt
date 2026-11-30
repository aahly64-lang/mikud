package com.avi.mikud.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.avi.mikud.data.db.AuditEntity
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.ProfileRepository
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.enforcement.BlockAccessibilityService
import com.avi.mikud.widget.WidgetUpdater
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Run [block] in the background while keeping the broadcast alive. */
private fun BroadcastReceiver.async(block: suspend () -> Unit) {
    val pending = goAsync()
    receiverScope.launch {
        try { block() } finally { pending.finish() }
    }
}

/** Fired by the alarm set in [Scheduler]: notify about transitions and schedule the next alarm. */
@AndroidEntryPoint
class TickReceiver : BroadcastReceiver() {
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var scheduler: Scheduler
    @Inject lateinit var widgets: WidgetUpdater
    @Inject lateinit var clock: ClockGuard

    override fun onReceive(context: Context, intent: Intent) = async {
        clock.anchor()
        notifier.check()
        scheduler.reschedule()
        widgets.updateAll()
        BlockAccessibilityService.requestReevaluate(context)
    }
}

/** Restores alarms and background work after reboot or app update. Blocking state lives in Room/DataStore. */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: Scheduler
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var widgets: WidgetUpdater
    @Inject lateinit var clock: ClockGuard

    override fun onReceive(context: Context, intent: Intent) = async {
        clock.onBoot()
        scheduler.ensurePeriodicWork()
        scheduler.reschedule()
        notifier.check()
        widgets.updateAll()
    }
}

/**
 * Time / time-zone changes. Schedules use local wall-clock time so a time-zone change simply
 * re-evaluates. Moving the clock forward to skip a strict period is detected with the monotonic
 * clock and compensated (see [ClockGuard]).
 */
@AndroidEntryPoint
class TimeChangeReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: Scheduler
    @Inject lateinit var clock: ClockGuard

    override fun onReceive(context: Context, intent: Intent) = async {
        clock.onTimeChanged()
        scheduler.reschedule()
        BlockAccessibilityService.requestReevaluate(context)
    }
}

/** New apps can be added automatically to a chosen profile. */
@AndroidEntryPoint
class PackageReceiver : BroadcastReceiver() {
    @Inject lateinit var store: StateStore
    @Inject lateinit var profiles: ProfileRepository
    @Inject lateinit var apps: AppsRepository

    override fun onReceive(context: Context, intent: Intent) = async {
        val pkg = intent.data?.schemeSpecificPart ?: return@async
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return@async
        apps.refresh()
        if (intent.action != Intent.ACTION_PACKAGE_ADDED) return@async
        val target = store.settingsNow().newAppsProfileId ?: return@async
        if (pkg in apps.protectedPackages) return@async
        val p = profiles.get(target) ?: return@async
        if (p.mode == com.avi.mikud.domain.model.ListMode.BLOCKLIST) profiles.save(p.copy(apps = p.apps + pkg))
    }
}

/**
 * Detects the wall clock being moved while Strict Mode / a quick block / profile locks are active,
 * and shifts their end times by the same amount so changing the time doesn't end them early.
 */
@javax.inject.Singleton
class ClockGuard @Inject constructor(
    private val store: StateStore,
    private val profiles: ProfileRepository,
    private val misc: MiscDao,
) {
    suspend fun anchor() {
        store.putString("clock_anchor", "${System.currentTimeMillis()}:${SystemClock.elapsedRealtime()}")
    }

    suspend fun onBoot() {
        // The monotonic clock restarts at boot; we can't compare across a reboot.
        anchor()
    }

    suspend fun onTimeChanged() {
        val a = store.getString("clock_anchor")?.split(":")
        val wallNow = System.currentTimeMillis()
        val elNow = SystemClock.elapsedRealtime()
        if (a != null && a.size == 2) {
            val wall0 = a[0].toLongOrNull(); val el0 = a[1].toLongOrNull()
            if (wall0 != null && el0 != null && elNow >= el0) {
                val drift = (wallNow - wall0) - (elNow - el0)
                if (drift > 2 * 60_000L) compensate(drift)
            }
        }
        anchor()
    }

    private suspend fun compensate(drift: Long) {
        var changed = false
        val strict = store.strict.first()
        if (strict.active && strict.until != null) { store.setStrict(strict.copy(until = strict.until + drift)); changed = true }
        store.quickBlock.first()?.let { qb -> if (qb.endsAt != null) { store.setQuickBlock(qb.copy(endsAt = qb.endsAt + drift)); changed = true } }
        val now = System.currentTimeMillis()
        for (p in profiles.all()) if (p.lockedUntil > now - drift) { profiles.save(p.copy(lockedUntil = p.lockedUntil + drift)); changed = true }
        if (changed) misc.log(AuditEntity(ts = now, type = "CLOCK", message = "clock moved forward ${drift / 60000} min; locks extended"))
    }
}
