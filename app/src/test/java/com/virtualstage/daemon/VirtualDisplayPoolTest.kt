package com.virtualstage.daemon

import android.hardware.display.DisplayManager
import com.virtualstage.model.StageConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualDisplayPoolTest {

    @Test
    fun buildVirtualDisplayFlags_scalesByApiLevel() {
        val base = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            (1 shl 6) or
            (1 shl 7) or
            (1 shl 10)
        val api31 = base or (1 shl 11) or (1 shl 12)
        val api33 = api31 or (1 shl 14) or (1 shl 16)

        assertEquals(base, VirtualDisplayPool.buildVirtualDisplayFlags(30))
        assertEquals(api31, VirtualDisplayPool.buildVirtualDisplayFlags(31))
        assertEquals(api31, VirtualDisplayPool.buildVirtualDisplayFlags(32))
        assertEquals(api33, VirtualDisplayPool.buildVirtualDisplayFlags(33))
        assertEquals(api33, VirtualDisplayPool.buildVirtualDisplayFlags(34))
        assertNotEquals(base, api31)
        assertNotEquals(api31, api33)
    }

    @Test
    fun resolveSlotDimensions_matchesTaskOrientationOrPreservesDefault() {
        assertArrayEquals(intArrayOf(720, 1280), VirtualDisplayPool.resolveSlotDimensions(720, 1280, null))
        assertArrayEquals(intArrayOf(1280, 720), VirtualDisplayPool.resolveSlotDimensions(720, 1280, true))
        assertArrayEquals(intArrayOf(720, 1280), VirtualDisplayPool.resolveSlotDimensions(720, 1280, false))

        assertArrayEquals(intArrayOf(1920, 1200), VirtualDisplayPool.resolveSlotDimensions(1920, 1200, null))
        assertArrayEquals(intArrayOf(1920, 1200), VirtualDisplayPool.resolveSlotDimensions(1920, 1200, true))
        assertArrayEquals(intArrayOf(1200, 1920), VirtualDisplayPool.resolveSlotDimensions(1920, 1200, false))
    }

    @Test
    fun resolveSlotSpec_usesMainDisplayWhenMatchedAndRespectsOrientation() {
        val nativeCfg = StageConfig(matchMainDisplay = true, virtualWidth = 720, virtualHeight = 1280, virtualDpi = 320)
        val mainSpec = intArrayOf(3048, 2032, 400)

        assertArrayEquals(intArrayOf(3048, 2032, 400), VirtualDisplayPool.resolveSlotSpec(nativeCfg, mainSpec, true))
        assertArrayEquals(intArrayOf(2032, 3048, 400), VirtualDisplayPool.resolveSlotSpec(nativeCfg, mainSpec, false))
        assertArrayEquals(intArrayOf(3048, 2032, 400), VirtualDisplayPool.resolveSlotSpec(nativeCfg, mainSpec, null))
        assertArrayEquals(intArrayOf(1280, 720, 320), VirtualDisplayPool.resolveSlotSpec(nativeCfg, null, true))

        val customCfg = StageConfig(matchMainDisplay = false, virtualWidth = 1017, virtualHeight = 1525, virtualDpi = 200)
        assertArrayEquals(intArrayOf(1524, 1016, 200), VirtualDisplayPool.resolveSlotSpec(customCfg, mainSpec, true))
        assertArrayEquals(intArrayOf(1016, 1524, 200), VirtualDisplayPool.resolveSlotSpec(customCfg, mainSpec, false))
    }

    @Test
    fun shouldReapEmptySlot_enforcesGraceWindowAndAllowsExplicitBypass() {
        val now = 10_000L
        assertFalse(VirtualDisplayPool.shouldReapEmptySlot(now, now + 500L, now - 2_000L))
        assertFalse(VirtualDisplayPool.shouldReapEmptySlot(now, 0L, 0L))
        assertFalse(
            VirtualDisplayPool.shouldReapEmptySlot(
                now,
                0L,
                now - (VirtualDisplayPool.EMPTY_REAP_GRACE_MS - 1L)
            )
        )
        assertTrue(
            VirtualDisplayPool.shouldReapEmptySlot(
                now,
                0L,
                now - VirtualDisplayPool.EMPTY_REAP_GRACE_MS
            )
        )
        assertTrue(VirtualDisplayPool.shouldReapEmptySlot(now, 0L, 1L))
    }

    @Test
    fun isTaskListEmptyOrDead_preservesBackgroundedRunningTasks() {
        fun task(visible: Boolean, isRunning: Boolean) = StageDaemon.TaskSummary(
            1, "com.example.app", "Main", 2, 0, visible, isRunning, false, false
        )

        assertTrue(VirtualDisplayPool.isTaskListEmptyOrDead(null))
        assertTrue(VirtualDisplayPool.isTaskListEmptyOrDead(emptyList()))
        assertTrue(VirtualDisplayPool.isTaskListEmptyOrDead(listOf(task(visible = false, isRunning = false))))
        assertFalse(VirtualDisplayPool.isTaskListEmptyOrDead(listOf(task(visible = false, isRunning = true))))
        assertFalse(VirtualDisplayPool.isTaskListEmptyOrDead(listOf(task(visible = true, isRunning = false))))
        assertFalse(
            VirtualDisplayPool.isTaskListEmptyOrDead(
                listOf(task(visible = false, isRunning = false), task(visible = false, isRunning = true))
            )
        )
    }

    @Test
    fun shouldReapSlotForTasks_usesLongerGraceForDeadTasks() {
        val now = 20_000L
        assertFalse(
            VirtualDisplayPool.shouldReapSlotForTasks(
                now,
                0L,
                now - VirtualDisplayPool.EMPTY_REAP_GRACE_MS,
                true
            )
        )
        assertFalse(
            VirtualDisplayPool.shouldReapSlotForTasks(
                now,
                0L,
                now - (VirtualDisplayPool.DEAD_TASK_REAP_GRACE_MS - 1L),
                true
            )
        )
        assertTrue(
            VirtualDisplayPool.shouldReapSlotForTasks(
                now,
                0L,
                now - VirtualDisplayPool.DEAD_TASK_REAP_GRACE_MS,
                true
            )
        )
        assertTrue(
            VirtualDisplayPool.shouldReapSlotForTasks(
                now,
                0L,
                now - VirtualDisplayPool.EMPTY_REAP_GRACE_MS,
                false
            )
        )
    }
}
