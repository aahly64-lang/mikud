package com.avi.mikud.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.db.FocusDao
import com.avi.mikud.data.db.GoalEntity
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.data.db.MoodEntity
import com.avi.mikud.data.db.UsageDao
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.Goal
import com.avi.mikud.domain.model.GoalType
import com.avi.mikud.ui.components.ChipChoice
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.categoryLabel
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.util.AppJson
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class GoalProgress(val goal: Goal, val today: Long, val met: Boolean, val streak: Int, val best: Int)

@HiltViewModel
class GoalsViewModel @Inject constructor(
    private val misc: MiscDao,
    private val usageDao: UsageDao,
    private val usage: UsageRepository,
    private val focus: FocusDao,
    private val rules: RuleStore,
    private val apps: AppsRepository,
) : ViewModel() {
    val progress = MutableStateFlow<List<GoalProgress>>(emptyList())
    val moods = misc.observeMoods(LocalDate.now().minusDays(13).toString())

    fun load() = viewModelScope.launch { progress.value = withContext(Dispatchers.IO) { compute() } }

    private suspend fun compute(): List<GoalProgress> {
        val goals = misc.goals().mapNotNull { e -> runCatching { AppJson.decodeFromString(Goal.serializer(), e.json).copy(id = e.id) }.getOrNull() }
        if (goals.isEmpty()) return emptyList()
        val snap = rules.awaitLoaded()
        val st = rules.engineState(snap = snap)
        val cal = st.calendar
        val today = Periods.logicalDate(st.now, cal)
        val excluded = apps.protectedPackages + snap.settings.statsExcluded
        val rows = usageDao.range(today.minusDays(60).toString(), today.minusDays(1).toString()).groupBy { it.date }
        val live = usage.summarize(Periods.dayStartOf(today, cal), st.now, st.now)
        val focusRows = focus.range(Periods.dayStartOf(today.minusDays(60), cal), st.now + 1)
        fun valueFor(g: Goal, date: LocalDate): Long? {
            if (g.type == GoalType.FOCUS_SESSIONS) {
                val f = Periods.dayStartOf(date, cal); val t = Periods.dayStartOf(date.plusDays(1), cal)
                return focusRows.count { it.startedAt in f until t && it.kind == "POMODORO" }.toLong()
            }
            val perApp: Map<String, Long> = if (date == today) live.perApp.mapValues { it.value.foregroundMs }
                else rows[date.toString()]?.associate { it.pkg to it.foregroundMs } ?: return null
            val filtered = perApp.filterKeys { it !in excluded }
            return when (g.type) {
                GoalType.TOTAL_SCREEN_TIME -> filtered.values.sum()
                GoalType.CATEGORY_TIME -> filtered.filterKeys { apps.categoryOf(it) == g.category }.values.sum()
                GoalType.APP_TIME -> filtered[g.packageName] ?: 0
                GoalType.FOCUS_SESSIONS -> 0
            }
        }
        fun met(g: Goal, v: Long) = if (g.type == GoalType.FOCUS_SESSIONS) v >= g.target else v <= g.target * 60_000L
        return goals.map { g ->
            val tv = valueFor(g, today) ?: 0
            var streak = 0; var best = 0; var run = 0
            var d = today.minusDays(60)
            while (d.isBefore(today)) {
                val v = valueFor(g, d)
                if (v != null && met(g, v)) { run++; best = maxOf(best, run) } else run = 0
                d = d.plusDays(1)
            }
            streak = run
            GoalProgress(g, tv, met(g, tv), streak, best)
        }
    }

    fun add(g: Goal) = viewModelScope.launch { misc.insertGoal(GoalEntity(json = AppJson.encodeToString(Goal.serializer(), g))); load() }
    fun delete(g: Goal) = viewModelScope.launch { misc.deleteGoal(g.id); load() }
    fun setMood(mood: Int) = viewModelScope.launch { misc.setMood(MoodEntity(LocalDate.now(ZoneId.systemDefault()).toString(), mood)) }
}

@Composable
fun GoalsSummaryCard(onOpen: () -> Unit, vm: GoalsViewModel = hiltViewModel()) {
    val list by vm.progress.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.load() }
    SectionCard(Modifier.clickable(onClick = onOpen), title = stringResource(R.string.goals)) {
        if (list.isEmpty()) Text(stringResource(R.string.goals_empty_hint), style = MaterialTheme.typography.bodySmall)
        list.forEach { GoalRow(it) }
    }
}

@Composable
private fun goalTitle(g: Goal): String = when (g.type) {
    GoalType.TOTAL_SCREEN_TIME -> stringResource(R.string.goal_total, g.target)
    GoalType.CATEGORY_TIME -> stringResource(R.string.goal_category, g.category?.let { categoryLabel(it) } ?: "", g.target)
    GoalType.APP_TIME -> stringResource(R.string.goal_app, g.packageName ?: "", g.target)
    GoalType.FOCUS_SESSIONS -> stringResource(R.string.goal_focus, g.target)
}

@Composable
private fun GoalRow(p: GoalProgress, onDelete: (() -> Unit)? = null) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row {
            Text(goalTitle(p.goal), Modifier.weight(1f))
            if (onDelete != null) IconButton(onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
        }
        val frac = if (p.goal.type == GoalType.FOCUS_SESSIONS) p.today.toFloat() / p.goal.target.coerceAtLeast(1)
            else p.today.toFloat() / (p.goal.target * 60_000f).coerceAtLeast(1f)
        LinearProgressIndicator(progress = { frac.coerceIn(0f, 1f) }, Modifier.fillMaxWidth(),
            color = if (p.met) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error)
        Text(
            (if (p.goal.type == GoalType.FOCUS_SESSIONS) stringResource(R.string.goal_today_count, p.today) else stringResource(R.string.goal_today_time, formatDuration(p.today))) +
                " · " + stringResource(R.string.goal_streak, p.streak, p.best),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun GoalsScreen(onBack: () -> Unit, vm: GoalsViewModel = hiltViewModel()) {
    val list by vm.progress.collectAsStateWithLifecycle()
    val moods by vm.moods.collectAsStateWithLifecycle(emptyList())
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.load() }
    var adding by remember { mutableStateOf(false) }
    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.goals), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            SectionCard(title = stringResource(R.string.my_goals)) {
                if (list.isEmpty()) Text(stringResource(R.string.goals_empty_hint), style = MaterialTheme.typography.bodySmall)
                list.forEach { p -> GoalRow(p) { vm.delete(p.goal) } }
                Spacer(Modifier.height(8.dp))
                Button({ adding = true }) { Text(stringResource(R.string.add_goal)) }
            }
            SectionCard(title = stringResource(R.string.mood_today)) {
                Text(stringResource(R.string.mood_hint), style = MaterialTheme.typography.bodySmall)
                val today = LocalDate.now().toString()
                val cur = moods.find { it.date == today }?.mood
                val faces = listOf("😞", "🙁", "😐", "🙂", "😄")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    faces.forEachIndexed { i, f -> FilterChip(cur == i + 1, { vm.setMood(i + 1) }, { Text(f, style = MaterialTheme.typography.titleLarge) }) }
                }
                if (moods.isNotEmpty()) Text(moods.joinToString(" ") { faces.getOrElse(it.mood - 1) { "" } }, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    if (adding) AddGoalDialog(onDismiss = { adding = false }) { vm.add(it); adding = false }
}

@Composable
private fun AddGoalDialog(onDismiss: () -> Unit, onAdd: (Goal) -> Unit) {
    var type by remember { mutableStateOf(GoalType.TOTAL_SCREEN_TIME) }
    var target by remember { mutableStateOf("120") }
    var cat by remember { mutableStateOf(AppCategory.SOCIAL) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_goal)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipChoice(listOf(GoalType.TOTAL_SCREEN_TIME, GoalType.CATEGORY_TIME, GoalType.FOCUS_SESSIONS), type, {
                    stringResource(when (it) { GoalType.TOTAL_SCREEN_TIME -> R.string.gt_total; GoalType.CATEGORY_TIME -> R.string.gt_category; else -> R.string.gt_focus })
                }) { type = it; target = if (it == GoalType.FOCUS_SESSIONS) "4" else if (it == GoalType.CATEGORY_TIME) "30" else "120" }
                if (type == GoalType.CATEGORY_TIME) ChipChoice(AppCategory.entries.filter { it != AppCategory.SYSTEM }, cat, { categoryLabel(it) }) { cat = it }
                OutlinedTextField(target, { target = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(if (type == GoalType.FOCUS_SESSIONS) R.string.goal_sessions_per_day else R.string.goal_max_minutes)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = { TextButton({ target.toIntOrNull()?.takeIf { it > 0 }?.let { onAdd(Goal(type = type, target = it, category = if (type == GoalType.CATEGORY_TIME) cat else null)) } }) { Text(stringResource(R.string.add)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}
