package com.virtualstage.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.util.Base64
import android.view.KeyEvent
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.roundToInt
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Preview transport selection.
 * Shizuku mode prefers DIRECT_SURFACE (zero-copy Binder handoff) and falls back seamlessly
 * to H.264 -> JPEG if unavailable.
 */
private enum class PreviewTransportMode {
    DIRECT_SURFACE,
    H264,
    JPEG
}

private fun PreviewTransportMode.displayLabel(): String = when (this) {
    PreviewTransportMode.DIRECT_SURFACE -> "Direct"
    PreviewTransportMode.H264 -> "H.264"
    PreviewTransportMode.JPEG -> "JPEG"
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DisplayPreviewDialog(
    task: StagedTaskInfo,
    onDismiss: () -> Unit,
    onUnstageTask: (Int) -> Unit,
    onPopOutFloating: (() -> Unit)? = null,
    onResumeTask: ((Int, Int) -> Unit)? = null,
    onEndStagingTask: ((Int) -> Unit)? = null,
    initialFullscreenOverride: Boolean? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hostActivity = remember(context) { context.findActivity() }
    val savedOrientation = remember(hostActivity) {
        hostActivity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    val meta = rememberAppMeta(task.packageName)
    var transportMode by remember(task.displayId) {
        mutableStateOf(
            if (DaemonClient.canUseDirectSurface()) {
                PreviewTransportMode.DIRECT_SURFACE
            } else {
                PreviewTransportMode.H264
            }
        )
    }
    var previewBitmap by remember(task.displayId) { mutableStateOf<Bitmap?>(null) }
    var surfaceHasFrame by remember(task.displayId) { mutableStateOf(false) }
    val surfaceFrameTick = remember(task.displayId) { MutableStateFlow(0L) }
    var textureSurface by remember(task.displayId) { mutableStateOf<Surface?>(null) }
    var textureViewRef by remember(task.displayId) { mutableStateOf<TextureView?>(null) }
    var likelyProtected by remember(task.displayId) { mutableStateOf(false) }
    var slowFirstFrame by remember(task.displayId) { mutableStateOf(false) }
    var displayW by remember(task.displayId) { mutableIntStateOf(0) }
    var displayH by remember(task.displayId) { mutableIntStateOf(0) }
    var displayRotation by remember(task.displayId) { mutableIntStateOf(0) }
    var directSlotW by remember(task.displayId) { mutableIntStateOf(0) }
    var directSlotH by remember(task.displayId) { mutableIntStateOf(0) }
    val latestRotation by rememberUpdatedState(displayRotation)
    val latestSlotW by rememberUpdatedState(directSlotW)
    val latestSlotH by rememberUpdatedState(directSlotH)
    val latestTransportMode by rememberUpdatedState(transportMode)
    var latestSeq by remember(task.displayId) { mutableLongStateOf(task.slotFrames) }
    var measuredFps by remember(task.displayId) { mutableIntStateOf(0) }
    var paused by remember(task.displayId) { mutableStateOf(false) }
    var streamClosed by remember(task.displayId) { mutableStateOf(false) }
    var previewSize by remember(task.displayId) { mutableStateOf(IntSize.Zero) }
    var fullscreenByDefault by remember { mutableStateOf(PreviewPreferences.fullscreenByDefault(context)) }
    var isFullscreen by remember(task.displayId, initialFullscreenOverride) {
        mutableStateOf(initialFullscreenOverride ?: fullscreenByDefault)
    }
    var showMoreMenu by remember(task.displayId) { mutableStateOf(false) }
    var showTextInputDialog by remember(task.displayId) { mutableStateOf(false) }
    var remoteInputText by remember(task.displayId) { mutableStateOf("") }
    var resumingTask by remember(task.displayId) { mutableStateOf(false) }
    var controlsExpanded by remember(task.displayId) { mutableStateOf(false) }
    var handleSnappedRight by remember { mutableStateOf(PreviewPreferences.handleSnappedRight(context)) }
    var handleVerticalFraction by remember { mutableFloatStateOf(PreviewPreferences.handleVerticalFraction(context)) }
    var isDraggingHandle by remember { mutableStateOf(false) }
    var dragCenterX by remember { mutableFloatStateOf(0f) }
    var dragCenterY by remember { mutableFloatStateOf(0f) }
    var handleIdleDimmed by remember { mutableStateOf(false) }
    var handleInteractionSeq by remember { mutableIntStateOf(0) }
    var fullscreenSize by remember { mutableStateOf(IntSize.Zero) }
    var expandedPanelSize by remember { mutableStateOf(IntSize.Zero) }
    val sessionScope = rememberCoroutineScope()
    var inputSession by remember(task.displayId) { mutableStateOf<DaemonClient.InputSession?>(null) }

    LaunchedEffect(task.visible, streamClosed) {
        if (task.visible || streamClosed) {
            resumingTask = false
        }
    }

    LaunchedEffect(resumingTask) {
        if (resumingTask) {
            delay(4000L)
            resumingTask = false
        }
    }

    LaunchedEffect(isFullscreen, controlsExpanded, isDraggingHandle, handleInteractionSeq) {
        handleIdleDimmed = false
        if (isFullscreen && !controlsExpanded && !isDraggingHandle) {
            delay(2500L)
            handleIdleDimmed = true
        }
    }

    LaunchedEffect(isFullscreen, displayW, displayH, hostActivity) {
        val activity = hostActivity ?: return@LaunchedEffect
        val target = when (resolveFullscreenOrientation(isFullscreen, displayW, displayH)) {
            FullscreenOrientation.SENSOR_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            FullscreenOrientation.SENSOR_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            FullscreenOrientation.UNSPECIFIED -> savedOrientation
        }
        if (activity.requestedOrientation != target) {
            activity.requestedOrientation = target
        }
    }

    DisposableEffect(hostActivity) {
        onDispose {
            val activity = hostActivity ?: return@onDispose
            if (activity.requestedOrientation != savedOrientation) {
                activity.requestedOrientation = savedOrientation
            }
        }
    }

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
        if (transportMode != PreviewTransportMode.DIRECT_SURFACE || paused || streamClosed) return@LaunchedEffect
        val surface = textureSurface ?: return@LaunchedEffect
        DirectSurfacePreviewPlayer.runSession(
            displayId = task.displayId,
            outputSurface = surface,
            frameTickFlow = surfaceFrameTick,
            onConfigureBufferSize = { sw, sh ->
                directSlotW = sw
                directSlotH = sh
                textureViewRef?.surfaceTexture?.setDefaultBufferSize(sw, sh)
            },
            onHeader = { w, h, rot ->
                displayW = w
                displayH = h
                displayRotation = rot
            },
            onOrientationChanged = { w, h, rot ->
                displayW = w
                displayH = h
                displayRotation = rot
            },
            onFrameRendered = { seq, fps ->
                surfaceHasFrame = true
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
            onFallbackToH264 = {
                measuredFps = 0
                transportMode = PreviewTransportMode.H264
            }
        )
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
                surfaceHasFrame = true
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

    LaunchedEffect(task.displayId, transportMode, surfaceHasFrame, paused, streamClosed) {
        if (paused || streamClosed) {
            likelyProtected = false
            slowFirstFrame = false
            return@LaunchedEffect
        }
        val frameReady = when (transportMode) {
            PreviewTransportMode.DIRECT_SURFACE,
            PreviewTransportMode.H264 -> surfaceHasFrame
            PreviewTransportMode.JPEG -> previewBitmap != null
        }
        if (!frameReady) {
            delay(3500L)
            slowFirstFrame = true
            return@LaunchedEffect
        }
        slowFirstFrame = false
        if (transportMode != PreviewTransportMode.JPEG) {
            delay(600L)
            var consecutiveDark = 0
            while (isActive) {
                val tv = textureViewRef
                if (tv != null && tv.isAvailable) {
                    val sample = runCatching { tv.getBitmap(16, 16) }.getOrNull()
                    if (sample != null) {
                        val isDark = PreviewFrameAnalyzer.isLikelyProtectedBlackFrame(sample)
                        sample.recycle()
                        if (isDark) {
                            consecutiveDark++
                            likelyProtected = consecutiveDark >= 2
                        } else {
                            consecutiveDark = 0
                            likelyProtected = false
                        }
                    }
                }
                delay(1500L)
            }
        }
    }

    val sendTextToVirtualDisplay: (String) -> Unit = { rawText ->
        if (rawText.isNotEmpty()) {
            if (isDirectAsciiInput(rawText)) {
                val b64 = Base64.encodeToString(rawText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                sessionScope.launch(Dispatchers.IO) {
                    DaemonClient.sendCommand("INPUT_TEXT ${task.displayId} $b64")
                }
            } else {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("VirtualStage", rawText))
                inputSession?.sendKey(KeyEvent.KEYCODE_PASTE)
            }
        }
    }

    val hasFirstFrame = when (transportMode) {
        PreviewTransportMode.DIRECT_SURFACE,
        PreviewTransportMode.H264 -> surfaceHasFrame
        PreviewTransportMode.JPEG -> previewBitmap != null
    }
    val overlayState = resolvePreviewOverlayState(
        streamClosed = streamClosed,
        taskVisible = task.visible,
        hasFirstFrame = hasFirstFrame,
        likelyProtected = likelyProtected,
        paused = paused
    )
    val interactive = !paused && !streamClosed && task.visible && displayW > 0 && displayH > 0
    val previewBoxHeight = if (displayW > displayH && displayW > 0) 260.dp else 360.dp

    Dialog(
        onDismissRequest = {
            when (resolveDialogBackAction(isFullscreen, streamClosed, controlsExpanded, taskVisible = task.visible)) {
                FullscreenBackAction.DISMISS_PREVIEW -> onDismiss()
                FullscreenBackAction.COLLAPSE_CONTROLS -> {
                    controlsExpanded = false
                    handleInteractionSeq++
                }
                FullscreenBackAction.FORWARD_BACK_KEY -> {
                    inputSession?.sendKey(KeyEvent.KEYCODE_BACK)
                }
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        val dialogView = LocalView.current
        val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window

        DisposableEffect(dialogWindow) {
            if (dialogWindow != null) {
                dialogWindow.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT
                )
                dialogWindow.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                dialogWindow.setDimAmount(0f)
                WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
                dialogWindow.attributes = dialogWindow.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
            onDispose { }
        }

        DisposableEffect(isFullscreen, dialogWindow, hostActivity) {
            val hostWindow = hostActivity?.window
            val dialogCtrl = dialogWindow?.let { WindowCompat.getInsetsController(it, it.decorView) }
            val hostCtrl = hostWindow?.let { WindowCompat.getInsetsController(it, it.decorView) }
            if (isFullscreen) {
                dialogCtrl?.let {
                    it.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    it.hide(WindowInsetsCompat.Type.systemBars())
                }
                hostCtrl?.let {
                    it.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    it.hide(WindowInsetsCompat.Type.systemBars())
                }
            } else {
                dialogCtrl?.show(WindowInsetsCompat.Type.systemBars())
                hostCtrl?.show(WindowInsetsCompat.Type.systemBars())
            }
            onDispose {
                dialogCtrl?.show(WindowInsetsCompat.Type.systemBars())
                hostCtrl?.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        val rootModifier = Modifier
            .fillMaxSize()
            .background(if (isFullscreen) Color.Black else Color.Black.copy(alpha = 0.56f))
            .then(
                if (!isFullscreen) {
                    Modifier
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                        .systemBarsPadding()
                } else {
                    Modifier
                }
            )
            .onSizeChanged { fullscreenSize = it }

        Box(
            modifier = rootModifier,
            contentAlignment = Alignment.Center
        ) {
            // Child 1: Single fixed-slot card / fullscreen container so TextureView stays mounted
            val cardModifier = if (isFullscreen) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .padding(horizontal = 16.dp, vertical = 20.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            }
            Surface(
                modifier = cardModifier,
                shape = if (isFullscreen) RectangleShape else RoundedCornerShape(22.dp),
                color = if (isFullscreen) Color.Black else MaterialTheme.colorScheme.surface,
                tonalElevation = if (isFullscreen) 0.dp else 6.dp
            ) {
                Column(
                    modifier = if (isFullscreen) Modifier.fillMaxSize() else Modifier.padding(16.dp),
                    verticalArrangement = if (isFullscreen) Arrangement.Top else Arrangement.spacedBy(12.dp)
                ) {
                    if (!isFullscreen) {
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
                            IconButton(
                                onClick = {
                                    controlsExpanded = false
                                    isFullscreen = true
                                    handleInteractionSeq++
                                },
                                enabled = !streamClosed
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Fullscreen,
                                    contentDescription = stringResource(R.string.preview_fullscreen)
                                )
                            }
                            Box {
                                IconButton(onClick = { showMoreMenu = true }) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = stringResource(R.string.preview_more_options)
                                    )
                                }
                                DropdownMenu(
                                    expanded = showMoreMenu,
                                    onDismissRequest = { showMoreMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.preview_default_fullscreen)) },
                                        trailingIcon = {
                                            Checkbox(
                                                checked = fullscreenByDefault,
                                                onCheckedChange = null
                                            )
                                        },
                                        onClick = {
                                            val next = !fullscreenByDefault
                                            PreviewPreferences.setFullscreenByDefault(context, next)
                                            fullscreenByDefault = next
                                            showMoreMenu = false
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.preview_remote_input)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Keyboard,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !streamClosed && task.visible,
                                        onClick = {
                                            showMoreMenu = false
                                            showTextInputDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.preview_volume_up)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !streamClosed && displayW > 0,
                                        onClick = {
                                            showMoreMenu = false
                                            inputSession?.sendKey(KeyEvent.KEYCODE_VOLUME_UP)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.preview_volume_down)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !streamClosed && displayW > 0,
                                        onClick = {
                                            showMoreMenu = false
                                            inputSession?.sendKey(KeyEvent.KEYCODE_VOLUME_DOWN)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.preview_rotate)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.ScreenRotation,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !streamClosed && displayW > 0,
                                        onClick = {
                                            showMoreMenu = false
                                            sessionScope.launch(Dispatchers.IO) {
                                                DaemonClient.sendCommand("ROTATE_VD ${task.displayId}")
                                            }
                                        }
                                    )
                                    if (onPopOutFloating != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.action_floating_preview)) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.PictureInPictureAlt,
                                                    contentDescription = null
                                                )
                                            },
                                            enabled = !streamClosed,
                                            onClick = {
                                                showMoreMenu = false
                                                onPopOutFloating()
                                            }
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.preview_close)
                                )
                            }
                        }
                    }

                    // Fixed-slot viewport container — never removed/re-added on fullscreen toggle
                    Surface(
                        modifier = if (isFullscreen) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = previewBoxHeight, max = 440.dp)
                        },
                        shape = if (isFullscreen) RectangleShape else RoundedCornerShape(14.dp),
                        color = if (isFullscreen) Color.Black else Color(0xFF0E1015)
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
                            if (transportMode != PreviewTransportMode.JPEG) {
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
                                                    if (latestTransportMode == PreviewTransportMode.DIRECT_SURFACE
                                                        && latestSlotW > 0 && latestSlotH > 0
                                                    ) {
                                                        st.setDefaultBufferSize(latestSlotW, latestSlotH)
                                                    }
                                                    applyTextureTransform(this@apply, w, h, latestRotation)
                                                    textureSurface?.release()
                                                    textureSurface = Surface(st)
                                                }

                                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                                    if (latestTransportMode == PreviewTransportMode.DIRECT_SURFACE
                                                        && latestSlotW > 0 && latestSlotH > 0
                                                    ) {
                                                        st.setDefaultBufferSize(latestSlotW, latestSlotH)
                                                    }
                                                    applyTextureTransform(this@apply, w, h, latestRotation)
                                                }

                                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                                    val s = textureSurface
                                                    textureSurface = null
                                                    s?.release()
                                                    return true
                                                }

                                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                                    surfaceFrameTick.value += 1L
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

                            when (overlayState) {
                                PreviewOverlayState.WAITING_FIRST_FRAME -> {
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
                                PreviewOverlayState.PROTECTED_HINT -> {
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
                                PreviewOverlayState.TASK_BACKGROUNDED -> {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = Color(0xF01A1D24),
                                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                                        modifier = Modifier.padding(20.dp)
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier
                                                .widthIn(max = 300.dp)
                                                .padding(horizontal = 18.dp, vertical = 16.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.preview_task_backgrounded_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color.White,
                                                textAlign = TextAlign.Center
                                            )
                                            Text(
                                                text = stringResource(R.string.preview_task_backgrounded_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color.White.copy(alpha = 0.74f),
                                                textAlign = TextAlign.Center
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                FilledTonalButton(
                                                    enabled = !resumingTask,
                                                    onClick = {
                                                        resumingTask = true
                                                        if (onResumeTask != null) {
                                                            onResumeTask(task.taskId, task.displayId)
                                                        } else {
                                                            sessionScope.launch(Dispatchers.IO) {
                                                                DaemonClient.sendCommand("RESUME_TASK ${task.taskId} ${task.displayId}")
                                                                withContext(Dispatchers.Main) {
                                                                    resumingTask = false
                                                                }
                                                            }
                                                        }
                                                    }
                                                ) {
                                                    if (resumingTask) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(14.dp),
                                                            strokeWidth = 2.dp
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                    }
                                                    Text(
                                                        text = stringResource(R.string.preview_relaunch_task),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        val endAction = onEndStagingTask ?: onUnstageTask
                                                        endAction(task.taskId)
                                                        onDismiss()
                                                    },
                                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f))
                                                ) {
                                                    Text(
                                                        text = stringResource(R.string.preview_end_staging),
                                                        color = Color.White,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            if (isFullscreen) {
                                                TextButton(onClick = onDismiss) {
                                                    Text(
                                                        text = stringResource(R.string.preview_close),
                                                        color = Color.White.copy(alpha = 0.85f)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                PreviewOverlayState.STREAM_CLOSED -> {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.Black.copy(alpha = 0.78f),
                                        modifier = Modifier.padding(20.dp)
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.preview_closed),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = Color.White,
                                                textAlign = TextAlign.Center
                                            )
                                            if (isFullscreen) {
                                                TextButton(onClick = onDismiss) {
                                                    Text(
                                                        text = stringResource(R.string.preview_close),
                                                        color = Color.White
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                PreviewOverlayState.NONE -> Unit
                            }
                        }
                    }

                    if (!isFullscreen) {
                        if (displayW > 0 && displayH > 0) {
                            val transportLabel = transportMode.displayLabel()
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

            // Child 2: Fullscreen overlay layers (scrim + draggable edge handle + expanded panel)
            if (isFullscreen) {
                val handleWidthDp = 28.dp
                val handleHeightDp = 68.dp
                val handleWidthPx = with(density) { handleWidthDp.toPx() }
                val handleHeightPx = with(density) { handleHeightDp.toPx() }
                val panelMarginPx = with(density) { 16.dp.toPx() }
                val panelHorizontalMarginPx = handleWidthPx + with(density) { 12.dp.toPx() }
                val anchor = EdgeHandleAnchor(
                    snappedRight = handleSnappedRight,
                    verticalFraction = handleVerticalFraction
                )
                val containerW = fullscreenSize.width.toFloat()
                val containerH = fullscreenSize.height.toFloat()
                val handleAlpha by animateFloatAsState(
                    targetValue = if (handleIdleDimmed && !controlsExpanded && !isDraggingHandle) 0.35f else 0.92f,
                    label = "edgeHandleAlpha"
                )
                val latestContainerW by rememberUpdatedState(containerW)
                val latestContainerH by rememberUpdatedState(containerH)
                val latestSnappedRight by rememberUpdatedState(handleSnappedRight)
                val latestVerticalFraction by rememberUpdatedState(handleVerticalFraction)

                // Scrim to collapse expanded controls without leaking touches
                if (controlsExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                controlsExpanded = false
                                handleInteractionSeq++
                            }
                    )
                }

                // Draggable edge pill handle
                val (handleX, handleY) = if (isDraggingHandle && containerW > 0f && containerH > 0f) {
                    val x = (dragCenterX - handleWidthPx * 0.5f).coerceIn(0f, (containerW - handleWidthPx).coerceAtLeast(0f))
                    val y = (dragCenterY - handleHeightPx * 0.5f).coerceIn(0f, (containerH - handleHeightPx).coerceAtLeast(0f))
                    x to y
                } else {
                    FullscreenEdgeHandleMath.computeHandleTopLeft(
                        anchor = anchor,
                        containerW = containerW,
                        containerH = containerH,
                        handleW = handleWidthPx,
                        handleH = handleHeightPx,
                        edgeInsetPx = 0f
                    )
                }
                val handleShape = when {
                    isDraggingHandle -> RoundedCornerShape(14.dp)
                    handleSnappedRight -> RoundedCornerShape(topStart = 14.dp, bottomStart = 14.dp)
                    else -> RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)
                }
                val handleCd = stringResource(R.string.preview_edge_handle_cd)

                if (containerW > 0f && containerH > 0f) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .offset { IntOffset(handleX.roundToInt(), handleY.roundToInt()) }
                            .size(width = handleWidthDp, height = handleHeightDp)
                            .systemGestureExclusion()
                            .graphicsLayer { alpha = handleAlpha }
                            .pointerInput(handleWidthPx, handleHeightPx) {
                                detectDragGestures(
                                    onDragStart = {
                                        val (startX, startY) = FullscreenEdgeHandleMath.computeHandleTopLeft(
                                            anchor = EdgeHandleAnchor(latestSnappedRight, latestVerticalFraction),
                                            containerW = latestContainerW,
                                            containerH = latestContainerH,
                                            handleW = handleWidthPx,
                                            handleH = handleHeightPx,
                                            edgeInsetPx = 0f
                                        )
                                        dragCenterX = startX + handleWidthPx * 0.5f
                                        dragCenterY = startY + handleHeightPx * 0.5f
                                        isDraggingHandle = true
                                        controlsExpanded = false
                                        handleInteractionSeq++
                                    },
                                    onDragEnd = {
                                        val snapped = FullscreenEdgeHandleMath.snapAfterDrag(
                                            centerX = dragCenterX,
                                            centerY = dragCenterY,
                                            containerW = latestContainerW,
                                            containerH = latestContainerH,
                                            fallbackRight = latestSnappedRight
                                        )
                                        handleSnappedRight = snapped.snappedRight
                                        handleVerticalFraction = snapped.verticalFraction
                                        PreviewPreferences.saveHandlePosition(
                                            context,
                                            snapped.snappedRight,
                                            snapped.verticalFraction
                                        )
                                        isDraggingHandle = false
                                        handleInteractionSeq++
                                    },
                                    onDragCancel = {
                                        isDraggingHandle = false
                                        handleInteractionSeq++
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragCenterX += dragAmount.x
                                        dragCenterY += dragAmount.y
                                    }
                                )
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = handleCd
                            ) {
                                controlsExpanded = !controlsExpanded
                                handleInteractionSeq++
                            },
                        shape = handleShape,
                        color = Color(0xFF1A1D24),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                        shadowElevation = 4.dp
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 3.dp, height = 16.dp)
                                    .background(Color.White.copy(alpha = 0.45f), RoundedCornerShape(2.dp))
                            )
                            Spacer(Modifier.height(2.dp))
                            Icon(
                                imageVector = when {
                                    handleSnappedRight && !controlsExpanded -> Icons.Rounded.ChevronLeft
                                    handleSnappedRight && controlsExpanded -> Icons.Rounded.ChevronRight
                                    !controlsExpanded -> Icons.Rounded.ChevronRight
                                    else -> Icons.Rounded.ChevronLeft
                                },
                                contentDescription = handleCd,
                                tint = Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Expanded floating action panel
                val (panelX, panelY) = FullscreenEdgeHandleMath.computeExpandedPanelTopLeft(
                    anchor = anchor,
                    containerW = containerW,
                    containerH = containerH,
                    panelW = expandedPanelSize.width.toFloat(),
                    panelH = expandedPanelSize.height.toFloat(),
                    marginPx = panelMarginPx,
                    horizontalMarginPx = panelHorizontalMarginPx
                )
                AnimatedVisibility(
                    visible = controlsExpanded,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(panelX.roundToInt(), panelY.roundToInt()) }
                ) {
                    Surface(
                        modifier = Modifier
                            .widthIn(min = 240.dp, max = 320.dp)
                            .onSizeChanged { expandedPanelSize = it }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            ),
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xF51A1D24),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                        shadowElevation = 8.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppIconThumb(
                                    packageName = task.packageName,
                                    contentDescription = meta.label,
                                    size = 28.dp
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = meta.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val transportLabel = transportMode.displayLabel()
                                    val metaLine = if (displayW > 0 && displayH > 0) {
                                        val fpsLabel = if (measuredFps > 0 && !paused) "${measuredFps}fps" else "--"
                                        "${displayW}×${displayH} · $fpsLabel · $transportLabel"
                                    } else {
                                        stringResource(R.string.preview_title, task.displayId)
                                    }
                                    Text(
                                        text = metaLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = Color.White.copy(alpha = 0.72f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = onDismiss,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.preview_close),
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = { inputSession?.sendKey(KeyEvent.KEYCODE_BACK) },
                                    enabled = !streamClosed && displayW > 0
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = stringResource(R.string.preview_back),
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        controlsExpanded = false
                                        showTextInputDialog = true
                                        handleInteractionSeq++
                                    },
                                    enabled = !streamClosed && task.visible
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Keyboard,
                                        contentDescription = stringResource(R.string.preview_remote_input),
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { inputSession?.sendKey(KeyEvent.KEYCODE_VOLUME_DOWN) },
                                    enabled = !streamClosed && displayW > 0
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                                        contentDescription = stringResource(R.string.preview_volume_down),
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { inputSession?.sendKey(KeyEvent.KEYCODE_VOLUME_UP) },
                                    enabled = !streamClosed && displayW > 0
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = stringResource(R.string.preview_volume_up),
                                        tint = Color.White
                                    )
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
                                        contentDescription = stringResource(R.string.preview_rotate),
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { paused = !paused },
                                    enabled = !streamClosed
                                ) {
                                    Icon(
                                        imageVector = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                        contentDescription = stringResource(
                                            if (paused) R.string.preview_resume else R.string.preview_pause
                                        ),
                                        tint = Color.White
                                    )
                                }
                                if (onPopOutFloating != null) {
                                    IconButton(
                                        onClick = {
                                            controlsExpanded = false
                                            onPopOutFloating()
                                        },
                                        enabled = !streamClosed
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PictureInPictureAlt,
                                            contentDescription = stringResource(R.string.action_floating_preview),
                                            tint = Color.White
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        controlsExpanded = false
                                        isFullscreen = false
                                        handleInteractionSeq++
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FullscreenExit,
                                        contentDescription = stringResource(R.string.preview_exit_fullscreen),
                                        tint = Color.White
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val next = !fullscreenByDefault
                                        PreviewPreferences.setFullscreenByDefault(context, next)
                                        fullscreenByDefault = next
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.preview_default_fullscreen),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.9f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Checkbox(
                                    checked = fullscreenByDefault,
                                    onCheckedChange = null,
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = MaterialTheme.colorScheme.primary,
                                        uncheckedColor = Color.White.copy(alpha = 0.7f),
                                        checkmarkColor = MaterialTheme.colorScheme.onPrimary
                                    )
                                )
                            }

                            FilledTonalButton(
                                onClick = {
                                    onUnstageTask(task.taskId)
                                    onDismiss()
                                },
                                enabled = !streamClosed,
                                modifier = Modifier.fillMaxWidth()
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
    }

    if (showTextInputDialog) {
        AlertDialog(
            onDismissRequest = { showTextInputDialog = false },
            title = { Text(stringResource(R.string.preview_remote_input)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = remoteInputText,
                        onValueChange = { remoteInputText = it },
                        placeholder = { Text(stringResource(R.string.preview_remote_input_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { inputSession?.sendKey(KeyEvent.KEYCODE_PASTE) },
                            enabled = !streamClosed && displayW > 0
                        ) {
                            Text(stringResource(R.string.preview_paste_clipboard), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { inputSession?.sendKey(KeyEvent.KEYCODE_ENTER) },
                            enabled = !streamClosed && displayW > 0
                        ) {
                            Text(stringResource(R.string.preview_key_enter), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { inputSession?.sendKey(KeyEvent.KEYCODE_DEL) },
                            enabled = !streamClosed && displayW > 0
                        ) {
                            Text(stringResource(R.string.preview_key_backspace), maxLines = 1)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = remoteInputText.isNotEmpty() && !streamClosed,
                    onClick = {
                        sendTextToVirtualDisplay(remoteInputText)
                        remoteInputText = ""
                        showTextInputDialog = false
                    }
                ) {
                    Text(stringResource(R.string.preview_send_text))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTextInputDialog = false }) {
                    Text(stringResource(R.string.dialog_cancel))
                }
            }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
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
