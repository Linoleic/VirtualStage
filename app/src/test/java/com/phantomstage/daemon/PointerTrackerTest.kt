package com.phantomstage.daemon

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerTrackerTest {

    @Test
    fun singleTouchLifecycle_downMoveUp() {
        val tracker = PointerTracker()

        val down = tracker.apply('D', 0, 100f, 200f, 1000L)
        assertNotNull(down)
        assertEquals(PointerTracker.ACTION_DOWN, down!!.androidAction)
        assertEquals(1000L, down.downTimeMs)
        assertEquals(1000L, down.eventTimeMs)
        assertEquals(1, down.pointerCount)
        assertFalse(down.isUpOrCancel)
        assertEquals(1, tracker.activeCount)

        val move = tracker.apply('M', 0, 150f, 250f, 1016L)
        assertNotNull(move)
        assertEquals(PointerTracker.ACTION_MOVE, move!!.androidAction)
        assertEquals(1000L, move.downTimeMs)
        assertEquals(1016L, move.eventTimeMs)
        assertEquals(150f, move.xs[0], 0.01f)
        assertEquals(250f, move.ys[0], 0.01f)
        assertFalse(move.isUpOrCancel)

        val up = tracker.apply('U', 0, 155f, 260f, 1032L)
        assertNotNull(up)
        assertEquals(PointerTracker.ACTION_UP, up!!.androidAction)
        assertEquals(1, up.pointerCount)
        assertTrue(up.isUpOrCancel)
        assertEquals(0, tracker.activeCount)
    }

    @Test
    fun multiTouch_twoFingersPointerDownAndUp() {
        val tracker = PointerTracker()

        val d0 = tracker.apply('D', 3, 10f, 20f, 500L)!!
        assertEquals(PointerTracker.ACTION_DOWN, d0.androidAction)

        val d1 = tracker.apply('D', 7, 30f, 40f, 510L)!!
        assertEquals(
            PointerTracker.ACTION_POINTER_DOWN or (1 shl PointerTracker.ACTION_POINTER_INDEX_SHIFT),
            d1.androidAction
        )
        assertEquals(500L, d1.downTimeMs)
        assertEquals(2, d1.pointerCount)
        assertArrayEquals(intArrayOf(3, 7), d1.pointerIds)

        val u0 = tracker.apply('U', 3, 12f, 22f, 520L)!!
        assertEquals(
            PointerTracker.ACTION_POINTER_UP or (0 shl PointerTracker.ACTION_POINTER_INDEX_SHIFT),
            u0.androidAction
        )
        assertEquals(2, u0.pointerCount)
        assertTrue(u0.isUpOrCancel)
        assertEquals(1, tracker.activeCount)

        val u1 = tracker.apply('U', 7, 32f, 42f, 530L)!!
        assertEquals(PointerTracker.ACTION_UP, u1.androidAction)
        assertEquals(1, u1.pointerCount)
        assertEquals(7, u1.pointerIds[0])
        assertEquals(0, tracker.activeCount)
    }

    @Test
    fun duplicateDownUnknownPointerAndCancelAll() {
        val tracker = PointerTracker()

        assertNull(tracker.apply('M', 0, 1f, 2f, 10L))
        assertNull(tracker.apply('U', 0, 1f, 2f, 10L))
        assertNull(tracker.cancelAll(10L))

        assertNotNull(tracker.apply('D', 1, 10f, 20f, 100L))
        val dup = tracker.apply('D', 1, 15f, 25f, 110L)
        assertNotNull(dup)
        assertEquals(PointerTracker.ACTION_MOVE, dup!!.androidAction)
        assertEquals(1, tracker.activeCount)

        val cancel = tracker.cancelAll(120L)
        assertNotNull(cancel)
        assertEquals(PointerTracker.ACTION_CANCEL, cancel!!.androidAction)
        assertTrue(cancel.isUpOrCancel)
        assertEquals(0, tracker.activeCount)
        assertNull(tracker.cancelAll(130L))
    }
}
