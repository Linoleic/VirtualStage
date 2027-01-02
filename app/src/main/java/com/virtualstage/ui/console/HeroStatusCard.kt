package com.virtualstage.ui.console

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.ui.HeroPrimaryAction
import com.virtualstage.ui.rememberAppMeta
import com.virtualstage.ui.resolveHeroPrimaryAction
import com.virtualstage.ui.theme.LocalStatusPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HeroStatusCard(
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
                val copiedMsg = stringResource(R.string.adb_bridge_copied)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.2f),
                    contentColor = contentColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Virtual ADB", endpoint))
                            Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                        }
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Terminal,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.console_adb_bridge_badge, endpoint),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (extraPorts > 0) {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = contentColor.copy(alpha = 0.14f),
                                    contentColor = contentColor
                                ) {
                                    Text(
                                        text = stringResource(R.string.adb_bridge_extra_ports_suffix, extraPorts),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.adb_bridge_copy_addr),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 22.dp)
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
internal fun QuickControlsCard(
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

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
