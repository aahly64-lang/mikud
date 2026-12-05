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
    @Inject lateinit var store: com.avi.mikud.data.prefs.StateStore
    @Inject lateinit var zones: com.avi.mikud.enforcement.ZoneWatcher

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.hasExtra("clearQuick")) {
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch { store.setQuickBlock(null); Log.i("MikudSmoke", "quick block cleared"); pending.finish() }
            return
        }
        if (intent.hasExtra("zone")) {
            // A place at 32.0,34.8 (200 m), then location fixes: "zone"=on|fix with lat/lon extras.
            when (intent.getStringExtra("zone")) {
                "on" -> zones.configure(listOf(com.avi.mikud.domain.model.Zone("zt", "TestPlace", 32.0, 34.8, 200)))
                "off" -> zones.configure(emptyList())
                "fix" -> zones.onLocation(android.location.Location("test").apply {
                    latitude = intent.getStringExtra("lat")!!.toDouble(); longitude = intent.getStringExtra("lon")!!.toDouble()
                    accuracy = 20f; time = System.currentTimeMillis()
                })
            }
            Log.i("MikudSmoke", "zone: ${intent.getStringExtra("zone")}")
            return
        }
        if (intent.hasExtra("selfLock")) {
            // "אני" → lock myself until I charge (or clears it again).
            val on = intent.getBooleanExtra("selfLock", false)
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                store.setSelfPolicy(store.selfPolicyNow().copy(lockUntil = if (on) com.avi.mikud.domain.model.ParentPolicy.FOREVER else 0))
                Log.i("MikudSmoke", "self lock: $on")
                pending.finish()
            }
            return
        }
        if (intent.hasExtra("parentLock")) {
            // Acts like a supervised child's phone whose parent pressed "lock now" (or clears it again).
            // "childFree": a supervised child's phone whose parent set nothing (no lock).
            val on = intent.getBooleanExtra("parentLock", false)
            val free = intent.getBooleanExtra("childFree", false)
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                store.updateSettings { it.copy(familyRole = if (on || free) "child" else "") }
                store.setParentPolicy(when {
                    on -> com.avi.mikud.domain.model.ParentPolicy(version = 1, lockUntil = com.avi.mikud.domain.model.ParentPolicy.FOREVER)
                    free -> com.avi.mikud.domain.model.ParentPolicy(version = 2)
                    else -> null
                })
                Log.i("MikudSmoke", "parent lock: $on")
                pending.finish()
            }
            return
        }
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
