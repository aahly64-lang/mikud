package com.avi.mikud.data.family

import android.content.Context
import android.os.BatteryManager
import com.avi.mikud.BuildConfig
import com.avi.mikud.data.db.EventDao
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.ParentRules
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.enforcement.BlockAccessibilityService
import com.avi.mikud.enforcement.DnsFilterService
import com.avi.mikud.enforcement.MikudDeviceAdmin
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

@Serializable data class TopApp(val n: String = "", val m: Int = 0)

/** What a child's phone tells the parent. Short names: it is stored on the family server. */
@Serializable
data class ChildReport(
    /** Screen time today, minutes. */
    val scr: Int = 0,
    val top: List<TopApp> = emptyList(),
    /** The app on screen now (label). */
    val fg: String = "",
    /** "lock" / "free" / "shabbat" / "window" / "limit" / "normal". */
    val st: String = "normal",
    /** Minutes left of the daily limit (-1 = no limit). */
    val left: Int = -1,
    val blocks: Int = 0,
    /** Permissions / protections. */
    val a11y: Boolean = true,
    val usage: Boolean = true,
    val adm: Boolean = false,
    val vpn: Boolean = false,
    val vpnNeedsOk: Boolean = false,
    val dnsBypass: Boolean = false,
    val bat: Int = -1,
    val ver: String = "",
    /** Installed after "new apps need approval" was turned on: [package, label]. */
    val pend: List<List<String>> = emptyList(),
    /** Server time it was saved. */
    val at: Long = 0,
    /** Version of the parent's rules this phone is using (so the parent sees "✓ arrived"). */
    val pv: Long = 0,
    /** Nothing at all limits this phone right now (the parent's "release everything" / open, or the family password). */
    val op: Boolean = false,
    /** Last known location (when the parent asked for it): latitude, longitude, accuracy (m), when. */
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val acc: Int = 0,
    val locAt: Long = 0,
    /** The parent asked for the location but this phone hasn't allowed it. */
    val locNeedsOk: Boolean = false,
    /** Places the phone is in now (zone ids) and the last arrivals / departures. */
    val zin: List<String> = emptyList(),
    val zev: List<com.avi.mikud.enforcement.ZoneEvent> = emptyList(),
    /** Places are set but location isn't allowed "all the time". */
    val bgLocNeedsOk: Boolean = false,
)

@Singleton
class ChildReporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rules: RuleStore,
    private val usage: UsageRepository,
    private val apps: AppsRepository,
    private val perms: PermissionChecker,
    private val events: EventDao,
    private val zones: com.avi.mikud.enforcement.ZoneWatcher,
) {
    suspend fun report(): ChildReport {
        val snap = rules.snapshot.value
        val st = rules.engineState(snap = snap)
        val cal = st.calendar
        val now = st.now
        val excluded = apps.protectedPackages + snap.settings.statsExcluded
        val from = Periods.dayStartOf(Periods.logicalDate(now, cal), cal)
        val perApp = if (perms.usageAccess()) runCatching { usage.summarize(from, now).perApp }.getOrDefault(emptyMap()) else emptyMap()
        val used = perApp.filterKeys { it !in excluded }.mapValues { it.value.foregroundMs }.filterValues { it > 0 }
        val top = used.entries.sortedByDescending { it.value }.take(6).map { TopApp(apps.label(it.key).take(24), (it.value / 60_000).toInt()) }
        val fg = BlockAccessibilityService.foregroundPackage?.takeIf { it !in excluded }?.let { apps.label(it).take(24) }.orEmpty()
        val bat = runCatching { context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }.getOrDefault(-1)
        val needVpn = snap.parentPolicy?.let { it.netFilter || it.internetOff } == true
        val loc = if (snap.parentPolicy?.shareLocation == true) lastLocation() else null
        val locOk = hasLocation()
        return ChildReport(
            scr = (used.values.sum() / 60_000).toInt(),
            top = top,
            fg = fg,
            st = ParentRules.stateName(st),
            left = ParentRules.remainingMs(st)?.let { (it / 60_000).toInt() } ?: -1,
            blocks = runCatching { events.count("APP", from, now) + events.count("WEB", from, now) }.getOrDefault(0),
            a11y = perms.accessibility(),
            usage = perms.usageAccess(),
            adm = MikudDeviceAdmin.isActive(context),
            vpn = DnsFilterService.running,
            vpnNeedsOk = needVpn && DnsFilterService.consentIntent(context) != null,
            dnsBypass = needVpn && DnsFilterService.privateDnsBypass(context),
            bat = bat,
            ver = BuildConfig.VERSION_NAME,
            pend = st.parent?.unapprovedApps.orEmpty().take(20).map { listOf(it, apps.label(it).take(24)) },
            pv = snap.parentPolicy?.version ?: 0,
            op = snap.isOpen(now) || rules.engine.isOpen(st),
            lat = loc?.latitude ?: 0.0,
            lon = loc?.longitude ?: 0.0,
            acc = loc?.accuracy?.toInt() ?: 0,
            locAt = loc?.time ?: 0,
            locNeedsOk = (snap.parentPolicy?.shareLocation == true || snap.parentPolicy?.zones?.isNotEmpty() == true) && !locOk,
            zin = if (snap.parentPolicy?.zones.isNullOrEmpty()) emptyList() else zones.insideNow(),
            zev = if (snap.parentPolicy?.zones.isNullOrEmpty()) emptyList() else zones.events(),
            bgLocNeedsOk = snap.parentPolicy?.zones?.isNotEmpty() == true && locOk && !zones.hasBackground(),
        )
    }

    fun hasLocation(): Boolean = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED || androidx.core.content.ContextCompat.checkSelfPermission(context,
        android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** The newest location Android has, and a request for a fresh one (used by the next report). */
    @android.annotation.SuppressLint("MissingPermission")
    private fun lastLocation(): android.location.Location? {
        if (!hasLocation()) return null
        val lm = context.getSystemService(android.location.LocationManager::class.java) ?: return null
        val providers = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER,
            android.location.LocationManager.PASSIVE_PROVIDER)
        val best = providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.time }
        if (best == null || System.currentTimeMillis() - best.time > 10 * 60_000L) {
            val p = providers.firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) && it != android.location.LocationManager.PASSIVE_PROVIDER }
            if (p != null) runCatching {
                androidx.core.location.LocationManagerCompat.getCurrentLocation(lm, p, null as androidx.core.os.CancellationSignal?,
                    androidx.core.content.ContextCompat.getMainExecutor(context)) { }
            }
        }
        return best
    }

    /** Apps a parent may want to block or limit: [package, label], sorted by label. */
    fun appList(): List<List<String>> =
        apps.apps.value.filter { it.packageName !in apps.protectedPackages }
            .map { listOf(it.packageName, it.label.take(24)) }
}
