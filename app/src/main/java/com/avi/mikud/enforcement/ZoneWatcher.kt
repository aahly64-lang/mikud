package com.avi.mikud.enforcement

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.avi.mikud.util.AppJson
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.domain.engine.ZoneMath
import com.avi.mikud.domain.model.Zone
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import javax.inject.Inject
import javax.inject.Singleton

/** "Arrived at / left a place", kept on the child's phone and sent to the parent with the status. */
@Serializable data class ZoneEvent(val z: String = "", val n: String = "", val inside: Boolean = true, val at: Long = 0)

/**
 * Child phone: watches the places the parent marked and notes arriving / leaving.
 * Far from every place it uses cheap Wi-Fi / cell location every few minutes; within ~2 km of a
 * place's edge it switches to GPS every ~30 seconds, and back when it moves away again.
 * Platform LocationManager only (no Google services).
 */
@Singleton
class ZoneWatcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: StateStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var zones: List<Zone> = emptyList()
    /** null = off, false = far (cheap), true = near (GPS). */
    @Volatile private var mode: Boolean? = null
    /** Something changed: send it to the parent now. */
    @Volatile var onChange: (() -> Unit)? = null

    fun hasLocation() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackground() = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** The parent's places changed (or the app started): start, stop or keep watching. */
    @Synchronized
    fun configure(newZones: List<Zone>) {
        val changed = newZones != zones
        zones = newZones
        if (newZones.isEmpty()) { setMode(null); if (changed) scope.launch { store.putString(STATE, null) }; return }
        if (!hasLocation()) { setMode(null); return }
        if (mode == null || changed) {
            val last = lastKnown()
            setMode(last != null && ZoneMath.near(newZones, last.latitude, last.longitude), force = true)
            last?.let { onLocation(it) }
        }
    }

    private fun intent(): PendingIntent = PendingIntent.getBroadcast(
        context, 42, Intent(context, ZoneReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )

    @SuppressLint("MissingPermission")
    @Synchronized
    private fun setMode(near: Boolean?, force: Boolean = false) {
        if (near == mode && !force) return
        mode = near
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        runCatching { lm.removeUpdates(intent()) }
        if (near == null) return
        val pi = intent()
        fun req(p: String, ms: Long, m: Float) = runCatching { if (p == LocationManager.PASSIVE_PROVIDER || lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, ms, m, pi) }
        if (near) {
            req(LocationManager.GPS_PROVIDER, 30_000L, 15f)
            req(LocationManager.NETWORK_PROVIDER, 60_000L, 20f)
        } else {
            req(LocationManager.NETWORK_PROVIDER, 3 * 60_000L, 100f)
        }
        req(LocationManager.PASSIVE_PROVIDER, 30_000L, 20f)
        Log.i(TAG, "mode=" + if (near) "near (GPS)" else "far (network)")
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): Location? {
        if (!hasLocation()) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 15 * 60_000L }.maxByOrNull { it.time }
    }

    fun onLocation(l: Location) {
        val zs = zones
        if (zs.isEmpty()) return
        setMode(ZoneMath.near(zs, l.latitude, l.longitude))
        scope.launch {
            lock.withLock {
                val state = readState().toMutableMap()
                val fresh = mutableListOf<ZoneEvent>()
                for (z in zs) {
                    val was = state[z.id]
                    val now = ZoneMath.inside(z, l.latitude, l.longitude, l.accuracy, was) ?: continue
                    if (now == was) continue
                    state[z.id] = now
                    // The first fix only sets where the phone is; it isn't an "arrived" or "left".
                    if (was != null && ((now && z.onEnter) || (!now && z.onLeave))) fresh += ZoneEvent(z.id, z.name, now, maxOf(l.time, 1))
                }
                store.putString(STATE, AppJson.encodeToString(MapSerializer(String.serializer(), Boolean.serializer()), state.filterKeys { k -> zs.any { it.id == k } }))
                if (fresh.isNotEmpty()) {
                    val list = (events() + fresh).takeLast(10)
                    store.putString(EVENTS, AppJson.encodeToString(ListSerializer(ZoneEvent.serializer()), list))
                    Log.i(TAG, "zone events: " + fresh.joinToString { "${it.n} inside=${it.inside}" })
                    onChange?.invoke()
                }
            }
        }
    }

    private suspend fun readState(): Map<String, Boolean> = store.getString(STATE)?.let {
        runCatching { AppJson.decodeFromString(MapSerializer(String.serializer(), Boolean.serializer()), it) }.getOrNull()
    } ?: emptyMap()

    /** The places the phone is in now (ids). */
    suspend fun insideNow(): List<String> = readState().filterValues { it }.keys.toList()

    /** The last arrivals / departures. */
    suspend fun events(): List<ZoneEvent> = store.getString(EVENTS)?.let {
        runCatching { AppJson.decodeFromString(ListSerializer(ZoneEvent.serializer()), it) }.getOrNull()
    } ?: emptyList()

    companion object {
        private const val TAG = "MikudZones"
        private const val STATE = "zone_state"
        private const val EVENTS = "zone_events"
    }
}

@AndroidEntryPoint
class ZoneReceiver : BroadcastReceiver() {
    @Inject lateinit var watcher: ZoneWatcher
    override fun onReceive(context: Context, intent: Intent) {
        @Suppress("DEPRECATION")
        val l = intent.getParcelableExtra<Location>(LocationManager.KEY_LOCATION_CHANGED) ?: return
        watcher.onLocation(l)
    }
}
