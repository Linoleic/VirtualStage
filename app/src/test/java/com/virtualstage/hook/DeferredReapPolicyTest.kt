package com.virtualstage.hook

import org.junit.Assert.assertEquals
import org.junit.Test

class DeferredReapPolicyTest {

    @Test
    fun beforeInitialDelay_alwaysWaitsEvenIfTransitionInactive() {
        assertEquals(
            ReapReadiness.WAIT_TRANSITION,
            DeferredReapPolicy.evaluateReadiness(transitionActive = false, elapsedMs = 0L)
        )
        assertEquals(
            ReapReadiness.WAIT_TRANSITION,
            DeferredReapPolicy.evaluateReadiness(
                transitionActive = true,
                elapsedMs = DeferredReapPolicy.INITIAL_DELAY_MS - 1L
            )
        )
        assertEquals(
            ReapReadiness.WAIT_TRANSITION,
            DeferredReapPolicy.evaluateReadiness(
                transitionActive = false,
                elapsedMs = DeferredReapPolicy.INITIAL_DELAY_MS - 1L
            )
        )
    }

    @Test
    fun afterInitialDelayAndTransitionInactive_reapsNow() {
        assertEquals(
            ReapReadiness.REAP_NOW,
            DeferredReapPolicy.evaluateReadiness(
                transitionActive = false,
                elapsedMs = DeferredReapPolicy.INITIAL_DELAY_MS
            )
        )
    }

    @Test
    fun whileTransitionActive_waitsUntilMaxWaitThenForcesReap() {
        assertEquals(
            ReapReadiness.WAIT_TRANSITION,
            DeferredReapPolicy.evaluateReadiness(
                transitionActive = true,
                elapsedMs = DeferredReapPolicy.INITIAL_DELAY_MS
            )
        )
        assertEquals(
            ReapReadiness.WAIT_TRANSITION,
            DeferredReapPolicy.evaluateReadiness(
                transitionActive = true,
                elapsedMs = DeferredReapPolicy.MAX_WAIT_MS - 1L
            )
        )
        assertEquals(
            ReapReadiness.REAP_NOW,
            DeferredReapPolicy.evaluateReadiness(
                transitionActive = true,
                elapsedMs = DeferredReapPolicy.MAX_WAIT_MS
            )
        )
    }
}
