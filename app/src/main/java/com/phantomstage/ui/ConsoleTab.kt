package com.phantomstage.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phantomstage.BuildConfig
import com.phantomstage.R
import com.phantomstage.model.DaemonStatus
import com.phantomstage.model.StageBeacon
import com.phantomstage.model.StageConfig
import com.phantomstage.model.StagedTaskInfo
import com.phantomstage.ui.theme.LocalStatusPalette

@Composable
fun ConsoleTab(
    isWide: Boolean,
    selfPackage: String,
    homePackages: Set<String>,
    lsposedActive: Boolean,
    rootAvailable: Boolean?,
    beacon: StageBeacon?,
    daemonStatus: DaemonStatus,
    config: StageConfig,
    isStartingDaemon: Boolean,
    blackoutCountdownSec: Int,
    onStartDaemon: () -> Unit,
    onEnsureVd: () -> Unit,
    onReleaseVd: () -> Unit,
    onTestBlackout5s: () -> Unit,
    onToggleBlackout: () -> Unit,
    onExitBlackout: () -> Unit,
    onStageTask: (Int) -> Unit,
    onUnstageTask: (Int) -> Unit,
    onUnstageAll: () -> Unit
) {
    var previewTask by remember { mutableStateOf<StagedTaskInfo?>(null) }
    val activePreviewTask = previewTask?.let { target ->
        daemonStatus.stagedTasks.firstOrNull { it.displayId == target.displayId } ?: target
    }
    if (activePreviewTask != null) {
        DisplayPreviewDialog(
            task = activePreviewTask,
            onDismiss = { previewTask = null },
            onUnstageTask = onUnstageTask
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
                        beacon = beacon,
                        daemonStatus = daemonStatus,
                        config = config,
                        isStartingDaemon = isStartingDaemon,
                        onStartDaemon = onStartDaemon,
                        onExitBlackout = onExitBlackout
                    )
                }
                item {
                    QuickControlsAndDiagnosticsCard(
                        beacon = beacon,
                        daemonStatus = daemonStatus,
                        blackoutCountdownSec = blackoutCountdownSec,
                        onTestBlackout5s = onTestBlackout5s,
                        onToggleBlackout = onToggleBlackout,
                        onStartDaemon = onStartDaemon,
                        onEnsureVd = onEnsureVd,
                        onReleaseVd = onReleaseVd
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
                        onPreviewTask = { previewTask = it },
                        onUnstageTask = onUnstageTask,
                        onUnstageAll = onUnstageAll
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
                    beacon = beacon,
                    daemonStatus = daemonStatus,
                    config = config,
                    isStartingDaemon = isStartingDaemon,
                    onStartDaemon = onStartDaemon,
                    onExitBlackout = onExitBlackout
                )
            }
            item {
                StagedTasksCard(
                    daemonStatus = daemonStatus,
                    onPreviewTask = { previewTask = it },
                    onUnstageTask = onUnstageTask,
                    onUnstageAll = onUnstageAll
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
            item {
                QuickControlsAndDiagnosticsCard(
                    beacon = beacon,
                    daemonStatus = daemonStatus,
                    blackoutCountdownSec = blackoutCountdownSec,
                    onTestBlackout5s = onTestBlackout5s,
                    onToggleBlackout = onToggleBlackout,
                    onStartDaemon = onStartDaemon,
                    onEnsureVd = onEnsureVd,
                    onReleaseVd = onReleaseVd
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
    beacon: StageBeacon?,
    daemonStatus: DaemonStatus,
    config: StageConfig,
    isStartingDaemon: Boolean,
    onStartDaemon: () -> Unit,
    onExitBlackout: () -> Unit
) {
    val statusPalette = LocalStatusPalette.current
    val buildMismatch = beacon != null && beacon.buildId.isNotEmpty() && beacon.buildId != BuildConfig.HOOK_BUILD_ID

    val (headline, containerColor, contentColor, icon) = when {
        beacon?.blackoutActive == true -> Quad(
            stringResource(R.string.status_blackout_active),
            statusPalette.activeContainer,
            statusPalette.onActiveContainer,
            Icons.Rounded.Bedtime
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
        config.lockScreenKeepAlive && config.powerKeyStageAndLock -> Quad(
            stringResource(R.string.status_ready_lockstage),
            statusPalette.okContainer,
            statusPalette.onOkContainer,
            Icons.Rounded.ScreenLockPortrait
        )
        else -> Quad(
            stringResource(R.string.status_ready_blackout),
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
                    if (beacon != null) {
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

            if (buildMismatch) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ) {
                    Text(
                        text = stringResource(R.string.status_build_mismatch, beacon.buildId, BuildConfig.HOOK_BUILD_ID),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusPill(
                    text = when (rootAvailable) {
                        true -> stringResource(R.string.pill_root_ok)
                        false -> stringResource(R.string.pill_root_no)
                        null -> stringResource(R.string.pill_root_checking)
                    },
                    ok = rootAvailable == true
                )
                StatusPill(
                    text = stringResource(if (beacon != null) R.string.pill_sys_active else R.string.pill_sys_inactive),
                    ok = beacon != null
                )
                StatusPill(
                    text = stringResource(if (daemonStatus.connected) R.string.pill_daemon_up else R.string.pill_daemon_down),
                    ok = daemonStatus.connected
                )
                if (beacon != null && beacon.lockScreenHooksCount > 0) {
                    StatusPill(
                        text = stringResource(R.string.pill_lock_hooks, beacon.lockScreenHooksCount),
                        ok = true
                    )
                }
                if (beacon != null && beacon.oemHooksCount > 0) {
                    StatusPill(
                        text = stringResource(R.string.pill_oem_hooks, beacon.oemHooksCount),
                        ok = true
                    )
                }
                if (daemonStatus.batteryPercent in 0..100) {
                    StatusPill(
                        text = stringResource(R.string.pill_battery, daemonStatus.batteryPercent),
                        ok = daemonStatus.batteryPercent > config.minBatteryPercent
                    )
                }
            }

            if (beacon?.blackoutActive == true) {
                Button(
                    onClick = onExitBlackout,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.action_exit_blackout))
                }
            } else if (!daemonStatus.connected && rootAvailable != false) {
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
        }
    }
}

@Composable
private fun StatusPill(text: String, ok: Boolean) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (ok) Color.Black.copy(alpha = 0.14f) else MaterialTheme.colorScheme.error.copy(alpha = 0.2f)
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
    onPreviewTask: (StagedTaskInfo) -> Unit,
    onUnstageTask: (Int) -> Unit,
    onUnstageAll: () -> Unit
) {
    val statusPalette = LocalStatusPalette.current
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
                Text(
                    text = stringResource(R.string.section_staged_tasks, daemonStatus.stagedTasks.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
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
                    StagedTaskRow(
                        task = task,
                        okContainer = statusPalette.okContainer,
                        onOkContainer = statusPalette.onOkContainer,
                        onPreview = { onPreviewTask(task) },
                        onUnstage = { onUnstageTask(task.taskId) }
                    )
                }
            }
        }
    }
}

@Composable
private fun StagedTaskRow(
    task: StagedTaskInfo,
    okContainer: Color,
    onOkContainer: Color,
    onPreview: () -> Unit,
    onUnstage: () -> Unit
) {
    val meta = rememberAppMeta(task.packageName)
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
                        overflow = TextOverflow.Ellipsis
                    )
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
                    color = okContainer
                ) {
                    Text(
                        text = stringResource(R.string.badge_display_frames, task.displayId, task.slotFrames) +
                            if (task.isRunning) " · ${stringResource(R.string.badge_running)}" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = onOkContainer,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
            StagedTaskThumbnail(
                displayId = task.displayId,
                slotFrames = task.slotFrames,
                onClick = onPreview
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onPreview,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_preview), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FilledTonalButton(
                onClick = onUnstage,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.action_unstage_one), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        OutlinedButton(onClick = { onStageTask(task.taskId) }) {
                            Text(stringResource(R.string.action_stage_task))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickControlsAndDiagnosticsCard(
    beacon: StageBeacon?,
    daemonStatus: DaemonStatus,
    blackoutCountdownSec: Int,
    onTestBlackout5s: () -> Unit,
    onToggleBlackout: () -> Unit,
    onStartDaemon: () -> Unit,
    onEnsureVd: () -> Unit,
    onReleaseVd: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onTestBlackout5s,
                    enabled = blackoutCountdownSec == 0,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Bedtime, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (blackoutCountdownSec > 0) {
                            stringResource(R.string.action_testing_blackout_countdown, blackoutCountdownSec)
                        } else {
                            stringResource(R.string.action_test_blackout_5s)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onToggleBlackout,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PhonelinkSetup, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_toggle_blackout),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.section_diagnostics),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (beacon == null) {
                        Text(
                            text = stringResource(R.string.diag_sys_waiting),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        Text(
                            text = "SysServer pid=${beacon.systemPid} | build=${beacon.buildId} | stage=${beacon.stage}\n" +
                                "powerKey=${beacon.powerKeyHooked} sleep=${beacon.goToSleepHooked} freezer=${beacon.freezerHooked} dispCtrl=${beacon.displayControlReady}\n" +
                                "oemHooks=${beacon.oemHooksCount} lockHooks=${beacon.lockScreenHooksCount} blackout=${beacon.blackoutActive} staged=${beacon.stagedCount}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val vdLabel = if (daemonStatus.vdIds.isEmpty()) "-" else daemonStatus.vdIds.joinToString(",")
                    Text(
                        text = "Daemon: ${if (daemonStatus.connected) "UP (pid=${daemonStatus.pid})" else "DOWN"} | VDs=${daemonStatus.vdCount} [$vdLabel]\n" +
                            "Frames=${daemonStatus.frameCount} | WakeLock=${daemonStatus.wakeLockHeld} | Bat=${daemonStatus.batteryPercent}%",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onStartDaemon, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.action_start_daemon), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onEnsureVd, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.action_create_vd), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onReleaseVd, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.action_release_vd), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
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
