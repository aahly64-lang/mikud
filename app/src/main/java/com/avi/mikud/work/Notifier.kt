package com.avi.mikud.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.db.FocusDao
import com.avi.mikud.data.db.FocusSessionEntity
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.domain.engine.Pomodoro
import com.avi.mikud.domain.model.NotifKind
import com.avi.mikud.domain.model.PomodoroPhaseType
import com.avi.mikud.domain.model.notifEnabled
import com.avi.mikud.ui.components.plainDuration
import com.avi.mikud.util.AppJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Detects state transitions (profile started/ended, quick block ended, strict ended, pomodoro phase)
 * and posts the notifications the user enabled. Called from alarms, the periodic worker and the app.
 */
@Singleton
class Notifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rules: RuleStore,
    private val store: StateStore,
    private val focus: FocusDao,
) {
    @Serializable
    private data class Seen(
        val blocking: Set<Long> = emptySet(),
        val quickActive: Boolean = false,
        val strictActive: Boolean = false,
        val pomoStart: Long = 0,
        val pomoPhase: Int = -1,
        val pomoRecorded: Int = 0,
        val pausedProfiles: Set<Long> = emptySet(),
        val preNotified: Set<String> = emptySet(),
    )

    init { createChannels() }

    private fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, context.getString(R.string.ch_status), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_FOCUS, context.getString(R.string.ch_focus), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, context.getString(R.string.ch_alerts), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_REPORTS, context.getString(R.string.ch_reports), NotificationManager.IMPORTANCE_LOW))
    }

    suspend fun check() {
        val snap = rules.awaitLoaded()
        val st = rules.engineState(snap = snap)
        val now = st.now
        val s = snap.settings
        val prev = store.getString("notifier")?.let { runCatching { AppJson.decodeFromString(Seen.serializer(), it) }.getOrNull() } ?: Seen()

        val blocking = snap.profiles.filter { rules.engine.isProfileBlocking(it, st) }
        val blockingIds = blocking.map { it.id }.toSet()
        val quickActive = snap.quickBlock?.let { rules.engine.quickBlockActive(it, now) } == true
        val strictActive = rules.engine.strictActive(snap.strict, now)
        val paused = snap.profiles.filter { it.pausedUntil > now }.map { it.id }.toSet()

        for (p in blocking) if (p.id !in prev.blocking && s.notifEnabled(NotifKind.BLOCK_START))
            post(CH_STATUS, 1000 + p.id.toInt(), context.getString(R.string.n_block_started, p.name), null)
        for (id in prev.blocking - blockingIds) {
            val p = snap.profiles.find { it.id == id } ?: continue
            if (s.notifEnabled(NotifKind.BLOCK_END)) post(CH_STATUS, 1000 + id.toInt(), context.getString(R.string.n_block_ended, p.name), null)
        }
        // "Block starts in 5 minutes"
        val pre = mutableSetOf<String>()
        if (s.notifEnabled(NotifKind.BEFORE_BLOCK)) for (p in snap.profiles) {
            if (!p.enabled || !p.useSchedule || p.id in blockingIds || p.pausedUntil > now) continue
            val start = com.avi.mikud.domain.engine.ScheduleMath.nextStart(p.schedule, now, st.calendar.zone) ?: continue
            if (start > now && start - now <= 6 * 60_000L) {
                val key = "${p.id}:$start"
                pre += key
                if (key !in prev.preNotified) post(CH_STATUS, 4000 + p.id.toInt(), context.getString(R.string.n_block_soon, p.name), null)
            }
        }
        for (id in prev.pausedProfiles - paused) {
            val p = snap.profiles.find { it.id == id } ?: continue
            if (s.notifEnabled(NotifKind.PAUSE_ENDING)) post(CH_STATUS, 3000 + id.toInt(), context.getString(R.string.n_pause_ended, p.name), null)
        }
        if (prev.quickActive && !quickActive && s.notifEnabled(NotifKind.BLOCK_END)) post(CH_STATUS, 2, context.getString(R.string.n_quick_ended), null)
        if (!quickActive && snap.quickBlock != null) {
            val qb = snap.quickBlock
            val end = qb.endsAt ?: now
            focus.insert(FocusSessionEntity(startedAt = qb.startedAt, endedAt = end, workMinutes = ((end - qb.startedAt) / 60_000).toInt(), kind = "QUICK_BLOCK"))
            store.setQuickBlock(null)
        }
        if (prev.strictActive && !strictActive) {
            if (s.notifEnabled(NotifKind.STRICT_ENDED)) post(CH_STATUS, 3, context.getString(R.string.n_strict_ended), null)
            if (snap.strict.active && snap.strict.until != null && now >= snap.strict.until) store.setStrict(com.avi.mikud.domain.model.StrictState())
        }

        // Pomodoro phases + recording completed work phases.
        var pomoStart = 0L; var pomoPhase = -1; var recorded = 0
        snap.pomodoro?.let { run ->
            pomoStart = run.startedAt
            recorded = if (prev.pomoStart == run.startedAt) prev.pomoRecorded else 0
            val done = Pomodoro.completedWork(run, now)
            if (done > recorded) {
                repeat(done - recorded) {
                    focus.insert(FocusSessionEntity(startedAt = now - run.config.workMin * 60_000L, endedAt = now, workMinutes = run.config.workMin, kind = "POMODORO"))
                }
                recorded = done
            }
            val phase = Pomodoro.phaseAt(run, now)
            pomoPhase = phase?.index ?: -2
            if (prev.pomoStart == run.startedAt && prev.pomoPhase != pomoPhase) {
                val text = when (phase?.type) {
                    PomodoroPhaseType.WORK -> context.getString(R.string.n_pomo_work, run.config.workMin)
                    PomodoroPhaseType.SHORT_BREAK -> context.getString(R.string.n_pomo_break, run.config.shortBreakMin)
                    PomodoroPhaseType.LONG_BREAK -> context.getString(R.string.n_pomo_long, run.config.longBreakMin)
                    null -> context.getString(R.string.n_pomo_done)
                }
                post(CH_FOCUS, 4, text, null, sound = run.config.sound, vibrate = run.config.vibrate)
            }
            if (phase == null) store.setPomodoroRun(null)
        }

        store.putString("notifier", AppJson.encodeToString(Seen.serializer(),
            Seen(blockingIds, quickActive, strictActive, pomoStart, pomoPhase, recorded, paused, pre)))
    }

    fun budgetEnded(pkg: String, label: String) {
        val s = rules.snapshot.value.settings
        if (!s.notifEnabled(NotifKind.BUDGET_ENDED)) return
        post(CH_ALERTS, 5000 + (pkg.hashCode() and 0xfff), context.getString(R.string.n_budget_ended, label), null)
    }

    fun budgetWarning(pkg: String, label: String, minutes: Long) {
        if (!rules.snapshot.value.settings.notifEnabled(NotifKind.BUDGET_WARNING)) return
        post(CH_ALERTS, 5000 + (pkg.hashCode() and 0xfff), context.getString(R.string.warn_budget_left, label, minutes), null)
    }

    fun goalExceeded(id: Long, text: String) {
        if (!rules.snapshot.value.settings.notifEnabled(NotifKind.GOALS)) return
        post(CH_ALERTS, 8000 + id.toInt(), context.getString(R.string.n_goal_exceeded), text)
    }

    fun serviceMissing(strict: Boolean) {
        if (!rules.snapshot.value.settings.notifEnabled(NotifKind.PERMISSION_MISSING)) return
        post(CH_ALERTS, 6, context.getString(R.string.n_service_off_title),
            context.getString(if (strict) R.string.n_service_off_strict else R.string.n_service_off_body))
    }

    fun cancelServiceWarning() = NotificationManagerCompat.from(context).cancel(6)
    fun cancel(id: Int) = NotificationManagerCompat.from(context).cancel(id)

    fun report(title: String, body: String) = post(CH_REPORTS, 7, title, body)

    fun post(channel: String, id: Int, title: String, body: String?, sound: Boolean = true, vibrate: Boolean = true, action: String? = null) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33) return
        val pi = PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_mikud)
            .setContentTitle(title)
            .setContentIntent(pi)
            .setAutoCancel(true)
        if (body != null) b.setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
        if (!sound) b.setSilent(true)
        if (!vibrate) b.setVibrate(longArrayOf(0))
        runCatching { NotificationManagerCompat.from(context).notify(id, b.build()) }
    }

    fun durationText(ms: Long) = plainDuration(ms)

    companion object {
        const val CH_STATUS = "status"
        const val CH_FOCUS = "focus"
        const val CH_ALERTS = "alerts"
        const val CH_REPORTS = "reports"
    }
}
