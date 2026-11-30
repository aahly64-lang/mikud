package com.avi.mikud.data.system

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.avi.mikud.domain.engine.WhereMath
import com.avi.mikud.domain.model.DeviceContext
import com.avi.mikud.domain.model.Profile
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Knows where the phone is (coarse location) and which Wi-Fi it is on, but only while some profile
 * is limited to places / networks. Uses the platform LocationManager (no Google services), with
 * low-power updates (network + passive providers, every few minutes). Nothing leaves the device.
 */
@Singleton
class ContextTracker @Inject constructor(@ApplicationContext private val context: Context) {
    private val _state = MutableStateFlow(DeviceContext())
    val state: StateFlow<DeviceContext> = _state.asStateFlow()

    private var wantLocation = false
    private var wantWifi = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun hasFineLocation() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasCoarseLocation() = hasFineLocation() ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackgroundLocation() = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Called whenever profiles change: start or stop sensing as needed. */
    @Synchronized
    fun configure(profiles: List<Profile>) {
        val active = profiles.filter { it.enabled }
        val loc = active.any { it.places.isNotEmpty() }
        val wifi = active.any { it.wifiNetworks.isNotEmpty() }
        if (loc != wantLocation) { wantLocation = loc; if (loc) startLocation() else stopLocation() }
        if (wifi != wantWifi) { wantWifi = wifi; if (wifi) startWifi() else stopWifi() }
        if (loc) refreshLastKnown()
        if (wifi) refreshWifi()
    }

    private fun locationIntent(): PendingIntent = PendingIntent.getBroadcast(
        context, 41, Intent(context, LocationReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!hasCoarseLocation()) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            runCatching { if (lm.isProviderEnabled(p) || p == LocationManager.PASSIVE_PROVIDER) lm.requestLocationUpdates(p, 4 * 60_000L, 50f, locationIntent()) }
        }
        refreshLastKnown()
    }

    private fun stopLocation() {
        runCatching { context.getSystemService(LocationManager::class.java)?.removeUpdates(locationIntent()) }
        _state.value = _state.value.copy(lat = null, lon = null, accuracyM = 0f, locationTime = 0)
    }

    @SuppressLint("MissingPermission")
    fun refreshLastKnown() {
        if (!hasCoarseLocation()) return
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        val best = lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        best?.let { onLocation(it) }
    }

    fun onLocation(l: Location) {
        val cur = _state.value
        if (l.time < cur.locationTime) return
        _state.value = cur.copy(lat = l.latitude, lon = l.longitude, accuracyM = l.accuracy, locationTime = l.time)
    }

    /** Current location for the "use my location" button, or null. */
    fun current(): DeviceContext { refreshLastKnown(); return _state.value }

    private fun startWifi() {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val cb = if (Build.VERSION.SDK_INT >= 31) object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val info = caps.transportInfo as? android.net.wifi.WifiInfo
                setSsid(info?.ssid ?: legacySsid())
            }
            override fun onLost(network: Network) { setSsid(null) }
        } else object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { setSsid(legacySsid()) }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { setSsid(legacySsid()) }
            override fun onLost(network: Network) { setSsid(null) }
        }
        runCatching { cm.registerNetworkCallback(req, cb); networkCallback = cb }
    }

    private fun stopWifi() {
        networkCallback?.let { cb -> runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        networkCallback = null
        setSsid(null)
    }

    fun refreshWifi() { setSsid(legacySsid()) }

    /** The SSID is only readable with location permission and location turned on (Android rule). */
    @Suppress("DEPRECATION")
    fun legacySsid(): String? = runCatching {
        context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
    }.getOrNull()?.let { WhereMath.normalizeSsid(it) }

    private fun setSsid(s: String?) {
        val n = WhereMath.normalizeSsid(s)
        if (_state.value.wifiSsid != n) _state.value = _state.value.copy(wifiSsid = n)
    }
}

@AndroidEntryPoint
class LocationReceiver : BroadcastReceiver() {
    @Inject lateinit var tracker: ContextTracker
    override fun onReceive(context: Context, intent: Intent) {
        @Suppress("DEPRECATION")
        val l = intent.getParcelableExtra<Location>(LocationManager.KEY_LOCATION_CHANGED) ?: return
        tracker.onLocation(l)
    }
}
