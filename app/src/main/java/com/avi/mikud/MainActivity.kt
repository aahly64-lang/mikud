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

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private var startAction by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        startAction = intent?.action
        setContent {
            val vm: MainViewModel = hiltViewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val s = settings
            if (s != null) MikudTheme(theme = s.theme, dynamic = s.dynamicColor) {
                AppNav(onboardingDone = s.onboardingDone, startAction = startAction, onActionHandled = { startAction = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startAction = intent.action
    }

    companion object {
        const val ACTION_QUICK_BLOCK = "com.avi.mikud.QUICK_BLOCK"
        const val ACTION_FOCUS = "com.avi.mikud.FOCUS"
        const val ACTION_TRUST = "com.avi.mikud.TRUST"
    }
}
