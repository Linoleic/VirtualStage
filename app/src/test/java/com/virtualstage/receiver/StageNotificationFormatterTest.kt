package com.virtualstage.receiver

import com.virtualstage.model.StagedTaskInfo
import com.virtualstage.model.TaskResourceMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StageNotificationFormatterTest {

    @Test
    fun aggregateComputesCpuRamAndMuteFlags() {
        val tasks = listOf(
            StagedTaskInfo(
                taskId = 10,
                packageName = "com.example.a",
                topActivity = "Main",
                displayId = 2,
                visible = true,
                isRunning = true,
                metrics = TaskResourceMetrics(
                    cpuPercent = 12.4f,
                    memoryPssKb = 300 * 1024L,
                    fps = 60f,
                    muted = true
                )
            ),
            StagedTaskInfo(
                taskId = 11,
                packageName = "com.example.b",
                topActivity = "Main",
                displayId = 3,
                visible = true,
                isRunning = true,
                metrics = TaskResourceMetrics(
                    cpuPercent = 8.0f,
                    memoryPssKb = 212 * 1024L,
                    fps = 30f,
                    muted = false
                )
            )
        )

        val agg = StageNotificationFormatter.aggregate(tasks)
        assertEquals(2, agg.count)
        assertEquals(20.4f, agg.totalCpuPercent, 0.01f)
        assertEquals(512 * 1024L, agg.totalMemoryPssKb)
        assertFalse(agg.allMuted)
        assertTrue(agg.anyMuted)

        val summary = StageNotificationFormatter.formatSummaryLine(agg, 36.4f, 82)
        assertTrue(summary.contains("CPU"))
        assertTrue(summary.contains("RAM"))
        assertTrue(summary.contains("82%"))

        val lineA = StageNotificationFormatter.formatTaskLine(tasks[0], "Muted")
        assertTrue(lineA.contains("D#2"))
        assertTrue(lineA.contains("60fps"))
        assertTrue(lineA.contains("Muted"))

        val lineB = StageNotificationFormatter.formatTaskLine(tasks[1], "Muted")
        assertTrue(lineB.contains("D#3"))
        assertFalse(lineB.contains("Muted"))
    }

    @Test
    fun childNotificationIdsDoNotCollideWithSummaryOrEachOther() {
        val id1 = StageNotificationFormatter.childNotificationId(101)
        val id2 = StageNotificationFormatter.childNotificationId(102)
        assertNotEquals(StageNotificationFormatter.NOTIF_ID_STAGED_SUMMARY, id1)
        assertNotEquals(StageNotificationFormatter.NOTIF_ID_STAGED_SUMMARY, id2)
        assertNotEquals(id1, id2)
    }

    @Test
    fun supportsBlackoutAction_onlyForNonShizukuWithBeacon() {
        assertTrue(StageNotificationFormatter.supportsBlackoutAction("root", hasSystemBeacon = true))
        assertFalse(StageNotificationFormatter.supportsBlackoutAction("root", hasSystemBeacon = false))
        assertFalse(StageNotificationFormatter.supportsBlackoutAction("shizuku", hasSystemBeacon = true))
        assertFalse(StageNotificationFormatter.supportsBlackoutAction("SHIZUKU", hasSystemBeacon = false))
        assertTrue(StageNotificationFormatter.supportsBlackoutAction("", hasSystemBeacon = true))
        assertFalse(StageNotificationFormatter.supportsBlackoutAction("", hasSystemBeacon = false))
    }
}
