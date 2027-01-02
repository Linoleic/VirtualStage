package com.virtualstage.daemon

import com.virtualstage.model.AppAdbPortRule
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.BackendMode
import com.virtualstage.model.StageConfig
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigRepositoryTest {

    @Test
    fun resolveEffectiveConfigPrefersLocalWhenPendingGlobalSync() {
        val staleGlobal = StageConfig(virtualWidth = 720, muteStagedApps = false).toJson()
        val newerLocal = StageConfig(virtualWidth = 1080, muteStagedApps = true).toJson()

        val whenPending = ConfigRepository.resolveEffectiveConfig(
            globalJson = staleGlobal,
            localJson = newerLocal,
            backendModePref = BackendMode.SHIZUKU.name,
            pendingGlobalSync = true
        )
        assertEquals(1080, whenPending.virtualWidth)
        assertTrue(whenPending.muteStagedApps)
        assertEquals(BackendMode.SHIZUKU, whenPending.backendMode)

        val whenSynced = ConfigRepository.resolveEffectiveConfig(
            globalJson = staleGlobal,
            localJson = newerLocal,
            backendModePref = BackendMode.ROOT_LSPOSED.name,
            pendingGlobalSync = false
        )
        assertEquals(720, whenSynced.virtualWidth)
        assertEquals(BackendMode.ROOT_LSPOSED, whenSynced.backendMode)
    }

    @Test
    fun conflatedConfigWriterSerializesAndCoalescesBurstsWithoutStaleOverwrite() = runTest {
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val executed = Collections.synchronizedList(mutableListOf<Int>())

        val writer = ConflatedConfigWriter<Int, Int> { value ->
            executed.add(value)
            if (value == 1) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
            value
        }

        val d1 = async { writer.submit(1) }
        firstStarted.await()

        val d2 = async { writer.submit(2) }
        val d3 = async { writer.submit(3) }
        val d4 = async { writer.submit(4) }
        val d5 = async { writer.submit(5) }
        testScheduler.runCurrent()

        releaseFirst.complete(Unit)

        assertEquals(ConflatedWriteOutcome.Superseded, d1.await())
        assertEquals(ConflatedWriteOutcome.Superseded, d2.await())
        assertEquals(ConflatedWriteOutcome.Superseded, d3.await())
        assertEquals(ConflatedWriteOutcome.Superseded, d4.await())
        assertEquals(ConflatedWriteOutcome.Applied(5), d5.await())
        assertEquals(listOf(1, 5), executed)
    }

    @Test
    fun resolveEffectiveAutomationConfigPrefersLocalWhenPendingGlobalSync() {
        val staleGlobal = AppAutomationConfig(
            batchStagePackages = listOf("com.example.old")
        ).toJson()
        val newerLocal = AppAutomationConfig(
            adbPortRules = mapOf("com.example.new" to AppAdbPortRule(true, 5557)),
            batchStagePackages = listOf("com.example.new")
        ).toJson()

        val whenPending = ConfigRepository.resolveEffectiveAutomationConfig(
            globalJson = staleGlobal,
            localJson = newerLocal,
            pendingGlobalSync = true
        )
        assertEquals(listOf("com.example.new"), whenPending.batchStagePackages)
        assertEquals(AppAdbPortRule(true, 5557), whenPending.getAdbPortRule("com.example.new"))

        val whenSynced = ConfigRepository.resolveEffectiveAutomationConfig(
            globalJson = staleGlobal,
            localJson = newerLocal,
            pendingGlobalSync = false
        )
        assertEquals(listOf("com.example.old"), whenSynced.batchStagePackages)
    }
}
