package com.avi.mikud.ui.components

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.avi.mikud.R
import com.avi.mikud.data.system.Perm
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.ui.screens.permImpact
import com.avi.mikud.ui.screens.permTitle

/**
 * One switch per permission with its live state. Tapping a switch opens the exact system page for it
 * (or the in-app request dialog where Android has one); the state refreshes when the user comes back.
 */
@Composable
fun PermissionToggles(perms: PermissionChecker) {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    // Location: first the normal dialog (precise), then app info for "Allow all the time" (Android 11+ rule).
    val loc = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++; if (perms.fineLocation()) perms.openAppDetails() }
    @Suppress("UNUSED_VARIABLE") val t = tick

    SectionCard(title = stringResource(R.string.permissions_title)) {
        Text(stringResource(R.string.perm_toggles_hint), style = MaterialTheme.typography.bodySmall)
        val all = perms.all()
        all.forEach { st ->
            val sub = (if (st.required && !st.granted) stringResource(R.string.perm_missing_required) + " · " else "") + permImpact(st.perm)
            SwitchRow(permTitle(st.perm), st.granted, sub) {
                if (st.perm == Perm.NOTIFICATIONS_POST && !st.granted && Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
                else if (st.perm == Perm.LOCATION && !perms.fineLocation())
                    loc.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                else perms.open(st.perm, st.granted)
            }
        }
        if (Build.VERSION.SDK_INT >= 33 && all.any { it.perm == Perm.ACCESSIBILITY && !it.granted }) {
            Text(stringResource(R.string.ob_a11y_restricted_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton({ perms.open(Perm.ACCESSIBILITY, false) }) { Text(stringResource(R.string.ob_open_a11y)) }
            OutlinedButton({ perms.openAppDetails() }) { Text(stringResource(R.string.open_app_info)) }
        }
    }
}
