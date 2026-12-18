package com.avi.mikud.enforcement

import android.content.Context
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.family.FamilyRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.domain.model.ParentPolicy
import com.avi.mikud.work.Notifier
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Child phone side of "מצב הורה": keeps asking the server for the parent's rules, applies them at once,
 * keeps the network filter running when the parent wants it, and reports attempts to get around Mikud.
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
    private val syncLock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var loopStarted = false
    /** How many screens want quick checks right now (the block screen is showing). */
    private val fastWanted = java.util.concurrent.atomic.AtomicInteger(0)

    init {
        family.onPolicyChanged = { np -> scope.launch { applyNow(np) } }
        // Arrived at / left a place: tell the parent right away.
        zones.onChange = { syncSoon() }
        // The rules on this phone changed (the parent's rules, the password, "אני" rules): the network filter follows at once.
        scope.launch {
            rules.snapshot.map { Triple(it.loaded, it.netFilterWanted, it.internetOff) }.distinctUntilChanged().collect { (loaded, _, _) ->
                if (loaded) runCatching { applyNetFilter() }
            }
        }
    }

    /**
     * Child phone: asks the server for the parent's rules all the time the app is alive – not only while the
     * accessibility service runs (up to 1.6 it was checked only from there, so a phone whose service the system
     * had stopped never heard the parent's "open"). Every 10 s with the screen on, every 4 s while the block
     * screen shows or a request waits, every 3 min with the screen off, and 5 s after a failed try.
     */
    fun startLoop() {
        if (loopStarted) return
        loopStarted = true
        scope.launch {
            delay(2_000)
            var last = 0L
            var failed = false
            while (true) {
                if (rules.childMode()) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val gap = when {
                        fastWanted.get() > 0 || family.hasOpenRequest() -> 4_000L
                        failed && screenOn() -> 5_000L
                        screenOn() -> 10_000L
                        else -> 3 * 60_000L
                    }
                    if (now - last >= gap) {
                        last = now
                        val r = runCatching { syncResult() }.getOrNull()
                        failed = r == null || !r.first
                        when (r?.second) {
                            "approved" -> notifier.post(Notifier.CH_ALERTS, 21, context.getString(R.string.fam_approved_title), context.getString(R.string.fam_approved_body))
                            "denied" -> notifier.post(Notifier.CH_ALERTS, 21, context.getString(R.string.fam_denied_title), null)
                        }
                    }
                }
                // Sleep 2 s, or less when someone asks for a check now (screen turned on, a place changed...).
                if (withTimeoutOrNull(2_000) { wake.receive() } != null) last = 0L
            }
        }
    }

    /** Check with the parent now (the screen turned on, the block screen opened, a place changed...). */
    fun syncSoon() { startLoop(); wake.trySend(Unit) }

    /** The block screen is showing: check every few seconds so the parent's "open" closes it right away. */
    fun fast(on: Boolean) {
        if (on) { fastWanted.incrementAndGet(); syncSoon() } else fastWanted.updateAndGet { maxOf(0, it - 1) }
    }

    private fun screenOn() = runCatching { context.getSystemService(android.os.PowerManager::class.java).isInteractive }.getOrDefault(true)

    /** One sync with the server; returns the release-request status like [FamilyRepository.sync]. */
    suspend fun sync(): String? = syncResult()?.second

    /** (reached the server, request status). null = not a child's phone. */
    private suspend fun syncResult(): Pair<Boolean, String?>? = syncLock.withLock {
        if (!rules.childMode()) return@withLock null
        checkNetFilter()
        checkLocation()
        val before = store.parentPolicyNow()?.version
        val r = runCatching { family.syncFull() }.getOrNull()
        // New rules arrived: use them everywhere first, then tell the parent right away that they are in use ("✓ arrived").
        val after = store.parentPolicyNow()
        if (after != null && after.version != before) {
            applyNow(after)
            runCatching { family.syncFull() }
        }
        (r?.first ?: false) to r?.second
    }

    /** New rules from the parent: wait until the in-memory rules have them, then re-check the app on screen and the filter. */
    private suspend fun applyNow(np: ParentPolicy) {
        withTimeoutOrNull(3_000) { rules.snapshot.first { it.parentPolicy?.version == np.version } }
        BlockAccessibilityService.requestReevaluate(context)
        runCatching { applyNetFilter() }
        zones.configure(np.zones)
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
        if (rules.childMode()) syncSoon()
    }

    companion object { const val NOTIF_VPN = 31; const val NOTIF_LOC = 32 }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ParentControlEntryPoint { fun parentControl(): ParentControl }
