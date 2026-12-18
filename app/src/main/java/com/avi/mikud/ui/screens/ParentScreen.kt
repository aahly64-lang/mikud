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
import androidx.compose.foundation.layout.height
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
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

@HiltViewModel
class ParentViewModel @Inject constructor(
    val family: FamilyRepository,
    rules: RuleStore,
    private val alerts: com.avi.mikud.work.ParentAlerts,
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

    /** Saves and refreshes never overlap, and a refresh that started before a save can't bring back the old rules. */
    private val serverLock = kotlinx.coroutines.sync.Mutex()
    @Volatile private var saves = 0
    /** When the parent last pressed "release everything", per child (to show "on its way…" / "not there yet"). */
    val releaseSent = MutableStateFlow<Map<String, Long>>(emptyMap())

    fun refresh() = viewModelScope.launch {
        isParent.value = family.parent() != null
        if (isParent.value != true) return@launch
        val gen = saves
        val o = serverLock.withLock { family.overview() }
        offline.value = o == null
        if (o != null && gen == saves) {
            overview.value = o
            alerts.scheduleFastPoll(o.children.any { it.policy?.zones?.isNotEmpty() == true })
            if (selected.value == null || o.children.none { it.id == selected.value }) selected.value = o.children.firstOrNull()?.id
        }
    }

    fun loadApps(childId: String) = viewModelScope.launch {
        family.childApps(childId)?.let { apps.value = apps.value + (childId to it.sortedBy { a -> a.second.lowercase() }) }
    }

    /** Saves new rules for a child. The screen shows them at once; the child's phone gets them within a minute. */
    fun save(child: ChildInfo, f: (ParentPolicy) -> ParentPolicy) = viewModelScope.launch {
        selected.value = child.id
        saves++
        busy.value = true
        val err = serverLock.withLock {
            // Always change the newest rules on screen (never an old copy), so one change can't undo another.
            val cur = overview.value?.children?.firstOrNull { it.id == child.id }?.policy ?: child.policy ?: ParentPolicy()
            val next = f(cur)
            overview.value = overview.value?.let { o -> o.copy(children = o.children.map { if (it.id == child.id) it.copy(policy = next) else it }) }
            saves++
            runCatching { family.setPolicy(child.id, next) }.getOrElse { "offline" }
        }
        busy.value = false
        message.value = err ?: "saved"
        refresh()
    }

    /** The big button: everything on the child's phone is released, at once, until the parent chooses otherwise. */
    fun releaseAll(child: ChildInfo) {
        releaseSent.value = releaseSent.value + (child.id to System.currentTimeMillis())
        save(child) { it.copy(releaseAll = true, freeUntil = ParentPolicy.FOREVER, lockUntil = 0) }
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
    LaunchedEffect(visible) {
        while (visible) {
            vm.refresh()
            // Waiting for a change to reach a child's phone: look again soon.
            val kids = vm.overview.value?.children.orEmpty()
            // Right after "release everything": look every 3 s for the phone's "✓ open" (for 2 minutes, then calmer).
            val sentAt = vm.releaseSent.value
            val releasing = kids.any { k -> k.policy?.releaseAll == true && !releaseConfirmed(k) &&
                System.currentTimeMillis() - (sentAt[k.id] ?: k.policy.version) < 120_000L }
            val waiting = kids.any { !arrived(it) }
            delay(if (releasing) 3_000 else if (waiting) 5_000 else 20_000)
        }
    }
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

    val title = openChild?.let { stringResource(R.string.pc_settings_title, it.name) } ?: stringResource(R.string.tab_kids)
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
        Button({ go(if (isChild) Routes.TRUST else Routes.trust("parent")) }, Modifier.fillMaxWidth().padding(top = 10.dp)) {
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
        val asks = o.requests.count { it.childName == child.name || o.children.size == 1 }
        StatusCard(child, child.policy ?: ParentPolicy(), now, asks = asks, onClick = { vm.open.value = child.id })
        ReleaseAll(child, child.policy ?: ParentPolicy(), vm, now)
    }
    SectionCard(title = stringResource(R.string.pc_family_settings)) {
        Text(stringResource(R.string.pc_family_settings_body), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({ go(Routes.TRUST) }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.pc_family_settings_open)) }
    }
    Spacer(Modifier.padding(8.dp))
}

/** Lock now: also ends free time, including free time the parent approved from a request. */
private fun lockPolicy(p: ParentPolicy, until: Long): ParentPolicy =
    p.copy(lockUntil = until, freeUntil = 0, releaseAll = false, cancelRequestFree = System.currentTimeMillis())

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
    val all by vm.apps.collectAsStateWithLifecycle()
    LaunchedEffect(child.id) { if (all[child.id] == null) vm.loadApps(child.id) }
    val pend = child.report?.pend.orEmpty().filter { it.size >= 2 }
    val ed = PolicyEditor(p, self = false, save = { f -> vm.save(child, f) }, apps = all[child.id], loadApps = { vm.loadApps(child.id) },
        labels = all[child.id].orEmpty().toMap() + pend.associate { it[0] to it[1] },
        pickTitle = stringResource(R.string.pc_pick_app, child.name), pend = pend)
    StatusCard(child, p, now)
    ReleaseAll(child, p, vm, now)
    Requests(o, child, vm)
    QuickActions(child, p, vm, now)
    TimesCard(ed)
    LimitCard(ed)
    AppsCard(ed)
    CategoriesCard(ed)
    ContentCard(ed)
    SitesCard(ed)
    ProtectCard(ed)
    ZonesCard(child, p) { f -> vm.save(child, f) }
    LocationCard(child, p, vm)
    AlertsCard(child, p, vm)
    RemoveCard(child, vm)
    Spacer(Modifier.padding(8.dp))
}

@Composable
private fun StatusCard(child: ChildInfo, p: ParentPolicy, now: Long, asks: Int = 0, onClick: (() -> Unit)? = null) {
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
                p.releaseAll -> stringResource(R.string.pc_state_released)
                now < p.freeUntil -> if (p.freeUntil >= ParentPolicy.FOREVER) stringResource(R.string.pc_state_open)
                    else stringResource(R.string.pc_state_free) + " · " + stringResource(R.string.pc_until, formatTime(p.freeUntil))
                r?.st == "free" -> stringResource(R.string.pc_state_free)
                r?.st == "shabbat" -> stringResource(R.string.pc_state_shabbat)
                r?.st == "window" -> stringResource(R.string.pc_state_window)
                r?.st == "limit" -> stringResource(R.string.pc_state_limit)
                else -> stringResource(R.string.pc_state_normal)
            }
            Text(state, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            // Did the last change reach the child's phone?
            if (child.policy != null && r != null) Text(stringResource(if (arrived(child)) R.string.pc_arrived else R.string.pc_waiting_arrive),
                style = MaterialTheme.typography.bodySmall)
            if (asks > 0) Text(stringResource(R.string.pc_asks_badge, asks), style = MaterialTheme.typography.titleSmall)
            val places = r?.zin.orEmpty().mapNotNull { id -> p.zones.firstOrNull { it.id == id }?.name }
            if (places.isNotEmpty()) Text(stringResource(R.string.pc_now_at, places.joinToString(", ")), style = MaterialTheme.typography.bodyMedium)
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
            val net = p.netFilter || p.internetOff
            if (net && r.vpnNeedsOk) add(stringResource(R.string.pc_w_vpn_ok))
            else if (net && !r.vpn) add(stringResource(R.string.pc_w_vpn_off))
            if (net && r.dnsBypass) add(stringResource(R.string.pc_w_dns))
            if (r.ver.isNotBlank() && olderThan(r.ver, 1, 4)) add(stringResource(R.string.pc_w_old_app))
            if ((p.shareLocation || p.zones.isNotEmpty()) && r.locNeedsOk) add(stringResource(R.string.pc_w_loc))
            else if (p.zones.isNotEmpty() && r.bgLocNeedsOk) add(stringResource(R.string.pc_w_bg_loc))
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
    // One simple choice: open (nothing blocks) / normal (the rules below) / locked.
    SectionCard(title = stringResource(R.string.pc_mode_title, child.name)) {
        val locked = now < p.lockUntil
        val open = !locked && now < p.freeUntil
        val normal = !locked && !open
        @Composable
        fun choice(selected: Boolean, text: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
            val m = Modifier.fillMaxWidth().padding(top = 6.dp).height(56.dp)
            if (selected) Button(onClick, m, colors = ButtonDefaults.buttonColors(containerColor = color)) { Text("✓  $text", style = MaterialTheme.typography.titleMedium) }
            else OutlinedButton(onClick, m) { Text(text, style = MaterialTheme.typography.titleMedium) }
        }
        choice(open, stringResource(R.string.pc_mode_open), androidx.compose.ui.graphics.Color(0xFF2E7D32)) { vm.releaseAll(child) }
        choice(normal, stringResource(R.string.pc_mode_normal), MaterialTheme.colorScheme.primary) {
            vm.save(child) { it.copy(freeUntil = 0, lockUntil = 0, releaseAll = false, cancelRequestFree = System.currentTimeMillis()) }
        }
        choice(locked, stringResource(R.string.pc_mode_lock), MaterialTheme.colorScheme.error) {
            vm.save(child) { lockPolicy(it, ParentPolicy.FOREVER) }
        }
        Text(stringResource(when { open -> R.string.pc_mode_open_hint; locked -> R.string.pc_mode_lock_hint; else -> R.string.pc_mode_normal_hint }),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        // Normal mode, but a rule closes the phone right now: say which (pressing "open" opens everything).
        val still = when (child.report?.st) {
            "shabbat" -> stringResource(R.string.pc_still_shabbat)
            "window" -> stringResource(R.string.pc_still_window)
            "limit" -> stringResource(R.string.pc_still_limit)
            else -> null
        }
        if (normal && still != null) Text(stringResource(R.string.pc_still_blocked, still), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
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

/** The child's phone uses the parent's latest rules (always true for a phone too old to say). */
internal fun arrived(c: ChildInfo): Boolean {
    val v = c.policy?.version ?: return true
    val r = c.report ?: return true
    return r.pv == 0L && r.ver.isNotBlank() && olderThan(r.ver, 1, 4) || r.pv >= v
}

/** "Release everything" reached the child's phone and the phone says nothing limits it now. */
internal fun releaseConfirmed(c: ChildInfo): Boolean {
    val p = c.policy ?: return false
    val r = c.report ?: return false
    if (!p.releaseAll || r.pv < p.version) return false
    return r.op || (r.ver.isNotBlank() && olderThan(r.ver, 1, 7))
}

/** The big "release everything" button, and once pressed: is it on its way, did it arrive, or is the phone not reachable. */
@Composable
private fun ReleaseAll(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel, now: Long) {
    val ctx = LocalContext.current
    val sent by vm.releaseSent.collectAsStateWithLifecycle()
    val green = androidx.compose.ui.graphics.Color(0xFF2E7D32)
    val released = p.releaseAll && now >= p.lockUntil
    if (!released) {
        Column {
            Button({ vm.releaseAll(child) }, Modifier.fillMaxWidth().height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = androidx.compose.ui.graphics.Color.White)) {
                Text(stringResource(R.string.ra_button, child.name), style = MaterialTheme.typography.titleLarge)
            }
            Text(stringResource(R.string.ra_button_sub), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        return
    }
    val r = child.report
    val ok = releaseConfirmed(child)
    // When it was sent: the button press on this phone, else when the server saved it.
    val at = sent[child.id] ?: p.version
    val late = !ok && now - at > 45_000L
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = when {
        ok -> androidx.compose.ui.graphics.Color(0xFFDDF3E0)
        late -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    })) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(when {
                ok && r != null && !r.op -> stringResource(R.string.ra_done_old, child.name)
                ok -> stringResource(R.string.ra_done, child.name)
                late -> stringResource(R.string.ra_late, child.name, child.seen?.let { agoText(ctx, it, now) } ?: stringResource(R.string.pc_never_seen))
                else -> stringResource(R.string.ra_sending, child.name)
            }, style = MaterialTheme.typography.titleMedium)
            if (!ok && !late) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            if (r != null && r.ver.isNotBlank() && olderThan(r.ver, 1, 7)) Text(stringResource(R.string.ra_old_app, child.name, r.ver), style = MaterialTheme.typography.bodySmall)
            TextButton({ vm.save(child) { it.copy(freeUntil = 0, lockUntil = 0, releaseAll = false, cancelRequestFree = System.currentTimeMillis()) } }) {
                Text(stringResource(R.string.ra_back_normal))
            }
        }
    }
}

@Composable
private fun LocationCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    val ctx = LocalContext.current
    val r = child.report
    SectionCard(title = stringResource(R.string.pc_location)) {
        SwitchRow(stringResource(R.string.pc_share_loc), p.shareLocation, stringResource(R.string.pc_share_loc_sub)) { on -> vm.save(child) { it.copy(shareLocation = on) } }
        if (p.shareLocation) when {
            r == null || r.locNeedsOk -> Text(stringResource(R.string.pc_loc_wait), style = MaterialTheme.typography.bodySmall)
            r.locAt == 0L -> Text(stringResource(R.string.pc_loc_none), style = MaterialTheme.typography.bodySmall)
            else -> {
                Text(stringResource(R.string.pc_loc_when, agoText(ctx, r.locAt, System.currentTimeMillis())), style = MaterialTheme.typography.bodyMedium)
                Button({
                    val uri = android.net.Uri.parse("geo:${r.lat},${r.lon}?q=${r.lat},${r.lon}(${android.net.Uri.encode(child.name)})")
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }.onFailure {
                        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://www.google.com/maps/search/?api=1&query=${r.lat},${r.lon}"))) }
                    }
                }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.pc_loc_open)) }
            }
        }
    }
}

private fun olderThan(ver: String, major: Int, minor: Int): Boolean {
    val p = ver.split('.', '-').mapNotNull { it.toIntOrNull() }
    val a = p.getOrElse(0) { 0 }; val b = p.getOrElse(1) { 0 }
    return a < major || (a == major && b < minor)
}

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
private fun AlertsCard(child: ChildInfo, p: ParentPolicy, vm: ParentViewModel) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    SectionCard(title = stringResource(R.string.pc_alerts)) {
        SwitchRow(stringResource(R.string.pc_daily_report), p.dailyReport, stringResource(R.string.pc_daily_report_sub)) { on -> vm.save(child) { it.copy(dailyReport = on) } }
        SwitchRow(stringResource(R.string.pc_time_up), p.alertTimeUp, stringResource(R.string.pc_time_up_sub)) { on -> vm.save(child) { it.copy(alertTimeUp = on) } }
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
