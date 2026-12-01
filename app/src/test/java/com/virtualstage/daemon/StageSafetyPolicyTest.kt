package com.virtualstage.daemon

import com.virtualstage.model.StageConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StageSafetyPolicyTest {

    @Test
    fun overheatRequiresTwoConsecutiveTicksAndHysteresis() {
        val policy = StageSafetyPolicy()
        val cfg = StageConfig(maxBatteryTempC = 45, minBatteryPercent = 15, lowBatteryStopStaged = true)

        // Single tick at threshold does not trigger
        assertNull(policy.evaluate(cfg, 80, 45.0f, false, 1))
        // Drop below hysteresis clears counter
        assertNull(policy.evaluate(cfg, 80, 44.0f, false, 1))
        // Two consecutive ticks at or above threshold trigger overheat
        assertNull(policy.evaluate(cfg, 80, 45.2f, true, 2))
        val triggered = policy.evaluate(cfg, 80, 46.0f, true, 2)
        assertNotNull(triggered)
        assertEquals(StageSafetyPolicy.REASON_OVERHEAT, triggered!!.reason)
        assertEquals(46, triggered.displayValue)

        // Latched while still hot even if a task is staged again
        assertNull(policy.evaluate(cfg, 80, 45.0f, true, 1))

        // Cool down below hysteresis (<= 44.0°C) re-arms
        assertNull(policy.evaluate(cfg, 80, 44.0f, false, 0))
        assertNull(policy.evaluate(cfg, 80, 45.0f, false, 1))
        val reTriggered = policy.evaluate(cfg, 80, 45.5f, false, 1)
        assertNotNull(reTriggered)
        assertEquals(StageSafetyPolicy.REASON_OVERHEAT, reTriggered!!.reason)
    }

    @Test
    fun lowBatteryStopsOnlyWhenNotChargingAndStaged() {
        val policy = StageSafetyPolicy()
        val cfg = StageConfig(maxBatteryTempC = 0, minBatteryPercent = 15, lowBatteryStopStaged = true)

        // Charging prevents low-battery stop
        assertNull(policy.evaluate(cfg, 10, 32.0f, true, 1))
        // No staged tasks -> no trigger
        assertNull(policy.evaluate(cfg, 10, 32.0f, false, 0))
        // Discharging + staged + <= minBatteryPercent -> triggers
        val triggered = policy.evaluate(cfg, 15, 32.0f, false, 1)
        assertNotNull(triggered)
        assertEquals(StageSafetyPolicy.REASON_LOW_BATTERY, triggered!!.reason)
        assertEquals(15, triggered.displayValue)
    }

    @Test
    fun disabledGuardsNeverTrigger() {
        val policy = StageSafetyPolicy()
        val cfg = StageConfig(maxBatteryTempC = 0, minBatteryPercent = 15, lowBatteryStopStaged = false)

        assertNull(policy.evaluate(cfg, 5, 55.0f, false, 3))
        assertNull(policy.evaluate(cfg, 5, 55.0f, false, 3))
    }
}
