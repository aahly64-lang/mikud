package com.avi.mikud.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.avi.mikud.R
import com.avi.mikud.domain.engine.WhereMath
import com.avi.mikud.domain.model.DeviceContext
import com.avi.mikud.domain.model.Place
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.WhereMode
import com.avi.mikud.ui.components.SectionCard

private val RADII = listOf(100, 200, 500, 1000, 3000)

/** "Where": limit a profile to (or away from) places and Wi-Fi networks. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WhereCard(p: Profile, vm: EditorViewModel, update: ((Profile) -> Profile) -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    var addPlace by remember { mutableStateOf<DeviceContext?>(null) }
    var noFix by remember { mutableStateOf(false) }
    var wifiText by remember { mutableStateOf("") }
    @Suppress("UNUSED_VARIABLE") val t = tick
    val used = p.places.isNotEmpty() || p.wifiNetworks.isNotEmpty()

    addPlace?.let { here ->
        var name by remember { mutableStateOf("") }
        var radius by remember { mutableIntStateOf(200) }
        AlertDialog(
            onDismissRequest = { addPlace = null },
            title = { Text(stringResource(R.string.where_add_place)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.where_here_accuracy, here.accuracyM.toInt()), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.where_place_name)) }, singleLine = true)
                    Text(stringResource(R.string.where_radius), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RADII.forEach { r -> FilterChip(radius == r, { radius = r }, { Text(if (r >= 1000) "${r / 1000} km" else "$r m") }) }
                    }
                }
            },
            confirmButton = {
                TextButton({
                    val pl = Place(name.ifBlank { "📍" }, here.lat!!, here.lon!!, radius)
                    update { it.copy(places = it.places + pl) }; addPlace = null
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton({ addPlace = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (noFix) AlertDialog(onDismissRequest = { noFix = false }, confirmButton = { TextButton({ noFix = false }) { Text(stringResource(R.string.ok)) } },
        text = { Text(stringResource(R.string.where_no_fix)) })

    SectionCard(title = stringResource(R.string.where_title)) {
        Text(stringResource(R.string.where_hint), style = MaterialTheme.typography.bodySmall)
        if (used) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                SegmentedButton(p.whereMode == WhereMode.AT, { update { it.copy(whereMode = WhereMode.AT) } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.where_at)) }
                SegmentedButton(p.whereMode == WhereMode.AWAY, { update { it.copy(whereMode = WhereMode.AWAY) } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.where_away)) }
            }
        }
        if (!vm.perms.location()) {
            Text(stringResource(R.string.where_need_location), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            OutlinedButton({
                if (!vm.perms.fineLocation()) perm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                else vm.perms.openAppDetails()
            }) { Text(stringResource(if (!vm.perms.fineLocation()) R.string.where_allow_location else R.string.where_allow_always)) }
        }

        // Places
        Text(stringResource(R.string.where_places), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
        p.places.forEach { pl ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("📍 ${pl.name}", Modifier.weight(1f))
                Text(if (pl.radiusM >= 1000) "${pl.radiusM / 1000} km" else "${pl.radiusM} m", style = MaterialTheme.typography.bodySmall)
                IconButton({ update { it.copy(places = it.places - pl) } }) { Icon(Icons.Default.Close, stringResource(R.string.remove)) }
            }
        }
        OutlinedButton({
            if (!vm.perms.fineLocation()) perm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            else {
                val c = vm.tracker.current()
                if (c.lat == null || System.currentTimeMillis() - c.locationTime > WhereMath.MAX_AGE_MS) noFix = true else addPlace = c
            }
        }) { Icon(Icons.Default.MyLocation, null, Modifier.size(18.dp)); Text("  " + stringResource(R.string.where_add_here)) }

        // Wi-Fi
        Text(stringResource(R.string.where_wifi), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            p.wifiNetworks.forEach { w ->
                InputChip(true, { update { it.copy(wifiNetworks = it.wifiNetworks - w) } }, { Text(w) },
                    leadingIcon = { Icon(Icons.Default.Wifi, null, Modifier.size(16.dp)) },
                    trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) })
            }
        }
        val current = vm.tracker.legacySsid()
        if (current != null && current !in p.wifiNetworks) OutlinedButton({ update { it.copy(wifiNetworks = it.wifiNetworks + current) } }) {
            Icon(Icons.Default.Wifi, null, Modifier.size(18.dp)); Text("  " + stringResource(R.string.where_add_wifi, current))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(wifiText, { wifiText = it.take(32) }, Modifier.weight(1f), label = { Text(stringResource(R.string.where_wifi_name)) }, singleLine = true)
            TextButton({ val w = wifiText.trim(); if (w.isNotEmpty() && w !in p.wifiNetworks) update { it.copy(wifiNetworks = it.wifiNetworks + w) }; wifiText = "" },
                enabled = wifiText.isNotBlank()) { Text(stringResource(R.string.add)) }
        }
    }
}
