package com.virtualstage.ui.preview

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.ui.AppIconThumb
import com.virtualstage.ui.EdgeHandleAnchor
import com.virtualstage.ui.FullscreenEdgeHandleMath
import com.virtualstage.ui.PreviewPreferences
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BoxScope.PreviewFullscreenControls(
    task: StagedTaskInfo,
    appLabel: String,
    state: PreviewSessionState,
    fullscreenSize: IntSize,
    controlsExpanded: Boolean,
    isDraggingHandle: Boolean,
    handleIdleDimmed: Boolean,
    fullscreenByDefault: Boolean,
    hasPopOutFloating: Boolean,
    onControlsExpandedChange: (Boolean) -> Unit,
    onDraggingHandleChange: (Boolean) -> Unit,
    onInteraction: () -> Unit,
    onOpenTextInput: () -> Unit,
    onSendKey: (Int) -> Unit,
    onRotate: () -> Unit,
    onTogglePause: () -> Unit,
    onPopOutFloating: () -> Unit,
    onExitFullscreen: () -> Unit,
    onToggleDefaultFullscreen: () -> Unit,
    onUnstageAndDismiss: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    var handleSnappedRight by remember { mutableStateOf(PreviewPreferences.handleSnappedRight(context)) }
    var handleVerticalFraction by remember { mutableFloatStateOf(PreviewPreferences.handleVerticalFraction(context)) }
    var dragCenterX by remember { mutableFloatStateOf(0f) }
    var dragCenterY by remember { mutableFloatStateOf(0f) }
    var expandedPanelSize by remember { mutableStateOf(IntSize.Zero) }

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
                    onControlsExpandedChange(false)
                    onInteraction()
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
                            onDraggingHandleChange(true)
                            onControlsExpandedChange(false)
                            onInteraction()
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
                            onDraggingHandleChange(false)
                            onInteraction()
                        },
                        onDragCancel = {
                            onDraggingHandleChange(false)
                            onInteraction()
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
                    onControlsExpandedChange(!controlsExpanded)
                    onInteraction()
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
                        contentDescription = appLabel,
                        size = 28.dp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = appLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val transportLabel = state.transportMode.displayLabel()
                        val metaLine = if (state.displayW > 0 && state.displayH > 0) {
                            val fpsLabel = if (state.measuredFps > 0 && !state.paused) "${state.measuredFps}fps" else "--"
                            "${state.displayW}×${state.displayH} · $fpsLabel · $transportLabel"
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
                        onClick = { onSendKey(KeyEvent.KEYCODE_BACK) },
                        enabled = !state.streamClosed && state.displayW > 0
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.preview_back),
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = {
                            onControlsExpandedChange(false)
                            onOpenTextInput()
                            onInteraction()
                        },
                        enabled = !state.streamClosed && task.visible
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Keyboard,
                            contentDescription = stringResource(R.string.preview_remote_input),
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = { onSendKey(KeyEvent.KEYCODE_VOLUME_DOWN) },
                        enabled = !state.streamClosed && state.displayW > 0
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                            contentDescription = stringResource(R.string.preview_volume_down),
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = { onSendKey(KeyEvent.KEYCODE_VOLUME_UP) },
                        enabled = !state.streamClosed && state.displayW > 0
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = stringResource(R.string.preview_volume_up),
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = onRotate,
                        enabled = !state.streamClosed && state.displayW > 0
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenRotation,
                            contentDescription = stringResource(R.string.preview_rotate),
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = onTogglePause,
                        enabled = !state.streamClosed
                    ) {
                        Icon(
                            imageVector = if (state.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = stringResource(
                                if (state.paused) R.string.preview_resume else R.string.preview_pause
                            ),
                            tint = Color.White
                        )
                    }
                    if (hasPopOutFloating) {
                        IconButton(
                            onClick = {
                                onControlsExpandedChange(false)
                                onPopOutFloating()
                            },
                            enabled = !state.streamClosed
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
                            onControlsExpandedChange(false)
                            onExitFullscreen()
                            onInteraction()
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
                        .clickable { onToggleDefaultFullscreen() }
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
                    onClick = onUnstageAndDismiss,
                    enabled = !state.streamClosed,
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
