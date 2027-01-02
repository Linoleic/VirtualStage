package com.virtualstage.daemon

import com.virtualstage.model.StageConfig
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

    @Test
    fun `writeGlobalStringViaCli verifies exit code timeout and IO errors`() {
        class FakeProcess(
            private val exitCode: Int,
            private val finishes: Boolean
        ) : Process() {
            val destroyedForcibly = AtomicBoolean(false)
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = exitCode
            override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = finishes
            override fun exitValue(): Int = exitCode
            override fun destroy() {}
            override fun destroyForcibly(): Process {
                destroyedForcibly.set(true)
                return this
            }
        }

        assertTrue(
            DaemonSettingsBridge.writeGlobalStringViaCli(
                { FakeProcess(exitCode = 0, finishes = true) },
                "virtualstage_config",
                "{}",
                2000L
            )
        )

        assertFalse(
            DaemonSettingsBridge.writeGlobalStringViaCli(
                { FakeProcess(exitCode = 1, finishes = true) },
                "virtualstage_config",
                "{}",
                2000L
            )
        )

        val hanging = FakeProcess(exitCode = 0, finishes = false)
        assertFalse(
            DaemonSettingsBridge.writeGlobalStringViaCli(
                { hanging },
                "virtualstage_config",
                "{}",
                50L
            )
        )
        assertTrue(hanging.destroyedForcibly.get())

        assertFalse(
            DaemonSettingsBridge.writeGlobalStringViaCli(
                { throw IOException("exec failed") },
                "virtualstage_config",
                "{}",
                2000L
            )
        )
    }
}
