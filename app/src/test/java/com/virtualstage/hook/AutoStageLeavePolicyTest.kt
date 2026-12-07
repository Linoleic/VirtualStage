package com.virtualstage.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStageLeavePolicyTest {

    @Test
    fun `shouldSchedule checks flags exemptions and return cooldown`() {
        assertTrue(
            AutoStageLeavePolicy.shouldSchedule(
                autoStageEnabled = true,
                inWhitelist = true,
                leftTaskId = 42,
                leftPkg = "com.tencent.mobileqq",
                enteredPkg = "com.miui.home",
                selfPkg = "io.github.linoleic.virtualstage",
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertFalse(
            AutoStageLeavePolicy.shouldSchedule(
                autoStageEnabled = false,
                inWhitelist = true,
                leftTaskId = 42,
                leftPkg = "com.tencent.mobileqq",
                enteredPkg = "com.miui.home",
                selfPkg = "io.github.linoleic.virtualstage",
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertFalse(
            AutoStageLeavePolicy.shouldSchedule(
                autoStageEnabled = true,
                inWhitelist = true,
                leftTaskId = 42,
                leftPkg = "com.tencent.mobileqq",
                enteredPkg = "com.android.systemui",
                selfPkg = "io.github.linoleic.virtualstage",
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertTrue(
            AutoStageLeavePolicy.shouldSchedule(
                autoStageEnabled = true,
                inWhitelist = true,
                leftTaskId = 42,
                leftPkg = "com.tencent.mobileqq",
                enteredPkg = "com.miui.home",
                selfPkg = "io.github.linoleic.virtualstage",
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 6000L
            )
        )
    }

    @Test
    fun `evaluateReadiness waits during transition or visible state then aborts on timeout`() {
        val settledHidden = LeaveTaskSnapshot(
            existsOnDisplay0 = true,
            isTopOnDisplay0 = false,
            visibleOnDisplay0 = false,
            isRunning = true
        )
        assertEquals(
            AutoStageReadiness.WAIT_TRANSITION,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = settledHidden,
                transitionActive = true,
                elapsedMs = 700L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertEquals(
            AutoStageReadiness.WAIT_TRANSITION,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = settledHidden.copy(visibleOnDisplay0 = true),
                transitionActive = false,
                elapsedMs = 900L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertEquals(
            AutoStageReadiness.ABORT,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = settledHidden.copy(visibleOnDisplay0 = true),
                transitionActive = false,
                elapsedMs = AutoStageLeavePolicy.MAX_WAIT_MS,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
    }

    @Test
    fun `evaluateReadiness stages only when settled and aborts when returned or exited`() {
        val readySnapshot = LeaveTaskSnapshot(
            existsOnDisplay0 = true,
            isTopOnDisplay0 = false,
            visibleOnDisplay0 = false,
            isRunning = true
        )
        assertEquals(
            AutoStageReadiness.STAGE_NOW,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = readySnapshot,
                transitionActive = false,
                elapsedMs = 650L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertEquals(
            AutoStageReadiness.ABORT,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = readySnapshot.copy(isTopOnDisplay0 = true),
                transitionActive = false,
                elapsedMs = 650L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertEquals(
            AutoStageReadiness.ABORT,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = readySnapshot.copy(existsOnDisplay0 = false),
                transitionActive = false,
                elapsedMs = 650L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertEquals(
            AutoStageReadiness.WAIT_TRANSITION,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = readySnapshot,
                transitionActive = false,
                elapsedMs = 650L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 5500L
            )
        )
        assertEquals(
            AutoStageReadiness.ABORT,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = readySnapshot.copy(isTopOnDisplay0 = true),
                transitionActive = false,
                elapsedMs = 650L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 5500L
            )
        )
    }

    @Test
    fun `classifyActivityState distinguishes stopping active stopped and finishing`() {
        assertEquals(
            LeaveActivityState.ACTIVE_OR_STOPPING,
            AutoStageLeavePolicy.classifyActivityState("STOPPED", inStoppingQueue = true)
        )
        assertEquals(
            LeaveActivityState.ACTIVE_OR_STOPPING,
            AutoStageLeavePolicy.classifyActivityState("PAUSED", inStoppingQueue = false)
        )
        assertEquals(
            LeaveActivityState.ACTIVE_OR_STOPPING,
            AutoStageLeavePolicy.classifyActivityState("STOPPING", inStoppingQueue = false)
        )
        assertEquals(
            LeaveActivityState.STOPPED,
            AutoStageLeavePolicy.classifyActivityState("STOPPED", inStoppingQueue = false)
        )
        assertEquals(
            LeaveActivityState.FINISHING_OR_DESTROYED,
            AutoStageLeavePolicy.classifyActivityState("FINISHING", inStoppingQueue = false)
        )
        assertEquals(
            LeaveActivityState.FINISHING_OR_DESTROYED,
            AutoStageLeavePolicy.classifyActivityState("DESTROYED", inStoppingQueue = false)
        )
        assertEquals(
            LeaveActivityState.UNKNOWN,
            AutoStageLeavePolicy.classifyActivityState(null, inStoppingQueue = false)
        )
    }

    @Test
    fun `evaluateReadiness waits while activity is active or stopping then stages on stopped`() {
        val pausedHidden = LeaveTaskSnapshot(
            existsOnDisplay0 = true,
            isTopOnDisplay0 = false,
            visibleOnDisplay0 = false,
            isRunning = true,
            topActivityState = LeaveActivityState.ACTIVE_OR_STOPPING
        )
        assertEquals(
            AutoStageReadiness.WAIT_TRANSITION,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = pausedHidden,
                transitionActive = false,
                elapsedMs = 700L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertEquals(
            AutoStageReadiness.STAGE_NOW,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = pausedHidden.copy(topActivityState = LeaveActivityState.STOPPED),
                transitionActive = false,
                elapsedMs = 950L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
        assertEquals(
            AutoStageReadiness.ABORT,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = pausedHidden.copy(topActivityState = LeaveActivityState.FINISHING_OR_DESTROYED),
                transitionActive = false,
                elapsedMs = 700L,
                nowUptimeMs = 5000L,
                returnedCooldownUntilMs = 0L
            )
        )
    }

    @Test
    fun `fast exit after return schedules cleanly and waits for settle floor`() {
        val returnAtMs = 5000L
        val cooldownUntil = returnAtMs + AutoStageLeavePolicy.RETURN_COOLDOWN_MS
        assertTrue(
            AutoStageLeavePolicy.shouldSchedule(
                autoStageEnabled = true,
                inWhitelist = true,
                leftTaskId = 42,
                leftPkg = "com.tencent.mobileqq",
                enteredPkg = "com.android.launcher",
                selfPkg = "io.github.linoleic.virtualstage",
                nowUptimeMs = returnAtMs + 200L,
                returnedCooldownUntilMs = cooldownUntil
            )
        )
        val settledHidden = LeaveTaskSnapshot(
            existsOnDisplay0 = true,
            isTopOnDisplay0 = false,
            visibleOnDisplay0 = false,
            isRunning = true,
            topActivityState = LeaveActivityState.STOPPED
        )
        assertEquals(
            AutoStageReadiness.WAIT_TRANSITION,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = settledHidden,
                transitionActive = false,
                elapsedMs = 200L,
                nowUptimeMs = returnAtMs + 200L,
                returnedCooldownUntilMs = cooldownUntil
            )
        )
        assertEquals(
            AutoStageReadiness.STAGE_NOW,
            AutoStageLeavePolicy.evaluateReadiness(
                autoStageEnabled = true,
                inWhitelist = true,
                snapshot = settledHidden,
                transitionActive = false,
                elapsedMs = 650L,
                nowUptimeMs = returnAtMs + 600L,
                returnedCooldownUntilMs = cooldownUntil
            )
        )
    }
}
