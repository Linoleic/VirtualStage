package com.virtualstage.util

import android.content.Context
import android.os.Build
import com.virtualstage.BuildConfig
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.daemon.ShizukuBridge
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object DiagnosticReportCollector {

    fun collect(context: Context): String {
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
        val beacon = DaemonClient.readBeacon(context)
        val status = DaemonClient.queryStatus()
        val config = DaemonClient.readConfig(context)
        val rootOk = SuHelper.isRootAvailable()
        val lsposedSelf = SuHelper.isModuleActiveInLSPosed()
        val shizuku = ShizukuBridge.refreshStatus()

        return buildString {
            appendLine("=== VirtualStage Diagnostic Report ===")
            appendLine("Generated: $ts")
            appendLine("App: ${BuildConfig.APPLICATION_ID} v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Build: ${BuildConfig.HOOK_BUILD_ID} | HookHash: ${BuildConfig.HOOK_CONTENT_HASH}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("BackendPref: ${config.backendMode.name} | Root: $rootOk | LSPosedSelfHook: $lsposedSelf")
            appendLine("Shizuku: alive=${shizuku.binderAlive} auth=${shizuku.permissionGranted} bound=${shizuku.serviceBound} uid=${shizuku.shizukuUid} ver=${shizuku.shizukuVersion}")
            appendLine()

            appendLine("--- SystemServer Beacon ---")
            if (beacon == null) {
                appendLine("(null)")
            } else {
                appendLine(beacon.toJson())
            }
            appendLine()

            appendLine("--- StageDaemon Status ---")
            appendLine(
                "connected=${status.connected} mode=${status.mode.ifEmpty { "-" }} uid=${status.uid} transport=${DaemonClient.activeTransportName()} pid=${status.pid} vdCount=${status.vdCount} vdIds=${status.vdIds} " +
                    "frames=${status.frameCount} wakeLock=${status.wakeLockHeld} bat=${status.batteryPercent}% " +
                    "temp=${if (status.batteryTempC.isFinite()) "${status.batteryTempC}C" else "-"} " +
                    "power=${if (status.powerWatts.isFinite()) "${status.powerWatts}W" else "-"} " +
                    "history=${status.sessionHistoryCount}"
            )
            if (status.error.isNotEmpty()) {
                appendLine("error=${status.error}")
            }
            appendLine(
                "stagedTasks(${status.stagedTasks.size}): " + status.stagedTasks.joinToString { t ->
                    val m = t.metrics
                    "#${t.taskId}:${t.packageName}@D${t.displayId}[cpu=${m.cpuPercent}%,pss=${m.memoryPssKb}KB,fps=${m.fps},muted=${m.muted}]"
                }
            )
            appendLine()

            appendLine("--- StageConfig ---")
            appendLine(config.toJson())
            appendLine()

            if (rootOk) {
                appendSection("StageDaemon Cached Config (/data/local/tmp/virtualstage_config.json)") {
                    RootShellExecutor.default.executeShellWithOutput(
                        "cat /data/local/tmp/virtualstage_config.json 2>/dev/null || true",
                        timeoutSeconds = 2
                    )
                }
                appendSection("dumpsys display (VirtualStage / DisplayInfo)") {
                    RootShellExecutor.default.executeShellWithOutput(
                        "dumpsys display | grep -E 'DisplayDeviceInfo|VirtualStage|mDisplayGroupId' | head -n 40",
                        timeoutSeconds = 4
                    )
                }
                appendSection("logcat (VirtualStage-Hook / Daemon / Client)") {
                    RootShellExecutor.default.executeShellWithOutput(
                        "logcat -d -s VirtualStage-Hook VirtualStage-Daemon VirtualStage-Client | tail -n 60",
                        timeoutSeconds = 4
                    )
                }
                appendSection("LSPosed Module Log (latest)") {
                    RootShellExecutor.default.executeShellWithOutput(
                        "L=\$(ls -t /data/adb/lspd/log/modules_*.log 2>/dev/null | head -n 1); if [ -n \"\$L\" ]; then grep -i virtualstage \"\$L\" | tail -n 60; fi",
                        timeoutSeconds = 4
                    )
                }
            }
        }
    }

    private fun StringBuilder.appendSection(title: String, block: () -> List<String>) {
        appendLine("--- $title ---")
        val lines = runCatching(block).getOrDefault(emptyList())
        if (lines.isEmpty()) {
            appendLine("(empty)")
        } else {
            lines.forEach { appendLine(it) }
        }
        appendLine()
    }
}
