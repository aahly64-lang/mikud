package com.avi.mikud.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppUsage
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.InstalledApp
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.DecisionType
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.ui.components.AppIcon
import com.avi.mikud.ui.components.ChipChoice
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SwitchRow
import com.avi.mikud.ui.components.categoryLabel
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.ui.components.formatTime
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class AppRow(val app: InstalledApp, val today: AppUsage?, val week: AppUsage?, val blocked: Boolean, val profiles: List<String>)

enum class AppSort { USAGE, NAME, OPENS }

@HiltViewModel
class AppsViewModel @Inject constructor(
    val apps: AppsRepository,
    private val usage: UsageRepository,
    private val rules: RuleStore,
    private val store: StateStore,
) : ViewModel() {
    val rows = MutableStateFlow<List<AppRow>>(emptyList())
    val settings = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init { viewModelScope.launch { apps.refresh(); load() } }

    fun load() = viewModelScope.launch {
        rows.value = withContext(Dispatchers.IO) {
            val snap = rules.awaitLoaded()
            val st = rules.engineState(snap = snap)
            val day = usage.summarize(Periods.start(LimitPeriod.DAY, st.now, st.calendar), st.now, st.now)
            val week = usage.summarize(Periods.start(LimitPeriod.WEEK, st.now, st.calendar), st.now, st.now)
            apps.apps.value.map { a ->
                val d = rules.engine.evaluateApp(a.packageName, st)
                val inProfiles = snap.profiles.filter { p ->
                    a.packageName in p.apps || a.category in p.categories || p.mode == com.avi.mikud.domain.model.ListMode.ALLOWLIST
                }.map { it.name }
                AppRow(a, day.perApp[a.packageName], week.perApp[a.packageName], d.type == DecisionType.BLOCK, inProfiles)
            }
        }
    }

    fun setCategory(pkg: String, c: AppCategory?) = viewModelScope.launch { apps.setCategory(pkg, c); load() }
    fun setExcluded(pkg: String, excluded: Boolean) = viewModelScope.launch {
        store.updateSettings { it.copy(statsExcluded = if (excluded) it.statsExcluded + pkg else it.statsExcluded - pkg) }
    }
}

@Composable
fun AppsScreen(onBack: () -> Unit, vm: AppsViewModel = hiltViewModel()) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(AppSort.USAGE) }
    var filter by remember { mutableStateOf<AppCategory?>(null) }
    var selected by remember { mutableStateOf<AppRow?>(null) }
    val list = rows.filter { (filter == null || it.app.category == filter) && (query.isBlank() || it.app.label.contains(query, true)) }
        .let { l -> when (sort) {
            AppSort.USAGE -> l.sortedByDescending { it.today?.foregroundMs ?: 0 }
            AppSort.NAME -> l.sortedBy { it.app.label.lowercase() }
            AppSort.OPENS -> l.sortedByDescending { it.today?.opens ?: 0 }
        } }

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.manage_apps), onBack) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.search_apps)) }, singleLine = true)
                    ChipChoice(AppSort.entries.toList(), sort, { stringResource(when (it) { AppSort.USAGE -> R.string.sort_usage; AppSort.NAME -> R.string.sort_name; AppSort.OPENS -> R.string.sort_opens }) }) { sort = it }
                    ChipChoice(listOf<AppCategory?>(null) + AppCategory.entries, filter, { it?.let { c -> categoryLabel(c) } ?: stringResource(R.string.all) }) { filter = it }
                }
            }
            items(list, key = { it.app.packageName }) { r ->
                Row(Modifier.fillMaxWidth().clickable { selected = r }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(vm.apps, r.app.packageName)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.app.label)
                        Text(categoryLabel(r.app.category) + " · " + formatDuration(r.today?.foregroundMs ?: 0) + " · " + stringResource(R.string.n_opens, r.today?.opens ?: 0),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (r.blocked) Text(stringResource(R.string.blocked), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    selected?.let { r ->
        var cat by remember(r) { mutableStateOf(r.app.category) }
        AlertDialog(onDismissRequest = { selected = null },
            title = { Text(r.app.label) },
            text = { Column {
                Text(r.app.packageName, style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.app_today, formatDuration(r.today?.foregroundMs ?: 0), r.today?.opens ?: 0))
                Text(stringResource(R.string.app_week, formatDuration(r.week?.foregroundMs ?: 0), r.week?.opens ?: 0))
                r.today?.lastUsed?.takeIf { it > 0 }?.let { Text(stringResource(R.string.last_used, formatTime(it))) }
                Text(stringResource(R.string.in_profiles, r.profiles.joinToString().ifEmpty { "—" }))
                Text(stringResource(if (r.blocked) R.string.blocked_now else R.string.not_blocked_now))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.category), style = MaterialTheme.typography.titleSmall)
                ChipChoice(AppCategory.entries.toList(), cat, { categoryLabel(it) }) { cat = it; vm.setCategory(r.app.packageName, it) }
                SwitchRow(stringResource(R.string.exclude_from_stats), settings?.statsExcluded?.contains(r.app.packageName) == true) { vm.setExcluded(r.app.packageName, it) }
            } },
            confirmButton = { TextButton({ selected = null }) { Text(stringResource(R.string.ok)) } })
    }
}
