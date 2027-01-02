package com.virtualstage.daemon

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DaemonCommandParserTest {

    @Test
    fun parseSnapshotRequest_defaultsAndClamping() {
        val defaults = DaemonCommandParser.parseSnapshotRequest("SNAPSHOT_BIN")
        assertEquals(-1, defaults.displayId)
        assertEquals(320, defaults.maxEdge)
        assertEquals(70, defaults.quality)
        assertEquals(-1L, defaults.knownSeq)

        val explicit = DaemonCommandParser.parseSnapshotRequest("SNAPSHOT_BIN 8 720 85 123")
        assertEquals(8, explicit.displayId)
        assertEquals(720, explicit.maxEdge)
        assertEquals(85, explicit.quality)
        assertEquals(123L, explicit.knownSeq)

        val clamped = DaemonCommandParser.parseSnapshotRequest("SNAPSHOT_BIN 4 9999 5 0")
        assertEquals(4, clamped.displayId)
        assertEquals(2160, clamped.maxEdge)
        assertEquals(20, clamped.quality)
        assertEquals(0L, clamped.knownSeq)

        val malformed = DaemonCommandParser.parseSnapshotRequest("SNAPSHOT_BIN abc xyz foo bar")
        assertEquals(-1, malformed.displayId)
        assertEquals(320, malformed.maxEdge)
        assertEquals(70, malformed.quality)
        assertEquals(-1L, malformed.knownSeq)
    }

    @Test
    fun parseStreamRequest_defaultsAndClamping() {
        val defaults = DaemonCommandParser.parseStreamRequest("PREVIEW_STREAM 5")
        assertEquals(5, defaults.displayId)
        assertEquals(880, defaults.maxEdge)
        assertEquals(78, defaults.quality)
        assertEquals(15, defaults.targetFps)

        val explicit = DaemonCommandParser.parseStreamRequest("PREVIEW_STREAM 9 960 80 12")
        assertEquals(9, explicit.displayId)
        assertEquals(960, explicit.maxEdge)
        assertEquals(80, explicit.quality)
        assertEquals(12, explicit.targetFps)

        val clamped = DaemonCommandParser.parseStreamRequest("PREVIEW_STREAM 9 50 100 60")
        assertEquals(160, clamped.maxEdge)
        assertEquals(95, clamped.quality)
        assertEquals(30, clamped.targetFps)

        val malformed = DaemonCommandParser.parseStreamRequest("PREVIEW_STREAM bad a b c")
        assertEquals(-1, malformed.displayId)
        assertEquals(880, malformed.maxEdge)
        assertEquals(78, malformed.quality)
        assertEquals(15, malformed.targetFps)
    }

    @Test
    fun readAsciiLine_handlesNewlinesCrlfEofAndCap() {
        fun stream(s: String) = ByteArrayInputStream(s.toByteArray(StandardCharsets.UTF_8))

        assertEquals("PING", DaemonCommandParser.readAsciiLine(stream("PING\n"), 4096))
        assertEquals("STATUS", DaemonCommandParser.readAsciiLine(stream("STATUS\r\nEXTRA"), 4096))
        assertEquals("EOF_NO_NL", DaemonCommandParser.readAsciiLine(stream("EOF_NO_NL"), 4096))
        assertNull(DaemonCommandParser.readAsciiLine(stream(""), 4096))
        assertEquals("1234", DaemonCommandParser.readAsciiLine(stream("12345678\n"), 4))
    }

    @Test
    fun parseInputCommands_validAndInvalid() {
        assertEquals(5, DaemonCommandParser.parseInputStreamDisplayId("INPUT_STREAM 5"))
        assertEquals(-1, DaemonCommandParser.parseInputStreamDisplayId("INPUT_STREAM bad"))

        val tap = DaemonCommandParser.parseInputTap("INPUT_TAP 6 360.5 640.25")
        assertEquals(6, tap.displayId)
        assertEquals(360.5f, tap.x, 0.01f)
        assertEquals(640.25f, tap.y, 0.01f)
        assertNull(DaemonCommandParser.parseInputTap("INPUT_TAP 0 10 20"))
        assertNull(DaemonCommandParser.parseInputTap("INPUT_TAP 6 NaN 20"))
        assertNull(DaemonCommandParser.parseInputTap("INPUT_TAP 6 10"))

        val key = DaemonCommandParser.parseInputKey("INPUT_KEY 6 4")
        assertEquals(6, key.displayId)
        assertEquals(4, key.keyCode)
        assertNull(DaemonCommandParser.parseInputKey("INPUT_KEY 6 0"))
        assertNull(DaemonCommandParser.parseInputKey("INPUT_KEY -1 4"))
    }

    @Test
    fun parseInputStreamLine_touchKeyResetAndMalformed() {
        val touch = DaemonCommandParser.parseInputStreamLine("T D 0 123.4 567.8")!!
        assertEquals(DaemonCommandParser.InputStreamEvent.Type.TOUCH, touch.type)
        assertEquals('D', touch.actionChar)
        assertEquals(0, touch.pointerId)
        assertEquals(123.4f, touch.x, 0.01f)
        assertEquals(567.8f, touch.y, 0.01f)

        val key = DaemonCommandParser.parseInputStreamLine("K 4")!!
        assertEquals(DaemonCommandParser.InputStreamEvent.Type.KEY, key.type)
        assertEquals(4, key.keyCode)

        val reset = DaemonCommandParser.parseInputStreamLine("R")!!
        assertEquals(DaemonCommandParser.InputStreamEvent.Type.RESET, reset.type)

        assertNull(DaemonCommandParser.parseInputStreamLine(""))
        assertNull(DaemonCommandParser.parseInputStreamLine("T X 0 10 20"))
        assertNull(DaemonCommandParser.parseInputStreamLine("T D -1 10 20"))
        assertNull(DaemonCommandParser.parseInputStreamLine("T M 0 Infinity 20"))
        assertNull(DaemonCommandParser.parseInputStreamLine("K 0"))
        assertNull(DaemonCommandParser.parseInputStreamLine("UNKNOWN 1 2"))
    }

    @Test
    fun parseH264StreamRequest_defaultsAndClamping() {
        val defaults = DaemonCommandParser.parseH264StreamRequest("PREVIEW_H264 4")
        assertEquals(4, defaults.displayId)
        assertEquals(1280, defaults.maxEdge)
        assertEquals(6000, defaults.bitrateKbps)
        assertEquals(60, defaults.targetFps)

        val clamped = DaemonCommandParser.parseH264StreamRequest("PREVIEW_H264 7 9999 99999 120")
        assertEquals(7, clamped.displayId)
        assertEquals(2160, clamped.maxEdge)
        assertEquals(16000, clamped.bitrateKbps)
        assertEquals(60, clamped.targetFps)

        val low = DaemonCommandParser.parseH264StreamRequest("PREVIEW_H264 bad 100 100 5")
        assertEquals(-1, low.displayId)
        assertEquals(320, low.maxEdge)
        assertEquals(500, low.bitrateKbps)
        assertEquals(15, low.targetFps)
    }

    @Test
    fun parseMuteTask_validAndInvalid() {
        val m1 = DaemonCommandParser.parseMuteTask("MUTE_TASK 42 1")!!
        assertEquals(42, m1.taskId)
        assertEquals(true, m1.muted)

        val m0 = DaemonCommandParser.parseMuteTask("MUTE_TASK 42 false")!!
        assertEquals(42, m0.taskId)
        assertEquals(false, m0.muted)

        assertNull(DaemonCommandParser.parseMuteTask("MUTE_TASK 0 1"))
        assertNull(DaemonCommandParser.parseMuteTask("MUTE_TASK 42 maybe"))
        assertNull(DaemonCommandParser.parseMuteTask("MUTE_TASK 42"))
    }

    @Test
    fun parseResumeTask_validAndInvalid() {
        val r1 = DaemonCommandParser.parseResumeTask("RESUME_TASK 42 7")!!
        assertEquals(42, r1.taskId)
        assertEquals(7, r1.displayId)

        val r2 = DaemonCommandParser.parseResumeTask("RESUME_TASK 42")!!
        assertEquals(42, r2.taskId)
        assertEquals(-1, r2.displayId)

        assertNull(DaemonCommandParser.parseResumeTask("RESUME_TASK"))
        assertNull(DaemonCommandParser.parseResumeTask("RESUME_TASK 0 7"))
        assertNull(DaemonCommandParser.parseResumeTask("RESUME_TASK abc 7"))
    }

    @Test
    fun parseLaunchPkg_validAndInvalid() {
        val l1 = DaemonCommandParser.parseLaunchPkg("LAUNCH_PKG com.example.app")!!
        assertEquals("com.example.app", l1.packageName)
        assertEquals(0, l1.userId)

        val l2 = DaemonCommandParser.parseLaunchPkg("LAUNCH_PKG com.example.app 999")!!
        assertEquals("com.example.app", l2.packageName)
        assertEquals(999, l2.userId)

        assertNull(DaemonCommandParser.parseLaunchPkg("LAUNCH_PKG"))
        assertNull(DaemonCommandParser.parseLaunchPkg("LAUNCH_PKG nodot"))
        assertNull(DaemonCommandParser.parseLaunchPkg("LAUNCH_PKG com.example/Main"))
        assertNull(DaemonCommandParser.parseLaunchPkg("LAUNCH_PKG com.example.app -1"))
        assertNull(DaemonCommandParser.parseLaunchPkg("LAUNCH_PKG com.example.app bad"))
    }

    @Test
    fun parseInputText_validAndInvalid() {
        val encHello = java.util.Base64.getEncoder().encodeToString("hello 123!".toByteArray(StandardCharsets.UTF_8))
        val r1 = DaemonCommandParser.parseInputText("INPUT_TEXT 5 $encHello")!!
        assertEquals(5, r1.displayId)
        assertEquals("hello 123!", r1.text)

        val encUni = java.util.Base64.getEncoder().encodeToString("你好".toByteArray(StandardCharsets.UTF_8))
        val r2 = DaemonCommandParser.parseInputText("INPUT_TEXT 6 $encUni")!!
        assertEquals("你好", r2.text)

        val encEmpty = java.util.Base64.getEncoder().encodeToString(ByteArray(0))
        val encTooLong = java.util.Base64.getEncoder().encodeToString("a".repeat(513).toByteArray(StandardCharsets.UTF_8))
        assertNull(DaemonCommandParser.parseInputText("INPUT_TEXT 0 $encHello"))
        assertNull(DaemonCommandParser.parseInputText("INPUT_TEXT 5 $encEmpty"))
        assertNull(DaemonCommandParser.parseInputText("INPUT_TEXT 5 $encTooLong"))
        assertNull(DaemonCommandParser.parseInputText("INPUT_TEXT 5 !!!bad_base64!!!"))
    }

    @Test
    fun parseAdbBindAndUnbind_validAndInvalid() {
        val bAuto = DaemonCommandParser.parseAdbBind("ADB_BIND 12")!!
        assertEquals(12, bAuto.displayId)
        assertEquals(0, bAuto.port)

        val bPort = DaemonCommandParser.parseAdbBind("ADB_BIND 12 5560")!!
        assertEquals(12, bPort.displayId)
        assertEquals(5560, bPort.port)

        assertNull(DaemonCommandParser.parseAdbBind("ADB_BIND"))
        assertNull(DaemonCommandParser.parseAdbBind("ADB_BIND 0"))
        assertNull(DaemonCommandParser.parseAdbBind("ADB_BIND 12 80"))
        assertNull(DaemonCommandParser.parseAdbBind("ADB_BIND 12 70000"))

        assertEquals(12, DaemonCommandParser.parseAdbUnbindDisplayId("ADB_UNBIND 12"))
        assertEquals(-1, DaemonCommandParser.parseAdbUnbindDisplayId("ADB_UNBIND"))
        assertEquals(-1, DaemonCommandParser.parseAdbUnbindDisplayId("ADB_UNBIND 0"))
    }
}
