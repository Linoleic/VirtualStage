package com.virtualstage.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.ColorDrawable
import android.util.Base64
import android.view.KeyEvent
import android.view.TextureView
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.ui.preview.PreviewCardFooter
import com.virtualstage.ui.preview.PreviewCardHeader
import com.virtualstage.ui.preview.PreviewFullscreenControls
import com.virtualstage.ui.preview.PreviewRemoteInputDialog
import com.virtualstage.ui.preview.PreviewSessionState
import com.virtualstage.ui.preview.PreviewTransportEffects
import com.virtualstage.ui.preview.PreviewTransportMode
import com.virtualstage.ui.preview.PreviewViewport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    onPopOutFloating: (() -> Unit)? = null,
    onResumeTask: ((Int, Int) -> Unit)? = null,
    onEndStagingTask: ((Int) -> Unit)? = null,
    initialFullscreenOverride: Boolean? = null
) {
    val context = LocalContext.current
    val hostActivity = remember(context) { context.findActivity() }
    val savedOrientation = remember(hostActivity) {
        hostActivity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    val meta = rememberAppMeta(task.packageName)
    val state = remember(task.displayId) {
        PreviewSessionState(
            initialTransportMode = if (DaemonClient.canUseDirectSurface()) {
                PreviewTransportMode.DIRECT_SURFACE
            } else {
                PreviewTransportMode.H264
            },
            initialSeq = task.slotFrames
        )
    }

    var fullscreenByDefault by remember { mutableStateOf(PreviewPreferences.fullscreenByDefault(context)) }
    var isFullscreen by remember(task.displayId, initialFullscreenOverride) {
        mutableStateOf(initialFullscreenOverride ?: fullscreenByDefault)
    }
    var showTextInputDialog by remember(task.displayId) { mutableStateOf(false) }
    var remoteInputText by remember(task.displayId) { mutableStateOf("") }
    var resumingTask by remember(task.displayId) { mutableStateOf(false) }
    var controlsExpanded by remember(task.displayId) { mutableStateOf(false) }
    var isDraggingHandle by remember { mutableStateOf(false) }
    var handleIdleDimmed by remember { mutableStateOf(false) }
    var handleInteractionSeq by remember { mutableIntStateOf(0) }
    var fullscreenSize by remember { mutableStateOf(IntSize.Zero) }
    val sessionScope = rememberCoroutineScope()
    var inputSession by remember(task.displayId) { mutableStateOf<DaemonClient.InputSession?>(null) }

    PreviewTransportEffects(displayId = task.displayId, state = state)

    LaunchedEffect(task.visible, state.streamClosed) {
        if (task.visible || state.streamClosed) {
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

    LaunchedEffect(isFullscreen, state.displayW, state.displayH, hostActivity) {
        val activity = hostActivity ?: return@LaunchedEffect
        val target = when (resolveFullscreenOrientation(isFullscreen, state.displayW, state.displayH)) {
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

    DisposableEffect(task.displayId, state.streamClosed) {
        if (state.streamClosed || task.displayId <= 0) {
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

    val rotateDisplay: () -> Unit = {
        sessionScope.launch(Dispatchers.IO) {
            DaemonClient.sendCommand("ROTATE_VD ${task.displayId}")
        }
    }

    val toggleDefaultFullscreen: () -> Unit = {
        val next = !fullscreenByDefault
        PreviewPreferences.setFullscreenByDefault(context, next)
        fullscreenByDefault = next
    }

    val unstageAndDismiss: () -> Unit = {
        onUnstageTask(task.taskId)
        onDismiss()
    }

    val overlayState = resolvePreviewOverlayState(
        streamClosed = state.streamClosed,
        taskVisible = task.visible,
        hasFirstFrame = state.hasFirstFrame,
        likelyProtected = state.likelyProtected,
        paused = state.paused
    )
    val interactive = !state.paused && !state.streamClosed && task.visible && state.displayW > 0 && state.displayH > 0

    Dialog(
        onDismissRequest = {
            when (resolveDialogBackAction(isFullscreen, state.streamClosed, controlsExpanded, taskVisible = task.visible)) {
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
                        PreviewCardHeader(
                            task = task,
                            appLabel = meta.label,
                            streamClosed = state.streamClosed,
                            displayW = state.displayW,
                            fullscreenByDefault = fullscreenByDefault,
                            hasPopOutFloating = onPopOutFloating != null,
                            onEnterFullscreen = {
                                controlsExpanded = false
                                isFullscreen = true
                                handleInteractionSeq++
                            },
                            onToggleDefaultFullscreen = toggleDefaultFullscreen,
                            onOpenTextInput = { showTextInputDialog = true },
                            onSendKey = { inputSession?.sendKey(it) },
                            onRotate = rotateDisplay,
                            onPopOutFloating = { onPopOutFloating?.invoke() },
                            onDismiss = onDismiss
                        )
                    }

                    // Fixed-slot viewport container — never removed/re-added on fullscreen toggle
                    PreviewViewport(
                        task = task,
                        appLabel = meta.label,
                        state = state,
                        isFullscreen = isFullscreen,
                        interactive = interactive,
                        overlayState = overlayState,
                        inputSession = inputSession,
                        resumingTask = resumingTask,
                        onResumeClick = {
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
                        },
                        onEndStagingClick = {
                            val endAction = onEndStagingTask ?: onUnstageTask
                            endAction(task.taskId)
                            onDismiss()
                        },
                        onDismiss = onDismiss
                    )

                    if (!isFullscreen) {
                        PreviewCardFooter(
                            state = state,
                            interactive = interactive,
                            onBack = { inputSession?.sendKey(KeyEvent.KEYCODE_BACK) },
                            onTogglePause = { state.paused = !state.paused },
                            onUnstageAndDismiss = unstageAndDismiss
                        )
                    }
                }
            }

            // Child 2: Fullscreen overlay layers (scrim + draggable edge handle + expanded panel)
            if (isFullscreen) {
                PreviewFullscreenControls(
                    task = task,
                    appLabel = meta.label,
                    state = state,
                    fullscreenSize = fullscreenSize,
                    controlsExpanded = controlsExpanded,
                    isDraggingHandle = isDraggingHandle,
                    handleIdleDimmed = handleIdleDimmed,
                    fullscreenByDefault = fullscreenByDefault,
                    hasPopOutFloating = onPopOutFloating != null,
                    onControlsExpandedChange = { controlsExpanded = it },
                    onDraggingHandleChange = { isDraggingHandle = it },
                    onInteraction = { handleInteractionSeq++ },
                    onOpenTextInput = { showTextInputDialog = true },
                    onSendKey = { inputSession?.sendKey(it) },
                    onRotate = rotateDisplay,
                    onTogglePause = { state.paused = !state.paused },
                    onPopOutFloating = { onPopOutFloating?.invoke() },
                    onExitFullscreen = { isFullscreen = false },
                    onToggleDefaultFullscreen = toggleDefaultFullscreen,
                    onUnstageAndDismiss = unstageAndDismiss,
                    onDismiss = onDismiss
                )
            }
        }
    }

    if (showTextInputDialog) {
        PreviewRemoteInputDialog(
            text = remoteInputText,
            streamClosed = state.streamClosed,
            displayW = state.displayW,
            onTextChange = { remoteInputText = it },
            onSendKey = { inputSession?.sendKey(it) },
            onSendText = {
                sendTextToVirtualDisplay(remoteInputText)
                remoteInputText = ""
                showTextInputDialog = false
            },
            onDismiss = { showTextInputDialog = false }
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
