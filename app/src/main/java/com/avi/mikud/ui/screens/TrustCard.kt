package com.avi.mikud.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avi.mikud.R
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.domain.security.TrustCodes
import com.avi.mikud.ui.components.PinDialog
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.rememberActionResultHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TrustViewModel @Inject constructor(private val control: ControlRepository) : ViewModel() {
    val enabled = MutableStateFlow(false)
    val trustedFor = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    fun load() = viewModelScope.launch { enabled.value = control.trustEnabled(); trustedFor.value = control.trustedFor() }
    fun setup(pin: String?, done: (ActionResult, String?) -> Unit) = viewModelScope.launch { val (r, s) = control.setupTrust(pin); load(); done(r, s) }
    fun remove(pin: String?, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.removeTrust(pin)); load() }
    fun challenge(done: (String) -> Unit) = viewModelScope.launch { done(control.newTrustChallenge()) }
    fun addFor(name: String, code: String, done: (Boolean) -> Unit) = viewModelScope.launch { done(control.addTrustedFor(name, code)); load() }
    fun removeFor(secret: String) = viewModelScope.launch { control.removeTrustedFor(secret); load() }
    suspend fun hasPin() = control.hasPin()
    fun unlockProtection(answer: String, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.unlockProtection(answer)) }
    fun setProtection(on: Boolean, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.setBlockProtection(on)) }
    fun protectionActive() = control.protectionActive()
}

private fun share(ctx: android.content.Context, text: String) {
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun TrustCard(vm: TrustViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    val forList by vm.trustedFor.collectAsStateWithLifecycle()
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var secretShown by remember { mutableStateOf<String?>(null) }
    var challenge by remember { mutableStateOf<String?>(null) }
    var askPin by remember { mutableStateOf<String?>(null) } // "setup" | "remove"
    var adding by remember { mutableStateOf(false) }
    var answerFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    secretShown?.let { s ->
        val text = stringResource(R.string.trust_share_secret, TrustCodes.pretty(s))
        AlertDialog(onDismissRequest = { secretShown = null }, title = { Text(stringResource(R.string.trust_secret_title)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.trust_secret_body))
                Text(TrustCodes.pretty(s), style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
            } },
            confirmButton = { TextButton({ share(ctx, text) }) { Text(stringResource(R.string.share)) } },
            dismissButton = { TextButton({ secretShown = null }) { Text(stringResource(R.string.done)) } })
    }
    challenge?.let { c ->
        val text = stringResource(R.string.trust_share_request, c)
        AlertDialog(onDismissRequest = { challenge = null }, title = { Text(stringResource(R.string.trust_request_title)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
                Text(stringResource(R.string.trust_request_body))
            } },
            confirmButton = { TextButton({ share(ctx, text) }) { Text(stringResource(R.string.trust_send)) } },
            dismissButton = { TextButton({ challenge = null }) { Text(stringResource(R.string.done)) } })
    }
    askPin?.let { what ->
        PinDialog(stringResource(R.string.enter_current_pin), onDismiss = { askPin = null }) { p ->
            askPin = null
            if (what == "remove") vm.remove(p, handle) else vm.setup(p) { r, s -> if (s != null) secretShown = s else handle(r) }
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        var bad by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { adding = false }, title = { Text(stringResource(R.string.trust_add_for)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, label = { Text(stringResource(R.string.trust_person_name)) }, singleLine = true)
                OutlinedTextField(code, { code = it.take(24); bad = false }, label = { Text(stringResource(R.string.trust_their_code)) }, singleLine = true, isError = bad)
                if (bad) Text(stringResource(R.string.trust_bad_code), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { TextButton({ vm.addFor(name, code) { ok -> if (ok) adding = false else bad = true } }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ adding = false }) { Text(stringResource(R.string.cancel)) } })
    }
    answerFor?.let { (name, secret) ->
        var req by remember { mutableStateOf("") }
        val ans = req.filter { it.isDigit() }.takeIf { it.length == 6 }?.let { TrustCodes.answer(secret, it) }
        AlertDialog(onDismissRequest = { answerFor = null }, title = { Text(stringResource(R.string.trust_answer_title, name)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(req, { req = it.filter { c -> c.isDigit() }.take(6) }, label = { Text(stringResource(R.string.trust_their_request)) }, singleLine = true)
                if (ans != null) {
                    Text(stringResource(R.string.trust_answer_is))
                    Text(ans, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
                }
            } },
            confirmButton = { TextButton({ answerFor = null }) { Text(stringResource(R.string.done)) } })
    }

    SectionCard(title = stringResource(R.string.trust_title)) {
        Text(stringResource(R.string.trust_hint), style = MaterialTheme.typography.bodySmall)
        if (!enabled) {
            OutlinedButton({ vm.setup(null) { r, s -> if (s != null) secretShown = s else handle(r) } }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.trust_setup)) }
        } else {
            Text(stringResource(R.string.trust_is_set), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            OutlinedButton({ vm.challenge { challenge = it } }) { Text(stringResource(R.string.trust_request)) }
            Row {
                TextButton({ scope.launch { if (vm.hasPin()) askPin = "setup" else vm.setup(null) { r, s -> if (s != null) secretShown = s else handle(r) } } }) { Text(stringResource(R.string.trust_new_code)) }
                TextButton({ scope.launch { if (vm.hasPin()) askPin = "remove" else vm.remove(null, handle) } }) { Text(stringResource(R.string.trust_remove)) }
            }
        }
        Text(stringResource(R.string.trust_for_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
        Text(stringResource(R.string.trust_for_hint), style = MaterialTheme.typography.bodySmall)
        forList.forEach { pair ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🤝 ${pair.first}", Modifier.weight(1f))
                TextButton({ answerFor = pair }) { Text(stringResource(R.string.trust_make_answer)) }
                IconButton({ vm.removeFor(pair.second) }) { Icon(Icons.Default.Close, stringResource(R.string.remove)) }
            }
        }
        OutlinedButton({ adding = true }) { Text(stringResource(R.string.trust_add_for)) }
    }
}

/**
 * Early release of block protection: a 6-digit request for the trusted person, and a field for their answer.
 * Without a trusted person, explains that the block has to run to its end.
 */
@Composable
fun ProtectionReleaseDialog(onDismiss: () -> Unit, vm: TrustViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    var challenge by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (enabled && challenge == null) vm.challenge { challenge = it } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.protect_release_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!enabled) Text(stringResource(R.string.protect_no_trusted))
                else {
                    Text(stringResource(R.string.protect_release_body))
                    challenge?.let { Text(it, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace) }
                    OutlinedTextField(answer, { answer = it.filter { c -> c.isDigit() }.take(6); wrong = false },
                        label = { Text(stringResource(R.string.protect_answer)) }, singleLine = true, isError = wrong)
                    if (wrong) Text(stringResource(R.string.err_pin_wrong), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (enabled) TextButton({ vm.unlockProtection(answer) { r -> if (r is ActionResult.Done) onDismiss() else wrong = true } }, enabled = answer.length == 6) {
                Text(stringResource(R.string.protect_release))
            } else TextButton(onDismiss) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            if (enabled) TextButton({ challenge?.let { share(ctx, ctx.getString(R.string.trust_share_request, it)) } }) { Text(stringResource(R.string.trust_send)) }
        },
    )
}

/** Block protection + uninstall protection (device admin), with the trusted-person early release. */
@Composable
fun ProtectionCard(settingsOn: Boolean, vm: TrustViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var tick by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { tick++ }
    @Suppress("UNUSED_VARIABLE") val t = tick
    var release by remember { mutableStateOf(false) }
    if (release) ProtectionReleaseDialog(onDismiss = { release = false })
    val active = vm.protectionActive()
    val admin = com.avi.mikud.enforcement.MikudDeviceAdmin.isActive(ctx)

    SectionCard(title = stringResource(R.string.protect_title)) {
        com.avi.mikud.ui.components.SwitchRow(stringResource(R.string.protect_switch), settingsOn, stringResource(R.string.protect_hint)) { on ->
            vm.setProtection(on, handle)
        }
        if (active) {
            Text(stringResource(R.string.protect_active_now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp))
            OutlinedButton({ release = true }) { Text(stringResource(R.string.protect_ask_trusted)) }
        }
        Text(stringResource(R.string.admin_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
        Text(stringResource(if (admin) R.string.admin_on else R.string.admin_off), style = MaterialTheme.typography.bodySmall)
        if (!admin) OutlinedButton({ runCatching { ctx.startActivity(com.avi.mikud.enforcement.MikudDeviceAdmin.activateIntent(ctx)) } }) {
            Text(stringResource(R.string.admin_activate))
        }
        Text(stringResource(R.string.protect_honest), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp))
    }
}
