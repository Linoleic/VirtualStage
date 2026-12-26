package com.virtualstage.receiver

import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.ui.ResourceFormatters

data class StagedAggregateSummary(
    val count: Int,
    val totalCpuPercent: Float,
    val totalMemoryPssKb: Long,
    val allMuted: Boolean,
    val anyMuted: Boolean
)

object StageNotificationFormatter {
    const val NOTIF_ID_STAGED_SUMMARY = 1100

    fun childNotificationId(taskId: Int): Int = 1200 + (taskId and 0x7FFF)

    fun supportsBlackoutAction(daemonMode: String, hasSystemBeacon: Boolean): Boolean =
        !daemonMode.equals("shizuku", ignoreCase = true) && hasSystemBeacon

    fun aggregate(tasks: List<StagedTaskInfo>): StagedAggregateSummary {
        if (tasks.isEmpty()) {
            return StagedAggregateSummary(
                count = 0,
                totalCpuPercent = -1f,
                totalMemoryPssKb = 0L,
                allMuted = false,
                anyMuted = false
            )
        }
        var cpuSum = 0f
        var hasCpu = false
        var memSum = 0L
        var allMuted = true
        var anyMuted = false

        for (task in tasks) {
            val m = task.metrics
            if (m.cpuPercent >= 0f && m.cpuPercent.isFinite()) {
                cpuSum += m.cpuPercent
                hasCpu = true
            }
            if (m.memoryPssKb > 0L) {
                memSum += m.memoryPssKb
            }
            if (m.muted) {
                anyMuted = true
            } else {
                allMuted = false
            }
        }
        return StagedAggregateSummary(
            count = tasks.size,
            totalCpuPercent = if (hasCpu) cpuSum else -1f,
            totalMemoryPssKb = memSum,
            allMuted = allMuted,
            anyMuted = anyMuted
        )
    }

    fun formatSummaryLine(
        summary: StagedAggregateSummary,
        batteryTempC: Float,
        batteryPercent: Int
    ): String {
        val parts = mutableListOf<String>()
        ResourceFormatters.formatCpu(summary.totalCpuPercent).takeIf { it.isNotEmpty() }?.let {
            parts.add("CPU $it")
        }
        ResourceFormatters.formatMemoryMb(summary.totalMemoryPssKb).takeIf { it.isNotEmpty() }?.let {
            parts.add("RAM $it")
        }
        ResourceFormatters.formatTemp(batteryTempC).takeIf { it.isNotEmpty() }?.let {
            parts.add(it)
        }
        if (batteryPercent in 0..100) {
            parts.add("$batteryPercent%")
        }
        return parts.joinToString(" · ")
    }

    fun formatTaskLine(task: StagedTaskInfo, mutedLabel: String): String {
        val m = task.metrics
        val parts = mutableListOf<String>()
        if (task.displayId > 0) {
            parts.add("D#${task.displayId}")
        }
        if (m.fps >= 0f && m.fps.isFinite()) {
            parts.add("${m.fps.toInt()}fps")
        }
        ResourceFormatters.formatCpu(m.cpuPercent).takeIf { it.isNotEmpty() }?.let {
            parts.add("CPU $it")
        }
        ResourceFormatters.formatMemoryMb(m.memoryPssKb).takeIf { it.isNotEmpty() }?.let {
            parts.add(it)
        }
        if (m.muted && mutedLabel.isNotBlank()) {
            parts.add(mutedLabel)
        }
        return parts.joinToString(" · ")
    }
}
