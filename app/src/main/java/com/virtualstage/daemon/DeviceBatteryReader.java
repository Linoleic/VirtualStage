package com.virtualstage.daemon;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Pure-Java battery & thermal telemetry reader using sticky broadcasts,
 * BatteryManager properties, and sysfs fallbacks for bare app_process daemons.
 */
final class DeviceBatteryReader {

    private DeviceBatteryReader() {}

    static StageResourceMonitor.DeviceBatteryInfo read(Context systemContext) {
        int pct = -1;
        float tempC = Float.NaN;
        int voltageMv = 0;
        int currentRaw = 0;
        boolean charging = false;
        try {
            Intent intent = systemContext.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) pct = (level * 100) / scale;
                int tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (tempTenths != Integer.MIN_VALUE && tempTenths > -500 && tempTenths < 1500) {
                    tempC = tempTenths / 10f;
                }
                voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL
                        || plugged != 0;
            }
            BatteryManager bm = systemContext.getSystemService(BatteryManager.class);
            if (bm != null) {
                if (pct < 0) {
                    int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                    if (cap >= 0 && cap <= 100) pct = cap;
                }
                currentRaw = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            }
        } catch (Throwable ignored) {
        }
        if (pct < 0) {
            int cap = ProcStatsParser.parseSysfsInt(readSysfsText("/sys/class/power_supply/battery/capacity"), -1);
            if (cap >= 0 && cap <= 100) pct = cap;
        }
        if (!Float.isFinite(tempC)) {
            tempC = ProcStatsParser.parseSysfsTempC(readSysfsText("/sys/class/power_supply/battery/temp"));
        }
        if (voltageMv <= 0) {
            voltageMv = ProcStatsParser.parseSysfsVoltageMv(readSysfsText("/sys/class/power_supply/battery/voltage_now"));
        }
        if (currentRaw == 0 || currentRaw == Integer.MIN_VALUE) {
            currentRaw = ProcStatsParser.parseSysfsInt(readSysfsText("/sys/class/power_supply/battery/current_now"), 0);
        }
        if (!charging) {
            charging = ProcStatsParser.parseSysfsCharging(readSysfsText("/sys/class/power_supply/battery/status"));
        }
        float watts = ProcStatsParser.computePowerWatts(currentRaw, voltageMv);
        return new StageResourceMonitor.DeviceBatteryInfo(pct, tempC, watts, charging);
    }

    private static String readSysfsText(String path) {
        try {
            File file = new File(path);
            if (!file.isFile()) return null;
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
