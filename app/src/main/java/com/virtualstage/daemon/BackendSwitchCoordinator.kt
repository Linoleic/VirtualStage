package com.virtualstage.daemon

import com.virtualstage.model.BackendMode
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageResult
import com.virtualstage.model.UnstageOutcome

enum class BackendSwitchPhase {
    PREPARING,
    RETURNING_TASKS,
    STOPPING_OLD_BACKEND,
    COMMITTING_CONFIG,
    STARTING_TARGET,
    VERIFYING_TARGET,
    ROLLING_BACK
}

enum class OldBackendCheck {
    ALREADY_STOPPED,
    IDLE_RUNNING,
    BUSY_WITH_TASKS,
    UNKNOWN_ALIVE_ERROR
}

sealed interface BackendSwitchOutcome {
    data class SwitchedAndReady(
        val finalMode: BackendMode,
        val saveStatus: ConfigSaveStatus
    ) : BackendSwitchOutcome

    data class SwitchedPendingTargetSetup(
        val finalMode: BackendMode,
        val saveStatus: ConfigSaveStatus,
        val reason: String
    ) : BackendSwitchOutcome

    data class RolledBack(
        val restoredMode: BackendMode,
        val reason: String
    ) : BackendSwitchOutcome
}

internal interface BackendSwitchOps {
    suspend fun unstageAllOnCurrentBackend(): StageResult<UnstageOutcome>
    suspend fun queryOldBackendIdle(targetMode: BackendMode, rootAvailable: Boolean): OldBackendCheck
    suspend fun stopUnusedOldBackend(targetMode: BackendMode, rootAvailable: Boolean): Boolean
    suspend fun persistConfig(config: StageConfig): ConfigSaveStatus
    suspend fun startAndVerifyTargetBackend(targetMode: BackendMode): Boolean
    suspend fun delayMs(ms: Long)
}

/**
 * Transactional coordinator for switching between Root, Shizuku, and Auto backends.
 * - Rolls back when returning staged tasks fails or the old backend cannot be verified idle.
 * - Commits the new mode once the old backend is safely idle/stopped; if the target backend
 *   merely needs user authorization/startup, keeps the new mode selected and reports pending setup.
 */
internal class BackendSwitchCoordinator(
    private val ops: BackendSwitchOps,
    private val maxDrainPolls: Int = DEFAULT_MAX_DRAIN_POLLS,
    private val drainPollIntervalMs: Long = DEFAULT_DRAIN_POLL_INTERVAL_MS
) {
    suspend fun executeSwitch(
        previousConfig: StageConfig,
        targetMode: BackendMode,
        unstageFirst: Boolean,
        rootAvailable: Boolean
    ): BackendSwitchOutcome {
        if (previousConfig.backendMode == targetMode) {
            return BackendSwitchOutcome.SwitchedAndReady(targetMode, ConfigSaveStatus.SYNCED)
        }

        if (unstageFirst) {
            val unstageRes = ops.unstageAllOnCurrentBackend()
            if (unstageRes !is StageResult.Success) {
                return BackendSwitchOutcome.RolledBack(previousConfig.backendMode, "unstage_command_failed")
            }
            val alreadyDrained = unstageRes.value.unstagedAll && unstageRes.value.status.stagedTasks.isEmpty()
            if (!alreadyDrained) {
                var drained = false
                for (attempt in 0 until maxDrainPolls) {
                    val check = ops.queryOldBackendIdle(targetMode, rootAvailable)
                    if (check == OldBackendCheck.ALREADY_STOPPED || check == OldBackendCheck.IDLE_RUNNING) {
                        drained = true
                        break
                    }
                    if (attempt < maxDrainPolls - 1) {
                        ops.delayMs(drainPollIntervalMs)
                    }
                }
                if (!drained) {
                    return BackendSwitchOutcome.RolledBack(previousConfig.backendMode, "tasks_remained_staged")
                }
            }
        }

        val idleCheck = ops.queryOldBackendIdle(targetMode, rootAvailable)
        if (idleCheck == OldBackendCheck.BUSY_WITH_TASKS || idleCheck == OldBackendCheck.UNKNOWN_ALIVE_ERROR) {
            return BackendSwitchOutcome.RolledBack(previousConfig.backendMode, "old_backend_not_idle")
        }
        if (idleCheck == OldBackendCheck.IDLE_RUNNING) {
            val stopped = ops.stopUnusedOldBackend(targetMode, rootAvailable)
            if (!stopped) {
                return BackendSwitchOutcome.RolledBack(previousConfig.backendMode, "old_backend_stop_failed")
            }
        }

        val nextConfig = previousConfig.copy(backendMode = targetMode)
        val saveStatus = ops.persistConfig(nextConfig)
        val targetReady = ops.startAndVerifyTargetBackend(targetMode)
        return if (targetReady) {
            BackendSwitchOutcome.SwitchedAndReady(targetMode, saveStatus)
        } else {
            BackendSwitchOutcome.SwitchedPendingTargetSetup(targetMode, saveStatus, "target_not_ready")
        }
    }

    companion object {
        const val DEFAULT_MAX_DRAIN_POLLS = 10
        const val DEFAULT_DRAIN_POLL_INTERVAL_MS = 150L
    }
}
