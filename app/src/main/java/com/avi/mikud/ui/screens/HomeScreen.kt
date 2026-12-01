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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.engine.Pomodoro
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.PomodoroPhase
import com.avi.mikud.domain.model.PomodoroPhaseType
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.ui.components.AppIcon
import com.avi.mikud.ui.components.ColorDot
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.nav.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ActiveProfile(val profile: Profile, val until: Long?)
data class Budget(val profile: Profile, val usedMs: Long, val limitMs: Long)

data class HomeState(
    val loaded: Boolean = false,
    val profiles: List<com.avi.mikud.domain.model.Profile> = emptyList(),
    val quickEndsAt: Long? = null,
    val quickActive: Boolean = false,
    val active: List<ActiveProfile> = emptyList(),
    val strictActive: Boolean = false,
    val strictUntil: Long? = null,
    val pomodoro: PomodoroPhase? = null,
    val todayMs: Long = 0,
    val yesterdaySameTimeMs: Long = 0,
    val topApps: List<Pair<String, Long>> = emptyList(),
    val budgets: List<Budget> = emptyList(),
    val serviceOn: Boolean = true,
    val usageAccess: Boolean = true,
    val blockedToday: Int = 0,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val rules: RuleStore,
    val apps: AppsRepository,
    private val usage: UsageRepository,
    private val perms: PermissionChecker,
    private val events: com.avi.mikud.data.db.EventDao,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state.asStateFlow()

    init {
        viewModelScope.launch { rules.snapshot.collect { refresh() } }
        viewModelScope.launch { while (true) { delay(30_000); refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            val s = withContext(Dispatchers.IO) { compute() }
            _state.value = s
        }
    }

    private suspend fun compute(): HomeState {
        val snap = rules.snapshot.value
        if (!snap.loaded) return HomeState()
        val st = rules.engineState(snap = snap)
        val now = st.now
        val e = rules.engine
        val usageOk = perms.usageAccess()
        val qb = snap.quickBlock?.takeIf { e.quickBlockActive(it, now) }
        val active = snap.profiles.filter { e.isProfileBlocking(it, st) }.map { ActiveProfile(it, e.profileUntil(it, st)) }
        var today = 0L; var yest = 0L; var top = emptyList<Pair<String, Long>>(); val budgets = mutableListOf<Budget>()
        if (usageOk) {
            val dayStart = Periods.start(LimitPeriod.DAY, now, st.calendar)
            val excluded = apps.protectedPackages + snap.settings.statsExcluded
            val sum = usage.summarize(dayStart, now, now)
            today = sum.totalMs(excluded)
            val yStart = Periods.start(LimitPeriod.DAY, dayStart - 1, st.calendar)
            yest = usage.summarize(yStart, yStart + (now - dayStart), now).totalMs(excluded)
            top = sum.perApp.filterKeys { it !in excluded }.map { it.key to it.value.foregroundMs }.sortedByDescending { it.second }.take(5)
            for (p in snap.profiles.filter { it.enabled && it.usageLimit != null }) {
                val ul = p.usageLimit!!
                val u = st.usage.usageMs(ul.period)
                val targets = u.keys.filter { pkg ->
                    pkg !in st.protectedPackages && pkg !in st.essentialApps &&
                        (if (p.mode == com.avi.mikud.domain.model.ListMode.BLOCKLIST) pkg in p.apps || st.categoryOf(pkg) in p.categories
                        else !(pkg in p.apps || st.categoryOf(pkg) in p.categories))
                }
                val used = if (ul.perApp) targets.maxOfOrNull { u[it] ?: 0 } ?: 0 else targets.sumOf { u[it] ?: 0 }
                budgets += Budget(p, used, ul.minutes * 60_000L)
            }
        }
        val dayStart = Periods.start(LimitPeriod.DAY, now, st.calendar)
        val blocked = events.count("APP", dayStart, now + 1) + events.count("WEB", dayStart, now + 1)
        return HomeState(
            loaded = true,
            quickEndsAt = qb?.endsAt, quickActive = qb != null,
            active = active,
            profiles = snap.profiles,
            strictActive = e.strictActive(snap.strict, now), strictUntil = snap.strict.until,
            pomodoro = snap.pomodoro?.let { Pomodoro.phaseAt(it, now) },
            todayMs = today, yesterdaySameTimeMs = yest, topApps = top, budgets = budgets,
            serviceOn = perms.accessibility(), usageAccess = usageOk, blockedToday = blocked,
        )
    }
}

@Composable
fun HomeScreen(go: (String) -> Unit, vm: HomeViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
            val today = remember(now / 3_600_000) {
                java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM"))
            }
            Text(today, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        }

        if (s.loaded && (!s.serviceOn || !s.usageAccess)) {
            Card(Modifier.fillMaxWidth().clickable { go(Routes.PERMISSIONS) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(stringResource(if (!s.serviceOn) R.string.home_service_off else R.string.home_usage_off),
                            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text(stringResource(R.string.home_fix_permissions), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        // Profiles first: open one or create one.
        if (s.loaded) HomeProfilesCard(s, go)

        // Status
        val blocking = s.quickActive || s.active.isNotEmpty() || s.pomodoro?.type == PomodoroPhaseType.WORK
        // Active block: inverse "ink" card, the first thing the eye meets (design kit).
        val cs = MaterialTheme.colorScheme
        Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(
            containerColor = if (blocking) cs.inverseSurface else cs.surfaceContainer,
            contentColor = if (blocking) cs.inverseOnSurface else cs.onSurface)) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Block, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(if (blocking) R.string.home_blocking_on else R.string.home_blocking_off), style = MaterialTheme.typography.titleLarge)
                }
                if (s.quickActive) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.home_quick_active), style = MaterialTheme.typography.bodyLarge)
                    s.quickEndsAt?.let { Text(formatDuration(it - now, seconds = true), style = MaterialTheme.typography.displaySmall) }
                        ?: Text(stringResource(R.string.until_stopped))
                }
                s.pomodoro?.let { p ->
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(if (p.type == PomodoroPhaseType.WORK) R.string.focus_work else R.string.focus_break) + " · " + formatDuration(p.endsAt - now, seconds = true))
                }
                s.active.forEach { a ->
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ColorDot(a.profile.color)
                        Spacer(Modifier.width(8.dp))
                        Text("${a.profile.emoji} ${a.profile.name}", Modifier.weight(1f))
                        Text(a.until?.let { stringResource(R.string.until_time, formatTime(it)) } ?: stringResource(R.string.no_end), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { go(Routes.QUICK) }, Modifier.weight(1f),
                        colors = if (blocking) ButtonDefaults.buttonColors(containerColor = cs.inverseOnSurface, contentColor = cs.inverseSurface) else ButtonDefaults.buttonColors(),
                    ) { Text(stringResource(if (s.quickActive) R.string.home_manage_quick else R.string.home_quick_block)) }
                    FilledTonalButton(onClick = { go(Routes.FOCUS) }, Modifier.weight(1f),
                        colors = if (blocking) ButtonDefaults.filledTonalButtonColors(containerColor = cs.inverseOnSurface.copy(alpha = 0.14f), contentColor = cs.inverseOnSurface) else ButtonDefaults.filledTonalButtonColors(),
                    ) {
                        Icon(Icons.Default.Timer, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.home_pomodoro))
                    }
                }
            }
        }

        // Trusted person: easy to find, says whether early release is possible.
        if (s.loaded) FamilyEntryCard(go)

        // Screen time
        if (s.usageAccess) SectionCard(title = stringResource(R.string.home_screen_time_today)) {
            Text(formatDuration(s.todayMs), style = MaterialTheme.typography.displaySmall)
            val diff = s.todayMs - s.yesterdaySameTimeMs
            Text(
                if (diff >= 0) stringResource(R.string.home_more_than_yesterday, formatDuration(diff))
                else stringResource(R.string.home_less_than_yesterday, formatDuration(-diff)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(R.string.home_blocked_today, s.blockedToday), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.topApps.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                val max = s.topApps.first().second.coerceAtLeast(1)
                s.topApps.forEach { (pkg, ms) ->
                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(vm.apps, pkg, 28.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row { Text(vm.apps.label(pkg), Modifier.weight(1f), maxLines = 1); Text(formatDuration(ms), style = MaterialTheme.typography.bodySmall) }
                            LinearProgressIndicator(progress = { ms.toFloat() / max }, Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                }
            }
        }

        // Strict
        AdultFilterCard(full = false)
        SectionCard(Modifier.clickable { go(Routes.STRICT) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, null, tint = if (s.strictActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.strict_mode), style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (s.strictActive) s.strictUntil?.let { stringResource(R.string.strict_on_until, formatTime(it)) } ?: stringResource(R.string.strict_on_no_end)
                        else stringResource(R.string.strict_off_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        if (s.budgets.isNotEmpty()) SectionCard(title = stringResource(R.string.home_budgets)) {
            s.budgets.forEach { b ->
                val left = (b.limitMs - b.usedMs).coerceAtLeast(0)
                Text("${b.profile.emoji} ${b.profile.name}")
                LinearProgressIndicator(progress = { (b.usedMs.toFloat() / b.limitMs).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 4.dp))
                Text(stringResource(R.string.home_budget_left, formatDuration(left)), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
            }
        }

        GoalsSummaryCard(onOpen = { go(Routes.GOALS) })
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun HomeProfilesCard(s: HomeState, go: (String) -> Unit) {
    val activeIds = s.active.map { it.profile.id }.toSet()
    val cs = MaterialTheme.colorScheme
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tab_profiles), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (s.profiles.isNotEmpty()) TextButton(onClick = { go(Routes.PROFILES) }) { Text(stringResource(R.string.home_all_profiles, s.profiles.size)) }
        }
        if (s.profiles.isEmpty()) {
            SectionCard {
                Text(stringResource(R.string.home_profiles_empty), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(Template.entries.size) { i ->
                        val t = Template.entries[i]
                        androidx.compose.material3.AssistChip(onClick = { go(Routes.editor(0, t.name)) }, label = { Text(t.emoji + " " + stringResource(t.nameRes)) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { go(Routes.editor(0)) }) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.new_profile))
                }
            }
            return@Column
        }
        val list = s.profiles.sortedBy { it.sortOrder }
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list.size) { i ->
                val p = list[i]
                val on = p.id in activeIds
                Card(
                    Modifier.width(128.dp).clickable { go(Routes.editor(p.id)) },
                    colors = CardDefaults.cardColors(
                        containerColor = if (on) cs.primaryContainer else cs.surfaceContainer,
                        contentColor = if (on) cs.onPrimaryContainer else cs.onSurface,
                    ),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ColorDot(p.color, 10.dp)
                            Spacer(Modifier.weight(1f))
                            if (p.emoji.isNotBlank()) Text(p.emoji)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(
                            stringResource(when { !p.enabled -> R.string.home_profile_off; on -> R.string.home_profile_blocking; else -> R.string.home_profile_waiting }),
                            style = MaterialTheme.typography.labelMedium, maxLines = 1,
                            color = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        )
                    }
                }
            }
            item {
                Card(
                    Modifier.width(96.dp).clickable { go(Routes.editor(0)) },
                    colors = CardDefaults.cardColors(containerColor = cs.surface),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, cs.outlineVariant),
                ) {
                    Column(Modifier.padding(14.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Add, null, tint = cs.primary)
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.new_profile), style = MaterialTheme.typography.labelMedium, color = cs.primary, maxLines = 2,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
    }
}
