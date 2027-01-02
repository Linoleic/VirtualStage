package com.virtualstage.ui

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.AdbBridgeStatus
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.BackendMode
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageConfig
import com.virtualstage.ui.rules.AboutCard
import com.virtualstage.ui.rules.AdbBridgeCard
import com.virtualstage.ui.rules.AppearanceCard
import com.virtualstage.ui.rules.BackendModeCard
import com.virtualstage.ui.rules.ConfigManagementCard
import com.virtualstage.ui.rules.PowerAndLockCard
import com.virtualstage.ui.rules.SafetyCard
import com.virtualstage.ui.rules.VirtualDisplayAndFloatingCard

@Composable
fun RulesTab(
    isWide: Boolean,
    config: StageConfig,
    automationConfig: AppAutomationConfig = AppAutomationConfig(),
    adbBridgeStatus: AdbBridgeStatus = AdbBridgeStatus(),
    activeRuntimeMode: RuntimeMode = RuntimeMode.NONE,
    shizukuAvailable: Boolean = false,
    shizukuPermissionGranted: Boolean = false,
    shizukuBound: Boolean = false,
    stagedTaskCount: Int = 0,
    rootAvailable: Boolean = false,
    isSwitchingBackend: Boolean = false,
    blackoutCountdownSec: Int = 0,
    onChange: (StageConfig) -> Unit,
    onImportAutomationConfig: (AppAutomationConfig) -> Unit = {},
    onSwitchBackendMode: (BackendMode, Boolean) -> Unit = { mode, _ -> onChange(config.copy(backendMode = mode)) },
    onResetDefaults: () -> Unit,
    onTestBlackout5s: () -> Unit = {},
    onToggleBlackout: () -> Unit = {},
    onRequestShizukuPermission: () -> Unit = {},
    onNotificationPermissionGranted: () -> Unit = {},
    onUnbindAdbDisplay: (Int) -> Unit = {}
) {
    var showResetDialog by remember { mutableStateOf(false) }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.reset_confirm_title)) },
            text = { Text(stringResource(R.string.reset_confirm_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetDefaults()
                    }
                ) {
                    Text(stringResource(R.string.dialog_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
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
                    BackendModeCard(
                        config = config,
                        activeRuntimeMode = activeRuntimeMode,
                        shizukuAvailable = shizukuAvailable,
                        shizukuPermissionGranted = shizukuPermissionGranted,
                        shizukuBound = shizukuBound,
                        stagedTaskCount = stagedTaskCount,
                        rootAvailable = rootAvailable,
                        isSwitchingBackend = isSwitchingBackend,
                        onSwitchBackendMode = onSwitchBackendMode,
                        onRequestShizukuPermission = onRequestShizukuPermission
                    )
                }
                item {
                    PowerAndLockCard(
                        config = config,
                        activeRuntimeMode = activeRuntimeMode,
                        blackoutCountdownSec = blackoutCountdownSec,
                        onChange = onChange,
                        onTestBlackout5s = onTestBlackout5s,
                        onToggleBlackout = onToggleBlackout,
                        onNotificationPermissionGranted = onNotificationPermissionGranted
                    )
                }
                item { VirtualDisplayAndFloatingCard(config = config, onChange = onChange) }
                item {
                    ConfigManagementCard(
                        config = config,
                        automationConfig = automationConfig,
                        onImportConfig = onChange,
                        onImportAutomationConfig = onImportAutomationConfig,
                        onRequestReset = { showResetDialog = true }
                    )
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { SafetyCard(config = config, onChange = onChange) }
                item {
                    AdbBridgeCard(
                        config = config,
                        status = adbBridgeStatus,
                        onChange = onChange,
                        onUnbindDisplay = onUnbindAdbDisplay
                    )
                }
                item { AppearanceCard() }
                item { AboutCard() }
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
                BackendModeCard(
                    config = config,
                    activeRuntimeMode = activeRuntimeMode,
                    shizukuAvailable = shizukuAvailable,
                    shizukuPermissionGranted = shizukuPermissionGranted,
                    shizukuBound = shizukuBound,
                    stagedTaskCount = stagedTaskCount,
                    rootAvailable = rootAvailable,
                    isSwitchingBackend = isSwitchingBackend,
                    onSwitchBackendMode = onSwitchBackendMode,
                    onRequestShizukuPermission = onRequestShizukuPermission
                )
            }
            item {
                PowerAndLockCard(
                    config = config,
                    activeRuntimeMode = activeRuntimeMode,
                    blackoutCountdownSec = blackoutCountdownSec,
                    onChange = onChange,
                    onTestBlackout5s = onTestBlackout5s,
                    onToggleBlackout = onToggleBlackout,
                    onNotificationPermissionGranted = onNotificationPermissionGranted
                )
            }
            item { VirtualDisplayAndFloatingCard(config = config, onChange = onChange) }
            item {
                AdbBridgeCard(
                    config = config,
                    status = adbBridgeStatus,
                    onChange = onChange,
                    onUnbindDisplay = onUnbindAdbDisplay
                )
            }
            item { SafetyCard(config = config, onChange = onChange) }
            item { AppearanceCard() }
            item {
                ConfigManagementCard(
                    config = config,
                    automationConfig = automationConfig,
                    onImportConfig = onChange,
                    onImportAutomationConfig = onImportAutomationConfig,
                    onRequestReset = { showResetDialog = true }
                )
            }
            item { AboutCard() }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}
