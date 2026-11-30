package com.avi.mikud.enforcement

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.avi.mikud.data.db.BlockEventEntity
import com.avi.mikud.data.db.EventDao
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.domain.engine.BlockReason
import com.avi.mikud.domain.engine.DecisionType
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Optional: hides notifications from apps that are blocked by a profile with "block notifications" on.
 * Only the package name is looked at – notification text is never read or stored.
 * Calls, alarms, ongoing/foreground notifications and essential/system apps are always left alone.
 */
@AndroidEntryPoint
class NotificationBlockerService : NotificationListenerService() {
    @Inject lateinit var rules: RuleStore
    @Inject lateinit var events: EventDao
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        val pkg = n.packageName ?: return
        if (pkg == packageName || n.isOngoing) return
        val cat = n.notification.category
        if (cat == Notification.CATEGORY_CALL || cat == Notification.CATEGORY_ALARM || cat == Notification.CATEGORY_REMINDER ||
            cat == Notification.CATEGORY_NAVIGATION || cat == "sys" || cat == Notification.CATEGORY_SYSTEM) return
        if (n.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return
        scope.launch {
            val snap = rules.snapshot.value
            if (snap.profiles.none { it.enabled && it.blockNotifications }) return@launch
            val st = rules.engineState(snap = snap)
            val d = rules.engine.evaluateApp(pkg, st)
            if (d.type != DecisionType.BLOCK) return@launch
            val ids = d.matches.mapNotNull { it.profileId }.toSet()
            val shouldHide = snap.profiles.any { it.id in ids && it.blockNotifications }
            if (shouldHide) {
                runCatching { cancelNotification(n.key) }
                events.insert(BlockEventEntity(ts = System.currentTimeMillis(), pkg = pkg, kind = "NOTIFICATION", reason = BlockReason.NONE.name, profileId = ids.firstOrNull()))
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
