package com.avi.mikud.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.avi.mikud.R
import com.avi.mikud.data.family.FamilyRepository
import com.avi.mikud.data.prefs.StateStore
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Parent phone: notifications about the children (requests, attempts to get around Mikud, silence, places). */
@Singleton
class ParentAlerts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val family: FamilyRepository,
    private val store: StateStore,
    private val notifier: Notifier,
) {
    /** Parent phone: a notification for new requests, attempts to get around Mikud and a child that went silent. */
    suspend fun check() {
        val o = family.overview() ?: run { if (store.getString("pa_zones") == "1") scheduleFastPoll(true); return }
        val ctx = context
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
        zoneAlerts(o)
        // Places set for a child: look more often than the 30-minute background work.
        scheduleFastPoll(o.children.any { it.policy?.zones?.isNotEmpty() == true })
    }

    /** "Arrived at / left a place" from each child's last status. */
    private suspend fun zoneAlerts(o: com.avi.mikud.data.family.ParentOverview) {
        for (c in o.children) {
            val evs = c.report?.zev.orEmpty()
            if (evs.isEmpty()) continue
            val key = "pa_zone_${c.id}"
            val last = store.getString(key)?.toLongOrNull()
            val newest = evs.maxOf { it.at }
            // First look after install / update: don't replay old events.
            if (last == null) { store.putString(key, newest.toString()); continue }
            evs.filter { it.at > last }.sortedBy { it.at }.forEach { e ->
                val name = c.policy?.zones?.firstOrNull { it.id == e.z }?.name ?: e.n
                val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(e.at))
                notifier.post(Notifier.CH_ALERTS, 45 + (e.at % 1000).toInt(),
                    context.getString(if (e.inside) R.string.pc_n_zone_in else R.string.pc_n_zone_out, c.name, name), time,
                    action = com.avi.mikud.MainActivity.ACTION_PARENT)
            }
            if (newest > last) store.putString(key, newest.toString())
        }
    }

    fun scheduleFastPoll(on: Boolean) {
        val am = context.getSystemService(android.app.AlarmManager::class.java) ?: return
        val pi = android.app.PendingIntent.getBroadcast(context, 3, android.content.Intent(context, ParentPollReceiver::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        receiverScope.launch { store.putString("pa_zones", if (on) "1" else null) }
        if (!on) { am.cancel(pi); return }
        // Inexact and battery-friendly: Android may stretch it to ~10 minutes when the phone is idle.
        am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 3 * 60_000L, pi)
    }

}

private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Every few minutes while a child has places: check for "arrived / left". */
@AndroidEntryPoint
class ParentPollReceiver : BroadcastReceiver() {
    @Inject lateinit var alerts: ParentAlerts
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runCatching { alerts.check() }.onFailure { alerts.scheduleFastPoll(true) }
            } finally { pending.finish() }
        }
    }
}
