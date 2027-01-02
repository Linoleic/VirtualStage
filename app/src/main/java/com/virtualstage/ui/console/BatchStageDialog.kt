package com.virtualstage.ui.console

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.ui.AppEntry
import com.virtualstage.ui.AppIconThumb

@Composable
internal fun BatchStageDialog(
    installedApps: List<AppEntry>,
    whitelist: Set<String>,
    stagedPackages: Set<String>,
    automationConfig: AppAutomationConfig,
    onDismiss: () -> Unit,
    onSavePresetOnly: (List<String>) -> Unit,
    onLaunchSelected: (packages: List<String>, saveAsPreset: Boolean) -> Unit
) {
    val launchable = remember(installedApps, whitelist, automationConfig) {
        val presetSet = automationConfig.batchStagePackages.toSet()
        installedApps
            .filter { it.hasLauncher }
            .sortedWith(
                compareByDescending<AppEntry> { it.packageName in presetSet }
                    .thenByDescending { automationConfig.getAdbPortRule(it.packageName)?.autoBind == true }
                    .thenByDescending { it.packageName in whitelist }
                    .thenBy { it.label.lowercase() }
            )
    }

    val initialSelected = remember(automationConfig, whitelist) {
        when {
            automationConfig.batchStagePackages.isNotEmpty() -> automationConfig.batchStagePackages.toSet()
            else -> whitelist + automationConfig.adbPortRules.filterValues { it.autoBind }.keys
        }
    }

    var selected by remember { mutableStateOf(initialSelected) }
    var saveAsPreset by remember { mutableStateOf(true) }

    val orderedSelection = remember(selected, launchable) {
        val available = launchable.map { it.packageName }.filter { it in selected }
        val extras = selected.filter { it !in available }
        available + extras
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_stage_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (launchable.isEmpty()) {
                    Text(
                        text = stringResource(R.string.batch_stage_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(launchable, key = { it.packageName }) { app ->
                            val isChecked = app.packageName in selected
                            val isStaged = app.packageName in stagedPackages
                            val adbRule = automationConfig.getAdbPortRule(app.packageName)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected = if (isChecked) selected - app.packageName else selected + app.packageName
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + app.packageName else selected - app.packageName
                                    }
                                )
                                AppIconThumb(packageName = app.packageName, contentDescription = app.label, size = 32.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (adbRule?.autoBind == true) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.secondaryContainer
                                            ) {
                                                Text(
                                                    text = if (adbRule.preferredPort > 0) {
                                                        stringResource(R.string.adb_bridge_chip_port, adbRule.preferredPort)
                                                    } else {
                                                        stringResource(R.string.policy_summary_adb_auto)
                                                    },
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                        if (isStaged) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.batch_stage_already_staged),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { saveAsPreset = !saveAsPreset },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = saveAsPreset,
                        onCheckedChange = { saveAsPreset = it }
                    )
                    Text(
                        text = stringResource(R.string.batch_stage_save_preset),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.dialog_cancel))
                }
                if (saveAsPreset) {
                    TextButton(onClick = { onSavePresetOnly(orderedSelection) }) {
                        Text(stringResource(R.string.batch_stage_save_only))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = orderedSelection.isNotEmpty(),
                onClick = { onLaunchSelected(orderedSelection, saveAsPreset) }
            ) {
                Text(stringResource(R.string.batch_stage_launch_action, orderedSelection.size))
            }
        }
    )
}
