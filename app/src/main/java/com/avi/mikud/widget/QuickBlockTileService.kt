package com.avi.mikud.widget

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.ui.components.plainDuration
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Quick Settings tile: starts a quick block with the last used selection; when active, opens the app. */
@AndroidEntryPoint
class QuickBlockTileService : TileService() {
    @Inject lateinit var rules: RuleStore
    @Inject lateinit var control: ControlRepository
    @Inject lateinit var store: StateStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    private fun refresh() {
        scope.launch {
            val snap = rules.awaitLoaded()
            val qb = snap.quickBlock
            val active = qb != null && rules.engine.quickBlockActive(qb, System.currentTimeMillis())
            val t = qsTile ?: return@launch
            t.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            t.label = getString(R.string.tile_label)
            if (Build.VERSION.SDK_INT >= 29) {
                t.subtitle = if (active) qb!!.endsAt?.let { plainDuration(it - System.currentTimeMillis()) } ?: getString(R.string.tile_on)
                else getString(R.string.tile_minutes, store.quickPreset.first().minutes)
            }
            t.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val snap = rules.awaitLoaded()
            val qb = snap.quickBlock
            val active = qb != null && rules.engine.quickBlockActive(qb, System.currentTimeMillis())
            val preset = store.quickPreset.first()
            val empty = preset.apps.isEmpty() && preset.categories.isEmpty() && preset.websites.isEmpty() && preset.mode == com.avi.mikud.domain.model.ListMode.BLOCKLIST
            if (active || empty) openApp() else {
                control.startQuickBlock(preset)
                refresh()
            }
        }
    }

    private fun openApp() {
        val i = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_QUICK_BLOCK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(i)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
