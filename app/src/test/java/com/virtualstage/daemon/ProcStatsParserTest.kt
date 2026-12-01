package com.virtualstage.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcStatsParserTest {

    @Test
    fun parseProcStatCpuTicks_handlesSpacesAndParenthesesInComm() {
        val line = "12345 (RenderThread (1)) R 1 123 123 0 -1 4194304 100 0 2 0 150 45 0 0 20 0 12 0 999 0 0"
        assertEquals(195L, ProcStatsParser.parseProcStatCpuTicks(line))
        assertEquals(-1L, ProcStatsParser.parseProcStatCpuTicks("12345 (bad) R"))
        assertEquals(-1L, ProcStatsParser.parseProcStatCpuTicks(""))
    }

    @Test
    fun parseTotalCpuTicks_andComputeCpuPercent() {
        val line = "cpu  1000 100 500 8000 50 100 50 0 0 0"
        assertEquals(9800L, ProcStatsParser.parseTotalCpuTicks(line))
        assertEquals(25.0f, ProcStatsParser.computeCpuPercent(250L, 1000L), 0.01f)
        assertEquals(100.0f, ProcStatsParser.computeCpuPercent(1500L, 1000L), 0.01f)
        assertEquals(-1.0f, ProcStatsParser.computeCpuPercent(100L, 0L), 0.01f)
    }

    @Test
    fun parseProcStatusAndSmapsRollup() {
        val status = """
            Name:   com.example.app
            State:  S (sleeping)
            Uid:    10245   10245   10245   10245
            VmRSS:    128400 kB
        """.trimIndent()
        val info = ProcStatsParser.parseProcStatusUidAndRss(status)
        assertEquals(10245, info.uid)
        assertEquals(128400L, info.vmRssKb)

        val rollup = """
            5b82b18000-7fd9373000 ---p 00000000 00:00 0 [rollup]
            Rss:                5376 kB
            Pss:                 940 kB
        """.trimIndent()
        assertEquals(940L, ProcStatsParser.parseSmapsRollupPssKb(rollup))
    }

    @Test
    fun computeFpsAndPowerWatts() {
        assertEquals(60.0f, ProcStatsParser.computeFps(120L, 2000L), 0.01f)
        assertEquals(120.0f, ProcStatsParser.computeFps(500L, 1000L), 0.01f)
        assertEquals(-1.0f, ProcStatsParser.computeFps(10L, 0L), 0.01f)

        // 500,000 uA at 4000 mV = 0.5 A * 4.0 V = 2.0 W
        assertEquals(2.0f, ProcStatsParser.computePowerWatts(-500_000, 4000), 0.01f)
        // 500 mA at 4000 mV = 0.5 A * 4.0 V = 2.0 W
        assertEquals(2.0f, ProcStatsParser.computePowerWatts(500, 4000), 0.01f)
        assertTrue(ProcStatsParser.computePowerWatts(0, 4000).isNaN())

        assertEquals(29.9f, ProcStatsParser.parseSysfsTempC("299\n"), 0.01f)
        assertTrue(ProcStatsParser.parseSysfsTempC("bad").isNaN())
        assertEquals(4410, ProcStatsParser.parseSysfsVoltageMv("4410000\n"))
        assertEquals(4200, ProcStatsParser.parseSysfsVoltageMv("4200"))
        assertTrue(ProcStatsParser.parseSysfsCharging("Charging\n"))
    }
}
