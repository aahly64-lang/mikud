package com.avi.mikud.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.data.repo.ProfileRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.ui.components.DurationChooser
import com.avi.mikud.ui.components.EmptyState
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.components.rememberActionResultHandler
import com.avi.mikud.ui.nav.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProfilesViewModel @Inject constructor(
    private val rules: RuleStore,
    private val control: ControlRepository,
    private val repo: ProfileRepository,
) : ViewModel() {
    val snapshot = rules.snapshot
    fun isBlocking(p: Profile) = rules.engine.isProfileBlocking(p, rules.engineState())
    fun isLocked(p: Profile) = rules.engine.profileLocked(p, rules.engineState())
    fun act(block: suspend ControlRepository.() -> ActionResult, onResult: (ActionResult) -> Unit) = viewModelScope.launch { onResult(control.block()) }
    fun duplicate(p: Profile) = viewModelScope.launch { control.duplicate(p) }
    fun resume(p: Profile) = viewModelScope.launch { control.resumeProfile(p) }
    fun lock(p: Profile, minutes: Int, charging: Boolean) = viewModelScope.launch {
        control.lockProfile(p, if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0, charging)
    }
    fun move(p: Profile, delta: Int) = viewModelScope.launch {
        val ids = snapshot.value.profiles.map { it.id }.toMutableList()
        val i = ids.indexOf(p.id); val j = i + delta
        if (i < 0 || j !in ids.indices) return@launch
        ids[i] = ids[j].also { ids[j] = ids[i] }
        repo.reorder(ids)
    }
}

@Composable
fun ProfilesScreen(go: (String) -> Unit, vm: ProfilesViewModel = hiltViewModel()) {
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var pauseFor by remember { mutableStateOf<Profile?>(null) }
    var lockFor by remember { mutableStateOf<Profile?>(null) }
    var deleteFor by remember { mutableStateOf<Profile?>(null) }

    Scaffold(
        modifier = Modifier.statusBarsPadding(),
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { go(Routes.editor(0)) }, icon = { Icon(Icons.Default.Add, null) }, text = { Text(stringResource(R.string.new_profile)) })
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Text(stringResource(R.string.tab_profiles), style = MaterialTheme.typography.headlineMedium) }
            item {
                Text(stringResource(R.string.templates), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Template.entries.toList()) { t ->
                        AssistChip(onClick = { go(Routes.editor(0, t.name)) }, label = { Text(t.emoji + " " + stringResource(t.nameRes)) })
                    }
                }
            }
            if (snap.loaded && snap.profiles.isEmpty()) item { EmptyState(stringResource(R.string.no_profiles)) }
            items(snap.profiles, key = { it.id }) { p ->
                ProfileCard(p, vm.isBlocking(p), vm.isLocked(p),
                    onOpen = { go(Routes.editor(p.id)) },
                    onToggle = { en -> vm.act({ setEnabled(p, en) }, handle) },
                    onPause = { pauseFor = p }, onResume = { vm.resume(p) },
                    onDuplicate = { vm.duplicate(p) }, onDelete = { deleteFor = p }, onLock = { lockFor = p },
                    onUp = { vm.move(p, -1) }, onDown = { vm.move(p, 1) })
            }
            item { Spacer(Modifier.height(80.dp)) }
        }
    }

    pauseFor?.let { p ->
        var minutes by remember { mutableStateOf(15) }
        AlertDialog(onDismissRequest = { pauseFor = null },
            title = { Text(stringResource(R.string.pause_profile, p.name)) },
            text = { Column {
                DurationChooser(minutes, listOf(5, 15, 30, 60), allowIndefinite = false) { minutes = it }
                TextButton({ minutes = -1 }) { Text(stringResource(R.string.until_end_of_day)) }
                Text(stringResource(R.string.pause_hint), style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { TextButton({ vm.act({ pauseProfile(p, minutes) }, handle); pauseFor = null }) { Text(stringResource(R.string.pause)) } },
            dismissButton = { TextButton({ pauseFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
    lockFor?.let { p ->
        var minutes by remember { mutableStateOf(60) }
        var charging by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { lockFor = null },
            title = { Text(stringResource(R.string.lock_profile, p.name)) },
            text = { Column {
                Text(stringResource(R.string.lock_profile_hint), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                DurationChooser(minutes, listOf(30, 60, 240, 1440, 10080), allowIndefinite = false) { minutes = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(charging, { charging = it }); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.lock_until_charger))
                }
            } },
            confirmButton = { TextButton({ vm.lock(p, if (charging) 0 else minutes, charging); lockFor = null }) { Text(stringResource(R.string.lock)) } },
            dismissButton = { TextButton({ lockFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleteFor?.let { p ->
        AlertDialog(onDismissRequest = { deleteFor = null },
            title = { Text(stringResource(R.string.delete_profile_q, p.name)) },
            confirmButton = { TextButton({ vm.act({ deleteProfile(p) }, handle); deleteFor = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleteFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun ProfileCard(
    p: Profile, blocking: Boolean, locked: Boolean,
    onOpen: () -> Unit, onToggle: (Boolean) -> Unit, onPause: () -> Unit, onResume: () -> Unit,
    onDuplicate: () -> Unit, onDelete: () -> Unit, onLock: () -> Unit, onUp: () -> Unit, onDown: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = if (blocking) Color(p.color).copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.emoji, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    if (locked) { Spacer(Modifier.width(6.dp)); Icon(Icons.Default.Lock, stringResource(R.string.locked_title), Modifier.padding(top = 2.dp)) }
                }
                Text(profileSubtitle(p), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                when {
                    p.pausedUntil > now -> Text(stringResource(R.string.paused_until, formatTime(p.pausedUntil)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    blocking -> Text(stringResource(R.string.blocking_now), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            Switch(p.enabled, onToggle)
            Box0 {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more_options)) }
                DropdownMenu(menu, { menu = false }) {
                    if (p.pausedUntil > now) DropdownMenuItem({ Text(stringResource(R.string.resume)) }, { menu = false; onResume() }, leadingIcon = { Icon(Icons.Default.PlayArrow, null) })
                    else DropdownMenuItem({ Text(stringResource(R.string.pause)) }, { menu = false; onPause() }, leadingIcon = { Icon(Icons.Default.Pause, null) })
                    DropdownMenuItem({ Text(stringResource(R.string.lock)) }, { menu = false; onLock() }, leadingIcon = { Icon(Icons.Default.Lock, null) })
                    DropdownMenuItem({ Text(stringResource(R.string.duplicate)) }, { menu = false; onDuplicate() }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) })
                    DropdownMenuItem({ Text(stringResource(R.string.move_up)) }, { menu = false; onUp() }, leadingIcon = { Icon(Icons.Default.ArrowUpward, null) })
                    DropdownMenuItem({ Text(stringResource(R.string.move_down)) }, { menu = false; onDown() }, leadingIcon = { Icon(Icons.Default.ArrowDownward, null) })
                    DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { menu = false; onDelete() }, leadingIcon = { Icon(Icons.Default.Delete, null) })
                }
            }
        }
    }
}

@Composable
private fun Box0(content: @Composable () -> Unit) = androidx.compose.foundation.layout.Box { content() }

@Composable
fun profileSubtitle(p: Profile): String {
    val parts = mutableListOf<String>()
    parts += summary(p.mode, p.apps.size, p.categories.map { com.avi.mikud.ui.components.categoryLabel(it) }, p.websites.size)
    if (p.useSchedule) parts += scheduleSummary(p.schedule)
    p.usageLimit?.let { parts += stringResource(R.string.limit_summary, it.minutes, periodLabel(it.period)) }
    p.openLimit?.let { parts += stringResource(R.string.opens_summary, it.opens, periodLabel(it.period)) }
    if (!p.useSchedule && p.usageLimit == null && p.openLimit == null) parts += stringResource(R.string.always_on)
    return parts.joinToString(" · ")
}
