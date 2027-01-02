package com.virtualstage.ui.preview

import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.ui.AppIconThumb

@Composable
internal fun PreviewCardHeader(
    task: StagedTaskInfo,
    appLabel: String,
    streamClosed: Boolean,
    displayW: Int,
    fullscreenByDefault: Boolean,
    hasPopOutFloating: Boolean,
    onEnterFullscreen: () -> Unit,
    onToggleDefaultFullscreen: () -> Unit,
    onOpenTextInput: () -> Unit,
    onSendKey: (Int) -> Unit,
    onRotate: () -> Unit,
    onPopOutFloating: () -> Unit,
    onDismiss: () -> Unit
) {
    var showMoreMenu by remember(task.displayId) { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AppIconThumb(packageName = task.packageName, contentDescription = appLabel, size = 36.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = appLabel,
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
            onClick = onEnterFullscreen,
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
                        onToggleDefaultFullscreen()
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
                        onOpenTextInput()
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
                        onSendKey(KeyEvent.KEYCODE_VOLUME_UP)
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
                        onSendKey(KeyEvent.KEYCODE_VOLUME_DOWN)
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
                        onRotate()
                    }
                )
                if (hasPopOutFloating) {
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

@Composable
internal fun PreviewCardFooter(
    state: PreviewSessionState,
    interactive: Boolean,
    onBack: () -> Unit,
    onTogglePause: () -> Unit,
    onUnstageAndDismiss: () -> Unit
) {
    if (state.displayW > 0 && state.displayH > 0) {
        val transportLabel = state.transportMode.displayLabel()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = (if (state.measuredFps > 0 && !state.paused) {
                    stringResource(
                        R.string.preview_meta_live,
                        state.displayW,
                        state.displayH,
                        state.measuredFps,
                        state.latestSeq
                    )
                } else {
                    stringResource(
                        R.string.preview_meta_idle,
                        state.displayW,
                        state.displayH,
                        state.latestSeq
                    )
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
            onClick = onBack,
            enabled = !state.streamClosed && state.displayW > 0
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
            onClick = onTogglePause,
            enabled = !state.streamClosed
        ) {
            Icon(
                imageVector = if (state.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(if (state.paused) R.string.preview_resume else R.string.preview_pause),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        FilledTonalButton(
            onClick = onUnstageAndDismiss,
            enabled = !state.streamClosed,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreviewRemoteInputDialog(
    text: String,
    streamClosed: Boolean,
    displayW: Int,
    onTextChange: (String) -> Unit,
    onSendKey: (Int) -> Unit,
    onSendText: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.preview_remote_input)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = onTextChange,
                    placeholder = { Text(stringResource(R.string.preview_remote_input_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSendKey(KeyEvent.KEYCODE_PASTE) },
                        enabled = !streamClosed && displayW > 0
                    ) {
                        Text(stringResource(R.string.preview_paste_clipboard), maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onSendKey(KeyEvent.KEYCODE_ENTER) },
                        enabled = !streamClosed && displayW > 0
                    ) {
                        Text(stringResource(R.string.preview_key_enter), maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onSendKey(KeyEvent.KEYCODE_DEL) },
                        enabled = !streamClosed && displayW > 0
                    ) {
                        Text(stringResource(R.string.preview_key_backspace), maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = text.isNotEmpty() && !streamClosed,
                onClick = onSendText
            ) {
                Text(stringResource(R.string.preview_send_text))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.dialog_cancel))
            }
        }
    )
}
