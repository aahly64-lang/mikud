package com.avi.mikud.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import com.avi.mikud.domain.security.TrustLinks
import com.avi.mikud.ui.components.QrImage
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.clipboardText
import com.avi.mikud.ui.components.rememberQrScanner
import com.avi.mikud.ui.components.shareText
import com.avi.mikud.ui.components.shareWhatsApp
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
    val name = MutableStateFlow("")
    val trustedFor = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    fun load() = viewModelScope.launch {
        enabled.value = control.trustEnabled(); trustedFor.value = control.trustedFor(); name.value = control.trustName()
    }
    fun setup(pin: String?, myName: String, done: (ActionResult, String?) -> Unit) =
        viewModelScope.launch { val (r, s) = control.setupTrust(pin, myName); load(); done(r, s) }
    fun remove(pin: String?, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.removeTrust(pin)); load() }
    /** Keeps the request that was already sent (valid for an hour), so reopening the dialog doesn't break it. */
    fun request(done: (challenge: String, message: String?) -> Unit) = viewModelScope.launch {
        val c = control.currentTrustChallenge() ?: control.newTrustChallenge()
        done(c, control.trustRequestMessage(c))
    }
    fun addFor(name: String, code: String, done: (String?) -> Unit) = viewModelScope.launch { done(control.addTrustedFor(name, code)); load() }
    fun removeFor(secret: String) = viewModelScope.launch { control.removeTrustedFor(secret); load() }
    fun answer(text: String, done: (ControlRepository.TrustAnswer) -> Unit) = viewModelScope.launch { done(control.answerRequest(text)) }
    suspend fun hasPin() = control.hasPin()
    fun unlockProtection(answer: String, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.unlockProtection(answer)) }
    fun setProtection(on: Boolean, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.setBlockProtection(on)) }
    fun protectionActive() = control.protectionActive()
}

/** Entry on Home, Settings and More: where the trusted person lives, with its state in one line. */
@Composable
fun TrustEntryCard(go: (String) -> Unit, vm: TrustViewModel = hiltViewModel()) {
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { vm.load() }
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    val forList by vm.trustedFor.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth().clickable { go(com.avi.mikud.ui.nav.Routes.TRUST) }, shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("🤝", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.trust_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(when {
                    enabled -> R.string.trust_entry_on
                    forList.isNotEmpty() -> R.string.trust_entry_for
                    else -> R.string.trust_entry_off
                }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
    }
}

@Composable
private fun BigChoice(emoji: String, title: String, sub: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(modifier.clickable(onClick = onClick), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (selected) cs.primaryContainer else cs.surfaceContainer,
            contentColor = if (selected) cs.onPrimaryContainer else cs.onSurface),
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, cs.primary) else null) {
        Column(Modifier.padding(14.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(emoji, style = MaterialTheme.typography.displaySmall)
            Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            Text(sub, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Steps(vararg steps: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { i, t ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text("${i + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.width(10.dp))
                Text(t, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

/**
 * The trusted-person screen: two big choices ("I want a trusted person" / "I'm someone's trusted person"),
 * each with 1-2-3 steps. Pairing by QR or WhatsApp; requests and answers are pasted as whole messages.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrustScreen(onBack: () -> Unit, vm: TrustViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    val savedName by vm.name.collectAsStateWithLifecycle()
    val forList by vm.trustedFor.collectAsStateWithLifecycle()
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf<String?>(null) } // "mine" | "theirs"
    LaunchedEffect(enabled, forList) { if (mode == null && (enabled || forList.isNotEmpty())) mode = if (enabled || forList.isEmpty()) "mine" else "theirs" }
    var pairing by rememberSaveable { mutableStateOf<String?>(null) }
    var myName by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(savedName) { if (myName.isEmpty()) myName = savedName }
    var askPin by remember { mutableStateOf<String?>(null) } // "setup" | "remove"
    var release by remember { mutableStateOf(false) }
    var addPair by remember { mutableStateOf<TrustLinks.Pair?>(null) }
    var typing by remember { mutableStateOf(false) }
    var approve by remember { mutableStateOf<ControlRepository.TrustAnswer.Ok?>(null) }
    var approved by remember { mutableStateOf(false) }
    var manualFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    val locked = vm.protectionActive()

    fun handleText(text: String?) {
        if (text.isNullOrBlank()) { notice = R.string.trust_nothing_found; return }
        TrustLinks.parsePair(text)?.let { addPair = it; return }
        vm.answer(text) { r ->
            when (r) {
                is ControlRepository.TrustAnswer.Ok -> { approved = false; approve = r }
                ControlRepository.TrustAnswer.UnknownPerson -> notice = R.string.trust_unknown_person
                ControlRepository.TrustAnswer.NotARequest -> notice = R.string.trust_nothing_found
            }
        }
    }
    val scan = rememberQrScanner { handleText(it) }

    if (release) ProtectionReleaseDialog(onDismiss = { release = false })
    notice?.let { n ->
        AlertDialog(onDismissRequest = { notice = null }, text = { Text(stringResource(n)) },
            confirmButton = { TextButton({ notice = null }) { Text(stringResource(R.string.ok)) } })
    }
    askPin?.let { what ->
        PinDialog(stringResource(R.string.enter_current_pin), onDismiss = { askPin = null }) { p ->
            askPin = null
            if (what == "remove") vm.remove(p, handle) else vm.setup(p, myName) { r, s -> if (s != null) pairing = s else handle(r) }
        }
    }
    addPair?.let { pr ->
        var name by remember(pr) { mutableStateOf(pr.name.orEmpty()) }
        var err by remember(pr) { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { addPair = null }, title = { Text(stringResource(R.string.trust_add_title)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.trust_add_body))
                OutlinedTextField(name, { name = it.take(30) }, label = { Text(stringResource(R.string.trust_person_name)) }, singleLine = true)
                err?.let { Text(stringResource(if (it == "own") R.string.trust_own_code else R.string.trust_bad_code), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            } },
            confirmButton = { TextButton({ vm.addFor(name, pr.secret) { e -> if (e == null) { addPair = null; notice = R.string.trust_added } else err = e } }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ addPair = null }) { Text(stringResource(R.string.cancel)) } })
    }
    if (typing) {
        var code by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { typing = false }, title = { Text(stringResource(R.string.trust_type_title)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.trust_type_body), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(code, { code = it.take(200) }, singleLine = false, minLines = 2)
            } },
            confirmButton = { TextButton({ typing = false; handleText(code) }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton({ typing = false }) { Text(stringResource(R.string.cancel)) } })
    }
    approve?.let { a ->
        AlertDialog(onDismissRequest = { approve = null },
            title = { Text(stringResource(R.string.trust_approve_title, a.name)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!approved) Text(stringResource(R.string.trust_approve_body, a.name))
                else {
                    Text(stringResource(R.string.trust_answer_is))
                    Text(a.answer, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
                    Button({ shareWhatsApp(ctx, ctx.getString(R.string.trust_answer_msg, a.answer) + "\n" + TrustLinks.answerText(a.answer)) },
                        Modifier.fillMaxWidth()) { Text(stringResource(R.string.trust_send_back)) }
                }
            } },
            confirmButton = {
                if (!approved) TextButton({ approved = true }) { Text(stringResource(R.string.trust_approve)) }
                else TextButton({ approve = null }) { Text(stringResource(R.string.done)) }
            },
            dismissButton = { if (!approved) TextButton({ approve = null }) { Text(stringResource(R.string.trust_decline)) } })
    }
    manualFor?.let { (name, secret) ->
        var req by remember { mutableStateOf("") }
        val ans = req.filter { it.isDigit() }.takeIf { it.length == 6 }?.let { TrustCodes.answer(secret, it) }
        AlertDialog(onDismissRequest = { manualFor = null }, title = { Text(stringResource(R.string.trust_answer_title, name)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(req, { req = it.filter { c -> c.isDigit() }.take(6) }, label = { Text(stringResource(R.string.trust_their_request)) }, singleLine = true)
                if (ans != null) {
                    Text(stringResource(R.string.trust_answer_is))
                    Text(ans, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
                }
            } },
            confirmButton = { TextButton({ manualFor = null }) { Text(stringResource(R.string.done)) } })
    }

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.trust_title), onBack) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.trust_intro), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(IntrinsicSize.Max)) {
                BigChoice("🙋", stringResource(R.string.trust_choice_mine), stringResource(R.string.trust_choice_mine_sub), mode == "mine",
                    Modifier.weight(1f).fillMaxHeight()) { mode = "mine" }
                BigChoice("🤝", stringResource(R.string.trust_choice_theirs), stringResource(R.string.trust_choice_theirs_sub), mode == "theirs",
                    Modifier.weight(1f).fillMaxHeight()) { mode = "theirs" }
            }

            if (mode == "mine") {
                val p = pairing
                if (p != null) SectionCard(title = stringResource(R.string.trust_pair_now)) {
                    Steps(stringResource(R.string.trust_pair_step1), stringResource(R.string.trust_pair_step2), stringResource(R.string.trust_pair_step3))
                    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) { QrImage(p) }
                    Button({ shareWhatsApp(ctx, ctx.getString(R.string.trust_pair_msg, myName.ifBlank { "?" }) + "\n" + p) }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.trust_send_whatsapp))
                    }
                    TextButton({ shareText(ctx, ctx.getString(R.string.trust_pair_msg, myName.ifBlank { "?" }) + "\n" + p) }) { Text(stringResource(R.string.trust_share_other)) }
                    Text(stringResource(R.string.trust_pair_once), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ pairing = null }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.trust_pair_done)) }
                } else if (!enabled) SectionCard(title = stringResource(R.string.trust_how_title)) {
                    Steps(stringResource(R.string.trust_mine_step1), stringResource(R.string.trust_mine_step2), stringResource(R.string.trust_mine_step3))
                    OutlinedTextField(myName, { myName = it.take(30) }, label = { Text(stringResource(R.string.trust_my_name)) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (locked) Text(stringResource(R.string.trust_locked_now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Button({ vm.setup(null, myName) { r, s -> if (s != null) pairing = s else handle(r) } }, Modifier.fillMaxWidth(),
                        enabled = myName.isNotBlank() && !locked) { Text(stringResource(R.string.trust_make_pairing)) }
                } else {
                    SectionCard(title = stringResource(R.string.trust_connected)) {
                        Text(stringResource(R.string.trust_release_how), style = MaterialTheme.typography.bodyMedium)
                        Button({ release = true }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.trust_ask_release)) }
                    }
                    SectionCard(title = stringResource(R.string.trust_lost_title)) {
                        Text(stringResource(R.string.trust_repair_hint), style = MaterialTheme.typography.bodySmall)
                        if (locked) Text(stringResource(R.string.trust_locked_now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp))
                        OutlinedTextField(myName, { myName = it.take(30) }, label = { Text(stringResource(R.string.trust_my_name)) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp), enabled = !locked)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            OutlinedButton({ scope.launch { if (vm.hasPin()) askPin = "setup" else vm.setup(null, myName) { r, s -> if (s != null) pairing = s else handle(r) } } },
                                enabled = !locked && myName.isNotBlank()) { Text(stringResource(R.string.trust_repair)) }
                            TextButton({ scope.launch { if (vm.hasPin()) askPin = "remove" else vm.remove(null, handle) } }, enabled = !locked) {
                                Text(stringResource(R.string.trust_remove))
                            }
                        }
                    }
                }
            }

            if (mode == "theirs") {
                SectionCard(title = stringResource(R.string.trust_how_title)) {
                    Steps(stringResource(R.string.trust_theirs_step1), stringResource(R.string.trust_theirs_step2), stringResource(R.string.trust_theirs_step3))
                    Button(scan, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.trust_scan)) }
                    Button({ handleText(clipboardText(ctx)) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.trust_paste)) }
                    TextButton({ typing = true }) { Text(stringResource(R.string.trust_type)) }
                }
                SectionCard(title = stringResource(R.string.trust_for_title)) {
                    if (forList.isEmpty()) Text(stringResource(R.string.trust_for_empty), style = MaterialTheme.typography.bodySmall)
                    forList.forEach { pair ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🤝 ${pair.first}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            TextButton({ manualFor = pair }) { Text(stringResource(R.string.trust_make_answer)) }
                            IconButton({ vm.removeFor(pair.second) }) { Icon(Icons.Default.Close, stringResource(R.string.remove)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * Early release of block protection: send the request (WhatsApp), paste or type the answer.
 * Without a trusted person, explains that the block has to run to its end.
 */
@Composable
fun ProtectionReleaseDialog(onDismiss: () -> Unit, vm: TrustViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    val name by vm.name.collectAsStateWithLifecycle()
    var challenge by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (enabled && challenge == null) vm.request { c, m -> challenge = c; message = m } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.protect_release_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!enabled) Text(stringResource(R.string.protect_no_trusted))
                else {
                    Steps(stringResource(R.string.release_step1), stringResource(R.string.release_step2), stringResource(R.string.release_step3))
                    Button({ message?.let { shareWhatsApp(ctx, ctx.getString(R.string.trust_request_msg, name.ifBlank { "?" }) + "\n" + it) } },
                        Modifier.fillMaxWidth(), enabled = message != null) { Text(stringResource(R.string.trust_send_whatsapp)) }
                    challenge?.let { Text(stringResource(R.string.release_code, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    OutlinedTextField(answer, { answer = it.filter { c -> c.isDigit() }.take(6); wrong = false },
                        label = { Text(stringResource(R.string.protect_answer)) }, singleLine = true, isError = wrong)
                    TextButton({ TrustLinks.parseAnswer(clipboardText(ctx).orEmpty())?.let { answer = it; wrong = false } }) { Text(stringResource(R.string.release_paste)) }
                    if (wrong) Text(stringResource(R.string.err_pin_wrong), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (enabled) TextButton({ vm.unlockProtection(answer) { r -> if (r is ActionResult.Done) onDismiss() else wrong = true } }, enabled = answer.length == 6) {
                Text(stringResource(R.string.protect_release))
            } else TextButton(onDismiss) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { if (enabled) TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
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
