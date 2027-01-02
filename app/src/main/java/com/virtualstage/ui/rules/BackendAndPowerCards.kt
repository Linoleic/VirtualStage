package com.virtualstage.ui.rules

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PhonelinkLock
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.virtualstage.R
import com.virtualstage.model.BackendMode
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageConfig
import com.virtualstage.receiver.StageNotificationHelper
import com.virtualstage.ui.BackendModeSwitchPolicy

@Composable
internal fun BackendModeCard(
    config: StageConfig,
    activeRuntimeMode: RuntimeMode,
    shizukuAvailable: Boolean,
    shizukuPermissionGranted: Boolean,
    shizukuBound: Boolean,
    stagedTaskCount: Int,
    rootAvailable: Boolean,
    isSwitchingBackend: Boolean,
    onSwitchBackendMode: (BackendMode, Boolean) -> Unit,
    onRequestShizukuPermission: () -> Unit
) {
    var pendingSwitchMode by remember { mutableStateOf<BackendMode?>(null) }

    pendingSwitchMode?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingSwitchMode = null },
            title = { Text(stringResource(R.string.backend_switch_staged_title)) },
            text = { Text(stringResource(R.string.backend_switch_staged_message, stagedTaskCount)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingSwitchMode = null
                        onSwitchBackendMode(target, true)
                    }
                ) {
                    Text(stringResource(R.string.backend_switch_staged_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSwitchMode = null }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }

    SettingsCard {
        SettingsSectionHeader(
            icon = Icons.Rounded.PhonelinkSetup,
            title = stringResource(R.string.rules_section_backend),
            subtitle = stringResource(R.string.backend_mode_desc),
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            iconTint = MaterialTheme.colorScheme.onSecondaryContainer
        )
        val modes = BackendMode.entries
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            modes.forEachIndexed { index, mode ->
                val label = when (mode) {
                    BackendMode.AUTO -> stringResource(R.string.backend_mode_auto)
                    BackendMode.ROOT_LSPOSED -> stringResource(R.string.backend_mode_root)
                    BackendMode.SHIZUKU -> stringResource(R.string.backend_mode_shizuku)
                }
                SegmentedButton(
                    selected = config.backendMode == mode,
                    enabled = !isSwitchingBackend,
                    onClick = {
                        if (mode == config.backendMode) return@SegmentedButton
                        if (stagedTaskCount > 0 && BackendModeSwitchPolicy.wouldChangeActiveBackend(
                                activeRuntimeMode = activeRuntimeMode,
                                targetMode = mode,
                                rootAvailable = rootAvailable
                            )
                        ) {
                            pendingSwitchMode = mode
                        } else {
                            onSwitchBackendMode(mode, false)
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                    icon = {}
                ) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val statusText = when {
            shizukuBound -> stringResource(R.string.shizuku_status_connected)
            shizukuAvailable && shizukuPermissionGranted -> stringResource(R.string.shizuku_status_ready)
            shizukuAvailable -> stringResource(R.string.shizuku_status_need_auth)
            else -> stringResource(R.string.shizuku_status_not_running)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ValueBadge(
                text = statusText,
                active = shizukuBound || (shizukuAvailable && shizukuPermissionGranted)
            )
            Spacer(Modifier.weight(1f))
            if (shizukuAvailable && !shizukuPermissionGranted) {
                FilledTonalButton(onClick = onRequestShizukuPermission) {
                    Text(stringResource(R.string.shizuku_action_authorize), maxLines = 1)
                }
            }
        }
        if (activeRuntimeMode == RuntimeMode.SHIZUKU) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Text(
                    text = stringResource(R.string.shizuku_lite_notice),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }
}

@Composable
internal fun PowerAndLockCard(
    config: StageConfig,
    activeRuntimeMode: RuntimeMode = RuntimeMode.NONE,
    blackoutCountdownSec: Int = 0,
    onChange: (StageConfig) -> Unit,
    onTestBlackout5s: () -> Unit = {},
    onToggleBlackout: () -> Unit = {},
    onNotificationPermissionGranted: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasNotifPerm by remember {
        mutableStateOf(StageNotificationHelper.hasNotificationPermission(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val nowGranted = StageNotificationHelper.hasNotificationPermission(context)
                val becameGranted = !hasNotifPerm && nowGranted
                hasNotifPerm = nowGranted
                if (becameGranted) {
                    onNotificationPermissionGranted()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val nowGranted = granted || StageNotificationHelper.hasNotificationPermission(context)
        hasNotifPerm = nowGranted
        if (nowGranted) {
            onNotificationPermissionGranted()
        }
    }

    fun requestOrOpenNotifPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || hasNotifPerm) return
        val activity = context as? Activity
        val prompted = StageNotificationHelper.hasPromptedNotificationPermission(context)
        val canAskAgain = !prompted || (
            activity != null && ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.POST_NOTIFICATIONS
            )
            )
        if (canAskAgain) {
            StageNotificationHelper.markNotificationPermissionPrompted(context)
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            StageNotificationHelper.openNotificationSettings(context)
        }
    }

    val hasHookCaps = activeRuntimeMode != RuntimeMode.SHIZUKU && config.backendMode != BackendMode.SHIZUKU
    val planAOverridesPowerKey = hasHookCaps && config.lockScreenKeepAlive && config.powerKeyStageAndLock
    var blackoutExpanded by remember(planAOverridesPowerKey, hasHookCaps) { mutableStateOf(hasHookCaps && !planAOverridesPowerKey) }

    SettingsCard {
        SettingsSectionHeader(
            icon = Icons.Rounded.PhonelinkLock,
            title = stringResource(R.string.rules_section_power_lock),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            iconTint = MaterialTheme.colorScheme.onPrimaryContainer
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RuleToggleItem(
                title = stringResource(R.string.rule_lock_keep_alive_title),
                description = if (hasHookCaps) {
                    stringResource(R.string.rule_lock_keep_alive_desc)
                } else {
                    stringResource(R.string.rule_requires_full_mode_hint)
                },
                checked = config.lockScreenKeepAlive,
                enabled = hasHookCaps,
                onCheckedChange = { onChange(config.copy(lockScreenKeepAlive = it)) }
            )
            SettingsDivider()
            RuleToggleItem(
                title = stringResource(R.string.rule_power_stage_lock_title),
                description = if (hasHookCaps) {
                    stringResource(R.string.rule_power_stage_lock_desc)
                } else {
                    stringResource(R.string.rule_requires_full_mode_hint)
                },
                checked = config.powerKeyStageAndLock,
                enabled = hasHookCaps && config.lockScreenKeepAlive,
                onCheckedChange = { onChange(config.copy(powerKeyStageAndLock = it)) }
            )
            SettingsDivider()
            RuleToggleItem(
                title = stringResource(R.string.rule_auto_leave_title),
                description = if (hasHookCaps) {
                    stringResource(R.string.rule_auto_leave_desc)
                } else {
                    stringResource(R.string.rule_requires_full_mode_hint)
                },
                checked = config.autoStageOnLeave,
                enabled = hasHookCaps,
                onCheckedChange = { onChange(config.copy(autoStageOnLeave = it)) }
            )
            SettingsDivider()
            RuleToggleItem(
                title = stringResource(R.string.rule_mute_staged_title),
                description = stringResource(R.string.rule_mute_staged_desc),
                checked = config.muteStagedApps,
                onCheckedChange = { onChange(config.copy(muteStagedApps = it)) }
            )
            SettingsDivider()
            RuleToggleItem(
                title = stringResource(R.string.rule_persistent_notif_title),
                description = stringResource(R.string.rule_persistent_notif_desc),
                checked = config.persistentStageNotification,
                onCheckedChange = { enabled ->
                    onChange(config.copy(persistentStageNotification = enabled))
                    if (enabled && !hasNotifPerm) {
                        requestOrOpenNotifPermission()
                    }
                }
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPerm) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { requestOrOpenNotifPermission() }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsOff,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.notif_permission_missing_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.notif_permission_missing_desc),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        text = stringResource(R.string.notif_permission_action_grant),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { blackoutExpanded = !blackoutExpanded }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.rules_section_blackout),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (!hasHookCaps) {
                            Text(
                                text = stringResource(R.string.rule_requires_full_mode_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (planAOverridesPowerKey) {
                            Text(
                                text = stringResource(R.string.rules_blackout_overridden_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    Icon(
                        imageVector = if (blackoutExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(R.string.rules_blackout_expand_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AnimatedVisibility(visible = blackoutExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        RuleToggleItem(
                            title = stringResource(R.string.rule_blackout_staged_title),
                            description = stringResource(R.string.rule_blackout_staged_desc),
                            checked = config.powerKeyBlackoutOnStaged,
                            enabled = hasHookCaps && !planAOverridesPowerKey,
                            onCheckedChange = { onChange(config.copy(powerKeyBlackoutOnStaged = it)) }
                        )
                        SettingsDivider()
                        RuleToggleItem(
                            title = stringResource(R.string.rule_blackout_front_title),
                            description = stringResource(R.string.rule_blackout_front_desc),
                            checked = config.powerKeyBlackoutOnWhitelistFront,
                            enabled = hasHookCaps && !planAOverridesPowerKey,
                            onCheckedChange = { onChange(config.copy(powerKeyBlackoutOnWhitelistFront = it)) }
                        )
                        SettingsDivider()
                        Spacer(Modifier.height(4.dp))
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val testLabel = if (blackoutCountdownSec > 0) {
                                stringResource(R.string.action_testing_blackout_countdown, blackoutCountdownSec)
                            } else {
                                stringResource(R.string.action_test_blackout_5s)
                            }
                            val toggleLabel = stringResource(R.string.action_toggle_blackout)
                            val fontScale = LocalConfiguration.current.fontScale
                            val stackButtons = maxWidth < 290.dp || fontScale > 1.1f ||
                                (maxWidth < 360.dp && (testLabel.length > 10 || toggleLabel.length > 10))
                            val btnPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)

                            if (stackButtons) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = onTestBlackout5s,
                                        enabled = hasHookCaps && blackoutCountdownSec == 0,
                                        contentPadding = btnPadding,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Rounded.Bedtime, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(text = testLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = onToggleBlackout,
                                        enabled = hasHookCaps,
                                        contentPadding = btnPadding,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Rounded.PhonelinkSetup, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(text = toggleLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilledTonalButton(
                                        onClick = onTestBlackout5s,
                                        enabled = hasHookCaps && blackoutCountdownSec == 0,
                                        contentPadding = btnPadding,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Rounded.Bedtime, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(text = testLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = onToggleBlackout,
                                        enabled = hasHookCaps,
                                        contentPadding = btnPadding,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Rounded.PhonelinkSetup, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(text = toggleLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
