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
                // The whole pairing through the app's own HTTP code: new family, code, join.
                val fam = family.call("createFamily", "parentName" to "smoke", "email" to "nobody@example.com")
                Log.i("MikudSmoke", "family create: error=${fam.error} body=${fam.body}")
                val code = family.call("familyCode", "familyId" to fam.str("familyId"), "parentKey" to fam.str("parentKey"))
                Log.i("MikudSmoke", "family code: error=${code.error} body=${code.body}")
                val join = family.call("joinFamily", "code" to code.str("code"), "childName" to "smoke kid")
                Log.i("MikudSmoke", "family join: ok=${join.ok} error=${join.error}")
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
