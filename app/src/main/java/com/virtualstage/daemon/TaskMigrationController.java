package com.virtualstage.daemon;

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.Log;
import com.virtualstage.model.StageConfig;
import com.virtualstage.model.StageConstants;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Owns ActivityTaskManager reflection, Display #0 / VirtualDisplay task queries,
 * staging, cold launches, resume retries, and coordinated unstaging.
 */
@SuppressLint("PrivateApi")
final class TaskMigrationController {
    private static final String TAG = StageConstants.DAEMON_TAG;

    interface Callbacks {
        StageConfig readConfig();
        void reconcileAndSync(String explicitEndReason);
        void finalizeAllAndRestore(String reason);
        void syncWakeLock();
    }

    private final Context systemContext;
    private final String appPackage;
    private final boolean shizukuMode;
    private final VirtualDisplayPool displayPool;
    private final Callbacks callbacks;

    private final Object atm;
    private final Method moveRootTaskMethod;
    private final Method moveRootTaskToBottomMethod;
    private final Method getTasksOnDisplayMethod;
    private final Method startActivityFromRecentsMethod;
    private final TaskUnstageCoordinator unstageCoordinator = new TaskUnstageCoordinator();
    private final TaskUnstageCoordinator.UnstageBackend unstageBackend = createUnstageBackend();

    TaskMigrationController(
            Context systemContext,
            String appPackage,
            boolean shizukuMode,
            VirtualDisplayPool displayPool,
            Callbacks callbacks
    ) throws Exception {
        this.systemContext = systemContext;
        this.appPackage = appPackage;
        this.shizukuMode = shizukuMode;
        this.displayPool = displayPool;
        this.callbacks = callbacks;

        Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
        this.atm = atmClass.getMethod("getService").invoke(null);
        this.moveRootTaskMethod = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
        Method moveToBottom = null;
        try {
            moveToBottom = atm.getClass().getMethod("moveRootTaskToDisplayToBottom", int.class, int.class);
        } catch (Throwable ignored) {
        }
        this.moveRootTaskToBottomMethod = moveToBottom;
        this.getTasksOnDisplayMethod = atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class);
        Method recents = null;
        try {
            recents = atm.getClass().getMethod("startActivityFromRecents", int.class, Bundle.class);
        } catch (Throwable t) {
            Log.w(TAG, "startActivityFromRecents unavailable: " + t.getMessage());
        }
        this.startActivityFromRecentsMethod = recents;
    }

    VirtualDisplayPool.TaskQuery asTaskQuery() {
        return this::queryTasksOnDisplay;
    }

    int stageTopTaskOnDisplay0() throws Exception {
        List<StageDaemon.TaskSummary> tasks = queryTasksOnDisplay(0);
        for (StageDaemon.TaskSummary t : tasks) {
            if (TaskStagingFilter.isDisplay0TaskStageable(t.windowingMode, t.isHome, t.packageName, appPackage)) {
                return stageTask(t.taskId);
            }
        }
        return -1;
    }

    int launchPackageOnVirtualDisplay(String pkg, int userId) throws Exception {
        for (VirtualDisplayPool.StageSlot slot : displayPool.snapshotSlots()) {
            try {
                for (StageDaemon.TaskSummary t : queryTasksOnDisplay(slot.displayId)) {
                    if (pkg.equals(t.packageName) && t.userId == userId) {
                        if (!t.visible) {
                            resumeStagedTask(t.taskId, slot.displayId);
                        }
                        callbacks.syncWakeLock();
                        return t.taskId;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            for (StageDaemon.TaskSummary t : queryTasksOnDisplay(0)) {
                if (pkg.equals(t.packageName) && t.userId == userId
                        && !TaskStagingFilter.isExcludedDisplay0WindowingMode(t.windowingMode)) {
                    return stageTask(t.taskId, false);
                }
            }
        } catch (Throwable ignored) {
        }
        StageConfig effectiveCfg = callbacks.readConfig().resolveConfigForPackage(pkg);
        int targetVd = displayPool.allocateSlotForPendingLaunch(effectiveCfg, asTaskQuery());
        List<String> cmd = buildAmStartCommand(pkg, userId, targetVd);
        String out = runSafeProcess(cmd);
        Log.i(TAG, "LAUNCH_PKG " + pkg + " u=" + userId + " D#" + targetVd + " out=" + out.trim());

        for (int i = 0; i < 8; i++) {
            try {
                for (StageDaemon.TaskSummary t : queryTasksOnDisplay(targetVd)) {
                    if (pkg.equals(t.packageName) && (userId == 0 || t.userId == userId)) {
                        displayPool.bindSlotOwner(targetVd, t.taskId);
                        callbacks.reconcileAndSync(null);
                        callbacks.syncWakeLock();
                        return t.taskId;
                    }
                }
                for (StageDaemon.TaskSummary t : queryTasksOnDisplay(0)) {
                    if (pkg.equals(t.packageName) && (userId == 0 || t.userId == userId)
                            && !TaskStagingFilter.isExcludedDisplay0WindowingMode(t.windowingMode)) {
                        moveRootTaskMethod.invoke(atm, t.taskId, targetVd);
                        displayPool.bindSlotOwner(targetVd, t.taskId);
                        callbacks.reconcileAndSync(null);
                        callbacks.syncWakeLock();
                        return t.taskId;
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(200L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        displayPool.releaseSlotIfPresent(targetVd);
        return -1;
    }

    int stagePackage(String pkg) throws Exception {
        for (StageDaemon.TaskSummary t : queryTasksOnDisplay(0)) {
            if (pkg.equals(t.packageName) && !TaskStagingFilter.isExcludedDisplay0WindowingMode(t.windowingMode)) {
                return stageTask(t.taskId);
            }
        }
        for (VirtualDisplayPool.StageSlot slot : displayPool.snapshotSlots()) {
            for (StageDaemon.TaskSummary t : queryTasksOnDisplay(slot.displayId)) {
                if (pkg.equals(t.packageName)) {
                    callbacks.syncWakeLock();
                    return t.taskId;
                }
            }
        }
        return -1;
    }

    int stageTask(int taskId) throws Exception {
        return stageTask(taskId, false);
    }

    int stageTask(int taskId, boolean onlyIfBackground) throws Exception {
        StageConfig cfg = callbacks.readConfig();
        Boolean preferLandscape = null;
        String targetPkg = null;
        boolean visibleOnD0 = false;
        int windowingMode = TaskStagingFilter.WINDOWING_MODE_UNDEFINED;
        try {
            for (StageDaemon.TaskSummary t : queryTasksOnDisplay(0)) {
                if (t.taskId == taskId) {
                    preferLandscape = t.isLandscape;
                    targetPkg = t.packageName;
                    visibleOnD0 = t.visible;
                    windowingMode = t.windowingMode;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        if (TaskStagingFilter.isExcludedDisplay0WindowingMode(windowingMode)) {
            Log.i(TAG, "Skipped staging multi-window/pinned task #" + taskId
                    + " (pkg=" + targetPkg + ", mode=" + windowingMode + ")");
            return -1;
        }
        if (onlyIfBackground && visibleOnD0) {
            Log.i(TAG, "Skipped stale auto-stage for #" + taskId + " (visible on D#0)");
            return -1;
        }
        StageConfig effectiveCfg = (targetPkg != null && !targetPkg.isEmpty())
                ? cfg.resolveConfigForPackage(targetPkg)
                : cfg;
        int targetVd = displayPool.allocateSlotForTask(taskId, effectiveCfg, preferLandscape, asTaskQuery());
        if (onlyIfBackground && isTaskVisibleOnDisplay0(taskId)) {
            displayPool.reapReturnedTaskSlot(taskId, asTaskQuery());
            Log.i(TAG, "Skipped stale auto-stage for #" + taskId + " after VD alloc; released D#" + targetVd);
            return -1;
        }
        moveRootTaskMethod.invoke(atm, taskId, targetVd);
        if (onlyIfBackground && !isTaskOnDisplay(taskId, targetVd)) {
            displayPool.reapReturnedTaskSlot(taskId, asTaskQuery());
            Log.i(TAG, "Auto-stage aborted for #" + taskId + "; released D#" + targetVd);
            return -1;
        }
        callbacks.reconcileAndSync(null);
        callbacks.syncWakeLock();
        Log.i(TAG, "Staged task #" + taskId + " -> D#" + targetVd + " (preferLand=" + preferLandscape + ", active VDs=" + displayPool.snapshotSlots().size() + ")");
        return taskId;
    }

    boolean resumeStagedTask(int taskId, int requestedDisplayId) throws Exception {
        VirtualDisplayPool.StageSlot slot = null;
        StageDaemon.TaskSummary matchedTask = null;
        if (requestedDisplayId > 0) {
            slot = displayPool.findSlotByDisplayId(requestedDisplayId);
            if (slot != null) {
                try {
                    List<StageDaemon.TaskSummary> tasks = queryTasksOnDisplay(slot.displayId);
                    for (StageDaemon.TaskSummary t : tasks) {
                        if (t.taskId == taskId) {
                            matchedTask = t;
                            break;
                        }
                    }
                    if (matchedTask == null && !tasks.isEmpty()) {
                        matchedTask = tasks.get(0);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (slot == null) {
            for (VirtualDisplayPool.StageSlot candidate : displayPool.snapshotSlots()) {
                try {
                    for (StageDaemon.TaskSummary t : queryTasksOnDisplay(candidate.displayId)) {
                        if (t.taskId == taskId) {
                            slot = candidate;
                            matchedTask = t;
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (slot != null) break;
                if (candidate.ownerTaskId == taskId) {
                    slot = candidate;
                    break;
                }
            }
        }
        if (slot == null) {
            return false;
        }
        int targetDisplayId = slot.displayId;
        String pkg = matchedTask != null ? matchedTask.packageName : null;
        int userId = matchedTask != null ? matchedTask.userId : 0;
        slot.emptySinceMs = 0L;
        slot.stagingDeadlineMs = System.currentTimeMillis() + 3000L;

        if (startActivityFromRecentsMethod != null && (matchedTask == null || matchedTask.isRunning)) {
            try {
                Bundle opts = ActivityOptions.makeBasic()
                        .setLaunchDisplayId(targetDisplayId)
                        .toBundle();
                startActivityFromRecentsMethod.invoke(atm, taskId, opts);
                Thread.sleep(150L);
                if (isTaskOnDisplay(taskId, 0)) {
                    moveRootTaskMethod.invoke(atm, taskId, targetDisplayId);
                    Thread.sleep(100L);
                }
                if (isTaskVisibleOnDisplay(taskId, pkg, targetDisplayId)) {
                    callbacks.reconcileAndSync(null);
                    callbacks.syncWakeLock();
                    Log.i(TAG, "Resumed task #" + taskId + " on D#" + targetDisplayId + " via recents");
                    return true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "resumeStagedTask recents attempt failed for #" + taskId + ": " + t.getMessage());
            }
        }

        try {
            try {
                Method focusMethod = atm.getClass().getMethod("setFocusedRootTask", int.class);
                focusMethod.invoke(atm, taskId);
            } catch (Throwable ignored) {
            }
            moveRootTaskMethod.invoke(atm, taskId, targetDisplayId);
            Thread.sleep(120L);
            if (isTaskVisibleOnDisplay(taskId, pkg, targetDisplayId)) {
                callbacks.reconcileAndSync(null);
                callbacks.syncWakeLock();
                Log.i(TAG, "Resumed task #" + taskId + " on D#" + targetDisplayId + " via move/focus");
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "resumeStagedTask move/focus attempt failed for #" + taskId + ": " + t.getMessage());
        }

        if (pkg != null && !pkg.isEmpty()) {
            try {
                String out = runSafeProcess(buildAmStartCommand(pkg, userId, targetDisplayId));
                Log.i(TAG, "resumeStagedTask relaunch pkg=" + pkg + " D#" + targetDisplayId + " out=" + out.trim());
                Thread.sleep(250L);
                for (StageDaemon.TaskSummary t : queryTasksOnDisplay(0)) {
                    if (pkg.equals(t.packageName)) {
                        moveRootTaskMethod.invoke(atm, t.taskId, targetDisplayId);
                        Thread.sleep(100L);
                        break;
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "resumeStagedTask relaunch failed for " + pkg + ": " + t.getMessage());
            }
        }

        callbacks.reconcileAndSync(null);
        callbacks.syncWakeLock();
        return isTaskVisibleOnDisplay(taskId, pkg, targetDisplayId);
    }

    TaskUnstageCoordinator.SingleUnstageResult unstageTask(int taskId, boolean bringToFront) {
        TaskUnstageCoordinator.SingleUnstageResult res =
                unstageCoordinator.unstageSingle(taskId, bringToFront, unstageBackend);
        callbacks.reconcileAndSync("unstaged");
        callbacks.syncWakeLock();
        if (res.unstaged) {
            Log.i(TAG, "Unstaged task #" + taskId + " -> D#0 (" + (bringToFront ? "animated=" + res.animatedReturn : "background=true") + ")");
        } else {
            Log.w(TAG, "Failed to unstage task #" + taskId + ": " + res.error);
        }
        return res;
    }

    TaskUnstageCoordinator.BatchUnstageResult unstageAllTasks(String reason, boolean forceReleaseSlots) {
        TaskUnstageCoordinator.BatchUnstageResult res =
                unstageCoordinator.unstageAll(forceReleaseSlots, unstageBackend);
        if (forceReleaseSlots || res.unstagedAll) {
            callbacks.finalizeAllAndRestore(reason);
        } else {
            Log.w(TAG, "unstageAllTasks partial failure (" + reason + "): " + res.error);
            callbacks.reconcileAndSync(reason);
        }
        callbacks.syncWakeLock();
        return res;
    }

    void migrateExistingPackageToDisplay(String targetPkg, int displayId) {
        if (targetPkg == null || targetPkg.isEmpty()) return;
        try {
            for (StageDaemon.TaskSummary t : queryTasksOnDisplay(0)) {
                if (targetPkg.equals(t.packageName)
                        && !TaskStagingFilter.isExcludedDisplay0WindowingMode(t.windowingMode)) {
                    moveRootTaskMethod.invoke(atm, t.taskId, displayId);
                    Log.i(TAG, "Bridge migrated existing task #" + t.taskId + " (" + targetPkg + ") -> D#" + displayId);
                    break;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Bridge pre-migrate check failed for " + targetPkg + ": " + t.getMessage());
        }
    }

    int countStagedTasks() {
        int count = 0;
        for (VirtualDisplayPool.StageSlot slot : displayPool.snapshotSlots()) {
            try {
                count += queryTasksOnDisplay(slot.displayId).size();
            } catch (Throwable ignored) {
            }
        }
        return count;
    }

    List<StageDaemon.TaskSummary> queryTasksOnDisplay(int displayId) throws Exception {
        List<?> raw = (List<?>) getTasksOnDisplayMethod.invoke(atm, displayId);
        List<StageDaemon.TaskSummary> out = new ArrayList<>();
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
            int windowingMode = TaskStagingFilter.WINDOWING_MODE_UNDEFINED;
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
                try {
                    windowingMode = (int) winCfg.getClass().getMethod("getWindowingMode").invoke(winCfg);
                } catch (Throwable ignored) {
                }
                if (isLandscape == null) {
                    Rect bounds = (Rect) winCfg.getClass().getMethod("getBounds").invoke(winCfg);
                    if (bounds != null && !bounds.isEmpty()) {
                        isLandscape = bounds.width() > bounds.height();
                    }
                }
            } catch (Throwable ignored) {
            }
            if (!pkg.isEmpty()) {
                out.add(new StageDaemon.TaskSummary(taskId, pkg, topStr, dId, userId, visible, isRunning, isHome, isLandscape, windowingMode));
            }
        }
        return out;
    }

    static String extractPackageFromAmStartArgs(List<String> args) {
        if (args == null) return null;
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if ("-n".equals(a) && i + 1 < args.size()) {
                String comp = args.get(i + 1);
                if (comp == null || comp.isEmpty()) return null;
                int slash = comp.indexOf('/');
                return slash > 0 ? comp.substring(0, slash) : comp;
            }
            if ("-p".equals(a) && i + 1 < args.size()) {
                String p = args.get(i + 1);
                return (p == null || p.isEmpty()) ? null : p;
            }
        }
        return null;
    }

    static String runSafeProcess(List<String> cmd) {
        try {
            java.lang.Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            proc.waitFor(5, TimeUnit.SECONDS);
            return sb.toString();
        } catch (Throwable t) {
            return "Error: " + t.getMessage() + "\n";
        }
    }

    private List<String> buildAmStartCommand(String pkg, int userId, int displayId) {
        Intent launchIntent = null;
        try {
            launchIntent = systemContext.getPackageManager().getLaunchIntentForPackage(pkg);
        } catch (Throwable ignored) {
        }
        List<String> cmd = new ArrayList<>();
        cmd.add("am");
        cmd.add("start");
        cmd.add("--display");
        cmd.add(String.valueOf(displayId));
        if (userId > 0) {
            cmd.add("--user");
            cmd.add(String.valueOf(userId));
        }
        if (launchIntent != null && launchIntent.getComponent() != null) {
            cmd.add("-n");
            cmd.add(launchIntent.getComponent().flattenToShortString());
        } else {
            cmd.add("-a");
            cmd.add("android.intent.action.MAIN");
            cmd.add("-c");
            cmd.add("android.intent.category.LAUNCHER");
            cmd.add("-p");
            cmd.add(pkg);
        }
        return cmd;
    }

    private boolean isTaskVisibleOnDisplay0(int taskId) {
        try {
            for (StageDaemon.TaskSummary t : queryTasksOnDisplay(0)) {
                if (t.taskId == taskId) {
                    return t.visible;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean isTaskVisibleOnDisplay(int taskId, String pkg, int displayId) {
        try {
            for (StageDaemon.TaskSummary t : queryTasksOnDisplay(displayId)) {
                boolean match = (taskId > 0 && t.taskId == taskId)
                        || (pkg != null && !pkg.isEmpty() && pkg.equals(t.packageName));
                if (match && t.visible) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean isTaskOnDisplay(int taskId, int displayId) {
        try {
            for (StageDaemon.TaskSummary t : queryTasksOnDisplay(displayId)) {
                if (t.taskId == taskId) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void moveTaskToDisplay0Bottom(int taskId) throws Exception {
        if (!shizukuMode) {
            try {
                moveRootTaskMethod.invoke(atm, taskId, StageConstants.DISPLAY_ID_RETURN_D0_BOTTOM);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "silent background return sentinel failed for #" + taskId + ", falling back: " + t.getMessage());
            }
        }
        if (moveRootTaskToBottomMethod != null) {
            try {
                moveRootTaskToBottomMethod.invoke(atm, taskId, 0);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "moveRootTaskToDisplayToBottom failed for #" + taskId + ", falling back: " + t.getMessage());
            }
        }
        moveRootTaskMethod.invoke(atm, taskId, 0);
    }

    private TaskUnstageCoordinator.UnstageBackend createUnstageBackend() {
        return new TaskUnstageCoordinator.UnstageBackend() {
            @Override
            public List<TaskUnstageCoordinator.SlotRef> snapshotSlots() {
                List<VirtualDisplayPool.StageSlot> raw = displayPool.snapshotSlots();
                List<TaskUnstageCoordinator.SlotRef> out = new ArrayList<>(raw.size());
                for (VirtualDisplayPool.StageSlot slot : raw) {
                    out.add(new TaskUnstageCoordinator.SlotRef(slot.displayId, slot.ownerTaskId));
                }
                return out;
            }

            @Override
            public List<Integer> queryTaskIdsOnDisplay(int displayId) throws Exception {
                List<StageDaemon.TaskSummary> tasks = queryTasksOnDisplay(displayId);
                List<Integer> ids = new ArrayList<>(tasks.size());
                for (StageDaemon.TaskSummary t : tasks) {
                    ids.add(t.taskId);
                }
                return ids;
            }

            @Override
            public boolean tryStartFromRecents(int taskId) throws Exception {
                if (startActivityFromRecentsMethod == null) return false;
                startActivityFromRecentsMethod.invoke(atm, taskId, null);
                return true;
            }

            @Override
            public void moveTaskToDisplay0Front(int taskId) throws Exception {
                moveRootTaskMethod.invoke(atm, taskId, 0);
            }

            @Override
            public void moveTaskToDisplay0Bottom(int taskId) throws Exception {
                TaskMigrationController.this.moveTaskToDisplay0Bottom(taskId);
            }

            @Override
            public void markAnimatedReturnPendingReap(int displayId, int taskId) {
                VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
                if (slot != null && slot.ownerTaskId == taskId) {
                    slot.stagingDeadlineMs = 0L;
                }
            }

            @Override
            public void releaseSlotIfPresent(int displayId) {
                displayPool.releaseSlotIfPresent(displayId);
            }

            @Override
            public void sleepMs(long ms) {
                try {
                    Thread.sleep(ms);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        };
    }
}
