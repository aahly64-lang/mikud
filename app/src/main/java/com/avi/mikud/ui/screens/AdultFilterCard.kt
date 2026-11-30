package com.avi.mikud.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.domain.model.AppSettings
import com.avi.mikud.ui.components.PinDialog
import com.avi.mikud.ui.components.SwitchRow
import com.avi.mikud.ui.components.rememberActionResultHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AdultFilterViewModel @Inject constructor(store: StateStore, private val control: ControlRepository) : ViewModel() {
    val settings = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val hasPin = store.hasPin.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** First time: sets the PIN that will protect the filter, then turns it on. */
    fun turnOnWithNewPin(pin: String, done: (ActionResult) -> Unit) = viewModelScope.launch {
        val r = control.setPin(pin)
        done(if (r is ActionResult.Done) control.setAdultFilter(true, null) else r)
    }
    fun turnOn(done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.setAdultFilter(true, null)) }
    fun turnOff(pin: String?, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.setAdultFilter(false, pin)) }
    fun setPurchase(on: Boolean, pin: String?, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.setPurchaseProtection(on, pin)) }
    fun saveOptions(custom: List<String>, exceptions: List<String>, unsupported: Boolean, pin: String?, done: (ActionResult) -> Unit) =
        viewModelScope.launch { done(control.setAdultOptions(custom, exceptions, unsupported, pin)) }
}

/**
 * One-tap adult content filter. Turning it on is instant (a PIN is created first if there is none);
 * turning it off, or loosening its options, needs the PIN.
 */
@Composable
fun AdultFilterCard(full: Boolean, vm: AdultFilterViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val hasPin by vm.hasPin.collectAsStateWithLifecycle()
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var newPin by remember { mutableStateOf(false) }
    var confirmPin by remember { mutableStateOf<String?>(null) }
    var mismatch by remember { mutableStateOf(false) }
    var offPin by remember { mutableStateOf(false) }
    var editOpts by remember { mutableStateOf(false) }

    if (newPin) PinDialog(stringResource(R.string.adult_new_pin), onDismiss = { newPin = false }) { p -> newPin = false; confirmPin = p }
    confirmPin?.let { first ->
        PinDialog(stringResource(R.string.adult_confirm_pin), onDismiss = { confirmPin = null }) { p ->
            confirmPin = null
            if (p == first) vm.turnOnWithNewPin(p, handle) else mismatch = true
        }
    }
    if (mismatch) AlertDialog(onDismissRequest = { mismatch = false }, confirmButton = { TextButton({ mismatch = false; newPin = true }) { Text(stringResource(R.string.ok)) } },
        text = { Text(stringResource(R.string.adult_pin_mismatch)) })
    if (offPin) PinDialog(stringResource(R.string.adult_enter_pin_off), onDismiss = { offPin = false }) { p -> offPin = false; vm.turnOff(p, handle) }
    if (editOpts) AdultOptionsDialog(s, hasPin, onDismiss = { editOpts = false }) { c, e, u, pin -> editOpts = false; vm.saveOptions(c, e, u, pin, handle) }

    val on = s.adultFilter
    val toggle: () -> Unit = {
        when {
            !on && hasPin -> vm.turnOn(handle)
            !on -> newPin = true
            hasPin -> offPin = true
            else -> vm.turnOff(null, handle)
        }
    }
    Card(
        onClick = toggle,
        modifier = Modifier.fillMaxWidth(),
        colors = if (on) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Shield, null, tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.adult_filter), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(if (on) R.string.adult_status_on else R.string.adult_status_off), style = MaterialTheme.typography.bodySmall)
                }
                if (on && hasPin) Icon(Icons.Default.Lock, stringResource(R.string.pin), Modifier.padding(end = 8.dp))
                Switch(checked = on, onCheckedChange = { toggle() })
            }
            if (full) {
                Text(stringResource(R.string.adult_filter_hint), style = MaterialTheme.typography.bodySmall)
                if (on) OutlinedButton({ editOpts = true }) { Text(stringResource(R.string.adult_options)) }
            }
        }
    }
}

@Composable
private fun AdultOptionsDialog(s: AppSettings, hasPin: Boolean, onDismiss: () -> Unit, onSave: (List<String>, List<String>, Boolean, String?) -> Unit) {
    var custom by remember { mutableStateOf(s.adultCustomDomains.joinToString("\n")) }
    var exceptions by remember { mutableStateOf(s.adultExceptions.joinToString("\n")) }
    var unsupported by remember { mutableStateOf(s.adultBlockUnsupportedBrowsers) }
    var askPin by remember { mutableStateOf(false) }
    val lines = { t: String -> t.lines().map(String::trim).filter(String::isNotEmpty) }
    val looser = !lines(custom).containsAll(s.adultCustomDomains) || !s.adultExceptions.containsAll(lines(exceptions)) ||
        (s.adultBlockUnsupportedBrowsers && !unsupported)
    if (askPin) PinDialog(stringResource(R.string.adult_enter_pin_change), onDismiss = { askPin = false }) { p -> askPin = false; onSave(lines(custom), lines(exceptions), unsupported, p) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.adult_options)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SwitchRow(stringResource(R.string.adult_unsupported), unsupported, stringResource(R.string.adult_unsupported_hint)) { unsupported = it }
                OutlinedTextField(custom, { custom = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.adult_custom)) }, minLines = 2, maxLines = 5)
                OutlinedTextField(exceptions, { exceptions = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.adult_exceptions)) }, minLines = 2, maxLines = 5)
                if (looser && hasPin) Text(stringResource(R.string.adult_looser_needs_pin), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ if (looser && hasPin) askPin = true else onSave(lines(custom), lines(exceptions), unsupported, null) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Closes the Google Play purchase window; turning it off needs the PIN. */
@Composable
fun PurchaseProtectionCard(vm: AdultFilterViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val hasPin by vm.hasPin.collectAsStateWithLifecycle()
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var askPin by remember { mutableStateOf(false) }
    if (askPin) PinDialog(stringResource(R.string.purchase_enter_pin_off), onDismiss = { askPin = false }) { p -> askPin = false; vm.setPurchase(false, p, handle) }
    com.avi.mikud.ui.components.SectionCard(title = stringResource(R.string.purchase_title)) {
        SwitchRow(stringResource(R.string.purchase_switch), s.purchaseProtection, stringResource(R.string.purchase_hint)) { on ->
            if (on) vm.setPurchase(true, null, handle) else if (hasPin) askPin = true else vm.setPurchase(false, null, handle)
        }
    }
}
