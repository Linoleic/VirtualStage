package com.phantomstage.daemon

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
        assertEquals(24, clamped.targetFps)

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
}
