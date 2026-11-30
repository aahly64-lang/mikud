package com.avi.mikud.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.ui.components.plainDuration
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rules: RuleStore,
    private val store: StateStore,
) {
    suspend fun updateAll() {
        val mgr = AppWidgetManager.getInstance(context)
        val ids = mgr.getAppWidgetIds(ComponentName(context, StatusWidget::class.java))
        runCatching { TileService.requestListeningState(context, ComponentName(context, QuickBlockTileService::class.java)) }
        if (ids.isEmpty()) return
        val snap = rules.awaitLoaded()
        val st = rules.engineState(snap = snap)
        val now = st.now
        val qb = snap.quickBlock?.takeIf { rules.engine.quickBlockActive(it, now) }
        val active = snap.profiles.filter { rules.engine.isProfileBlocking(it, st) }
        val status = when {
            qb != null -> context.getString(R.string.w_quick_active, qb.endsAt?.let { plainDuration(it - now) } ?: "∞")
            active.isNotEmpty() -> context.getString(R.string.w_profiles_active, active.joinToString { it.name })
            else -> context.getString(R.string.w_nothing_active)
        }
        val preset = store.quickPreset.first()
        for (id in ids) {
            val v = RemoteViews(context.packageName, R.layout.widget_status)
            v.setTextViewText(R.id.widget_status, status)
            v.setTextViewText(R.id.widget_button, if (qb != null) context.getString(R.string.w_open) else context.getString(R.string.w_start, preset.minutes))
            v.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 10,
                Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            val buttonIntent = if (qb != null)
                PendingIntent.getActivity(context, 11, Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_QUICK_BLOCK), PendingIntent.FLAG_IMMUTABLE)
            else PendingIntent.getBroadcast(context, 12, Intent(context, StatusWidget::class.java).setAction(ACTION_START), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.widget_button, buttonIntent)
            mgr.updateAppWidget(id, v)
        }
    }

    companion object { const val ACTION_START = "com.avi.mikud.WIDGET_START" }
}

/** Home-screen widget: current status + one-tap quick block. */
@AndroidEntryPoint
class StatusWidget : AppWidgetProvider() {
    @Inject lateinit var updater: WidgetUpdater
    @Inject lateinit var control: ControlRepository
    @Inject lateinit var store: StateStore

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == WidgetUpdater.ACTION_START) {
            val p = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    val preset = store.quickPreset.first()
                    val empty = preset.apps.isEmpty() && preset.categories.isEmpty() && preset.websites.isEmpty() && preset.mode == com.avi.mikud.domain.model.ListMode.BLOCKLIST
                    if (empty) context.startActivity(Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_QUICK_BLOCK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    else control.startQuickBlock(preset)
                    updater.updateAll()
                } finally { p.finish() }
            }
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val p = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { try { updater.updateAll() } finally { p.finish() } }
    }
}
