package com.virtualstage.daemon

import android.content.Context
import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.StageConfig
import com.virtualstage.util.RootShellExecutor
import org.json.JSONObject

/**
 * Manages Root and Shizuku backend health checks, idle cleanup, and startup.
 */
internal object BackendLifecycleManager {

    fun queryOldBackendIdle(newMode: BackendMode, rootAvailable: Boolean): OldBackendCheck {
        return when (newMode) {
            BackendMode.SHIZUKU -> {
                val rootStatusRaw = DaemonTransport.sendRootCommand("STATUS") ?: return OldBackendCheck.ALREADY_STOPPED
                val status = DaemonStatus.fromJson(rootStatusRaw)
                if (!status.connected) {
                    OldBackendCheck.UNKNOWN_ALIVE_ERROR
                } else if (status.stagedTasks.isEmpty()) {
                    OldBackendCheck.IDLE_RUNNING
                } else {
                    OldBackendCheck.BUSY_WITH_TASKS
                }
            }
            BackendMode.ROOT_LSPOSED -> queryShizukuIdleState()
            BackendMode.AUTO -> if (rootAvailable) queryShizukuIdleState() else OldBackendCheck.ALREADY_STOPPED
        }
    }

    fun cleanupUnusedBackend(newMode: BackendMode, rootAvailable: Boolean): Boolean {
        val check = queryOldBackendIdle(newMode, rootAvailable)
        if (check != OldBackendCheck.IDLE_RUNNING) return false
        return when (newMode) {
            BackendMode.SHIZUKU -> {
                if (DaemonTransport.sendRootCommand("SHUTDOWN") == null) return false
                waitUntilGone(timeoutMs = 1000L, stepMs = 80L) {
                    DaemonTransport.sendRootCommand("PING") == null
                }
            }
            BackendMode.ROOT_LSPOSED,
            BackendMode.AUTO -> {
                ShizukuBridge.unbind(destroy = true)
                waitUntilGone(timeoutMs = 1000L, stepMs = 80L) {
                    !ShizukuBridge.isBound()
                }
            }
        }
    }

    fun ensureDaemonRunning(context: Context): Boolean {
        val cfg = ConfigRepository.readConfig(context)
        DaemonTransport.preferredBackendMode = cfg.backendMode

        return when (cfg.backendMode) {
            BackendMode.SHIZUKU -> ensureShizukuDaemonRunning(context, cfg)
            BackendMode.ROOT_LSPOSED -> ensureRootDaemonRunning(context)
            BackendMode.AUTO -> {
                if (ensureRootDaemonRunning(context)) {
                    true
                } else {
                    ensureShizukuDaemonRunning(context, cfg)
                }
            }
        }
    }

    private fun queryShizukuIdleState(): OldBackendCheck {
        if (!ShizukuBridge.isBound()) return OldBackendCheck.ALREADY_STOPPED
        val first = ShizukuBridge.executeCommand("STATUS")
        val raw = first ?: if (ShizukuBridge.isBound()) ShizukuBridge.executeCommand("STATUS") else null
        if (raw == null) {
            if (!ShizukuBridge.isBound()) {
                ShizukuBridge.unbind(destroy = false)
                return OldBackendCheck.ALREADY_STOPPED
            }
            return OldBackendCheck.UNKNOWN_ALIVE_ERROR
        }
        val status = DaemonStatus.fromJson(raw)
        return when {
            !status.connected -> OldBackendCheck.UNKNOWN_ALIVE_ERROR
            status.stagedTasks.isEmpty() -> OldBackendCheck.IDLE_RUNNING
            else -> OldBackendCheck.BUSY_WITH_TASKS
        }
    }

    private fun ensureShizukuDaemonRunning(context: Context, cfg: StageConfig): Boolean {
        if (!ShizukuBridge.isReady()) return false
        if (!ShizukuBridge.ensureBound()) return false
        val ping = ShizukuBridge.executeCommand("PING") ?: return false
        val ok = runCatching { JSONObject(ping).optBoolean("ok", false) }.getOrDefault(false)
        if (ok) {
            DaemonTransport.markShizukuTransport()
            if (ConfigRepository.hasPendingGlobalSync(context)) {
                DaemonClient.saveConfigDetailed(context, cfg)
            } else {
                ShizukuBridge.executeCommand("SAVE_CONFIG ${cfg.toJson()}")
            }
        }
        return ok
    }

    private fun ensureRootDaemonRunning(context: Context): Boolean {
        val expectedApkPath = context.applicationInfo.sourceDir
        val pingRaw = DaemonTransport.sendRootCommand("PING")
        if (pingRaw != null) {
            val daemonApkPath = runCatching {
                JSONObject(pingRaw).optString("apkPath", "")
            }.getOrDefault("")
            if (daemonApkPath == expectedApkPath) {
                if (ConfigRepository.hasPendingGlobalSync(context)) {
                    DaemonClient.saveConfigDetailed(context, ConfigRepository.readConfig(context))
                }
                return true
            }
            val statusRaw = DaemonTransport.sendRootCommand("STATUS")
            val status = if (statusRaw != null) DaemonStatus.fromJson(statusRaw) else DaemonStatus(connected = false)
            if (!status.connected || status.stagedTasks.isNotEmpty()) {
                return true
            }
            DaemonTransport.sendRootCommand("SHUTDOWN")
            for (i in 0 until 15) {
                Thread.sleep(100)
                if (DaemonTransport.sendRootCommand("PING") == null) {
                    break
                }
            }
        }
        val quotedApk = "'" + expectedApkPath.replace("'", "'\\''") + "'"
        val cmd = "APK=$quotedApk; " +
            "PUB=\$(CLASSPATH=\"\$APK\" /system/bin/app_process /system/bin com.virtualstage.daemon.StageDaemon --cmd PUBLISH_ENDPOINTS 2>/dev/null); " +
            "case \"\$PUB\" in *'\"ok\":true'*) exit 0 ;; esac; " +
            "CLASSPATH=\"\$APK\" /system/bin/app_process /system/bin com.virtualstage.daemon.StageDaemon --cmd SHUTDOWN >/dev/null 2>&1 || true; " +
            "sleep 0.2; " +
            "nohup sh -c 'CLASSPATH=\"\$1\" /system/bin/app_process /system/bin com.virtualstage.daemon.StageDaemon' _ \"\$APK\" >/dev/null 2>&1 </dev/null &"
        val launched = RootShellExecutor.default.executeCommand(cmd, timeoutSeconds = 8)
        if (!launched) return false
        repeat(30) {
            Thread.sleep(200)
            if (DaemonTransport.sendRootCommand("PING") != null) {
                if (ConfigRepository.hasPendingGlobalSync(context)) {
                    DaemonClient.saveConfigDetailed(context, ConfigRepository.readConfig(context))
                }
                return true
            }
        }
        return false
    }

    private inline fun waitUntilGone(timeoutMs: Long, stepMs: Long, isGone: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            if (isGone()) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(stepMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return isGone()
            }
        }
    }
}
