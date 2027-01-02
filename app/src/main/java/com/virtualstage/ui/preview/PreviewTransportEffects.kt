package com.virtualstage.ui.preview

import android.graphics.Bitmap
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.ui.DirectSurfacePreviewPlayer
import com.virtualstage.ui.H264PreviewPlayer
import com.virtualstage.ui.PreviewFrameAnalyzer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive

/**
 * Preview transport selection.
 * Prefers DIRECT_SURFACE (zero-copy Binder handoff) and falls back seamlessly
 * to H.264 -> JPEG if unavailable.
 */
internal enum class PreviewTransportMode {
    DIRECT_SURFACE,
    H264,
    JPEG
}

internal fun PreviewTransportMode.displayLabel(): String = when (this) {
    PreviewTransportMode.DIRECT_SURFACE -> "Direct"
    PreviewTransportMode.H264 -> "H.264"
    PreviewTransportMode.JPEG -> "JPEG"
}

@Stable
internal class PreviewSessionState(
    initialTransportMode: PreviewTransportMode,
    initialSeq: Long
) {
    var transportMode by mutableStateOf(initialTransportMode)
    var previewBitmap by mutableStateOf<Bitmap?>(null)
    var surfaceHasFrame by mutableStateOf(false)
    val surfaceFrameTick = MutableStateFlow(0L)
    var textureSurface by mutableStateOf<Surface?>(null)
    var textureViewRef by mutableStateOf<TextureView?>(null)
    var likelyProtected by mutableStateOf(false)
    var slowFirstFrame by mutableStateOf(false)
    var displayW by mutableIntStateOf(0)
    var displayH by mutableIntStateOf(0)
    var displayRotation by mutableIntStateOf(0)
    var directSlotW by mutableIntStateOf(0)
    var directSlotH by mutableIntStateOf(0)
    var latestSeq by mutableLongStateOf(initialSeq)
    var measuredFps by mutableIntStateOf(0)
    var paused by mutableStateOf(false)
    var streamClosed by mutableStateOf(false)

    val hasFirstFrame: Boolean
        get() = when (transportMode) {
            PreviewTransportMode.DIRECT_SURFACE,
            PreviewTransportMode.H264 -> surfaceHasFrame
            PreviewTransportMode.JPEG -> previewBitmap != null
        }
}

@Composable
internal fun PreviewTransportEffects(
    displayId: Int,
    state: PreviewSessionState
) {
    LaunchedEffect(displayId, state.transportMode, state.textureSurface, state.paused, state.streamClosed) {
        if (state.transportMode != PreviewTransportMode.DIRECT_SURFACE || state.paused || state.streamClosed) {
            return@LaunchedEffect
        }
        val surface = state.textureSurface ?: return@LaunchedEffect
        DirectSurfacePreviewPlayer.runSession(
            displayId = displayId,
            outputSurface = surface,
            frameTickFlow = state.surfaceFrameTick,
            onConfigureBufferSize = { sw, sh ->
                state.directSlotW = sw
                state.directSlotH = sh
                state.textureViewRef?.surfaceTexture?.setDefaultBufferSize(sw, sh)
            },
            onHeader = { w, h, rot ->
                state.displayW = w
                state.displayH = h
                state.displayRotation = rot
            },
            onOrientationChanged = { w, h, rot ->
                state.displayW = w
                state.displayH = h
                state.displayRotation = rot
            },
            onFrameRendered = { seq, fps ->
                state.surfaceHasFrame = true
                state.slowFirstFrame = false
                state.latestSeq = seq
                state.measuredFps = fps
            },
            onIdle = {
                state.measuredFps = 0
            },
            onClosed = {
                state.measuredFps = 0
                state.streamClosed = true
            },
            onFallbackToH264 = {
                state.measuredFps = 0
                state.transportMode = PreviewTransportMode.H264
            }
        )
    }

    LaunchedEffect(displayId, state.transportMode, state.textureSurface, state.paused, state.streamClosed) {
        if (state.transportMode != PreviewTransportMode.H264 || state.paused || state.streamClosed) {
            return@LaunchedEffect
        }
        val surface = state.textureSurface ?: return@LaunchedEffect
        H264PreviewPlayer.runStream(
            displayId = displayId,
            outputSurface = surface,
            maxEdge = 1280,
            bitrateKbps = 6000,
            targetFps = 60,
            onHeader = { w, h ->
                state.displayW = w
                state.displayH = h
            },
            onOrientationChanged = { w, h, rot ->
                state.displayW = w
                state.displayH = h
                state.displayRotation = rot
            },
            onFrameRendered = { seq, fps ->
                state.surfaceHasFrame = true
                state.slowFirstFrame = false
                state.latestSeq = seq
                state.measuredFps = fps
            },
            onIdle = {
                state.measuredFps = 0
            },
            onClosed = {
                state.measuredFps = 0
                state.streamClosed = true
            },
            onFallbackToJpeg = {
                state.measuredFps = 0
                state.transportMode = PreviewTransportMode.JPEG
            }
        )
    }

    LaunchedEffect(displayId, state.transportMode, state.paused, state.streamClosed) {
        if (state.transportMode != PreviewTransportMode.JPEG || state.paused || state.streamClosed) {
            return@LaunchedEffect
        }
        var windowStartMs = System.currentTimeMillis()
        var windowFrames = 0
        var lastFrameAtMs = 0L

        DaemonClient.streamPreview(
            displayId = displayId,
            maxEdge = 960,
            quality = 80,
            targetFps = 24
        ).collect { ev ->
            val now = System.currentTimeMillis()
            when (ev) {
                is DaemonClient.PreviewStreamEvent.Frame -> {
                    state.previewBitmap = ev.bitmap
                    state.slowFirstFrame = false
                    state.likelyProtected = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(ev.bitmap)
                    state.displayW = ev.displayWidth
                    state.displayH = ev.displayHeight
                    state.latestSeq = ev.frameSeq
                    lastFrameAtMs = now
                    windowFrames++
                    val elapsed = now - windowStartMs
                    if (elapsed >= 1000L) {
                        state.measuredFps = ((windowFrames * 1000L) / elapsed).toInt().coerceAtLeast(1)
                        windowStartMs = now
                        windowFrames = 0
                    } else if (state.measuredFps == 0 && windowFrames >= 2) {
                        state.measuredFps = 1
                    }
                }
                is DaemonClient.PreviewStreamEvent.Heartbeat -> {
                    if (ev.displayWidth > 0) state.displayW = ev.displayWidth
                    if (ev.displayHeight > 0) state.displayH = ev.displayHeight
                    if (ev.frameSeq > 0) state.latestSeq = ev.frameSeq
                    if (lastFrameAtMs > 0L && now - lastFrameAtMs > 1300L) {
                        state.measuredFps = 0
                        windowStartMs = now
                        windowFrames = 0
                    }
                }
                DaemonClient.PreviewStreamEvent.Closed -> {
                    state.measuredFps = 0
                    state.streamClosed = true
                }
                is DaemonClient.PreviewStreamEvent.Error -> {
                    state.measuredFps = 0
                }
            }
        }
    }

    LaunchedEffect(displayId, state.transportMode, state.surfaceHasFrame, state.paused, state.streamClosed) {
        if (state.paused || state.streamClosed) {
            state.likelyProtected = false
            state.slowFirstFrame = false
            return@LaunchedEffect
        }
        if (!state.hasFirstFrame) {
            delay(3500L)
            state.slowFirstFrame = true
            return@LaunchedEffect
        }
        state.slowFirstFrame = false
        if (state.transportMode != PreviewTransportMode.JPEG) {
            delay(600L)
            var consecutiveDark = 0
            while (isActive) {
                val tv = state.textureViewRef
                if (tv != null && tv.isAvailable) {
                    val sample = runCatching { tv.getBitmap(16, 16) }.getOrNull()
                    if (sample != null) {
                        val isDark = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(sample)
                        sample.recycle()
                        if (isDark) {
                            consecutiveDark++
                            state.likelyProtected = consecutiveDark >= 2
                        } else {
                            consecutiveDark = 0
                            state.likelyProtected = false
                        }
                    }
                }
                delay(1500L)
            }
        }
    }
}
