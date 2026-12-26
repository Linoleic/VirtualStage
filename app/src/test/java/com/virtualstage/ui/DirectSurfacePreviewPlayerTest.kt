package com.virtualstage.ui

import com.virtualstage.daemon.parseDirectSurfaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectSurfacePreviewPlayerTest {

    @Test
    fun parseDirectSurfaceStateHandlesOkInactiveErrorAndMalformed() {
        val ok = parseDirectSurfaceState(
            """{"ok":true,"active":true,"displayId":6,"logicalWidth":1440,"logicalHeight":3120,"rotation":1,"slotWidth":1440,"slotHeight":3120}"""
        )
        assertTrue(ok.ok)
        assertTrue(ok.active)
        assertEquals(6, ok.displayId)
        assertEquals(1440, ok.logicalWidth)
        assertEquals(3120, ok.logicalHeight)
        assertEquals(1, ok.rotation)

        val inactive = parseDirectSurfaceState("""{"ok":true,"active":false}""")
        assertTrue(inactive.ok)
        assertFalse(inactive.active)

        val err = parseDirectSurfaceState("""{"ok":false,"active":false,"error":"display unavailable"}""")
        assertFalse(err.ok)
        assertFalse(err.active)
        assertEquals("display unavailable", err.error)

        val blank = parseDirectSurfaceState("")
        assertFalse(blank.ok)
        assertTrue(blank.error.isNotEmpty())

        val malformed = parseDirectSurfaceState("not-json")
        assertFalse(malformed.ok)
        assertFalse(malformed.active)
    }

    @Test
    fun frameMeterComputesEarlyEstimateWindowFpsAndIdleOnce() {
        val meter = DirectSurfaceFrameMeter(windowMs = 1000L, idleTimeoutMs = 1300L)

        val (seq1, fps1) = meter.onFrame(1000L)
        assertEquals(1L, seq1)
        assertEquals(0, fps1)

        // Two frames within 50ms -> early estimate = 40fps
        val (seq2, fps2) = meter.onFrame(1050L)
        assertEquals(2L, seq2)
        assertEquals(40, fps2)

        // 1000ms window completes with 3 frames -> 3fps
        val (seq3, fps3) = meter.onFrame(2000L)
        assertEquals(3L, seq3)
        assertEquals(3, fps3)

        assertFalse(meter.checkIdle(3200L))
        assertTrue(meter.checkIdle(3301L))
        assertEquals(0, meter.measuredFps)
        // Idle reported only once until another frame arrives
        assertFalse(meter.checkIdle(4000L))

        val (seq4, _) = meter.onFrame(4100L)
        assertEquals(4L, seq4)
        assertFalse(meter.checkIdle(5000L))
        assertTrue(meter.checkIdle(5401L))
    }
}
