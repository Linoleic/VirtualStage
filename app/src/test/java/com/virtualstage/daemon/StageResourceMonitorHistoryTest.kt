package com.virtualstage.daemon

import com.virtualstage.model.StageSessionRecord
import com.virtualstage.ui.SessionHistorySyncTracker
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StageResourceMonitorHistoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun historyRevisionIncrementsMonotonicallyPast50CapAndOnClear() {
        val clock = AtomicLong(1_000_000L)
        val file = File(tempFolder.root, "sessions.json")
        val monitor = StageResourceMonitor(file.absolutePath, StageResourceMonitor.Clock { clock.get() })
        val battery = StageResourceMonitor.DeviceBatteryInfo(80, 32f, 1.5f, false)

        val initialRev = monitor.historyRevision
        assertEquals(0, monitor.historyCount)

        for (i in 1..55) {
            val sample = StageResourceMonitor.TaskSampleInput(i, "com.example.app$i", 0, 10000 + i, 10L, false)
            monitor.sampleAndReconcile(listOf(sample), emptySet(), battery, false, null)
            clock.addAndGet(2_000L)
            monitor.finalizeAllSessions(battery, "unstaged")
        }

        assertEquals(50, monitor.historyCount)
        assertEquals(initialRev + 55L, monitor.historyRevision)

        val historyJson = monitor.buildHistoryJson()
        assertEquals(monitor.historyRevision, historyJson.getLong("historyRevision"))
        val sessions = StageSessionRecord.listFromJson(historyJson.toString())
        assertEquals(50, sessions.size)
        assertEquals("com.example.app55", sessions.first().packageName)
        assertEquals("com.example.app6", sessions.last().packageName)

        val beforeClearRev = monitor.historyRevision
        monitor.clearHistory()
        assertEquals(0, monitor.historyCount)
        assertEquals(beforeClearRev + 1L, monitor.historyRevision)
    }

    @Test
    fun historySyncTrackerRefreshesPast50AndRetriesAfterNullFetch() {
        val tracker = SessionHistorySyncTracker()
        val rec1 = StageSessionRecord(
            id = "1",
            packageName = "com.demo",
            startTimeMs = 1L,
            endTimeMs = 2000L,
            durationSec = 2L,
            endReason = "unstaged"
        )

        assertTrue(tracker.shouldFetch(connected = true, statusCount = 50, statusRevision = 51L))
        // Failed fetch returns null -> must NOT advance revision cursor!
        assertNull(tracker.onFetchResult(statusCount = 50, statusRevision = 51L, fetched = null))
        assertTrue(tracker.shouldFetch(connected = true, statusCount = 50, statusRevision = 51L))

        // Successful fetch advances cursor
        assertEquals(listOf(rec1), tracker.onFetchResult(statusCount = 50, statusRevision = 51L, fetched = listOf(rec1)))
        assertFalse(tracker.shouldFetch(connected = true, statusCount = 50, statusRevision = 51L))

        // Record #52 still has count == 50, but revision increments -> must fetch!
        assertTrue(tracker.shouldFetch(connected = true, statusCount = 50, statusRevision = 52L))
        assertEquals(listOf(rec1), tracker.onFetchResult(statusCount = 50, statusRevision = 52L, fetched = listOf(rec1)))
        assertFalse(tracker.shouldFetch(connected = true, statusCount = 50, statusRevision = 52L))
    }

    @Test
    fun historySyncTrackerFallsBackToCountOnLegacyDaemon() {
        val tracker = SessionHistorySyncTracker()
        assertTrue(tracker.shouldFetch(connected = true, statusCount = 0, statusRevision = -1L))
        tracker.onFetchResult(statusCount = 0, statusRevision = -1L, fetched = emptyList())
        assertFalse(tracker.shouldFetch(connected = true, statusCount = 0, statusRevision = -1L))
        assertTrue(tracker.shouldFetch(connected = true, statusCount = 1, statusRevision = -1L))
    }
}
