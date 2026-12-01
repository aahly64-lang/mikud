package com.avi.mikud.ui.screens

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.db.AppDatabase
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.domain.model.AppSettings
import com.avi.mikud.domain.model.NotifKind
import com.avi.mikud.domain.model.StrictLock
import com.avi.mikud.domain.model.TimeRange
import com.avi.mikud.domain.model.notifEnabled
import com.avi.mikud.ui.components.AppPickerDialog
import com.avi.mikud.ui.components.ChipChoice
import com.avi.mikud.ui.components.PinDialog
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.SwitchRow
import com.avi.mikud.ui.components.PermissionToggles
import com.avi.mikud.ui.components.TimePickDialog
import com.avi.mikud.ui.components.rememberActionResultHandler
import com.avi.mikud.ui.nav.Routes
import com.avi.mikud.ui.theme.ProfileColors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val store: StateStore,
    private val rules: RuleStore,
    private val control: ControlRepository,
    private val db: AppDatabase,
    val apps: AppsRepository,
    val perms: com.avi.mikud.data.system.PermissionChecker,
) : ViewModel() {
    val settings = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val snapshot = rules.snapshot
    val hasPin = store.hasPin.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    fun update(f: (AppSettings) -> AppSettings) = viewModelScope.launch { store.updateSettings(f) }
    fun locked(lock: StrictLock): Boolean {
        val s = snapshot.value.strict
        // Block protection: nothing can be loosened while a block runs.
        if (rules.protectionActive()) return true
        return rules.engine.strictActive(s, System.currentTimeMillis()) && lock in s.locks
    }
    fun setPin(pin: String?, current: String?, onResult: (ActionResult) -> Unit) = viewModelScope.launch { onResult(control.setPin(pin, current)) }
    fun checkPin(pin: String?, onResult: (ActionResult?) -> Unit) = viewModelScope.launch { onResult(control.pinGate(pin)) }

    fun deleteAll(done: () -> Unit) = viewModelScope.launch {
        withContext(Dispatchers.IO) { db.clearAllTables() }
        store.clearAll()
        done()
    }

    fun altIcon(): Boolean = ctx.packageManager.getComponentEnabledSetting(ComponentName(ctx, "com.avi.mikud.LauncherAlt")) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    fun setAltIcon(alt: Boolean) {
        val pm = ctx.packageManager
        pm.setComponentEnabledSetting(ComponentName(ctx, "com.avi.mikud.LauncherAlt"),
            if (alt) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        pm.setComponentEnabledSetting(ComponentName(ctx, "com.avi.mikud.LauncherDefault"),
            if (alt) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
    }
}

@Composable
fun notifLabel(k: NotifKind) = stringResource(when (k) {
    NotifKind.BEFORE_BLOCK -> R.string.nk_before
    NotifKind.BLOCK_START -> R.string.nk_start
    NotifKind.BLOCK_END -> R.string.nk_end
    NotifKind.BUDGET_WARNING -> R.string.nk_budget_warn
    NotifKind.BUDGET_ENDED -> R.string.nk_budget_end
    NotifKind.PAUSE_ENDING -> R.string.nk_pause
    NotifKind.STRICT_ENDED -> R.string.nk_strict
    NotifKind.PERMISSION_MISSING -> R.string.nk_permission
    NotifKind.DAILY_REPORT -> R.string.nk_daily
    NotifKind.WEEKLY_REPORT -> R.string.nk_weekly
    NotifKind.GOALS -> R.string.nk_goals
})

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, go: (String) -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val hasPin by vm.hasPin.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var essentials by remember { mutableStateOf(false) }
    var dayStartPick by remember { mutableStateOf(false) }
    var pinDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var altIcon by remember { mutableStateOf(vm.altIcon()) }
    val protectedLocked = vm.locked(StrictLock.PROTECT_SETTINGS)
    val exceptionsLocked = vm.locked(StrictLock.NO_EXCEPTIONS)

    if (essentials) AppPickerDialog(vm.apps, stringResource(R.string.essential_apps), s.essentialApps, emptySet(), showCategories = false, onDismiss = { essentials = false }) { a, _ ->
        // While strict mode forbids exceptions, essentials can only be removed (stricter), not added.
        vm.update { it.copy(essentialApps = if (exceptionsLocked) a.intersect(it.essentialApps) else a) }; essentials = false
    }
    if (dayStartPick) TimePickDialog(s.dayStartMinute, { dayStartPick = false }) { m -> vm.update { it.copy(dayStartMinute = m) }; dayStartPick = false }
    // With a PIN already set, the current one is asked first (for change, remove and delete-all).
    var currentPin by remember { mutableStateOf<String?>(null) }
    var askCurrent by remember { mutableStateOf<String?>(null) } // "change" | "remove" | "delete"
    askCurrent?.let { what ->
        PinDialog(stringResource(R.string.enter_current_pin), onDismiss = { askCurrent = null }) { p ->
            askCurrent = null
            when (what) {
                "remove" -> vm.setPin(null, p, handle)
                "change" -> vm.checkPin(p) { r -> if (r == null) { currentPin = p; pinDialog = true } else handle(r) }
                "delete" -> vm.checkPin(p) { r -> if (r == null) confirmDelete = true else handle(r) }
            }
        }
    }
    if (pinDialog) PinDialog(stringResource(R.string.set_pin), onDismiss = { pinDialog = false; currentPin = null }) { pin -> pinDialog = false; vm.setPin(pin, currentPin, handle); currentPin = null }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.delete_all_q)) }, text = { Text(stringResource(R.string.delete_all_body)) },
        confirmButton = { TextButton({ confirmDelete = false; vm.deleteAll { } }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } })

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.settings), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (protectedLocked) Text(stringResource(R.string.settings_locked_hint), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            PermissionToggles(vm.perms)
            ProtectionCard(s.blockProtection)
            SectionCard(title = stringResource(R.string.appearance)) {
                ChipChoice(listOf(0, 1, 2), s.theme, { stringResource(when (it) { 1 -> R.string.theme_light; 2 -> R.string.theme_dark; else -> R.string.theme_system }) }) { t -> vm.update { it.copy(theme = t) } }
                SwitchRow(stringResource(R.string.dynamic_color), s.dynamicColor, stringResource(R.string.dynamic_color_hint)) { v -> vm.update { it.copy(dynamicColor = v) } }
                SwitchRow(stringResource(R.string.alt_icon), altIcon, stringResource(R.string.alt_icon_hint)) { v -> vm.setAltIcon(v); altIcon = v }
                Text(stringResource(R.string.language_hint), style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = stringResource(R.string.day_and_week)) {
                OutlinedButton({ dayStartPick = true }) { Text(stringResource(R.string.day_starts_at, TimeRange.fmt(s.dayStartMinute))) }
                SwitchRow(stringResource(R.string.week_starts_sunday), s.weekStartsSunday) { v -> vm.update { it.copy(weekStartsSunday = v) } }
            }
            SectionCard(title = stringResource(R.string.self_control)) {
                Text(stringResource(R.string.cooldown_seconds, s.cooldownSeconds))
                ChipChoice(listOf(0, 30, 60, 120, 300, 600, 1800), s.cooldownSeconds, { if (it == 0) stringResource(R.string.off) else if (it < 60) "${it}s" else "${it / 60}m" }) { v ->
                    if (!protectedLocked || v >= s.cooldownSeconds) vm.update { it.copy(cooldownSeconds = v) }
                }
                SwitchRow(stringResource(R.string.cooldown_for_stop), s.cooldownForStop, enabled = !protectedLocked || !s.cooldownForStop) { v -> vm.update { it.copy(cooldownForStop = v) } }
                Text(stringResource(R.string.max_pauses, s.maxPausesPerDay))
                Slider(s.maxPausesPerDay.toFloat(), { v -> if (!protectedLocked || v < s.maxPausesPerDay) vm.update { it.copy(maxPausesPerDay = v.toInt()) } }, valueRange = 0f..10f, steps = 9)
                Text(stringResource(R.string.max_pause_minutes, s.maxPauseMinutesPerDay))
                Slider(s.maxPauseMinutesPerDay.toFloat(), { v -> if (!protectedLocked || v < s.maxPauseMinutesPerDay) vm.update { it.copy(maxPauseMinutesPerDay = (v / 5).toInt() * 5) } }, valueRange = 0f..240f)
                Text(stringResource(R.string.zero_unlimited), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(if (hasPin) R.string.pin_is_set else R.string.pin_not_set), modifier = Modifier.padding(top = 8.dp))
                Row0 {
                    TextButton({ if (hasPin) askCurrent = "change" else pinDialog = true }, enabled = !protectedLocked) { Text(stringResource(if (hasPin) R.string.change_pin else R.string.set_pin)) }
                    if (hasPin) TextButton({ askCurrent = "remove" }, enabled = !protectedLocked) { Text(stringResource(R.string.remove_pin)) }
                }
            }
            SectionCard(title = stringResource(R.string.essential_apps)) {
                Text(stringResource(R.string.essential_hint), style = MaterialTheme.typography.bodySmall)
                Text(s.essentialApps.joinToString { vm.apps.label(it) }.ifEmpty { "—" }, modifier = Modifier.padding(vertical = 6.dp))
                OutlinedButton({ essentials = true }) { Text(stringResource(R.string.edit)) }
                if (exceptionsLocked) Text(stringResource(R.string.essentials_locked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.new_apps_profile), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                val options = listOf<Long?>(null) + snap.profiles.filter { it.mode == com.avi.mikud.domain.model.ListMode.BLOCKLIST }.map { it.id }
                ChipChoice(options, s.newAppsProfileId, { id -> id?.let { i -> snap.profiles.find { it.id == i }?.name } ?: stringResource(R.string.off) }) { v -> vm.update { it.copy(newAppsProfileId = v) } }
                Text(stringResource(R.string.new_apps_hint), style = MaterialTheme.typography.bodySmall)
            }
            SectionCard(title = stringResource(R.string.block_screen)) {
                OutlinedTextField(s.blockScreen.title, { v -> vm.update { it.copy(blockScreen = it.blockScreen.copy(title = v.take(60))) } }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.block_screen_title)) }, singleLine = true)
                OutlinedTextField(s.blockScreen.message, { v -> vm.update { it.copy(blockScreen = it.blockScreen.copy(message = v.take(200))) } }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.block_screen_message)) })
                Text(stringResource(R.string.back_delay, s.blockScreen.backButtonDelaySec))
                Slider(s.blockScreen.backButtonDelaySec.toFloat(), { v -> vm.update { it.copy(blockScreen = it.blockScreen.copy(backButtonDelaySec = v.toInt())) } }, valueRange = 0f..30f)
                SwitchRow(stringResource(R.string.show_breathing), s.blockScreen.showBreathing) { v -> vm.update { it.copy(blockScreen = it.blockScreen.copy(showBreathing = v)) } }
                SwitchRow(stringResource(R.string.show_quote), s.blockScreen.showQuote) { v -> vm.update { it.copy(blockScreen = it.blockScreen.copy(showQuote = v)) } }
                Text(stringResource(R.string.background_color), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(0L) + ProfileColors).forEach { c ->
                        Box(Modifier.size(30.dp).clip(CircleShape).background(if (c == 0L) MaterialTheme.colorScheme.background else Color(c))
                            .border(if (s.blockScreen.backgroundColor == c) 3.dp else 1.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable { vm.update { it.copy(blockScreen = it.blockScreen.copy(backgroundColor = c)) } })
                    }
                }
            }
            AdultFilterCard(full = true)
            PurchaseProtectionCard()
            FamilyEntryCard(go)
            SectionCard(title = stringResource(R.string.notifications)) {
                NotifKind.entries.filter { it != NotifKind.BEFORE_BLOCK || true }.forEach { k ->
                    SwitchRow(notifLabel(k), s.notifEnabled(k)) { v -> vm.update { it.copy(notifications = it.notifications + (k.name to v)) } }
                }
            }
            SectionCard(title = stringResource(R.string.statistics)) {
                Text(stringResource(R.string.stats_exclude_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ go(Routes.APPS) }) { Text(stringResource(R.string.manage_apps)) }
            }
            SectionCard(title = stringResource(R.string.data_privacy)) {
                Text(stringResource(R.string.privacy_summary), style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ go(Routes.BACKUP) }) { Text(stringResource(R.string.backup_title)) }
                TextButton({ if (hasPin) askCurrent = "delete" else confirmDelete = true }, enabled = !protectedLocked) { Text(stringResource(R.string.delete_all), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

@Composable
private fun Row0(content: @Composable () -> Unit) = androidx.compose.foundation.layout.Row { content() }
