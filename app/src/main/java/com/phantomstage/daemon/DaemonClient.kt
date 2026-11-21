package com.phantomstage.daemon

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.provider.Settings
import android.util.Log
import com.phantomstage.model.DaemonStatus
import com.phantomstage.model.PreviewPacketCodec
import com.phantomstage.model.StageBeacon
import com.phantomstage.model.StageConfig
import com.phantomstage.model.StageConstants
import com.phantomstage.util.RootShellExecutor
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.DataInputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal object DaemonClient {
    private const val TAG = "PhantomStage-Client"

    fun queryStatus(): DaemonStatus {
        val raw = sendCommand("STATUS") ?: return DaemonStatus(connected = false, error = "Daemon not running")
        return DaemonStatus.fromJson(raw)
    }

    fun ensureDaemonRunning(context: Context): Boolean {
        if (sendCommand("PING") != null) return true
        val apkPath = context.applicationInfo.sourceDir
        val cmd = "nohup sh -c 'CLASSPATH=$apkPath /system/bin/app_process /system/bin com.phantomstage.daemon.StageDaemon' >/dev/null 2>&1 </dev/null &"
        val launched = RootShellExecutor.default.executeCommand(cmd, timeoutSeconds = 5)
        if (!launched) return false
        repeat(30) {
            Thread.sleep(200)
            if (sendCommand("PING") != null) return true
        }
        return false
    }

    fun sendCommand(cmd: String): String? {
        return try {
            LocalSocket().use { sock ->
                sock.connect(LocalSocketAddress(StageConstants.DAEMON_SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
                sock.soTimeout = 3000
                val writer = BufferedWriter(OutputStreamWriter(sock.outputStream, StandardCharsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(sock.inputStream, StandardCharsets.UTF_8))
                writer.write(cmd)
                writer.newLine()
                writer.flush()
                reader.readLine()
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Daemon socket cmd '$cmd' failed: ${t.message}")
            null
        }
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
            LocalSocket().use { sock ->
                sock.connect(LocalSocketAddress(StageConstants.DAEMON_SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
                sock.soTimeout = 3000
                val cmdBytes = "SNAPSHOT_BIN $displayId $maxEdge $quality $knownSeq\n".toByteArray(StandardCharsets.UTF_8)
                sock.outputStream.write(cmdBytes)
                sock.outputStream.flush()

                val input = DataInputStream(BufferedInputStream(sock.inputStream))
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
        val sock = LocalSocket()
        val job = launch(Dispatchers.IO) {
            try {
                sock.connect(LocalSocketAddress(StageConstants.DAEMON_SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
                sock.soTimeout = 3500
                val cmdBytes = "PREVIEW_STREAM $displayId $maxEdge $quality $targetFps\n".toByteArray(StandardCharsets.UTF_8)
                sock.outputStream.write(cmdBytes)
                sock.outputStream.flush()

                val input = DataInputStream(BufferedInputStream(sock.inputStream, 32 * 1024))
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
                runCatching { sock.close() }
                channel.close()
            }
        }
        awaitClose {
            job.cancel()
            runCatching { sock.shutdownInput() }
            runCatching { sock.close() }
        }
    }.conflate()

    fun readBeacon(context: Context): StageBeacon? {
        val raw = Settings.Global.getString(context.contentResolver, StageConstants.SETTING_BEACON)
        return StageBeacon.fromJson(raw)
    }

    fun readConfig(context: Context): StageConfig {
        val raw = Settings.Global.getString(context.contentResolver, StageConstants.SETTING_CONFIG)
        return StageConfig.fromJson(raw)
    }

    fun saveConfig(context: Context, config: StageConfig): Boolean {
        val json = config.toJson()
        val ok = try {
            Settings.Global.putString(context.contentResolver, StageConstants.SETTING_CONFIG, json)
        } catch (_: SecurityException) {
            val quoted = "'" + json.replace("'", "'\\''") + "'"
            RootShellExecutor.default.executeCommand("settings put global ${StageConstants.SETTING_CONFIG} $quoted")
        }
        if (ok) {
            sendBlackoutBroadcast(context, StageConstants.ACTION_CONFIG_UPDATED, "config_saved")
        }
        return ok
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
