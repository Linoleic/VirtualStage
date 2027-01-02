package com.virtualstage.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAutomationConfigTest {

    @Test
    fun `json round trip preserves rules and deduplicates batch list`() {
        val raw = """
            {
              "adbPortRules": {
                "com.example.a": {"autoBind": true, "preferredPort": 5557},
                "com.example.b": {"autoBind": true, "preferredPort": 0},
                "com.example.default": {"autoBind": false, "preferredPort": 0},
                "com.example.clamped": {"autoBind": true, "preferredPort": 99}
              },
              "batchStagePackages": ["com.example.a", "com.example.b", "com.example.a", " "]
            }
        """.trimIndent()
        val parsed = AppAutomationConfig.fromJson(raw)
        assertEquals(3, parsed.adbPortRules.size)
        assertEquals(AppAdbPortRule(true, 5557), parsed.getAdbPortRule("com.example.a"))
        assertEquals(AppAdbPortRule(true, 0), parsed.getAdbPortRule("com.example.b"))
        assertEquals(AppAdbPortRule(true, StageConfig.MIN_ADB_BRIDGE_PORT), parsed.getAdbPortRule("com.example.clamped"))
        assertNull(parsed.getAdbPortRule("com.example.default"))
        assertEquals(listOf("com.example.a", "com.example.b"), parsed.batchStagePackages)

        val roundTripped = AppAutomationConfig.fromJson(parsed.toJson())
        assertEquals(parsed, roundTripped)
    }

    @Test
    fun `findFixedPortConflict detects primary port and duplicate app port`() {
        val cfg = AppAutomationConfig(
            adbPortRules = mapOf(
                "com.example.a" to AppAdbPortRule(autoBind = true, preferredPort = 5557),
                "com.example.b" to AppAdbPortRule(autoBind = true, preferredPort = 0),
                "com.example.disabled" to AppAdbPortRule(autoBind = false, preferredPort = 5559)
            )
        )
        assertEquals(
            FixedPortConflict.MatchesPrimaryPort,
            cfg.findFixedPortConflict("com.example.c", 5556, primaryBridgePort = 5556)
        )
        val conflict = cfg.findFixedPortConflict("com.example.c", 5557, primaryBridgePort = 5556)
        assertNotNull(conflict)
        assertTrue(conflict is FixedPortConflict.UsedByPackage)
        assertEquals("com.example.a", (conflict as FixedPortConflict.UsedByPackage).packageName)

        // Same package editing its own port is allowed
        assertNull(cfg.findFixedPortConflict("com.example.a", 5557, primaryBridgePort = 5556))
        // Auto-allocated port (0) never conflicts
        assertNull(cfg.findFixedPortConflict("com.example.c", 0, primaryBridgePort = 5556))
        // Disabled rule does not reserve port
        assertNull(cfg.findFixedPortConflict("com.example.c", 5559, primaryBridgePort = 5556))
    }

    @Test
    fun `fromJson returns empty config for null blank or invalid input`() {
        assertTrue(AppAutomationConfig.fromJson(null).isEmpty())
        assertTrue(AppAutomationConfig.fromJson("   ").isEmpty())
        assertTrue(AppAutomationConfig.fromJson("not json").isEmpty())
    }
}
