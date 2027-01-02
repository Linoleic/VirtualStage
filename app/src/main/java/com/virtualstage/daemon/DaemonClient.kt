package com.virtualstage.daemon

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Binder
import android.os.Process
import android.provider.Settings
import android.util.Log
import android.view.Surface
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.PreviewPacketCodec
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageConstants
import com.virtualstage.model.StageSessionRecord
import java.io.BufferedInputStream
import java.io.BufferedWriter
import java.io.Closeable
import java.io.DataInputStream
import java.io.OutputStreamWriter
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
import org.json.JSONObject

/**
 * Facade over [DaemonTransport], [BackendLifecycleManager], and [ConfigRepository],
 * plus high-level preview streaming, Direct Surface handoff, input sessions, and broadcasts.
 */
internal object DaemonClient {
    private const val TAG = "VirtualStage-Client"

    typealias DaemonConnection = com.virtualstage.daemon.DaemonConnection

    @Volatile private var appPrefsContext: Context? = null

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        appPrefsContext = appCtx
        DaemonTransport.prepareAppEndpointFile(appCtx)
        ShizukuBridge.init(appCtx)
        DaemonTransport.preferredBackendMode = ConfigRepository.readConfig(appCtx).backendMode
    }

    fun setPreferredBackendMode(mode: BackendMode) {
        DaemonTransport.preferredBackendMode = mode
    }

    fun queryOldBackendIdle(newMode: BackendMode, rootAvailable: Boolean): OldBackendCheck =
        BackendLifecycleManager.queryOldBackendIdle(newMode, rootAvailable)

    fun cleanupUnusedBackend(newMode: BackendMode, rootAvailable: Boolean): Boolean =
        BackendLifecycleManager.cleanupUnusedBackend(newMode, rootAvailable)

    fun activeTransportName(): String = DaemonTransport.activeTransportName()

    fun canUseDirectSurface(): Boolean = when (DaemonTransport.preferredBackendMode) {
        BackendMode.SHIZUKU -> ShizukuBridge.isBound()
        BackendMode.ROOT_LSPOSED -> true
        BackendMode.AUTO -> true
    }

    fun peekDirectPreviewSurfaceGeometry(displayId: Int): DirectSurfaceState? {
        return if (DaemonTransport.shouldUseShizuku() && ShizukuBridge.isBound()) {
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
        return if (DaemonTransport.shouldUseShizuku() && ShizukuBridge.isBound()) {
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

    internal fun openConnection(readTimeoutMs: Int = 3000): DaemonConnection =
        DaemonTransport.openConnection(readTimeoutMs)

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
                val obj = JSONObject(raw)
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
        return runCatching { JSONObject(raw).optBoolean("ok", false) }.getOrDefault(false)
    }

    fun ensureDaemonRunning(context: Context): Boolean {
        init(context)
        return BackendLifecycleManager.ensureDaemonRunning(context)
    }

    fun sendCommand(cmd: String): String? = DaemonTransport.sendCommand(cmd)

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

    fun hasPendingGlobalSync(context: Context): Boolean =
        ConfigRepository.hasPendingGlobalSync(context)

    fun readConfig(context: Context): StageConfig =
        ConfigRepository.readConfig(context)

    fun readAutomationConfig(context: Context): AppAutomationConfig =
        ConfigRepository.readAutomationConfig(context)

    fun saveAutomationConfigDetailed(
        context: Context,
        automationConfig: AppAutomationConfig,
        backendMode: BackendMode
    ): ConfigSaveStatus =
        ConfigRepository.saveAutomationConfigDetailed(context, automationConfig, backendMode)

    fun saveConfig(context: Context, config: StageConfig): Boolean =
        saveConfigDetailed(context, config) != ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC

    fun saveConfigDetailed(context: Context, config: StageConfig): ConfigSaveStatus =
        ConfigRepository.saveConfigDetailed(context, config) {
            sendBlackoutBroadcast(context, StageConstants.ACTION_CONFIG_UPDATED, "config_saved")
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
