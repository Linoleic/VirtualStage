package com.virtualstage.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.virtualstage.PendingFullscreenPreviewRequest
import com.virtualstage.R
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageSessionRecord
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.service.FloatingPreviewService
import com.virtualstage.ui.console.BatchStageDialog
import com.virtualstage.ui.console.Display0TasksCard
import com.virtualstage.ui.console.HeroStatusCard
import com.virtualstage.ui.console.QuickControlsCard
import com.virtualstage.ui.console.SessionHistoryCard
import com.virtualstage.ui.console.SessionHistoryDialog
import com.virtualstage.ui.console.StagedTasksCard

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
    installedApps: List<AppEntry> = emptyList(),
    automationConfig: AppAutomationConfig = AppAutomationConfig(),
    isBatchStaging: Boolean = false,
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
    onBatchStage: (List<String>, Boolean) -> Unit = { _, _ -> },
    onSaveBatchPreset: (List<String>) -> Unit = {},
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
    var showBatchStageDialog by remember { mutableStateOf(false) }

    val canShowBatchStage = config.whitelistPackages.isNotEmpty() ||
        automationConfig.batchStagePackages.isNotEmpty() ||
        automationConfig.adbPortRules.isNotEmpty()
    val stagedPackages = remember(daemonStatus.stagedTasks) {
        daemonStatus.stagedTasks.map { it.packageName }.toSet()
    }
    val batchPresetPendingCount = remember(automationConfig.batchStagePackages, stagedPackages) {
        automationConfig.batchStagePackages.count { it !in stagedPackages }
    }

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

    if (showBatchStageDialog) {
        BatchStageDialog(
            installedApps = installedApps,
            whitelist = config.whitelistPackages,
            stagedPackages = stagedPackages,
            automationConfig = automationConfig,
            onDismiss = { showBatchStageDialog = false },
            onSavePresetOnly = { pkgs ->
                showBatchStageDialog = false
                onSaveBatchPreset(pkgs)
            },
            onLaunchSelected = { pkgs, savePreset ->
                showBatchStageDialog = false
                onBatchStage(pkgs, savePreset)
            }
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
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    StagedTasksCard(
                        daemonStatus = daemonStatus,
                        floatingDisplayId = floatingDisplayId,
                        batchPresetCount = automationConfig.batchStagePackages.size,
                        batchPresetPendingCount = batchPresetPendingCount,
                        canShowBatchStage = canShowBatchStage,
                        isBatchStaging = isBatchStaging,
                        onQuickBatchStage = { onBatchStage(automationConfig.batchStagePackages, false) },
                        onOpenBatchStageDialog = { showBatchStageDialog = true },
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
                    batchPresetCount = automationConfig.batchStagePackages.size,
                    batchPresetPendingCount = batchPresetPendingCount,
                    canShowBatchStage = canShowBatchStage,
                    isBatchStaging = isBatchStaging,
                    onQuickBatchStage = { onBatchStage(automationConfig.batchStagePackages, false) },
                    onOpenBatchStageDialog = { showBatchStageDialog = true },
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
