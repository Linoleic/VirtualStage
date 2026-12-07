package com.virtualstage.daemon

import com.virtualstage.model.StageConfig
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DaemonSettingsBridgeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `normalizeSettingsOutput trims and treats null string as absent`() {
        assertNull(DaemonSettingsBridge.normalizeSettingsOutput(null))
        assertNull(DaemonSettingsBridge.normalizeSettingsOutput(""))
        assertNull(DaemonSettingsBridge.normalizeSettingsOutput("  null\n"))
        assertEquals("{\"a\":1}", DaemonSettingsBridge.normalizeSettingsOutput("  {\"a\":1}\r\n"))
    }

    @Test
    fun `latches directBlocked after exception and caches cmd reads within TTL`() {
        val backup = File(tempFolder.root, "config.json")
        val clock = AtomicLong(10_000L)
        val cmdCalls = AtomicInteger(0)
        val directCalls = AtomicInteger(0)

        val cfgJson = StageConfig(
            matchMainDisplay = false,
            virtualWidth = 720,
            virtualHeight = 1280,
            virtualDpi = 320,
            whitelistPackages = setOf("com.tencent.mobileqq")
        ).toJson()

        val bridge = DaemonSettingsBridge(
            { _ ->
                directCalls.incrementAndGet()
                throw SecurityException("Unable to find app for caller")
            },
            { _ ->
                cmdCalls.incrementAndGet()
                "$cfgJson\n"
            },
            { clock.get() },
            backup
        )

        assertFalse(bridge.isDirectBlocked)
        val first = bridge.readConfig(false)
        assertTrue(bridge.isDirectBlocked)
        assertFalse(first.matchMainDisplay)
        assertEquals(720, first.virtualWidth)
        assertEquals(1, directCalls.get())
        assertEquals(1, cmdCalls.get())
        assertTrue(backup.isFile)

        // Within 3s TTL -> served from cache without calling direct or cmd
        clock.addAndGet(1500L)
        bridge.readConfig(false)
        assertEquals(1, directCalls.get())
        assertEquals(1, cmdCalls.get())

        // forceRefresh bypasses TTL
        bridge.readConfig(true)
        assertEquals(2, cmdCalls.get())
    }

    @Test
    fun `updateConfigCache updates immediately and backup file serves fallback on cmd error`() {
        val backup = File(tempFolder.root, "config_fallback.json")
        val clock = AtomicLong(20_000L)

        val writerBridge = DaemonSettingsBridge(
            { _ -> throw IllegalStateException("blocked") },
            { _ -> null },
            { clock.get() },
            backup
        )
        val pushed = StageConfig(
            matchMainDisplay = false,
            virtualWidth = 720,
            virtualHeight = 1280,
            muteStagedApps = false
        )
        writerBridge.updateConfigCache(pushed, pushed.toJson())

        val coldBridge = DaemonSettingsBridge(
            { _ -> throw IllegalStateException("blocked") },
            { _ -> throw RuntimeException("settings cmd failed") },
            { clock.get() },
            backup
        )
        val restored = coldBridge.readConfig(false)
        assertFalse(restored.matchMainDisplay)
        assertEquals(720, restored.virtualWidth)
        assertFalse(restored.muteStagedApps)
    }
}
