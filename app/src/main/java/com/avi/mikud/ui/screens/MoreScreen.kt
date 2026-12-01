package com.avi.mikud.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Handshake
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.avi.mikud.BuildConfig
import com.avi.mikud.R
import com.avi.mikud.ui.nav.Routes

@Composable
fun MoreScreen(go: (String) -> Unit) {
    val items: List<Triple<Int, ImageVector, String>> = listOf(
        Triple(R.string.strict_mode, Icons.Default.Lock, Routes.STRICT),
        Triple(R.string.trust_title, Icons.Default.Handshake, Routes.TRUST),
        Triple(R.string.pomodoro, Icons.Default.Timer, Routes.FOCUS),
        Triple(R.string.goals, Icons.Default.EmojiEvents, Routes.GOALS),
        Triple(R.string.manage_apps, Icons.Default.Apps, Routes.APPS),
        Triple(R.string.permissions_title, Icons.Default.Security, Routes.PERMISSIONS),
        Triple(R.string.backup_title, Icons.Default.Backup, Routes.BACKUP),
        Triple(R.string.settings, Icons.Default.Settings, Routes.SETTINGS),
        Triple(R.string.help, Icons.Default.HelpOutline, Routes.HELP),
    )
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
        Text(stringResource(R.string.tab_more), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 16.dp))
        items.forEach { (label, icon, route) ->
            ListItem(headlineContent = { Text(stringResource(label)) }, leadingContent = { Icon(icon, null) }, modifier = Modifier.clickable { go(route) })
        }
        Text("v${BuildConfig.VERSION_NAME}", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
