package com.avi.mikud.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.avi.mikud.R
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.domain.model.AppCategory

/**
 * Full-screen picker for apps and whole categories, with search and category filter.
 * [showCategories] = also allow selecting whole categories.
 */
@Composable
fun AppPickerDialog(
    apps: AppsRepository,
    title: String,
    selectedApps: Set<String>,
    selectedCategories: Set<AppCategory>,
    showCategories: Boolean = true,
    excludeProtected: Boolean = true,
    onDismiss: () -> Unit,
    onDone: (Set<String>, Set<AppCategory>) -> Unit,
) {
    val all by apps.apps.collectAsState()
    var sel by remember { mutableStateOf(selectedApps) }
    var cats by remember { mutableStateOf(selectedCategories) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<AppCategory?>(null) }
    val list = all.filter { a ->
        (!excludeProtected || a.packageName !in apps.protectedPackages) &&
            (filter == null || a.category == filter) &&
            (query.isBlank() || a.label.contains(query, true) || a.packageName.contains(query, true))
    }.sortedByDescending { it.packageName in selectedApps }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                ScreenTopBar(title, onBack = onDismiss) {
                    TextButton(onClick = { onDone(sel, cats) }) { Text(stringResource(R.string.done)) }
                }
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    leadingIcon = { Icon(Icons.Default.Search, null) }, placeholder = { Text(stringResource(R.string.search_apps)) }, singleLine = true,
                )
                LazyRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) {
                    item { FilterChip(filter == null, { filter = null }, { Text(stringResource(R.string.all)) }) }
                    items(AppCategory.entries.toList()) { c ->
                        FilterChip(filter == c, { filter = if (filter == c) null else c }, { Text(categoryEmoji(c) + " " + categoryLabel(c)) })
                    }
                }
                Text(stringResource(R.string.selected_count, sel.size + cats.size), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                LazyColumn(Modifier.fillMaxSize()) {
                    if (showCategories && query.isBlank()) {
                        item { Text(stringResource(R.string.whole_categories), Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall) }
                        items(AppCategory.entries.filter { it != AppCategory.SYSTEM && (filter == null || it == filter) }) { c ->
                            val checked = c in cats
                            Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { cats = if (checked) cats - c else cats + c }.padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(categoryEmoji(c), style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(categoryLabel(c))
                                    Text(stringResource(R.string.apps_in_category, all.count { it.category == c }), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Checkbox(checked, null)
                            }
                        }
                        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                        item { Text(stringResource(R.string.single_apps), Modifier.padding(16.dp, 4.dp), style = MaterialTheme.typography.titleSmall) }
                    }
                    items(list, key = { it.packageName }) { a ->
                        val checked = a.packageName in sel
                        val viaCategory = a.category in cats
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { sel = if (checked) sel - a.packageName else sel + a.packageName }
                            .padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(apps, a.packageName)
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(a.label)
                                Text(categoryLabel(a.category) + if (viaCategory) " · " + stringResource(R.string.included_by_category) else "",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Checkbox(checked || viaCategory, null, enabled = !viaCategory)
                        }
                    }
                }
            }
        }
    }
}
