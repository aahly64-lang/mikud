package com.avi.mikud.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.domain.model.ListMode
import com.avi.mikud.domain.model.QuickPreset
import com.avi.mikud.ui.components.AppPickerDialog
import com.avi.mikud.ui.components.DurationChooser
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.categoryLabel
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.components.rememberActionResultHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class QuickViewModel @Inject constructor(
    private val rules: RuleStore,
    private val control: ControlRepository,
    store: StateStore,
    val apps: AppsRepository,
) : ViewModel() {
    val snapshot = rules.snapshot
    val savedPreset = store.quickPreset.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    fun start(p: QuickPreset) = viewModelScope.launch { control.startQuickBlock(p) }
    fun extend(min: Int) = viewModelScope.launch { control.extendQuickBlock(min) }
    fun stop(confirm: Boolean, onResult: (ActionResult) -> Unit) = viewModelScope.launch { onResult(control.stopQuickBlock(confirm)) }
    fun cancelStop() = viewModelScope.launch { control.cancelStopRequest() }
    fun isActive(now: Long) = snapshot.value.quickBlock?.let { rules.engine.quickBlockActive(it, now) } == true
}

val QUICK_PRESETS = listOf(5, 15, 25, 30, 60, 120, 240, 480, 1440, 4320, 10080)

@Composable
fun QuickBlockScreen(onBack: () -> Unit, vm: QuickViewModel = hiltViewModel()) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val saved by vm.savedPreset.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    val qb = snap.quickBlock?.takeIf { it.endsAt == null || now < it.endsAt }

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.quick_title), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (qb != null) {
                SectionCard(title = stringResource(R.string.quick_running)) {
                    Text(qb.endsAt?.let { formatDuration(it - now, seconds = true) } ?: stringResource(R.string.until_stopped), style = MaterialTheme.typography.displayMedium)
                    qb.endsAt?.let { Text(stringResource(R.string.block_until, formatTime(it))) }
                    Spacer(Modifier.height(8.dp))
                    Text(summary(qb.mode, qb.apps.size, qb.categories.map { categoryLabel(it) }, qb.websites.size), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    if (qb.endsAt != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 15, 30, 60).forEach { m -> OutlinedButton({ vm.extend(m) }) { Text("+$m") } }
                    }
                    Spacer(Modifier.height(8.dp))
                    StopButton(vm, handle)
                }
            }
            NewQuickBlock(vm, saved, qb != null)
        }
    }
}

@Composable
private fun StopButton(vm: QuickViewModel, handle: (ActionResult) -> Unit) {
    var cooldownUntil by remember { mutableStateOf<Long?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(cooldownUntil) { while (cooldownUntil != null) { delay(500); now = System.currentTimeMillis() } }
    val cd = cooldownUntil
    if (cd == null) {
        TextButton(onClick = { vm.stop(false) { r -> if (r is ActionResult.Cooldown) cooldownUntil = r.readyAt else handle(r) } }) {
            Text(stringResource(R.string.quick_stop))
        }
    } else {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.cooldown_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.cooldown_explain))
                    Spacer(Modifier.height(12.dp))
                    Text(if (now < cd) formatDuration(cd - now, seconds = true) else stringResource(R.string.cooldown_ready), style = MaterialTheme.typography.headlineMedium)
                }
            },
            confirmButton = {
                TextButton(enabled = now >= cd, onClick = { vm.stop(true) { r -> cooldownUntil = null; handle(r) } }) { Text(stringResource(R.string.quick_stop_confirm)) }
            },
            dismissButton = { TextButton({ cooldownUntil = null; vm.cancelStop() }) { Text(stringResource(R.string.keep_blocking)) } },
        )
    }
}

@Composable
fun summary(mode: ListMode, apps: Int, cats: List<String>, sites: Int): String {
    val parts = mutableListOf<String>()
    if (mode == ListMode.ALLOWLIST) parts += stringResource(R.string.allowlist_summary, apps + cats.size)
    else {
        if (cats.isNotEmpty()) parts += cats.joinToString()
        if (apps > 0) parts += stringResource(R.string.n_apps, apps)
    }
    if (sites > 0) parts += stringResource(R.string.n_sites, sites)
    return parts.joinToString(" · ").ifEmpty { stringResource(R.string.nothing_selected) }
}

@Composable
private fun NewQuickBlock(vm: QuickViewModel, saved: QuickPreset?, running: Boolean) {
    if (saved == null) return
    var preset by remember(saved) { mutableStateOf(saved) }
    var picker by remember { mutableStateOf(false) }
    var sitesText by remember(saved) { mutableStateOf(saved.websites.joinToString("\n")) }
    if (picker) AppPickerDialog(vm.apps, stringResource(R.string.choose_apps), preset.apps, preset.categories, onDismiss = { picker = false }) { a, c ->
        preset = preset.copy(apps = a, categories = c); picker = false
    }
    SectionCard(title = stringResource(if (running) R.string.quick_add_more else R.string.quick_new)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(preset.mode == ListMode.BLOCKLIST, { preset = preset.copy(mode = ListMode.BLOCKLIST) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.mode_blocklist)) }
            SegmentedButton(preset.mode == ListMode.ALLOWLIST, { preset = preset.copy(mode = ListMode.ALLOWLIST) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.mode_allowlist)) }
        }
        Text(stringResource(if (preset.mode == ListMode.BLOCKLIST) R.string.mode_blocklist_hint else R.string.mode_allowlist_hint),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
        OutlinedButton({ picker = true }, Modifier.fillMaxWidth()) {
            Text(summary(preset.mode, preset.apps.size, preset.categories.map { categoryLabel(it) }, 0))
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(sitesText, { sitesText = it; preset = preset.copy(websites = it.lines().map(String::trim).filter(String::isNotEmpty)) },
            Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.websites_one_per_line)) }, minLines = 2)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.duration), style = MaterialTheme.typography.titleSmall)
        DurationChooser(preset.minutes, QUICK_PRESETS, allowIndefinite = true) { preset = preset.copy(minutes = it) }
        Spacer(Modifier.height(16.dp))
        val empty = preset.mode == ListMode.BLOCKLIST && preset.apps.isEmpty() && preset.categories.isEmpty() && preset.websites.isEmpty()
        Button({ vm.start(preset) }, Modifier.fillMaxWidth(), enabled = !empty) {
            Text(stringResource(if (running) R.string.quick_add else R.string.quick_start))
        }
        if (preset.minutes == 0) Text(stringResource(R.string.quick_indefinite_hint), style = MaterialTheme.typography.bodySmall)
    }
}
