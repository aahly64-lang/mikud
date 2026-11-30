package com.avi.mikud.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.db.EventDao
import com.avi.mikud.data.db.FocusDao
import com.avi.mikud.data.db.UsageDao
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.ui.components.AppIcon
import com.avi.mikud.ui.components.EmptyState
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.categoryEmoji
import com.avi.mikud.ui.components.categoryLabel
import com.avi.mikud.ui.components.formatDuration
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject

enum class StatsRange { DAY, WEEK, MONTH, YEAR }

data class StatsData(
    val range: StatsRange = StatsRange.DAY,
    val loaded: Boolean = false,
    val usageAccess: Boolean = true,
    val totalMs: Long = 0,
    val previousTotalMs: Long = 0,
    val perApp: List<Triple<String, Long, Int>> = emptyList(),
    val perCategory: List<Pair<AppCategory, Long>> = emptyList(),
    val hourly: LongArray = LongArray(24),
    val bars: List<Pair<String, Long>> = emptyList(),
    val opens: Int = 0,
    val unlocks: Int = 0,
    val blocked: Int = 0,
    val notificationsHidden: Int = 0,
    val longestSessionMs: Long = 0,
    val longestBreakMs: Long = 0,
    val focusSessions: Int = 0,
    val focusMinutes: Int = 0,
    val productiveMs: Long = 0,
    val neutralMs: Long = 0,
    val distractingMs: Long = 0,
    val dailyAverageMs: Long = 0,
)

private val PRODUCTIVE = setOf(AppCategory.WORK, AppCategory.EDUCATION)
private val DISTRACTING = setOf(AppCategory.SOCIAL, AppCategory.GAMES, AppCategory.ENTERTAINMENT, AppCategory.SHOPPING, AppCategory.NEWS)

@HiltViewModel
class StatsViewModel @Inject constructor(
    private val rules: RuleStore,
    private val usage: UsageRepository,
    private val usageDao: UsageDao,
    private val events: EventDao,
    private val focus: FocusDao,
    val apps: AppsRepository,
    private val perms: PermissionChecker,
) : ViewModel() {
    val state = MutableStateFlow(StatsData())

    fun load(range: StatsRange = state.value.range) {
        state.value = state.value.copy(range = range)
        viewModelScope.launch { state.value = withContext(Dispatchers.IO) { compute(range) } }
    }

    private suspend fun compute(range: StatsRange): StatsData {
        val snap = rules.awaitLoaded()
        val st = rules.engineState(snap = snap)
        val cal = st.calendar
        val now = st.now
        if (!perms.usageAccess()) return StatsData(range, true, usageAccess = false)
        val excluded = apps.protectedPackages + snap.settings.statsExcluded
        val today = Periods.logicalDate(now, cal)
        val days = when (range) { StatsRange.DAY -> 1L; StatsRange.WEEK -> 7L; StatsRange.MONTH -> 30L; StatsRange.YEAR -> 365L }
        val firstDay = today.minusDays(days - 1)
        val from = Periods.dayStartOf(firstDay, cal)

        // Today live from the system; earlier days from our own daily snapshots (Android keeps only a few days of events).
        val todaySum = usage.summarize(Periods.dayStartOf(today, cal), now, now)
        val perApp = HashMap<String, Pair<Long, Int>>()
        todaySum.perApp.forEach { (k, v) -> perApp[k] = v.foregroundMs to v.opens }
        val hourly = if (range == StatsRange.DAY) todaySum.hourly else LongArray(24)
        val byDate = LinkedHashMap<LocalDate, Long>()
        var d = firstDay
        while (!d.isAfter(today)) { byDate[d] = 0; d = d.plusDays(1) }
        byDate[today] = todaySum.totalMs(excluded)
        var unlocks = todaySum.unlocks
        var longestSession = todaySum.longestScreenSessionMs
        var longestBreak = todaySum.longestBreakMs
        if (range != StatsRange.DAY) {
            val rows = usageDao.range(firstDay.toString(), today.minusDays(1).toString())
            for (r in rows) {
                if (r.pkg in excluded) continue
                val cur = perApp[r.pkg] ?: (0L to 0)
                perApp[r.pkg] = (cur.first + r.foregroundMs) to (cur.second + r.opens)
                val date = LocalDate.parse(r.date)
                byDate[date] = (byDate[date] ?: 0) + r.foregroundMs
            }
            usageDao.deviceRange(firstDay.toString(), today.minusDays(1).toString()).forEach {
                unlocks += it.unlocks; longestSession = maxOf(longestSession, it.longestSessionMs); longestBreak = maxOf(longestBreak, it.longestBreakMs)
            }
        }
        val filtered = perApp.filterKeys { it !in excluded }
        val total = filtered.values.sumOf { it.first }
        val catMap = HashMap<AppCategory, Long>()
        filtered.forEach { (pkg, v) -> val c = apps.categoryOf(pkg); catMap[c] = (catMap[c] ?: 0) + v.first }

        // Previous period of equal length for comparison.
        val prevTotal = if (range == StatsRange.DAY) {
            val ys = Periods.dayStartOf(today.minusDays(1), cal)
            usage.summarize(ys, ys + (now - Periods.dayStartOf(today, cal)), now).totalMs(excluded)
        } else usageDao.sumByDate(firstDay.minusDays(days).toString(), firstDay.minusDays(1).toString()).sumOf { it.ms }

        val bars: List<Pair<String, Long>> = when (range) {
            StatsRange.DAY -> emptyList()
            StatsRange.WEEK, StatsRange.MONTH -> byDate.map { (date, ms) ->
                (if (range == StatsRange.WEEK) date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()) else date.dayOfMonth.toString()) to ms }
            StatsRange.YEAR -> byDate.entries.groupBy { it.key.withDayOfMonth(1) }.toSortedMap().map { (m, list) ->
                m.month.getDisplayName(TextStyle.NARROW, Locale.getDefault()) to list.sumOf { it.value } }
        }
        val focusRows = focus.range(from, now + 1)
        val trackedDays = byDate.values.count { it > 0 }.coerceAtLeast(1)
        return StatsData(
            range = range, loaded = true, totalMs = total, previousTotalMs = prevTotal,
            perApp = filtered.map { Triple(it.key, it.value.first, it.value.second) }.sortedByDescending { it.second }.take(30),
            perCategory = catMap.entries.map { it.key to it.value }.sortedByDescending { it.second },
            hourly = hourly, bars = bars,
            opens = filtered.values.sumOf { it.second }, unlocks = unlocks,
            blocked = events.count("APP", from, now + 1) + events.count("WEB", from, now + 1) + events.count("CONTENT", from, now + 1),
            notificationsHidden = events.count("NOTIFICATION", from, now + 1),
            longestSessionMs = longestSession, longestBreakMs = longestBreak,
            focusSessions = focusRows.size, focusMinutes = focusRows.sumOf { it.workMinutes },
            productiveMs = catMap.filterKeys { it in PRODUCTIVE }.values.sum(),
            distractingMs = catMap.filterKeys { it in DISTRACTING }.values.sum(),
            neutralMs = catMap.filterKeys { it !in PRODUCTIVE && it !in DISTRACTING }.values.sum(),
            dailyAverageMs = total / trackedDays,
        )
    }
}

@Composable
fun StatsScreen(vm: StatsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.load() }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(stringResource(R.string.tab_stats), style = MaterialTheme.typography.headlineMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val labels = listOf(R.string.range_day, R.string.range_week, R.string.range_month, R.string.range_year)
            StatsRange.entries.forEachIndexed { i, r ->
                SegmentedButton(s.range == r, { vm.load(r) }, SegmentedButtonDefaults.itemShape(i, 4)) { Text(stringResource(labels[i])) }
            }
        }
        if (!s.usageAccess) { EmptyState(stringResource(R.string.stats_need_usage)); return@Column }
        if (!s.loaded) return@Column
        // Hero card in the kit's inverse "ink" style, like the active-block card on the home screen.
        val cs = MaterialTheme.colorScheme
        androidx.compose.material3.Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = cs.inverseSurface, contentColor = cs.inverseOnSurface)) {
          Column(Modifier.padding(20.dp)) {
            Text(stringResource(R.string.screen_time), style = MaterialTheme.typography.labelLarge)
            Text(formatDuration(s.totalMs), style = MaterialTheme.typography.displaySmall)
            val diff = s.totalMs - s.previousTotalMs
            if (s.previousTotalMs > 0) Text(
                if (diff >= 0) stringResource(R.string.vs_previous_more, formatDuration(diff)) else stringResource(R.string.vs_previous_less, formatDuration(-diff)),
                style = MaterialTheme.typography.bodySmall)
            if (s.range != StatsRange.DAY) Text(stringResource(R.string.daily_average, formatDuration(s.dailyAverageMs)), style = MaterialTheme.typography.bodySmall)
            if (s.bars.isNotEmpty()) { Spacer(Modifier.height(12.dp)); BarChart(s.bars, cs.inversePrimary) }
          }
        }
        if (s.range == StatsRange.DAY) SectionCard(title = stringResource(R.string.by_hour)) { HourHeatmap(s.hourly) }

        SectionCard(title = stringResource(R.string.usage_quality)) {
            val sum = (s.productiveMs + s.neutralMs + s.distractingMs).coerceAtLeast(1)
            Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
                if (s.productiveMs > 0) Box(Modifier.weight(s.productiveMs.toFloat() / sum).fillMaxSize().background(MaterialTheme.colorScheme.secondary))
                if (s.neutralMs > 0) Box(Modifier.weight(s.neutralMs.toFloat() / sum).fillMaxSize().background(MaterialTheme.colorScheme.outline))
                if (s.distractingMs > 0) Box(Modifier.weight(s.distractingMs.toFloat() / sum).fillMaxSize().background(MaterialTheme.colorScheme.tertiary))
            }
            Spacer(Modifier.height(8.dp))
            Legend(MaterialTheme.colorScheme.secondary, stringResource(R.string.productive), formatDuration(s.productiveMs))
            Legend(MaterialTheme.colorScheme.outline, stringResource(R.string.neutral), formatDuration(s.neutralMs))
            Legend(MaterialTheme.colorScheme.tertiary, stringResource(R.string.distracting), formatDuration(s.distractingMs))
        }

        SectionCard(title = stringResource(R.string.by_category)) {
            val max = s.perCategory.firstOrNull()?.second?.coerceAtLeast(1) ?: 1
            s.perCategory.forEach { (c, ms) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                    Text(categoryEmoji(c) + " " + categoryLabel(c), Modifier.weight(1f))
                    Text(formatDuration(ms), style = MaterialTheme.typography.bodySmall)
                }
                LinearProgressIndicator(progress = { ms.toFloat() / max }, Modifier.fillMaxWidth())
            }
        }

        SectionCard(title = stringResource(R.string.numbers)) {
            StatLine(stringResource(R.string.stat_opens), s.opens.toString())
            StatLine(stringResource(R.string.stat_unlocks), s.unlocks.toString())
            StatLine(stringResource(R.string.stat_blocked), s.blocked.toString())
            StatLine(stringResource(R.string.stat_notifications_hidden), s.notificationsHidden.toString())
            StatLine(stringResource(R.string.stat_longest_session), formatDuration(s.longestSessionMs))
            StatLine(stringResource(R.string.stat_longest_break), formatDuration(s.longestBreakMs))
            StatLine(stringResource(R.string.stat_focus_sessions), "${s.focusSessions} · ${s.focusMinutes} " + stringResource(R.string.minutes_short))
        }

        SectionCard(title = stringResource(R.string.by_app)) {
            if (s.perApp.isEmpty()) Text(stringResource(R.string.no_data_yet), style = MaterialTheme.typography.bodySmall)
            val max = s.perApp.firstOrNull()?.second?.coerceAtLeast(1) ?: 1
            s.perApp.forEach { (pkg, ms, opens) ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(vm.apps, pkg, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row { Text(vm.apps.label(pkg), Modifier.weight(1f), maxLines = 1); Text(formatDuration(ms), style = MaterialTheme.typography.bodySmall) }
                        LinearProgressIndicator(progress = { ms.toFloat() / max }, Modifier.fillMaxWidth().padding(vertical = 2.dp))
                        Text(stringResource(R.string.n_opens, opens), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (s.range == StatsRange.YEAR || s.range == StatsRange.MONTH) Text(stringResource(R.string.stats_history_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(label, Modifier.weight(1f)); Text(value, style = MaterialTheme.typography.titleSmall) }
}

@Composable
private fun Legend(color: Color, label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color)); Spacer(Modifier.width(8.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall); Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BarChart(bars: List<Pair<String, Long>>, barColor: androidx.compose.ui.graphics.Color? = null) {
    val color = barColor ?: MaterialTheme.colorScheme.primary
    val max = bars.maxOf { it.second }.coerceAtLeast(1)
    val desc = bars.joinToString { "${it.first}: ${it.second / 60000}m" }
    Column(Modifier.semantics { contentDescription = desc }) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val n = bars.size
            val slot = size.width / n
            val bw = (slot * 0.6f).coerceAtMost(28.dp.toPx())
            bars.forEachIndexed { i, (_, v) ->
                val h = size.height * (v.toFloat() / max)
                // Draw in layout direction order (RTL handled by mirroring index).
                val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - (i + 1) * slot + (slot - bw) / 2 else i * slot + (slot - bw) / 2
                drawRoundRect(color, Offset(x, size.height - h), Size(bw, h), CornerRadius(4.dp.toPx()))
            }
        }
        if (bars.size <= 12) Row(Modifier.fillMaxWidth()) { bars.forEach { Text(it.first, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
    }
}

@Composable
private fun HourHeatmap(hourly: LongArray) {
    val max = hourly.maxOrNull()?.coerceAtLeast(1) ?: 1
    val base = MaterialTheme.colorScheme.primary
    Column {
        for (row in 0 until 4) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (col in 0 until 6) {
                    val h = row * 6 + col
                    val a = hourly[h].toFloat() / max
                    Box(Modifier.weight(1f).aspectRatio(1.6f).padding(vertical = 2.dp).clip(RoundedCornerShape(6.dp))
                        .background(base.copy(alpha = 0.08f + 0.85f * a))
                        .semantics { contentDescription = "$h:00 ${hourly[h] / 60000}m" }, contentAlignment = Alignment.Center) {
                        Text("%02d".format(h), style = MaterialTheme.typography.labelSmall, color = if (a > 0.5f) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
