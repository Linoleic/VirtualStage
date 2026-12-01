package com.virtualstage.ui

import java.util.Locale

internal object ResourceFormatters {
    fun formatDuration(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val secs = safe % 60L
        return when {
            hours > 0L -> String.format(Locale.US, "%dh %02dm", hours, minutes)
            minutes > 0L -> String.format(Locale.US, "%dm %02ds", minutes, secs)
            else -> "${secs}s"
        }
    }

    fun formatMemoryMb(pssKb: Long): String {
        if (pssKb < 0L) return ""
        val mb = pssKb / 1024.0
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.1f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
            else -> "${safe} B"
        }
    }

    fun formatCpu(percent: Float): String {
        if (!percent.isFinite() || percent < 0f) return ""
        return String.format(Locale.US, "%.1f%%", percent)
    }

    fun formatTemp(tempC: Float): String {
        if (!tempC.isFinite()) return ""
        return String.format(Locale.US, "%.1f°C", tempC)
    }

    fun formatWatts(watts: Float): String {
        if (!watts.isFinite() || watts <= 0f) return ""
        return String.format(Locale.US, "%.1fW", watts)
    }
}
