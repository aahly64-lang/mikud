package com.avi.mikud.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.avi.mikud.R
import com.avi.mikud.data.family.ChildInfo
import com.avi.mikud.domain.model.ParentPolicy
import com.avi.mikud.domain.model.Zone
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Places: the parent gets a notification when the child arrives at / leaves them. */
@Composable
internal fun ZonesCard(child: ChildInfo, p: ParentPolicy, save: ((ParentPolicy) -> ParentPolicy) -> Unit) {
    var edit by remember { mutableStateOf<Zone?>(null) }
    val r = child.report
    SectionCard(title = stringResource(R.string.pc_zones)) {
        Text(stringResource(R.string.pc_zones_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.zones.forEach { z ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val here = r?.zin?.contains(z.id) == true
                    Text((if (here) "📍 " else "") + z.name, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.pc_zone_line, z.radiusM,
                        listOfNotNull(if (z.onEnter) stringResource(R.string.pc_zone_enter_short) else null,
                            if (z.onLeave) stringResource(R.string.pc_zone_leave_short) else null).joinToString(" + ")),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({ edit = z }) { Text(stringResource(R.string.pc_edit)) }
                IconButton({ save { it.copy(zones = it.zones.filter { x -> x.id != z.id }) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ edit = Zone(id = "", name = "", radiusM = 200) }) { Text(stringResource(R.string.pc_zone_add)) }
        if (p.zones.isNotEmpty()) Text(stringResource(R.string.pc_zones_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    edit?.let { z ->
        ZoneDialog(z, child, onDismiss = { edit = null }) { nz ->
            edit = null
            save { pol -> pol.copy(zones = if (pol.zones.any { it.id == nz.id }) pol.zones.map { if (it.id == nz.id) nz else it } else pol.zones + nz) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZoneDialog(initial: Zone, child: ChildInfo, onDismiss: () -> Unit, onSave: (Zone) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var z by remember { mutableStateOf(initial) }
    var hasPlace by remember { mutableStateOf(initial.id.isNotEmpty()) }
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val r = child.report
    val notFound = stringResource(R.string.pc_zone_not_found)
    val noLoc = stringResource(R.string.pc_zone_no_loc)

    fun useMine() = scope.launch {
        busy = true; note = null
        val l = myLocation(ctx)
        busy = false
        if (l == null) note = noLoc else { z = z.copy(lat = l.latitude, lon = l.longitude); hasPlace = true; note = ctx.getString(R.string.pc_zone_set_mine) }
    }
    val askLoc = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res -> if (res.values.any { it }) useMine() else note = noLoc }

    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial.id.isEmpty()) R.string.pc_zone_new else R.string.pc_zone_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(z.name, { z = z.copy(name = it.take(24)) }, label = { Text(stringResource(R.string.pc_zone_name)) },
                    placeholder = { Text(stringResource(R.string.pc_zone_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.pc_zone_where), style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(address, { address = it }, label = { Text(stringResource(R.string.pc_zone_address)) }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton({
                        scope.launch {
                            busy = true; note = null
                            val hit = geocode(ctx, address)
                            busy = false
                            if (hit == null) note = notFound
                            else { z = z.copy(lat = hit.first, lon = hit.second, name = z.name.ifBlank { address.take(24) }); hasPlace = true; note = hit.third }
                        }
                    }, enabled = address.isNotBlank() && !busy) { Text(stringResource(R.string.pc_zone_find)) }
                }
                OutlinedButton({
                    if (hasLocPermission(ctx)) useMine()
                    else askLoc.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pc_zone_mine)) }
                if (r != null && r.locAt > 0) OutlinedButton({
                    z = z.copy(lat = r.lat, lon = r.lon); hasPlace = true; note = ctx.getString(R.string.pc_zone_set_child, child.name)
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pc_zone_child, child.name)) }
                if (busy) CircularProgressIndicator(Modifier.padding(4.dp))
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (hasPlace) TextButton({
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${z.lat},${z.lon}?q=${z.lat},${z.lon}(${Uri.encode(z.name)})"))) }
                }) { Text(stringResource(R.string.pc_zone_check_map)) }

                Text(stringResource(R.string.pc_zone_size), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(100, 200, 500, 1000).forEach { m ->
                        FilterChip(selected = z.radiusM == m, onClick = { z = z.copy(radiusM = m) },
                            label = { Text(if (m < 1000) stringResource(R.string.pc_meters, m) else stringResource(R.string.pc_km1)) })
                    }
                }
                SwitchRow(stringResource(R.string.pc_zone_on_enter, child.name), z.onEnter, null) { z = z.copy(onEnter = it) }
                SwitchRow(stringResource(R.string.pc_zone_on_leave, child.name), z.onLeave, null) { z = z.copy(onLeave = it) }
            }
        },
        confirmButton = {
            TextButton({ onSave(z.copy(id = z.id.ifEmpty { "z" + System.currentTimeMillis().toString(36) }, name = z.name.trim())) },
                enabled = hasPlace && z.name.isNotBlank() && (z.onEnter || z.onLeave)) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

private fun hasLocPermission(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED

/** This phone's location now (a fresh fix if possible, else a recent one). */
@SuppressLint("MissingPermission")
private suspend fun myLocation(ctx: Context): Location? {
    if (!hasLocPermission(ctx)) return null
    val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
    val recent = lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .filter { System.currentTimeMillis() - it.time < 2 * 60_000L && it.accuracy < 100 }.maxByOrNull { it.time }
    if (recent != null) return recent
    val provider = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        ?: return null
    return withTimeoutOrNull(20_000) {
        suspendCancellableCoroutine { c ->
            androidx.core.location.LocationManagerCompat.getCurrentLocation(lm, provider, null as androidx.core.os.CancellationSignal?,
                ContextCompat.getMainExecutor(ctx)) { l -> if (c.isActive) c.resume(l) }
        }
    } ?: lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
}

/** Address → (lat, lon, the address as found), with the phone's own geocoder. */
private suspend fun geocode(ctx: Context, q: String): Triple<Double, Double, String>? = withContext(Dispatchers.IO) {
    if (!Geocoder.isPresent()) return@withContext null
    runCatching {
        @Suppress("DEPRECATION")
        Geocoder(ctx).getFromLocationName(q, 1)?.firstOrNull()?.let { a ->
            Triple(a.latitude, a.longitude, (0..a.maxAddressLineIndex).mapNotNull { a.getAddressLine(it) }.joinToString(", ").ifBlank { q })
        }
    }.getOrNull()
}
