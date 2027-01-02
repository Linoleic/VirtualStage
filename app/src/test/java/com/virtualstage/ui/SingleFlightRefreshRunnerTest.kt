package com.virtualstage.ui

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SingleFlightRefreshRunnerTest {

    @Test
    fun concurrentRefreshesSerializeAndCoalesceIntoSingleTrailingPass() = runTest {
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val totalRuns = AtomicInteger(0)
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()

        val runner = SingleFlightRefreshRunner {
            val active = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { maxOf(it, active) }
            val runId = totalRuns.incrementAndGet()
            try {
                if (runId == 1) {
                    firstStarted.complete(Unit)
                    releaseFirst.await()
                }
            } finally {
                inFlight.decrementAndGet()
            }
        }

        val c1 = async { runner.refresh() }
        firstStarted.await()

        val c2 = async { runner.refresh() }
        val c3 = async { runner.refresh() }
        val c4 = async { runner.refresh() }
        testScheduler.runCurrent()

        releaseFirst.complete(Unit)
        c1.await()
        c2.await()
        c3.await()
        c4.await()

        assertEquals(1, maxInFlight.get())
        assertEquals(2, totalRuns.get())
    }

    @Test
    fun recoversCleanlyAfterFailure() = runTest {
        val runs = AtomicInteger(0)
        val runner = SingleFlightRefreshRunner {
            if (runs.incrementAndGet() == 1) {
                throw IllegalStateException("transient error")
            }
        }

        var failed = false
        try {
            runner.refresh()
        } catch (_: IllegalStateException) {
            failed = true
        }
        assertTrue(failed)

        runner.refresh()
        assertEquals(2, runs.get())
    }
}
