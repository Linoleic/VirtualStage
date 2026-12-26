package com.virtualstage.ui

import com.virtualstage.model.BackendMode
import com.virtualstage.model.RuntimeMode
import com.virtualstage.model.StageBeacon
import com.virtualstage.service.QuickStageTileService
import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleStatusIndicatorTest {

    @Test
    fun resolveModuleIndicator_coversAllStates() {
        assertEquals(
            ModuleIndicator.ERROR,
            resolveModuleIndicator(
                lsposedActive = true,
                rootAvailable = false,
                beacon = StageBeacon(buildId = "b1", hookHash = "h1"),
                daemonConnected = true,
                expectedBuildId = "b1",
                expectedHookHash = "h1"
            )
        )

        assertEquals(
            ModuleIndicator.ERROR,
            resolveModuleIndicator(
                lsposedActive = false,
                rootAvailable = true,
                beacon = null,
                daemonConnected = false
            )
        )

        assertEquals(
            ModuleIndicator.RESTART_REQUIRED,
            resolveModuleIndicator(
                lsposedActive = true,
                rootAvailable = true,
                beacon = null,
                daemonConnected = false
            )
        )

        assertEquals(
            ModuleIndicator.RESTART_REQUIRED,
            resolveModuleIndicator(
                lsposedActive = true,
                rootAvailable = true,
                beacon = StageBeacon(buildId = "fe84415-dirty", hookHash = "oldhash"),
                daemonConnected = true,
                expectedBuildId = "fe84415-dirty",
                expectedHookHash = "newhash"
            )
        )

        assertEquals(
            ModuleIndicator.DAEMON_OFFLINE,
            resolveModuleIndicator(
                lsposedActive = true,
                rootAvailable = true,
                beacon = StageBeacon(buildId = "b1", hookHash = "h1"),
                daemonConnected = false,
                expectedBuildId = "b1",
                expectedHookHash = "h1"
            )
        )

        assertEquals(
            ModuleIndicator.CHECKING,
            resolveModuleIndicator(
                lsposedActive = true,
                rootAvailable = null,
                beacon = StageBeacon(buildId = "b1", hookHash = "h1"),
                daemonConnected = true,
                expectedBuildId = "b1",
                expectedHookHash = "h1"
            )
        )

        assertEquals(
            ModuleIndicator.READY,
            resolveModuleIndicator(
                lsposedActive = true,
                rootAvailable = true,
                beacon = StageBeacon(buildId = "b1", hookHash = "h1"),
                daemonConnected = true,
                expectedBuildId = "b1",
                expectedHookHash = "h1"
            )
        )
    }

    @Test
    fun resolveHeroPrimaryAction_coversShizukuAndRootStates() {
        assertEquals(
            HeroPrimaryAction.EXIT_BLACKOUT,
            resolveHeroPrimaryAction(
                lsposedActive = true,
                blackoutActive = true,
                rootAvailable = true,
                backendMode = BackendMode.AUTO,
                activeRuntimeMode = RuntimeMode.ROOT_LSPOSED,
                shizukuAvailable = false,
                shizukuPermissionGranted = false,
                daemonConnected = true
            )
        )

        assertEquals(
            HeroPrimaryAction.AUTHORIZE_SHIZUKU,
            resolveHeroPrimaryAction(
                lsposedActive = false,
                blackoutActive = false,
                rootAvailable = false,
                backendMode = BackendMode.AUTO,
                activeRuntimeMode = RuntimeMode.NONE,
                shizukuAvailable = true,
                shizukuPermissionGranted = false,
                daemonConnected = false
            )
        )

        assertEquals(
            HeroPrimaryAction.START_SHIZUKU_SERVICE,
            resolveHeroPrimaryAction(
                lsposedActive = false,
                blackoutActive = false,
                rootAvailable = false,
                backendMode = BackendMode.AUTO,
                activeRuntimeMode = RuntimeMode.NONE,
                shizukuAvailable = true,
                shizukuPermissionGranted = true,
                daemonConnected = false
            )
        )

        assertEquals(
            HeroPrimaryAction.OPEN_SHIZUKU,
            resolveHeroPrimaryAction(
                lsposedActive = false,
                blackoutActive = false,
                rootAvailable = false,
                backendMode = BackendMode.AUTO,
                activeRuntimeMode = RuntimeMode.NONE,
                shizukuAvailable = false,
                shizukuPermissionGranted = false,
                daemonConnected = false
            )
        )

        assertEquals(
            HeroPrimaryAction.OPEN_SHIZUKU,
            resolveHeroPrimaryAction(
                lsposedActive = false,
                blackoutActive = false,
                rootAvailable = true,
                backendMode = BackendMode.SHIZUKU,
                activeRuntimeMode = RuntimeMode.NONE,
                shizukuAvailable = false,
                shizukuPermissionGranted = false,
                daemonConnected = false
            )
        )

        assertEquals(
            HeroPrimaryAction.START_DAEMON,
            resolveHeroPrimaryAction(
                lsposedActive = true,
                blackoutActive = false,
                rootAvailable = true,
                backendMode = BackendMode.AUTO,
                activeRuntimeMode = RuntimeMode.ROOT_LSPOSED,
                shizukuAvailable = false,
                shizukuPermissionGranted = false,
                daemonConnected = false
            )
        )

        assertEquals(
            HeroPrimaryAction.NONE,
            resolveHeroPrimaryAction(
                lsposedActive = false,
                blackoutActive = false,
                rootAvailable = false,
                backendMode = BackendMode.SHIZUKU,
                activeRuntimeMode = RuntimeMode.SHIZUKU,
                shizukuAvailable = true,
                shizukuPermissionGranted = true,
                daemonConnected = true
            )
        )
    }

    @Test
    fun resolveTileStagedCount_prefersLiveDaemonStatus() {
        assertEquals(2, QuickStageTileService.resolveTileStagedCount(true, 2, 0))
        assertEquals(0, QuickStageTileService.resolveTileStagedCount(true, 0, 3))
        assertEquals(3, QuickStageTileService.resolveTileStagedCount(false, 0, 3))
    }
}
