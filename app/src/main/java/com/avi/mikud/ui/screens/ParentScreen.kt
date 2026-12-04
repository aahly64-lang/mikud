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

@HiltViewModel
class ParentViewModel @Inject constructor(
    val family: FamilyRepository,
    rules: RuleStore,
) : ViewModel() {
    val snapshot = rules.snapshot
    val overview = MutableStateFlow<ParentOverview?>(null)
    val offline = MutableStateFlow(false)
    val selected = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val apps = MutableStateFlow<Map<String, List<Pair<String, String>>>>(emptyMap())
    /** Message for the snackbar: "saved" or an error code. */
    val message = MutableStateFlow<String?>(null)
    val isParent = MutableStateFlow<Boolean?>(null)
    /** The child whose settings screen is open (null = the list of children). */
    val open = MutableStateFlow<String?>(null)

    fun refresh() = viewModelScope.launch {
        isParent.value = family.parent() != null
        if (isParent.value != true) return@launch
        val o = family.overview()
        offline.value = o == null
        if (o != null) {
            overview.value = o
            if (selected.value == null || o.children.none { it.id == selected.value }) selected.value = o.children.firstOrNull()?.id
        }
    }

    fun loadApps(childId: String) = viewModelScope.launch {
        family.childApps(childId)?.let { apps.value = apps.value + (childId to it.sortedBy { a -> a.second.lowercase() }) }
    }

    /** Saves new rules for a child. The screen shows them at once; the child's phone gets them within a minute. */
    fun save(child: ChildInfo, f: (ParentPolicy) -> ParentPolicy) = viewModelScope.launch {
        selected.value = child.id
        val cur = child.policy ?: ParentPolicy()
        val next = f(cur)
        overview.value = overview.value?.let { o -> o.copy(children = o.children.map { if (it.id == child.id) it.copy(policy = next) else it }) }
        busy.value = true
        val err = runCatching { family.setPolicy(child.id, next) }.getOrElse { "offline" }
        busy.value = false
        message.value = err ?: "saved"
        if (err != null) refresh()
    }

    fun decide(id: String, approve: Boolean) = viewModelScope.launch {
        busy.value = true
        val err = runCatching { family.decide(id, approve) }.getOrElse { "offline" }
        busy.value = false
        message.value = err ?: if (approve) "approved" else "denied"
        refresh()
    }

    fun clearEvents(childId: String) = viewModelScope.launch { family.clearEvents(childId); refresh() }

    fun removeChild(child: ChildInfo) = viewModelScope.launch {
        busy.value = true
        val err = runCatching { family.removeChild(child.id) }.getOrElse { "offline" }
        busy.value = false
        if (err == null) { open.value = null; message.value = "removed:" + child.name } else message.value = err
        refresh()
    }
}

/** Text for an event reported by the child's phone. */
fun eventText(ctx: Context, type: String): String = ctx.getString(
    when (type) {
        "uninstall_try" -> R.string.pc_ev_uninstall
        "settings_try" -> R.string.pc_ev_settings
        "a11y_off" -> R.string.pc_ev_a11y
        "admin_off_try" -> R.string.pc_ev_admin
        "vpn_off" -> R.string.pc_ev_vpn_off
        "vpn_refused" -> R.string.pc_ev_vpn_refused
        "rejoined" -> R.string.pc_ev_rejoined
        else -> R.string.pc_ev_other
    }
)

private fun minutesText(ctx: Context, m: Int): String =
    if (m >= 60) ctx.getString(R.string.pc_h_m, m / 60, m % 60) else ctx.getString(R.string.pc_m, m)

private fun agoText(ctx: Context, t: Long, now: Long): String {
    val m = ((now - t) / 60_000).coerceAtLeast(0)
    return when {
        m < 2 -> ctx.getString(R.string.pc_seen_now)
        m < 60 -> ctx.getString(R.string.pc_seen_min, m)
        m < 48 * 60 -> ctx.getString(R.string.pc_seen_hours, m / 60)
        else -> ctx.getString(R.string.pc_seen_days, m / 1440)
    }
}

/** The "מצב הורה" tab: everything the parent controls on the child's phone, from the parent's phone. */
@Composable
fun ParentScreen(go: (String) -> Unit, vm: ParentViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val isParent by vm.isParent.collectAsStateWithLifecycle()
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val o by vm.overview.collectAsStateWithLifecycle()
    val offline by vm.offline.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val openId by vm.open.collectAsStateWithLifecycle()
    val openChild = o?.children?.firstOrNull { it.id == openId }
    BackHandler(openChild != null) { vm.open.value = null }
    val msg by vm.message.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var visible by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { visible = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { visible = false }
    LaunchedEffect(visible) { while (visible) { vm.refresh(); delay(20_000) } }
    LaunchedEffect(msg) {
        val m = msg ?: return@LaunchedEffect
        val name = o?.children?.firstOrNull { it.id == selected }?.name.orEmpty()
        snack.showSnackbar(when {
            m == "saved" -> ctx.getString(R.string.pc_saved, name)
            m.startsWith("removed:") -> ctx.getString(R.string.pc_removed, m.removePrefix("removed:"))
            m == "approved" -> ctx.getString(R.string.pc_req_approved)
            m == "denied" -> ctx.getString(R.string.pc_req_denied)
            m == "bad_op" -> ctx.getString(R.string.pc_server_old)
            m == "offline" -> ctx.getString(R.string.fam_err_offline)
            else -> ctx.getString(R.string.fam_err_server)
        })
        vm.message.value = null
    }

    val title = openChild?.let { stringResource(R.string.pc_settings_title, it.name) } ?: stringResource(R.string.tab_parent)
    Scaffold(topBar = { ScreenTopBar(title, if (openChild != null) ({ vm.open.value = null }) else null) }, snackbarHost = { SnackbarHost(snack) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when {
                isParent == null -> CircularProgressIndicator()
                isParent == false -> NotParent(snap.settings.familyRole == "child", go)
                o == null && offline -> SectionCard { Text(stringResource(R.string.fam_err_offline)) }
                o == null -> CircularProgressIndicator()
                openChild != null -> ChildSettings(o!!, openChild, vm)
                else -> ParentContent(o!!, vm, go)
            }
        }
    }
}

@Composable
private fun NotParent(isChild: Boolean, go: (String) -> Unit) {
    SectionCard(title = stringResource(if (isChild) R.string.pc_child_title else R.string.pc_intro_title)) {
        Text(stringResource(if (isChild) R.string.pc_child_body else R.string.pc_intro_body))
        Button({ go(Routes.TRUST) }, Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Text(stringResource(if (isChild) R.string.pc_child_open else R.string.pc_intro_start))
        }
    }
}

@Composable
private fun ParentContent(o: ParentOverview, vm: ParentViewModel, go: (String) -> Unit) {
    if (o.serverVersion < 2) SectionCard(title = stringResource(R.string.pc_server_old_title)) {
        Text(stringResource(R.string.pc_server_old))
    }
    if (o.children.isEmpty()) {
        SectionCard(title = stringResource(R.string.pc_no_kids_title)) {
            Text(stringResource(R.string.pc_no_kids_body))
            Button({ go(Routes.TRUST) }, Modifier.fillMaxWidth().padding(top = 10.dp)) { Text(stringResource(R.string.pc_connect_kid)) }
        }
        return
    }
    val now = System.currentTimeMillis()
    Text(stringResource(R.string.pc_tap_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    o.children.forEach { child ->
        val p = child.policy ?: ParentPolicy()
        StatusCard(child, p, now, onClick = { vm.open.value = child.id })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (now < p.lockUntil) OutlinedButton({ vm.save(child) { it.copy(lockUntil = 0) } }, Modifier.weight(1f)) { Text(stringResource(R.string.pc_unlock)) }
            else Button({ vm.save(child) { lockPolicy(it, ParentPolicy.FOREVER) } }, Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.pc_lock_short)) }
            Button({ vm.open.value = child.id }, Modifier.weight(1f)) { Text(stringResource(R.string.pc_settings_open)) }
        }
        Requests(o, child, vm)
    }
    SectionCard(title = stringResource(R.string.pc_family_settings)) {
        Text(stringResource(R.string.pc_family_settings_body), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({ go(Routes.TRUST) }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.pc_family_settings_open)) }
    }
    Spacer(Modifier.padding(8.dp))
}

/** Lock now: also ends free time, including free time the parent approved from a request. */
private fun lockPolicy(p: ParentPolicy, until: Long): ParentPolicy =
    p.copy(lockUntil = until, freeUntil = 0, cancelRequestFree = System.currentTimeMillis())

@Composable
private fun Requests(o: ParentOverview, child: ChildInfo, vm: ParentViewModel) {
    // Requests for more time (also in the email).
    val reqs = o.requests.filter { it.childName == child.name || o.children.size == 1 }
    if (reqs.isNotEmpty()) SectionCard(title = stringResource(R.string.pc_requests)) {
        reqs.forEach { r ->
            Text(stringResource(R.string.fam_request_line, r.childName, r.minutes), style = MaterialTheme.typography.titleSmall)
            if (r.reason.isNotBlank()) Text(stringResource(R.string.fam_request_reason, r.reason), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                Button({ vm.decide(r.id, true) }) { Text(stringResource(R.string.fam_approve)) }
                OutlinedButton({ vm.decide(r.id, false) }) { Text(stringResource(R.string.fam_deny)) }
            }
        }
    }
}

/** Everything the parent controls for one child, on its own screen. */
@Composable
private fun ChildSettings(o: ParentOverview, child: ChildInfo, vm: ParentViewModel) {
    val p = child.policy ?: ParentPolicy()
    val now = System.currentTimeMillis()
    StatusCard(child, p, now)
    Requests(o, child, vm)
    QuickActions(child, p, vm, now)
    TimesCard(child, p, vm)
    LimitCard(child, p, vm)
    AppsCard(child, p, vm)
    CategoriesCard(child, p, vm)
    ContentCard(child, p, vm)
    SitesCard(child, p, vm)
    AlertsCard(child, p, vm)
    RemoveCard(child, vm)
    Spacer(Modifier.padding(8.dp))
}

@Composable
private fun StatusCard(child: ChildInfo, p: ParentPolicy, now: Long, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val r: ChildReport? = child.report
    val seen = child.seen
    val silent = seen == null || now - seen > 30 * 60_000L
    val cs = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = cs.inverseSurface, contentColor = cs.inverseOnSurface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🧒 " + child.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (onClick != null) Text("⚙️ ›", style = MaterialTheme.typography.titleLarge)
            }
            Text(if (seen == null) stringResource(R.string.pc_never_seen) else agoText(ctx, seen, now), style = MaterialTheme.typography.bodySmall)
            val state = when {
                now < p.lockUntil -> stringResource(R.string.pc_state_lock) + (if (p.lockUntil < ParentPolicy.FOREVER) " · " + stringResource(R.string.pc_until, formatTime(p.lockUntil)) else "")
                now < p.freeUntil -> stringResource(R.string.pc_state_free) + " · " + stringResource(R.string.pc_until, formatTime(p.freeUntil))
                r?.st == "free" -> stringResource(R.string.pc_state_free)
                r?.st == "shabbat" -> stringResource(R.string.pc_state_shabbat)
                r?.st == "window" -> stringResource(R.string.pc_state_window)
                r?.st == "limit" -> stringResource(R.string.pc_state_limit)
                else -> stringResource(R.string.pc_state_normal)
            }
            Text(state, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            if (r != null) {
                Text(stringResource(R.string.pc_screen_today, minutesText(ctx, r.scr)) +
                    (if (r.left >= 0) " · " + stringResource(R.string.pc_left, minutesText(ctx, r.left)) else ""), style = MaterialTheme.typography.bodyLarge)
                if (r.fg.isNotBlank() && !silent) Text(stringResource(R.string.pc_now_using, r.fg), style = MaterialTheme.typography.bodyMedium)
                if (r.top.isNotEmpty()) Text(r.top.joinToString(" · ") { it.n + " " + minutesText(ctx, it.m) }, style = MaterialTheme.typography.bodySmall)
                if (r.bat >= 0) Text(stringResource(R.string.pc_battery, r.bat), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    // Problems the parent should know about, in plain words.
    val warnings = buildList {
        if (seen != null && now - seen > 3 * 3_600_000L) add(stringResource(R.string.pc_w_silent))
        if (r != null) {
            if (!r.a11y) add(stringResource(R.string.pc_w_a11y))
            if (!r.usage) add(stringResource(R.string.pc_w_usage))
            if (!r.adm) add(stringResource(R.string.pc_w_admin))
            if (p.netFilter && r.vpnNeedsOk) add(stringResource(R.string.pc_w_vpn_ok))
            else if (p.netFilter && !r.vpn) add(stringResource(R.string.pc_w_vpn_off))
            if (p.netFilter && r.dnsBypass) add(stringResource(R.string.pc_w_dns))
            if (r.ver.isNotBlank() && olderThan(r.ver, 1, 3)) add(stringResource(R.string.pc_w_old_app))
        } else if (seen != null) add(stringResource(R.string.pc_w_old_app))
    }
    if (warnings.isNotEmpty()) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            warnings.forEach { Text("⚠️ $it", style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickActions(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel, now: Long) {
    SectionCard(title = stringResource(R.string.pc_quick)) {
        val locked = now < p.lockUntil
        val free = now < p.freeUntil || child.report?.st == "free"
        if (locked) Button({ vm.save(child) { it.copy(lockUntil = 0) } }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pc_unlock)) }
        else {
            Text(stringResource(R.string.pc_lock_now), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun lock(until: Long) = vm.save(child) { lockPolicy(it, until) }
                Button({ lock(ParentPolicy.FOREVER) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.pc_lock_until_open))
                }
                OutlinedButton({ lock(now + 3_600_000L) }) { Text(stringResource(R.string.pc_lock_hour)) }
                OutlinedButton({ lock(now + 7_200_000L) }) { Text(stringResource(R.string.pc_lock_2h)) }
                OutlinedButton({ lock(nextTime(7 * 60)) }) { Text(stringResource(R.string.pc_lock_morning)) }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 10.dp))
        if (free) OutlinedButton({ vm.save(child) { it.copy(freeUntil = 0, cancelRequestFree = System.currentTimeMillis()) } }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pc_end_free)) }
        else {
            Text(stringResource(R.string.pc_free_now), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.pc_free_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun freeFor(min: Int) = vm.save(child) { it.copy(freeUntil = now + min * 60_000L, lockUntil = 0) }
                OutlinedButton({ freeFor(15) }) { Text(stringResource(R.string.pc_m, 15)) }
                OutlinedButton({ freeFor(30) }) { Text(stringResource(R.string.pc_m, 30)) }
                OutlinedButton({ freeFor(60) }) { Text(stringResource(R.string.pc_hour)) }
                OutlinedButton({ freeFor(120) }) { Text(stringResource(R.string.pc_hours2)) }
            }
        }
        if (p.dailyLimitMin > 0) {
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(stringResource(R.string.pc_today_time), style = MaterialTheme.typography.titleSmall)
            val today = LocalDate.now().toString()
            val bonus = if (p.bonusDate == today) p.bonusMin else 0
            if (bonus != 0) Text(stringResource(if (bonus > 0) R.string.pc_bonus_plus else R.string.pc_bonus_minus, kotlin.math.abs(bonus)),
                style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun add(m: Int) = vm.save(child) { it.copy(bonusDate = today, bonusMin = (if (it.bonusDate == today) it.bonusMin else 0) + m) }
                OutlinedButton({ add(15) }) { Text("+15") }
                OutlinedButton({ add(30) }) { Text("+30") }
                OutlinedButton({ add(-15) }) { Text("−15") }
            }
        }
    }
}

/** The next time the clock shows [minuteOfDay] (today or tomorrow). */
private fun nextTime(minuteOfDay: Int): Long {
    val zone = ZoneId.systemDefault()
    val now = java.time.ZonedDateTime.now(zone)
    var t = now.toLocalDate().atTime(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)).atZone(zone)
    if (!t.isAfter(now)) t = t.plusDays(1)
    return t.toInstant().toEpochMilli()
}

private fun olderThan(ver: String, major: Int, minor: Int): Boolean {
    val p = ver.split('.', '-').mapNotNull { it.toIntOrNull() }
    val a = p.getOrElse(0) { 0 }; val b = p.getOrElse(1) { 0 }
    return a < major || (a == major && b < minor)
}

private fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

@Composable
private fun dayNames(): List<Pair<Int, String>> = listOf(
    7 to stringResource(R.string.pc_d_sun), 1 to stringResource(R.string.pc_d_mon), 2 to stringResource(R.string.pc_d_tue),
    3 to stringResource(R.string.pc_d_wed), 4 to stringResource(R.string.pc_d_thu), 5 to stringResource(R.string.pc_d_fri), 6 to stringResource(R.string.pc_d_sat),
)

@Composable
private fun TimesCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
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
                IconButton({ vm.save(child) { it.copy(windows = it.windows.filterIndexed { j, _ -> j != i }) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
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
        SwitchRow(stringResource(R.string.pc_shabbat), p.shabbat, stringResource(R.string.pc_shabbat_sub)) { on -> vm.save(child) { it.copy(shabbat = on) } }
    }
    edit?.let { (idx, w) ->
        WindowDialog(w, onDismiss = { edit = null }) { nw ->
            edit = null
            vm.save(child) { it.copy(windows = if (idx < 0) it.windows + nw else it.windows.mapIndexed { j, x -> if (j == idx) nw else x }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WindowDialog(initial: TimeWindow, onDismiss: () -> Unit, onSave: (TimeWindow) -> Unit) {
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
private fun LimitCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    val ctx = LocalContext.current
    var pickApp by remember { mutableStateOf(false) }
    var limitFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    val labels = rememberLabels(child, vm)
    SectionCard(title = stringResource(R.string.pc_limit)) {
        Text(stringResource(R.string.pc_limit_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 60, 90, 120, 180, 240).forEach { m ->
                FilterChip(selected = p.dailyLimitMin == m, onClick = { vm.save(child) { it.copy(dailyLimitMin = m) } },
                    label = { Text(if (m == 0) stringResource(R.string.pc_no_limit) else minutesText(ctx, m)) })
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.pc_app_limits), style = MaterialTheme.typography.titleSmall)
        p.appLimits.forEach { (pkg, m) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text((labels[pkg] ?: pkg) + " – " + minutesText(ctx, m) + " " + stringResource(R.string.pc_per_day), Modifier.weight(1f))
                IconButton({ vm.save(child) { it.copy(appLimits = it.appLimits - pkg) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ pickApp = true }) { Text(stringResource(R.string.pc_add_app_limit)) }
    }
    if (pickApp) AppPickDialog(child, vm, onDismiss = { pickApp = false }) { a -> pickApp = false; limitFor = a }
    limitFor?.let { (pkg, label) ->
        AlertDialog(onDismissRequest = { limitFor = null }, title = { Text(label) },
            text = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 45, 60, 90, 120).forEach { m ->
                        OutlinedButton({ limitFor = null; vm.save(child) { it.copy(appLimits = it.appLimits + (pkg to m)) } }) { Text(minutesText(ctx, m)) }
                    }
                }
            },
            confirmButton = { TextButton({ limitFor = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

/** Package → label for this child's apps (loaded from the server once). */
@Composable
private fun rememberLabels(child: ChildInfo, vm: ParentViewModel): Map<String, String> {
    val all by vm.apps.collectAsStateWithLifecycle()
    LaunchedEffect(child.id) { if (all[child.id] == null) vm.loadApps(child.id) }
    val pend = child.report?.pend.orEmpty().filter { it.size >= 2 }.associate { it[0] to it[1] }
    return (all[child.id].orEmpty().toMap()) + pend
}

@Composable
private fun AppPickDialog(child: ChildInfo, vm: ParentViewModel, onDismiss: () -> Unit, onPick: (Pair<String, String>) -> Unit) {
    val all by vm.apps.collectAsStateWithLifecycle()
    LaunchedEffect(child.id) { vm.loadApps(child.id) }
    var q by remember { mutableStateOf("") }
    val list = all[child.id]
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pc_pick_app, child.name)) },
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
private fun AppsCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    var pick by remember { mutableStateOf(false) }
    var pickAllowed by remember { mutableStateOf(false) }
    val labels = rememberLabels(child, vm)
    SectionCard(title = stringResource(R.string.pc_apps)) {
        Text(stringResource(R.string.pc_blocked_apps), style = MaterialTheme.typography.titleSmall)
        if (p.blockedApps.isEmpty()) Text(stringResource(R.string.pc_blocked_empty), style = MaterialTheme.typography.bodySmall)
        p.blockedApps.filter { it != PLAY_STORE }.forEach { pkg ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("⛔ " + (labels[pkg] ?: pkg), Modifier.weight(1f))
                IconButton({ vm.save(child) { it.copy(blockedApps = it.blockedApps - pkg) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ pick = true }) { Text(stringResource(R.string.pc_block_app)) }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.pc_allowed_apps), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.pc_allowed_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.allowedApps.forEach { pkg ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("✅ " + (labels[pkg] ?: pkg), Modifier.weight(1f))
                IconButton({ vm.save(child) { it.copy(allowedApps = it.allowedApps - pkg) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        TextButton({ pickAllowed = true }) { Text(stringResource(R.string.pc_add_allowed)) }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SwitchRow(stringResource(R.string.pc_play_block), PLAY_STORE in p.blockedApps, stringResource(R.string.pc_play_block_sub)) { on ->
            vm.save(child) { it.copy(blockedApps = if (on) it.blockedApps + PLAY_STORE else it.blockedApps - PLAY_STORE) }
        }
        SwitchRow(stringResource(R.string.pc_purchase), p.purchaseProtection, stringResource(R.string.pc_purchase_sub)) { on -> vm.save(child) { it.copy(purchaseProtection = on) } }
        SwitchRow(stringResource(R.string.pc_new_apps), p.newAppsSince > 0, stringResource(R.string.pc_new_apps_sub)) { on ->
            vm.save(child) { it.copy(newAppsSince = if (on) System.currentTimeMillis() else 0, approvedApps = if (on) it.approvedApps else emptySet()) }
        }
        val pend = child.report?.pend.orEmpty().filter { it.size >= 2 && it[0] !in p.approvedApps && it[0] !in p.blockedApps }
        if (p.newAppsSince > 0 && pend.isNotEmpty()) {
            Text(stringResource(R.string.pc_waiting_apps), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
            pend.forEach { (pkg, label) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    Button({ vm.save(child) { it.copy(approvedApps = it.approvedApps + pkg) } }) { Text(stringResource(R.string.pc_allow)) }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton({ vm.save(child) { it.copy(blockedApps = it.blockedApps + pkg) } }) { Text(stringResource(R.string.pc_block)) }
                }
            }
        }
    }
    if (pick) AppPickDialog(child, vm, onDismiss = { pick = false }) { (pkg, _) ->
        pick = false
        vm.save(child) { it.copy(blockedApps = it.blockedApps + pkg, allowedApps = it.allowedApps - pkg) }
    }
    if (pickAllowed) AppPickDialog(child, vm, onDismiss = { pickAllowed = false }) { (pkg, _) ->
        pickAllowed = false
        vm.save(child) { it.copy(allowedApps = it.allowedApps + pkg, blockedApps = it.blockedApps - pkg) }
    }
}

private const val PLAY_STORE = "com.android.vending"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoriesCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    SectionCard(title = stringResource(R.string.pc_categories)) {
        Text(stringResource(R.string.pc_categories_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(AppCategory.GAMES, AppCategory.SOCIAL, AppCategory.ENTERTAINMENT, AppCategory.SHOPPING, AppCategory.NEWS, AppCategory.COMMUNICATION).forEach { c ->
                val on = c.name in p.blockedCategories
                FilterChip(selected = on, onClick = { vm.save(child) { it.copy(blockedCategories = if (on) it.blockedCategories - c.name else it.blockedCategories + c.name) } },
                    label = { Text(categoryEmoji(c) + " " + categoryLabel(c)) })
            }
        }
    }
}

@Composable
private fun SitesCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    var text by remember { mutableStateOf("") }
    SectionCard(title = stringResource(R.string.pc_sites)) {
        Text(stringResource(R.string.pc_sites_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.blockedSites.forEach { d ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("🌐 $d", Modifier.weight(1f))
                IconButton({ vm.save(child) { it.copy(blockedSites = it.blockedSites - d) } }) { Icon(Icons.Default.Close, stringResource(R.string.pc_delete)) }
            }
        }
        val domain = cleanDomain(text)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.pc_site_label)) }, singleLine = true, modifier = Modifier.weight(1f))
            Button({ vm.save(child) { if (domain in it.blockedSites) it else it.copy(blockedSites = it.blockedSites + domain) }; text = "" },
                enabled = domain.contains('.')) { Text(stringResource(R.string.pc_site_add)) }
        }
    }
}

/** "https://www.TikTok.com/foo" → "tiktok.com". */
internal fun cleanDomain(s: String): String =
    s.trim().lowercase().substringAfter("://").substringBefore('/').substringBefore('?').removePrefix("www.").filter { !it.isWhitespace() }

@Composable
private fun RemoveCard(child: ChildInfo, vm: ParentViewModel) {
    var ask by remember { mutableStateOf(false) }
    SectionCard(title = stringResource(R.string.pc_remove)) {
        Text(stringResource(R.string.pc_remove_body, child.name), style = MaterialTheme.typography.bodySmall)
        OutlinedButton({ ask = true }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.pc_remove_btn, child.name)) }
    }
    if (ask) AlertDialog(onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.pc_remove_confirm_title, child.name)) },
        text = { Text(stringResource(R.string.pc_remove_confirm_body)) },
        confirmButton = { TextButton({ ask = false; vm.removeChild(child) }) { Text(stringResource(R.string.pc_remove_btn, child.name), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ ask = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun ContentCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    SectionCard(title = stringResource(R.string.pc_content)) {
        SwitchRow(stringResource(R.string.pc_adult), p.adultFilter, stringResource(R.string.pc_adult_sub)) { on -> vm.save(child) { it.copy(adultFilter = on) } }
        SwitchRow(stringResource(R.string.pc_net), p.netFilter, stringResource(R.string.pc_net_sub)) { on -> vm.save(child) { it.copy(netFilter = on) } }
        if (p.netFilter) Text(stringResource(R.string.pc_net_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SwitchRow(stringResource(R.string.pc_shorts), p.blockShorts, stringResource(R.string.pc_shorts_sub)) { on -> vm.save(child) { it.copy(blockShorts = on) } }
        SwitchRow(stringResource(R.string.pc_reels), p.blockReels, stringResource(R.string.pc_reels_sub)) { on -> vm.save(child) { it.copy(blockReels = on) } }
        SwitchRow(stringResource(R.string.pc_browsers), p.blockBrowsers, stringResource(R.string.pc_browsers_sub)) { on -> vm.save(child) { it.copy(blockBrowsers = on) } }
    }
}

@Composable
private fun AlertsCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    SectionCard(title = stringResource(R.string.pc_alerts)) {
        SwitchRow(stringResource(R.string.pc_daily_report), p.dailyReport, stringResource(R.string.pc_daily_report_sub)) { on -> vm.save(child) { it.copy(dailyReport = on) } }
        SwitchRow(stringResource(R.string.pc_tamper), p.tamperAlerts, stringResource(R.string.pc_tamper_sub)) { on -> vm.save(child) { it.copy(tamperAlerts = on) } }
        if (child.events.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(stringResource(R.string.pc_recent_events), style = MaterialTheme.typography.titleSmall)
            child.events.sortedByDescending { it.at }.take(8).forEach { e ->
                Text("• " + eventText(ctx, e.type) + " (" + agoText(ctx, e.at, now) + ")", style = MaterialTheme.typography.bodySmall)
            }
            TextButton({ vm.clearEvents(child.id) }) { Text(stringResource(R.string.pc_clear_events)) }
        }
    }
}
