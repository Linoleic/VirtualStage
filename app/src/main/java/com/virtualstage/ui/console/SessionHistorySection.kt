package com.virtualstage.ui.console

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.virtualstage.R
import com.virtualstage.model.StageSessionRecord
import com.virtualstage.ui.AppIconThumb
import com.virtualstage.ui.ResourceFormatters
import com.virtualstage.ui.rememberAppMeta
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SessionHistoryCard(
    records: List<StageSessionRecord>,
    onViewAll: () -> Unit,
    onRequestClear: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_session_history, records.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row {
                    if (records.size > 3) {
                        TextButton(onClick = onViewAll) {
                            Text(stringResource(R.string.action_view_all_history))
                        }
                    }
                    TextButton(onClick = onRequestClear) {
                        Text(stringResource(R.string.action_clear_history))
                    }
                }
            }

            records.take(3).forEachIndexed { idx, rec ->
                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                SessionHistoryRow(record = rec)
            }
        }
    }
}

@Composable
private fun SessionHistoryRow(record: StageSessionRecord) {
    val meta = rememberAppMeta(record.packageName)
    val timeLabel = remember(record.endTimeMs) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(record.endTimeMs))
    }
    val reasonLabel = when (record.endReason) {
        "returned" -> stringResource(R.string.history_reason_returned)
        "unstaged" -> stringResource(R.string.history_reason_unstaged)
        "released" -> stringResource(R.string.history_reason_released)
        "shutdown" -> stringResource(R.string.history_reason_shutdown)
        "overheat" -> stringResource(R.string.history_reason_overheat)
        "low_battery" -> stringResource(R.string.history_reason_low_battery)
        else -> stringResource(R.string.history_reason_exited)
    }
    val metricsLine = remember(record) {
        buildList {
            if (record.avgCpuPercent >= 0f) {
                add("CPU ${ResourceFormatters.formatCpu(record.avgCpuPercent)}")
            }
            if (record.peakMemoryPssKb > 0L) {
                add("RAM ${ResourceFormatters.formatMemoryMb(record.peakMemoryPssKb)}")
            }
            if (record.avgFps >= 0f) {
                add("${record.avgFps.toInt()} fps")
            }
            if (record.startBatteryPercent in 0..100 && record.endBatteryPercent in 0..100) {
                add("${record.startBatteryPercent}%→${record.endBatteryPercent}%")
            }
            ResourceFormatters.formatTemp(record.peakBatteryTempC).takeIf { it.isNotEmpty() }?.let { add("Max $it") }
            val netTotal = record.rxBytes + record.txBytes
            if (netTotal > 0L) add("Net ${ResourceFormatters.formatBytes(netTotal)}")
        }.joinToString(" · ")
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AppIconThumb(packageName = record.packageName, contentDescription = meta.label, size = 34.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = meta.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${ResourceFormatters.formatDuration(record.durationSec)} · $reasonLabel · $timeLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (metricsLine.isNotEmpty()) {
                Text(
                    text = metricsLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun SessionHistoryDialog(
    records: List<StageSessionRecord>,
    onRequestClear: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_dialog_title)) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(records, key = { it.id }) { rec ->
                    SessionHistoryRow(record = rec)
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 6.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.preview_close))
            }
        },
        dismissButton = {
            if (records.isNotEmpty()) {
                TextButton(onClick = onRequestClear) {
                    Text(stringResource(R.string.action_clear_history))
                }
            }
        }
    )
}
