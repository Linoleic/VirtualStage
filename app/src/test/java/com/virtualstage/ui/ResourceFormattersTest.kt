package com.virtualstage.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ResourceFormattersTest {

    @Test
    fun formattersProduceCompactReadableStrings() {
        assertEquals("45s", ResourceFormatters.formatDuration(45))
        assertEquals("2m 05s", ResourceFormatters.formatDuration(125))
        assertEquals("1h 05m", ResourceFormatters.formatDuration(3900))

        assertEquals("512 MB", ResourceFormatters.formatMemoryMb(512L * 1024L))
        assertEquals("1.5 GB", ResourceFormatters.formatMemoryMb(1536L * 1024L))
        assertEquals("", ResourceFormatters.formatMemoryMb(-1L))

        assertEquals("512 B", ResourceFormatters.formatBytes(512))
        assertEquals("2 KB", ResourceFormatters.formatBytes(2048))
        assertEquals("3.5 MB", ResourceFormatters.formatBytes(3670016))

        assertEquals("12.4%", ResourceFormatters.formatCpu(12.44f))
        assertEquals("", ResourceFormatters.formatCpu(-1f))
        assertEquals("34.2°C", ResourceFormatters.formatTemp(34.2f))
        assertEquals("2.4W", ResourceFormatters.formatWatts(2.4f))
    }
}
