package com.avi.mikud.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.data.repo.ProfileRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.domain.engine.WebRules
import com.avi.mikud.domain.model.Combine
import com.avi.mikud.domain.model.ContentRule
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.ListMode
import com.avi.mikud.domain.model.OpenLimit
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.Schedule
import com.avi.mikud.domain.model.TimeRange
import com.avi.mikud.domain.model.UsageLimit
import com.avi.mikud.ui.components.AppIcon
import com.avi.mikud.ui.components.AppPickerDialog
import com.avi.mikud.ui.components.ChipChoice
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.SwitchRow
import com.avi.mikud.ui.components.TimePickDialog
import com.avi.mikud.ui.components.categoryEmoji
import com.avi.mikud.ui.components.categoryLabel
import com.avi.mikud.ui.components.rememberActionResultHandler
import com.avi.mikud.ui.theme.ProfileColors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class EditorViewModel @Inject constructor(
    handle: SavedStateHandle,
    @ApplicationContext ctx: Context,
    private val repo: ProfileRepository,
    private val control: ControlRepository,
    private val rules: RuleStore,
    val apps: AppsRepository,
    val tracker: com.avi.mikud.data.system.ContextTracker,
    val perms: com.avi.mikud.data.system.PermissionChecker,
) : ViewModel() {
    private val id: Long = handle.get<Long>("id") ?: 0L
    val draft = MutableStateFlow<Profile?>(null)
    var original: Profile? = null
        private set

    init {
        viewModelScope.launch {
            val p = if (id != 0L) repo.get(id) else {
                val t = handle.get<String>("template")?.let { runCatching { Template.valueOf(it) }.getOrNull() }
                t?.build(ctx) ?: Profile(name = "")
            }
            original = if (id != 0L) p else null
            draft.value = p ?: Profile(name = "")
        }
    }

    val locked: Boolean get() = original?.let { o ->
        val st = rules.engineState()
        rules.engine.profileLocked(o, st) || rules.engine.guard(com.avi.mikud.domain.engine.BlockingEngine.Action.EDIT_PROFILE_WEAKER, st, o) != null
    } == true

    fun update(f: (Profile) -> Profile) { draft.value = draft.value?.let(f) }

    fun save(onResult: (ActionResult) -> Unit) = viewModelScope.launch {
        val p = draft.value ?: return@launch
        onResult(control.saveProfile(p.copy(name = p.name.trim())))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileEditorScreen(onBack: () -> Unit, vm: EditorViewModel = hiltViewModel()) {
    val draft by vm.draft.collectAsStateWithLifecycle()
    val p = draft ?: return
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var picker by remember { mutableStateOf(false) }
    val emojis = listOf("🎯", "💼", "📚", "🌙", "🏃", "👨‍👩‍👧", "🌿", "☀️", "🏖️", "⏳", "🎮", "📵", "🧘", "🚗", "🕍", "💡")

    if (picker) AppPickerDialog(vm.apps, stringResource(if (p.mode == ListMode.BLOCKLIST) R.string.choose_blocked else R.string.choose_allowed),
        p.apps, p.categories, showCategories = false, onDismiss = { picker = false }) { a, _ -> vm.update { it.copy(apps = a) }; picker = false }

    Scaffold(topBar = {
        ScreenTopBar(stringResource(if (p.id == 0L) R.string.new_profile else R.string.edit_profile), onBack) {
            TextButton(enabled = p.name.isNotBlank(), onClick = { vm.save { r -> if (r is ActionResult.Done) onBack() else handle(r) } }) { Text(stringResource(R.string.save)) }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (vm.locked) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Text(stringResource(R.string.editor_locked_hint), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
            SectionCard {
                OutlinedTextField(p.name, { v -> vm.update { it.copy(name = v.take(40)) } }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.profile_name)) }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(p.description, { v -> vm.update { it.copy(description = v.take(200)) } }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.description)) })
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    emojis.forEach { e -> FilterChip(p.emoji == e, { vm.update { it.copy(emoji = e) } }, { Text(e) }) }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProfileColors.forEach { c ->
                        Box(Modifier.size(32.dp).clip(CircleShape).background(Color(c))
                            .border(if (p.color == c) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable { vm.update { it.copy(color = c) } })
                    }
                }
            }

            SectionCard(title = stringResource(R.string.what_to_block)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(p.mode == ListMode.BLOCKLIST, { vm.update { it.copy(mode = ListMode.BLOCKLIST) } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.mode_blocklist)) }
                    SegmentedButton(p.mode == ListMode.ALLOWLIST, { vm.update { it.copy(mode = ListMode.ALLOWLIST) } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.mode_allowlist)) }
                }
                Text(stringResource(if (p.mode == ListMode.BLOCKLIST) R.string.mode_blocklist_hint else R.string.mode_allowlist_hint),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                Text(stringResource(R.string.block_by_explain), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 6.dp))
                var byTab by rememberSaveable { mutableIntStateOf(if (p.categories.isEmpty() && p.apps.isNotEmpty()) 1 else 0) }
                androidx.compose.material3.TabRow(selectedTabIndex = byTab) {
                    androidx.compose.material3.Tab(byTab == 0, { byTab = 0 }, text = { Text(stringResource(R.string.by_category, p.categories.size)) })
                    androidx.compose.material3.Tab(byTab == 1, { byTab = 1 }, text = { Text(stringResource(R.string.by_app, p.apps.size)) })
                }
                Spacer(Modifier.height(8.dp))
                if (byTab == 0) {
                    val installed by vm.apps.apps.collectAsState()
                    val counts = installed.filter { it.packageName !in vm.apps.protectedPackages }.groupingBy { it.category }.eachCount()
                    Text(stringResource(R.string.by_category_hint), style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.avi.mikud.domain.model.AppCategory.entries.forEach { c ->
                            val on = c in p.categories
                            androidx.compose.material3.FilterChip(on, { vm.update { it.copy(categories = if (on) it.categories - c else it.categories + c) } },
                                { Text(categoryEmoji(c) + " " + categoryLabel(c) + (counts[c]?.let { " ($it)" } ?: "")) },
                                leadingIcon = if (on) ({ Icon(Icons.Default.Check, null, Modifier.size(16.dp)) }) else null)
                        }
                    }
                } else {
                    Text(stringResource(R.string.by_app_hint), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton({ picker = true }, Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text(stringResource(if (p.mode == ListMode.BLOCKLIST) R.string.choose_blocked else R.string.choose_allowed))
                    }
                    if (p.apps.isEmpty()) Text(stringResource(R.string.by_app_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    p.apps.take(30).forEach { pkg ->
                        Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(vm.apps, pkg, 24.dp); Spacer(Modifier.width(8.dp)); Text(vm.apps.label(pkg), Modifier.weight(1f))
                            IconButton({ vm.update { it.copy(apps = it.apps - pkg) } }) { Icon(Icons.Default.Close, stringResource(R.string.remove)) }
                        }
                    }
                    if (p.apps.size > 30) Text("+${p.apps.size - 30}")
                }
            }

            WebsitesCard(p) { f -> vm.update(f) }

            SectionCard(title = stringResource(R.string.when_to_block)) {
                SwitchRow(stringResource(R.string.use_schedule), p.useSchedule) { v -> vm.update { it.copy(useSchedule = v) } }
                if (p.useSchedule) ScheduleEditor(p.schedule) { s -> vm.update { it.copy(schedule = s) } }
                SwitchRow(stringResource(R.string.usage_limit), p.usageLimit != null, stringResource(R.string.usage_limit_hint)) { v ->
                    vm.update { it.copy(usageLimit = if (v) UsageLimit(30) else null) }
                }
                p.usageLimit?.let { ul ->
                    NumberAndPeriod(ul.minutes, stringResource(R.string.minutes), ul.period) { m, per -> vm.update { it.copy(usageLimit = ul.copy(minutes = m, period = per)) } }
                    SwitchRow(stringResource(R.string.per_app_budget), ul.perApp, stringResource(R.string.per_app_budget_hint)) { v -> vm.update { it.copy(usageLimit = ul.copy(perApp = v)) } }
                }
                SwitchRow(stringResource(R.string.open_limit), p.openLimit != null, stringResource(R.string.open_limit_hint)) { v ->
                    vm.update { it.copy(openLimit = if (v) OpenLimit(10) else null) }
                }
                p.openLimit?.let { ol ->
                    NumberAndPeriod(ol.opens, stringResource(R.string.opens), ol.period) { n, per -> vm.update { it.copy(openLimit = ol.copy(opens = n, period = per)) } }
                }
                if (p.useSchedule && (p.usageLimit != null || p.openLimit != null)) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.combine_title), style = MaterialTheme.typography.titleSmall)
                    ChipChoice(Combine.entries.toList(), p.combine, { stringResource(if (it == Combine.AND) R.string.combine_and else R.string.combine_or) }) { c -> vm.update { it.copy(combine = c) } }
                }
                if (!p.useSchedule && p.usageLimit == null && p.openLimit == null) Text(stringResource(R.string.always_on_hint), style = MaterialTheme.typography.bodySmall)
            }

            WhereCard(p, vm) { f -> vm.update(f) }

            SectionCard(title = stringResource(R.string.extra_options)) {
                SwitchRow(stringResource(R.string.block_notifications), p.blockNotifications, stringResource(R.string.block_notifications_hint)) { v -> vm.update { it.copy(blockNotifications = v) } }
                SwitchRow(stringResource(R.string.block_unsupported_browsers), p.blockUnsupportedBrowsers, stringResource(R.string.block_unsupported_browsers_hint)) { v -> vm.update { it.copy(blockUnsupportedBrowsers = v) } }
                Text(stringResource(R.string.content_rules), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                Text(stringResource(R.string.content_rules_hint), style = MaterialTheme.typography.bodySmall)
                SwitchRow(stringResource(R.string.rule_yt_shorts), ContentRule.YOUTUBE_SHORTS in p.contentRules) { v ->
                    vm.update { it.copy(contentRules = if (v) it.contentRules + ContentRule.YOUTUBE_SHORTS else it.contentRules - ContentRule.YOUTUBE_SHORTS) } }
                SwitchRow(stringResource(R.string.rule_ig_reels), ContentRule.INSTAGRAM_REELS in p.contentRules) { v ->
                    vm.update { it.copy(contentRules = if (v) it.contentRules + ContentRule.INSTAGRAM_REELS else it.contentRules - ContentRule.INSTAGRAM_REELS) } }
            }
            Spacer(Modifier.height(8.dp))
            Button(enabled = p.name.isNotBlank(), onClick = { vm.save { r -> if (r is ActionResult.Done) onBack() else handle(r) } }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.save))
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebsitesCard(p: Profile, update: ((Profile) -> Profile) -> Unit) {
    var input by remember { mutableStateOf("") }
    SectionCard(title = stringResource(R.string.websites)) {
        Text(stringResource(R.string.websites_hint), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("example.com") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            TextButton(enabled = input.isNotBlank(), onClick = {
                val rules = input.split(',', '\n', ' ').map { WebRules.normalizeRule(it) }.filter { it.isNotEmpty() }
                update { it.copy(websites = (it.websites + rules).distinct()) }; input = ""
            }) { Text(stringResource(R.string.add)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            p.websites.forEach { w -> InputChip(true, { update { it.copy(websites = it.websites - w) } }, { Text(w) }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) }) }
        }
    }
}

@Composable
private fun NumberAndPeriod(value: Int, unit: String, period: LimitPeriod, onChange: (Int, LimitPeriod) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, { v -> text = v.filter(Char::isDigit).take(4); text.toIntOrNull()?.takeIf { it > 0 }?.let { onChange(it, period) } },
            Modifier.width(110.dp), label = { Text(unit) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Spacer(Modifier.width(8.dp))
        ChipChoice(LimitPeriod.entries.toList(), period, { periodLabel(it) }) { onChange(value, it) }
    }
}

@Composable
fun periodLabel(p: LimitPeriod) = stringResource(when (p) { LimitPeriod.HOUR -> R.string.per_hour; LimitPeriod.DAY -> R.string.per_day; LimitPeriod.WEEK -> R.string.per_week })

/** Days in display order (Sunday first for Hebrew/Israel). */
val WEEK_ORDER = listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)

fun dayShort(d: DayOfWeek): String = d.getDisplayName(TextStyle.SHORT, Locale.getDefault())

@Composable
fun scheduleSummary(s: Schedule): String {
    val days = when {
        s.dates.isNotEmpty() -> s.dates.joinToString()
        s.days == Schedule.ALL_DAYS -> stringResource(R.string.every_day)
        else -> WEEK_ORDER.filter { s.days and (1 shl (it.value - 1)) != 0 }.joinToString { dayShort(it) }
    }
    val times = if (s.ranges.isEmpty()) stringResource(R.string.all_day) else s.ranges.joinToString { it.label() }
    return "$days $times"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditor(s: Schedule, onChange: (Schedule) -> Unit) {
    var editRange by remember { mutableStateOf<Pair<Int, Boolean>?>(null) } // index, isStart
    var specificDates by remember { mutableStateOf(s.dates.isNotEmpty()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(!specificDates, { specificDates = false; onChange(s.copy(dates = emptyList())) }, { Text(stringResource(R.string.weekly)) })
            Spacer(Modifier.width(8.dp))
            FilterChip(specificDates, { specificDates = true }, { Text(stringResource(R.string.specific_dates)) })
        }
        if (!specificDates) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                WEEK_ORDER.forEach { d ->
                    val bit = 1 shl (d.value - 1)
                    FilterChip(s.days and bit != 0, { onChange(s.copy(days = s.days xor bit)) }, { Text(dayShort(d)) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton({ onChange(s.copy(days = Schedule.ALL_DAYS)) }) { Text(stringResource(R.string.every_day)) }
                TextButton({ onChange(s.copy(days = Schedule.SUN_TO_THU)) }) { Text(stringResource(R.string.sun_to_thu)) }
                TextButton({ onChange(s.copy(days = Schedule.FRI_SAT)) }) { Text(stringResource(R.string.weekend)) }
            }
        } else {
            DateListEditor(s.dates) { onChange(s.copy(dates = it)) }
        }
        Text(stringResource(R.string.time_ranges), style = MaterialTheme.typography.titleSmall)
        if (s.ranges.isEmpty()) Text(stringResource(R.string.all_day), style = MaterialTheme.typography.bodySmall)
        s.ranges.forEachIndexed { i, r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton({ editRange = i to true }) { Text(TimeRange.fmt(r.startMin)) }
                Text(" – ")
                OutlinedButton({ editRange = i to false }) { Text(TimeRange.fmt(r.endMin)) }
                if (r.crossesMidnight && r.startMin != r.endMin) Text(" " + stringResource(R.string.next_day), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.weight(1f))
                IconButton({ onChange(s.copy(ranges = s.ranges.filterIndexed { j, _ -> j != i })) }) { Icon(Icons.Default.Close, stringResource(R.string.remove)) }
            }
        }
        TextButton({ onChange(s.copy(ranges = s.ranges + TimeRange(9 * 60, 17 * 60))) }) { Text(stringResource(R.string.add_time_range)) }
        DateRangeRow(s, onChange)
    }
    editRange?.let { (i, isStart) ->
        val r = s.ranges.getOrNull(i) ?: return@let
        TimePickDialog(if (isStart) r.startMin else r.endMin, onDismiss = { editRange = null }) { m ->
            val nr = if (isStart) r.copy(startMin = m) else r.copy(endMin = m)
            onChange(s.copy(ranges = s.ranges.mapIndexed { j, x -> if (j == i) nr else x })); editRange = null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DateListEditor(dates: List<String>, onChange: (List<String>) -> Unit) {
    var input by remember { mutableStateOf(LocalDate.now().toString()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(input, { input = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.date_format_hint)) }, singleLine = true)
        TextButton({ runCatching { LocalDate.parse(input.trim()) }.getOrNull()?.let { onChange((dates + it.toString()).distinct().sorted()) } }) { Text(stringResource(R.string.add)) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        dates.forEach { d -> InputChip(true, { onChange(dates - d) }, { Text(d) }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) }) }
    }
}

@Composable
private fun DateRangeRow(s: Schedule, onChange: (Schedule) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) {
        Text(if (s.startDate == null && s.endDate == null) stringResource(R.string.date_range_any)
        else stringResource(R.string.date_range_value, s.startDate ?: "…", s.endDate ?: "…"))
    }
    if (open) {
        var from by remember { mutableStateOf(s.startDate ?: "") }
        var to by remember { mutableStateOf(s.endDate ?: "") }
        AlertDialog(onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.date_range)) },
            text = { Column {
                OutlinedTextField(from, { from = it }, label = { Text(stringResource(R.string.from_date)) }, singleLine = true)
                OutlinedTextField(to, { to = it }, label = { Text(stringResource(R.string.to_date)) }, singleLine = true)
                Text(stringResource(R.string.date_format_hint), style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { TextButton({
                fun parse(x: String) = x.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it).toString() }.getOrNull() }
                onChange(s.copy(startDate = parse(from), endDate = parse(to))); open = false
            }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton({ onChange(s.copy(startDate = null, endDate = null)); open = false }) { Text(stringResource(R.string.clear)) } })
    }
}
