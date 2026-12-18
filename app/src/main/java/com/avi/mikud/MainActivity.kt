package com.avi.mikud

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avi.mikud.ui.nav.AppNav
import com.avi.mikud.ui.screens.MainViewModel
import com.avi.mikud.ui.theme.MikudTheme
import dagger.hilt.android.AndroidEntryPoint
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var startAction by mutableStateOf<String?>(null)
    @javax.inject.Inject lateinit var parentControl: com.avi.mikud.enforcement.ParentControl

    /** The parent turned on the network filter: Android asks once on this phone to allow the VPN. */
    private val vpnConsent = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) parentControl.applyNetFilter()
        else lifecycleScope.launch { parentControl.report("vpn_refused") }
    }

    /** The parent asked for this phone's location: allow it (and "all the time", so it works in the background). */
    private val locationAsk = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it } && android.os.Build.VERSION.SDK_INT >= 29 &&
            androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            runCatching { backgroundAsk.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
    }
    private val backgroundAsk = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    private fun handleLocation() = runCatching {
        locationAsk.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun handleNetFilter() {
        val i = com.avi.mikud.enforcement.DnsFilterService.consentIntent(this)
        if (i != null) runCatching { vpnConsent.launch(i) } else parentControl.applyNetFilter()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        startAction = intent?.action
        if (startAction == ACTION_NET_FILTER) { startAction = null; handleNetFilter() }
        if (startAction == ACTION_LOCATION) { startAction = null; handleLocation() }
        setContent {
            val vm: MainViewModel = hiltViewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val s = settings
            if (s != null) MikudTheme(theme = s.theme, dynamic = s.dynamicColor) {
                AppNav(onboardingDone = s.onboardingDone, startAction = startAction, onActionHandled = { startAction = null },
                    // A parent opens Mikud to look at the kids: start on that tab.
                    parentPhone = s.familyRole == "parent")
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_NET_FILTER) { handleNetFilter(); return }
        if (intent.action == ACTION_LOCATION) { handleLocation(); return }
        startAction = intent.action
    }

    companion object {
        const val ACTION_QUICK_BLOCK = "com.avi.mikud.QUICK_BLOCK"
        const val ACTION_FOCUS = "com.avi.mikud.FOCUS"
        const val ACTION_TRUST = "com.avi.mikud.TRUST"
        const val ACTION_PARENT = "com.avi.mikud.PARENT"
        const val ACTION_NET_FILTER = "com.avi.mikud.NET_FILTER"
        const val ACTION_LOCATION = "com.avi.mikud.LOCATION"
        const val ACTION_ME = "com.avi.mikud.ME"
    }
}
