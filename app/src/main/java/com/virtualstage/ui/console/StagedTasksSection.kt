package com.virtualstage.ui.console

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.AdbBridgeBinding
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.ui.AppIconThumb
import com.virtualstage.ui.ResourceFormatters
import com.virtualstage.ui.StagedTaskThumbnail
import com.virtualstage.ui.rememberAppMeta
import com.virtualstage.ui.theme.LocalStatusPalette

@Composable
internal fun StagedTasksCard(
    daemonStatus: DaemonStatus,
    floatingDisplayId: Int?,
    batchPresetCount: Int = 0,
    batchPresetPendingCount: Int = batchPresetCount,
    canShowBatchStage: Boolean = false,
    isBatchStaging: Boolean = false,
    onQuickBatchStage: () -> Unit = {},
    onOpenBatchStageDialog: () -> Unit = {},
    onPreviewTask: (StagedTaskInfo) -> Unit,
    onToggleFloating: (StagedTaskInfo, String) -> Unit,
    onUnstageTask: (Int) -> Unit,
    onUnstageAll: () -> Unit,
    onToggleTaskMute: (Int, Boolean) -> Unit,
    onBindAdbDisplay: (Int) -> Unit = {},
    onUnbindAdbDisplay: (Int) -> Unit = {}
) {
    val statusPalette = LocalStatusPalette.current
    val chargingLabel = stringResource(R.string.device_charging)
    val telemetryLine = remember(daemonStatus.batteryTempC, daemonStatus.powerWatts, daemonStatus.batteryPercent, daemonStatus.isCharging, chargingLabel) {
        buildList {
            ResourceFormatters.formatTemp(daemonStatus.batteryTempC).takeIf { it.isNotEmpty() }?.let(::add)
            if (daemonStatus.isCharging) {
                add(chargingLabel)
            } else {
                ResourceFormatters.formatWatts(daemonStatus.powerWatts).takeIf { it.isNotEmpty() }?.let(::add)
            }
            if (daemonStatus.batteryPercent in 0..100) add("${daemonStatus.batteryPercent}%")
        }.joinToString(" · ")
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.section_staged_tasks, daemonStatus.stagedTasks.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (daemonStatus.stagedTasks.isNotEmpty() && telemetryLine.isNotEmpty()) {
                        Text(
                            text = telemetryLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                if (daemonStatus.stagedTasks.isNotEmpty()) {
                    TextButton(onClick = onUnstageAll) {
                        Text(stringResource(R.string.action_unstage_all))
                    }
                }
            }

            if (daemonStatus.connected && canShowBatchStage) {
                val allPresetStaged = batchPresetCount > 0 && batchPresetPendingCount == 0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        enabled = !isBatchStaging && !allPresetStaged,
                        onClick = if (batchPresetCount > 0) onQuickBatchStage else onOpenBatchStageDialog,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        when {
                            isBatchStaging -> CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            allPresetStaged -> Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            else -> Icon(
                                imageVector = Icons.Rounded.RocketLaunch,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when {
                                allPresetStaged -> stringResource(R.string.action_batch_stage_all_running, batchPresetCount)
                                batchPresetCount > 0 && batchPresetPendingCount < batchPresetCount ->
                                    stringResource(R.string.action_batch_stage_remaining, batchPresetPendingCount, batchPresetCount)
                                batchPresetCount > 0 -> stringResource(R.string.action_batch_stage_preset, batchPresetCount)
                                else -> stringResource(R.string.action_batch_stage)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (batchPresetCount > 0) {
                        IconButton(
                            enabled = !isBatchStaging,
                            onClick = onOpenBatchStageDialog
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = stringResource(R.string.action_batch_stage_edit_cd)
                            )
                        }
                    }
                }
            }

            if (daemonStatus.stagedTasks.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.empty_staged_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.empty_staged_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                daemonStatus.stagedTasks.forEachIndexed { idx, task ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    val taskLabel = rememberAppMeta(task.packageName).label
                    val adbBinding = daemonStatus.adbBridge.bindings.firstOrNull { it.displayId == task.displayId }
                    val adbLanIp = daemonStatus.adbBridge.lanIp
                    StagedTaskRow(
                        task = task,
                        okContainer = statusPalette.okContainer,
                        onOkContainer = statusPalette.onOkContainer,
                        isFloating = floatingDisplayId == task.displayId,
                        adbBridgeRunning = daemonStatus.adbBridge.running,
                        adbBinding = adbBinding,
                        adbLanIp = adbLanIp,
                        onPreview = { onPreviewTask(task) },
                        onToggleFloating = { onToggleFloating(task, taskLabel) },
                        onUnstage = { onUnstageTask(task.taskId) },
                        onToggleMute = { onToggleTaskMute(task.taskId, !task.metrics.muted) },
                        onBindAdbDisplay = { onBindAdbDisplay(task.displayId) },
                        onUnbindAdbDisplay = { onUnbindAdbDisplay(task.displayId) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StagedTaskRow(
    task: StagedTaskInfo,
    okContainer: Color,
    onOkContainer: Color,
    isFloating: Boolean,
    adbBridgeRunning: Boolean = false,
    adbBinding: AdbBridgeBinding? = null,
    adbLanIp: String = "",
    onPreview: () -> Unit,
    onToggleFloating: () -> Unit,
    onUnstage: () -> Unit,
    onToggleMute: () -> Unit,
    onBindAdbDisplay: () -> Unit = {},
    onUnbindAdbDisplay: () -> Unit = {}
) {
    val context = LocalContext.current
    val copiedMsg = stringResource(R.string.adb_bridge_copied)
    val meta = rememberAppMeta(task.packageName)
    val metrics = task.metrics
    val liveResourceText = remember(metrics) {
        buildList {
            if (metrics.sessionDurationSec > 0L) add(ResourceFormatters.formatDuration(metrics.sessionDurationSec))
            if (metrics.fps >= 0f) add("${metrics.fps.toInt()} fps")
            ResourceFormatters.formatCpu(metrics.cpuPercent).takeIf { it.isNotEmpty() }?.let { add("CPU $it") }
            ResourceFormatters.formatMemoryMb(metrics.memoryPssKb).takeIf { it.isNotEmpty() }?.let(::add)
            val totalNet = metrics.rxBytes + metrics.txBytes
            if (totalNet > 0L) add("Net ${ResourceFormatters.formatBytes(totalNet)}")
        }.joinToString(" · ")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AppIconThumb(packageName = task.packageName, contentDescription = meta.label, size = 42.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = meta.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (metrics.muted) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.badge_muted),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (task.userId != 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = stringResource(R.string.badge_user_profile, task.userId),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "#${task.taskId} · ${task.packageName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (task.visible) okContainer else MaterialTheme.colorScheme.surfaceVariant
                ) {
                    val stateLabel = when {
                        !task.visible -> " · ${stringResource(R.string.badge_backgrounded)}"
                        task.isRunning -> " · ${stringResource(R.string.badge_running)}"
                        else -> ""
                    }
                    Text(
                        text = stringResource(R.string.badge_display_frames, task.displayId, task.slotFrames) + stateLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (task.visible) onOkContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                if (adbBinding != null) {
                    val host = if (adbBinding.allowLan && adbLanIp.isNotEmpty()) adbLanIp else "127.0.0.1"
                    val addr = "$host:${adbBinding.port}"
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Virtual ADB", addr))
                            Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.adb_bridge_chip_port, adbBinding.port),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                            )
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.adb_bridge_copy_addr),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
            StagedTaskThumbnail(
                displayId = task.displayId,
                slotFrames = task.slotFrames,
                onClick = onPreview
            )
        }
        if (liveResourceText.isNotEmpty()) {
            Text(
                text = liveResourceText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onPreview,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_preview), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = onUnstage,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.action_unstage_one), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val floatingLabel = stringResource(
                if (isFloating) R.string.action_stop_floating_preview else R.string.action_floating_preview
            )
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                tooltip = { PlainTooltip { Text(floatingLabel) } },
                state = rememberTooltipState()
            ) {
                FilledTonalIconButton(
                    onClick = onToggleFloating,
                    modifier = Modifier.size(40.dp),
                    colors = if (isFloating) {
                        IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    } else {
                        IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = floatingLabel
                    )
                }
            }
            if (adbBridgeRunning) {
                val isBound = adbBinding != null
                val adbLabel = stringResource(
                    if (isBound) R.string.adb_bridge_action_unbind else R.string.adb_bridge_action_bind
                )
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { PlainTooltip { Text(adbLabel) } },
                    state = rememberTooltipState()
                ) {
                    FilledTonalIconButton(
                        onClick = if (isBound) onUnbindAdbDisplay else onBindAdbDisplay,
                        modifier = Modifier.size(40.dp),
                        colors = if (isBound) {
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        } else {
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = adbLabel
                        )
                    }
                }
            }
            val muteLabel = stringResource(
                if (metrics.muted) R.string.action_unmute_task else R.string.action_mute_task
            )
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                tooltip = { PlainTooltip { Text(muteLabel) } },
                state = rememberTooltipState()
            ) {
                FilledTonalIconButton(
                    onClick = onToggleMute,
                    modifier = Modifier.size(40.dp),
                    colors = if (metrics.muted) {
                        IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    } else {
                        IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                ) {
                    Icon(
                        imageVector = if (metrics.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = muteLabel
                    )
                }
            }
        }
    }
}
