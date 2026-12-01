package com.avi.mikud.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.domain.model.QuickPreset
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Debug builds only (src/debug): lets the emulator smoke test start a real quick block from adb.
 *   adb shell am broadcast -a com.avi.mikud.debug.QUICK_BLOCK -n <pkg>/com.avi.mikud.debug.DebugControlReceiver --es pkg <target> --ei minutes 5
 */
@AndroidEntryPoint
class DebugControlReceiver : BroadcastReceiver() {
    @Inject lateinit var control: ControlRepository
    @Inject lateinit var family: com.avi.mikud.data.family.FamilyApi

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.getBooleanExtra("ping", false)) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                val r = family.call("ping")
                Log.i("MikudSmoke", "family ping: ok=${r.ok} error=${r.error} body=${r.body}")
                pending.finish()
            }
            return
        }
        val target = intent.getStringExtra("pkg") ?: return
        val minutes = intent.getIntExtra("minutes", 5)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                control.startQuickBlock(QuickPreset(apps = setOf(target), categories = emptySet(), minutes = minutes))
                Log.i("MikudSmoke", "quick block started for $target ($minutes min)")
            } catch (t: Throwable) {
                Log.e("MikudSmoke", "quick block failed", t)
            } finally {
                pending.finish()
            }
        }
    }
}
