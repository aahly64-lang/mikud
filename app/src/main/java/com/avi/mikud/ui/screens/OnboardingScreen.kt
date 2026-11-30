package com.avi.mikud.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.Perm
import com.avi.mikud.data.system.PermissionChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    val perms: PermissionChecker,
    private val store: StateStore,
    private val apps: AppsRepository,
) : ViewModel() {
    fun finish(done: () -> Unit) = viewModelScope.launch {
        apps.refresh()
        val essentials = apps.defaultEssentials()
        store.updateSettings { s ->
            s.copy(onboardingDone = true,
                essentialApps = if (s.essentialsInitialized) s.essentialApps else s.essentialApps + essentials,
                essentialsInitialized = true)
        }
        done()
    }
}

/** First-run wizard: explains every permission before asking for it (prominent disclosure). */
@Composable
fun OnboardingScreen(onFinish: () -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    var accepted by remember { mutableStateOf(false) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val steps = 5

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp)) {
        LinearProgressIndicator(progress = { (step + 1f) / steps }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(24.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            @Suppress("UNUSED_VARIABLE") val t = tick // recompose on resume to refresh permission states
            when (step) {
                0 -> {
                    Text(stringResource(R.string.ob_welcome_title), style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.ob_welcome_body))
                    Text(stringResource(R.string.ob_privacy_body), style = MaterialTheme.typography.bodyMedium)
                }
                1 -> {
                    Text(stringResource(R.string.ob_a11y_title), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.ob_a11y_body))
                    Text(stringResource(R.string.ob_a11y_data), style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(accepted, { accepted = it })
                        Text(stringResource(R.string.ob_a11y_agree))
                    }
                    val on = vm.perms.accessibility()
                    if (on) Text(stringResource(R.string.perm_granted), color = MaterialTheme.colorScheme.primary)
                    else Button(onClick = { ctx.startActivity(vm.perms.settingsIntent(Perm.ACCESSIBILITY)) }, enabled = accepted) {
                        Text(stringResource(R.string.ob_open_a11y))
                    }
                    if (!on) {
                        if (Build.VERSION.SDK_INT >= 33) {
                            androidx.compose.material3.Card(Modifier.padding(top = 8.dp)) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(stringResource(R.string.ob_a11y_restricted_hint), style = MaterialTheme.typography.bodyMedium)
                                    OutlinedButton(onClick = { runCatching { ctx.startActivity(vm.perms.appDetailsIntent()) } }) {
                                        Text(stringResource(R.string.open_app_info))
                                    }
                                }
                            }
                        }
                    }
                }
                2 -> {
                    Text(stringResource(R.string.ob_usage_title), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.ob_usage_body))
                    if (vm.perms.usageAccess()) Text(stringResource(R.string.perm_granted), color = MaterialTheme.colorScheme.primary)
                    else Button(onClick = { ctx.startActivity(vm.perms.settingsIntent(Perm.USAGE_ACCESS)) }) { Text(stringResource(R.string.ob_open_usage)) }
                }
                3 -> {
                    Text(stringResource(R.string.ob_notif_title), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.ob_notif_body))
                    if (vm.perms.postNotifications()) Text(stringResource(R.string.perm_granted), color = MaterialTheme.colorScheme.primary)
                    else Button(onClick = { if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text(stringResource(R.string.allow)) }
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.ob_battery_body))
                    if (vm.perms.batteryUnrestricted()) Text(stringResource(R.string.perm_granted), color = MaterialTheme.colorScheme.primary)
                    else OutlinedButton(onClick = { runCatching { ctx.startActivity(vm.perms.settingsIntent(Perm.BATTERY_OPTIMIZATION)) } }) { Text(stringResource(R.string.ob_battery_button)) }
                }
                4 -> {
                    Text(stringResource(R.string.ob_done_title), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.ob_done_body))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (step > 0) TextButton({ step-- }) { Text(stringResource(R.string.back)) } else Spacer(Modifier)
            Row {
                if (step in 1..3) TextButton({ step++ }) { Text(stringResource(R.string.skip)) }
                Button(onClick = { if (step < steps - 1) step++ else vm.finish(onFinish) }) {
                    Text(stringResource(if (step < steps - 1) R.string.next else R.string.start))
                }
            }
        }
    }
}
