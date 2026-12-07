package com.virtualstage.hook

internal enum class AutoStageReadiness {
    STAGE_NOW,
    WAIT_TRANSITION,
    ABORT
}

internal enum class LeaveActivityState {
    UNKNOWN,
    ACTIVE_OR_STOPPING,
    STOPPED,
    FINISHING_OR_DESTROYED
}

internal data class LeaveTaskSnapshot(
    val existsOnDisplay0: Boolean,
    val isTopOnDisplay0: Boolean,
    val visibleOnDisplay0: Boolean,
    val isRunning: Boolean,
    val topActivityState: LeaveActivityState = LeaveActivityState.UNKNOWN
)

internal object AutoStageLeavePolicy {
    const val INITIAL_SETTLE_DELAY_MS = 650L
    const val POLL_INTERVAL_MS = 150L
    const val MAX_WAIT_MS = 3500L
    const val RETURN_COOLDOWN_MS = 450L

    fun classifyActivityState(stateName: String?, inStoppingQueue: Boolean): LeaveActivityState {
        if (inStoppingQueue) return LeaveActivityState.ACTIVE_OR_STOPPING
        return when (stateName?.uppercase()) {
            "RESUMED", "PAUSING", "PAUSED", "STOPPING", "INITIALIZING", "STARTED" ->
                LeaveActivityState.ACTIVE_OR_STOPPING
            "STOPPED" -> LeaveActivityState.STOPPED
            "FINISHING", "DESTROYING", "DESTROYED" -> LeaveActivityState.FINISHING_OR_DESTROYED
            else -> LeaveActivityState.UNKNOWN
        }
    }

    fun shouldSchedule(
        autoStageEnabled: Boolean,
        inWhitelist: Boolean,
        leftTaskId: Int,
        leftPkg: String,
        enteredPkg: String,
        selfPkg: String,
        @Suppress("UNUSED_PARAMETER") nowUptimeMs: Long,
        @Suppress("UNUSED_PARAMETER") returnedCooldownUntilMs: Long
    ): Boolean {
        if (!autoStageEnabled || !inWhitelist) return false
        if (leftTaskId <= 0 || leftPkg.isEmpty()) return false
        if (enteredPkg == selfPkg || enteredPkg == "com.android.systemui") return false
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
        if (!snapshot.existsOnDisplay0 || snapshot.isTopOnDisplay0 || !snapshot.isRunning) {
            return AutoStageReadiness.ABORT
        }
        if (snapshot.topActivityState == LeaveActivityState.FINISHING_OR_DESTROYED) {
            return AutoStageReadiness.ABORT
        }
        if (snapshot.visibleOnDisplay0 ||
            transitionActive ||
            snapshot.topActivityState == LeaveActivityState.ACTIVE_OR_STOPPING ||
            nowUptimeMs < returnedCooldownUntilMs
        ) {
            return if (elapsedMs < MAX_WAIT_MS) {
                AutoStageReadiness.WAIT_TRANSITION
            } else {
                AutoStageReadiness.ABORT
            }
        }
        return AutoStageReadiness.STAGE_NOW
    }
}
