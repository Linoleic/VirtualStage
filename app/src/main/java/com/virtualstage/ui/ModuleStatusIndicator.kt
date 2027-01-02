package com.virtualstage.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.virtualstage.BuildConfig
import com.virtualstage.R
import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageBeacon

internal enum class HeroPrimaryAction {
    NONE,
    EXIT_BLACKOUT,
    AUTHORIZE_SHIZUKU,
    OPEN_SHIZUKU,
    START_SHIZUKU_SERVICE,
    START_DAEMON
}

internal fun resolveHeroPrimaryAction(
    lsposedActive: Boolean,
    blackoutActive: Boolean,
    rootAvailable: Boolean?,
    backendMode: BackendMode,
    activeRuntimeMode: RuntimeMode,
    shizukuAvailable: Boolean,
    shizukuPermissionGranted: Boolean,
    daemonConnected: Boolean
): HeroPrimaryAction = when {
    lsposedActive && blackoutActive -> HeroPrimaryAction.EXIT_BLACKOUT
    (rootAvailable == false || backendMode == BackendMode.SHIZUKU) &&
        shizukuAvailable && !shizukuPermissionGranted -> HeroPrimaryAction.AUTHORIZE_SHIZUKU
    !daemonConnected &&
        (backendMode == BackendMode.SHIZUKU || rootAvailable == false) &&
        shizukuAvailable && shizukuPermissionGranted -> HeroPrimaryAction.START_SHIZUKU_SERVICE
    !daemonConnected && (
        (backendMode == BackendMode.SHIZUKU && !shizukuAvailable) ||
            (backendMode == BackendMode.AUTO && rootAvailable == false &&
                !shizukuAvailable && activeRuntimeMode != RuntimeMode.SHIZUKU)
        ) -> HeroPrimaryAction.OPEN_SHIZUKU
    !daemonConnected && rootAvailable == true && backendMode != BackendMode.SHIZUKU ->
        HeroPrimaryAction.START_DAEMON
    else -> HeroPrimaryAction.NONE
}

internal enum class ModuleIndicator {
    CHECKING,
    READY,
    RESTART_REQUIRED,
    DAEMON_OFFLINE,
    ERROR
}

internal fun shouldShowBuildMismatch(
    lsposedActive: Boolean,
    rootAvailable: Boolean?,
    activeRuntimeMode: RuntimeMode,
    beacon: StageBeacon?,
    expectedBuildId: String = BuildConfig.HOOK_BUILD_ID,
    expectedHookHash: String = BuildConfig.HOOK_CONTENT_HASH
): Boolean {
    if (beacon == null || activeRuntimeMode == RuntimeMode.SHIZUKU) return false
    if (!lsposedActive && rootAvailable != true) return false
    return beacon.isBuildMismatched(expectedBuildId, expectedHookHash)
}

internal fun resolveModuleIndicator(
    lsposedActive: Boolean,
    rootAvailable: Boolean?,
    beacon: StageBeacon?,
    daemonConnected: Boolean,
    expectedBuildId: String = BuildConfig.HOOK_BUILD_ID,
    expectedHookHash: String = BuildConfig.HOOK_CONTENT_HASH,
    activeRuntimeMode: RuntimeMode = RuntimeMode.NONE
): ModuleIndicator = when {
    activeRuntimeMode == RuntimeMode.SHIZUKU && daemonConnected -> ModuleIndicator.READY
    activeRuntimeMode == RuntimeMode.SHIZUKU -> ModuleIndicator.DAEMON_OFFLINE
    rootAvailable == false -> ModuleIndicator.ERROR
    beacon == null && !lsposedActive -> ModuleIndicator.ERROR
    beacon == null -> ModuleIndicator.RESTART_REQUIRED
    beacon.isBuildMismatched(expectedBuildId, expectedHookHash) -> ModuleIndicator.RESTART_REQUIRED
    !daemonConnected -> ModuleIndicator.DAEMON_OFFLINE
    rootAvailable == null -> ModuleIndicator.CHECKING
    else -> ModuleIndicator.READY
}

@Composable
internal fun moduleIndicatorColor(indicator: ModuleIndicator): Color = when (indicator) {
    ModuleIndicator.ERROR -> MaterialTheme.colorScheme.error
    ModuleIndicator.RESTART_REQUIRED, ModuleIndicator.DAEMON_OFFLINE -> {
        if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
            Color(0xFFFFD54F)
        } else {
            Color(0xFF9C6F00)
        }
    }
    ModuleIndicator.READY -> MaterialTheme.colorScheme.primary
    ModuleIndicator.CHECKING -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun ModuleIndicatorIcon(
    indicator: ModuleIndicator,
    modifier: Modifier = Modifier
) {
    val color = moduleIndicatorColor(indicator)
    when (indicator) {
        ModuleIndicator.CHECKING -> CircularProgressIndicator(
            modifier = modifier.size(20.dp),
            color = color,
            strokeWidth = 2.dp
        )
        ModuleIndicator.READY -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = color, modifier = modifier)
        ModuleIndicator.RESTART_REQUIRED -> Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = color, modifier = modifier)
        ModuleIndicator.DAEMON_OFFLINE -> Icon(Icons.Rounded.Bolt, contentDescription = null, tint = color, modifier = modifier)
        ModuleIndicator.ERROR -> Icon(Icons.Rounded.Warning, contentDescription = null, tint = color, modifier = modifier)
    }
}

@Composable
private fun moduleStatusDescription(indicator: ModuleIndicator): String = when (indicator) {
    ModuleIndicator.CHECKING -> stringResource(R.string.module_status_checking)
    ModuleIndicator.READY -> stringResource(R.string.module_status_ready)
    ModuleIndicator.RESTART_REQUIRED -> stringResource(R.string.module_status_restart)
    ModuleIndicator.DAEMON_OFFLINE -> stringResource(R.string.module_status_daemon_offline)
    ModuleIndicator.ERROR -> stringResource(R.string.module_status_error)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModuleStatusButton(
    state: MainUiState,
    onClick: () -> Unit
) {
    val indicator = resolveModuleIndicator(
        lsposedActive = state.lsposedActive,
        rootAvailable = state.rootAvailable,
        beacon = state.beacon,
        daemonConnected = state.daemonStatus.connected,
        activeRuntimeMode = state.activeRuntimeMode
    )
    val desc = stringResource(R.string.module_status_accessibility, moduleStatusDescription(indicator))
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(desc) } },
        state = rememberTooltipState()
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.semantics { contentDescription = desc }
        ) {
            ModuleIndicatorIcon(indicator = indicator, modifier = Modifier.size(22.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ModuleDiagnosticsOverlay(
    state: MainUiState,
    wide: Boolean,
    onRefresh: () -> Unit,
    onStartDaemon: () -> Unit,
    onEnsureVd: () -> Unit,
    onReleaseVd: () -> Unit,
    onOpenLogs: () -> Unit,
    onDismiss: () -> Unit
) {
    val indicator = resolveModuleIndicator(
        lsposedActive = state.lsposedActive,
        rootAvailable = state.rootAvailable,
        beacon = state.beacon,
        daemonConnected = state.daemonStatus.connected,
        activeRuntimeMode = state.activeRuntimeMode
    )
    val beacon = state.beacon
    val daemonStatus: DaemonStatus = state.daemonStatus

    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 8.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.module_status_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.preview_close))
                }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ModuleIndicatorIcon(indicator = indicator, modifier = Modifier.size(20.dp))
                        Text(
                            text = moduleStatusDescription(indicator),
                            style = MaterialTheme.typography.titleSmall,
                            color = moduleIndicatorColor(indicator)
                        )
                    }
                }
                item {
                    if (shouldShowBuildMismatch(
                            lsposedActive = state.lsposedActive,
                            rootAvailable = state.rootAvailable,
                            activeRuntimeMode = state.activeRuntimeMode,
                            beacon = beacon
                        )
                    ) {
                        val b = beacon!!
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val loadedLabel = "${b.buildId}${if (b.hookHash.isNotEmpty()) " (${b.hookHash})" else ""}"
                            val currentLabel = "${BuildConfig.HOOK_BUILD_ID} (${BuildConfig.HOOK_CONTENT_HASH})"
                            Text(
                                text = stringResource(R.string.status_build_mismatch, loadedLabel, currentLabel),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (beacon == null) {
                            Text(
                                text = stringResource(R.string.diag_sys_waiting),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(10.dp)
                            )
                        } else {
                            Text(
                                text = "SysServer pid=${beacon.systemPid} | build=${beacon.buildId} | hash=${beacon.hookHash.ifEmpty { "-" }} | stage=${beacon.stage}\n" +
                                    "powerKey=${beacon.powerKeyHooked} sleep=${beacon.goToSleepHooked} freezer=${beacon.freezerHooked} dispCtrl=${beacon.displayControlReady} audioFocus=${beacon.audioFocusHooked}\n" +
                                    "oemHooks=${beacon.oemHooksCount} lockHooks=${beacon.lockScreenHooksCount} blackout=${beacon.blackoutActive} staged=${beacon.stagedCount}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
                item {
                    val vdLabel = if (daemonStatus.vdIds.isEmpty()) "-" else daemonStatus.vdIds.joinToString(",")
                    val modeLabel = daemonStatus.mode.ifEmpty { state.activeRuntimeMode.name.lowercase() }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Mode: $modeLabel | Shizuku=${if (state.shizukuAvailable) "alive(auth=${state.shizukuPermissionGranted},bound=${state.shizukuBound})" else "off"}\n" +
                                "Daemon: ${if (daemonStatus.connected) "UP (pid=${daemonStatus.pid}, uid=${daemonStatus.uid})" else "DOWN"} | VDs=${daemonStatus.vdCount} [$vdLabel]\n" +
                                "Frames=${daemonStatus.frameCount} | WakeLock=${daemonStatus.wakeLockHeld} | Bat=${daemonStatus.batteryPercent}%",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                item {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = onStartDaemon) {
                            Text(stringResource(R.string.action_start_daemon), maxLines = 1)
                        }
                        OutlinedButton(onClick = onEnsureVd) {
                            Text(stringResource(R.string.action_create_vd), maxLines = 1)
                        }
                        OutlinedButton(onClick = onReleaseVd) {
                            Text(stringResource(R.string.action_release_vd), maxLines = 1)
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_refresh))
                        }
                        TextButton(onClick = onOpenLogs) {
                            Text(stringResource(R.string.action_view_logs))
                        }
                    }
                }
            }
        }
    }

    if (wide) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                modifier = Modifier
                    .padding(24.dp)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                tonalElevation = 6.dp
            ) {
                content()
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberBottomSheetState(
                initialValue = SheetValue.Hidden,
                enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
            )
        ) {
            content()
        }
    }
}
