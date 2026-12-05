package com.avi.mikud.enforcement

import android.content.Context
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.family.FamilyRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.work.Notifier
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.launch
import javax.inject.Singleton

/**
 * Child phone side of "מצב הורה": asks the server for the parent's rules about once a minute while the
 * screen is on, applies them at once, keeps the network filter running when the parent wants it, and
 * reports attempts to get around Mikud.
 */
@Singleton
class ParentControl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val family: FamilyRepository,
    private val rules: RuleStore,
    private val notifier: Notifier,
    private val store: com.avi.mikud.data.prefs.StateStore,
    private val reporter: com.avi.mikud.data.family.ChildReporter,
    private val zones: ZoneWatcher,
) {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    @Volatile private var lastRevokeReported = 0L

    init {
        family.onPolicyChanged = {
            BlockAccessibilityService.requestReevaluate(context)
            applyNetFilter()
            zones.configure(it.zones)
        }
        // Arrived at / left a place: tell the parent right away.
        zones.onChange = { scope.launch { runCatching { family.sync() } } }
    }

    /** One sync with the server; returns the release-request status like [FamilyRepository.sync]. */
    suspend fun sync(): String? {
        if (!rules.childMode()) return null
        checkNetFilter()
        checkLocation()
        val before = store.parentPolicyNow()?.version
        val r = runCatching { family.sync() }.getOrNull()
        // New rules arrived: tell the parent right away that they are in use ("✓ arrived").
        val after = store.parentPolicyNow()?.version
        if (after != null && after != before) runCatching { family.sync() }
        return r
    }

    private fun checkLocation() {
        val p = rules.snapshot.value.parentPolicy
        zones.configure(p?.zones.orEmpty())
        val want = p?.shareLocation == true || p?.zones?.isNotEmpty() == true
        if (want && (!reporter.hasLocation() || (p?.zones?.isNotEmpty() == true && !zones.hasBackground()))) {
            notifier.post(Notifier.CH_ALERTS, NOTIF_LOC, context.getString(R.string.pc_loc_needed_title),
                context.getString(R.string.pc_loc_needed_body), action = MainActivity.ACTION_LOCATION)
        } else notifier.cancel(NOTIF_LOC)
    }

    fun applyNetFilter() {
        val snap = rules.snapshot.value
        DnsFilterService.blockAll = snap.internetOff
        val want = snap.netFilterWanted
        if (!want) { DnsFilterService.stop(context); notifier.cancel(NOTIF_VPN); return }
        if (DnsFilterService.running) { notifier.cancel(NOTIF_VPN); return }
        if (!DnsFilterService.start(context)) {
            val child = snap.supervised && snap.parentPolicy!!.let { it.netFilter || it.internetOff }
            notifier.post(Notifier.CH_ALERTS, NOTIF_VPN, context.getString(if (child) R.string.pc_vpn_needed_title else R.string.me_vpn_needed_title),
                context.getString(if (child) R.string.pc_vpn_needed_body else R.string.me_vpn_needed_body), action = MainActivity.ACTION_NET_FILTER)
        }
    }

    private suspend fun checkNetFilter() {
        val r = DnsFilterService.revokedAt
        if (r > lastRevokeReported) {
            lastRevokeReported = r
            if (rules.snapshot.value.parentPolicy?.let { it.netFilter || it.internetOff } == true) family.reportEvent("vpn_off")
        }
        applyNetFilter()
    }

    /** Remembers an attempt to get around Mikud and sends it right away (the phone may lose Mikud next). */
    suspend fun report(type: String) {
        runCatching { family.reportEvent(type) }
        if (rules.childMode()) runCatching { family.sync() }
    }

    companion object { const val NOTIF_VPN = 31; const val NOTIF_LOC = 32 }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ParentControlEntryPoint { fun parentControl(): ParentControl }
