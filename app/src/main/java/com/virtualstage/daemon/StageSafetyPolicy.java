package com.virtualstage.daemon;

import com.virtualstage.model.StageConfig;

/**
 * Evaluates thermal and low-battery safety thresholds for staged tasks.
 * Overheat requires 2 consecutive watchdog ticks at or above {@code maxBatteryTempC}
 * with a 1°C hysteresis band before re-arming. Low-battery stop only fires when
 * the device is not charging.
 */
public final class StageSafetyPolicy {

    public static final String REASON_OVERHEAT = "overheat";
    public static final String REASON_LOW_BATTERY = "low_battery";

    public static final class TriggerResult {
        public final String reason;
        public final int displayValue;

        public TriggerResult(String reason, int displayValue) {
            this.reason = reason;
            this.displayValue = displayValue;
        }
    }

    private int consecutiveOverheatTicks = 0;
    private boolean overheatLatched = false;

    public synchronized void reset() {
        consecutiveOverheatTicks = 0;
        overheatLatched = false;
    }

    public synchronized TriggerResult evaluate(
            StageConfig cfg,
            int batteryPercent,
            float tempC,
            boolean charging,
            int stagedCount
    ) {
        if (cfg == null) {
            return null;
        }

        int maxTemp = cfg.getMaxBatteryTempC();
        if (maxTemp <= 0) {
            consecutiveOverheatTicks = 0;
            overheatLatched = false;
        } else if (tempC > 0f && tempC <= maxTemp - 1f) {
            consecutiveOverheatTicks = 0;
            overheatLatched = false;
        }

        if (stagedCount <= 0) {
            consecutiveOverheatTicks = 0;
            return null;
        }

        if (maxTemp > 0 && tempC >= maxTemp) {
            if (!overheatLatched) {
                consecutiveOverheatTicks++;
                if (consecutiveOverheatTicks >= 2) {
                    overheatLatched = true;
                    consecutiveOverheatTicks = 0;
                    return new TriggerResult(REASON_OVERHEAT, Math.round(tempC));
                }
            }
        }

        if (cfg.getLowBatteryStopStaged()
                && !charging
                && batteryPercent > 0
                && batteryPercent <= cfg.getMinBatteryPercent()) {
            return new TriggerResult(REASON_LOW_BATTERY, batteryPercent);
        }

        return null;
    }
}
