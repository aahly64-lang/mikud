package com.avi.mikud.enforcement

import android.content.Context
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.family.FamilyRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.work.Notifier
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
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
) {
    @Volatile private var lastRevokeReported = 0L

    init {
        family.onPolicyChanged = {
            BlockAccessibilityService.requestReevaluate(context)
            applyNetFilter()
        }
    }

    /** One sync with the server; returns the release-request status like [FamilyRepository.sync]. */
    suspend fun sync(): String? {
        if (!rules.childMode()) return null
        checkNetFilter()
        return runCatching { family.sync() }.getOrNull()
    }

    fun applyNetFilter() {
        val snap = rules.snapshot.value
        val want = snap.supervised && snap.parentPolicy?.netFilter == true
        if (!want) { DnsFilterService.stop(context); notifier.cancel(NOTIF_VPN); return }
        if (DnsFilterService.running) { notifier.cancel(NOTIF_VPN); return }
        if (!DnsFilterService.start(context)) {
            notifier.post(Notifier.CH_ALERTS, NOTIF_VPN, context.getString(R.string.pc_vpn_needed_title),
                context.getString(R.string.pc_vpn_needed_body), action = MainActivity.ACTION_NET_FILTER)
        }
    }

    private suspend fun checkNetFilter() {
        val r = DnsFilterService.revokedAt
        if (r > lastRevokeReported) {
            lastRevokeReported = r
            if (rules.snapshot.value.parentPolicy?.netFilter == true) family.reportEvent("vpn_off")
        }
        applyNetFilter()
    }

    /** Remembers an attempt to get around Mikud and sends it right away (the phone may lose Mikud next). */
    suspend fun report(type: String) {
        runCatching { family.reportEvent(type) }
        if (rules.childMode()) runCatching { family.sync() }
    }

    companion object { const val NOTIF_VPN = 31 }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ParentControlEntryPoint { fun parentControl(): ParentControl }
