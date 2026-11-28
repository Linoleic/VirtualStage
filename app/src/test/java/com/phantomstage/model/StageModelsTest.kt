package com.phantomstage.model

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StageModelsTest {
    @Test
    fun stageConfigRoundTrip() {
        val original = StageConfig(
            whitelistPackages = setOf("com.phantomstage.probe", "com.example.game"),
            powerKeyBlackoutOnStaged = true,
            powerKeyBlackoutOnWhitelistFront = false,
            autoStageOnLeave = true,
            lockScreenKeepAlive = true,
            powerKeyStageAndLock = false,
            keepScreenOnWhileStaged = false,
            blackoutTimeoutMinutes = 90,
            minBatteryPercent = 20,
            matchMainDisplay = false,
            virtualWidth = 1080,
            virtualHeight = 1920,
            virtualDpi = 420
        )
        val parsed = StageConfig.fromJson(original.toJson())
        assertEquals(original, parsed)
        assertTrue(StageConfig().matchMainDisplay)
    }

    @Test
    fun stageBeaconRoundTrip() {
        val beacon = StageBeacon(
            systemPid = 1790,
            moduleVersionCode = 1L,
            buildId = "dev-dirty",
            hookHash = "abc123def456",
            stage = "ready",
            powerKeyHooked = true,
            goToSleepHooked = true,
            freezerHooked = true,
            displayControlReady = true,
            oemHooksCount = 8,
            lockScreenHooksCount = 6,
            blackoutActive = true,
            topDisplay0Package = "com.phantomstage.probe",
            stagedCount = 1,
            writtenAtMs = 123456789L
        )
        val parsed = StageBeacon.fromJson(beacon.toJson())
        assertNotNull(parsed)
        assertEquals(beacon, parsed)
    }

    @Test
    fun stageBeacon_buildMismatchPrefersHookHashAndFallsBackToBuildId() {
        val withHash = StageBeacon(buildId = "fe84415-dirty", hookHash = "111122223333")
        assertTrue(withHash.isBuildMismatched("fe84415-dirty", "aaaabbbbcccc"))
        assertFalse(withHash.isBuildMismatched("other-dirty", "111122223333"))

        val legacy = StageBeacon(buildId = "dev", hookHash = "")
        assertTrue(legacy.isBuildMismatched("fe84415-dirty", "aaaabbbbcccc"))
        assertFalse(legacy.isBuildMismatched("dev", "aaaabbbbcccc"))
    }

    @Test
    fun daemonStatusParsesTasks() {
        val raw = """
            {
              "ok": true,
              "pid": 4321,
              "vdId": 5,
              "vdIds": [5, 6],
              "vdCount": 2,
              "frameCount": 120,
              "lastFrameMs": 999999,
              "wakeLockHeld": true,
              "batteryPercent": 88,
              "stagedTasks": [
                {"taskId": 42, "packageName": "com.phantomstage.probe", "topActivity": "ProbeActivity", "displayId": 5, "userId": 0, "visible": true, "isRunning": true, "slotFrames": 70},
                {"taskId": 43, "packageName": "com.phantomstage.probe", "topActivity": "ProbeActivity", "displayId": 6, "userId": 10, "visible": true, "isRunning": true, "slotFrames": 50}
              ],
              "display0Tasks": []
            }
        """.trimIndent()
        val status = DaemonStatus.fromJson(raw)
        assertTrue(status.connected)
        assertEquals(4321, status.pid)
        assertEquals(5, status.virtualDisplayId)
        assertEquals(listOf(5, 6), status.vdIds)
        assertEquals(2, status.vdCount)
        assertEquals(120L, status.frameCount)
        assertTrue(status.wakeLockHeld)
        assertEquals(88, status.batteryPercent)
        assertEquals(2, status.stagedTasks.size)
        assertEquals(42, status.stagedTasks[0].taskId)
        assertEquals(70L, status.stagedTasks[0].slotFrames)
        assertEquals(10, status.stagedTasks[1].userId)
        assertEquals(50L, status.stagedTasks[1].slotFrames)
        assertFalse(status.display0Tasks.isNotEmpty())
    }

    @Test
    fun previewPacketCodecRoundTrip() {
        val sampleJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            PreviewPacketCodec.writePacket(out, StageConstants.PREVIEW_STATUS_FRAME, 720, 1280, 42L, sampleJpeg)
            PreviewPacketCodec.writePacket(out, StageConstants.PREVIEW_STATUS_UNCHANGED, 720, 1280, 42L, sampleJpeg)
            PreviewPacketCodec.writePacket(out, StageConstants.PREVIEW_STATUS_CLOSED, 0, 0, 42L, null)
            out.flush()
        }

        DataInputStream(ByteArrayInputStream(baos.toByteArray())).use { input ->
            val p1 = PreviewPacketCodec.readPacket(input)
            assertEquals(StageConstants.PREVIEW_STATUS_FRAME, p1.status)
            assertEquals(720, p1.displayWidth)
            assertEquals(1280, p1.displayHeight)
            assertEquals(42L, p1.frameSeq)
            assertArrayEquals(sampleJpeg, p1.jpegBytes)

            val p2 = PreviewPacketCodec.readPacket(input)
            assertEquals(StageConstants.PREVIEW_STATUS_UNCHANGED, p2.status)
            assertEquals(42L, p2.frameSeq)
            assertEquals(0, p2.jpegBytes.size)

            val p3 = PreviewPacketCodec.readPacket(input)
            assertEquals(StageConstants.PREVIEW_STATUS_CLOSED, p3.status)
            assertEquals(0, p3.jpegBytes.size)
        }
    }

    @Test
    fun stageConfigFromJson_clampsAndHandlesMalformed() {
        assertEquals(StageConfig(), StageConfig.fromJson(null))
        assertEquals(StageConfig(), StageConfig.fromJson("{not json"))

        val extreme = """
            {
              "blackoutTimeoutMinutes": 99999,
              "minBatteryPercent": -5,
              "virtualWidth": 100,
              "virtualHeight": 9999,
              "virtualDpi": 50
            }
        """.trimIndent()
        val parsed = StageConfig.fromJson(extreme)
        assertEquals(1440, parsed.blackoutTimeoutMinutes)
        assertEquals(0, parsed.minBatteryPercent)
        assertTrue(parsed.matchMainDisplay)
        assertEquals(StageConfig.MIN_VIRTUAL_WIDTH, parsed.virtualWidth)
        assertEquals(StageConfig.MAX_VIRTUAL_HEIGHT, parsed.virtualHeight)
        assertEquals(StageConfig.MIN_VIRTUAL_DPI, parsed.virtualDpi)

        val oddDims = """{"matchMainDisplay": false, "virtualWidth": 1017, "virtualHeight": 1525, "virtualDpi": 200}"""
        val parsedOdd = StageConfig.fromJson(oddDims)
        assertFalse(parsedOdd.matchMainDisplay)
        assertEquals(1016, parsedOdd.virtualWidth)
        assertEquals(1524, parsedOdd.virtualHeight)
        assertEquals(200, parsedOdd.virtualDpi)
    }

    @Test
    fun daemonStatusFromJson_legacyVdFallbackAndMalformed() {
        val bad = DaemonStatus.fromJson("not-json")
        assertFalse(bad.connected)
        assertTrue(bad.error.isNotEmpty())

        val legacy = """{"ok": true, "pid": 99, "vdId": 7}"""
        val status = DaemonStatus.fromJson(legacy)
        assertTrue(status.connected)
        assertEquals(7, status.virtualDisplayId)
        assertEquals(listOf(7), status.vdIds)
        assertEquals(1, status.vdCount)
    }

    @Test
    fun previewPacketCodec_rejectsBadMagicAndInvalidLength() {
        val badMagic = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                writeInt(0x12345678)
                writeByte(1)
                writeInt(720)
                writeInt(1280)
                writeLong(1L)
                writeInt(0)
                flush()
            }
        }.toByteArray()
        assertThrows(IOException::class.java) {
            PreviewPacketCodec.readPacket(DataInputStream(ByteArrayInputStream(badMagic)))
        }

        val badLen = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                writeInt(StageConstants.PREVIEW_MAGIC)
                writeByte(1)
                writeInt(720)
                writeInt(1280)
                writeLong(1L)
                writeInt(-5)
                flush()
            }
        }.toByteArray()
        assertThrows(IOException::class.java) {
            PreviewPacketCodec.readPacket(DataInputStream(ByteArrayInputStream(badLen)))
        }
    }
}
