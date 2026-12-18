package com.avi.mikud.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.family.ChildLink
import com.avi.mikud.data.family.FamilyRepository
import com.avi.mikud.data.family.ParentLink
import com.avi.mikud.data.family.PendingRequest
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.repo.ControlRepository
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.components.rememberActionResultHandler
import com.avi.mikud.ui.nav.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class FamilyViewModel @Inject constructor(
    val family: FamilyRepository,
    private val control: ControlRepository,
    private val rules: RuleStore,
) : ViewModel() {
    val parent = MutableStateFlow<ParentLink?>(null)
    val child = MutableStateFlow<ChildLink?>(null)
    val loaded = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val settings = rules.snapshot

    fun load() = viewModelScope.launch { parent.value = family.parent(); child.value = family.child(); loaded.value = true }

    /** Runs a server call with a spinner; [done] gets the error code (null = OK). */
    fun run(block: suspend () -> String?, done: (String?) -> Unit) = viewModelScope.launch {
        busy.value = true
        val e = runCatching { block() }.getOrElse { "offline" }
        busy.value = false
        load(); done(e)
    }

    fun protectionActive() = control.protectionActive()
    fun setProtection(on: Boolean, done: (ActionResult) -> Unit) = viewModelScope.launch { done(control.setBlockProtection(on)) }
}

/** Shown for every error code the server or the phone can give. */
@Composable
private fun famError(code: String): String = stringResource(
    when (code) {
        "offline" -> R.string.fam_err_offline
        "not_configured" -> R.string.fam_err_not_configured
        "bad_code" -> R.string.fam_err_bad_code
        "bad_email" -> R.string.fam_err_bad_email
        "wrong" -> R.string.fam_err_wrong
        "expired" -> R.string.fam_err_expired
        "too_many_emails" -> R.string.fam_err_too_many
        "protected" -> R.string.fam_err_protected
        "auth" -> R.string.fam_err_auth
        else -> R.string.fam_err_server
    }
)

@Composable
private fun ErrorText(code: String?) {
    if (code != null) Text(famError(code), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
}

/** Entry on Home, Settings and More. */
@Composable
fun FamilyEntryCard(go: (String) -> Unit, vm: FamilyViewModel = hiltViewModel()) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.load() }
    val p by vm.parent.collectAsStateWithLifecycle()
    val c by vm.child.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth().clickable { go(Routes.TRUST) }, shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (c != null) "🧒" else "👨‍👦", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.fam_title), style = MaterialTheme.typography.titleMedium)
                Text(when {
                    c != null -> stringResource(R.string.fam_entry_child, c!!.parentName)
                    p != null -> stringResource(R.string.fam_entry_parent)
                    else -> stringResource(R.string.fam_entry_off)
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        border = if (selected) BorderStroke(2.dp, cs.primary) else null) {
        Column(Modifier.padding(14.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(emoji, style = MaterialTheme.typography.displaySmall)
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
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

@Composable
private fun PasswordField(value: String, label: String, onChange: (String) -> Unit) =
    OutlinedTextField(value, { onChange(it.take(40)) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))

@Composable
private fun DigitsField(value: String, label: String, onChange: (String) -> Unit) =
    OutlinedTextField(value, { onChange(it.filter { c -> c.isDigit() }.take(6)) }, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))

/** Parent mode: "I'm the parent" / "This is my child's phone". */
@Composable
fun FamilyScreen(onBack: () -> Unit, initialMode: String? = null, vm: FamilyViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) { vm.load() }
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val p by vm.parent.collectAsStateWithLifecycle()
    val c by vm.child.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(initialMode) }

    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.fam_title), onBack) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (!loaded) return@Column
            if (!vm.family.configured) Text(stringResource(R.string.fam_err_not_configured), color = MaterialTheme.colorScheme.error)
            when {
                c != null -> ChildHome(vm, c!!)
                p != null -> ParentHome(vm, p!!)
                else -> {
                    Text(stringResource(R.string.fam_intro), style = MaterialTheme.typography.bodyLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(IntrinsicSize.Max)) {
                        BigChoice("👨", stringResource(R.string.fam_choice_parent), stringResource(R.string.fam_choice_parent_sub), mode == "parent",
                            Modifier.weight(1f).fillMaxHeight()) { mode = "parent" }
                        BigChoice("🧒", stringResource(R.string.fam_choice_child), stringResource(R.string.fam_choice_child_sub), mode == "child",
                            Modifier.weight(1f).fillMaxHeight()) { mode = "child" }
                    }
                    if (mode == "parent") ParentSetup(vm)
                    if (mode == "child") ChildSetup(vm)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ------------------------------------------------------------------ parent

@Composable
private fun ParentSetup(vm: FamilyViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var restore by rememberSaveable { mutableStateOf(false) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    if (restore) { RestoreParent(vm) { restore = false }; return }
    SectionCard(title = stringResource(R.string.fam_how)) {
        Steps(stringResource(R.string.fam_parent_step1), stringResource(R.string.fam_parent_step2), stringResource(R.string.fam_parent_step3))
        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(30) }, label = { Text(stringResource(R.string.fam_your_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(email, { email = it.trim().take(80) }, label = { Text(stringResource(R.string.fam_email)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            PasswordField(pw, stringResource(R.string.fam_backup_pw)) { pw = it }
            PasswordField(pw2, stringResource(R.string.fam_backup_pw2)) { pw2 = it }
            Text(stringResource(R.string.fam_backup_pw_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                pw2.isNotEmpty() && pw != pw2 -> Text(stringResource(R.string.fam_pw_mismatch), color = MaterialTheme.colorScheme.error)
                else -> ErrorText(err)
            }
            Button({ vm.run({ vm.family.createFamily(name, email, pw) ?: vm.family.testEmail() }) { err = it } }, Modifier.fillMaxWidth(),
                enabled = !busy && name.isNotBlank() && "@" in email && pw.length >= 4 && pw == pw2) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.fam_create))
            }
            TextButton({ restore = true }) { Text(stringResource(R.string.fam_restore_link)) }
        }
    }
}

@Composable
private fun RestoreParent(vm: FamilyViewModel, onCancel: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var sent by rememberSaveable { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    SectionCard(title = stringResource(R.string.fam_restore_title)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.fam_restore_body))
            OutlinedTextField(email, { email = it.trim().take(80) }, label = { Text(stringResource(R.string.fam_email)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            if (!sent) Button({ vm.run({ vm.family.restoreSend(email) }) { err = it; if (it == null) sent = true } }, Modifier.fillMaxWidth(),
                enabled = !busy && "@" in email) { Text(stringResource(R.string.fam_send_code)) }
            else {
                Text(stringResource(R.string.fam_code_sent_check))
                DigitsField(code, stringResource(R.string.fam_code_from_email)) { code = it }
                Button({ vm.run({ vm.family.restoreVerify(email, code) }) { err = it } }, Modifier.fillMaxWidth(), enabled = !busy && code.length == 6) {
                    Text(stringResource(R.string.fam_restore_do))
                }
            }
            ErrorText(err)
            TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun ParentHome(vm: FamilyViewModel, p: ParentLink) {
    val scope = rememberCoroutineScope()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var code by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var codeErr by remember { mutableStateOf<String?>(null) }
    var reqs by remember { mutableStateOf<List<PendingRequest>?>(null) }
    var kids by remember { mutableStateOf<List<String>>(emptyList()) }
    var stateErr by remember { mutableStateOf(false) }
    var mailState by rememberSaveable { mutableStateOf("ask") } // ask | ok | resent | error code
    var changePw by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    fun refresh() = scope.launch {
        val s = vm.family.parentState()
        stateErr = s == null
        if (s != null) { reqs = s.first; kids = s.second }
    }
    LaunchedEffect(Unit) { while (true) { refresh(); delay(20_000) } }
    // Show the family code right away, so the parent doesn't have to look for it.
    LaunchedEffect(Unit) { vm.family.familyCode().let { r -> code = r; if (r == null) codeErr = "offline" } }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }

    if (changePw) ChangeBackupDialog(vm) { changePw = false }

    // The test email: the parent confirms it really arrived.
    if (mailState != "ok") SectionCard(title = stringResource(R.string.fam_mail_check_title)) {
        Text(stringResource(R.string.fam_mail_check_body, p.emailHint))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button({ mailState = "ok" }) { Text(stringResource(R.string.fam_mail_arrived)) }
            OutlinedButton({ vm.run({ vm.family.testEmail() }) { mailState = it ?: "resent" } }, enabled = !busy) { Text(stringResource(R.string.fam_mail_resend)) }
        }
        if (mailState == "resent") Text(stringResource(R.string.fam_mail_resent), style = MaterialTheme.typography.bodySmall)
        if (mailState !in setOf("ask", "resent")) ErrorText(mailState)
        Text(stringResource(R.string.fam_mail_spam), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }

    SectionCard(title = stringResource(R.string.fam_code_title)) {
        val cd = code
        if (cd != null && cd.second > now) {
            // Always left-to-right: in Hebrew (RTL) "123 456" was drawn as "456 123", so parents read the code backwards.
            Text(cd.first.chunked(3).joinToString(" "), style = MaterialTheme.typography.displayMedium.copy(textDirection = TextDirection.Ltr), fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            val left = (cd.second - now) / 1000
            Text(stringResource(R.string.fam_code_valid, "%d:%02d".format(left / 60, left % 60)), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.fam_code_how), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        } else Text(stringResource(R.string.fam_code_hint), style = MaterialTheme.typography.bodyMedium)
        Button({ vm.run({ vm.family.familyCode().let { r -> code = r; if (r == null) "offline" else null } }) { codeErr = it } },
            Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !busy) {
            Text(stringResource(if (cd == null || cd.second <= now) R.string.fam_code_show else R.string.fam_code_new))
        }
        ErrorText(codeErr)
    }

    SectionCard(title = stringResource(R.string.fam_requests_title)) {
        val list = reqs
        when {
            stateErr && list == null -> ErrorText("offline")
            list == null -> CircularProgressIndicator(Modifier.size(24.dp))
            list.isEmpty() -> Text(stringResource(R.string.fam_requests_empty), style = MaterialTheme.typography.bodyMedium)
            else -> list.forEach { r ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(stringResource(R.string.fam_request_line, r.childName, r.minutes), style = MaterialTheme.typography.titleSmall)
                        if (r.reason.isNotBlank()) Text(stringResource(R.string.fam_request_reason, r.reason), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            Button({ vm.run({ vm.family.decide(r.id, true) }) { refresh() } }, enabled = !busy) { Text(stringResource(R.string.fam_approve)) }
                            OutlinedButton({ vm.run({ vm.family.decide(r.id, false) }) { refresh() } }, enabled = !busy) { Text(stringResource(R.string.fam_deny)) }
                        }
                    }
                }
            }
        }
        TextButton({ refresh() }) { Text(stringResource(R.string.fam_refresh)) }
    }

    SectionCard(title = stringResource(R.string.fam_kids_title)) {
        Text(if (kids.isEmpty()) stringResource(R.string.fam_kids_empty) else kids.joinToString(" · ") { "🧒 $it" })
    }

    SectionCard(title = stringResource(R.string.fam_settings_title)) {
        Text(stringResource(R.string.fam_email_is, p.emailHint), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton({ changePw = true }) { Text(stringResource(R.string.fam_change_pw)) }
            TextButton({ mailState = "ask" }) { Text(stringResource(R.string.fam_mail_test_again)) }
        }
    }
}

@Composable
private fun ChangeBackupDialog(vm: FamilyViewModel, onDone: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    AlertDialog(onDismissRequest = onDone, title = { Text(stringResource(R.string.fam_change_pw)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.fam_change_pw_body), style = MaterialTheme.typography.bodySmall)
            PasswordField(pw, stringResource(R.string.fam_backup_pw)) { pw = it }
            PasswordField(pw2, stringResource(R.string.fam_backup_pw2)) { pw2 = it }
            if (pw2.isNotEmpty() && pw != pw2) Text(stringResource(R.string.fam_pw_mismatch), color = MaterialTheme.colorScheme.error)
            ErrorText(err)
        } },
        confirmButton = { TextButton({ vm.run({ vm.family.setBackupPassword(pw) }) { err = it; if (it == null) onDone() } },
            enabled = !busy && pw.length >= 4 && pw == pw2) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDone) { Text(stringResource(R.string.cancel)) } })
}

// ------------------------------------------------------------------ child

@Composable
private fun ChildSetup(vm: FamilyViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    SectionCard(title = stringResource(R.string.fam_how)) {
        Steps(stringResource(R.string.fam_child_step1), stringResource(R.string.fam_child_step2), stringResource(R.string.fam_child_step3))
        Text(stringResource(R.string.fam_child_before), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp))
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(30) }, label = { Text(stringResource(R.string.fam_child_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DigitsField(code, stringResource(R.string.fam_code_enter)) { code = it }
            ErrorText(err)
            Button({ vm.run({ vm.family.join(code, name) }) { err = it } }, Modifier.fillMaxWidth(), enabled = !busy && name.isNotBlank() && code.length == 6) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.fam_join))
            }
        }
    }
}

@Composable
private fun ChildHome(vm: FamilyViewModel, c: ChildLink) {
    val snap by vm.settings.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val freeUntil = snap.settings.familyReleaseUntil
    val unlocked = now < snap.settings.protectionUnlockedUntil
    var err by remember { mutableStateOf<String?>(null) }

    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.fam_child_connected, c.parentName), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.fam_child_locked_note), style = MaterialTheme.typography.bodySmall)
        }
    }
    // Without device admin the child can simply delete Mikud – ask for it right here.
    val ctx = LocalContext.current
    var resumeTick by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick++ }
    val adminOn = remember(resumeTick) { com.avi.mikud.enforcement.MikudDeviceAdmin.isActive(ctx) }
    if (!adminOn) Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.fam_admin_needed_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.fam_admin_needed_body), style = MaterialTheme.typography.bodyMedium)
            Button({ runCatching { ctx.startActivity(com.avi.mikud.enforcement.MikudDeviceAdmin.activateIntent(ctx)) } },
                Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(stringResource(R.string.admin_activate)) }
        }
    }
    if (freeUntil > now) SectionCard {
        Text(stringResource(R.string.fam_free_until, formatTime(freeUntil)), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
    }
    SectionCard(title = stringResource(R.string.fam_ask_title)) { ChildRequest(vm) }
    SectionCard(title = stringResource(R.string.fam_parent_only)) {
        if (unlocked) {
            Text(stringResource(R.string.fam_unlocked_until, formatTime(snap.settings.protectionUnlockedUntil)), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium)
            Button({ vm.run({ vm.family.closeNow(); null }) { err = it } }, Modifier.fillMaxWidth().padding(top = 6.dp)) { Text(stringResource(R.string.fam_close_now)) }
            OutlinedButton({ vm.run({ vm.family.leaveAsChild() }) { err = it } }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.fam_leave)) }
            ErrorText(err)
        } else ParentUnlock(vm, c)
    }
}

/** The child asks for free time; shows the answer as it arrives. Also used inside the block / protection dialog. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChildRequest(vm: FamilyViewModel = hiltViewModel()) {
    var minutes by rememberSaveable { mutableStateOf(15) }
    var reason by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (vm.family.hasOpenRequest()) status = "pending" }
    LaunchedEffect(status) {
        while (status == "pending") { delay(5_000); vm.family.sync()?.let { status = it } }
    }
    when (status) {
        "pending" -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.fam_waiting), style = MaterialTheme.typography.bodyLarge)
        }
        "approved" -> Text(stringResource(R.string.fam_approved_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (status == "denied") Text(stringResource(R.string.fam_denied_title), color = MaterialTheme.colorScheme.error)
            if (status == "expired") Text(stringResource(R.string.fam_err_expired), color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.fam_how_long))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 60, 120).forEach { m ->
                    FilterChip(minutes == m, { minutes = m }, label = { Text(stringResource(R.string.fam_minutes, m)) })
                }
            }
            OutlinedTextField(reason, { reason = it.take(120) }, label = { Text(stringResource(R.string.fam_reason)) }, modifier = Modifier.fillMaxWidth())
            ErrorText(err)
            Button({ vm.run({ vm.family.requestRelease(minutes, reason) }) { err = it; if (it == null) status = "pending" } },
                Modifier.fillMaxWidth(), enabled = !busy) { Text(stringResource(R.string.fam_send_request)) }
        }
    }
}

/** On the child's phone, for the parent: backup password or a code sent to the parent's email. */
@Composable
fun ParentUnlock(vm: FamilyViewModel = hiltViewModel(), c: ChildLink? = null, onUnlocked: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var codeSentTo by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.fam_unlock_body), style = MaterialTheme.typography.bodyMedium)
        PasswordField(pw, stringResource(R.string.fam_backup_pw)) { pw = it; wrong = false }
        if (wrong) Text(stringResource(R.string.fam_err_wrong), color = MaterialTheme.colorScheme.error)
        Button({ scope.launch { if (vm.family.unlockWithBackup(pw)) { vm.load(); onUnlocked() } else wrong = true } }, Modifier.fillMaxWidth(), enabled = pw.isNotEmpty()) {
            Text(stringResource(R.string.fam_unlock))
        }
        if (codeSentTo == null) TextButton({
            scope.launch { val (e, hint) = vm.family.sendRecoveryCode(); err = e; if (e == null) codeSentTo = hint }
        }, enabled = !busy) { Text(stringResource(R.string.fam_forgot)) }
        else {
            Text(stringResource(R.string.fam_code_sent_to, codeSentTo!!))
            DigitsField(code, stringResource(R.string.fam_code_from_email)) { code = it }
            Button({ vm.run({ vm.family.verifyRecoveryCode(code) }) { err = it; if (it == null) onUnlocked() } }, Modifier.fillMaxWidth(),
                enabled = !busy && code.length == 6) { Text(stringResource(R.string.fam_unlock)) }
        }
        ErrorText(err)
    }
}

/**
 * Shown when block protection refuses a step. On a child's phone: ask the parent or let the parent unlock.
 * Otherwise: the block runs to its end.
 */
@Composable
fun ProtectionReleaseDialog(onDismiss: () -> Unit, vm: FamilyViewModel = hiltViewModel()) {
    LaunchedEffect(Unit) { vm.load() }
    val c by vm.child.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (c != null) R.string.fam_locked_title else R.string.protect_release_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (c == null) Text(stringResource(R.string.protect_no_trusted))
                else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(tab == 0, { tab = 0 }, label = { Text(stringResource(R.string.fam_tab_ask)) })
                        FilterChip(tab == 1, { tab = 1 }, label = { Text(stringResource(R.string.fam_tab_parent)) })
                    }
                    if (tab == 0) ChildRequest(vm) else ParentUnlock(vm, c, onUnlocked = onDismiss)
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** Block protection + uninstall protection (device admin). */
@Composable
fun ProtectionCard(settingsOn: Boolean, vm: FamilyViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val (handle, resultUi) = rememberActionResultHandler()
    resultUi()
    var tick by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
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
