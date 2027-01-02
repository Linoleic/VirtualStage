package com.virtualstage.ui.rules

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.AdbBridgeStatus
import com.virtualstage.model.StageConfig

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdbBridgeCard(
    config: StageConfig,
    status: AdbBridgeStatus,
    onChange: (StageConfig) -> Unit,
    onUnbindDisplay: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    var showLanWarnDialog by remember { mutableStateOf(false) }
    var portText by remember(config.adbBridgePort) { mutableStateOf(config.adbBridgePort.toString()) }
    var widthText by remember(config.adbBridgeWidth) { mutableStateOf(config.adbBridgeWidth.toString()) }
    var heightText by remember(config.adbBridgeHeight) { mutableStateOf(config.adbBridgeHeight.toString()) }
    var dpiText by remember(config.adbBridgeDpi) { mutableStateOf(config.adbBridgeDpi.toString()) }
    var customResExpanded by remember {
        mutableStateOf(
            BRIDGE_VD_PRESETS.none { it.width == config.adbBridgeWidth && it.height == config.adbBridgeHeight && it.dpi == config.adbBridgeDpi }
        )
    }

    val portNum = portText.toIntOrNull()
    val portError = portNum == null || portNum !in StageConfig.MIN_ADB_BRIDGE_PORT..StageConfig.MAX_ADB_BRIDGE_PORT
    val copiedMsg = stringResource(R.string.adb_bridge_copied)

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
    }

    if (showLanWarnDialog) {
        AlertDialog(
            onDismissRequest = { showLanWarnDialog = false },
            title = { Text(stringResource(R.string.adb_bridge_lan_warn_title)) },
            text = { Text(stringResource(R.string.adb_bridge_lan_warn_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLanWarnDialog = false
                        onChange(config.copy(adbBridgeAllowLan = true))
                    }
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLanWarnDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    SettingsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SettingsSectionHeader(
                    icon = Icons.Rounded.Terminal,
                    title = stringResource(R.string.rules_section_adb_bridge),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
            val badgeText = when {
                status.error.isNotEmpty() -> stringResource(R.string.adb_bridge_status_error)
                status.running -> stringResource(R.string.adb_bridge_status_running)
                else -> stringResource(R.string.adb_bridge_status_stopped)
            }
            ValueBadge(text = badgeText, active = status.running && status.error.isEmpty())
        }

        RuleToggleItem(
            title = stringResource(R.string.adb_bridge_enable_title),
            description = stringResource(R.string.adb_bridge_enable_desc),
            checked = config.adbBridgeEnabled,
            onCheckedChange = { onChange(config.copy(adbBridgeEnabled = it)) }
        )

        AnimatedVisibility(visible = config.adbBridgeEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SettingsDivider()

                val activePort = if (status.running) status.port else config.adbBridgePort
                val hostLabel = if (config.adbBridgeAllowLan && status.lanIp.isNotEmpty()) {
                    status.lanIp
                } else {
                    "127.0.0.1"
                }
                val endpoint = "$hostLabel:$activePort"
                val forwardCmd = "adb forward tcp:$activePort tcp:$activePort"
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.adb_bridge_endpoint_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = endpoint,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (status.boundDisplayId > 0) {
                                        stringResource(R.string.adb_bridge_vd_bound, status.boundDisplayId, status.activeClients)
                                    } else {
                                        stringResource(R.string.adb_bridge_vd_lazy, status.activeClients)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (status.error.isNotEmpty()) {
                            Text(
                                text = status.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { copyText("Virtual ADB", endpoint) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.adb_bridge_copy_addr),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = { copyText("adb forward", forwardCmd) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.adb_bridge_copy_forward),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (status.bindings.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Text(
                                text = stringResource(R.string.adb_bridge_bindings_title, status.bindings.size),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                status.bindings.forEach { binding ->
                                    val host = if (binding.allowLan && status.lanIp.isNotEmpty()) status.lanIp else "127.0.0.1"
                                    val addr = "$host:${binding.port}"
                                    val roleLabel = stringResource(
                                        if (binding.primary) R.string.adb_bridge_binding_primary else R.string.adb_bridge_binding_extra
                                    )
                                    val clientLabel = stringResource(R.string.adb_bridge_binding_clients, binding.activeClients)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "VD #${binding.displayId} · $addr",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "$roleLabel · $clientLabel" +
                                                    if (binding.packageName.isNotEmpty()) " · ${binding.packageName}" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(onClick = { copyText("Virtual ADB", addr) }) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = stringResource(R.string.adb_bridge_copy_addr),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        TextButton(
                                            onClick = { onUnbindDisplay(binding.displayId) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.adb_bridge_action_unbind),
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text(stringResource(R.string.adb_bridge_port_label)) },
                        supportingText = if (portError) {
                            { Text(stringResource(R.string.adb_bridge_port_invalid)) }
                        } else {
                            null
                        },
                        isError = portError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = {
                            if (portNum != null && !portError) {
                                onChange(config.copy(adbBridgePort = portNum))
                            }
                        },
                        enabled = !portError && portNum != config.adbBridgePort
                    ) {
                        Text(stringResource(R.string.adb_bridge_port_apply))
                    }
                }

                RuleToggleItem(
                    title = stringResource(R.string.adb_bridge_allow_lan_title),
                    description = stringResource(R.string.adb_bridge_allow_lan_desc),
                    checked = config.adbBridgeAllowLan,
                    onCheckedChange = { enable ->
                        if (enable) {
                            showLanWarnDialog = true
                        } else {
                            onChange(config.copy(adbBridgeAllowLan = false))
                        }
                    }
                )

                SettingsDivider()

                Text(
                    text = stringResource(R.string.adb_bridge_resolution_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BRIDGE_VD_PRESETS.forEach { preset ->
                        val selected = !customResExpanded &&
                            config.adbBridgeWidth == preset.width &&
                            config.adbBridgeHeight == preset.height &&
                            config.adbBridgeDpi == preset.dpi
                        FilterChip(
                            selected = selected,
                            onClick = {
                                customResExpanded = false
                                onChange(
                                    config.copy(
                                        adbBridgeWidth = preset.width,
                                        adbBridgeHeight = preset.height,
                                        adbBridgeDpi = preset.dpi
                                    )
                                )
                            },
                            label = { Text(stringResource(preset.labelRes)) }
                        )
                    }
                    FilterChip(
                        selected = customResExpanded,
                        onClick = { customResExpanded = !customResExpanded },
                        label = { Text(stringResource(R.string.adb_bridge_preset_custom)) }
                    )
                }

                AnimatedVisibility(visible = customResExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = widthText,
                                onValueChange = { widthText = it.filter { ch -> ch.isDigit() }.take(4) },
                                label = { Text(stringResource(R.string.vd_custom_width_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = heightText,
                                onValueChange = { heightText = it.filter { ch -> ch.isDigit() }.take(4) },
                                label = { Text(stringResource(R.string.vd_custom_height_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = dpiText,
                                onValueChange = { dpiText = it.filter { ch -> ch.isDigit() }.take(3) },
                                label = { Text(stringResource(R.string.vd_custom_dpi_label)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                val w = StageConfig.sanitizeDimension(
                                    widthText.toIntOrNull() ?: config.adbBridgeWidth,
                                    StageConfig.MIN_VIRTUAL_WIDTH,
                                    StageConfig.MAX_VIRTUAL_WIDTH
                                )
                                val h = StageConfig.sanitizeDimension(
                                    heightText.toIntOrNull() ?: config.adbBridgeHeight,
                                    StageConfig.MIN_VIRTUAL_HEIGHT,
                                    StageConfig.MAX_VIRTUAL_HEIGHT
                                )
                                val d = (dpiText.toIntOrNull() ?: config.adbBridgeDpi)
                                    .coerceIn(StageConfig.MIN_VIRTUAL_DPI, StageConfig.MAX_VIRTUAL_DPI)
                                widthText = w.toString()
                                heightText = h.toString()
                                dpiText = d.toString()
                                onChange(config.copy(adbBridgeWidth = w, adbBridgeHeight = h, adbBridgeDpi = d))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.adb_bridge_port_apply))
                        }
                    }
                }
            }
        }
    }
}
