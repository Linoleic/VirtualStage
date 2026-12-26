package com.virtualstage.ui

import com.virtualstage.model.BackendMode
import com.virtualstage.model.RuntimeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendModeSwitchPolicyTest {

    @Test
    fun shizukuActiveChangesOnlyWhenTargetPrefersRoot() {
        assertTrue(BackendModeSwitchPolicy.wouldChangeActiveBackend(RuntimeMode.SHIZUKU, BackendMode.ROOT_LSPOSED, rootAvailable = false))
        assertTrue(BackendModeSwitchPolicy.wouldChangeActiveBackend(RuntimeMode.SHIZUKU, BackendMode.ROOT_LSPOSED, rootAvailable = true))
        assertTrue(BackendModeSwitchPolicy.wouldChangeActiveBackend(RuntimeMode.SHIZUKU, BackendMode.AUTO, rootAvailable = true))
        assertFalse(BackendModeSwitchPolicy.wouldChangeActiveBackend(RuntimeMode.SHIZUKU, BackendMode.AUTO, rootAvailable = false))
        assertFalse(BackendModeSwitchPolicy.wouldChangeActiveBackend(RuntimeMode.SHIZUKU, BackendMode.SHIZUKU, rootAvailable = true))
    }

    @Test
    fun rootActiveChangesOnlyWhenTargetIsShizuku() {
        for (mode in listOf(RuntimeMode.ROOT_LSPOSED, RuntimeMode.ROOT_ONLY)) {
            assertTrue(BackendModeSwitchPolicy.wouldChangeActiveBackend(mode, BackendMode.SHIZUKU, rootAvailable = true))
            assertFalse(BackendModeSwitchPolicy.wouldChangeActiveBackend(mode, BackendMode.ROOT_LSPOSED, rootAvailable = true))
            assertFalse(BackendModeSwitchPolicy.wouldChangeActiveBackend(mode, BackendMode.AUTO, rootAvailable = true))
        }
    }

    @Test
    fun noneRuntimeNeverTriggersStagedWarning() {
        for (target in BackendMode.entries) {
            assertFalse(BackendModeSwitchPolicy.wouldChangeActiveBackend(RuntimeMode.NONE, target, rootAvailable = false))
            assertFalse(BackendModeSwitchPolicy.wouldChangeActiveBackend(RuntimeMode.NONE, target, rootAvailable = true))
        }
    }
}
