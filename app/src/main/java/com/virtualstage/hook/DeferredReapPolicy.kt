package com.virtualstage.hook

internal enum class ReapReadiness {
    REAP_NOW,
    WAIT_TRANSITION
}

internal object DeferredReapPolicy {
    const val INITIAL_DELAY_MS = 550L
    const val POLL_INTERVAL_MS = 150L
    const val MAX_WAIT_MS = 2000L

    fun evaluateReadiness(transitionActive: Boolean, elapsedMs: Long): ReapReadiness {
        if (elapsedMs >= MAX_WAIT_MS) return ReapReadiness.REAP_NOW
        if (elapsedMs < INITIAL_DELAY_MS || transitionActive) {
            return ReapReadiness.WAIT_TRANSITION
        }
        return ReapReadiness.REAP_NOW
    }
}
