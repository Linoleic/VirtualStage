package com.virtualstage.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LockScreenKeepAlivePolicyTest {

    private val phantomOnly1: (Int) -> Boolean = { it == 1 }

    @Test
    fun `returns null when no phantom groups are present`() {
        assertNull(
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 3),
                phantomOnly1
            )
        )
        assertNull(
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 1, 2 to 0),
                phantomOnly1
            )
        )
    }

    @Test
    fun `excludes awake phantom group so main group dozing or asleep wins`() {
        assertEquals(
            3,
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 3, 1 to 1),
                phantomOnly1
            )
        )
        assertEquals(
            0,
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 0, 1 to 1),
                phantomOnly1
            )
        )
        assertEquals(
            2,
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 2, 1 to 1),
                phantomOnly1
            )
        )
    }

    @Test
    fun `preserves awake when main or non-phantom external group is awake`() {
        assertEquals(
            1,
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 1, 1 to 1),
                phantomOnly1
            )
        )
        assertEquals(
            1,
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 0, 2 to 1, 1 to 1),
                phantomOnly1
            )
        )
    }

    @Test
    fun `preserves oem extended states and falls back cleanly when only phantom exists`() {
        assertEquals(
            4,
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(0 to 4, 1 to 1),
                phantomOnly1
            )
        )
        assertNull(
            LockScreenKeepAliveHooks.computeGlobalWakefulnessIgnoringPhantom(
                listOf(1 to 1),
                phantomOnly1
            )
        )
    }
}
