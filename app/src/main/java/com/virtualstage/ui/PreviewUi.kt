package com.virtualstage.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.model.StagedTaskInfo
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Preview transport selection.
 * Future DIRECT_SURFACE (Option 2 cross-process Surface) can reuse the same TextureView Surface host
 * and VirtualDisplayPool.SurfaceLease lifecycle without refactoring DisplayPreviewDialog.
 */
private enum class PreviewTransportMode {
    H264,
    JPEG
}

internal fun computeThumbnailSizeDp(bitmapWidth: Int, bitmapHeight: Int): Pair<Int, Int> = when {
    bitmapWidth <= 0 || bitmapHeight <= 0 -> 56 to 56
    bitmapWidth > bitmapHeight -> 84 to 56
    else -> 52 to 70
}

@Composable
fun StagedTaskThumbnail(
    displayId: Int,
    slotFrames: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var thumbBitmap by remember(displayId) { mutableStateOf<Bitmap?>(null) }
    var lastSeq by remember(displayId) { mutableLongStateOf(-1L) }

    LaunchedEffect(displayId, slotFrames) {
        if (displayId <= 0) return@LaunchedEffect
        val res = withContext(Dispatchers.IO) {
            DaemonClient.fetchSnapshot(
                displayId = displayId,
                maxEdge = 280,
                quality = 68,
                knownSeq = lastSeq
            )
        }
        if (res is DaemonClient.SnapshotResult.Frame) {
            thumbBitmap = res.bitmap
            lastSeq = res.frameSeq
        }
    }

    val (thumbW, thumbH) = computeThumbnailSizeDp(
        thumbBitmap?.width ?: 0,
        thumbBitmap?.height ?: 0
    )

    Surface(
        modifier = modifier
            .size(width = thumbW.dp, height = thumbH.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF13161E),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val bmp = thumbBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = stringResource(R.string.action_preview),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = stringResource(R.string.action_preview),
                    tint = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.size(18.dp)
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                    .padding(2.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(10.dp)
                )
            }
        }
    }
}

@Composable
fun DisplayPreviewDialog(
    task: StagedTaskInfo,
    onDismiss: () -> Unit,
    onUnstageTask: (Int) -> Unit,
    onPopOutFloating: (() -> Unit)? = null
) {
    val meta = rememberAppMeta(task.packageName)
    var transportMode by remember(task.displayId) { mutableStateOf(PreviewTransportMode.H264) }
    var previewBitmap by remember(task.displayId) { mutableStateOf<Bitmap?>(null) }
    var h264HasFrame by remember(task.displayId) { mutableStateOf(false) }
    var textureSurface by remember(task.displayId) { mutableStateOf<Surface?>(null) }
    var textureViewRef by remember(task.displayId) { mutableStateOf<TextureView?>(null) }
    var likelyProtected by remember(task.displayId) { mutableStateOf(false) }
    var slowFirstFrame by remember(task.displayId) { mutableStateOf(false) }
    var displayW by remember(task.displayId) { mutableIntStateOf(0) }
    var displayH by remember(task.displayId) { mutableIntStateOf(0) }
    var displayRotation by remember(task.displayId) { mutableIntStateOf(0) }
    val latestRotation by rememberUpdatedState(displayRotation)
    var latestSeq by remember(task.displayId) { mutableLongStateOf(task.slotFrames) }
    var measuredFps by remember(task.displayId) { mutableIntStateOf(0) }
    var paused by remember(task.displayId) { mutableStateOf(false) }
    var streamClosed by remember(task.displayId) { mutableStateOf(false) }
    var previewSize by remember(task.displayId) { mutableStateOf(IntSize.Zero) }
    val sessionScope = rememberCoroutineScope()
    var inputSession by remember(task.displayId) { mutableStateOf<DaemonClient.InputSession?>(null) }

    DisposableEffect(task.displayId, streamClosed) {
        if (streamClosed || task.displayId <= 0) {
            inputSession = null
            onDispose { }
        } else {
            val session = DaemonClient.openInputSession(task.displayId, sessionScope)
            inputSession = session
            onDispose {
                session.close()
                if (inputSession === session) {
                    inputSession = null
                }
            }
        }
    }

    LaunchedEffect(task.displayId, transportMode, textureSurface, paused, streamClosed) {
        if (transportMode != PreviewTransportMode.H264 || paused || streamClosed) return@LaunchedEffect
        val surface = textureSurface ?: return@LaunchedEffect
        H264PreviewPlayer.runStream(
            displayId = task.displayId,
            outputSurface = surface,
            maxEdge = 1280,
            bitrateKbps = 6000,
            targetFps = 60,
            onHeader = { w, h ->
                displayW = w
                displayH = h
            },
            onOrientationChanged = { w, h, rot ->
                displayW = w
                displayH = h
                displayRotation = rot
            },
            onFrameRendered = { seq, fps ->
                h264HasFrame = true
                slowFirstFrame = false
                latestSeq = seq
                measuredFps = fps
            },
            onIdle = {
                measuredFps = 0
            },
            onClosed = {
                measuredFps = 0
                streamClosed = true
            },
            onFallbackToJpeg = {
                measuredFps = 0
                transportMode = PreviewTransportMode.JPEG
            }
        )
    }

    LaunchedEffect(task.displayId, transportMode, paused, streamClosed) {
        if (transportMode != PreviewTransportMode.JPEG || paused || streamClosed) return@LaunchedEffect
        var windowStartMs = System.currentTimeMillis()
        var windowFrames = 0
        var lastFrameAtMs = 0L

        DaemonClient.streamPreview(
            displayId = task.displayId,
            maxEdge = 960,
            quality = 80,
            targetFps = 24
        ).collect { ev ->
            val now = System.currentTimeMillis()
            when (ev) {
                is DaemonClient.PreviewStreamEvent.Frame -> {
                    previewBitmap = ev.bitmap
                    slowFirstFrame = false
                    likelyProtected = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(ev.bitmap)
                    displayW = ev.displayWidth
                    displayH = ev.displayHeight
                    latestSeq = ev.frameSeq
                    lastFrameAtMs = now
                    windowFrames++
                    val elapsed = now - windowStartMs
                    if (elapsed >= 1000L) {
                        measuredFps = ((windowFrames * 1000L) / elapsed).toInt().coerceAtLeast(1)
                        windowStartMs = now
                        windowFrames = 0
                    } else if (measuredFps == 0 && windowFrames >= 2) {
                        measuredFps = 1
                    }
                }
                is DaemonClient.PreviewStreamEvent.Heartbeat -> {
                    if (ev.displayWidth > 0) displayW = ev.displayWidth
                    if (ev.displayHeight > 0) displayH = ev.displayHeight
                    if (ev.frameSeq > 0) latestSeq = ev.frameSeq
                    if (lastFrameAtMs > 0L && now - lastFrameAtMs > 1300L) {
                        measuredFps = 0
                        windowStartMs = now
                        windowFrames = 0
                    }
                }
                DaemonClient.PreviewStreamEvent.Closed -> {
                    measuredFps = 0
                    streamClosed = true
                }
                is DaemonClient.PreviewStreamEvent.Error -> {
                    measuredFps = 0
                }
            }
        }
    }

    LaunchedEffect(task.displayId, transportMode, h264HasFrame, paused, streamClosed) {
        if (paused || streamClosed) {
            likelyProtected = false
            slowFirstFrame = false
            return@LaunchedEffect
        }
        val frameReady = when (transportMode) {
            PreviewTransportMode.H264 -> h264HasFrame
            PreviewTransportMode.JPEG -> previewBitmap != null
        }
        if (!frameReady) {
            delay(3500L)
            slowFirstFrame = true
            return@LaunchedEffect
        }
        slowFirstFrame = false
        if (transportMode == PreviewTransportMode.H264) {
            while (isActive) {
                val tv = textureViewRef
                if (tv != null && tv.isAvailable) {
                    val sample = runCatching { tv.getBitmap(16, 16) }.getOrNull()
                    if (sample != null) {
                        likelyProtected = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(sample)
                        sample.recycle()
                    }
                }
                delay(2500L)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppIconThumb(packageName = task.packageName, contentDescription = meta.label, size = 36.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = meta.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.preview_title, task.displayId) + " · #${task.taskId}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (onPopOutFloating != null) {
                        IconButton(
                            onClick = onPopOutFloating,
                            enabled = !streamClosed
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = stringResource(R.string.action_floating_preview)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            sessionScope.launch(Dispatchers.IO) {
                                DaemonClient.sendCommand("ROTATE_VD ${task.displayId}")
                            }
                        },
                        enabled = !streamClosed && displayW > 0
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenRotation,
                            contentDescription = stringResource(R.string.preview_rotate)
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.preview_close)
                        )
                    }
                }

                val interactive = !paused && !streamClosed && displayW > 0 && displayH > 0
                val previewBoxHeight = if (displayW > displayH && displayW > 0) 260.dp else 360.dp
                val hasFirstFrame = when (transportMode) {
                    PreviewTransportMode.H264 -> h264HasFrame
                    PreviewTransportMode.JPEG -> previewBitmap != null
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = previewBoxHeight, max = 440.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF0E1015)
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { previewSize = it }
                            .pointerInput(task.displayId, inputSession, interactive, displayW, displayH) {
                                val session = inputSession ?: return@pointerInput
                                if (!interactive) return@pointerInput
                                val pool = PointerIdPool()
                                try {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val containerW = previewSize.width.toFloat()
                                            val containerH = previewSize.height.toFloat()
                                            for (change in event.changes) {
                                                val rawId = change.id.value
                                                when {
                                                    change.changedToDown() -> {
                                                        val mapped = PreviewCoordinateMapper.mapPoint(
                                                            touchX = change.position.x,
                                                            touchY = change.position.y,
                                                            containerW = containerW,
                                                            containerH = containerH,
                                                            displayW = displayW,
                                                            displayH = displayH,
                                                            clampToBounds = false
                                                        )
                                                        if (mapped != null) {
                                                            val pid = pool.acquire(rawId)
                                                            if (pid != null) {
                                                                session.sendTouch('D', pid, mapped.x, mapped.y)
                                                                change.consume()
                                                            }
                                                        }
                                                    }
                                                    change.changedToUpIgnoreConsumed() -> {
                                                        val pid = pool.release(rawId)
                                                        if (pid != null) {
                                                            val mapped = PreviewCoordinateMapper.mapPoint(
                                                                touchX = change.position.x,
                                                                touchY = change.position.y,
                                                                containerW = containerW,
                                                                containerH = containerH,
                                                                displayW = displayW,
                                                                displayH = displayH,
                                                                clampToBounds = true
                                                            )
                                                            if (mapped != null) {
                                                                session.sendTouch('U', pid, mapped.x, mapped.y)
                                                                change.consume()
                                                            }
                                                        }
                                                    }
                                                    change.pressed && change.positionChanged() -> {
                                                        val pid = pool.get(rawId)
                                                        if (pid != null) {
                                                            val mapped = PreviewCoordinateMapper.mapPoint(
                                                                touchX = change.position.x,
                                                                touchY = change.position.y,
                                                                containerW = containerW,
                                                                containerH = containerH,
                                                                displayW = displayW,
                                                                displayH = displayH,
                                                                clampToBounds = true
                                                            )
                                                            if (mapped != null) {
                                                                session.sendTouch('M', pid, mapped.x, mapped.y)
                                                                change.consume()
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } finally {
                                    pool.clear()
                                    session.sendReset()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (transportMode == PreviewTransportMode.H264) {
                            val texModifier = if (displayW > 0 && displayH > 0 && maxWidth.value > 0f && maxHeight.value > 0f) {
                                val scale = min(maxWidth.value / displayW.toFloat(), maxHeight.value / displayH.toFloat())
                                Modifier.size(
                                    width = (displayW * scale).dp,
                                    height = (displayH * scale).dp
                                )
                            } else {
                                Modifier.fillMaxSize()
                            }
                            AndroidView(
                                modifier = texModifier,
                                factory = { ctx ->
                                    TextureView(ctx).apply {
                                        isOpaque = false
                                        textureViewRef = this
                                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                                applyTextureTransform(this@apply, w, h, latestRotation)
                                                textureSurface?.release()
                                                textureSurface = Surface(st)
                                            }

                                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                                applyTextureTransform(this@apply, w, h, latestRotation)
                                            }

                                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                                val s = textureSurface
                                                textureSurface = null
                                                s?.release()
                                                return true
                                            }

                                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                            }
                                        }
                                    }
                                },
                                update = { tv ->
                                    applyTextureTransform(tv, tv.width, tv.height, displayRotation)
                                }
                            )
                        } else {
                            val bmp = previewBitmap
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = meta.label,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        if (!hasFirstFrame && !streamClosed) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    strokeWidth = 2.5.dp,
                                    color = Color.White
                                )
                                Text(
                                    text = stringResource(R.string.preview_waiting),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.78f)
                                )
                                if (slowFirstFrame) {
                                    Text(
                                        text = stringResource(R.string.preview_protected_waiting_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.65f),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        if (hasFirstFrame && likelyProtected && !paused && !streamClosed) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(10.dp),
                                shape = RoundedCornerShape(10.dp),
                                color = Color.Black.copy(alpha = 0.74f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Lock,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.preview_protected_hint),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        if (paused && !streamClosed) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp),
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.65f)
                            ) {
                                Text(
                                    text = stringResource(R.string.preview_paused_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (streamClosed) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.Black.copy(alpha = 0.78f),
                                modifier = Modifier.padding(20.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.preview_closed),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                )
                            }
                        }
                    }
                }

                if (displayW > 0 && displayH > 0) {
                    val transportLabel = if (transportMode == PreviewTransportMode.H264) "H.264" else "JPEG"
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = (if (measuredFps > 0 && !paused) {
                                stringResource(R.string.preview_meta_live, displayW, displayH, measuredFps, latestSeq)
                            } else {
                                stringResource(R.string.preview_meta_idle, displayW, displayH, latestSeq)
                            }) + " · $transportLabel",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (interactive) {
                            Text(
                                text = stringResource(R.string.preview_touch_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { inputSession?.sendKey(KeyEvent.KEYCODE_BACK) },
                        enabled = !streamClosed && displayW > 0
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.preview_back),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { paused = !paused },
                        enabled = !streamClosed
                    ) {
                        Icon(
                            imageVector = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(if (paused) R.string.preview_resume else R.string.preview_pause),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        onClick = {
                            onUnstageTask(task.taskId)
                            onDismiss()
                        },
                        enabled = !streamClosed,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(R.string.action_unstage_one),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

internal fun applyTextureTransform(view: TextureView, viewW: Int, viewH: Int, surfaceRotation: Int) {
    if (viewW <= 0 || viewH <= 0) return
    val matrix = Matrix()
    val cx = viewW * 0.5f
    val cy = viewH * 0.5f
    val degrees = PreviewRotationHelper.uprightDegrees(surfaceRotation)
    if (degrees != 0f) {
        matrix.postRotate(degrees, cx, cy)
    }
    val (sx, sy) = PreviewRotationHelper.computeTextureScale(viewW.toFloat(), viewH.toFloat(), surfaceRotation)
    if (sx != 1f || sy != 1f) {
        matrix.postScale(sx, sy, cx, cy)
    }
    view.setTransform(matrix)
}
