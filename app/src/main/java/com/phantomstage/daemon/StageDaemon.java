package com.phantomstage.daemon;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.BatteryManager;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import com.phantomstage.model.StageConfig;
import com.phantomstage.model.StageConstants;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Root app_process daemon orchestrating VirtualDisplayPool, task staging
 * (moveRootTaskToDisplay), PARTIAL_WAKE_LOCK, binary preview streaming,
 * and battery/slot watchdogs.
 */
@SuppressLint("PrivateApi")
public final class StageDaemon {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final String APP_PACKAGE = "io.github.linoleic.phantomstage";
    private static final String DAEMON_APK_PATH = resolveApkPath();
    private static final int FLAG_RECEIVER_INCLUDE_BACKGROUND = 0x01000000;
    private static final int MAX_CLIENT_THREADS = 16;

    private final Context systemContext;
    private final PowerManager powerManager;
    private final Object atm;
    private final Method moveRootTaskMethod;
    private final Method getTasksOnDisplayMethod;

    private final AtomicBoolean running = new AtomicBoolean(true);
    private final VirtualDisplayPool displayPool;
    private final FrameCaptureService captureService;
    private final H264PreviewService h264Service;
    private final InputInjectionService inputService;
    private final VirtualDisplayPool.TaskQuery taskQuery = this::queryTasksOnDisplay;

    private volatile LocalServerSocket serverSocket;
    private PowerManager.WakeLock wakeLock;
    private int cachedAppUid = -1;

    private static String resolveApkPath() {
        String cp = System.getenv("CLASSPATH");
        return cp != null ? cp.trim() : "";
    }

    private StageDaemon(Context ctx) throws Exception {
        this.systemContext = ctx;
        DisplayManager displayManager = ctx.getSystemService(DisplayManager.class);
        this.powerManager = ctx.getSystemService(PowerManager.class);

        Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
        this.atm = atmClass.getMethod("getService").invoke(null);
        this.moveRootTaskMethod = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
        this.getTasksOnDisplayMethod = atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class);

        this.displayPool = new VirtualDisplayPool(displayManager, powerManager);
        this.captureService = new FrameCaptureService(displayPool, running);
        this.h264Service = new H264PreviewService(displayPool, running);
        this.inputService = new InputInjectionService(displayPool, running);
        refreshAppUid();
    }

    public static void main(String[] args) throws Exception {
        if (args != null && args.length > 0 && !"--serve".equals(args[0])) {
            String cmd = "--cmd".equals(args[0]) && args.length > 1
                    ? String.join(" ", Arrays.copyOfRange(args, 1, args.length))
                    : String.join(" ", args);
            System.out.println(sendLocalCommand(cmd));
            return;
        }
        Looper.prepareMainLooper();
        Class<?> atClass = Class.forName("android.app.ActivityThread");
        Object at = atClass.getMethod("systemMain").invoke(null);
        Context ctx = (Context) atClass.getMethod("getSystemContext").invoke(at);

        StageDaemon daemon = new StageDaemon(ctx);
        daemon.startWatchdog();
        daemon.serveLoop();
    }

    private void refreshAppUid() {
        try {
            cachedAppUid = systemContext.getPackageManager().getPackageUid(APP_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException ignored) {
            cachedAppUid = -1;
        } catch (Throwable t) {
            Log.w(TAG, "getPackageUid failed: " + t.getMessage());
        }
    }

    private boolean isAuthorizedUid(int uid) {
        if (uid == 0 || uid == Process.SYSTEM_UID || uid == 2000) return true;
        if (cachedAppUid < 0) refreshAppUid();
        return cachedAppUid > 0 && uid == cachedAppUid;
    }

    private static String sendLocalCommand(String cmd) {
        try (LocalSocket sock = new LocalSocket()) {
            sock.connect(new LocalSocketAddress(
                    StageConstants.DAEMON_SOCKET_NAME,
                    LocalSocketAddress.Namespace.ABSTRACT));
            sock.setSoTimeout(3000);
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader reader = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            writer.write(cmd);
            writer.write('\n');
            writer.flush();
            String resp = reader.readLine();
            return resp != null ? resp : errorJson("empty response");
        } catch (Throwable t) {
            return errorJson("connect failed: " + t.getMessage());
        }
    }

    private void startWatchdog() {
        Thread t = new Thread(() -> {
            while (running.get()) {
                try {
                    Thread.sleep(5000L);
                    if (!running.get()) break;
                    StageConfig cfg = readConfig();
                    int pct = readBatteryPercent();
                    if (pct >= 0 && cfg.getMinBatteryPercent() > 0 && pct <= cfg.getMinBatteryPercent()) {
                        if (isBlackoutActiveFromBeacon()) {
                            Log.w(TAG, "Battery " + pct + "% <= min " + cfg.getMinBatteryPercent() + "%, forcing blackout off");
                            sendSystemBroadcast(StageConstants.ACTION_BLACKOUT_OFF, "low_battery");
                        }
                    }
                    displayPool.reapDeadSlots(taskQuery);
                    syncWakeLock();
                } catch (InterruptedException e) {
                    break;
                } catch (Throwable tr) {
                    Log.w(TAG, "Watchdog error: " + tr.getMessage());
                }
            }
        }, "PhantomStage-Watchdog");
        t.setDaemon(true);
        t.start();
    }

    private boolean isBlackoutActiveFromBeacon() {
        try {
            String raw = Settings.Global.getString(systemContext.getContentResolver(), StageConstants.SETTING_BEACON);
            if (raw == null || raw.isEmpty()) return false;
            return new JSONObject(raw).optBoolean("blackoutActive", false);
        } catch (Throwable t) {
            return false;
        }
    }

    private StageConfig readConfig() {
        try {
            String raw = Settings.Global.getString(systemContext.getContentResolver(), StageConstants.SETTING_CONFIG);
            return StageConfig.Companion.fromJson(raw);
        } catch (Throwable t) {
            return new StageConfig();
        }
    }

    private int readBatteryPercent() {
        try {
            Intent intent = systemContext.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) return (level * 100) / scale;
            }
            BatteryManager bm = systemContext.getSystemService(BatteryManager.class);
            if (bm != null) {
                int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (cap >= 0 && cap <= 100) return cap;
            }
            return -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private void serveLoop() throws Exception {
        ThreadPoolExecutor clientPool = new ThreadPoolExecutor(
                2,
                MAX_CLIENT_THREADS,
                30L,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                new ThreadFactory() {
                    private final AtomicInteger tid = new AtomicInteger(1);

                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "PhantomStage-Client-" + tid.getAndIncrement());
                        t.setDaemon(true);
                        return t;
                    }
                }
        );

        LocalServerSocket server = new LocalServerSocket(StageConstants.DAEMON_SOCKET_NAME);
        this.serverSocket = server;
        Log.i(TAG, "StageDaemon listening on @" + StageConstants.DAEMON_SOCKET_NAME + " pid=" + Process.myPid());
        try {
            while (running.get()) {
                final LocalSocket client;
                try {
                    client = server.accept();
                } catch (IOException e) {
                    if (!running.get()) break;
                    throw e;
                }
                try {
                    clientPool.execute(() -> handleClient(client));
                } catch (RejectedExecutionException full) {
                    Log.w(TAG, "Client pool saturated (max=" + MAX_CLIENT_THREADS + "), dropping connection");
                    try {
                        client.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        } finally {
            closeServerQuietly(server);
            clientPool.shutdownNow();
            releaseWakeLock();
            displayPool.shutdown();
        }
    }

    private void closeServerQuietly(LocalServerSocket server) {
        if (server == null) return;
        try {
            server.close();
        } catch (IOException ignored) {
        }
    }

    private void handleClient(LocalSocket client) {
        try (LocalSocket s = client) {
            Credentials cred = s.getPeerCredentials();
            int peerUid = cred != null ? cred.getUid() : -1;
            if (!isAuthorizedUid(peerUid)) {
                Log.w(TAG, "Rejected unauthorized socket peer uid=" + peerUid);
                return;
            }
            InputStream rawIn = new BufferedInputStream(s.getInputStream());
            OutputStream rawOut = s.getOutputStream();
            String line = DaemonCommandParser.readAsciiLine(rawIn, 4096);
            String trimmed = line == null ? "" : line.trim();
            String upper = trimmed.toUpperCase();
            if (upper.startsWith("SNAPSHOT_BIN")) {
                captureService.handleSnapshotBin(trimmed, rawOut);
                return;
            }
            if (upper.startsWith("PREVIEW_STREAM")) {
                captureService.handlePreviewStream(trimmed, rawOut);
                return;
            }
            if (upper.startsWith("PREVIEW_H264")) {
                h264Service.handleH264Stream(trimmed, rawOut);
                return;
            }
            if (upper.startsWith("INPUT_STREAM")) {
                inputService.handleInputStream(trimmed, rawIn);
                return;
            }
            String resp = handleCommand(trimmed);
            byte[] respBytes = (resp + "\n").getBytes(StandardCharsets.UTF_8);
            rawOut.write(respBytes);
            rawOut.flush();
        } catch (Throwable t) {
            Log.w(TAG, "Client error: " + t.getMessage());
        }
    }

    private String handleCommand(String cmdLine) {
        try {
            if (cmdLine.isEmpty()) return errorJson("empty command");
            String[] parts = cmdLine.split("\\s+", 3);
            String op = parts[0].toUpperCase();
            switch (op) {
                case "PING":
                    return new JSONObject()
                            .put("ok", true)
                            .put("pid", Process.myPid())
                            .put("apkPath", DAEMON_APK_PATH)
                            .toString();
                case "STATUS":
                    return buildStatusJson().toString();
                case "ENSURE_VD": {
                    StageConfig cfg = readConfig();
                    int id = displayPool.ensureVirtualDisplayForConfig(cfg, taskQuery);
                    return buildStatusJson().put("vdId", id).toString();
                }
                case "RELEASE_VD":
                    unstageAllTasks();
                    displayPool.releaseAll();
                    releaseWakeLock();
                    return buildStatusJson().toString();
                case "STAGE_TOP": {
                    int id = stageTopTaskOnDisplay0();
                    return buildStatusJson().put("stagedTaskId", id).toString();
                }
                case "STAGE_PKG": {
                    if (parts.length < 2) return errorJson("missing package");
                    int id = stagePackage(parts[1]);
                    return buildStatusJson().put("stagedTaskId", id).toString();
                }
                case "STAGE_TASK": {
                    if (parts.length < 2) return errorJson("missing taskId");
                    int tid = Integer.parseInt(parts[1]);
                    int id = stageTask(tid);
                    return buildStatusJson().put("stagedTaskId", id).toString();
                }
                case "UNSTAGE": {
                    if (parts.length < 2) return errorJson("missing taskId");
                    int tid = Integer.parseInt(parts[1]);
                    unstageTask(tid);
                    return buildStatusJson().toString();
                }
                case "UNSTAGE_ALL":
                    unstageAllTasks();
                    return buildStatusJson().toString();
                case "REAP": {
                    int tid = parts.length >= 2 ? Integer.parseInt(parts[1]) : -1;
                    displayPool.reapReturnedTaskSlot(tid, taskQuery);
                    syncWakeLock();
                    return buildStatusJson().toString();
                }
                case "BLACKOUT": {
                    String mode = parts.length >= 2 ? parts[1].toLowerCase() : "toggle";
                    String action = "on".equals(mode)
                            ? StageConstants.ACTION_BLACKOUT_ON
                            : ("off".equals(mode) ? StageConstants.ACTION_BLACKOUT_OFF : StageConstants.ACTION_BLACKOUT_TOGGLE);
                    sendSystemBroadcast(action, "daemon_cmd");
                    return new JSONObject().put("ok", true).put("action", action).toString();
                }
                case "PREVIEW":
                    return buildPreviewJson().toString();
                case "INPUT_TAP": {
                    DaemonCommandParser.InputTapRequest req = DaemonCommandParser.parseInputTap(cmdLine);
                    if (req == null) return errorJson("invalid INPUT_TAP args");
                    boolean injected = inputService.injectTap(req.displayId, req.x, req.y);
                    return new JSONObject().put("ok", true).put("injected", injected).toString();
                }
                case "INPUT_KEY": {
                    DaemonCommandParser.InputKeyRequest req = DaemonCommandParser.parseInputKey(cmdLine);
                    if (req == null) return errorJson("invalid INPUT_KEY args");
                    boolean injected = inputService.injectKey(req.displayId, req.keyCode);
                    return new JSONObject().put("ok", true).put("injected", injected).toString();
                }
                case "ROTATE_VD": {
                    if (parts.length < 2) return errorJson("missing displayId");
                    int did = Integer.parseInt(parts[1]);
                    int rot = displayPool.toggleDisplayRotation(did);
                    return new JSONObject().put("ok", rot >= 0).put("displayId", did).put("rotation", rot).toString();
                }
                case "SHUTDOWN":
                    unstageAllTasks();
                    displayPool.releaseAll();
                    releaseWakeLock();
                    running.set(false);
                    closeServerQuietly(serverSocket);
                    return new JSONObject().put("ok", true).toString();
                default:
                    return errorJson("unknown command: " + op);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Command failed: " + cmdLine, t);
            return errorJson(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private int stageTopTaskOnDisplay0() throws Exception {
        List<TaskSummary> tasks = queryTasksOnDisplay(0);
        for (TaskSummary t : tasks) {
            if (!t.isHome && !APP_PACKAGE.equals(t.packageName) && !"com.android.systemui".equals(t.packageName)) {
                return stageTask(t.taskId);
            }
        }
        return -1;
    }

    private int stagePackage(String pkg) throws Exception {
        List<TaskSummary> tasks = queryTasksOnDisplay(0);
        for (TaskSummary t : tasks) {
            if (pkg.equals(t.packageName)) {
                return stageTask(t.taskId);
            }
        }
        for (VirtualDisplayPool.StageSlot slot : displayPool.snapshotSlots()) {
            for (TaskSummary t : queryTasksOnDisplay(slot.displayId)) {
                if (pkg.equals(t.packageName)) {
                    syncWakeLock();
                    return t.taskId;
                }
            }
        }
        return -1;
    }

    private int stageTask(int taskId) throws Exception {
        StageConfig cfg = readConfig();
        Boolean preferLandscape = null;
        try {
            for (TaskSummary t : queryTasksOnDisplay(0)) {
                if (t.taskId == taskId) {
                    preferLandscape = t.isLandscape;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        int targetVd = displayPool.allocateSlotForTask(taskId, cfg, preferLandscape, taskQuery);
        moveRootTaskMethod.invoke(atm, taskId, targetVd);
        syncWakeLock();
        Log.i(TAG, "Staged task #" + taskId + " -> D#" + targetVd + " (preferLand=" + preferLandscape + ", active VDs=" + displayPool.snapshotSlots().size() + ")");
        return taskId;
    }

    private void unstageTask(int taskId) throws Exception {
        moveRootTaskMethod.invoke(atm, taskId, 0);
        for (VirtualDisplayPool.StageSlot slot : displayPool.snapshotSlots()) {
            boolean empty = false;
            try {
                empty = queryTasksOnDisplay(slot.displayId).isEmpty();
            } catch (Throwable ignored) {
            }
            if (slot.ownerTaskId == taskId || (slot.ownerTaskId > 0 && empty)) {
                displayPool.releaseSlotIfPresent(slot.displayId);
            }
        }
        syncWakeLock();
        Log.i(TAG, "Unstaged task #" + taskId + " -> D#0");
    }

    private void unstageAllTasks() {
        for (VirtualDisplayPool.StageSlot slot : displayPool.snapshotSlots()) {
            try {
                List<TaskSummary> staged = queryTasksOnDisplay(slot.displayId);
                for (TaskSummary t : staged) {
                    try {
                        moveRootTaskMethod.invoke(atm, t.taskId, 0);
                    } catch (Throwable tr) {
                        Log.w(TAG, "Failed to move task #" + t.taskId + " back: " + tr.getMessage());
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "unstageAllTasks err on D#" + slot.displayId + ": " + t.getMessage());
            }
            displayPool.releaseSlotIfPresent(slot.displayId);
        }
        syncWakeLock();
    }

    private void syncWakeLock() {
        boolean need = false;
        for (VirtualDisplayPool.StageSlot slot : displayPool.snapshotSlots()) {
            try {
                if (!queryTasksOnDisplay(slot.displayId).isEmpty()) {
                    need = true;
                    break;
                }
            } catch (Throwable ignored) {
            }
        }
        if (!need) {
            need = isBlackoutActiveFromBeacon();
        }
        if (need) {
            acquireWakeLock();
        } else {
            releaseWakeLock();
        }
    }

    private synchronized void acquireWakeLock() {
        if (wakeLock == null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhantomStage:StageWake");
            wakeLock.setReferenceCounted(false);
        }
        if (!wakeLock.isHeld()) {
            wakeLock.acquire();
        }
    }

    private synchronized void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (Throwable ignored) {
            }
        }
    }

    @SuppressLint("WrongConstant")
    private void sendSystemBroadcast(String action, String reason) {
        Intent intent = new Intent(action);
        intent.putExtra(StageConstants.EXTRA_REASON, reason);
        intent.addFlags(FLAG_RECEIVER_INCLUDE_BACKGROUND);
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            android.os.Bundle opts = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
            systemContext.sendBroadcast(intent, null, opts);
        } else {
            systemContext.sendBroadcast(intent);
        }
    }

    private JSONObject buildStatusJson() throws Exception {
        displayPool.reapDeadSlots(taskQuery);
        List<VirtualDisplayPool.StageSlot> activeSlots = displayPool.snapshotSlots();
        JSONArray vdIdsArr = new JSONArray();
        List<TaskSummary> staged = new ArrayList<>();
        int primaryVd = -1;
        for (VirtualDisplayPool.StageSlot slot : activeSlots) {
            if (primaryVd < 0) primaryVd = slot.displayId;
            vdIdsArr.put(slot.displayId);
            long sf = slot.frameCount.get();
            for (TaskSummary t : queryTasksOnDisplay(slot.displayId)) {
                t.slotFrames = sf;
                staged.add(t);
            }
        }
        List<TaskSummary> d0 = queryTasksOnDisplay(0);
        return new JSONObject()
                .put("ok", true)
                .put("pid", Process.myPid())
                .put("vdId", primaryVd)
                .put("vdIds", vdIdsArr)
                .put("vdCount", activeSlots.size())
                .put("frameCount", displayPool.getTotalFrameCount())
                .put("lastFrameMs", displayPool.getLastFrameMs())
                .put("wakeLockHeld", wakeLock != null && wakeLock.isHeld())
                .put("batteryPercent", readBatteryPercent())
                .put("inputReady", inputService.isReady())
                .put("inputBackend", inputService.getBackendName())
                .put("stagedTasks", toJsonArray(staged))
                .put("display0Tasks", toJsonArray(d0));
    }

    private JSONObject buildPreviewJson() throws Exception {
        List<VirtualDisplayPool.StageSlot> activeSlots = displayPool.snapshotSlots();
        int primaryVd = activeSlots.isEmpty() ? -1 : activeSlots.get(0).displayId;
        return new JSONObject()
                .put("ok", true)
                .put("vdId", primaryVd)
                .put("vdCount", activeSlots.size())
                .put("frameCount", displayPool.getTotalFrameCount());
    }

    private JSONArray toJsonArray(List<TaskSummary> tasks) throws Exception {
        JSONArray arr = new JSONArray();
        for (TaskSummary t : tasks) {
            arr.put(new JSONObject()
                    .put("taskId", t.taskId)
                    .put("packageName", t.packageName)
                    .put("topActivity", t.topActivity)
                    .put("displayId", t.displayId)
                    .put("userId", t.userId)
                    .put("visible", t.visible)
                    .put("isRunning", t.isRunning)
                    .put("slotFrames", t.slotFrames));
        }
        return arr;
    }

    private List<TaskSummary> queryTasksOnDisplay(int displayId) throws Exception {
        List<?> raw = (List<?>) getTasksOnDisplayMethod.invoke(atm, displayId);
        List<TaskSummary> out = new ArrayList<>();
        if (raw == null) return out;
        for (Object obj : raw) {
            Class<?> c = obj.getClass();
            int taskId = c.getField("taskId").getInt(obj);
            int dId = c.getField("displayId").getInt(obj);
            int userId = 0;
            try {
                userId = c.getField("userId").getInt(obj);
            } catch (Throwable ignored) {
            }
            boolean visible = c.getField("visible").getBoolean(obj);
            boolean isRunning = c.getField("isRunning").getBoolean(obj);
            Object top = c.getField("topActivity").get(obj);
            String topStr = top != null ? top.toString() : "";
            String pkg = "";
            if (top != null) {
                pkg = (String) top.getClass().getMethod("getPackageName").invoke(top);
            }
            boolean isHome = false;
            Boolean isLandscape = null;
            try {
                Object cfg = c.getField("configuration").get(obj);
                int orient = cfg.getClass().getField("orientation").getInt(cfg);
                if (orient == 2) {
                    isLandscape = Boolean.TRUE;
                } else if (orient == 1) {
                    isLandscape = Boolean.FALSE;
                }
                Object winCfg = cfg.getClass().getField("windowConfiguration").get(cfg);
                int actType = (int) winCfg.getClass().getMethod("getActivityType").invoke(winCfg);
                isHome = (actType == 2 || actType == 3); // ACTIVITY_TYPE_HOME or RECENTS
                if (isLandscape == null) {
                    android.graphics.Rect bounds = (android.graphics.Rect) winCfg.getClass().getMethod("getBounds").invoke(winCfg);
                    if (bounds != null && !bounds.isEmpty()) {
                        isLandscape = bounds.width() > bounds.height();
                    }
                }
            } catch (Throwable ignored) {
            }
            if (!pkg.isEmpty()) {
                out.add(new TaskSummary(taskId, pkg, topStr, dId, userId, visible, isRunning, isHome, isLandscape));
            }
        }
        return out;
    }

    private static String errorJson(String msg) {
        try {
            return new JSONObject().put("ok", false).put("error", msg).toString();
        } catch (Throwable t) {
            return "{\"ok\":false,\"error\":\"json\"}";
        }
    }

    static final class TaskSummary {
        final int taskId;
        final String packageName;
        final String topActivity;
        final int displayId;
        final int userId;
        final boolean visible;
        final boolean isRunning;
        final boolean isHome;
        final Boolean isLandscape;
        long slotFrames = 0L;

        TaskSummary(int taskId, String packageName, String topActivity, int displayId, int userId, boolean visible, boolean isRunning, boolean isHome, Boolean isLandscape) {
            this.taskId = taskId;
            this.packageName = packageName;
            this.topActivity = topActivity;
            this.displayId = displayId;
            this.userId = userId;
            this.visible = visible;
            this.isRunning = isRunning;
            this.isHome = isHome;
            this.isLandscape = isLandscape;
        }
    }
}
