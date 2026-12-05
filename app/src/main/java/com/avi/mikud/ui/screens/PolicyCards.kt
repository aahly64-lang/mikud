package com.avi.mikud.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.family.ChildInfo
import com.avi.mikud.data.family.ChildReport
import com.avi.mikud.data.family.FamilyRepository
import com.avi.mikud.data.family.ParentOverview
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.ParentPolicy
import com.avi.mikud.domain.model.TimeWindow
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.SwitchRow
import com.avi.mikud.ui.components.TimePickDialog
import com.avi.mikud.ui.components.categoryEmoji
import com.avi.mikud.ui.components.categoryLabel
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.nav.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

/**
 * One set of rules being edited: a child's (parent mode, saved to the family server) or the user's own
 * ("אני" tab, saved on this phone). The same cards show both.
 */
class PolicyEditor(
    val p: ParentPolicy,
    val self: Boolean,
    val save: ((ParentPolicy) -> ParentPolicy) -> Unit,
    /** The apps to choose from: [package, label] (null = still loading). */
    val apps: List<Pair<String, String>>?,
    val loadApps: () -> Unit,
    val labels: Map<String, String>,
    val pickTitle: String,
    /** Child phone: new apps waiting for the parent's OK ([package, label]). */
    val pend: List<List<String>> = emptyList(),
    /** The network filter / no internet was just turned on (this phone asks Android once). */
    val onNetFilter: () -> Unit = {},
)

internal fun minutesText(ctx: Context, m: Int): String =
    if (m >= 60) ctx.getString(R.string.pc_h_m, m / 60, m % 60) else ctx.getString(R.string.pc_m, m)

/** The next time the clock shows [minuteOfDay] (today or tomorrow). */
internal fun nextTime(minuteOfDay: Int): Long {
    val zone = ZoneId.systemDefault()
    val now = java.time.ZonedDateTime.now(zone)
    var t = now.toLocalDate().atTime(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)).atZone(zone)
    if (!t.isAfter(now)) t = t.plusDays(1)
    return t.toInstant().toEpochMilli()
}

internal fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

@Composable
internal fun dayNames(): List<Pair<Int, String>> = listOf(
    7 to stringResource(R.string.pc_d_sun), 1 to stringResource(R.string.pc_d_mon), 2 to stringResource(R.string.pc_d_tue),
    3 to stringResource(R.string.pc_d_wed), 4 to stringResource(R.string.pc_d_thu), 5 to stringResource(R.string.pc_d_fri), 6 to stringResource(R.string.pc_d_sat),
)

@Composable
internal fun TimesCard(ed: PolicyEditor) {
    val p = ed.p
    var edit by remember { mutableStateOf<Pair<Int, TimeWindow>?>(null) }
    val names = dayNames()
    SectionCard(title = stringResource(R.string.pc_times)) {
        Text(stringResource(R.string.pc_times_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (p.windows.isEmpty()) Text(stringResource(R.string.pc_times_empty), modifier = Modifier.padding(vertical = 6.dp))
        p.windows.forEachIndexed { i, w ->
            Row(Modifier.fillMaxWidth().clickable { edit = i to w }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text((w.name.ifBlank { stringResource(R.string.pc_window) }) + "  " + hhmm(w.startMin) + "–" + hhmm(w.endMin), style = MaterialTheme.typography.bodyLarge)
                    Text(if (w.days.size == 7) stringResource(R.string.pc_every_day) else names.filter { it.first in w.days }.joinToString(" ") { it.second },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton({ ed.save { it.copy(windows = it.windows.filterIndexed { j, _ -> j != i }) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        val nightName = stringResource(R.string.pc_preset_night)
        val schoolName = stringResource(R.string.pc_preset_school)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ edit = -1 to TimeWindow(nightName, setOf(1, 2, 3, 4, 5, 6, 7), 22 * 60, 7 * 60) }) { Text(stringResource(R.string.pc_add_night)) }
            OutlinedButton({ edit = -1 to TimeWindow(schoolName, setOf(7, 1, 2, 3, 4), 8 * 60, 13 * 60) }) { Text(stringResource(R.string.pc_add_school)) }
        }
        TextButton({ edit = -1 to TimeWindow("", setOf(1, 2, 3, 4, 5, 6, 7), 16 * 60, 18 * 60) }) { Text(stringResource(R.string.pc_add_other)) }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SwitchRow(stringResource(R.string.pc_shabbat), p.shabbat, stringResource(R.string.pc_shabbat_sub)) { on -> ed.save { it.copy(shabbat = on) } }
    }
    edit?.let { (idx, w) ->
        WindowDialog(w, onDismiss = { edit = null }) { nw ->
            edit = null
            ed.save { it.copy(windows = if (idx < 0) it.windows + nw else it.windows.mapIndexed { j, x -> if (j == idx) nw else x }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WindowDialog(initial: TimeWindow, onDismiss: () -> Unit, onSave: (TimeWindow) -> Unit) {
    var w by remember { mutableStateOf(initial) }
    var pick by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pc_window_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(w.name, { w = w.copy(name = it.take(20)) }, label = { Text(stringResource(R.string.pc_window_name)) }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pc_from)); OutlinedButton({ pick = "s" }) { Text(hhmm(w.startMin)) }
                    Text(stringResource(R.string.pc_to)); OutlinedButton({ pick = "e" }) { Text(hhmm(w.endMin)) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    dayNames().forEach { (d, n) ->
                        FilterChip(selected = d in w.days, onClick = { w = w.copy(days = if (d in w.days) w.days - d else w.days + d) }, label = { Text(n) })
                    }
                }
                if (w.endMin < w.startMin) Text(stringResource(R.string.pc_crosses_midnight), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ onSave(w) }, enabled = w.days.isNotEmpty() && w.startMin != w.endMin) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    pick?.let { which ->
        TimePickDialog(if (which == "s") w.startMin else w.endMin, { pick = null }) { m ->
            w = if (which == "s") w.copy(startMin = m) else w.copy(endMin = m); pick = null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LimitCard(ed: PolicyEditor) {
    val p = ed.p
    val ctx = LocalContext.current
    var pickApp by remember { mutableStateOf(false) }
    var limitFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pickCat by remember { mutableStateOf(false) }
    var catFor by remember { mutableStateOf<AppCategory?>(null) }
    val labels = ed.labels
    SectionCard(title = stringResource(R.string.pc_limit)) {
        Text(stringResource(R.string.pc_limit_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 60, 90, 120, 180, 240).forEach { m ->
                FilterChip(selected = p.dailyLimitMin == m, onClick = { ed.save { it.copy(dailyLimitMin = m) } },
                    label = { Text(if (m == 0) stringResource(R.string.pc_no_limit) else minutesText(ctx, m)) })
            }
        }
        if (p.dailyLimitMin > 0) {
            Text(stringResource(R.string.pc_free_day_limit), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Text(stringResource(R.string.pc_free_day_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 120, 180, 240, 300, 360).forEach { m ->
                    FilterChip(selected = p.freeDayLimitMin == m, onClick = { ed.save { it.copy(freeDayLimitMin = m) } },
                        label = { Text(if (m == 0) stringResource(R.string.pc_same_limit) else minutesText(ctx, m)) })
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.pc_cat_limits), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.pc_cat_limits_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.categoryLimits.forEach { (cat, m) ->
            val c = runCatching { AppCategory.valueOf(cat) }.getOrNull() ?: return@forEach
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(categoryEmoji(c) + " " + categoryLabel(c) + " – " + minutesText(ctx, m) + " " + stringResource(R.string.pc_per_day), Modifier.weight(1f))
                IconButton({ ed.save { it.copy(categoryLimits = it.categoryLimits - cat) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ pickCat = true }) { Text(stringResource(R.string.pc_add_cat_limit)) }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.pc_app_limits), style = MaterialTheme.typography.titleSmall)
        p.appLimits.forEach { (pkg, m) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text((labels[pkg] ?: pkg) + " – " + minutesText(ctx, m) + " " + stringResource(R.string.pc_per_day), Modifier.weight(1f))
                IconButton({ ed.save { it.copy(appLimits = it.appLimits - pkg) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ pickApp = true }) { Text(stringResource(R.string.pc_add_app_limit)) }
    }
    if (pickApp) AppPickDialog(ed, onDismiss = { pickApp = false }) { a -> pickApp = false; limitFor = a }
    limitFor?.let { (pkg, label) ->
        AlertDialog(onDismissRequest = { limitFor = null }, title = { Text(label) },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 45, 60, 90, 120).forEach { m ->
                        OutlinedButton({ limitFor = null; ed.save { it.copy(appLimits = it.appLimits + (pkg to m)) } }) { Text(minutesText(ctx, m)) }
                    }
                }
            },
            confirmButton = { TextButton({ limitFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
    if (pickCat) AlertDialog(onDismissRequest = { pickCat = false }, title = { Text(stringResource(R.string.pc_add_cat_limit)) },
        text = {
            Column {
                LIMIT_CATEGORIES.forEach { c ->
                    Text(categoryEmoji(c) + " " + categoryLabel(c), Modifier.fillMaxWidth().clickable { pickCat = false; catFor = c }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = { TextButton({ pickCat = false }) { Text(stringResource(R.string.cancel)) } })
    catFor?.let { c ->
        AlertDialog(onDismissRequest = { catFor = null }, title = { Text(categoryEmoji(c) + " " + categoryLabel(c)) },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 45, 60, 90, 120).forEach { m ->
                        OutlinedButton({ catFor = null; ed.save { it.copy(categoryLimits = it.categoryLimits + (c.name to m)) } }) { Text(minutesText(ctx, m)) }
                    }
                }
            },
            confirmButton = { TextButton({ catFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

internal val LIMIT_CATEGORIES = listOf(AppCategory.GAMES, AppCategory.SOCIAL, AppCategory.ENTERTAINMENT, AppCategory.SHOPPING, AppCategory.NEWS, AppCategory.COMMUNICATION)

@Composable
internal fun AppPickDialog(ed: PolicyEditor, onDismiss: () -> Unit, onPick: (Pair<String, String>) -> Unit) {
    LaunchedEffect(Unit) { ed.loadApps() }
    var q by remember { mutableStateOf("") }
    val list = ed.apps
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(ed.pickTitle) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, label = { Text(stringResource(R.string.pc_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                when {
                    list == null -> CircularProgressIndicator(Modifier.padding(16.dp))
                    list.isEmpty() -> Text(stringResource(R.string.pc_no_apps_yet), modifier = Modifier.padding(top = 10.dp))
                    else -> LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(list.filter { q.isBlank() || it.second.contains(q, true) }) { a ->
                            Text(a.second, Modifier.fillMaxWidth().clickable { onPick(a) }.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun AppsCard(ed: PolicyEditor) {
    val p = ed.p
    var pick by remember { mutableStateOf(false) }
    var pickAllowed by remember { mutableStateOf(false) }
    val labels = ed.labels
    SectionCard(title = stringResource(R.string.pc_apps)) {
        Text(stringResource(R.string.pc_blocked_apps), style = MaterialTheme.typography.titleSmall)
        if (p.blockedApps.isEmpty()) Text(stringResource(R.string.pc_blocked_empty), style = MaterialTheme.typography.bodySmall)
        p.blockedApps.filter { it != PLAY_STORE }.forEach { pkg ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("⛔ " + (labels[pkg] ?: pkg), Modifier.weight(1f))
                IconButton({ ed.save { it.copy(blockedApps = it.blockedApps - pkg) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ pick = true }) { Text(stringResource(R.string.pc_block_app)) }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.pc_allowed_apps), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.pc_allowed_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.allowedApps.forEach { pkg ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("✅ " + (labels[pkg] ?: pkg), Modifier.weight(1f))
                IconButton({ ed.save { it.copy(allowedApps = it.allowedApps - pkg) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ pickAllowed = true }) { Text(stringResource(R.string.pc_add_allowed)) }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SwitchRow(stringResource(R.string.pc_play_block), PLAY_STORE in p.blockedApps, stringResource(R.string.pc_play_block_sub)) { on ->
            ed.save { it.copy(blockedApps = if (on) it.blockedApps + PLAY_STORE else it.blockedApps - PLAY_STORE) }
        }
        SwitchRow(stringResource(R.string.pc_purchase), p.purchaseProtection, stringResource(R.string.pc_purchase_sub)) { on -> ed.save { it.copy(purchaseProtection = on) } }
        if (!ed.self) SwitchRow(stringResource(R.string.pc_new_apps), p.newAppsSince > 0, stringResource(R.string.pc_new_apps_sub)) { on ->
            ed.save { it.copy(newAppsSince = if (on) System.currentTimeMillis() else 0, approvedApps = if (on) it.approvedApps else emptySet()) }
        }
        val pend = ed.pend.filter { it.size >= 2 && it[0] !in p.approvedApps && it[0] !in p.blockedApps }
        if (!ed.self && p.newAppsSince > 0 && pend.isNotEmpty()) {
            Text(stringResource(R.string.pc_waiting_apps), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
            pend.forEach { (pkg, label) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    Button({ ed.save { it.copy(approvedApps = it.approvedApps + pkg) } }) { Text(stringResource(R.string.pc_allow)) }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton({ ed.save { it.copy(blockedApps = it.blockedApps + pkg) } }) { Text(stringResource(R.string.pc_block)) }
                }
            }
        }
    }
    if (pick) AppPickDialog(ed, onDismiss = { pick = false }) { (pkg, _) ->
        pick = false
        ed.save { it.copy(blockedApps = it.blockedApps + pkg, allowedApps = it.allowedApps - pkg) }
    }
    if (pickAllowed) AppPickDialog(ed, onDismiss = { pickAllowed = false }) { (pkg, _) ->
        pickAllowed = false
        ed.save { it.copy(allowedApps = it.allowedApps + pkg, blockedApps = it.blockedApps - pkg) }
    }
}

internal const val PLAY_STORE = "com.android.vending"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CategoriesCard(ed: PolicyEditor) {
    val p = ed.p
    SectionCard(title = stringResource(R.string.pc_categories)) {
        Text(stringResource(R.string.pc_categories_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LIMIT_CATEGORIES.forEach { c ->
                val on = c.name in p.blockedCategories
                FilterChip(selected = on, onClick = { ed.save { it.copy(blockedCategories = if (on) it.blockedCategories - c.name else it.blockedCategories + c.name) } },
                    label = { Text(categoryEmoji(c) + " " + categoryLabel(c)) })
            }
        }
    }
}

@Composable
internal fun SitesCard(ed: PolicyEditor) {
    val p = ed.p
    var text by remember { mutableStateOf("") }
    SectionCard(title = stringResource(R.string.pc_sites)) {
        Text(stringResource(R.string.pc_sites_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.blockedSites.forEach { d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("🌐 $d", Modifier.weight(1f))
                IconButton({ ed.save { it.copy(blockedSites = it.blockedSites - d) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        val domain = cleanDomain(text)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.pc_site_label)) }, singleLine = true, modifier = Modifier.weight(1f))
            Button({ ed.save { if (domain in it.blockedSites) it else it.copy(blockedSites = it.blockedSites + domain) }; text = "" },
                enabled = domain.contains('.')) { Text(stringResource(R.string.pc_site_add)) }
        }
    }
}

/** "https://www.TikTok.com/foo" → "tiktok.com". */
internal fun cleanDomain(s: String): String =
    s.trim().lowercase().substringAfter("://").substringBefore('/').substringBefore('?').removePrefix("www.").filter { !it.isWhitespace() }

@Composable
internal fun ContentCard(ed: PolicyEditor) {
    val p = ed.p
    SectionCard(title = stringResource(R.string.pc_content)) {
        if (!ed.self) SwitchRow(stringResource(R.string.pc_adult), p.adultFilter, stringResource(R.string.pc_adult_sub)) { on -> ed.save { it.copy(adultFilter = on) } }
        SwitchRow(stringResource(R.string.pc_net), p.netFilter, stringResource(R.string.pc_net_sub)) { on -> ed.save { it.copy(netFilter = on) }; if (on) ed.onNetFilter() }
        if (p.netFilter || p.internetOff) Text(stringResource(if (ed.self) R.string.me_net_note else R.string.pc_net_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SwitchRow(stringResource(R.string.pc_internet_off), p.internetOff, stringResource(R.string.pc_internet_off_sub)) { on -> ed.save { it.copy(internetOff = on) }; if (on) ed.onNetFilter() }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SwitchRow(stringResource(R.string.pc_shorts), p.blockShorts, stringResource(R.string.pc_shorts_sub)) { on -> ed.save { it.copy(blockShorts = on) } }
        SwitchRow(stringResource(R.string.pc_reels), p.blockReels, stringResource(R.string.pc_reels_sub)) { on -> ed.save { it.copy(blockReels = on) } }
        SwitchRow(stringResource(R.string.pc_browsers), p.blockBrowsers, stringResource(R.string.pc_browsers_sub)) { on -> ed.save { it.copy(blockBrowsers = on) } }
    }
}


@Composable
internal fun ProtectCard(ed: PolicyEditor) {
    val p = ed.p
    SectionCard(title = stringResource(R.string.pc_protect)) {
        SwitchRow(stringResource(R.string.pc_clock), p.blockClockChange, stringResource(R.string.pc_clock_sub)) { on -> ed.save { it.copy(blockClockChange = on) } }
    }
}
