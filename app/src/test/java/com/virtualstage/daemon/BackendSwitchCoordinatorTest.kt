package com.virtualstage.daemon

import com.virtualstage.model.BackendMode
import com.virtualstage.model.DaemonStatus
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageResult
import com.virtualstage.model.UnstageOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendSwitchCoordinatorTest {

    private class FakeSwitchOps(
        var unstageResult: StageResult<UnstageOutcome> = StageResult.Success(
            UnstageOutcome(DaemonStatus(connected = true), unstagedAll = true)
        ),
        var idleSequence: ArrayDeque<OldBackendCheck> = ArrayDeque(listOf(OldBackendCheck.IDLE_RUNNING)),
        var stopResult: Boolean = true,
        var persistStatus: ConfigSaveStatus = ConfigSaveStatus.SYNCED,
        var startReady: Boolean = true
    ) : BackendSwitchOps {
        var unstageCalls = 0
        var stopCalls = 0
        var persistedConfigs = mutableListOf<StageConfig>()
        var startCalls = 0
        var delays = mutableListOf<Long>()

        override suspend fun unstageAllOnCurrentBackend(): StageResult<UnstageOutcome> {
            unstageCalls++
            return unstageResult
        }

        override suspend fun queryOldBackendIdle(targetMode: BackendMode, rootAvailable: Boolean): OldBackendCheck {
            return if (idleSequence.size > 1) idleSequence.removeFirst() else idleSequence.first()
        }

        override suspend fun stopUnusedOldBackend(targetMode: BackendMode, rootAvailable: Boolean): Boolean {
            stopCalls++
            return stopResult
        }

        override suspend fun persistConfig(config: StageConfig): ConfigSaveStatus {
            persistedConfigs.add(config)
            return persistStatus
        }

        override suspend fun startAndVerifyTargetBackend(targetMode: BackendMode): Boolean {
            startCalls++
            return startReady
        }

        override suspend fun delayMs(ms: Long) {
            delays.add(ms)
        }
    }

    @Test
    fun cleanIdleSwitchStopsOldPersistsAndStartsTarget() = runTest {
        val ops = FakeSwitchOps()
        val coordinator = BackendSwitchCoordinator(ops)

        val outcome = coordinator.executeSwitch(
            previousConfig = StageConfig(backendMode = BackendMode.ROOT_LSPOSED),
            targetMode = BackendMode.SHIZUKU,
            unstageFirst = false,
            rootAvailable = true
        )

        assertEquals(BackendSwitchOutcome.SwitchedAndReady(BackendMode.SHIZUKU, ConfigSaveStatus.SYNCED), outcome)
        assertEquals(0, ops.unstageCalls)
        assertEquals(1, ops.stopCalls)
        assertEquals(1, ops.startCalls)
        assertEquals(BackendMode.SHIZUKU, ops.persistedConfigs.single().backendMode)
    }

    @Test
    fun stagedSwitchPollsUntilDrainedBeforeStoppingOldBackend() = runTest {
        val ops = FakeSwitchOps(
            unstageResult = StageResult.Success(
                UnstageOutcome(DaemonStatus(connected = true), unstagedAll = false, failedTaskIds = listOf(9))
            ),
            idleSequence = ArrayDeque(
                listOf(
                    OldBackendCheck.BUSY_WITH_TASKS,
                    OldBackendCheck.BUSY_WITH_TASKS,
                    OldBackendCheck.IDLE_RUNNING
                )
            )
        )
        val coordinator = BackendSwitchCoordinator(ops, maxDrainPolls = 5, drainPollIntervalMs = 100L)

        val outcome = coordinator.executeSwitch(
            previousConfig = StageConfig(backendMode = BackendMode.ROOT_LSPOSED),
            targetMode = BackendMode.SHIZUKU,
            unstageFirst = true,
            rootAvailable = true
        )

        assertTrue(outcome is BackendSwitchOutcome.SwitchedAndReady)
        assertEquals(1, ops.unstageCalls)
        assertEquals(listOf(100L, 100L), ops.delays)
        assertEquals(1, ops.stopCalls)
    }

    @Test
    fun unstageFailureOrStuckTasksRollsBackWithoutStoppingOldBackend() = runTest {
        val cmdFailOps = FakeSwitchOps(unstageResult = StageResult.Disconnected)
        val res1 = BackendSwitchCoordinator(cmdFailOps).executeSwitch(
            previousConfig = StageConfig(backendMode = BackendMode.ROOT_LSPOSED),
            targetMode = BackendMode.SHIZUKU,
            unstageFirst = true,
            rootAvailable = true
        )
        assertEquals(BackendSwitchOutcome.RolledBack(BackendMode.ROOT_LSPOSED, "unstage_command_failed"), res1)
        assertEquals(0, cmdFailOps.stopCalls)
        assertTrue(cmdFailOps.persistedConfigs.isEmpty())

        val stuckOps = FakeSwitchOps(
            unstageResult = StageResult.Success(
                UnstageOutcome(DaemonStatus(connected = true), unstagedAll = false, failedTaskIds = listOf(42))
            ),
            idleSequence = ArrayDeque(listOf(OldBackendCheck.BUSY_WITH_TASKS))
        )
        val res2 = BackendSwitchCoordinator(stuckOps, maxDrainPolls = 3, drainPollIntervalMs = 50L).executeSwitch(
            previousConfig = StageConfig(backendMode = BackendMode.ROOT_LSPOSED),
            targetMode = BackendMode.SHIZUKU,
            unstageFirst = true,
            rootAvailable = true
        )
        assertEquals(BackendSwitchOutcome.RolledBack(BackendMode.ROOT_LSPOSED, "tasks_remained_staged"), res2)
        assertEquals(0, stuckOps.stopCalls)
        assertTrue(stuckOps.persistedConfigs.isEmpty())
    }

    @Test
    fun unknownAliveOldBackendRollsBackInsteadOfDestroyingIt() = runTest {
        val ops = FakeSwitchOps(
            idleSequence = ArrayDeque(listOf(OldBackendCheck.UNKNOWN_ALIVE_ERROR))
        )
        val res = BackendSwitchCoordinator(ops).executeSwitch(
            previousConfig = StageConfig(backendMode = BackendMode.SHIZUKU),
            targetMode = BackendMode.ROOT_LSPOSED,
            unstageFirst = false,
            rootAvailable = true
        )
        assertEquals(BackendSwitchOutcome.RolledBack(BackendMode.SHIZUKU, "old_backend_not_idle"), res)
        assertEquals(0, ops.stopCalls)
        assertTrue(ops.persistedConfigs.isEmpty())
    }

    @Test
    fun targetNotReadyKeepsTargetModeCommittedAsPendingSetup() = runTest {
        val ops = FakeSwitchOps(
            startReady = false,
            persistStatus = ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC
        )
        val res = BackendSwitchCoordinator(ops).executeSwitch(
            previousConfig = StageConfig(backendMode = BackendMode.ROOT_LSPOSED),
            targetMode = BackendMode.SHIZUKU,
            unstageFirst = false,
            rootAvailable = true
        )
        assertEquals(
            BackendSwitchOutcome.SwitchedPendingTargetSetup(
                BackendMode.SHIZUKU,
                ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC,
                "target_not_ready"
            ),
            res
        )
        assertFalse(ops.persistedConfigs.isEmpty())
        assertEquals(BackendMode.SHIZUKU, ops.persistedConfigs.single().backendMode)
    }
}
