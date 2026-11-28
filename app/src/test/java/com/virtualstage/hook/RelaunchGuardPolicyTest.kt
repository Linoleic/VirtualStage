package com.virtualstage.hook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelaunchGuardPolicyTest {

    @Test
    fun shouldSuppressRelaunch_suppressesArknightsAndColorModeWhenPhantomOrMigrating() {
        // Exact Arknights mask observed on HyperOS 3: 0x02805d88
        assertTrue(RelaunchGuardPolicy.shouldSuppressRelaunch(0x02805d88, isPhantomOrMigrating = true))
        assertTrue(RelaunchGuardPolicy.shouldSuppressRelaunch(0x00004000, isPhantomOrMigrating = true))
        assertTrue(RelaunchGuardPolicy.shouldSuppressRelaunch(0x00001000, isPhantomOrMigrating = true))

        // Never suppress when not on/migrating to Phantom display
        assertFalse(RelaunchGuardPolicy.shouldSuppressRelaunch(0x02805d88, isPhantomOrMigrating = false))
    }

    @Test
    fun shouldSuppressRelaunch_preservesLocaleAndAssetPathChanges() {
        assertFalse(
            RelaunchGuardPolicy.shouldSuppressRelaunch(
                RelaunchGuardPolicy.CONFIG_LOCALE or 0x4000,
                isPhantomOrMigrating = true
            )
        )
        assertFalse(
            RelaunchGuardPolicy.shouldSuppressRelaunch(
                RelaunchGuardPolicy.CONFIG_ASSETS_PATHS or 0x1000,
                isPhantomOrMigrating = true
            )
        )
    }
}
