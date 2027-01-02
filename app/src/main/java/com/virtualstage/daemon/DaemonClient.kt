package com.virtualstage.daemon

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Binder
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.Surface
import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonLoopbackAuth
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.PreviewPacketCodec
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageConstants
import com.virtualstage.model.StageResultParser
import com.virtualstage.model.StageSessionRecord
import com.virtualstage.util.RootShellExecutor
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal object DaemonClient {
    private const val TAG = "VirtualStage-Client"
    private const val PREFS_NAME = "virtualstage_config_mirror"
    private const val PREF_CONFIG_JSON = "config_json"
    private const val PREF_BACKEND_MODE = "backend_mode"
    private const val PREF_PENDING_GLOBAL_SYNC = "pending_global_sync"
    private const val FALLBACK_APP_ENDPOINT_PATH =
        "/data/user/0/io.github.linoleic.virtualstage/files/${StageConstants.DAEMON_APP_ENDPOINT_FILE}"

    @Volatile private var appEndpointFile: File? = null
    @Volatile private var appPrefsContext: Context? = null
    @Volatile private var preferredBackendMode: BackendMode = BackendMode.AUTO
    @Volatile private var preferLoopback = false
    @Volatile private var lastTransport = "none"
    @Volatile private var loggedFallback = false

    internal interface DaemonConnection : Closeable {
        val inputStream: InputStream
        val outputStream: OutputStream
        fun setSoTimeout(timeoutMs: Int)
        fun shutdownInput()
    }

    private class LocalDaemonConnection(private val sock: LocalSocket) : DaemonConnection {
        override val inputStream: InputStream get() = sock.inputStream
        override val outputStream: OutputStream get() = sock.outputStream
        override fun setSoTimeout(timeoutMs: Int) {
            sock.soTimeout = timeoutMs
        }
        override fun shutdownInput() {
            runCatching { sock.shutdownInput() }
        }
        override fun close() {
            sock.close()
        }
    }

    private class TcpDaemonConnection(private val sock: Socket) : DaemonConnection {
        override val inputStream: InputStream get() = sock.getInputStream()
        override val outputStream: OutputStream get() = sock.getOutputStream()
        override fun setSoTimeout(timeoutMs: Int) {
            sock.soTimeout = timeoutMs
        }
        override fun shutdownInput() {
            runCatching { sock.shutdownInput() }
        }
        override fun close() {
            sock.close()
        }
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        appPrefsContext = appCtx
        prepareAppEndpointFile(appCtx)
        ShizukuBridge.init(appCtx)
        preferredBackendMode = readConfig(appCtx).backendMode
    }

    fun setPreferredBackendMode(mode: BackendMode) {
        preferredBackendMode = mode
    }

    fun queryOldBackendIdle(newMode: BackendMode, rootAvailable: Boolean): OldBackendCheck {
        return when (newMode) {
            BackendMode.SHIZUKU -> {
                val rootStatusRaw = sendRootCommand("STATUS") ?: return OldBackendCheck.ALREADY_STOPPED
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

    fun cleanupUnusedBackend(newMode: BackendMode, rootAvailable: Boolean): Boolean {
        val check = queryOldBackendIdle(newMode, rootAvailable)
        if (check != OldBackendCheck.IDLE_RUNNING) return false
        return when (newMode) {
            BackendMode.SHIZUKU -> {
                if (sendRootCommand("SHUTDOWN") == null) return false
                waitUntilGone(timeoutMs = 1000L, stepMs = 80L) {
                    sendRootCommand("PING") == null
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

    fun activeTransportName(): String = lastTransport

    fun canUseDirectSurface(): Boolean = when (preferredBackendMode) {
        BackendMode.SHIZUKU -> ShizukuBridge.isBound()
        BackendMode.ROOT_LSPOSED -> true
        BackendMode.AUTO -> true
    }

    fun peekDirectPreviewSurfaceGeometry(displayId: Int): DirectSurfaceState? {
        return if (shouldUseShizuku() && ShizukuBridge.isBound()) {
            ShizukuBridge.queryPreviewSurfaceState(displayId, null)
        } else {
            sendCommand("DIRECT_SURFACE_QUERY $displayId")?.let(::parseDirectSurfaceState)
        }
    }

    fun attachDirectPreviewSurface(
        displayId: Int,
        surface: Surface
    ): Pair<DirectSurfaceState, DirectSurfaceHandle?> {
        val deathToken = Binder()
        return if (shouldUseShizuku() && ShizukuBridge.isBound()) {
            val st = ShizukuBridge.attachPreviewSurface(displayId, surface, deathToken)
            val handle = if (st.ok) DirectSurfaceHandle(viaShizuku = true, deathToken = deathToken) else null
            st to handle
        } else {
            val nonce = DirectSurfaceProvider.registerPendingSurface(displayId, surface, deathToken)
            val userId = Process.myUid() / 100000
            val raw = try {
                sendCommand("DIRECT_SURFACE_ATTACH $displayId $nonce $userId")
            } finally {
                DirectSurfaceProvider.cancelPendingSurface(nonce)
            }
            val st = parseDirectSurfaceState(raw)
            val handle = if (st.ok) {
                DirectSurfaceHandle(viaShizuku = false, deathToken = deathToken, rootNonce = nonce)
            } else {
                null
            }
            st to handle
        }
    }

    fun detachDirectPreviewSurface(displayId: Int, handle: DirectSurfaceHandle) {
        if (handle.viaShizuku) {
            ShizukuBridge.detachPreviewSurface(displayId, handle.deathToken)
        } else if (handle.rootNonce != null) {
            sendCommand("DIRECT_SURFACE_DETACH $displayId ${handle.rootNonce}")
        }
    }

    fun queryDirectPreviewSurfaceState(
        displayId: Int,
        handle: DirectSurfaceHandle
    ): DirectSurfaceState? {
        return if (handle.viaShizuku) {
            ShizukuBridge.queryPreviewSurfaceState(displayId, handle.deathToken)
        } else if (handle.rootNonce != null) {
            sendCommand("DIRECT_SURFACE_QUERY $displayId ${handle.rootNonce}")?.let(::parseDirectSurfaceState)
        } else {
            null
        }
    }

    private fun shouldUseShizuku(): Boolean {
        return when (preferredBackendMode) {
            BackendMode.SHIZUKU -> true
            BackendMode.ROOT_LSPOSED -> false
            BackendMode.AUTO -> ShizukuBridge.isBound()
        }
    }

    private fun prepareAppEndpointFile(context: Context): File? {
        return runCatching {
            val dir = context.filesDir
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, StageConstants.DAEMON_APP_ENDPOINT_FILE)
            if (!file.exists()) {
                file.createNewFile()
                file.setReadable(false, false)
                file.setReadable(true, true)
                file.setWritable(false, false)
                file.setWritable(true, true)
            }
            appEndpointFile = file
            file
        }.getOrNull()
    }

    internal fun openConnection(readTimeoutMs: Int = 3000): DaemonConnection {
        if (shouldUseShizuku()) {
            return try {
                val conn = ShizukuBridge.openStreamConnection(readTimeoutMs)
                lastTransport = "shizuku-binder"
                conn
            } catch (shizukuErr: Throwable) {
                if (preferredBackendMode == BackendMode.SHIZUKU) {
                    throw IOException("Shizuku stream failed: ${shizukuErr.message}", shizukuErr)
                }
                openRootConnection(readTimeoutMs)
            }
        }
        return try {
            openRootConnection(readTimeoutMs)
        } catch (rootErr: Throwable) {
            if (preferredBackendMode == BackendMode.AUTO && ShizukuBridge.isBound()) {
                val conn = ShizukuBridge.openStreamConnection(readTimeoutMs)
                lastTransport = "shizuku-binder"
                conn
            } else {
                throw rootErr
            }
        }
    }

    private fun openRootConnection(readTimeoutMs: Int = 3000): DaemonConnection {
        val tryLoopbackFirst = preferLoopback
        var primaryErr: Throwable? = null
        try {
            val conn = if (tryLoopbackFirst) {
                openLoopbackConnection(readTimeoutMs)
            } else {
                openLocalConnection(readTimeoutMs)
            }
            lastTransport = if (tryLoopbackFirst) "loopback" else "local"
            return conn
        } catch (t: Throwable) {
            primaryErr = t
        }

        return try {
            val conn = if (tryLoopbackFirst) {
                openLocalConnection(readTimeoutMs)
            } else {
                openLoopbackConnection(readTimeoutMs)
            }
            val nowLoopback = !tryLoopbackFirst
            preferLoopback = nowLoopback
            lastTransport = if (nowLoopback) "loopback" else "local"
            if (nowLoopback && !loggedFallback) {
                loggedFallback = true
                Log.i(TAG, "LocalSocket unavailable (${primaryErr.message}); switched to authenticated loopback")
            }
            conn
        } catch (fallbackErr: Throwable) {
            throw IOException("Local & loopback failed: ${primaryErr.message}; ${fallbackErr.message}", fallbackErr)
        }
    }

    private fun openLocalConnection(readTimeoutMs: Int): DaemonConnection {
        val sock = LocalSocket()
        return try {
            sock.connect(LocalSocketAddress(StageConstants.DAEMON_SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
            if (readTimeoutMs > 0) sock.soTimeout = readTimeoutMs
            LocalDaemonConnection(sock)
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    private fun openLoopbackConnection(readTimeoutMs: Int): DaemonConnection {
        val epFile = appEndpointFile ?: File(FALLBACK_APP_ENDPOINT_PATH)
        val ep = DaemonLoopbackAuth.readEndpointFile(epFile)
            ?: throw IOException("Loopback endpoint missing")
        val sock = Socket()
        return try {
            sock.connect(InetSocketAddress(StageConstants.DAEMON_LOOPBACK_HOST, ep.port), 2000)
            sock.tcpNoDelay = true
            sock.soTimeout = 2000
            val out = sock.getOutputStream()
            out.write(DaemonLoopbackAuth.formatAuthLine(ep.token).toByteArray(StandardCharsets.UTF_8))
            out.flush()
            val ack = DaemonLoopbackAuth.readAsciiLine(sock.getInputStream(), 64)
            if (ack != StageConstants.DAEMON_AUTH_OK) {
                throw IOException("Loopback auth rejected")
            }
            sock.soTimeout = if (readTimeoutMs > 0) readTimeoutMs else 0
            TcpDaemonConnection(sock)
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    fun queryStatus(): DaemonStatus {
        val raw = sendCommand("STATUS") ?: return DaemonStatus(connected = false, error = "Daemon not running")
        return DaemonStatus.fromJson(raw)
    }

    fun setTaskMuted(taskId: Int, muted: Boolean): DaemonStatus? {
        val raw = sendCommand("MUTE_TASK $taskId ${if (muted) 1 else 0}") ?: return null
        return DaemonStatus.fromJson(raw)
    }

    fun fetchSessionHistory(): List<StageSessionRecord> =
        fetchSessionHistoryOrNull() ?: emptyList()

    fun fetchSessionHistoryOrNull(): List<StageSessionRecord>? {
        val raw = sendCommand("HISTORY") ?: return null
        if (raw.isBlank()) return null
        return try {
            val trimmed = raw.trimStart()
            if (trimmed.startsWith("[")) {
                StageSessionRecord.listFromJson(raw)
            } else {
                val obj = org.json.JSONObject(raw)
                if (!obj.optBoolean("ok", true)) return null
                if (!obj.has("sessions") || obj.isNull("sessions")) return null
                StageSessionRecord.listFromJson(raw)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun clearSessionHistory(): Boolean {
        val raw = sendCommand("CLEAR_HISTORY") ?: return false
        return runCatching { org.json.JSONObject(raw).optBoolean("ok", false) }.getOrDefault(false)
    }

    fun ensureDaemonRunning(context: Context): Boolean {
        init(context)
        val cfg = readConfig(context)
        preferredBackendMode = cfg.backendMode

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

    private fun ensureShizukuDaemonRunning(context: Context, cfg: StageConfig): Boolean {
        if (!ShizukuBridge.isReady()) return false
        if (!ShizukuBridge.ensureBound()) return false
        val ping = ShizukuBridge.executeCommand("PING") ?: return false
        val ok = runCatching { org.json.JSONObject(ping).optBoolean("ok", false) }.getOrDefault(false)
        if (ok) {
            lastTransport = "shizuku-binder"
            if (hasPendingGlobalSync(context)) {
                saveConfigDetailed(context, cfg)
            } else {
                ShizukuBridge.executeCommand("SAVE_CONFIG ${cfg.toJson()}")
            }
        }
        return ok
    }

    private fun ensureRootDaemonRunning(context: Context): Boolean {
        val expectedApkPath = context.applicationInfo.sourceDir
        val pingRaw = sendRootCommand("PING")
        if (pingRaw != null) {
            val daemonApkPath = runCatching {
                org.json.JSONObject(pingRaw).optString("apkPath", "")
            }.getOrDefault("")
            if (daemonApkPath == expectedApkPath) {
                if (hasPendingGlobalSync(context)) {
                    saveConfigDetailed(context, readConfig(context))
                }
                return true
            }
            val statusRaw = sendRootCommand("STATUS")
            val status = if (statusRaw != null) DaemonStatus.fromJson(statusRaw) else DaemonStatus(connected = false)
            if (!status.connected || status.stagedTasks.isNotEmpty()) {
                return true
            }
            sendRootCommand("SHUTDOWN")
            for (i in 0 until 15) {
                Thread.sleep(100)
                if (sendRootCommand("PING") == null) {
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
            if (sendRootCommand("PING") != null) {
                if (hasPendingGlobalSync(context)) {
                    saveConfigDetailed(context, readConfig(context))
                }
                return true
            }
        }
        return false
    }

    private fun sendRootCommand(cmd: String): String? {
        return try {
            openRootConnection(readTimeoutMs = 3000).use { conn ->
                val writer = BufferedWriter(OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8))
                writer.write(cmd)
                writer.newLine()
                writer.flush()
                reader.readLine()
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Daemon root cmd '$cmd' failed: ${t.message}")
            null
        }
    }

    fun sendCommand(cmd: String): String? {
        if (preferredBackendMode == BackendMode.SHIZUKU) {
            val resp = ShizukuBridge.executeCommand(cmd)
            if (resp != null) lastTransport = "shizuku-binder"
            return resp
        }
        if (preferredBackendMode == BackendMode.AUTO) {
            if (ShizukuBridge.isBound()) {
                val resp = ShizukuBridge.executeCommand(cmd)
                if (resp != null) {
                    lastTransport = "shizuku-binder"
                    return resp
                }
            }
            val rootResp = sendRootCommand(cmd)
            if (rootResp != null) return rootResp
            if (ShizukuBridge.isBound()) {
                val resp = ShizukuBridge.executeCommand(cmd)
                if (resp != null) lastTransport = "shizuku-binder"
                return resp
            }
            return null
        }
        return sendRootCommand(cmd)
    }

    sealed interface SnapshotResult {
        data class Frame(
            val bitmap: Bitmap,
            val displayWidth: Int,
            val displayHeight: Int,
            val frameSeq: Long
        ) : SnapshotResult

        data class Unchanged(
            val displayWidth: Int,
            val displayHeight: Int,
            val frameSeq: Long
        ) : SnapshotResult

        data object Unavailable : SnapshotResult
    }

    sealed interface PreviewStreamEvent {
        data class Frame(
            val bitmap: Bitmap,
            val displayWidth: Int,
            val displayHeight: Int,
            val frameSeq: Long,
            val payloadBytes: Int
        ) : PreviewStreamEvent

        data class Heartbeat(
            val displayWidth: Int,
            val displayHeight: Int,
            val frameSeq: Long
        ) : PreviewStreamEvent

        data object Closed : PreviewStreamEvent
        data class Error(val message: String) : PreviewStreamEvent
    }

    fun fetchSnapshot(
        displayId: Int,
        maxEdge: Int = 280,
        quality: Int = 68,
        knownSeq: Long = -1L
    ): SnapshotResult {
        return try {
            openConnection(readTimeoutMs = 3000).use { conn ->
                val cmdBytes = "SNAPSHOT_BIN $displayId $maxEdge $quality $knownSeq\n".toByteArray(StandardCharsets.UTF_8)
                conn.outputStream.write(cmdBytes)
                conn.outputStream.flush()

                val input = DataInputStream(BufferedInputStream(conn.inputStream))
                val pkt = PreviewPacketCodec.readPacket(input)
                when (pkt.status) {
                    StageConstants.PREVIEW_STATUS_FRAME -> {
                        val bmp = BitmapFactory.decodeByteArray(pkt.jpegBytes, 0, pkt.jpegBytes.size)
                            ?: return SnapshotResult.Unavailable
                        SnapshotResult.Frame(
                            bitmap = bmp,
                            displayWidth = pkt.displayWidth,
                            displayHeight = pkt.displayHeight,
                            frameSeq = pkt.frameSeq
                        )
                    }
                    StageConstants.PREVIEW_STATUS_UNCHANGED -> SnapshotResult.Unchanged(
                        displayWidth = pkt.displayWidth,
                        displayHeight = pkt.displayHeight,
                        frameSeq = pkt.frameSeq
                    )
                    else -> SnapshotResult.Unavailable
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "fetchSnapshot D#$displayId failed: ${t.message}")
            SnapshotResult.Unavailable
        }
    }

    fun streamPreview(
        displayId: Int,
        maxEdge: Int = 880,
        quality: Int = 78,
        targetFps: Int = 15
    ): Flow<PreviewStreamEvent> = callbackFlow {
        var conn: DaemonConnection? = null
        val job = launch(Dispatchers.IO) {
            try {
                val activeConn = openConnection(readTimeoutMs = 3500)
                conn = activeConn
                val cmdBytes = "PREVIEW_STREAM $displayId $maxEdge $quality $targetFps\n".toByteArray(StandardCharsets.UTF_8)
                activeConn.outputStream.write(cmdBytes)
                activeConn.outputStream.flush()

                val input = DataInputStream(BufferedInputStream(activeConn.inputStream, 32 * 1024))
                while (isActive) {
                    val pkt = PreviewPacketCodec.readPacket(input)
                    when (pkt.status) {
                        StageConstants.PREVIEW_STATUS_FRAME -> {
                            val bmp = BitmapFactory.decodeByteArray(pkt.jpegBytes, 0, pkt.jpegBytes.size)
                            if (bmp != null) {
                                trySend(
                                    PreviewStreamEvent.Frame(
                                        bitmap = bmp,
                                        displayWidth = pkt.displayWidth,
                                        displayHeight = pkt.displayHeight,
                                        frameSeq = pkt.frameSeq,
                                        payloadBytes = pkt.jpegBytes.size
                                    )
                                )
                            }
                        }
                        StageConstants.PREVIEW_STATUS_UNCHANGED -> {
                            trySend(
                                PreviewStreamEvent.Heartbeat(
                                    displayWidth = pkt.displayWidth,
                                    displayHeight = pkt.displayHeight,
                                    frameSeq = pkt.frameSeq
                                )
                            )
                        }
                        StageConstants.PREVIEW_STATUS_CLOSED,
                        StageConstants.PREVIEW_STATUS_UNAVAILABLE -> {
                            trySend(PreviewStreamEvent.Closed)
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isActive) {
                    Log.d(TAG, "streamPreview D#$displayId ended: ${t.message}")
                    trySend(PreviewStreamEvent.Error(t.message ?: "Preview stream interrupted"))
                }
            } finally {
                runCatching { conn?.close() }
                channel.close()
            }
        }
        awaitClose {
            job.cancel()
            conn?.shutdownInput()
            runCatching { conn?.close() }
        }
    }.conflate()

    class InputSession internal constructor(
        val displayId: Int,
        scope: CoroutineScope
    ) : Closeable {
        private val queue = Channel<String>(Channel.UNLIMITED)
        @Volatile
        private var closed = false
        @Volatile
        private var conn: DaemonConnection? = null

        private val writerJob = scope.launch(Dispatchers.IO) {
            try {
                val activeConn = openConnection(readTimeoutMs = 0)
                conn = activeConn
                val writer = BufferedWriter(OutputStreamWriter(activeConn.outputStream, StandardCharsets.UTF_8))
                writer.write("INPUT_STREAM $displayId\n")
                writer.flush()
                for (line in queue) {
                    writer.write(line)
                    writer.flush()
                }
            } catch (t: Throwable) {
                if (!closed) {
                    Log.d(TAG, "InputSession D#$displayId ended: ${t.message}")
                }
            } finally {
                runCatching { conn?.close() }
                queue.close()
            }
        }

        fun sendTouch(action: Char, pointerId: Int, x: Float, y: Float) {
            if (closed || !x.isFinite() || !y.isFinite()) return
            val line = String.format(Locale.US, "T %c %d %.1f %.1f\n", action, pointerId, x, y)
            queue.trySend(line)
        }

        fun sendKey(keyCode: Int) {
            if (closed || keyCode <= 0) return
            queue.trySend("K $keyCode\n")
        }

        fun sendReset() {
            if (closed) return
            queue.trySend("R\n")
        }

        override fun close() {
            if (closed) return
            closed = true
            queue.trySend("R\n")
            queue.close()
            writerJob.cancel()
            runCatching { conn?.close() }
        }
    }

    fun openInputSession(displayId: Int, scope: CoroutineScope): InputSession =
        InputSession(displayId, scope)

    fun readBeacon(context: Context): StageBeacon? {
        val raw = Settings.Global.getString(context.contentResolver, StageConstants.SETTING_BEACON)
        return StageBeacon.fromJson(raw)
    }

    fun hasPendingGlobalSync(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(PREF_PENDING_GLOBAL_SYNC, false)
    }

    fun readConfig(context: Context): StageConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val globalJson = Settings.Global.getString(context.contentResolver, StageConstants.SETTING_CONFIG)
        val localJson = prefs.getString(PREF_CONFIG_JSON, null)
        val modeRaw = prefs.getString(PREF_BACKEND_MODE, null)
        val pendingGlobalSync = prefs.getBoolean(PREF_PENDING_GLOBAL_SYNC, false)
        return ConfigRepository.resolveEffectiveConfig(globalJson, localJson, modeRaw, pendingGlobalSync)
    }

    fun saveConfig(context: Context, config: StageConfig): Boolean =
        saveConfigDetailed(context, config) != ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC

    fun saveConfigDetailed(context: Context, config: StageConfig): ConfigSaveStatus {
        val json = config.toJson()
        preferredBackendMode = config.backendMode
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(PREF_CONFIG_JSON, json)
            .putString(PREF_BACKEND_MODE, config.backendMode.name)
            .apply()

        fun markPending(pending: Boolean) {
            prefs.edit().putBoolean(PREF_PENDING_GLOBAL_SYNC, pending).apply()
        }

        fun saveViaShizuku(): ConfigSaveStatus? {
            if (!ShizukuBridge.isBound()) return null
            val resp = ShizukuBridge.executeCommand("SAVE_CONFIG $json") ?: return null
            val ack = StageResultParser.parseSaveConfigAck(resp).getOrNull() ?: return null
            if (!ack.daemonApplied) return null
            return if (ack.globalPersisted) {
                markPending(false)
                sendBlackoutBroadcast(context, StageConstants.ACTION_CONFIG_UPDATED, "config_saved")
                ConfigSaveStatus.SYNCED
            } else {
                markPending(true)
                ConfigSaveStatus.APPLIED_SHIZUKU_ONLY
            }
        }

        val directOk = try {
            Settings.Global.putString(context.contentResolver, StageConstants.SETTING_CONFIG, json)
        } catch (_: SecurityException) {
            if (config.backendMode != BackendMode.ROOT_LSPOSED && ShizukuBridge.isBound()) {
                return saveViaShizuku() ?: run {
                    markPending(true)
                    ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC
                }
            }
            val quoted = "'" + json.replace("'", "'\\''") + "'"
            val rootOk = RootShellExecutor.default.executeCommand(
                "settings put global ${StageConstants.SETTING_CONFIG} $quoted"
            )
            if (rootOk) {
                true
            } else {
                if (config.backendMode == BackendMode.AUTO) {
                    saveViaShizuku()?.let { return it }
                }
                false
            }
        }

        return if (directOk) {
            markPending(false)
            sendBlackoutBroadcast(context, StageConstants.ACTION_CONFIG_UPDATED, "config_saved")
            sendCommand("SYNC_CONFIG $json")
            ConfigSaveStatus.SYNCED
        } else {
            markPending(true)
            ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC
        }
    }

    fun sendBlackoutBroadcast(context: Context, action: String, reason: String = "ui") {
        val intent = Intent(action).putExtra(StageConstants.EXTRA_REASON, reason)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            val opts = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
            context.sendBroadcast(intent, null, opts)
        } else {
            context.sendBroadcast(intent)
        }
    }
}
