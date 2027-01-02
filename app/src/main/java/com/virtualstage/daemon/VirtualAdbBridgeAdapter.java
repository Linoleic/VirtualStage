package com.virtualstage.daemon;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Process;
import com.virtualstage.model.StageConfig;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Adapts StageDaemon's VirtualDisplayPool, FrameCaptureService, InputInjectionService,
 * and TaskMigrationController to VirtualAdbCommandRouter.BridgeBackend.
 */
final class VirtualAdbBridgeAdapter implements VirtualAdbCommandRouter.BridgeBackend {
    private final Context systemContext;
    private final VirtualDisplayPool displayPool;
    private final FrameCaptureService captureService;
    private final InputInjectionService inputService;
    private final TaskMigrationController taskController;
    private final Supplier<StageConfig> configSupplier;
    private final IntSupplier boundDisplayIdGetter;
    private final IntConsumer boundDisplayIdSetter;
    private final Runnable postLaunchReconcile;
    private final int fixedDisplayId;

    VirtualAdbBridgeAdapter(
            Context systemContext,
            VirtualDisplayPool displayPool,
            FrameCaptureService captureService,
            InputInjectionService inputService,
            TaskMigrationController taskController,
            Supplier<StageConfig> configSupplier,
            IntSupplier boundDisplayIdGetter,
            IntConsumer boundDisplayIdSetter,
            Runnable postLaunchReconcile
    ) {
        this(
                systemContext,
                displayPool,
                captureService,
                inputService,
                taskController,
                configSupplier,
                boundDisplayIdGetter,
                boundDisplayIdSetter,
                postLaunchReconcile,
                -1
        );
    }

    VirtualAdbBridgeAdapter(
            Context systemContext,
            VirtualDisplayPool displayPool,
            FrameCaptureService captureService,
            InputInjectionService inputService,
            TaskMigrationController taskController,
            Supplier<StageConfig> configSupplier,
            IntSupplier boundDisplayIdGetter,
            IntConsumer boundDisplayIdSetter,
            Runnable postLaunchReconcile,
            int fixedDisplayId
    ) {
        this.systemContext = systemContext;
        this.displayPool = displayPool;
        this.captureService = captureService;
        this.inputService = inputService;
        this.taskController = taskController;
        this.configSupplier = configSupplier;
        this.boundDisplayIdGetter = boundDisplayIdGetter;
        this.boundDisplayIdSetter = boundDisplayIdSetter;
        this.postLaunchReconcile = postLaunchReconcile;
        this.fixedDisplayId = fixedDisplayId;
    }

    @Override
    public int ensureBridgeDisplay() {
        if (fixedDisplayId > 0) {
            return displayPool.hasActiveSlot(fixedDisplayId) ? fixedDisplayId : -1;
        }
        StageConfig cfg = configSupplier.get();
        int pref = boundDisplayIdGetter.getAsInt();
        int id = displayPool.ensureBridgeVirtualDisplay(
                cfg.getAdbBridgeWidth(),
                cfg.getAdbBridgeHeight(),
                cfg.getAdbBridgeDpi(),
                pref,
                taskController.asTaskQuery()
        );
        if (id > 0) {
            boundDisplayIdSetter.accept(id);
        }
        return id;
    }

    @Override
    public VirtualDisplayPool.DisplayGeometry getBridgeGeometry(int displayId) {
        VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
        if (slot != null) {
            return displayPool.queryDisplayGeometry(slot);
        }
        StageConfig cfg = configSupplier.get();
        return new VirtualDisplayPool.DisplayGeometry(cfg.getAdbBridgeWidth(), cfg.getAdbBridgeHeight(), 0);
    }

    @Override
    public int getBridgeDpi(int displayId) {
        VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
        return slot != null ? slot.dpi : configSupplier.get().getAdbBridgeDpi();
    }

    @Override
    public int getProcessPid() {
        return Process.myPid();
    }

    @Override
    public FrameCaptureService.RawFrame captureRgba(int displayId) {
        VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
        return slot != null ? captureService.captureSlotRgba(slot) : null;
    }

    @Override
    public byte[] capturePng(int displayId) {
        VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
        return slot != null ? captureService.captureSlotPng(slot) : null;
    }

    @Override
    public byte[] captureJpeg(int displayId, int quality) {
        VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
        return slot != null ? captureService.captureSlotJpegBytes(slot, 0, quality) : null;
    }

    @Override
    public boolean injectTap(int displayId, float x, float y) {
        return inputService.injectTap(displayId, x, y);
    }

    @Override
    public boolean injectSwipe(int displayId, float x1, float y1, float x2, float y2, long durationMs) {
        return inputService.injectSwipe(displayId, x1, y1, x2, y2, durationMs);
    }

    @Override
    public boolean injectKey(int displayId, int keyCode) {
        return inputService.injectKey(displayId, keyCode);
    }

    @Override
    public boolean injectKeyAction(int displayId, int keyCode, boolean down) {
        return inputService.injectKeyAction(displayId, keyCode, down);
    }

    @Override
    public boolean injectTouchAction(int displayId, PointerTracker tracker, char action, int pointerId, float x, float y) {
        return inputService.injectTouchAction(displayId, tracker, action, pointerId, x, y);
    }

    @Override
    public void cancelTouchTracker(int displayId, PointerTracker tracker) {
        inputService.cancelTouchTracker(displayId, tracker);
    }

    @Override
    public String launchOnBridgeDisplay(int displayId, List<String> amStartArgs) {
        String targetPkg = TaskMigrationController.extractPackageFromAmStartArgs(amStartArgs);
        taskController.migrateExistingPackageToDisplay(targetPkg, displayId);
        List<String> cmd = new ArrayList<>();
        cmd.add("am");
        cmd.add("start");
        cmd.add("--display");
        cmd.add(String.valueOf(displayId));
        for (String a : amStartArgs) {
            if (a != null && !a.isEmpty()) cmd.add(a);
        }
        String out = TaskMigrationController.runSafeProcess(cmd);
        postLaunchReconcile.run();
        return out;
    }

    @Override
    public boolean forceStopPackage(String pkg) {
        if (!VirtualAdbProtocolHelper.isValidPackageOrComponent(pkg)) return false;
        try {
            Object am = systemContext.getSystemService(Context.ACTIVITY_SERVICE);
            Method m = am.getClass().getMethod("forceStopPackage", String.class);
            m.invoke(am, pkg);
            return true;
        } catch (Throwable ignored) {
            TaskMigrationController.runSafeProcess(Arrays.asList("am", "force-stop", pkg));
            return true;
        }
    }

    @Override
    public StageDaemon.TaskSummary getTopTaskOnDisplay(int displayId) {
        try {
            List<StageDaemon.TaskSummary> tasks = taskController.queryTasksOnDisplay(displayId);
            return tasks.isEmpty() ? null : tasks.get(0);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public String listPackages(String filter) {
        StringBuilder sb = new StringBuilder();
        try {
            List<ApplicationInfo> apps = systemContext.getPackageManager().getInstalledApplications(0);
            for (ApplicationInfo ai : apps) {
                if (ai.packageName == null) continue;
                if (filter != null && !filter.isEmpty() && !ai.packageName.contains(filter)) continue;
                sb.append("package:").append(ai.packageName).append('\n');
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    @Override
    public String getPackagePath(String pkg) {
        try {
            ApplicationInfo ai = systemContext.getPackageManager().getApplicationInfo(pkg, 0);
            return ai != null && ai.sourceDir != null ? "package:" + ai.sourceDir + "\n" : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    @Override
    public String getSafeProp(String key) {
        if (key == null) return "";
        switch (key) {
            case "ro.build.version.sdk":
                return String.valueOf(Build.VERSION.SDK_INT);
            case "ro.build.version.release":
                return Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : "";
            case "ro.product.cpu.abi":
                return Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
            case "ro.product.cpu.abilist":
                return String.join(",", Build.SUPPORTED_ABIS);
            case "ro.product.model":
                return Build.MODEL != null ? Build.MODEL : "VirtualStage";
            case "ro.product.device":
                return Build.DEVICE != null ? Build.DEVICE : "virtualstage";
            default:
                return "";
        }
    }
}
