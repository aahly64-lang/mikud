package com.avi.mikud.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.avi.mikud.R
import com.avi.mikud.data.repo.ActionResult
import com.avi.mikud.data.system.AppsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import android.graphics.Bitmap

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenTopBar(title: String, onBack: (() -> Unit)?, actions: @Composable () -> Unit = {}) {
    // Design kit: calm background-coloured bar, Rubik title, no elevation tint.
    TopAppBar(
        title = { Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 1) },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
        },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

/**
 * Design-kit section: a quiet label above a soft, rounded card (same language as the home screen).
 */
@Composable
fun SectionCard(modifier: Modifier = Modifier, title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp))
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) { content() }
        }
    }
}

@Composable
fun AppIcon(apps: AppsRepository, pkg: String, size: Dp = 40.dp) {
    val bmp by produceState<Bitmap?>(null, pkg) { value = withContext(Dispatchers.IO) { apps.icon(pkg) } }
    val b = bmp
    if (b != null) Image(b.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp)))
    else Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
}

@Composable
fun SwitchRow(title: String, checked: Boolean, subtitle: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipChoice(options: List<T>, selected: T?, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(label(o)) }) }
    }
}

@Composable
fun ColorDot(color: Long, size: Dp = 12.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Color(color)))
}

@Composable
fun EmptyState(text: String) {
    Text(text, modifier = Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Shows the outcome of a guarded action (locked / cooldown / error). Returns a lambda to feed results into. */
@Composable
fun rememberActionResultHandler(): Pair<(ActionResult) -> Unit, @Composable () -> Unit> {
    var shown by remember { mutableStateOf<ActionResult?>(null) }
    var trustRelease by remember { mutableStateOf(false) }
    val handler: (ActionResult) -> Unit = { r -> if (r !is ActionResult.Done) shown = r }
    val ui: @Composable () -> Unit = {
        shown?.let { r ->
            val text = when (r) {
                is ActionResult.Locked -> if (r.until != null) stringResource(R.string.locked_until, formatTime(r.until)) else stringResource(R.string.locked_no_end)
                is ActionResult.Cooldown -> stringResource(R.string.cooldown_started, formatTime(r.readyAt))
                is ActionResult.Error -> errorText(r.message)
                ActionResult.Done -> ""
            }
            val isProtected = r is ActionResult.Error && r.message == "protected"
            AlertDialog(onDismissRequest = { shown = null }, confirmButton = { TextButton({ shown = null }) { Text(stringResource(R.string.ok)) } },
                dismissButton = if (isProtected) ({ TextButton({ shown = null; trustRelease = true }) { Text(stringResource(R.string.protect_ask_trusted)) } }) else null,
                title = { Text(stringResource(if (r is ActionResult.Cooldown) R.string.cooldown_title else R.string.locked_title)) }, text = { Text(text) })
        }
        if (trustRelease) com.avi.mikud.ui.screens.ProtectionReleaseDialog(onDismiss = { trustRelease = false })
    }
    return handler to ui
}

@Composable
fun errorText(code: String): String = when {
    code == "pause_limit" -> stringResource(R.string.err_pause_limit)
    code == "pause_minutes" -> stringResource(R.string.err_pause_minutes)
    code == "pin_required" -> stringResource(R.string.err_pin_required)
    code == "pin_wrong" -> stringResource(R.string.err_pin_wrong)
    code == "pin_missing" -> stringResource(R.string.err_pin_missing)
    code == "protected" -> stringResource(R.string.err_protected)
    code.startsWith("pin_locked:") -> stringResource(R.string.err_pin_locked, formatTime(code.substringAfter(':').toLongOrNull() ?: 0))
    else -> code
}

@Composable
fun PinDialog(title: String, onDismiss: () -> Unit, confirmLabel: String = stringResource(R.string.ok), onConfirm: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(pin, { v -> pin = v.filter { it.isDigit() }.take(12) }, label = { Text(stringResource(R.string.pin)) },
                visualTransformation = PasswordVisualTransformation(), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        },
        confirmButton = { TextButton(onClick = { onConfirm(pin) }, enabled = pin.length >= 4) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickDialog(initialMinute: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val ctx = LocalContext.current
    val st = rememberTimePickerState(initialMinute / 60, initialMinute % 60, android.text.format.DateFormat.is24HourFormat(ctx))
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({ onPick(st.hour * 60 + st.minute) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        text = { TimePicker(st) },
    )
}

/** Minutes picker with presets plus a custom value. 0 = "until I stop it" when [allowIndefinite]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DurationChooser(minutes: Int, presets: List<Int>, allowIndefinite: Boolean, onChange: (Int) -> Unit) {
    var custom by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        presets.forEach { m -> FilterChip(selected = !custom && minutes == m, onClick = { custom = false; onChange(m) }, label = { Text(durationLabel(m)) }) }
        if (allowIndefinite) FilterChip(selected = !custom && minutes == 0, onClick = { custom = false; onChange(0) }, label = { Text(stringResource(R.string.until_stopped)) })
        FilterChip(selected = custom || (minutes !in presets && minutes != 0), onClick = { custom = true }, label = { Text(stringResource(R.string.custom)) })
    }
    if (custom || (minutes !in presets && minutes != 0)) {
        var days by remember { mutableStateOf((minutes / 1440).toString()) }
        var hours by remember { mutableStateOf(((minutes % 1440) / 60).toString()) }
        var mins by remember { mutableStateOf((minutes % 60).toString()) }
        fun push() { onChange((days.toIntOrNull() ?: 0) * 1440 + (hours.toIntOrNull() ?: 0) * 60 + (mins.toIntOrNull() ?: 0)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            OutlinedTextField(days, { days = it.filter(Char::isDigit).take(3); push() }, label = { Text(stringResource(R.string.days)) }, modifier = Modifier.weight(1f), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(hours, { hours = it.filter(Char::isDigit).take(2); push() }, label = { Text(stringResource(R.string.hours)) }, modifier = Modifier.weight(1f), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(mins, { mins = it.filter(Char::isDigit).take(2); push() }, label = { Text(stringResource(R.string.minutes)) }, modifier = Modifier.weight(1f), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
    }
}

@Composable
fun durationLabel(m: Int): String = when {
    m == 0 -> stringResource(R.string.until_stopped)
    m == 10080 -> stringResource(R.string.one_week)
    m == 1440 -> stringResource(R.string.one_day)
    m % 10080 == 0 -> stringResource(R.string.n_weeks, m / 10080)
    m % 1440 == 0 -> stringResource(R.string.n_days, m / 1440)
    m % 60 == 0 -> stringResource(R.string.n_hours, m / 60)
    m > 60 -> stringResource(R.string.fmt_hm, m / 60, m % 60)
    m < 1 -> stringResource(R.string.n_seconds, 30)
    else -> stringResource(R.string.n_minutes, m)
}
