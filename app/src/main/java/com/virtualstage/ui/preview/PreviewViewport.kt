package com.virtualstage.ui.preview

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.virtualstage.R
import com.virtualstage.daemon.DaemonClient
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.ui.PointerIdPool
import com.virtualstage.ui.PreviewCoordinateMapper
import com.virtualstage.ui.PreviewOverlayState
import com.virtualstage.ui.applyTextureTransform
import kotlin.math.min

/**
 * Fixed-slot viewport container — must stay mounted in the same composition slot
 * across fullscreen toggles so the underlying [TextureView] is never destroyed/recreated.
 */
@Composable
internal fun PreviewViewport(
    task: StagedTaskInfo,
    appLabel: String,
    state: PreviewSessionState,
    isFullscreen: Boolean,
    interactive: Boolean,
    overlayState: PreviewOverlayState,
    inputSession: DaemonClient.InputSession?,
    resumingTask: Boolean,
    onResumeClick: () -> Unit,
    onEndStagingClick: () -> Unit,
    onDismiss: () -> Unit
) {
    var previewSize by remember(task.displayId) { mutableStateOf(IntSize.Zero) }
    val latestState by rememberUpdatedState(state)
    val previewBoxHeight = if (state.displayW > state.displayH && state.displayW > 0) 260.dp else 360.dp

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
                .pointerInput(task.displayId, inputSession, interactive, state.displayW, state.displayH) {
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
                                                displayW = state.displayW,
                                                displayH = state.displayH,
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
                                                    displayW = state.displayW,
                                                    displayH = state.displayH,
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
                                                    displayW = state.displayW,
                                                    displayH = state.displayH,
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
            if (state.transportMode != PreviewTransportMode.JPEG) {
                val texModifier = if (
                    state.displayW > 0 && state.displayH > 0 &&
                    maxWidth.value > 0f && maxHeight.value > 0f
                ) {
                    val scale = min(
                        maxWidth.value / state.displayW.toFloat(),
                        maxHeight.value / state.displayH.toFloat()
                    )
                    Modifier.size(
                        width = (state.displayW * scale).dp,
                        height = (state.displayH * scale).dp
                    )
                } else {
                    Modifier.fillMaxSize()
                }
                AndroidView(
                    modifier = texModifier,
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            isOpaque = false
                            state.textureViewRef = this
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    val s = latestState
                                    if (s.transportMode == PreviewTransportMode.DIRECT_SURFACE &&
                                        s.directSlotW > 0 && s.directSlotH > 0
                                    ) {
                                        st.setDefaultBufferSize(s.directSlotW, s.directSlotH)
                                    }
                                    applyTextureTransform(this@apply, w, h, s.displayRotation)
                                    s.textureSurface?.release()
                                    s.textureSurface = Surface(st)
                                }

                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                    val s = latestState
                                    if (s.transportMode == PreviewTransportMode.DIRECT_SURFACE &&
                                        s.directSlotW > 0 && s.directSlotH > 0
                                    ) {
                                        st.setDefaultBufferSize(s.directSlotW, s.directSlotH)
                                    }
                                    applyTextureTransform(this@apply, w, h, s.displayRotation)
                                }

                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    val s = latestState
                                    val prev = s.textureSurface
                                    s.textureSurface = null
                                    prev?.release()
                                    return true
                                }

                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
                                    latestState.surfaceFrameTick.value += 1L
                                }
                            }
                        }
                    },
                    update = { tv ->
                        applyTextureTransform(tv, tv.width, tv.height, state.displayRotation)
                    }
                )
            } else {
                val bmp = state.previewBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = appLabel,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            if (state.paused && !state.streamClosed) {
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
                        if (state.slowFirstFrame) {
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
                                    onClick = onResumeClick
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
                                    onClick = onEndStagingClick,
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
}
