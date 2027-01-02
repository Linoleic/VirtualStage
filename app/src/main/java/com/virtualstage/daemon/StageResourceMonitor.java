package com.virtualstage.daemon;

import android.net.TrafficStats;
import android.util.Log;
import com.virtualstage.model.StageConstants;
import com.virtualstage.model.StageSessionRecord;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Samples per-staged-app CPU, PSS memory, VirtualDisplay FPS, UID network bytes,
 * and device battery/thermal telemetry, and persists compact session summaries.
 */
final class StageResourceMonitor {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final String HISTORY_PATH = "/data/local/tmp/virtualstage_sessions.json";
    private static final int MAX_HISTORY = 50;
    private static final long MIN_UI_SAMPLE_MS = 2000L;
    private static final long MIN_BG_SAMPLE_MS = 10_000L;

    static final class TaskSampleInput {
        final int taskId;
        final String packageName;
        final int userId;
        final int uid;
        final long slotFrames;
        final boolean muted;

        TaskSampleInput(int taskId, String packageName, int userId, int uid, long slotFrames, boolean muted) {
            this.taskId = taskId;
            this.packageName = packageName;
            this.userId = userId;
            this.uid = uid;
            this.slotFrames = slotFrames;
            this.muted = muted;
        }
    }

    static final class DeviceBatteryInfo {
        final int percent;
        final float tempC;
        final float powerWatts;
        final boolean charging;

        DeviceBatteryInfo(int percent, float tempC, float powerWatts, boolean charging) {
            this.percent = percent;
            this.tempC = tempC;
            this.powerWatts = powerWatts;
            this.charging = charging;
        }
    }

    private static final class ActiveSession {
        final String id;
        final int taskId;
        final String packageName;
        final int userId;
        final int uid;
        final long startTimeMs;
        final int startBatteryPercent;
        final long startRxBytes;
        final long startTxBytes;

        long lastRxBytes;
        long lastTxBytes;
        long lastFrames;
        long lastSampleMs = 0L;

        int pidCount = 0;
        float lastCpuPercent = -1f;
        long lastMemoryPssKb = -1L;
        float lastFps = -1f;
        boolean currentMuted = false;
        boolean wasMuted = false;

        float peakBatteryTempC = Float.NaN;
        double cpuSum = 0.0;
        int cpuSamples = 0;
        float peakCpuPercent = -1f;
        long memSumKb = 0L;
        int memSamples = 0;
        long peakMemoryPssKb = -1L;
        double fpsSum = 0.0;
        int fpsSamples = 0;

        ActiveSession(
                int taskId,
                String packageName,
                int userId,
                int uid,
                long nowMs,
                int batteryPercent,
                float batteryTempC,
                long slotFrames,
                long rxBytes,
                long txBytes,
                boolean muted
        ) {
            this.id = taskId + "_" + nowMs;
            this.taskId = taskId;
            this.packageName = packageName;
            this.userId = userId;
            this.uid = uid;
            this.startTimeMs = nowMs;
            this.startBatteryPercent = batteryPercent;
            this.startRxBytes = Math.max(0L, rxBytes);
            this.startTxBytes = Math.max(0L, txBytes);
            this.lastRxBytes = this.startRxBytes;
            this.lastTxBytes = this.startTxBytes;
            this.lastFrames = Math.max(0L, slotFrames);
            this.currentMuted = muted;
            this.wasMuted = muted;
            if (Float.isFinite(batteryTempC)) {
                this.peakBatteryTempC = batteryTempC;
            }
        }
    }

    interface Clock {
        long nowMs();
    }

    private final String historyPath;
    private final Clock clock;
    private final Map<Integer, ActiveSession> activeSessions = new HashMap<>();
    private final LinkedList<StageSessionRecord> history = new LinkedList<>();
    private long historyRevision = 1L;
    private long lastSampleMs = 0L;
    private long prevTotalCpuTicks = -1L;
    private final Map<Integer, Long> prevUidCpuTicks = new HashMap<>();

    StageResourceMonitor() {
        this(HISTORY_PATH, System::currentTimeMillis);
    }

    StageResourceMonitor(String historyPath) {
        this(historyPath, System::currentTimeMillis);
    }

    StageResourceMonitor(String historyPath, Clock clock) {
        this.historyPath = (historyPath != null && !historyPath.isEmpty()) ? historyPath : HISTORY_PATH;
        this.clock = clock != null ? clock : System::currentTimeMillis;
        loadHistoryLocked();
    }

    synchronized void sampleAndReconcile(
            List<TaskSampleInput> staged,
            Set<Integer> display0TaskIds,
            DeviceBatteryInfo battery,
            boolean forceSample,
            String explicitEndReason
    ) {
        long now = clock.nowMs();
        Map<Integer, TaskSampleInput> stagedById = new HashMap<>(staged.size());
        for (TaskSampleInput input : staged) {
            stagedById.put(input.taskId, input);
        }

        // 1. Finalize tasks that left VirtualDisplays
        boolean historyChanged = false;
        Iterator<Map.Entry<Integer, ActiveSession>> it = activeSessions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, ActiveSession> entry = it.next();
            int tid = entry.getKey();
            if (!stagedById.containsKey(tid)) {
                ActiveSession session = entry.getValue();
                it.remove();
                String reason = explicitEndReason;
                if (reason == null || reason.isEmpty()) {
                    reason = display0TaskIds.contains(tid) ? "returned" : "exited";
                }
                if (finalizeSessionLocked(session, now, battery, reason)) {
                    historyChanged = true;
                }
            }
        }
        if (historyChanged) {
            saveHistoryLocked();
        }

        // 2. Register newly staged tasks
        for (TaskSampleInput input : staged) {
            ActiveSession existing = activeSessions.get(input.taskId);
            if (existing == null || !existing.packageName.equals(input.packageName)) {
                long rx = readUidRxBytes(input.uid);
                long tx = readUidTxBytes(input.uid);
                ActiveSession created = new ActiveSession(
                        input.taskId,
                        input.packageName,
                        input.userId,
                        input.uid,
                        now,
                        battery.percent,
                        battery.tempC,
                        input.slotFrames,
                        rx,
                        tx,
                        input.muted
                );
                activeSessions.put(input.taskId, created);
            } else {
                existing.currentMuted = input.muted;
                if (input.muted) existing.wasMuted = true;
                if (Float.isFinite(battery.tempC) && (!Float.isFinite(existing.peakBatteryTempC) || battery.tempC > existing.peakBatteryTempC)) {
                    existing.peakBatteryTempC = battery.tempC;
                }
            }
        }

        // 3. Zero /proc overhead when nothing is staged
        if (staged.isEmpty()) {
            prevTotalCpuTicks = -1L;
            prevUidCpuTicks.clear();
            return;
        }

        long minInterval = forceSample ? MIN_UI_SAMPLE_MS : MIN_BG_SAMPLE_MS;
        if (lastSampleMs > 0L && (now - lastSampleMs) < minInterval) {
            return;
        }

        // 4. Sample /proc and TrafficStats for active UIDs
        Set<Integer> targetUids = new HashSet<>();
        for (TaskSampleInput input : staged) {
            if (input.uid > 0) targetUids.add(input.uid);
        }

        long totalCpuTicks = readTotalCpuTicks();
        Map<Integer, Long> uidCpuTicks = new HashMap<>();
        Map<Integer, Long> uidPssKb = new HashMap<>();
        Map<Integer, Integer> uidPidCounts = new HashMap<>();
        if (!targetUids.isEmpty()) {
            scanProcForUids(targetUids, uidCpuTicks, uidPssKb, uidPidCounts);
        }

        long deltaTotalTicks = (prevTotalCpuTicks > 0L && totalCpuTicks > prevTotalCpuTicks)
                ? (totalCpuTicks - prevTotalCpuTicks)
                : -1L;

        for (TaskSampleInput input : staged) {
            ActiveSession session = activeSessions.get(input.taskId);
            if (session == null) continue;

            int uid = input.uid;
            session.pidCount = uid > 0 ? uidPidCounts.getOrDefault(uid, 0) : 0;

            if (uid > 0 && deltaTotalTicks > 0L && uidCpuTicks.containsKey(uid) && prevUidCpuTicks.containsKey(uid)) {
                long cur = uidCpuTicks.get(uid);
                long prev = prevUidCpuTicks.get(uid);
                float cpu = ProcStatsParser.computeCpuPercent(cur - prev, deltaTotalTicks);
                if (cpu >= 0f) {
                    session.lastCpuPercent = cpu;
                    session.cpuSum += cpu;
                    session.cpuSamples++;
                    if (cpu > session.peakCpuPercent) session.peakCpuPercent = cpu;
                }
            }

            if (uid > 0 && uidPssKb.containsKey(uid)) {
                long pss = uidPssKb.get(uid);
                if (pss >= 0L) {
                    session.lastMemoryPssKb = pss;
                    session.memSumKb += pss;
                    session.memSamples++;
                    if (pss > session.peakMemoryPssKb) session.peakMemoryPssKb = pss;
                }
            }

            if (session.lastSampleMs > 0L) {
                float fps = ProcStatsParser.computeFps(input.slotFrames - session.lastFrames, now - session.lastSampleMs);
                if (fps >= 0f) {
                    session.lastFps = fps;
                    session.fpsSum += fps;
                    session.fpsSamples++;
                }
            }
            session.lastFrames = Math.max(0L, input.slotFrames);
            session.lastSampleMs = now;

            if (uid > 0) {
                long rx = readUidRxBytes(uid);
                long tx = readUidTxBytes(uid);
                if (rx >= session.startRxBytes) session.lastRxBytes = rx;
                if (tx >= session.startTxBytes) session.lastTxBytes = tx;
            }
        }

        prevTotalCpuTicks = totalCpuTicks;
        prevUidCpuTicks.clear();
        prevUidCpuTicks.putAll(uidCpuTicks);
        lastSampleMs = now;
    }

    synchronized void finalizeAllSessions(DeviceBatteryInfo battery, String reason) {
        if (activeSessions.isEmpty()) return;
        long now = clock.nowMs();
        boolean changed = false;
        for (ActiveSession session : new ArrayList<>(activeSessions.values())) {
            if (finalizeSessionLocked(session, now, battery, reason)) {
                changed = true;
            }
        }
        activeSessions.clear();
        prevTotalCpuTicks = -1L;
        prevUidCpuTicks.clear();
        if (changed) {
            saveHistoryLocked();
        }
    }

    synchronized JSONObject toMetricsJson(int taskId, boolean mutedFallback) {
        JSONObject obj = new JSONObject();
        ActiveSession session = activeSessions.get(taskId);
        long now = clock.nowMs();
        try {
            if (session == null) {
                obj.put("muted", mutedFallback);
                return obj;
            }
            obj.put("uid", session.uid);
            obj.put("pidCount", session.pidCount);
            obj.put("cpuPercent", session.lastCpuPercent);
            obj.put("memoryPssKb", session.lastMemoryPssKb);
            obj.put("fps", session.lastFps);
            obj.put("rxBytes", Math.max(0L, session.lastRxBytes - session.startRxBytes));
            obj.put("txBytes", Math.max(0L, session.lastTxBytes - session.startTxBytes));
            obj.put("sessionDurationSec", Math.max(0L, (now - session.startTimeMs) / 1000L));
            obj.put("muted", session.currentMuted);
        } catch (Throwable ignored) {
        }
        return obj;
    }

    synchronized JSONObject buildHistoryJson() {
        JSONObject root = new JSONObject();
        JSONArray arr = new JSONArray();
        for (StageSessionRecord rec : history) {
            arr.put(rec.toJson());
        }
        try {
            root.put("ok", true);
            root.put("historyRevision", historyRevision);
            root.put("sessions", arr);
        } catch (Throwable ignored) {
        }
        return root;
    }

    synchronized void clearHistory() {
        history.clear();
        historyRevision++;
        saveHistoryLocked();
    }

    synchronized int getHistoryCount() {
        return history.size();
    }

    synchronized long getHistoryRevision() {
        return historyRevision;
    }

    private boolean finalizeSessionLocked(ActiveSession s, long endMs, DeviceBatteryInfo bat, String reason) {
        long durationSec = Math.max(0L, (endMs - s.startTimeMs) / 1000L);
        if (durationSec < 1L && s.cpuSamples == 0) {
            return false;
        }
        float avgCpu = s.cpuSamples > 0 ? (float) (s.cpuSum / s.cpuSamples) : -1f;
        long avgMem = s.memSamples > 0 ? (s.memSumKb / s.memSamples) : -1L;
        float avgFps = s.fpsSamples > 0 ? (float) (s.fpsSum / s.fpsSamples) : -1f;
        long rxDelta = Math.max(0L, s.lastRxBytes - s.startRxBytes);
        long txDelta = Math.max(0L, s.lastTxBytes - s.startTxBytes);

        StageSessionRecord record = new StageSessionRecord(
                s.id,
                s.packageName,
                s.userId,
                s.startTimeMs,
                endMs,
                durationSec,
                reason,
                s.startBatteryPercent,
                bat.percent,
                s.peakBatteryTempC,
                avgCpu,
                s.peakCpuPercent,
                avgMem,
                s.peakMemoryPssKb,
                avgFps,
                rxDelta,
                txDelta,
                s.wasMuted
        );
        history.addFirst(record);
        while (history.size() > MAX_HISTORY) {
            history.removeLast();
        }
        historyRevision++;
        return true;
    }

    private void loadHistoryLocked() {
        try {
            File file = new File(historyPath);
            if (!file.isFile()) return;
            String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            List<StageSessionRecord> loaded = StageSessionRecord.Companion.listFromJson(raw);
            history.clear();
            for (int i = 0; i < loaded.size() && i < MAX_HISTORY; i++) {
                history.addLast(loaded.get(i));
            }
            if (!history.isEmpty()) {
                historyRevision++;
            }
        } catch (Throwable t) {
            try {
                Log.w(TAG, "loadHistory failed: " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
    }

    private void saveHistoryLocked() {
        try {
            File target = new File(historyPath);
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            JSONArray arr = new JSONArray();
            for (StageSessionRecord rec : history) {
                arr.put(rec.toJson());
            }
            File tmp = new File(historyPath + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!tmp.renameTo(target)) {
                Files.write(target.toPath(), arr.toString().getBytes(StandardCharsets.UTF_8));
                tmp.delete();
            }
        } catch (Throwable t) {
            try {
                Log.w(TAG, "saveHistory failed: " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
    }

    private static long readTotalCpuTicks() {
        try {
            List<String> lines = Files.readAllLines(new File("/proc/stat").toPath(), StandardCharsets.UTF_8);
            if (lines.isEmpty()) return -1L;
            return ProcStatsParser.parseTotalCpuTicks(lines.get(0));
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static void scanProcForUids(
            Set<Integer> targetUids,
            Map<Integer, Long> outCpuTicks,
            Map<Integer, Long> outPssKb,
            Map<Integer, Integer> outPidCounts
    ) {
        File procDir = new File("/proc");
        File[] entries = procDir.listFiles();
        if (entries == null) return;
        for (File entry : entries) {
            String name = entry.getName();
            if (!isNumericPid(name)) continue;
            String status = readFileUtf8(new File(entry, "status"));
            if (status == null) continue;
            ProcStatsParser.ProcStatusInfo info = ProcStatsParser.parseProcStatusUidAndRss(status);
            if (info.uid <= 0 || !targetUids.contains(info.uid)) continue;

            outPidCounts.put(info.uid, outPidCounts.getOrDefault(info.uid, 0) + 1);

            String statLine = readFileUtf8(new File(entry, "stat"));
            long ticks = ProcStatsParser.parseProcStatCpuTicks(statLine);
            if (ticks >= 0L) {
                outCpuTicks.put(info.uid, outCpuTicks.getOrDefault(info.uid, 0L) + ticks);
            }

            long pss = ProcStatsParser.parseSmapsRollupPssKb(readFileUtf8(new File(entry, "smaps_rollup")));
            if (pss < 0L) pss = info.vmRssKb;
            if (pss >= 0L) {
                outPssKb.put(info.uid, outPssKb.getOrDefault(info.uid, 0L) + pss);
            }
        }
    }

    private static boolean isNumericPid(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static String readFileUtf8(File file) {
        try {
            if (!file.isFile()) return null;
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long readUidRxBytes(int uid) {
        if (uid <= 0) return 0L;
        try {
            long val = TrafficStats.getUidRxBytes(uid);
            return val >= 0L ? val : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static long readUidTxBytes(int uid) {
        if (uid <= 0) return 0L;
        try {
            long val = TrafficStats.getUidTxBytes(uid);
            return val >= 0L ? val : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }
}
