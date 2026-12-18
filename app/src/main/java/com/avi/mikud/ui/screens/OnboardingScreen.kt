package com.avi.mikud.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.Perm
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.enforcement.MikudDeviceAdmin
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Who uses this phone. Decides which setup steps are needed at all. */
object SetupRole { const val CHILD = "child"; const val PARENT = "parent"; const val SELF = "self" }

private enum class Step { ROLE, UNLOCK, A11Y, USAGE, BACKGROUND, ADMIN }

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    val perms: PermissionChecker,
    private val store: StateStore,
    private val apps: AppsRepository,
) : ViewModel() {
    private var finishing = false
    fun finish(role: String, done: (String) -> Unit) {
        if (finishing) return
        finishing = true
        // Tell the navigation where to go first; the setting below then swaps the start screen.
        done(role)
        viewModelScope.launch { save() }
    }

    private suspend fun save() {
        apps.refresh()
        val essentials = apps.defaultEssentials()
        store.updateSettings { s ->
            s.copy(onboardingDone = true,
                essentialApps = if (s.essentialsInitialized) s.essentialApps else s.essentialApps + essentials,
                essentialsInitialized = true)
        }
    }
}

/**
 * First-run setup. One question first ("whose phone is this?"), then only the steps that phone really needs,
 * one per screen, each with one big button. A step that is already done is skipped, and a step moves on by
 * itself when the person comes back from Android's settings with it done.
 * The parent's own phone needs no special permissions at all.
 */
@Composable
fun OnboardingScreen(onFinish: (String) -> Unit, vm: OnboardingViewModel = hiltViewModel()) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var role by rememberSaveable { mutableStateOf<String?>(null) }
    var stepIdx by rememberSaveable { mutableIntStateOf(0) }
    var pathNames by rememberSaveable { mutableStateOf(listOf(Step.ROLE.name)) }
    var tick by remember { mutableIntStateOf(0) }
    var triedA11y by rememberSaveable { mutableStateOf(false) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val path = pathNames.map { Step.valueOf(it) }
    val step = path.getOrElse(stepIdx) { Step.ROLE }

    fun done(s: Step): Boolean = when (s) {
        Step.ROLE -> role != null
        Step.UNLOCK -> !vm.perms.restrictedSettingsBlocked()
        Step.A11Y -> vm.perms.accessibility()
        Step.USAGE -> vm.perms.usageAccess()
        Step.BACKGROUND -> vm.perms.postNotifications() && vm.perms.batteryUnrestricted()
        Step.ADMIN -> MikudDeviceAdmin.isActive(ctx)
    }
    // Moves to the next step that still needs doing (e.g. approving Android's block may already have let Accessibility on).
    fun next() {
        var i = stepIdx + 1
        while (i < path.size && done(path[i])) i++
        if (i < path.size) stepIdx = i else vm.finish(role ?: SetupRole.SELF, onFinish)
    }
    fun choose(r: String) {
        role = r
        val wanted = when (r) {
            SetupRole.PARENT -> listOf(Step.BACKGROUND)
            SetupRole.CHILD -> listOf(Step.UNLOCK, Step.A11Y, Step.USAGE, Step.BACKGROUND, Step.ADMIN)
            else -> listOf(Step.UNLOCK, Step.A11Y, Step.USAGE, Step.BACKGROUND)
        }
        val list = listOf(Step.ROLE) + wanted.filterNot { done(it) }
        pathNames = list.map { it.name }
        // Not next(): it would still see the old one-step path in this composition and finish right away.
        if (list.size > 1) stepIdx = 1 else vm.finish(r, onFinish)
    }
    // Back from Android's settings with the step done → go on by itself.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        tick++
        if (step != Step.ROLE && done(step)) next()
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp)) {
        if (path.size > 1) {
            LinearProgressIndicator(progress = { stepIdx.toFloat() / (path.size - 1).coerceAtLeast(1) }, Modifier.fillMaxWidth())
            Text(stringResource(R.string.su_step_of, stepIdx, path.size - 1), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(16.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            @Suppress("UNUSED_VARIABLE") val t = tick // recompose on resume so the ✓ marks are fresh
            when (step) {
                Step.ROLE -> {
                    Text(stringResource(R.string.ob_welcome_title), style = MaterialTheme.typography.headlineMedium)
                    Text(stringResource(R.string.su_role_question), style = MaterialTheme.typography.titleLarge)
                    RoleCard("🧒", stringResource(R.string.su_role_child), stringResource(R.string.su_role_child_sub)) { choose(SetupRole.CHILD) }
                    RoleCard("👨", stringResource(R.string.su_role_parent), stringResource(R.string.su_role_parent_sub)) { choose(SetupRole.PARENT) }
                    RoleCard("🙋", stringResource(R.string.su_role_self), stringResource(R.string.su_role_self_sub)) { choose(SetupRole.SELF) }
                    Text(stringResource(R.string.su_role_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Step.UNLOCK -> {
                    Title(stringResource(R.string.su_unlock_title))
                    Text(stringResource(R.string.su_unlock_body), style = MaterialTheme.typography.bodyLarge)
                    if (done(Step.UNLOCK)) Granted()
                    else {
                        NumberedAction(1, stringResource(R.string.su_unlock_1), stringResource(R.string.su_unlock_1_btn), primary = !triedA11y) {
                            triedA11y = true; vm.perms.open(Perm.ACCESSIBILITY, false)
                        }
                        NumberedAction(2, stringResource(R.string.su_unlock_2), stringResource(R.string.su_unlock_2_btn), primary = triedA11y) {
                            vm.perms.openAppDetails()
                        }
                        Text(stringResource(R.string.su_unlock_why), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Step.A11Y -> {
                    Title(stringResource(R.string.su_a11y_title))
                    Text(stringResource(R.string.su_a11y_body), style = MaterialTheme.typography.bodyLarge)
                    if (done(Step.A11Y)) Granted()
                    else {
                        BigButton(stringResource(R.string.su_a11y_btn)) { vm.perms.open(Perm.ACCESSIBILITY, false) }
                        Text(stringResource(R.string.su_a11y_how), style = MaterialTheme.typography.bodyMedium)
                        if (Build.VERSION.SDK_INT >= 33) TextButton({ vm.perms.openAppDetails() }) { Text(stringResource(R.string.su_a11y_grey)) }
                    }
                    Text(stringResource(R.string.ob_a11y_data), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Step.USAGE -> {
                    Title(stringResource(R.string.su_usage_title))
                    Text(stringResource(R.string.su_usage_body), style = MaterialTheme.typography.bodyLarge)
                    if (done(Step.USAGE)) Granted()
                    else {
                        BigButton(stringResource(R.string.su_usage_btn)) { vm.perms.open(Perm.USAGE_ACCESS, false) }
                        Text(stringResource(R.string.su_usage_how), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Step.BACKGROUND -> {
                    Title(stringResource(R.string.su_bg_title))
                    Text(stringResource(if (role == SetupRole.PARENT) R.string.su_bg_body_parent else R.string.su_bg_body), style = MaterialTheme.typography.bodyLarge)
                    CheckRow(stringResource(R.string.su_bg_notif), vm.perms.postNotifications()) {
                        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.perms.open(Perm.NOTIFICATIONS_POST, false)
                    }
                    CheckRow(stringResource(R.string.su_bg_battery), vm.perms.batteryUnrestricted()) { vm.perms.open(Perm.BATTERY_OPTIMIZATION, false) }
                }
                Step.ADMIN -> {
                    Title(stringResource(R.string.su_admin_title))
                    Text(stringResource(R.string.su_admin_body), style = MaterialTheme.typography.bodyLarge)
                    if (done(Step.ADMIN)) Granted()
                    else BigButton(stringResource(R.string.admin_activate)) {
                        runCatching { ctx.startActivity(MikudDeviceAdmin.activateIntent(ctx)) }
                    }
                }
            }
        }
        if (step != Step.ROLE) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ stepIdx-- }) { Text(stringResource(R.string.back)) }
            val ok = done(step)
            val last = stepIdx == path.size - 1
            if (ok) Button({ next() }) { Text(stringResource(if (last) R.string.su_finish else R.string.next)) }
            else TextButton({ next() }) { Text(stringResource(R.string.su_later)) }
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall)

@Composable
private fun Granted() = Text(stringResource(R.string.su_done_mark), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)

@Composable
private fun BigButton(text: String, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().height(56.dp)) { Text(text, fontSize = 17.sp) }

@Composable
private fun RoleCard(emoji: String, title: String, sub: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(emoji, fontSize = 34.sp)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun NumberedAction(n: Int, text: String, button: String, primary: Boolean, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (primary) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$n. $text", style = MaterialTheme.typography.bodyLarge)
            if (primary) Button(onClick, Modifier.fillMaxWidth()) { Text(button) }
            else OutlinedButton(onClick, Modifier.fillMaxWidth()) { Text(button) }
        }
    }
}

@Composable
private fun CheckRow(title: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(if (on) "✅" else "⬜", fontSize = 22.sp)
        Spacer(Modifier.width(10.dp))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (!on) Button(onClick) { Text(stringResource(R.string.allow)) }
    }
}
