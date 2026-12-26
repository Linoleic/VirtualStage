package com.virtualstage.ui

import android.util.Log
import android.view.Surface
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.daemon.DirectSurfaceHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Pure frame-rate and idle tracker for TextureView onSurfaceTextureUpdated callbacks
 * during Binder Direct Surface preview sessions.
 */
internal class DirectSurfaceFrameMeter(
    private val windowMs: Long = 1000L,
    private val idleTimeoutMs: Long = 1300L
) {
    var totalFrames: Long = 0L
        private set
    var lastFrameAtMs: Long = 0L
        private set
    var measuredFps: Int = 0
        private set

    private var windowStartMs: Long = 0L
    private var windowFrames: Int = 0
    private var idleReported: Boolean = false

    fun onFrame(nowMs: Long): Pair<Long, Int> {
        totalFrames++
        if (windowStartMs == 0L) {
            windowStartMs = nowMs
        }
        lastFrameAtMs = nowMs
        idleReported = false
        windowFrames++
        val elapsed = nowMs - windowStartMs
        if (elapsed >= windowMs) {
            measuredFps = ((windowFrames * 1000L) / elapsed).toInt().coerceAtLeast(1)
            windowStartMs = nowMs
            windowFrames = 0
        } else if (measuredFps == 0 && windowFrames >= 2) {
            measuredFps = ((windowFrames * 1000L) / elapsed.coerceAtLeast(16L)).toInt().coerceAtLeast(1)
        }
        return totalFrames to measuredFps
    }

    fun checkIdle(nowMs: Long): Boolean {
        if (lastFrameAtMs <= 0L || idleReported) {
            return false
        }
        if (nowMs - lastFrameAtMs > idleTimeoutMs) {
            measuredFps = 0
            windowStartMs = nowMs
            windowFrames = 0
            idleReported = true
            return true
        }
        return false
    }
}

/**
 * Cross-process Binder Direct Surface preview runner for both Shizuku and Root modes.
 * Hands the TextureView Surface directly to StageDaemon via Binder (zero encode/decode)
 * and uses NonCancellable cleanup to guarantee ImageReader restoration on dismiss or fallback.
 */
internal object DirectSurfacePreviewPlayer {
    private const val TAG = "VirtualStage-Direct"
    private const val STATE_POLL_MS = 250L
    private val sessionMutex = Mutex()

    suspend fun runSession(
        displayId: Int,
        outputSurface: Surface,
        frameTickFlow: StateFlow<Long>,
        onConfigureBufferSize: (slotW: Int, slotH: Int) -> Unit = { _, _ -> },
        onHeader: (displayW: Int, displayH: Int, rotation: Int) -> Unit,
        onOrientationChanged: (displayW: Int, displayH: Int, rotation: Int) -> Unit,
        onFrameRendered: (frameSeq: Long, measuredFps: Int) -> Unit,
        onIdle: () -> Unit,
        onClosed: () -> Unit,
        onFallbackToH264: (reason: String) -> Unit
    ) = sessionMutex.withLock {
        var activeHandle: DirectSurfaceHandle? = null
        val meter = DirectSurfaceFrameMeter()

        try {
            if (!DaemonClient.canUseDirectSurface() || !outputSurface.isValid) {
                withContext(Dispatchers.Main) {
                    onFallbackToH264("Direct surface unavailable")
                }
                return@withLock
            }

            // Peek slot geometry first so SurfaceTexture default buffer size matches before attach.
            val preGeo = withContext(Dispatchers.IO) {
                DaemonClient.peekDirectPreviewSurfaceGeometry(displayId)
            }
            if (preGeo != null && preGeo.ok && preGeo.slotWidth > 0 && preGeo.slotHeight > 0) {
                withContext(Dispatchers.Main) {
                    onConfigureBufferSize(preGeo.slotWidth, preGeo.slotHeight)
                }
            }

            // Capture baseline before attach so concurrent first frames are never missed.
            val baselineTick = frameTickFlow.value
            val (attachRes, handle) = withContext(Dispatchers.IO) {
                DaemonClient.attachDirectPreviewSurface(displayId, outputSurface)
            }
            if (!attachRes.ok || handle == null || attachRes.logicalWidth <= 0 || attachRes.logicalHeight <= 0) {
                val reason = attachRes.error.ifBlank { "Direct surface attach failed" }
                Log.i(TAG, "Direct surface D#$displayId unavailable ($reason), falling back to H.264")
                withContext(Dispatchers.Main) {
                    onFallbackToH264(reason)
                }
                return@withLock
            }

            activeHandle = handle
            var trackedW = attachRes.logicalWidth
            var trackedH = attachRes.logicalHeight
            var trackedRot = attachRes.rotation

            withContext(Dispatchers.Main) {
                if (attachRes.slotWidth > 0 && attachRes.slotHeight > 0) {
                    onConfigureBufferSize(attachRes.slotWidth, attachRes.slotHeight)
                }
                onHeader(trackedW, trackedH, trackedRot)
            }

            coroutineScope {
                val tickJob = launch(Dispatchers.Main) {
                    var lastSeenTick = baselineTick
                    frameTickFlow.collect { tick ->
                        if (tick > lastSeenTick) {
                            lastSeenTick = tick
                            val (seq, fps) = meter.onFrame(System.currentTimeMillis())
                            onFrameRendered(seq, fps)
                        }
                    }
                }

                try {
                    while (isActive) {
                        delay(STATE_POLL_MS)
                        val now = System.currentTimeMillis()
                        if (meter.checkIdle(now)) {
                            withContext(Dispatchers.Main) {
                                onIdle()
                            }
                        }

                        val curHandle = activeHandle ?: break
                        val state = withContext(Dispatchers.IO) {
                            DaemonClient.queryDirectPreviewSurfaceState(displayId, curHandle)
                        }
                        if (state == null || !state.active) {
                            if (meter.totalFrames == 0L) {
                                activeHandle = null
                                withContext(NonCancellable + Dispatchers.IO) {
                                    DaemonClient.detachDirectPreviewSurface(displayId, curHandle)
                                }
                                withContext(Dispatchers.Main) {
                                    onFallbackToH264("Direct surface lease lost before first frame")
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    onClosed()
                                }
                            }
                            break
                        }

                        if (state.logicalWidth > 0 && state.logicalHeight > 0 &&
                            (state.logicalWidth != trackedW ||
                                state.logicalHeight != trackedH ||
                                state.rotation != trackedRot)
                        ) {
                            trackedW = state.logicalWidth
                            trackedH = state.logicalHeight
                            trackedRot = state.rotation
                            withContext(Dispatchers.Main) {
                                onOrientationChanged(trackedW, trackedH, trackedRot)
                            }
                        }
                    }
                } finally {
                    tickJob.cancel()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.d(TAG, "Direct surface D#$displayId ended: ${t.message}")
            if (meter.totalFrames == 0L) {
                withContext(Dispatchers.Main) {
                    onFallbackToH264(t.message ?: "Direct surface error")
                }
            }
        } finally {
            val handleToRelease = activeHandle
            if (handleToRelease != null) {
                withContext(NonCancellable + Dispatchers.IO) {
                    DaemonClient.detachDirectPreviewSurface(displayId, handleToRelease)
                }
            }
        }
    }
}
