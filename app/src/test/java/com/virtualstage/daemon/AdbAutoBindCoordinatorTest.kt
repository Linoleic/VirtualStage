package com.virtualstage.daemon

import com.virtualstage.model.AppAdbPortRule
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.StageConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class AdbAutoBindCoordinatorTest {

    private fun cfg(enabled: Boolean = true) = StageConfig(adbBridgeEnabled = enabled)

    private fun task(displayId: Int, pkg: String) =
        AdbAutoBindCoordinator.StagedDisplayTask(displayId, pkg)

    @Test
    fun `auto binds fixed and dynamic ports once per staged display`() {
        val coordinator = AdbAutoBindCoordinator()
        val calls = mutableListOf<Pair<Int, Int>>()
        val autoCfg = AppAutomationConfig(
            adbPortRules = mapOf(
                "com.example.fixed" to AppAdbPortRule(autoBind = true, preferredPort = 5557),
                "com.example.dynamic" to AppAdbPortRule(autoBind = true, preferredPort = 0),
                "com.example.off" to AppAdbPortRule(autoBind = false, preferredPort = 5559)
            )
        )
        val staged = listOf(
            task(2, "com.example.fixed"),
            task(3, "com.example.dynamic"),
            task(4, "com.example.off")
        )

        coordinator.reconcile(staged, cfg(true), autoCfg) { did, port, _ -> calls.add(did to port) }
        coordinator.reconcile(staged, cfg(true), autoCfg) { did, port, _ -> calls.add(did to port) }

        assertEquals(listOf(2 to 5557, 3 to 0), calls)
    }

    @Test
    fun `manual unbind is respected until display is replaced or rule changes`() {
        val coordinator = AdbAutoBindCoordinator()
        val calls = mutableListOf<Pair<Int, Int>>()
        val initialCfg = AppAutomationConfig(
            adbPortRules = mapOf(
                "com.example.a" to AppAdbPortRule(autoBind = true, preferredPort = 5557)
            )
        )
        val staged2 = listOf(task(2, "com.example.a"))

        coordinator.reconcile(staged2, cfg(true), initialCfg) { did, port, _ -> calls.add(did to port) }
        coordinator.onManualUnbind(2)
        coordinator.reconcile(staged2, cfg(true), initialCfg) { did, port, _ -> calls.add(did to port) }
        assertEquals(listOf(2 to 5557), calls)

        // Updating preferredPort live overrides manual unbind for the active display
        val updatedCfg = AppAutomationConfig(
            adbPortRules = mapOf(
                "com.example.a" to AppAdbPortRule(autoBind = true, preferredPort = 5560)
            )
        )
        coordinator.reconcile(staged2, cfg(true), updatedCfg) { did, port, _ -> calls.add(did to port) }
        assertEquals(listOf(2 to 5557, 2 to 5560), calls)

        // Manual unbind followed by display exit and relaunch on display 5 re-binds automatically
        coordinator.onManualUnbind(2)
        coordinator.reconcile(emptyList(), cfg(true), updatedCfg) { did, port, _ -> calls.add(did to port) }
        coordinator.reconcile(listOf(task(5, "com.example.a")), cfg(true), updatedCfg) { did, port, _ -> calls.add(did to port) }
        assertEquals(listOf(2 to 5557, 2 to 5560, 5 to 5560), calls)
    }

    @Test
    fun `toggling bridge enabled triggers bind for already staged display`() {
        val coordinator = AdbAutoBindCoordinator()
        val calls = mutableListOf<Pair<Int, Int>>()
        val autoCfg = AppAutomationConfig(
            adbPortRules = mapOf(
                "com.example.a" to AppAdbPortRule(autoBind = true, preferredPort = 5558)
            )
        )
        val staged = listOf(task(4, "com.example.a"))

        coordinator.reconcile(staged, cfg(false), autoCfg) { did, port, _ -> calls.add(did to port) }
        assertEquals(emptyList<Pair<Int, Int>>(), calls)

        coordinator.reconcile(staged, cfg(true), autoCfg) { did, port, _ -> calls.add(did to port) }
        assertEquals(listOf(4 to 5558), calls)
    }
}
