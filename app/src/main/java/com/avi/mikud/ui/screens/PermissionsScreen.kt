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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avi.mikud.R
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.system.Perm
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.enforcement.BlockAccessibilityService
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.formatTime
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class PermissionsViewModel @Inject constructor(val perms: PermissionChecker, store: StateStore, misc: MiscDao) : ViewModel() {
    val heartbeat = store.serviceHeartbeat
    val log = misc.observeLog(50)
}

@Composable
fun permTitle(p: Perm) = stringResource(when (p) {
    Perm.ACCESSIBILITY -> R.string.perm_a11y
    Perm.USAGE_ACCESS -> R.string.perm_usage
    Perm.NOTIFICATIONS_POST -> R.string.perm_notif
    Perm.NOTIFICATION_ACCESS -> R.string.perm_notif_access
    Perm.BATTERY_OPTIMIZATION -> R.string.perm_battery
    Perm.EXACT_ALARMS -> R.string.perm_alarms
    Perm.LOCATION -> R.string.perm_location
})

@Composable
fun permImpact(p: Perm) = stringResource(when (p) {
    Perm.ACCESSIBILITY -> R.string.perm_a11y_impact
    Perm.USAGE_ACCESS -> R.string.perm_usage_impact
    Perm.NOTIFICATIONS_POST -> R.string.perm_notif_impact
    Perm.NOTIFICATION_ACCESS -> R.string.perm_notif_access_impact
    Perm.BATTERY_OPTIMIZATION -> R.string.perm_battery_impact
    Perm.EXACT_ALARMS -> R.string.perm_alarms_impact
    Perm.LOCATION -> R.string.perm_location_impact
})

@Composable
fun PermissionsScreen(onBack: () -> Unit, vm: PermissionsViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val hb by vm.heartbeat.collectAsStateWithLifecycle(0L)
    val log by vm.log.collectAsStateWithLifecycle(emptyList())
    @Suppress("UNUSED_VARIABLE") val t = tick

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.permissions_title), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            vm.perms.all().forEach { st ->
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (st.granted) Icons.Default.CheckCircle else if (st.required) Icons.Default.Error else Icons.Default.Info, null,
                            tint = if (st.granted) MaterialTheme.colorScheme.primary else if (st.required) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(permTitle(st.perm), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(if (st.granted) R.string.perm_granted else if (st.required) R.string.perm_missing_required else R.string.perm_missing_optional),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Text(permImpact(st.perm), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    if (!st.granted) OutlinedButton(onClick = {
                        if (st.perm == Perm.NOTIFICATIONS_POST && Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else vm.perms.open(st.perm, st.granted)
                    }, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.open_settings)) }
                }
            }
            SectionCard(title = stringResource(R.string.diag_service)) {
                val running = BlockAccessibilityService.isRunning
                Text(stringResource(if (running) R.string.diag_service_running else if (vm.perms.accessibility()) R.string.diag_service_enabled_not_running else R.string.diag_service_off))
                if (hb > 0) Text(stringResource(R.string.diag_last_heartbeat, formatTime(hb)), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.diag_restricted_settings), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                OutlinedButton({ ctx.startActivity(vm.perms.appDetailsIntent()) }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.open_app_info)) }
            }
            SectionCard(title = stringResource(R.string.diag_vendor_title, Build.MANUFACTURER)) {
                Text(vendorGuide(Build.MANUFACTURER), style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = stringResource(R.string.diag_log)) {
                if (log.isEmpty()) Text(stringResource(R.string.diag_log_empty), style = MaterialTheme.typography.bodySmall)
                val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                log.forEach { e -> Text("${df.format(Date(e.ts))} · ${e.type} · ${e.message}", style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

@Composable
fun vendorGuide(manufacturer: String): String {
    val m = manufacturer.lowercase()
    return stringResource(when {
        "samsung" in m -> R.string.guide_samsung
        "xiaomi" in m || "redmi" in m || "poco" in m -> R.string.guide_xiaomi
        "huawei" in m || "honor" in m -> R.string.guide_huawei
        "oneplus" in m || "oppo" in m || "realme" in m -> R.string.guide_oppo
        "google" in m -> R.string.guide_pixel
        "motorola" in m -> R.string.guide_motorola
        else -> R.string.guide_generic
    })
}
