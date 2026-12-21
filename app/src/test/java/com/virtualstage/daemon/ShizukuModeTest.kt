package com.virtualstage.daemon

import com.virtualstage.model.BackendMode
import com.virtualstage.model.RuntimeCapabilities
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.ui.ModuleIndicator
import com.virtualstage.ui.resolveModuleIndicator
import com.virtualstage.ui.shouldShowBuildMismatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuModeTest {

    @Test
    fun backendModeRoundTripsInStageConfigJson() {
        val defaultCfg = StageConfig.fromJson(null)
        assertEquals(BackendMode.AUTO, defaultCfg.backendMode)

        val shizukuCfg = StageConfig(backendMode = BackendMode.SHIZUKU)
        val decoded = StageConfig.fromJson(shizukuCfg.toJson())
        assertEquals(BackendMode.SHIZUKU, decoded.backendMode)

        assertEquals(BackendMode.ROOT_LSPOSED, BackendMode.fromRaw("root_lsposed"))
        assertEquals(BackendMode.AUTO, BackendMode.fromRaw("invalid"))
    }

    @Test
    fun runtimeCapabilitiesMatchMode() {
        val full = RuntimeCapabilities.forMode(RuntimeMode.ROOT_LSPOSED)
        assertTrue(full.blackout)
        assertTrue(full.silentBgReturn)
        assertTrue(full.relaunchGuard)
        assertTrue(full.keepAliveHooks)
        assertTrue(full.audioFocusBlock)
        assertTrue(full.virtualAdbBridge)

        val shizuku = RuntimeCapabilities.forMode(RuntimeMode.SHIZUKU)
        assertFalse(shizuku.blackout)
        assertFalse(shizuku.silentBgReturn)
        assertFalse(shizuku.relaunchGuard)
        assertFalse(shizuku.keepAliveHooks)
        assertFalse(shizuku.audioFocusBlock)
        assertTrue(shizuku.virtualAdbBridge)
    }

    @Test
    fun virtualDisplayFlagCandidatesFallbackMonotonically() {
        val api34 = VirtualDisplayPool.buildVirtualDisplayFlagCandidates(34)
        assertTrue(api34.size >= 4)
        assertEquals(VirtualDisplayPool.buildVirtualDisplayFlags(34), api34[0])
        // Highest candidate includes TRUSTED (1<<10), OWN_DISPLAY_GROUP (1<<11), ALWAYS_UNLOCKED (1<<12)
        assertTrue((api34[0] and (1 shl 10)) != 0)
        assertTrue((api34[0] and (1 shl 11)) != 0)
        assertTrue((api34[0] and (1 shl 12)) != 0)
        // Lowest fallback drops TRUSTED and focus flags
        assertEquals(0, api34.last() and (1 shl 10))
        assertEquals(0, api34.last() and (1 shl 11))
    }

    @Test
    fun moduleIndicatorHandlesShizukuLiteMode() {
        assertEquals(
            ModuleIndicator.READY,
            resolveModuleIndicator(
                lsposedActive = false,
                rootAvailable = false,
                beacon = null,
                daemonConnected = true,
                activeRuntimeMode = RuntimeMode.SHIZUKU
            )
        )
        assertEquals(
            ModuleIndicator.DAEMON_OFFLINE,
            resolveModuleIndicator(
                lsposedActive = false,
                rootAvailable = false,
                beacon = null,
                daemonConnected = false,
                activeRuntimeMode = RuntimeMode.SHIZUKU
            )
        )
        assertEquals(
            ModuleIndicator.ERROR,
            resolveModuleIndicator(
                lsposedActive = false,
                rootAvailable = false,
                beacon = null,
                daemonConnected = false,
                activeRuntimeMode = RuntimeMode.NONE
            )
        )
    }

    @Test
    fun buildMismatchVisibilityFollowsLsposedAndRootRules() {
        val mismatched = StageBeacon(buildId = "old-build", hookHash = "000000000000")
        assertFalse(
            shouldShowBuildMismatch(
                lsposedActive = false,
                rootAvailable = false,
                activeRuntimeMode = RuntimeMode.NONE,
                beacon = mismatched,
                expectedBuildId = "new-build",
                expectedHookHash = "111111111111"
            )
        )
        assertFalse(
            shouldShowBuildMismatch(
                lsposedActive = true,
                rootAvailable = true,
                activeRuntimeMode = RuntimeMode.SHIZUKU,
                beacon = mismatched,
                expectedBuildId = "new-build",
                expectedHookHash = "111111111111"
            )
        )
        assertTrue(
            shouldShowBuildMismatch(
                lsposedActive = false,
                rootAvailable = true,
                activeRuntimeMode = RuntimeMode.ROOT_ONLY,
                beacon = mismatched,
                expectedBuildId = "new-build",
                expectedHookHash = "111111111111"
            )
        )
        assertTrue(
            shouldShowBuildMismatch(
                lsposedActive = true,
                rootAvailable = true,
                activeRuntimeMode = RuntimeMode.ROOT_LSPOSED,
                beacon = mismatched,
                expectedBuildId = "new-build",
                expectedHookHash = "111111111111"
            )
        )
        assertFalse(
            shouldShowBuildMismatch(
                lsposedActive = true,
                rootAvailable = true,
                activeRuntimeMode = RuntimeMode.ROOT_LSPOSED,
                beacon = mismatched,
                expectedBuildId = "old-build",
                expectedHookHash = "000000000000"
            )
        )
    }
}
