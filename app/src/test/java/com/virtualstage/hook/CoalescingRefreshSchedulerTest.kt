package com.virtualstage.hook

import org.junit.Assert.assertEquals
import org.junit.Test

class CoalescingRefreshSchedulerTest {

    @Test
    fun request_executesImmediatelyWhenIdleAndCoalescesBurstWithTrailingReason() {
        var nowMs = 1000L
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        val refreshed = mutableListOf<String>()
        val scheduler = CoalescingRefreshScheduler(
            minIntervalMs = 200L,
            clockMs = { nowMs },
            scheduleDelayed = { delay, r -> scheduled.add(delay to r) },
            onRefresh = { reason -> refreshed.add(reason) }
        )

        scheduler.request("first")
        assertEquals(1, scheduled.size)
        assertEquals(0L, scheduled[0].first)
        scheduled[0].second.run()
        assertEquals(listOf("first"), refreshed)

        // Burst within minIntervalMs: coalesces to a single delayed run with latest reason
        nowMs = 1050L
        scheduler.request("burst_1")
        nowMs = 1080L
        scheduler.request("burst_2")
        nowMs = 1120L
        scheduler.request("burst_final")

        assertEquals(2, scheduled.size)
        assertEquals(150L, scheduled[1].first)
        nowMs = 1200L
        scheduled[1].second.run()
        assertEquals(listOf("first", "burst_final"), refreshed)
    }

    @Test
    fun request_duringExecutionSchedulesFollowUpTrailingRun() {
        var nowMs = 1000L
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        val refreshed = mutableListOf<String>()
        lateinit var scheduler: CoalescingRefreshScheduler
        scheduler = CoalescingRefreshScheduler(
            minIntervalMs = 200L,
            clockMs = { nowMs },
            scheduleDelayed = { delay, r -> scheduled.add(delay to r) },
            onRefresh = { reason ->
                refreshed.add(reason)
                if (reason == "initial") {
                    nowMs += 10L
                    scheduler.request("while_running")
                }
            }
        )

        scheduler.request("initial")
        assertEquals(1, scheduled.size)
        scheduled[0].second.run()

        assertEquals(2, scheduled.size)
        assertEquals(190L, scheduled[1].first)
        nowMs += 190L
        scheduled[1].second.run()
        assertEquals(listOf("initial", "while_running"), refreshed)
    }
}
