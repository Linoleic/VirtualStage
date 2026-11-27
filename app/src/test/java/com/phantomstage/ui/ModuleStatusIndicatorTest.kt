package com.phantomstage.ui

import com.phantomstage.model.StageBeacon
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
}
