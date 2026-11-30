package com.avi.mikud.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.avi.mikud.R
import com.avi.mikud.ui.components.ScreenTopBar
import com.avi.mikud.ui.components.SectionCard

@Composable
fun HelpScreen(onBack: () -> Unit) {
    Scaffold(topBar = { ScreenTopBar(stringResource(R.string.help), onBack) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            SectionCard(title = stringResource(R.string.help_how_title)) { Text(stringResource(R.string.help_how_body), style = MaterialTheme.typography.bodyMedium) }
            SectionCard(title = stringResource(R.string.help_limits_title)) {
                stringArrayResource(R.array.limitations).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp)) }
            }
            SectionCard(title = stringResource(R.string.help_tips_title)) {
                stringArrayResource(R.array.tips).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp)) }
            }
            SectionCard(title = stringResource(R.string.privacy_policy_title)) { Text(stringResource(R.string.privacy_policy_body), style = MaterialTheme.typography.bodySmall) }
        }
    }
}
