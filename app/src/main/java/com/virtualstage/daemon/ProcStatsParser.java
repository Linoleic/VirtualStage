package com.virtualstage.daemon;

/**
 * Pure-JVM parsers and metric calculators for `/proc` and battery sysfs/intent telemetry.
 */
final class ProcStatsParser {
    private static final int OP_USER_HZ = 100;

    static final class ProcStatusInfo {
        final int uid;
        final long vmRssKb;

        ProcStatusInfo(int uid, long vmRssKb) {
            this.uid = uid;
            this.vmRssKb = vmRssKb;
        }
    }

    private ProcStatsParser() {
    }

    /**
     * Parses `utime + stime` (in clock ticks) from a single `/proc/<pid>/stat` line.
     * Uses {@code lastIndexOf(')')} so process names containing spaces or parentheses parse safely.
     */
    static long parseProcStatCpuTicks(String statLine) {
        if (statLine == null || statLine.isEmpty()) return -1L;
        int closeParen = statLine.lastIndexOf(')');
        if (closeParen < 0 || closeParen + 1 >= statLine.length()) return -1L;
        String rest = statLine.substring(closeParen + 1).trim();
        if (rest.isEmpty()) return -1L;
        String[] fields = rest.split("\\s+");
        // After `)`: index 0=state, 11=utime, 12=stime
        if (fields.length <= 12) return -1L;
        try {
            long utime = Long.parseLong(fields[11]);
            long stime = Long.parseLong(fields[12]);
            if (utime < 0 || stime < 0) return -1L;
            return utime + stime;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /**
     * Parses total CPU ticks across all cores from the first `cpu ...` line of `/proc/stat`.
     */
    static long parseTotalCpuTicks(String procStatFirstLine) {
        if (procStatFirstLine == null) return -1L;
        String trimmed = procStatFirstLine.trim();
        if (!trimmed.startsWith("cpu")) return -1L;
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 5) return -1L;
        long sum = 0L;
        for (int i = 1; i < parts.length; i++) {
            try {
                long v = Long.parseLong(parts[i]);
                if (v >= 0) sum += v;
            } catch (NumberFormatException ignored) {
            }
        }
        return sum > 0L ? sum : -1L;
    }

    static float computeCpuPercent(long deltaProcTicks, long deltaTotalTicks) {
        if (deltaTotalTicks <= 0L || deltaProcTicks < 0L) return -1f;
        float pct = (deltaProcTicks * 100f) / deltaTotalTicks;
        if (!Float.isFinite(pct)) return -1f;
        return Math.max(0f, Math.min(100f, pct));
    }

    static ProcStatusInfo parseProcStatusUidAndRss(String statusContent) {
        if (statusContent == null || statusContent.isEmpty()) return new ProcStatusInfo(-1, -1L);
        int uid = -1;
        long vmRssKb = -1L;
        String[] lines = statusContent.split("\\r?\\n");
        for (String line : lines) {
            if (line.startsWith("Uid:")) {
                String[] parts = line.substring(4).trim().split("\\s+");
                if (parts.length > 0) {
                    try {
                        uid = Integer.parseInt(parts[0]);
                    } catch (NumberFormatException ignored) {
                    }
                }
            } else if (line.startsWith("VmRSS:")) {
                vmRssKb = parseKbValue(line.substring(6));
            }
            if (uid >= 0 && vmRssKb >= 0L) break;
        }
        return new ProcStatusInfo(uid, vmRssKb);
    }

    static long parseSmapsRollupPssKb(String smapsContent) {
        if (smapsContent == null || smapsContent.isEmpty()) return -1L;
        String[] lines = smapsContent.split("\\r?\\n");
        for (String line : lines) {
            if (line.startsWith("Pss:")) {
                return parseKbValue(line.substring(4));
            }
        }
        return -1L;
    }

    private static long parseKbValue(String raw) {
        if (raw == null) return -1L;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return -1L;
        String[] parts = trimmed.split("\\s+");
        if (parts.length == 0) return -1L;
        try {
            long val = Long.parseLong(parts[0]);
            return val >= 0L ? val : -1L;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    static float computeFps(long deltaFrames, long deltaMs) {
        if (deltaMs <= 0L || deltaFrames < 0L) return -1f;
        float fps = (deltaFrames * 1000f) / deltaMs;
        if (!Float.isFinite(fps)) return -1f;
        return Math.max(0f, Math.min(120f, fps));
    }

    static float computePowerWatts(int currentRaw, int voltageMv) {
        if (voltageMv <= 0 || currentRaw == 0 || currentRaw == Integer.MIN_VALUE) {
            return Float.NaN;
        }
        double absCurrent = Math.abs((double) currentRaw);
        // Android BatteryManager reports µA on most devices, though some kernels expose mA.
        double amps = absCurrent > 10_000.0 ? absCurrent / 1_000_000.0 : absCurrent / 1_000.0;
        double volts = voltageMv / 1000.0;
        float watts = (float) (amps * volts);
        return Float.isFinite(watts) ? watts : Float.NaN;
    }

    static float parseSysfsTempC(String raw) {
        int val = parseSysfsInt(raw, Integer.MIN_VALUE);
        if (val == Integer.MIN_VALUE) return Float.NaN;
        float c = Math.abs(val) > 100 ? val / 10f : (float) val;
        return (c >= -50f && c <= 150f) ? c : Float.NaN;
    }

    static int parseSysfsVoltageMv(String raw) {
        int val = parseSysfsInt(raw, -1);
        if (val <= 0) return 0;
        return val > 100_000 ? val / 1000 : val;
    }

    static int parseSysfsInt(String raw, int fallback) {
        if (raw == null) return fallback;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return fallback;
        try {
            return Integer.parseInt(trimmed);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static boolean parseSysfsCharging(String raw) {
        if (raw == null) return false;
        String trimmed = raw.trim().toLowerCase(java.util.Locale.US);
        return "charging".equals(trimmed) || "full".equals(trimmed);
    }

    static int getUserHzFallback() {
        return OP_USER_HZ;
    }
}
