package com.avi.mikud.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.DeviceState
import com.avi.mikud.domain.model.StrictLock
import com.avi.mikud.domain.model.StrictState
import com.avi.mikud.domain.model.UnlockMethod
import com.avi.mikud.ui.components.DurationChooser
import com.avi.mikud.ui.components.PinDialog
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.SwitchRow
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.components.rememberActionResultHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class StrictViewModel @Inject constructor(
    private val rules: RuleStore,
    private val control: ControlRepository,
    store: StateStore,
    private val device: DeviceState,
) : ViewModel() {
    val snapshot = rules.snapshot
    val hasPin = store.hasPin.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun active(now: Long) = rules.engine.strictActive(snapshot.value.strict, now)
    fun charging() = device.isCharging()
    fun start(s: StrictState) = viewModelScope.launch { control.startStrict(s) }
    fun release(pin: String?, onResult: (ActionResult) -> Unit) = viewModelScope.launch { onResult(control.releaseStrict(pin)) }
    fun cancelRelease() = viewModelScope.launch { control.cancelStrictRelease() }
    fun setPin(pin: String, current: String?, onResult: (ActionResult) -> Unit) = viewModelScope.launch { onResult(control.setPin(pin, current)) }
    fun checkPin(pin: String, onResult: (ActionResult?) -> Unit) = viewModelScope.launch { onResult(control.pinGate(pin)) }
}

@Composable
fun methodLabel(m: UnlockMethod) = stringResource(when (m) {
    UnlockMethod.TIMER -> R.string.um_timer
    UnlockMethod.PIN -> R.string.um_pin
    UnlockMethod.CHARGER -> R.string.um_charger
    UnlockMethod.COOLDOWN -> R.string.um_cooldown
    UnlockMethod.PROFILES_ENDED -> R.string.um_profiles_ended
})

@Composable
fun lockLabel(l: StrictLock) = stringResource(when (l) {
    StrictLock.NO_PROFILE_EDIT -> R.string.sl_no_edit
    StrictLock.NO_PROFILE_DELETE -> R.string.sl_no_delete
    StrictLock.NO_SHORTEN -> R.string.sl_no_shorten
    StrictLock.NO_PAUSE -> R.string.sl_no_pause
    StrictLock.NO_REMOVE_ITEMS -> R.string.sl_no_remove
    StrictLock.NO_EXCEPTIONS -> R.string.sl_no_exceptions
    StrictLock.NO_BUDGET_RESET -> R.string.sl_no_budget_reset
    StrictLock.PROTECT_SETTINGS -> R.string.sl_protect_settings
})

@Composable
fun StrictScreen(onBack: () -> Unit, vm: StrictViewModel = hiltViewModel()) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val hasPin by vm.hasPin.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    val s = snap.strict
    val active = s.active && (s.until == null || now < s.until)

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.strict_mode), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(stringResource(R.string.strict_explain), style = MaterialTheme.typography.bodyMedium)
            if (active) ActiveStrict(vm, s, now, hasPin, handle) else SetupStrict(vm, hasPin, handle)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.strict_recovery_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.strict_recovery_body), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ActiveStrict(vm: StrictViewModel, s: StrictState, now: Long, hasPin: Boolean, handle: (ActionResult) -> Unit) {
    var askPin by remember { mutableStateOf(false) }
    SectionCard(title = stringResource(R.string.strict_active)) {
        if (s.until != null) {
            Text(formatDuration(s.until - now, seconds = true), style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.block_until, formatTime(s.until)))
        } else Text(stringResource(R.string.strict_on_no_end))
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.strict_release_by), style = MaterialTheme.typography.titleSmall)
        s.methods.forEach { Text("• " + methodLabel(it)) }
        if (UnlockMethod.CHARGER in s.methods) Text(stringResource(if (vm.charging()) R.string.charging_now else R.string.not_charging), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.strict_protects), style = MaterialTheme.typography.titleSmall)
        s.locks.forEach { Text("• " + lockLabel(it), style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(12.dp))
        if (s.releaseRequestedAt > 0 && UnlockMethod.COOLDOWN in s.methods) {
            val ready = s.releaseRequestedAt + (vm.snapshot.value.settings.cooldownSeconds * 1000L)
            Text(if (now < ready) stringResource(R.string.cooldown_running, formatDuration(ready - now, seconds = true)) else stringResource(R.string.cooldown_ready))
            Button({ vm.release(null, handle) }, enabled = now >= ready, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.strict_confirm_release)) }
            TextButton({ vm.cancelRelease() }) { Text(stringResource(R.string.keep_blocking)) }
        } else {
            OutlinedButton({ vm.release(null) { r -> if (r is ActionResult.Error && r.message == "pin_required") askPin = true else handle(r) } }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.strict_request_release))
            }
            if (UnlockMethod.PIN in s.methods && hasPin) TextButton({ askPin = true }) { Text(stringResource(R.string.enter_pin)) }
        }
    }
    if (askPin) PinDialog(stringResource(R.string.enter_pin), onDismiss = { askPin = false }) { pin -> askPin = false; vm.release(pin, handle) }
}

@Composable
private fun SetupStrict(vm: StrictViewModel, hasPin: Boolean, handle: (ActionResult) -> Unit) {
    var minutes by remember { mutableStateOf(240) }
    var methods by remember { mutableStateOf(setOf(UnlockMethod.TIMER)) }
    var locks by remember { mutableStateOf(StrictLock.entries.toSet()) }
    var confirm by remember { mutableStateOf(false) }
    var setPin by remember { mutableStateOf(false) }
    var askCurrentPin by remember { mutableStateOf(false) }
    var currentPin by remember { mutableStateOf<String?>(null) }

    SectionCard(title = stringResource(R.string.strict_duration)) {
        DurationChooser(minutes, listOf(60, 240, 480, 1440, 4320, 10080), allowIndefinite = true) { minutes = it }
        if (minutes == 0) Text(stringResource(R.string.strict_no_end_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    SectionCard(title = stringResource(R.string.strict_release_methods)) {
        Text(stringResource(R.string.strict_methods_hint), style = MaterialTheme.typography.bodySmall)
        listOf(UnlockMethod.PIN, UnlockMethod.CHARGER, UnlockMethod.COOLDOWN, UnlockMethod.PROFILES_ENDED).forEach { m ->
            SwitchRow(methodLabel(m), m in methods) { v -> methods = if (v) methods + m else methods - m }
        }
        if (UnlockMethod.PIN in methods) {
            Text(stringResource(if (hasPin) R.string.pin_is_set else R.string.pin_not_set), style = MaterialTheme.typography.bodySmall)
            TextButton({ if (hasPin) askCurrentPin = true else setPin = true }) { Text(stringResource(if (hasPin) R.string.change_pin else R.string.set_pin)) }
            Text(stringResource(R.string.trusted_person_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
    SectionCard(title = stringResource(R.string.strict_protects)) {
        StrictLock.entries.forEach { l -> SwitchRow(lockLabel(l), l in locks) { v -> locks = if (v) locks + l else locks - l } }
    }
    val invalid = (minutes == 0 && methods.isEmpty()) || (UnlockMethod.PIN in methods && !hasPin)
    Button({ confirm = true }, Modifier.fillMaxWidth(), enabled = !invalid) { Text(stringResource(R.string.strict_start)) }
    if (minutes == 0 && methods.isEmpty()) Text(stringResource(R.string.strict_need_method), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.strict_confirm_title)) },
        text = { Text(stringResource(R.string.strict_confirm_body)) },
        confirmButton = { TextButton({
            confirm = false
            vm.start(StrictState(active = true, until = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else null,
                methods = methods + UnlockMethod.TIMER, locks = locks))
        }) { Text(stringResource(R.string.strict_start)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.cancel)) } })
    if (askCurrentPin) PinDialog(stringResource(R.string.enter_current_pin), onDismiss = { askCurrentPin = false }) { p ->
        askCurrentPin = false; vm.checkPin(p) { r -> if (r == null) { currentPin = p; setPin = true } else handle(r) }
    }
    if (setPin) PinDialog(stringResource(R.string.set_pin), onDismiss = { setPin = false; currentPin = null }) { pin -> setPin = false; vm.setPin(pin, currentPin, handle); currentPin = null }
}
