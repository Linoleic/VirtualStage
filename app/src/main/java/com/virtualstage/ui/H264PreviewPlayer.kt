package com.virtualstage.ui

import android.media.MediaCodec
import android.media.MediaFormat
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.util.Log
import android.view.Surface
import com.virtualstage.daemon.H264StreamCodec
import com.virtualstage.model.StageConstants
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Hardware H.264 decoder streaming runner for DisplayPreviewDialog.
 * Decodes PSV1 Annex-B packets directly onto a TextureView Surface with zero-buffer release.
 */
internal object H264PreviewPlayer {
    private const val TAG = "VirtualStage-H264"
    private val streamMutex = Mutex()

    suspend fun runStream(
        displayId: Int,
        outputSurface: Surface,
        maxEdge: Int = 1280,
        bitrateKbps: Int = 6000,
        targetFps: Int = 60,
        onHeader: (displayW: Int, displayH: Int) -> Unit,
        onOrientationChanged: (displayW: Int, displayH: Int, rotation: Int) -> Unit,
        onFrameRendered: (frameSeq: Long, measuredFps: Int) -> Unit,
        onIdle: () -> Unit,
        onClosed: () -> Unit,
        onFallbackToJpeg: (reason: String) -> Unit
    ) = streamMutex.withLock { withContext(Dispatchers.IO) {
        val sock = LocalSocket()
        var codec: MediaCodec? = null
        val decodedFrames = AtomicLong(0L)

        try {
            sock.connect(LocalSocketAddress(StageConstants.DAEMON_SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
            sock.soTimeout = 3500
            val cmd = "PREVIEW_H264 $displayId $maxEdge $bitrateKbps $targetFps\n"
                .toByteArray(StandardCharsets.UTF_8)
            sock.outputStream.write(cmd)
            sock.outputStream.flush()

            val input = DataInputStream(BufferedInputStream(sock.inputStream, 64 * 1024))
            val header = H264StreamCodec.readHeader(input)
            if (header.videoWidth <= 0 || header.videoHeight <= 0 || header.displayWidth <= 0 || header.displayHeight <= 0) {
                withContext(Dispatchers.Main) {
                    onFallbackToJpeg("H.264 encoder unavailable")
                }
                return@withContext
            }

            withContext(Dispatchers.Main) {
                onHeader(header.displayWidth, header.displayHeight)
            }

            val decoder = configureDecoder(header.videoWidth, header.videoHeight, outputSurface)
            codec = decoder
            decoder.start()

            coroutineScope {
                val drainJob = launch(Dispatchers.IO) {
                    val info = MediaCodec.BufferInfo()
                    var windowStartMs = System.currentTimeMillis()
                    var windowFrames = 0
                    var lastFps = 0
                    var lastFrameAtMs = 0L

                    while (isActive) {
                        val outIdx = try {
                            decoder.dequeueOutputBuffer(info, 15_000L)
                        } catch (_: IllegalStateException) {
                            break
                        }
                        if (outIdx >= 0) {
                            val render = info.size > 0
                            decoder.releaseOutputBuffer(outIdx, render)
                            if (render) {
                                val seq = decodedFrames.incrementAndGet()
                                val now = System.currentTimeMillis()
                                lastFrameAtMs = now
                                windowFrames++
                                val elapsed = now - windowStartMs
                                if (elapsed >= 1000L) {
                                    lastFps = ((windowFrames * 1000L) / elapsed).toInt().coerceAtLeast(1)
                                    windowStartMs = now
                                    windowFrames = 0
                                } else if (lastFps == 0 && windowFrames >= 2) {
                                    lastFps = ((windowFrames * 1000L) / elapsed.coerceAtLeast(16L)).toInt().coerceAtLeast(1)
                                }
                                val fpsSnapshot = lastFps
                                withContext(Dispatchers.Main) {
                                    onFrameRendered(seq, fpsSnapshot)
                                }
                            }
                        } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            val now = System.currentTimeMillis()
                            if (lastFrameAtMs > 0L && now - lastFrameAtMs > 1300L) {
                                lastFps = 0
                                windowStartMs = now
                                windowFrames = 0
                                withContext(Dispatchers.Main) {
                                    onIdle()
                                }
                            }
                        }
                    }
                }

                try {
                    while (isActive) {
                        val pkt = H264StreamCodec.readPacket(input)
                        when (pkt.type) {
                            H264StreamCodec.PACKET_CONFIG,
                            H264StreamCodec.PACKET_FRAME -> {
                                if (pkt.payload.isNotEmpty()) {
                                    val inIdx = decoder.dequeueInputBuffer(50_000L)
                                    if (inIdx >= 0) {
                                        val buf = decoder.getInputBuffer(inIdx)
                                        if (buf != null) {
                                            buf.clear()
                                            buf.put(pkt.payload)
                                            decoder.queueInputBuffer(inIdx, 0, pkt.payload.size, pkt.ptsUs, pkt.flags)
                                        } else {
                                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                                        }
                                    }
                                }
                            }
                            H264StreamCodec.PACKET_ORIENTATION -> {
                                val orient = H264StreamCodec.decodeOrientationPayload(pkt.payload)
                                withContext(Dispatchers.Main) {
                                    onOrientationChanged(orient.displayWidth, orient.displayHeight, orient.rotation)
                                }
                            }
                            H264StreamCodec.PACKET_HEARTBEAT -> {
                                // Drain coroutine handles idle detection when no frames arrive.
                            }
                            H264StreamCodec.PACKET_CLOSED -> {
                                withContext(Dispatchers.Main) {
                                    if (decodedFrames.get() == 0L) {
                                        onFallbackToJpeg("H.264 stream closed before first frame")
                                    } else {
                                        onClosed()
                                    }
                                }
                                break
                            }
                        }
                    }
                } finally {
                    drainJob.cancel()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.d(TAG, "H264 stream D#$displayId ended: ${t.message}")
            if (isActive && decodedFrames.get() == 0L) {
                withContext(Dispatchers.Main) {
                    onFallbackToJpeg(t.message ?: "H.264 stream error")
                }
            }
        } finally {
            runCatching { sock.shutdownInput() }
            runCatching { sock.close() }
            codec?.let { dec ->
                runCatching { dec.stop() }
                runCatching { dec.release() }
            }
        }
    }
    }

    private fun configureDecoder(width: Int, height: Int, surface: Surface): MediaCodec {
        val base = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        if (Build.VERSION.SDK_INT >= 30) {
            base.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        return try {
            codec.configure(base, surface, null, 0)
            codec
        } catch (firstErr: Throwable) {
            runCatching { codec.release() }
            if (Build.VERSION.SDK_INT >= 30) {
                val fallbackFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
                val retry = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                try {
                    retry.configure(fallbackFmt, surface, null, 0)
                    retry
                } catch (secondErr: Throwable) {
                    runCatching { retry.release() }
                    throw secondErr
                }
            } else {
                throw firstErr
            }
        }
    }
}
