package com.avi.mikud.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.avi.mikud.R
import com.avi.mikud.data.repo.BackupRepository
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard
import com.avi.mikud.ui.components.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(private val repo: BackupRepository, private val control: com.avi.mikud.data.repo.ControlRepository) : ViewModel() {
    /** Restoring can switch protections off, so it needs the PIN when one is set. */
    fun checkPin(pin: String?, done: (com.avi.mikud.data.repo.ActionResult?) -> Unit) = viewModelScope.launch { done(control.pinGate(pin)) }
    suspend fun hasPin() = control.hasPin()
    fun export(uri: Uri, pw: String, stats: Boolean, done: (String?) -> Unit) = viewModelScope.launch {
        done(runCatching { repo.export(uri, pw, stats) }.exceptionOrNull()?.let { "write" })
    }
    fun import(uri: Uri, pw: String, done: (String?) -> Unit) = viewModelScope.launch { done(repo.import(uri, pw)) }
    fun csv(uri: Uri, done: (String?) -> Unit) = viewModelScope.launch { done(runCatching { repo.exportCsv(uri) }.exceptionOrNull()?.let { "write" }) }
}

@Composable
fun BackupScreen(onBack: () -> Unit, vm: BackupViewModel = hiltViewModel()) {
    var password by remember { mutableStateOf("") }
    var stats by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf<String?>(null) }
    var askPin by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val (handle, resultUi) = com.avi.mikud.ui.components.rememberActionResultHandler()
    resultUi()
    val okExport = stringResource(R.string.backup_saved)
    val okImport = stringResource(R.string.backup_restored)
    val errMap = mapOf(
        "locked" to stringResource(R.string.backup_err_locked), "read" to stringResource(R.string.backup_err_read),
        "password" to stringResource(R.string.backup_err_password), "format" to stringResource(R.string.backup_err_format),
        "write" to stringResource(R.string.backup_err_write),
    )
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.export(uri, password, stats) { e -> message = e?.let { errMap[it] } ?: okExport }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri, password) { e -> message = e?.let { errMap[it] } ?: okImport }
    }
    if (askPin) com.avi.mikud.ui.components.PinDialog(stringResource(R.string.enter_current_pin), onDismiss = { askPin = false }) { p ->
        askPin = false; vm.checkPin(p) { r -> if (r == null) importLauncher.launch(arrayOf("*/*")) else handle(r) }
    }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) vm.csv(uri) { e -> message = e?.let { errMap[it] } ?: okExport }
    }
    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.backup_title), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(stringResource(R.string.backup_explain), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.backup_password)) },
                visualTransformation = PasswordVisualTransformation(), singleLine = true)
            Text(stringResource(R.string.backup_password_hint), style = MaterialTheme.typography.bodySmall)
            SectionCard(title = stringResource(R.string.backup_export)) {
                SwitchRow(stringResource(R.string.backup_include_stats), stats) { stats = it }
                Button({ exportLauncher.launch("mikud-backup-${LocalDate.now()}.mkd") }, enabled = password.length >= 6) { Text(stringResource(R.string.backup_export)) }
            }
            SectionCard(title = stringResource(R.string.backup_import)) {
                Text(stringResource(R.string.backup_import_warning), style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ scope.launch { if (vm.hasPin()) askPin = true else importLauncher.launch(arrayOf("*/*")) } }, enabled = password.length >= 6) { Text(stringResource(R.string.backup_import)) }
            }
            SectionCard(title = stringResource(R.string.export_csv)) {
                Text(stringResource(R.string.export_csv_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ csvLauncher.launch("mikud-usage-${LocalDate.now()}.csv") }) { Text(stringResource(R.string.export_csv)) }
            }
            Text(stringResource(R.string.cloud_sync_future), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        }
    }
}
