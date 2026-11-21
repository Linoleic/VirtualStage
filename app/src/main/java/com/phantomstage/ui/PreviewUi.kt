package com.phantomstage.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phantomstage.R
import com.phantomstage.daemon.DaemonClient
import com.phantomstage.model.StagedTaskInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

    Surface(
        modifier = modifier
            .size(width = 48.dp, height = 68.dp)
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
    onUnstageTask: (Int) -> Unit
) {
    val meta = rememberAppMeta(task.packageName)
    var previewBitmap by remember(task.displayId) { mutableStateOf<Bitmap?>(null) }
    var displayW by remember(task.displayId) { mutableIntStateOf(0) }
    var displayH by remember(task.displayId) { mutableIntStateOf(0) }
    var latestSeq by remember(task.displayId) { mutableLongStateOf(task.slotFrames) }
    var measuredFps by remember(task.displayId) { mutableIntStateOf(0) }
    var paused by remember(task.displayId) { mutableStateOf(false) }
    var streamClosed by remember(task.displayId) { mutableStateOf(false) }

    LaunchedEffect(task.displayId, paused, streamClosed) {
        if (paused || streamClosed) return@LaunchedEffect
        var windowStartMs = System.currentTimeMillis()
        var windowFrames = 0
        var lastFrameAtMs = 0L

        DaemonClient.streamPreview(
            displayId = task.displayId,
            maxEdge = 960,
            quality = 80,
            targetFps = 15
        ).collect { ev ->
            val now = System.currentTimeMillis()
            when (ev) {
                is DaemonClient.PreviewStreamEvent.Frame -> {
                    previewBitmap = ev.bitmap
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
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.preview_close)
                        )
                    }
                }

                val previewBoxHeight = if (displayW > displayH && displayW > 0) 260.dp else 360.dp

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = previewBoxHeight, max = 440.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF0E1015)
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = previewBitmap
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = meta.label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else if (!streamClosed) {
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
                    Text(
                        text = if (measuredFps > 0 && !paused) {
                            stringResource(R.string.preview_meta_live, displayW, displayH, measuredFps, latestSeq)
                        } else {
                            stringResource(R.string.preview_meta_idle, displayW, displayH, latestSeq)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
                        Text(stringResource(if (paused) R.string.preview_resume else R.string.preview_pause))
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
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.preview_close))
                    }
                }
            }
        }
    }
}
