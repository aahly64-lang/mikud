package com.avi.mikud.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.domain.model.ParentPolicy
import com.avi.mikud.ui.components.AppIcon
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.nav.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MeViewModel @Inject constructor(
    private val store: StateStore,
    rules: RuleStore,
    val apps: AppsRepository,
) : ViewModel() {
    val snapshot = rules.snapshot
    val appList = apps.apps.map { l -> l.filter { it.packageName !in apps.protectedPackages }.map { it.packageName to it.label }.sortedBy { it.second.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun save(f: (ParentPolicy) -> ParentPolicy) = viewModelScope.launch { store.setSelfPolicy(f(store.selfPolicyNow())) }

    /** Ends the self-lock: only while a trusted person's code opened the settings (or by the charger, in the service). */
    fun endLock() = viewModelScope.launch {
        val s = snapshot.value
        if (System.currentTimeMillis() < s.settings.protectionUnlockedUntil) store.setSelfPolicy(store.selfPolicyNow().copy(lockUntil = 0))
    }
}

/** The "אני" tab: my own phone – today's use, my rules (same as a child's), lock myself, focus timer and goals. */
@Composable
fun MeScreen(go: (String) -> Unit, vm: MeViewModel = hiltViewModel(), home: HomeViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val snap by vm.snapshot.collectAsStateWithLifecycle()
    val s by home.state.collectAsStateWithLifecycle()
    val apps by vm.appList.collectAsStateWithLifecycle()
    val p = snap.selfPolicy
    val now = System.currentTimeMillis()
    val locked = snap.selfLocked(now)
    val opened = now < snap.settings.protectionUnlockedUntil

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.tab_me), null) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
            if (snap.settings.familyRole == "child") SectionCard(title = stringResource(R.string.pc_child_title)) {
                Text(stringResource(R.string.pc_child_body))
                Button({ go(Routes.TRUST) }, Modifier.fillMaxWidth().padding(top = 10.dp)) { Text(stringResource(R.string.pc_child_open)) }
            }

            TodayCard(s, home, go)
            LockMeCard(p, locked, opened, now, vm, go)

            if (locked && !opened) SectionCard {
                Text(stringResource(R.string.me_locked_settings), style = MaterialTheme.typography.bodyMedium)
            } else {
                val ed = PolicyEditor(p, self = true, save = { f -> vm.save(f) }, apps = apps, loadApps = {},
                    labels = apps.toMap(), pickTitle = stringResource(R.string.me_pick_app),
                    onNetFilter = { ctx.startActivity(Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_NET_FILTER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
                TimesCard(ed)
                LimitCard(ed)
                AppsCard(ed)
                CategoriesCard(ed)
                AdultFilterCard(full = false)
                ContentCard(ed)
                SitesCard(ed)
                ProtectCard(ed)
            }

            SectionCard(Modifier.clickable { go(Routes.FOCUS) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Timer, null); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.home_pomodoro), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.me_focus_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("›", style = MaterialTheme.typography.titleLarge)
                }
            }
            GoalsSummaryCard(onOpen = { go(Routes.GOALS) })
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun TodayCard(s: HomeState, home: HomeViewModel, go: (String) -> Unit) {
    if (!s.usageAccess) return
    val cs = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth().clickable { go(Routes.STATS) }, shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = cs.inverseSurface, contentColor = cs.inverseOnSurface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.home_screen_time_today), style = MaterialTheme.typography.titleSmall)
            Text(formatDuration(s.todayMs), style = MaterialTheme.typography.displaySmall)
            val diff = s.todayMs - s.yesterdaySameTimeMs
            Text(if (diff >= 0) stringResource(R.string.home_more_than_yesterday, formatDuration(diff))
                else stringResource(R.string.home_less_than_yesterday, formatDuration(-diff)), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.home_blocked_today, s.blockedToday), style = MaterialTheme.typography.bodySmall)
            if (s.topApps.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                val max = s.topApps.first().second.coerceAtLeast(1)
                s.topApps.forEach { (pkg, ms) ->
                    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(home.apps, pkg, 26.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row { Text(home.apps.label(pkg), Modifier.weight(1f), maxLines = 1); Text(formatDuration(ms), style = MaterialTheme.typography.bodySmall) }
                            LinearProgressIndicator(progress = { ms.toFloat() / max }, Modifier.fillMaxWidth().padding(top = 3.dp))
                        }
                    }
                }
            }
            Text(stringResource(R.string.me_all_stats), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LockMeCard(p: ParentPolicy, locked: Boolean, opened: Boolean, now: Long, vm: MeViewModel, go: (String) -> Unit) {
    SectionCard(title = stringResource(R.string.me_lock_title)) {
        if (locked) {
            Text(if (p.lockUntil >= ParentPolicy.FOREVER) stringResource(R.string.me_locked_charger) else stringResource(R.string.me_locked_until, formatTime(p.lockUntil)),
                style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.self_lock_how_to_end), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (opened) Button({ vm.endLock() }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.me_end_lock)) }
            else OutlinedButton({ go(Routes.TRUST) }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.me_have_code)) }
        } else {
            Text(stringResource(R.string.me_lock_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                fun lock(until: Long) = vm.save { it.copy(lockUntil = until) }
                Button({ lock(ParentPolicy.FOREVER) }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.me_lock_charger))
                }
                OutlinedButton({ lock(now + 3_600_000L) }) { Text(stringResource(R.string.pc_lock_hour)) }
                OutlinedButton({ lock(now + 7_200_000L) }) { Text(stringResource(R.string.pc_lock_2h)) }
                OutlinedButton({ lock(nextTime(7 * 60)) }) { Text(stringResource(R.string.pc_lock_morning)) }
            }
        }
    }
}
