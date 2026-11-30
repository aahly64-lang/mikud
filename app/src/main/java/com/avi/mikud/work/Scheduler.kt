package com.avi.mikud.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.ProfileRepository
import com.avi.mikud.domain.engine.Pomodoro
import com.avi.mikud.domain.engine.ScheduleMath
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules one alarm at the next moment the blocking state can change (quick block end, pause end,
 * schedule start/end, strict end, pomodoro phase). Uses exact alarms when the user allowed them,
 * otherwise inexact alarms (enforcement itself does not depend on the alarm: the accessibility
 * service re-checks the rules whenever an app is opened and every 20s while one is in use).
 */
@Singleton
class Scheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profiles: ProfileRepository,
    private val store: StateStore,
) {
    suspend fun reschedule() {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val times = mutableListOf<Long>()
        store.quickBlock.first()?.endsAt?.let(times::add)
        store.strict.first().let { s -> if (s.active) { s.until?.let(times::add); if (s.releaseRequestedAt > 0) times += s.releaseRequestedAt + store.settingsNow().cooldownSeconds * 1000L } }
        store.pomodoroRun.first()?.let { run -> Pomodoro.phaseAt(run, now)?.endsAt?.let(times::add) }
        for (p in profiles.all()) {
            if (!p.enabled) continue
            if (p.pausedUntil > now) times += p.pausedUntil
            if (p.lockedUntil > now) times += p.lockedUntil
            if (p.useSchedule) {
                if (ScheduleMath.isActive(p.schedule, now, zone)) ScheduleMath.activeUntil(p.schedule, now, zone)?.let(times::add)
                else ScheduleMath.nextStart(p.schedule, now, zone)?.let { times += it; times += it - 5 * 60_000L }
            }
        }
        val next = times.filter { it > now + 500 }.minOrNull()
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(context, 1, Intent(context, TickReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (next == null) { am.cancel(pi); return }
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
    }

    fun ensurePeriodicWork() {
        val req = PeriodicWorkRequestBuilder<MaintenanceWorker>(30, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("maintenance", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}
