package com.virtualstage.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.virtualstage.BuildConfig
import com.virtualstage.PendingFullscreenPreviewRequest
import com.virtualstage.R
import com.virtualstage.model.BackendMode
import com.virtualstage.model.AdbBridgeBinding
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageSessionRecord
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.service.FloatingPreviewService
import com.virtualstage.ui.theme.LocalStatusPalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ConsoleTab(
    isWide: Boolean,
    selfPackage: String,
    homePackages: Set<String>,
    lsposedActive: Boolean,
    rootAvailable: Boolean?,
    activeRuntimeMode: RuntimeMode = RuntimeMode.NONE,
    shizukuAvailable: Boolean = false,
    shizukuPermissionGranted: Boolean = false,
    beacon: StageBeacon?,
    daemonStatus: DaemonStatus,
    sessionHistory: List<StageSessionRecord>,
    config: StageConfig,
    isStartingDaemon: Boolean,
    onStartDaemon: () -> Unit,
    onEnsureVd: () -> Unit,
    onReleaseVd: () -> Unit,
    onExitBlackout: () -> Unit,
    onRequestShizukuPermission: () -> Unit = {},
    onStageTask: (Int) -> Unit,
    onUnstageTask: (Int, Boolean) -> Unit,
    onUnstageAll: () -> Unit,
    onResumeTask: (Int, Int) -> Unit = { _, _ -> },
    onToggleTaskMute: (Int, Boolean) -> Unit,
    onBindAdbDisplay: (Int) -> Unit = {},
    onUnbindAdbDisplay: (Int) -> Unit = {},
    onClearSessionHistory: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    pendingFullscreenRequest: PendingFullscreenPreviewRequest? = null,
    onConsumeFullscreenRequest: () -> Unit = {}
) {
    val context = LocalContext.current
    val floatingDisplayId by FloatingPreviewService.activeDisplayId.collectAsState()
    var previewTask by remember { mutableStateOf<StagedTaskInfo?>(null) }
    var previewForceFullscreen by remember { mutableStateOf(false) }
    var showHistoryDialog by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(pendingFullscreenRequest?.requestId) {
        val req = pendingFullscreenRequest ?: return@LaunchedEffect
        if (floatingDisplayId != null) {
            FloatingPreviewService.stop(context)
        }
        val target = daemonStatus.stagedTasks.firstOrNull {
            it.displayId == req.displayId || it.taskId == req.taskId
        } ?: StagedTaskInfo(
            taskId = req.taskId,
            packageName = req.packageName,
            topActivity = "",
            displayId = req.displayId,
            visible = true,
            isRunning = true
        )
        previewForceFullscreen = true
        previewTask = target
        onConsumeFullscreenRequest()
    }

    val launchFloatingForTask: (StagedTaskInfo, String) -> Unit = { task, label ->
        if (floatingDisplayId == task.displayId) {
            FloatingPreviewService.stop(context)
        } else if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(context, R.string.msg_overlay_permission_needed, Toast.LENGTH_LONG).show()
            val permIntent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
        } else {
            FloatingPreviewService.start(context, task.taskId, task.displayId, task.packageName, label)
        }
    }

    val openDialogPreview: (StagedTaskInfo) -> Unit = { task ->
        if (floatingDisplayId != null) {
            FloatingPreviewService.stop(context)
        }
        previewForceFullscreen = false
        previewTask = task
    }

    val activePreviewTask = previewTask?.let { target ->
        daemonStatus.stagedTasks.firstOrNull { it.displayId == target.displayId } ?: target
    }
    if (activePreviewTask != null) {
        val activeLabel = rememberAppMeta(activePreviewTask.packageName).label
        DisplayPreviewDialog(
            task = activePreviewTask,
            onDismiss = {
                previewForceFullscreen = false
                previewTask = null
            },
            onUnstageTask = { tid -> onUnstageTask(tid, true) },
            onPopOutFloating = {
                previewForceFullscreen = false
                previewTask = null
                launchFloatingForTask(activePreviewTask, activeLabel)
            },
            onResumeTask = onResumeTask,
            onEndStagingTask = { tid -> onUnstageTask(tid, false) },
            initialFullscreenOverride = if (previewForceFullscreen) true else null
        )
    }

    if (showClearHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            title = { Text(stringResource(R.string.history_clear_confirm_title)) },
            text = { Text(stringResource(R.string.history_clear_confirm_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearHistoryConfirm = false
                        showHistoryDialog = false
                        onClearSessionHistory()
                    }
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    if (showHistoryDialog) {
        SessionHistoryDialog(
            records = sessionHistory,
            onRequestClear = { showClearHistoryConfirm = true },
            onDismiss = { showHistoryDialog = false }
        )
    }

    if (isWide) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    HeroStatusCard(
                        lsposedActive = lsposedActive,
                        rootAvailable = rootAvailable,
                        activeRuntimeMode = activeRuntimeMode,
                        shizukuAvailable = shizukuAvailable,
                        shizukuPermissionGranted = shizukuPermissionGranted,
                        beacon = beacon,
                        daemonStatus = daemonStatus,
                        config = config,
                        isStartingDaemon = isStartingDaemon,
                        onStartDaemon = onStartDaemon,
                        onExitBlackout = onExitBlackout,
                        onRequestShizukuPermission = onRequestShizukuPermission
                    )
                }
                item {
                    QuickControlsCard(
                        onOpenDiagnostics = onOpenDiagnostics
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    StagedTasksCard(
                        daemonStatus = daemonStatus,
                        floatingDisplayId = floatingDisplayId,
                        onPreviewTask = openDialogPreview,
                        onToggleFloating = launchFloatingForTask,
                        onUnstageTask = { tid -> onUnstageTask(tid, false) },
                        onUnstageAll = onUnstageAll,
                        onToggleTaskMute = onToggleTaskMute,
                        onBindAdbDisplay = onBindAdbDisplay,
                        onUnbindAdbDisplay = onUnbindAdbDisplay
                    )
                }
                item {
                    Display0TasksCard(
                        selfPackage = selfPackage,
                        homePackages = homePackages,
                        daemonStatus = daemonStatus,
                        whitelist = config.whitelistPackages,
                        onStageTask = onStageTask
                    )
                }
                if (sessionHistory.isNotEmpty()) {
                    item {
                        SessionHistoryCard(
                            records = sessionHistory,
                            onViewAll = { showHistoryDialog = true },
                            onRequestClear = { showClearHistoryConfirm = true }
                        )
                    }
                }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                HeroStatusCard(
                    lsposedActive = lsposedActive,
                    rootAvailable = rootAvailable,
                    activeRuntimeMode = activeRuntimeMode,
                    shizukuAvailable = shizukuAvailable,
                    shizukuPermissionGranted = shizukuPermissionGranted,
                    beacon = beacon,
                    daemonStatus = daemonStatus,
                    config = config,
                    isStartingDaemon = isStartingDaemon,
                    onStartDaemon = onStartDaemon,
                    onExitBlackout = onExitBlackout,
                    onRequestShizukuPermission = onRequestShizukuPermission
                )
            }
            item {
                StagedTasksCard(
                    daemonStatus = daemonStatus,
                    floatingDisplayId = floatingDisplayId,
                    onPreviewTask = openDialogPreview,
                    onToggleFloating = launchFloatingForTask,
                    onUnstageTask = { tid -> onUnstageTask(tid, false) },
                    onUnstageAll = onUnstageAll,
                    onToggleTaskMute = onToggleTaskMute,
                    onBindAdbDisplay = onBindAdbDisplay,
                    onUnbindAdbDisplay = onUnbindAdbDisplay
                )
            }
            item {
                Display0TasksCard(
                    selfPackage = selfPackage,
                    homePackages = homePackages,
                    daemonStatus = daemonStatus,
                    whitelist = config.whitelistPackages,
                    onStageTask = onStageTask
                )
            }
            if (sessionHistory.isNotEmpty()) {
                item {
                    SessionHistoryCard(
                        records = sessionHistory,
                        onViewAll = { showHistoryDialog = true },
                        onRequestClear = { showClearHistoryConfirm = true }
                    )
                }
            }
            item {
                QuickControlsCard(
                    onOpenDiagnostics = onOpenDiagnostics
                )
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroStatusCard(
    lsposedActive: Boolean,
    rootAvailable: Boolean?,
    activeRuntimeMode: RuntimeMode = RuntimeMode.NONE,
    shizukuAvailable: Boolean = false,
    shizukuPermissionGranted: Boolean = false,
    beacon: StageBeacon?,
    daemonStatus: DaemonStatus,
    config: StageConfig,
    isStartingDaemon: Boolean,
    onStartDaemon: () -> Unit,
    onExitBlackout: () -> Unit,
    onRequestShizukuPermission: () -> Unit = {}
) {
    val context = LocalContext.current
    val statusPalette = LocalStatusPalette.current
    val isShizukuMode = activeRuntimeMode == RuntimeMode.SHIZUKU
    val preferShizukuFlow = isShizukuMode ||
        config.backendMode == BackendMode.SHIZUKU ||
        (rootAvailable == false && config.backendMode == BackendMode.AUTO)
    val primaryAction = resolveHeroPrimaryAction(
        lsposedActive = lsposedActive,
        blackoutActive = beacon?.blackoutActive == true,
        rootAvailable = rootAvailable,
        backendMode = config.backendMode,
        activeRuntimeMode = activeRuntimeMode,
        shizukuAvailable = shizukuAvailable,
        shizukuPermissionGranted = shizukuPermissionGranted,
        daemonConnected = daemonStatus.connected
    )

    val (headline, containerColor, contentColor, icon) = when {
        lsposedActive && beacon?.blackoutActive == true -> Quad(
            stringResource(R.string.status_blackout_active),
            statusPalette.activeContainer,
            statusPalette.onActiveContainer,
            Icons.Rounded.Bedtime
        )
        isShizukuMode && daemonStatus.connected -> Quad(
            stringResource(R.string.status_shizuku_ready),
            statusPalette.okContainer,
            statusPalette.onOkContainer,
            Icons.Rounded.CheckCircle
        )
        primaryAction == HeroPrimaryAction.START_SHIZUKU_SERVICE || isShizukuMode -> Quad(
            stringResource(R.string.status_shizuku_daemon_down),
            statusPalette.warnContainer,
            statusPalette.onWarnContainer,
            Icons.Rounded.Bolt
        )
        primaryAction == HeroPrimaryAction.AUTHORIZE_SHIZUKU -> Quad(
            stringResource(R.string.shizuku_status_need_auth),
            statusPalette.warnContainer,
            statusPalette.onWarnContainer,
            Icons.Rounded.Bolt
        )
        primaryAction == HeroPrimaryAction.OPEN_SHIZUKU -> Quad(
            stringResource(
                if (config.backendMode == BackendMode.SHIZUKU) {
                    R.string.shizuku_status_not_running
                } else {
                    R.string.status_no_root_or_shizuku
                }
            ),
            statusPalette.warnContainer,
            statusPalette.onWarnContainer,
            Icons.Rounded.Bolt
        )
        rootAvailable == false -> Quad(
            stringResource(R.string.status_no_root),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Rounded.Warning
        )
        beacon == null && !lsposedActive -> Quad(
            stringResource(R.string.status_hook_inactive),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Rounded.Warning
        )
        beacon == null -> Quad(
            stringResource(R.string.status_hook_self_only),
            statusPalette.warnContainer,
            statusPalette.onWarnContainer,
            Icons.Rounded.RestartAlt
        )
        !daemonStatus.connected -> Quad(
            stringResource(R.string.status_daemon_down),
            statusPalette.warnContainer,
            statusPalette.onWarnContainer,
            Icons.Rounded.Bolt
        )
        else -> Quad(
            stringResource(R.string.status_ready),
            statusPalette.okContainer,
            statusPalette.onOkContainer,
            Icons.Rounded.CheckCircle
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (primaryAction == HeroPrimaryAction.OPEN_SHIZUKU && config.backendMode == BackendMode.AUTO) {
                        Text(
                            text = stringResource(R.string.status_no_root_or_shizuku_desc),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else if (beacon != null) {
                        val topPkg = beacon.topDisplay0Package
                        val topMeta = if (topPkg.isNotEmpty()) rememberAppMeta(topPkg) else null
                        if (topMeta != null) {
                            Text(
                                text = stringResource(R.string.hero_front_app, topMeta.label),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            val gapPills = buildList {
                if (primaryAction == HeroPrimaryAction.OPEN_SHIZUKU) {
                    if (config.backendMode == BackendMode.AUTO) {
                        add(stringResource(R.string.pill_root_no) to true)
                    } else {
                        add(stringResource(R.string.pill_shizuku_lite) to false)
                    }
                    add(stringResource(R.string.shizuku_status_not_running) to false)
                } else if (preferShizukuFlow) {
                    add(stringResource(R.string.pill_shizuku_lite) to false)
                } else {
                    when (rootAvailable) {
                        false -> add(stringResource(R.string.pill_root_no) to true)
                        null -> add(stringResource(R.string.pill_root_checking) to false)
                        true -> Unit
                    }
                    if (beacon == null) {
                        add(stringResource(R.string.pill_sys_inactive) to true)
                    }
                    if (config.lockScreenKeepAlive && beacon != null && beacon.lockScreenHooksCount == 0) {
                        add(stringResource(R.string.pill_lock_hooks_missing) to true)
                    }
                }
                if (!daemonStatus.connected &&
                    primaryAction != HeroPrimaryAction.AUTHORIZE_SHIZUKU &&
                    primaryAction != HeroPrimaryAction.OPEN_SHIZUKU
                ) {
                    add(stringResource(R.string.pill_daemon_down) to true)
                }
                if (config.minBatteryPercent > 0 && daemonStatus.batteryPercent in 0..config.minBatteryPercent) {
                    add(stringResource(R.string.pill_battery_low, daemonStatus.batteryPercent) to true)
                }
                if (config.maxBatteryTempC > 0 && daemonStatus.batteryTempC >= config.maxBatteryTempC) {
                    add(stringResource(R.string.pill_overheat, daemonStatus.batteryTempC.toInt()) to true)
                }
            }
            if (gapPills.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    gapPills.forEach { (text, isError) ->
                        StatusPill(text = text, isError = isError)
                    }
                }
            }

            if (daemonStatus.adbBridge.running) {
                val bridge = daemonStatus.adbBridge
                val displayHost = if (bridge.allowLan && bridge.lanIp.isNotEmpty()) bridge.lanIp else "127.0.0.1"
                val endpoint = "$displayHost:${bridge.port}"
                val detail = if (bridge.boundDisplayId > 0) {
                    stringResource(R.string.adb_bridge_vd_bound, bridge.boundDisplayId, bridge.activeClients)
                } else {
                    stringResource(R.string.adb_bridge_vd_lazy, bridge.activeClients)
                }
                val extraPorts = bridge.bindings.count { !it.primary }
                val extraSuffix = if (extraPorts > 0) {
                    " · ${stringResource(R.string.adb_bridge_extra_ports_suffix, extraPorts)}"
                } else {
                    ""
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.2f),
                    contentColor = contentColor
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${stringResource(R.string.console_adb_bridge_badge, endpoint)} · $detail$extraSuffix",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            when (primaryAction) {
                HeroPrimaryAction.EXIT_BLACKOUT -> {
                    Button(
                        onClick = onExitBlackout,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.action_exit_blackout))
                    }
                }
                HeroPrimaryAction.AUTHORIZE_SHIZUKU -> {
                    Button(
                        onClick = onRequestShizukuPermission,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.shizuku_action_authorize))
                    }
                }
                HeroPrimaryAction.OPEN_SHIZUKU -> {
                    val launchIntent = remember(context) {
                        context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    }
                    Button(
                        onClick = {
                            val target = launchIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(target) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(
                                if (launchIntent != null) R.string.shizuku_action_open_app
                                else R.string.shizuku_action_get_app
                            )
                        )
                    }
                }
                HeroPrimaryAction.START_SHIZUKU_SERVICE -> {
                    Button(
                        onClick = onStartDaemon,
                        enabled = !isStartingDaemon,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isStartingDaemon) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.action_starting_daemon))
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.shizuku_action_connect))
                        }
                    }
                }
                HeroPrimaryAction.START_DAEMON -> {
                    Button(
                        onClick = onStartDaemon,
                        enabled = !isStartingDaemon,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isStartingDaemon) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.action_starting_daemon))
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_start_daemon))
                        }
                    }
                }
                HeroPrimaryAction.NONE -> Unit
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, isError: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.2f) else Color.Black.copy(alpha = 0.14f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun StagedTasksCard(
    daemonStatus: DaemonStatus,
    floatingDisplayId: Int?,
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
                        modifier = Modifier.clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Virtual ADB", addr))
                            Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.adb_bridge_chip_port, adbBinding.port),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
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
                        IconButtonDefaults.filledTonalIconButtonColors()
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
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        } else {
                            IconButtonDefaults.filledTonalIconButtonColors()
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
                    modifier = Modifier.size(40.dp)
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

@Composable
private fun Display0TasksCard(
    selfPackage: String,
    homePackages: Set<String>,
    daemonStatus: DaemonStatus,
    whitelist: Set<String>,
    onStageTask: (Int) -> Unit
) {
    val candidates = remember(daemonStatus.display0Tasks, selfPackage, homePackages) {
        daemonStatus.display0Tasks
            .filter {
                it.packageName != selfPackage &&
                    it.packageName != "com.android.systemui" &&
                    it.packageName !in homePackages
            }
            .take(8)
    }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.section_display0_tasks),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.empty_display0_tasks),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                candidates.forEachIndexed { idx, task ->
                    if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    val meta = rememberAppMeta(task.packageName)
                    val isWhitelisted = task.packageName in whitelist
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppIconThumb(packageName = task.packageName, contentDescription = meta.label, size = 38.dp)
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = meta.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isWhitelisted) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer
                                    ) {
                                        Text(
                                            text = stringResource(R.string.badge_whitelisted),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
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
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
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
                        }
                        OutlinedButton(
                            onClick = { onStageTask(task.taskId) },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
                        ) {
                            Text(stringResource(R.string.action_stage_task))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickControlsCard(
    onOpenDiagnostics: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Box(modifier = Modifier.padding(14.dp)) {
            OutlinedButton(
                onClick = onOpenDiagnostics,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.action_open_diagnostics),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)

@Composable
private fun SessionHistoryCard(
    records: List<StageSessionRecord>,
    onViewAll: () -> Unit,
    onRequestClear: () -> Unit
) {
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_session_history, records.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row {
                    if (records.size > 3) {
                        TextButton(onClick = onViewAll) {
                            Text(stringResource(R.string.action_view_all_history))
                        }
                    }
                    TextButton(onClick = onRequestClear) {
                        Text(stringResource(R.string.action_clear_history))
                    }
                }
            }

            records.take(3).forEachIndexed { idx, rec ->
                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                SessionHistoryRow(record = rec)
            }
        }
    }
}

@Composable
private fun SessionHistoryRow(record: StageSessionRecord) {
    val meta = rememberAppMeta(record.packageName)
    val timeLabel = remember(record.endTimeMs) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(record.endTimeMs))
    }
    val reasonLabel = when (record.endReason) {
        "returned" -> stringResource(R.string.history_reason_returned)
        "unstaged" -> stringResource(R.string.history_reason_unstaged)
        "released" -> stringResource(R.string.history_reason_released)
        "shutdown" -> stringResource(R.string.history_reason_shutdown)
        "overheat" -> stringResource(R.string.history_reason_overheat)
        "low_battery" -> stringResource(R.string.history_reason_low_battery)
        else -> stringResource(R.string.history_reason_exited)
    }
    val metricsLine = remember(record) {
        buildList {
            if (record.avgCpuPercent >= 0f) {
                add("CPU ${ResourceFormatters.formatCpu(record.avgCpuPercent)}")
            }
            if (record.peakMemoryPssKb > 0L) {
                add("RAM ${ResourceFormatters.formatMemoryMb(record.peakMemoryPssKb)}")
            }
            if (record.avgFps >= 0f) {
                add("${record.avgFps.toInt()} fps")
            }
            if (record.startBatteryPercent in 0..100 && record.endBatteryPercent in 0..100) {
                add("${record.startBatteryPercent}%→${record.endBatteryPercent}%")
            }
            ResourceFormatters.formatTemp(record.peakBatteryTempC).takeIf { it.isNotEmpty() }?.let { add("Max $it") }
            val netTotal = record.rxBytes + record.txBytes
            if (netTotal > 0L) add("Net ${ResourceFormatters.formatBytes(netTotal)}")
        }.joinToString(" · ")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AppIconThumb(packageName = record.packageName, contentDescription = meta.label, size = 34.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = meta.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${ResourceFormatters.formatDuration(record.durationSec)} · $reasonLabel · $timeLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (metricsLine.isNotEmpty()) {
                Text(
                    text = metricsLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SessionHistoryDialog(
    records: List<StageSessionRecord>,
    onRequestClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_dialog_title)) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(records, key = { it.id }) { rec ->
                    SessionHistoryRow(record = rec)
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 6.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.preview_close))
            }
        },
        dismissButton = {
            if (records.isNotEmpty()) {
                TextButton(onClick = onRequestClear) {
                    Text(stringResource(R.string.action_clear_history))
                }
            }
        }
    )
}
