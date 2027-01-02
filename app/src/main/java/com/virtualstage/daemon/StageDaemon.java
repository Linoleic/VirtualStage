package com.virtualstage.daemon;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.util.Log;
import android.view.Surface;
import com.virtualstage.model.AppAutomationConfig;
import com.virtualstage.model.StageConfig;
import com.virtualstage.model.StageConstants;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Orchestrates VirtualDisplayPool, TaskMigrationController, preview streaming,
 * DirectSurfaceBridge, VirtualAdbServer, resource/mute reconciliation, and watchdogs
 * for both Root app_process and Shizuku UserService backends.
 */
@SuppressLint("PrivateApi")
public final class StageDaemon {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final String APP_PACKAGE = "io.github.linoleic.virtualstage";
    private static final String DAEMON_APK_PATH = resolveApkPath();
    private static final int FLAG_RECEIVER_INCLUDE_BACKGROUND = 0x01000000;

    private final Context systemContext;
    private final boolean shizukuMode;
    private final PowerManager powerManager;

    private final AtomicBoolean running = new AtomicBoolean(true);
    private final VirtualDisplayPool displayPool;
    private final FrameCaptureService captureService;
    private final H264PreviewService h264Service;
    private final DirectSurfaceBridge directSurfaceBridge;
    private final InputInjectionService inputService;
    private final DaemonSettingsBridge settingsBridge;
    private final StagedAudioMuteManager muteManager;
    private final StageResourceMonitor resourceMonitor;
    private final TaskMigrationController taskController;
    private final VirtualAdbBridgeManager adbBridgeManager;
    private final AdbAutoBindCoordinator adbAutoBindCoordinator = new AdbAutoBindCoordinator();
    private final DaemonSocketServer socketServer;
    private final StageSafetyPolicy safetyPolicy = new StageSafetyPolicy();
    private final Map<String, Integer> uidCache = new HashMap<>();

    private PowerManager.WakeLock wakeLock;
    private int lastNotifiedStagedCount = 0;
    private String lastNotifiedStagedSig = "";
    private long lastNotifiedStagedAtMs = 0L;

    private static String resolveApkPath() {
        String cp = System.getenv("CLASSPATH");
        return cp != null ? cp.trim() : "";
    }

    StageDaemon(Context ctx, boolean shizukuMode) throws Exception {
        this.systemContext = ctx;
        this.shizukuMode = shizukuMode;
        DisplayManager displayManager = ctx.getSystemService(DisplayManager.class);
        this.powerManager = ctx.getSystemService(PowerManager.class);

        String suffix = shizukuMode ? "_shizuku" : "";
        this.displayPool = new VirtualDisplayPool(displayManager, powerManager);
        this.captureService = new FrameCaptureService(displayPool, running);
        this.h264Service = new H264PreviewService(displayPool, running);
        this.directSurfaceBridge = new DirectSurfaceBridge(ctx, APP_PACKAGE, displayPool);
        this.inputService = new InputInjectionService(displayPool, running);
        this.settingsBridge = new DaemonSettingsBridge(
                ctx,
                new File("/data/local/tmp/virtualstage_config" + suffix + ".json"),
                shizukuMode
        );
        this.muteManager = new StagedAudioMuteManager(
                ctx,
                settingsBridge,
                () -> sendSystemBroadcast(StageConstants.ACTION_CONFIG_UPDATED, "mute_changed"),
                "/data/local/tmp/virtualstage_muted" + suffix + ".json"
        );
        this.resourceMonitor = new StageResourceMonitor("/data/local/tmp/virtualstage_sessions" + suffix + ".json");
        this.taskController = new TaskMigrationController(
                ctx,
                APP_PACKAGE,
                shizukuMode,
                displayPool,
                new TaskMigrationController.Callbacks() {
                    @Override
                    public StageConfig readConfig() {
                        return StageDaemon.this.readConfig();
                    }

                    @Override
                    public void reconcileAndSync(String explicitEndReason) {
                        reconcileResourceAndMuteState(
                                StageDaemon.this.readConfig(),
                                DeviceBatteryReader.read(systemContext),
                                false,
                                explicitEndReason
                        );
                    }

                    @Override
                    public void finalizeAllAndRestore(String reason) {
                        resourceMonitor.finalizeAllSessions(DeviceBatteryReader.read(systemContext), reason);
                        muteManager.restoreAll();
                    }

                    @Override
                    public void syncWakeLock() {
                        StageDaemon.this.syncWakeLock();
                    }
                }
        );
        this.adbBridgeManager = new VirtualAdbBridgeManager(createBridgeDisplayOps(ctx));
        this.socketServer = new DaemonSocketServer(ctx, APP_PACKAGE, running, this::handleClientStream);
        this.muteManager.recoverStaleMutes(Collections.emptySet());
        this.socketServer.refreshAppUid();
        this.adbBridgeManager.reconfigure(readConfig());
    }

    private VirtualAdbBridgeManager.DisplayOps createBridgeDisplayOps(Context ctx) {
        Runnable postLaunchReconcile = () -> {
            reconcileResourceAndMuteState(readConfig(), DeviceBatteryReader.read(systemContext), false, null);
            syncWakeLock();
        };
        return new VirtualAdbBridgeManager.DisplayOps() {
            @Override
            public VirtualAdbCommandRouter.BridgeBackend createPrimaryBackend(
                    java.util.function.IntSupplier boundDisplayIdGetter,
                    java.util.function.IntConsumer boundDisplayIdSetter
            ) {
                return new VirtualAdbBridgeAdapter(
                        ctx,
                        displayPool,
                        captureService,
                        inputService,
                        taskController,
                        StageDaemon.this::readConfig,
                        boundDisplayIdGetter,
                        boundDisplayIdSetter,
                        postLaunchReconcile
                );
            }

            @Override
            public VirtualAdbCommandRouter.BridgeBackend createFixedDisplayBackend(int displayId) {
                return new VirtualAdbBridgeAdapter(
                        ctx,
                        displayPool,
                        captureService,
                        inputService,
                        taskController,
                        StageDaemon.this::readConfig,
                        () -> displayId,
                        ignored -> {},
                        postLaunchReconcile,
                        displayId
                );
            }

            @Override
            public boolean pinDisplay(int displayId) {
                return displayPool.pinBridgeSlot(displayId);
            }

            @Override
            public void unpinDisplay(int displayId) {
                displayPool.unpinBridgeSlot(displayId);
            }

            @Override
            public void unpinAllDisplays() {
                displayPool.unpinAllBridgeSlots();
            }

            @Override
            public boolean isDisplayAlive(int displayId) {
                return displayPool.hasActiveSlot(displayId);
            }

            @Override
            public String getDisplayPackageName(int displayId) {
                try {
                    List<TaskSummary> tasks = taskController.queryTasksOnDisplay(displayId);
                    return tasks.isEmpty() ? "" : tasks.get(0).packageName;
                } catch (Throwable ignored) {
                    return "";
                }
            }
        };
    }

    public static void main(String[] args) throws Exception {
        if (args != null && args.length > 0 && !"--serve".equals(args[0])) {
            String cmd = "--cmd".equals(args[0]) && args.length > 1
                    ? String.join(" ", Arrays.copyOfRange(args, 1, args.length))
                    : String.join(" ", args);
            System.out.println(DaemonSocketServer.sendLocalCommand(cmd, errorJson("empty response"), "connect failed: "));
            return;
        }
        Looper.prepareMainLooper();
        Class<?> atClass = Class.forName("android.app.ActivityThread");
        Object at = atClass.getMethod("systemMain").invoke(null);
        Context ctx = (Context) atClass.getMethod("getSystemContext").invoke(at);

        StageDaemon daemon = new StageDaemon(ctx, false);
        daemon.startWatchdog();
        daemon.socketServer.serveLoop(() -> {
            daemon.releaseWakeLock();
            daemon.displayPool.shutdown();
        });
        System.exit(0);
    }

    String attachDirectPreviewSurface(int displayId, Surface surface, IBinder deathToken) {
        return directSurfaceBridge.attach(displayId, surface, deathToken);
    }

    void detachDirectPreviewSurface(int displayId, IBinder deathToken) {
        directSurfaceBridge.detach(displayId, deathToken);
    }

    String queryDirectPreviewSurfaceState(int displayId, IBinder deathToken) {
        return directSurfaceBridge.queryState(displayId, deathToken);
    }

    void startWatchdog() {
        Thread t = new Thread(() -> {
            while (running.get()) {
                try {
                    Thread.sleep(5000L);
                    if (!running.get()) break;
                    StageConfig cfg = readConfig();
                    adbBridgeManager.retryIfNeeded(cfg);
                    StageResourceMonitor.DeviceBatteryInfo bat = DeviceBatteryReader.read(systemContext);
                    int pct = bat.percent;
                    if (pct >= 0 && cfg.getMinBatteryPercent() > 0 && pct <= cfg.getMinBatteryPercent()) {
                        if (isBlackoutActiveFromBeacon()) {
                            Log.w(TAG, "Battery " + pct + "% <= min " + cfg.getMinBatteryPercent() + "%, forcing blackout off");
                            sendSystemBroadcast(StageConstants.ACTION_BLACKOUT_OFF, "low_battery");
                        }
                    }
                    displayPool.reapDeadSlots(taskController.asTaskQuery());
                    reconcileResourceAndMuteState(cfg, bat, false, null);
                    int stagedCount = taskController.countStagedTasks();
                    StageSafetyPolicy.TriggerResult safetyTrigger = safetyPolicy.evaluate(
                            cfg, bat.percent, bat.tempC, bat.charging, stagedCount
                    );
                    if (safetyTrigger != null) {
                        Log.w(TAG, "Safety guard triggered: " + safetyTrigger.reason
                                + " (value=" + safetyTrigger.displayValue
                                + ", staged=" + stagedCount + ")");
                        taskController.unstageAllTasks(safetyTrigger.reason, true);
                        displayPool.releaseAll();
                        releaseWakeLock();
                        sendSafetyAlertToApp(safetyTrigger.reason, safetyTrigger.displayValue, stagedCount);
                    }
                    syncWakeLock();
                } catch (InterruptedException e) {
                    break;
                } catch (Throwable tr) {
                    Log.w(TAG, "Watchdog error: " + tr.getMessage());
                }
            }
        }, "VirtualStage-Watchdog");
        t.setDaemon(true);
        t.start();
    }

    void dispatchStreamCommand(String line, InputStream rawIn, OutputStream rawOut) throws IOException {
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
        rawOut.write((resp + "\n").getBytes(StandardCharsets.UTF_8));
        rawOut.flush();
    }

    void handleClientStream(InputStream rawIn, OutputStream rawOut) throws IOException {
        String line = DaemonCommandParser.readAsciiLine(rawIn, 65536);
        dispatchStreamCommand(line, rawIn, rawOut);
    }

    void shutdownForService() {
        performTeardown();
        running.set(false);
        displayPool.shutdown();
    }

    String handleCommand(String cmdLine) {
        try {
            if (cmdLine.isEmpty()) return errorJson("empty command");
            String[] parts = cmdLine.split("\\s+", 3);
            String op = parts[0].toUpperCase();
            switch (op) {
                case "PING":
                    return new JSONObject()
                            .put("ok", true)
                            .put("pid", Process.myPid())
                            .put("uid", Process.myUid())
                            .put("mode", shizukuMode ? "shizuku" : "root")
                            .put("apkPath", DAEMON_APK_PATH)
                            .toString();
                case "STATUS":
                    return buildStatusJson().toString();
                case "ENSURE_VD": {
                    int id = displayPool.ensureVirtualDisplayForConfig(readConfig(), taskController.asTaskQuery());
                    return buildStatusJson().put("vdId", id).put("created", id > 0).toString();
                }
                case "RELEASE_VD":
                    taskController.unstageAllTasks("released", true);
                    displayPool.releaseAll();
                    releaseWakeLock();
                    return buildStatusJson().toString();
                case "STAGE_TOP": {
                    int id = taskController.stageTopTaskOnDisplay0();
                    return buildStatusJson().put("stagedTaskId", id).put("staged", id > 0).toString();
                }
                case "STAGE_PKG": {
                    if (parts.length < 2) return errorJson("missing package");
                    int id = taskController.stagePackage(parts[1]);
                    return buildStatusJson().put("stagedTaskId", id).put("staged", id > 0).toString();
                }
                case "LAUNCH_PKG": {
                    DaemonCommandParser.LaunchPkgRequest req = DaemonCommandParser.parseLaunchPkg(cmdLine);
                    if (req == null) return errorJson("invalid LAUNCH_PKG args");
                    int launchedTaskId = taskController.launchPackageOnVirtualDisplay(req.packageName, req.userId);
                    return buildStatusJson()
                            .put("launchedTaskId", launchedTaskId)
                            .put("launched", launchedTaskId > 0)
                            .toString();
                }
                case "STAGE_TASK": {
                    if (parts.length < 2) return errorJson("missing taskId");
                    int tid = Integer.parseInt(parts[1]);
                    boolean onlyIfBackground = parts.length >= 3 && "bg".equalsIgnoreCase(parts[2]);
                    int id = taskController.stageTask(tid, onlyIfBackground);
                    return buildStatusJson().put("stagedTaskId", id).put("staged", id > 0).toString();
                }
                case "UNSTAGE": {
                    if (parts.length < 2) return errorJson("missing taskId");
                    int tid = Integer.parseInt(parts[1]);
                    TaskUnstageCoordinator.SingleUnstageResult res = taskController.unstageTask(tid, true);
                    return buildStatusJson()
                            .put("unstaged", res.unstaged)
                            .put("unstagedTaskId", tid)
                            .put("operationError", res.error)
                            .toString();
                }
                case "UNSTAGE_BG": {
                    if (parts.length < 2) return errorJson("missing taskId");
                    int tid = Integer.parseInt(parts[1]);
                    TaskUnstageCoordinator.SingleUnstageResult res = taskController.unstageTask(tid, false);
                    return buildStatusJson()
                            .put("unstaged", res.unstaged)
                            .put("unstagedTaskId", tid)
                            .put("operationError", res.error)
                            .toString();
                }
                case "RESUME_TASK": {
                    DaemonCommandParser.ResumeTaskRequest req = DaemonCommandParser.parseResumeTask(cmdLine);
                    if (req == null) return errorJson("invalid RESUME_TASK args");
                    boolean resumed = taskController.resumeStagedTask(req.taskId, req.displayId);
                    return buildStatusJson().put("resumed", resumed).toString();
                }
                case "UNSTAGE_ALL": {
                    TaskUnstageCoordinator.BatchUnstageResult res = taskController.unstageAllTasks("unstaged", false);
                    return buildStatusJson()
                            .put("unstagedAll", res.unstagedAll)
                            .put("remainingCount", res.failedTaskIds.size())
                            .put("failedTaskIds", new JSONArray(res.failedTaskIds))
                            .put("operationError", res.error)
                            .toString();
                }
                case "REAP": {
                    int tid = parts.length >= 2 ? Integer.parseInt(parts[1]) : -1;
                    displayPool.reapReturnedTaskSlot(tid, taskController.asTaskQuery());
                    reconcileResourceAndMuteState(readConfig(), DeviceBatteryReader.read(systemContext), false, "returned");
                    syncWakeLock();
                    return buildStatusJson().toString();
                }
                case "MUTE_TASK": {
                    DaemonCommandParser.MuteTaskRequest req = DaemonCommandParser.parseMuteTask(cmdLine);
                    if (req == null) return errorJson("invalid MUTE_TASK args");
                    StageConfig cfg = readConfig();
                    boolean ok = muteManager.setTaskMuted(req.taskId, req.muted, collectStagedUidInfos(), cfg);
                    return buildStatusJson().put("muted", req.muted).put("updated", ok).toString();
                }
                case "HISTORY":
                    return resourceMonitor.buildHistoryJson().toString();
                case "CLEAR_HISTORY":
                    resourceMonitor.clearHistory();
                    return new JSONObject().put("ok", true).toString();
                case "SAVE_CONFIG": {
                    String payload = cmdLine.length() > 11 ? cmdLine.substring(11).trim() : "";
                    if (!payload.startsWith("{")) return errorJson("invalid config json");
                    StageConfig cfg = StageConfig.Companion.fromJson(payload);
                    settingsBridge.updateConfigCache(cfg, payload);
                    boolean globalPersisted = settingsBridge.writeGlobalConfigViaCli(payload, 2000L);
                    reconcileResourceAndMuteState(cfg, DeviceBatteryReader.read(systemContext), false, null);
                    adbBridgeManager.reconfigure(cfg);
                    return buildStatusJson()
                            .put("daemonApplied", true)
                            .put("globalPersisted", globalPersisted)
                            .toString();
                }
                case "SYNC_CONFIG": {
                    String payload = cmdLine.length() > 11 ? cmdLine.substring(11).trim() : "";
                    StageConfig cfg;
                    if (payload.startsWith("{")) {
                        cfg = StageConfig.Companion.fromJson(payload);
                        settingsBridge.updateConfigCache(cfg, payload);
                    } else {
                        cfg = settingsBridge.readConfig(true);
                    }
                    reconcileResourceAndMuteState(cfg, DeviceBatteryReader.read(systemContext), false, null);
                    adbBridgeManager.reconfigure(cfg);
                    return buildStatusJson().toString();
                }
                case "SAVE_AUTOMATION_CONFIG": {
                    String payload = cmdLine.length() > 22 ? cmdLine.substring(22).trim() : "";
                    if (!payload.startsWith("{")) return errorJson("invalid automation config json");
                    AppAutomationConfig autoCfg = AppAutomationConfig.Companion.fromJson(payload);
                    settingsBridge.updateAutomationConfigCache(autoCfg, payload);
                    boolean globalPersisted = settingsBridge.writeGlobalAutomationConfigViaCli(payload, 2000L);
                    reconcileResourceAndMuteState(readConfig(), DeviceBatteryReader.read(systemContext), false, null);
                    return buildStatusJson()
                            .put("daemonApplied", true)
                            .put("globalPersisted", globalPersisted)
                            .toString();
                }
                case "SYNC_AUTOMATION_CONFIG": {
                    String payload = cmdLine.length() > 22 ? cmdLine.substring(22).trim() : "";
                    if (payload.startsWith("{")) {
                        AppAutomationConfig autoCfg = AppAutomationConfig.Companion.fromJson(payload);
                        settingsBridge.updateAutomationConfigCache(autoCfg, payload);
                    } else {
                        settingsBridge.readAutomationConfig(true);
                    }
                    reconcileResourceAndMuteState(readConfig(), DeviceBatteryReader.read(systemContext), false, null);
                    return buildStatusJson().toString();
                }
                case "ADB_BIND": {
                    DaemonCommandParser.AdbBindRequest req = DaemonCommandParser.parseAdbBind(cmdLine);
                    if (req == null) return errorJson("invalid ADB_BIND args");
                    VirtualAdbBridgeManager.BindResult res = adbBridgeManager.bindDisplay(req.displayId, req.port, readConfig());
                    return buildStatusJson()
                            .put("bound", res.ok)
                            .put("boundDisplayId", res.displayId)
                            .put("boundPort", res.port)
                            .put("operationError", res.error)
                            .toString();
                }
                case "ADB_UNBIND": {
                    int did = DaemonCommandParser.parseAdbUnbindDisplayId(cmdLine);
                    if (did <= 0) return errorJson("invalid ADB_UNBIND args");
                    adbAutoBindCoordinator.onManualUnbind(did);
                    boolean unbound = adbBridgeManager.unbindDisplay(did);
                    return buildStatusJson()
                            .put("unbound", unbound)
                            .put("unboundDisplayId", did)
                            .toString();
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
                    return new JSONObject().put("ok", true).put("injected", inputService.injectTap(req.displayId, req.x, req.y)).toString();
                }
                case "INPUT_KEY": {
                    DaemonCommandParser.InputKeyRequest req = DaemonCommandParser.parseInputKey(cmdLine);
                    if (req == null) return errorJson("invalid INPUT_KEY args");
                    return new JSONObject().put("ok", true).put("injected", inputService.injectKey(req.displayId, req.keyCode)).toString();
                }
                case "INPUT_TEXT": {
                    DaemonCommandParser.InputTextRequest req = DaemonCommandParser.parseInputText(cmdLine);
                    if (req == null) return errorJson("invalid INPUT_TEXT args");
                    return new JSONObject().put("ok", true).put("injected", inputService.injectText(req.displayId, req.text)).toString();
                }
                case "ROTATE_VD": {
                    if (parts.length < 2) return errorJson("missing displayId");
                    int did = Integer.parseInt(parts[1]);
                    int rot = displayPool.toggleDisplayRotation(did);
                    return new JSONObject().put("ok", rot >= 0).put("displayId", did).put("rotation", rot).toString();
                }
                case "DIRECT_SURFACE_ATTACH":
                    return directSurfaceBridge.handleRootAttachCommand(cmdLine);
                case "DIRECT_SURFACE_DETACH":
                    return directSurfaceBridge.handleRootDetachCommand(cmdLine);
                case "DIRECT_SURFACE_QUERY":
                    return directSurfaceBridge.handleRootQueryCommand(cmdLine);
                case "PUBLISH_ENDPOINTS":
                    if (socketServer.hasLoopbackEndpoint()) {
                        socketServer.publishLoopbackEndpoints();
                        return new JSONObject().put("ok", true).put("port", socketServer.getLoopbackPort()).toString();
                    }
                    return errorJson("loopback unavailable");
                case "SHUTDOWN":
                    performTeardown();
                    running.set(false);
                    socketServer.closeForShutdown();
                    if (!shizukuMode) {
                        Thread exitThread = new Thread(() -> {
                            try {
                                Thread.sleep(120L);
                            } catch (InterruptedException ignored) {
                            }
                            System.exit(0);
                        }, "VirtualStage-ShutdownExit");
                        exitThread.setDaemon(true);
                        exitThread.start();
                    }
                    return new JSONObject().put("ok", true).toString();
                default:
                    return errorJson("unknown command: " + op);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Command failed: " + cmdLine, t);
            return errorJson(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void performTeardown() {
        adbAutoBindCoordinator.resetAll();
        adbBridgeManager.shutdown();
        directSurfaceBridge.releaseAll();
        displayPool.unpinAllBridgeSlots();
        taskController.unstageAllTasks("shutdown", true);
        displayPool.releaseAll();
        releaseWakeLock();
        if (lastNotifiedStagedCount > 0) {
            sendStagedStatusToApp("{\"ok\":true,\"stagedTasks\":[]}");
            lastNotifiedStagedCount = 0;
            lastNotifiedStagedSig = "";
            lastNotifiedStagedAtMs = 0L;
        }
    }

    private boolean isBlackoutActiveFromBeacon() {
        try {
            String raw = settingsBridge.readBeaconRaw();
            if (raw == null || raw.isEmpty()) return false;
            return new JSONObject(raw).optBoolean("blackoutActive", false);
        } catch (Throwable t) {
            return false;
        }
    }

    private StageConfig readConfig() {
        return settingsBridge.readConfig(false);
    }

    private void syncWakeLock() {
        boolean need = taskController.countStagedTasks() > 0 || isBlackoutActiveFromBeacon();
        if (need) {
            acquireWakeLock();
        } else {
            releaseWakeLock();
        }
    }

    private synchronized void acquireWakeLock() {
        if (wakeLock == null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VirtualStage:StageWake");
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
        sendWithOptionalIdentity(intent);
    }

    @SuppressLint("WrongConstant")
    private void sendSafetyAlertToApp(String reason, int value, int count) {
        try {
            Intent intent = new Intent(StageConstants.ACTION_SAFETY_ALERT);
            intent.setPackage(APP_PACKAGE);
            intent.putExtra(StageConstants.EXTRA_REASON, reason);
            intent.putExtra(StageConstants.EXTRA_VALUE, value);
            intent.putExtra(StageConstants.EXTRA_COUNT, count);
            intent.addFlags(FLAG_RECEIVER_INCLUDE_BACKGROUND);
            sendWithOptionalIdentity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "sendSafetyAlertToApp failed: " + t.getMessage());
        }
    }

    @SuppressLint("WrongConstant")
    private void sendStagedStatusToApp(String jsonPayload) {
        try {
            Intent intent = new Intent(StageConstants.ACTION_STAGED_STATUS);
            intent.setPackage(APP_PACKAGE);
            intent.putExtra(StageConstants.EXTRA_PAYLOAD, jsonPayload);
            intent.addFlags(FLAG_RECEIVER_INCLUDE_BACKGROUND);
            sendWithOptionalIdentity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "sendStagedStatusToApp failed: " + t.getMessage());
        }
    }

    private void sendWithOptionalIdentity(Intent intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            Bundle opts = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle();
            systemContext.sendBroadcast(intent, null, opts);
        } else {
            systemContext.sendBroadcast(intent);
        }
    }

    private void maybeBroadcastStagedStatus(
            List<TaskSummary> staged,
            StageConfig cfg,
            StageResourceMonitor.DeviceBatteryInfo battery
    ) {
        if (!cfg.getPersistentStageNotification() || staged.isEmpty()) {
            if (lastNotifiedStagedCount > 0) {
                sendStagedStatusToApp("{\"ok\":true,\"stagedTasks\":[]}");
                lastNotifiedStagedCount = 0;
                lastNotifiedStagedSig = "";
                lastNotifiedStagedAtMs = 0L;
            }
            return;
        }
        StringBuilder sig = new StringBuilder();
        for (TaskSummary t : staged) {
            boolean muted = muteManager.isMuted(t.uid, t.packageName);
            sig.append(t.taskId).append(':').append(t.displayId).append(':').append(muted).append(';');
        }
        String nextSig = sig.toString();
        long now = System.currentTimeMillis();
        boolean structureChanged = !nextSig.equals(lastNotifiedStagedSig);
        boolean periodicInteractive = powerManager.isInteractive() && (now - lastNotifiedStagedAtMs >= 5000L);
        if (!structureChanged && !periodicInteractive) {
            return;
        }
        try {
            JSONObject payload = new JSONObject()
                    .put("ok", true)
                    .put("mode", shizukuMode ? "shizuku" : "root")
                    .put("batteryPercent", battery.percent)
                    .put("isCharging", battery.charging)
                    .put("stagedTasks", toJsonArray(staged, true));
            if (Float.isFinite(battery.tempC)) {
                payload.put("batteryTempC", battery.tempC);
            }
            sendStagedStatusToApp(payload.toString());
            lastNotifiedStagedCount = staged.size();
            lastNotifiedStagedSig = nextSig;
            lastNotifiedStagedAtMs = now;
        } catch (Throwable t) {
            Log.w(TAG, "maybeBroadcastStagedStatus failed: " + t.getMessage());
        }
    }

    private void reconcileResourceAndMuteState(
            StageConfig cfg,
            StageResourceMonitor.DeviceBatteryInfo battery,
            boolean forceSample,
            String explicitEndReason
    ) {
        try {
            List<VirtualDisplayPool.StageSlot> activeSlots = displayPool.snapshotSlots();
            List<TaskSummary> staged = new ArrayList<>();
            for (VirtualDisplayPool.StageSlot slot : activeSlots) {
                long sf = slot.frameCount.get();
                for (TaskSummary t : taskController.queryTasksOnDisplay(slot.displayId)) {
                    t.slotFrames = sf;
                    staged.add(t);
                }
            }
            List<TaskSummary> d0 = taskController.queryTasksOnDisplay(0);
            reconcileWithTasks(staged, d0, cfg, battery, forceSample, explicitEndReason);
        } catch (Throwable t) {
            Log.w(TAG, "reconcileResourceAndMuteState failed: " + t.getMessage());
        }
    }

    private void reconcileWithTasks(
            List<TaskSummary> staged,
            List<TaskSummary> d0,
            StageConfig cfg,
            StageResourceMonitor.DeviceBatteryInfo battery,
            boolean forceSample,
            String explicitEndReason
    ) {
        List<StagedAudioMuteManager.TaskUidInfo> uidInfos = new ArrayList<>(staged.size());
        for (TaskSummary t : staged) {
            t.uid = resolveUid(t.packageName, t.userId);
            uidInfos.add(new StagedAudioMuteManager.TaskUidInfo(t.taskId, t.uid, t.packageName));
        }
        muteManager.syncStagedTasks(uidInfos, cfg);

        List<AdbAutoBindCoordinator.StagedDisplayTask> autoBindTasks = new ArrayList<>(staged.size());
        for (TaskSummary t : staged) {
            if (t.displayId > 0 && t.packageName != null && !t.packageName.isEmpty()) {
                autoBindTasks.add(new AdbAutoBindCoordinator.StagedDisplayTask(t.displayId, t.packageName));
            }
        }
        adbAutoBindCoordinator.reconcile(
                autoBindTasks,
                cfg,
                settingsBridge.readAutomationConfig(false),
                adbBridgeManager::bindDisplay
        );

        Set<Integer> d0Ids = new HashSet<>(d0.size());
        for (TaskSummary t : d0) {
            d0Ids.add(t.taskId);
        }
        List<StageResourceMonitor.TaskSampleInput> inputs = new ArrayList<>(staged.size());
        for (TaskSummary t : staged) {
            boolean muted = muteManager.isMuted(t.uid, t.packageName);
            inputs.add(new StageResourceMonitor.TaskSampleInput(t.taskId, t.packageName, t.userId, t.uid, t.slotFrames, muted));
        }
        resourceMonitor.sampleAndReconcile(inputs, d0Ids, battery, forceSample, explicitEndReason);
        maybeBroadcastStagedStatus(staged, cfg, battery);
    }

    private List<StagedAudioMuteManager.TaskUidInfo> collectStagedUidInfos() throws Exception {
        List<VirtualDisplayPool.StageSlot> activeSlots = displayPool.snapshotSlots();
        List<StagedAudioMuteManager.TaskUidInfo> out = new ArrayList<>();
        for (VirtualDisplayPool.StageSlot slot : activeSlots) {
            for (TaskSummary t : taskController.queryTasksOnDisplay(slot.displayId)) {
                int uid = resolveUid(t.packageName, t.userId);
                out.add(new StagedAudioMuteManager.TaskUidInfo(t.taskId, uid, t.packageName));
            }
        }
        return out;
    }

    private int resolveUid(String pkg, int userId) {
        if (pkg == null || pkg.isEmpty()) return -1;
        String key = userId + ":" + pkg;
        synchronized (uidCache) {
            Integer cached = uidCache.get(key);
            if (cached != null) return cached;
        }
        int uid = -1;
        try {
            PackageManager pm = systemContext.getPackageManager();
            if (userId != 0) {
                try {
                    Method m = PackageManager.class.getMethod("getPackageUidAsUser", String.class, int.class);
                    Object res = m.invoke(pm, pkg, userId);
                    if (res instanceof Integer) uid = (Integer) res;
                } catch (Throwable ignored) {
                }
            }
            if (uid <= 0) {
                uid = pm.getPackageUid(pkg, 0);
            }
        } catch (Throwable ignored) {
        }
        if (uid > 0) {
            synchronized (uidCache) {
                uidCache.put(key, uid);
            }
        }
        return uid;
    }

    private JSONObject buildStatusJson() throws Exception {
        displayPool.reapDeadSlots(taskController.asTaskQuery());
        adbBridgeManager.pruneDeadDisplayBindings();
        StageConfig cfg = readConfig();
        StageResourceMonitor.DeviceBatteryInfo bat = DeviceBatteryReader.read(systemContext);
        List<VirtualDisplayPool.StageSlot> activeSlots = displayPool.snapshotSlots();
        JSONArray vdIdsArr = new JSONArray();
        List<TaskSummary> staged = new ArrayList<>();
        int primaryVd = -1;
        for (VirtualDisplayPool.StageSlot slot : activeSlots) {
            if (primaryVd < 0) primaryVd = slot.displayId;
            vdIdsArr.put(slot.displayId);
            long sf = slot.frameCount.get();
            for (TaskSummary t : taskController.queryTasksOnDisplay(slot.displayId)) {
                t.slotFrames = sf;
                staged.add(t);
            }
        }
        List<TaskSummary> d0 = taskController.queryTasksOnDisplay(0);
        reconcileWithTasks(staged, d0, cfg, bat, true, null);
        List<TaskSummary> d0Stageable = new ArrayList<>(d0.size());
        for (TaskSummary t : d0) {
            if (!TaskStagingFilter.isExcludedDisplay0WindowingMode(t.windowingMode)) {
                d0Stageable.add(t);
            }
        }

        JSONObject root = new JSONObject()
                .put("ok", true)
                .put("pid", Process.myPid())
                .put("uid", Process.myUid())
                .put("mode", shizukuMode ? "shizuku" : "root")
                .put("vdId", primaryVd)
                .put("vdIds", vdIdsArr)
                .put("vdCount", activeSlots.size())
                .put("frameCount", displayPool.getTotalFrameCount())
                .put("lastFrameMs", displayPool.getLastFrameMs())
                .put("wakeLockHeld", wakeLock != null && wakeLock.isHeld())
                .put("batteryPercent", bat.percent)
                .put("isCharging", bat.charging)
                .put("sessionHistoryCount", resourceMonitor.getHistoryCount())
                .put("sessionHistoryRevision", resourceMonitor.getHistoryRevision())
                .put("inputReady", inputService.isReady())
                .put("inputBackend", inputService.getBackendName())
                .put("stagedTasks", toJsonArray(staged, true))
                .put("display0Tasks", toJsonArray(d0Stageable, false))
                .put("adbBridge", adbBridgeManager.buildStatusJson());
        if (Float.isFinite(bat.tempC)) {
            root.put("batteryTempC", bat.tempC);
        }
        if (Float.isFinite(bat.powerWatts)) {
            root.put("powerWatts", bat.powerWatts);
        }
        return root;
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

    private JSONArray toJsonArray(List<TaskSummary> tasks, boolean includeMetrics) throws Exception {
        JSONArray arr = new JSONArray();
        for (TaskSummary t : tasks) {
            JSONObject obj = new JSONObject()
                    .put("taskId", t.taskId)
                    .put("packageName", t.packageName)
                    .put("topActivity", t.topActivity)
                    .put("displayId", t.displayId)
                    .put("userId", t.userId)
                    .put("visible", t.visible)
                    .put("isRunning", t.isRunning)
                    .put("slotFrames", t.slotFrames);
            if (includeMetrics) {
                boolean muted = muteManager.isMuted(t.uid, t.packageName);
                obj.put("metrics", resourceMonitor.toMetricsJson(t.taskId, muted));
            }
            arr.put(obj);
        }
        return arr;
    }

    static String errorJson(String msg) {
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
        final int windowingMode;
        long slotFrames = 0L;
        int uid = -1;

        TaskSummary(int taskId, String packageName, String topActivity, int displayId, int userId, boolean visible, boolean isRunning, boolean isHome, Boolean isLandscape) {
            this(taskId, packageName, topActivity, displayId, userId, visible, isRunning, isHome, isLandscape, TaskStagingFilter.WINDOWING_MODE_UNDEFINED);
        }

        TaskSummary(int taskId, String packageName, String topActivity, int displayId, int userId, boolean visible, boolean isRunning, boolean isHome, Boolean isLandscape, int windowingMode) {
            this.taskId = taskId;
            this.packageName = packageName;
            this.topActivity = topActivity;
            this.displayId = displayId;
            this.userId = userId;
            this.visible = visible;
            this.isRunning = isRunning;
            this.isHome = isHome;
            this.isLandscape = isLandscape;
            this.windowingMode = windowingMode;
        }
    }
}
