package com.virtualstage.hook

internal enum class AutoStageReadiness {
    STAGE_NOW,
    WAIT_TRANSITION,
    ABORT
}

internal data class LeaveTaskSnapshot(
    val existsOnDisplay0: Boolean,
    val isTopOnDisplay0: Boolean,
    val visibleOnDisplay0: Boolean,
    val isRunning: Boolean
)

internal object AutoStageLeavePolicy {
    const val INITIAL_SETTLE_DELAY_MS = 650L
    const val POLL_INTERVAL_MS = 150L
    const val MAX_WAIT_MS = 2800L
    const val RETURN_COOLDOWN_MS = 2500L

    fun shouldSchedule(
        autoStageEnabled: Boolean,
        inWhitelist: Boolean,
        leftTaskId: Int,
        leftPkg: String,
        enteredPkg: String,
        selfPkg: String,
        nowUptimeMs: Long,
        returnedCooldownUntilMs: Long
    ): Boolean {
        if (!autoStageEnabled || !inWhitelist) return false
        if (leftTaskId <= 0 || leftPkg.isEmpty()) return false
        if (enteredPkg == selfPkg || enteredPkg == "com.android.systemui") return false
        if (nowUptimeMs < returnedCooldownUntilMs) return false
        return true
    }

    fun evaluateReadiness(
        autoStageEnabled: Boolean,
        inWhitelist: Boolean,
        snapshot: LeaveTaskSnapshot,
        transitionActive: Boolean,
        elapsedMs: Long,
        nowUptimeMs: Long,
        returnedCooldownUntilMs: Long
    ): AutoStageReadiness {
        if (!autoStageEnabled || !inWhitelist) return AutoStageReadiness.ABORT
        if (nowUptimeMs < returnedCooldownUntilMs) return AutoStageReadiness.ABORT
        if (!snapshot.existsOnDisplay0 || snapshot.isTopOnDisplay0 || !snapshot.isRunning) {
            return AutoStageReadiness.ABORT
        }
        if (snapshot.visibleOnDisplay0 || transitionActive) {
            return if (elapsedMs < MAX_WAIT_MS) {
                AutoStageReadiness.WAIT_TRANSITION
            } else {
                AutoStageReadiness.ABORT
            }
        }
        return AutoStageReadiness.STAGE_NOW
    }
}
