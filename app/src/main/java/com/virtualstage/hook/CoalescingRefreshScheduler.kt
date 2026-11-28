package com.virtualstage.hook

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coalesces rapid refresh requests into an immediate leading call (when idle)
 * plus a trailing-edge follow-up call so burst events never drop the latest state.
 */
internal class CoalescingRefreshScheduler(
    private val minIntervalMs: Long = 200L,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val scheduleDelayed: (Long, Runnable) -> Unit,
    private val onRefresh: (String) -> Unit
) {
    private val scheduled = AtomicBoolean(false)
    @Volatile private var pendingReason: String = ""
    @Volatile private var lastRunMs: Long = 0L

    fun request(reason: String) {
        pendingReason = reason
        if (scheduled.compareAndSet(false, true)) {
            val elapsed = clockMs() - lastRunMs
            val delayMs = if (lastRunMs == 0L || elapsed >= minIntervalMs) 0L else (minIntervalMs - elapsed)
            scheduleDelayed(
                delayMs,
                Runnable {
                    scheduled.set(false)
                    lastRunMs = clockMs()
                    onRefresh(pendingReason)
                }
            )
        }
    }
}
