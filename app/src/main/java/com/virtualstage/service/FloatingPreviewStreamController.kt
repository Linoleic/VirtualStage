package com.virtualstage.service

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.ui.DirectSurfacePreviewPlayer
import com.virtualstage.ui.H264PreviewPlayer
import com.virtualstage.ui.PreviewFrameAnalyzer
import com.virtualstage.ui.applyTextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class FloatingTransport {
    DIRECT_SURFACE,
    H264,
    JPEG
}

internal class FloatingPreviewStreamController(
    private val scope: CoroutineScope,
    private val listener: Listener
) {
    interface Listener {
        fun onGeometryChanged(width: Int, height: Int, rotation: Int)
        fun onFpsChanged(fps: Int)
        fun onStreamClosed()
    }

    var displayW: Int = 0
        private set
    var displayH: Int = 0
        private set
    var displayRotation: Int = 0
        private set
    var measuredFps: Int = 0
        private set
    var inputSession: DaemonClient.InputSession? = null
        private set

    private var directSlotW: Int = 0
    private var directSlotH: Int = 0
    private var transport: FloatingTransport = FloatingTransport.H264
    private var hasRenderedFrame: Boolean = false

    private val textureSurfaceFlow = MutableStateFlow<Surface?>(null)
    private val surfaceFrameTick = MutableStateFlow(0L)
    private var streamJob: Job? = null
    private var probeJob: Job? = null

    fun resetForNewDisplay() {
        displayW = 0
        displayH = 0
        displayRotation = 0
        directSlotW = 0
        directSlotH = 0
        measuredFps = 0
        transport = if (DaemonClient.canUseDirectSurface()) {
            FloatingTransport.DIRECT_SURFACE
        } else {
            FloatingTransport.H264
        }
    }

    fun createSurfaceTextureListener(textureView: TextureView): TextureView.SurfaceTextureListener =
        object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                if (transport == FloatingTransport.DIRECT_SURFACE && directSlotW > 0 && directSlotH > 0) {
                    st.setDefaultBufferSize(directSlotW, directSlotH)
                }
                applyTextureTransform(textureView, w, h, displayRotation)
                textureSurfaceFlow.value?.release()
                textureSurfaceFlow.value = Surface(st)
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                if (transport == FloatingTransport.DIRECT_SURFACE && directSlotW > 0 && directSlotH > 0) {
                    st.setDefaultBufferSize(directSlotW, directSlotH)
                }
                applyTextureTransform(textureView, w, h, displayRotation)
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                val prev = textureSurfaceFlow.value
                textureSurfaceFlow.value = null
                prev?.release()
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                surfaceFrameTick.value += 1L
            }
        }

    fun start(
        displayId: Int,
        textureView: TextureView,
        jpegView: ImageView,
        loadingSpinner: ProgressBar,
        protectedHintView: TextView
    ) {
        stop(protectedHintView)
        if (displayId <= 0) return

        loadingSpinner.visibility = View.VISIBLE
        protectedHintView.visibility = View.GONE
        hasRenderedFrame = false
        inputSession = DaemonClient.openInputSession(displayId, scope)

        probeJob = scope.launch {
            delay(3500L)
            if (!hasRenderedFrame) {
                protectedHintView.visibility = View.VISIBLE
            }
            var consecutiveDark = 0
            while (isActive) {
                if (transport != FloatingTransport.JPEG && hasRenderedFrame && textureView.isAvailable) {
                    val sample = runCatching { textureView.getBitmap(16, 16) }.getOrNull()
                    if (sample != null) {
                        val dark = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(sample)
                        sample.recycle()
                        if (dark) {
                            consecutiveDark++
                            if (consecutiveDark >= 2) {
                                protectedHintView.visibility = View.VISIBLE
                            }
                        } else {
                            consecutiveDark = 0
                            protectedHintView.visibility = View.GONE
                        }
                    }
                }
                delay(1500L)
            }
        }

        streamJob = scope.launch {
            if (transport != FloatingTransport.JPEG) {
                textureView.visibility = View.VISIBLE
                jpegView.visibility = View.GONE
                val surface = textureSurfaceFlow.filterNotNull().first()

                if (transport == FloatingTransport.DIRECT_SURFACE) {
                    var fallbackToH264 = false
                    DirectSurfacePreviewPlayer.runSession(
                        displayId = displayId,
                        outputSurface = surface,
                        frameTickFlow = surfaceFrameTick,
                        onConfigureBufferSize = { sw, sh ->
                            directSlotW = sw
                            directSlotH = sh
                            textureView.surfaceTexture?.setDefaultBufferSize(sw, sh)
                        },
                        onHeader = { w, h, rot ->
                            updateGeometry(w, h, rot)
                            applyTextureTransform(textureView, textureView.width, textureView.height, rot)
                        },
                        onOrientationChanged = { w, h, rot ->
                            updateGeometry(w, h, rot)
                            applyTextureTransform(textureView, textureView.width, textureView.height, rot)
                        },
                        onFrameRendered = { _, fps ->
                            hasRenderedFrame = true
                            loadingSpinner.visibility = View.GONE
                            updateFps(fps)
                        },
                        onIdle = {
                            updateFps(0)
                        },
                        onClosed = {
                            listener.onStreamClosed()
                        },
                        onFallbackToH264 = {
                            fallbackToH264 = true
                            updateFps(0)
                            transport = FloatingTransport.H264
                        }
                    )
                    if (!fallbackToH264 || !isActive) {
                        return@launch
                    }
                }

                if (transport == FloatingTransport.H264) {
                    H264PreviewPlayer.runStream(
                        displayId = displayId,
                        outputSurface = surface,
                        maxEdge = 1280,
                        bitrateKbps = 5500,
                        targetFps = 30,
                        onHeader = { w, h ->
                            updateGeometry(w, h, displayRotation)
                        },
                        onOrientationChanged = { w, h, rot ->
                            updateGeometry(w, h, rot)
                            applyTextureTransform(textureView, textureView.width, textureView.height, rot)
                        },
                        onFrameRendered = { _, fps ->
                            hasRenderedFrame = true
                            loadingSpinner.visibility = View.GONE
                            updateFps(fps)
                        },
                        onIdle = {
                            updateFps(0)
                        },
                        onClosed = {
                            listener.onStreamClosed()
                        },
                        onFallbackToJpeg = {
                            transport = FloatingTransport.JPEG
                            startJpegStream(displayId, textureView, jpegView, loadingSpinner, protectedHintView)
                        }
                    )
                }
            } else {
                startJpegStream(displayId, textureView, jpegView, loadingSpinner, protectedHintView)
            }
        }
    }

    private fun startJpegStream(
        displayId: Int,
        textureView: TextureView,
        jpegView: ImageView,
        loadingSpinner: ProgressBar,
        protectedHintView: TextView
    ) {
        streamJob?.cancel()
        textureView.visibility = View.GONE
        jpegView.visibility = View.VISIBLE
        streamJob = scope.launch {
            var windowStartMs = System.currentTimeMillis()
            var windowFrames = 0
            DaemonClient.streamPreview(
                displayId = displayId,
                maxEdge = 960,
                quality = 82,
                targetFps = 15
            ).collect { ev ->
                val now = System.currentTimeMillis()
                when (ev) {
                    is DaemonClient.PreviewStreamEvent.Frame -> {
                        hasRenderedFrame = true
                        loadingSpinner.visibility = View.GONE
                        jpegView.setImageBitmap(ev.bitmap)
                        val dark = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(ev.bitmap)
                        protectedHintView.visibility = if (dark) View.VISIBLE else View.GONE
                        if (ev.displayWidth != displayW || ev.displayHeight != displayH) {
                            updateGeometry(ev.displayWidth, ev.displayHeight, displayRotation)
                        }
                        windowFrames++
                        val elapsed = now - windowStartMs
                        if (elapsed >= 1000L) {
                            val fps = ((windowFrames * 1000L) / elapsed).toInt().coerceAtLeast(1)
                            windowStartMs = now
                            windowFrames = 0
                            updateFps(fps)
                        }
                    }
                    is DaemonClient.PreviewStreamEvent.Heartbeat -> {
                        if (measuredFps != 0) {
                            updateFps(0)
                        }
                    }
                    DaemonClient.PreviewStreamEvent.Closed -> listener.onStreamClosed()
                    is DaemonClient.PreviewStreamEvent.Error -> Unit
                }
            }
        }
    }

    fun stop(protectedHintView: TextView?) {
        probeJob?.cancel()
        probeJob = null
        streamJob?.cancel()
        streamJob = null
        inputSession?.close()
        inputSession = null
        hasRenderedFrame = false
        protectedHintView?.visibility = View.GONE
    }

    fun releaseSurface() {
        textureSurfaceFlow.value?.release()
        textureSurfaceFlow.value = null
    }

    private fun updateGeometry(w: Int, h: Int, rot: Int) {
        displayW = w
        displayH = h
        displayRotation = rot
        listener.onGeometryChanged(w, h, rot)
    }

    private fun updateFps(fps: Int) {
        measuredFps = fps
        listener.onFpsChanged(fps)
    }
}
