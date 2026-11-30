package com.avi.mikud.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.db.FocusDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.domain.engine.Pomodoro
import com.avi.mikud.domain.model.PomodoroConfig
import com.avi.mikud.domain.model.PomodoroPhaseType
import com.avi.mikud.ui.components.AppPickerDialog
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.SwitchRow
import com.avi.mikud.ui.components.categoryLabel
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.ui.components.rememberActionResultHandler
import com.avi.mikud.domain.model.ListMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

@HiltViewModel
class FocusViewModel @Inject constructor(
    rules: RuleStore,
    private val control: ControlRepository,
    store: StateStore,
    focus: FocusDao,
    val apps: AppsRepository,
) : ViewModel() {
    val snapshot = rules.snapshot
    val config = store.pomodoroConfig.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val recent = focus.observeSince(LocalDate.now().minusDays(6).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
    fun start(c: PomodoroConfig, phase: Int = 0) = viewModelScope.launch { control.startPomodoro(c, phase) }
    fun stop(onResult: (ActionResult) -> Unit) = viewModelScope.launch { onResult(control.stopPomodoro()) }
}

@Composable
fun FocusScreen(onBack: () -> Unit, vm: FocusViewModel = hiltViewModel()) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val saved by vm.config.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle(emptyList())
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    val run = snap.pomodoro
    val phase = run?.let { Pomodoro.phaseAt(it, now) }

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.pomodoro), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (run != null && phase != null) {
                val total = (phase.endsAt - phase.startsAt).toFloat()
                val progress = ((now - phase.startsAt) / total).coerceIn(0f, 1f)
                val color = if (phase.type == PomodoroPhaseType.WORK) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                val track = MaterialTheme.colorScheme.surfaceVariant
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(240.dp)) {
                    Canvas(Modifier.fillMaxSize()) {
                        val sw = 14.dp.toPx()
                        drawArc(track, 0f, 360f, false, Offset(sw / 2, sw / 2), Size(size.width - sw, size.height - sw), style = Stroke(sw))
                        drawArc(color, -90f, 360f * progress, false, Offset(sw / 2, sw / 2), Size(size.width - sw, size.height - sw), style = Stroke(sw, cap = StrokeCap.Round))
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(when (phase.type) { PomodoroPhaseType.WORK -> R.string.focus_work; PomodoroPhaseType.SHORT_BREAK -> R.string.focus_break; PomodoroPhaseType.LONG_BREAK -> R.string.focus_long_break }))
                        Text(formatDuration(phase.endsAt - now, seconds = true), style = MaterialTheme.typography.displayMedium)
                        Text(stringResource(R.string.cycle_n, phase.workDone % run.config.cyclesBeforeLong.coerceAtLeast(1) + if (phase.type == PomodoroPhaseType.WORK) 1 else 0, run.config.cyclesBeforeLong),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                OutlinedButton({ vm.stop(handle) }) { Text(stringResource(R.string.stop)) }
            } else if (run != null) {
                Text(stringResource(R.string.phase_finished))
                Button({ vm.start(run.config, run.startPhase + 1) }) { Text(stringResource(R.string.next_phase)) }
                OutlinedButton({ vm.stop(handle) }) { Text(stringResource(R.string.stop)) }
            }
            saved?.let { cfg -> if (run == null) FocusSetup(vm, cfg) }
            SectionCard(title = stringResource(R.string.focus_last_7_days)) {
                val pomo = recent.filter { it.kind == "POMODORO" }
                Text(stringResource(R.string.focus_stats, pomo.size, pomo.sumOf { it.workMinutes }))
                val q = recent.filter { it.kind == "QUICK_BLOCK" }
                Text(stringResource(R.string.quick_stats, q.size, q.sumOf { it.workMinutes }), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun FocusSetup(vm: FocusViewModel, saved: PomodoroConfig) {
    var c by remember(saved) { mutableStateOf(saved) }
    var picker by remember { mutableStateOf(false) }
    if (picker) AppPickerDialog(vm.apps, stringResource(R.string.choose_apps), c.blockedApps, c.blockedCategories, onDismiss = { picker = false }) { a, cat ->
        c = c.copy(blockedApps = a, blockedCategories = cat); picker = false
    }
    SectionCard(title = stringResource(R.string.focus_settings)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumField(stringResource(R.string.work_min), c.workMin, Modifier.weight(1f)) { c = c.copy(workMin = it) }
            NumField(stringResource(R.string.break_min), c.shortBreakMin, Modifier.weight(1f)) { c = c.copy(shortBreakMin = it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumField(stringResource(R.string.long_break_min), c.longBreakMin, Modifier.weight(1f)) { c = c.copy(longBreakMin = it) }
            NumField(stringResource(R.string.cycles), c.cyclesBeforeLong, Modifier.weight(1f)) { c = c.copy(cyclesBeforeLong = it.coerceIn(1, 12)) }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton({ picker = true }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.blocked_during_focus) + ": " + summary(ListMode.BLOCKLIST, c.blockedApps.size, c.blockedCategories.map { categoryLabel(it) }, 0))
        }
        SwitchRow(stringResource(R.string.block_during_breaks), c.blockDuringBreaks) { c = c.copy(blockDuringBreaks = it) }
        SwitchRow(stringResource(R.string.auto_start_next), c.autoStartNext) { c = c.copy(autoStartNext = it) }
        SwitchRow(stringResource(R.string.sound), c.sound) { c = c.copy(sound = it) }
        SwitchRow(stringResource(R.string.vibrate), c.vibrate) { c = c.copy(vibrate = it) }
        Spacer(Modifier.height(8.dp))
        Button({ vm.start(c) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.start_focus)) }
    }
}

@Composable
private fun NumField(label: String, value: Int, modifier: Modifier, onChange: (Int) -> Unit) {
    var t by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(t, { v -> t = v.filter(Char::isDigit).take(3); t.toIntOrNull()?.takeIf { it > 0 }?.let(onChange) }, modifier,
        label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}
