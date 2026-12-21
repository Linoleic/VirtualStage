package com.virtualstage.daemon;

import android.annotation.SuppressLint;
import android.app.AppOpsManager;
import android.content.Context;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;
import com.virtualstage.model.MutedAppEntry;
import com.virtualstage.model.StageConfig;
import com.virtualstage.model.StageConstants;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Manages per-staged-app audio muting via AppOps {@code OP_PLAY_AUDIO} (28),
 * persisting active mutes in {@link StageConstants#SETTING_MUTED_APPS} so stale
 * mutes can be cleanly restored after crashes or reboots.
 */
@SuppressLint("PrivateApi")
final class StagedAudioMuteManager {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final int OP_PLAY_AUDIO = 28;
    private static final int MODE_IGNORED = 1;
    private static final int MODE_DEFAULT = 3;
    private static final String MUTED_BACKUP_PATH = "/data/local/tmp/virtualstage_muted.json";

    static final class TaskUidInfo {
        final int taskId;
        final int uid;
        final String packageName;

        TaskUidInfo(int taskId, int uid, String packageName) {
            this.taskId = taskId;
            this.uid = uid;
            this.packageName = packageName;
        }
    }

    private final Context systemContext;
    private final DaemonSettingsBridge settingsBridge;
    private final Runnable onMuteStateChanged;
    private final String mutedBackupPath;
    private final Object appOpsService;
    private final Method serviceSetModeMethod;
    private final Method serviceCheckOperationMethod;
    private final AppOpsManager appOpsManager;
    private final Method managerSetModeMethod;

    // Keyed by "uid:packageName"
    private final Map<String, MutedAppEntry> activeMutes = new HashMap<>();
    // Per-task user overrides: taskId -> explicit mute state (overrides global toggle)
    private final Map<Integer, Boolean> taskOverrides = new HashMap<>();
    // Track known staged taskIds so newly staged tasks pick up global default cleanly
    private final Set<Integer> knownStagedTaskIds = new HashSet<>();
    private boolean lastGlobalMuteEnabled = false;

    StagedAudioMuteManager(
            Context systemContext,
            DaemonSettingsBridge settingsBridge,
            Runnable onMuteStateChanged
    ) {
        this(systemContext, settingsBridge, onMuteStateChanged, MUTED_BACKUP_PATH);
    }

    StagedAudioMuteManager(
            Context systemContext,
            DaemonSettingsBridge settingsBridge,
            Runnable onMuteStateChanged,
            String mutedBackupPath
    ) {
        this.systemContext = systemContext;
        this.settingsBridge = settingsBridge;
        this.onMuteStateChanged = onMuteStateChanged;
        this.mutedBackupPath = (mutedBackupPath != null && !mutedBackupPath.isEmpty()) ? mutedBackupPath : MUTED_BACKUP_PATH;

        Object svc = null;
        Method svcSet = null;
        Method svcCheck = null;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "appops");
            if (binder != null) {
                Class<?> stub = Class.forName("com.android.internal.app.IAppOpsService$Stub");
                svc = stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
                if (svc != null) {
                    svcSet = svc.getClass().getMethod("setMode", int.class, int.class, String.class, int.class);
                    try {
                        svcCheck = svc.getClass().getMethod("checkOperation", int.class, int.class, String.class);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "IAppOpsService lookup failed, using AppOpsManager fallback: " + t.getMessage());
        }
        this.appOpsService = svc;
        this.serviceSetModeMethod = svcSet;
        this.serviceCheckOperationMethod = svcCheck;

        AppOpsManager mgr = systemContext.getSystemService(AppOpsManager.class);
        Method mgrSet = null;
        if (mgr != null) {
            try {
                mgrSet = AppOpsManager.class.getMethod("setMode", int.class, int.class, String.class, int.class);
            } catch (Throwable ignored) {
            }
        }
        this.appOpsManager = mgr;
        this.managerSetModeMethod = mgrSet;
    }

    synchronized void recoverStaleMutes(Set<String> keepKeys) {
        try {
            String raw = settingsBridge.readGlobalString(StageConstants.SETTING_MUTED_APPS);
            List<MutedAppEntry> saved = MutedAppEntry.fromJsonArrayString(raw);
            if (saved.isEmpty()) {
                saved = MutedAppEntry.fromJsonArrayString(readBackupFile());
            }
            if (saved.isEmpty()) return;
            int restored = 0;
            for (MutedAppEntry entry : saved) {
                String key = keyOf(entry.getUid(), entry.getPackageName());
                if (keepKeys.contains(key)) {
                    activeMutes.put(key, entry);
                    continue;
                }
                if (applyPlayAudioMode(entry.getUid(), entry.getPackageName(), entry.getPrevMode())) {
                    restored++;
                }
            }
            if (restored > 0) {
                Log.i(TAG, "Recovered " + restored + " stale muted app(s)");
            }
            persistActiveMutesLocked();
        } catch (Throwable t) {
            Log.w(TAG, "recoverStaleMutes failed: " + t.getMessage());
        }
    }

    synchronized void syncStagedTasks(List<TaskUidInfo> stagedTasks, StageConfig config) {
        boolean globalMuteEnabled = config != null && config.getMuteStagedApps();
        if (globalMuteEnabled != lastGlobalMuteEnabled) {
            // When user toggles the global mute switch, clear prior per-task overrides so all staged tasks follow.
            taskOverrides.clear();
            lastGlobalMuteEnabled = globalMuteEnabled;
        }

        Set<Integer> currentTaskIds = new HashSet<>(stagedTasks.size());
        Set<String> desiredMutedKeys = new HashSet<>();
        Map<String, TaskUidInfo> desiredMutedTargets = new HashMap<>();

        for (TaskUidInfo task : stagedTasks) {
            currentTaskIds.add(task.taskId);
            knownStagedTaskIds.add(task.taskId);
            if (task.uid <= 0 || task.packageName == null || task.packageName.isEmpty()) continue;
            boolean defaultMute = config != null
                    ? config.resolveConfigForPackage(task.packageName).getMuteStagedApps()
                    : globalMuteEnabled;
            boolean shouldMute = taskOverrides.containsKey(task.taskId)
                    ? Boolean.TRUE.equals(taskOverrides.get(task.taskId))
                    : defaultMute;
            if (shouldMute) {
                String key = keyOf(task.uid, task.packageName);
                desiredMutedKeys.add(key);
                desiredMutedTargets.put(key, task);
            }
        }

        // Prune overrides and known tasks for tasks no longer staged
        taskOverrides.keySet().retainAll(currentTaskIds);
        knownStagedTaskIds.retainAll(currentTaskIds);

        boolean changed = false;

        // Restore any active mutes no longer desired
        Iterator<Map.Entry<String, MutedAppEntry>> it = activeMutes.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, MutedAppEntry> e = it.next();
            if (!desiredMutedKeys.contains(e.getKey())) {
                MutedAppEntry entry = e.getValue();
                applyPlayAudioMode(entry.getUid(), entry.getPackageName(), entry.getPrevMode());
                it.remove();
                changed = true;
                Log.i(TAG, "Unmuted staged app " + entry.getPackageName() + " (uid=" + entry.getUid() + ")");
            }
        }

        // Apply new mutes
        for (Map.Entry<String, TaskUidInfo> e : desiredMutedTargets.entrySet()) {
            if (!activeMutes.containsKey(e.getKey())) {
                TaskUidInfo t = e.getValue();
                int prevMode = queryCurrentMode(t.uid, t.packageName);
                if (applyPlayAudioMode(t.uid, t.packageName, MODE_IGNORED)) {
                    activeMutes.put(e.getKey(), new MutedAppEntry(t.uid, t.packageName, prevMode));
                    changed = true;
                    Log.i(TAG, "Muted staged app " + t.packageName + " (uid=" + t.uid + ", prevMode=" + prevMode + ")");
                }
            }
        }

        if (changed) {
            persistActiveMutesLocked();
            notifyChanged();
        }
    }

    synchronized boolean setTaskMuted(int taskId, boolean muted, List<TaskUidInfo> stagedTasks, StageConfig config) {
        boolean found = false;
        for (TaskUidInfo t : stagedTasks) {
            if (t.taskId == taskId) {
                found = true;
                break;
            }
        }
        if (!found) return false;
        taskOverrides.put(taskId, muted);
        syncStagedTasks(stagedTasks, config);
        return true;
    }

    synchronized boolean isMuted(int uid, String pkg) {
        if (uid <= 0 || pkg == null) return false;
        return activeMutes.containsKey(keyOf(uid, pkg));
    }

    synchronized void restoreAll() {
        taskOverrides.clear();
        knownStagedTaskIds.clear();
        if (activeMutes.isEmpty()) {
            persistActiveMutesLocked();
            return;
        }
        for (MutedAppEntry entry : new ArrayList<>(activeMutes.values())) {
            applyPlayAudioMode(entry.getUid(), entry.getPackageName(), entry.getPrevMode());
        }
        activeMutes.clear();
        persistActiveMutesLocked();
        notifyChanged();
    }

    private int queryCurrentMode(int uid, String pkg) {
        if (appOpsService != null && serviceCheckOperationMethod != null) {
            try {
                Object res = serviceCheckOperationMethod.invoke(appOpsService, OP_PLAY_AUDIO, uid, pkg);
                if (res instanceof Integer) {
                    int mode = (Integer) res;
                    if (mode == MODE_IGNORED) return MODE_DEFAULT;
                    return mode;
                }
            } catch (Throwable ignored) {
            }
        }
        return MODE_DEFAULT;
    }

    private boolean applyPlayAudioMode(int uid, String pkg, int mode) {
        if (appOpsService != null && serviceSetModeMethod != null) {
            try {
                serviceSetModeMethod.invoke(appOpsService, OP_PLAY_AUDIO, uid, pkg, mode);
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "IAppOpsService.setMode failed for " + pkg + ": " + t.getMessage());
            }
        }
        if (appOpsManager != null && managerSetModeMethod != null) {
            try {
                managerSetModeMethod.invoke(appOpsManager, OP_PLAY_AUDIO, uid, pkg, mode);
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "AppOpsManager.setMode failed for " + pkg + ": " + t.getMessage());
            }
        }
        return false;
    }

    private void persistActiveMutesLocked() {
        String value = activeMutes.isEmpty()
                ? ""
                : MutedAppEntry.toJsonArrayString(activeMutes.values());
        writeBackupFile(value);

        boolean directOk = false;
        if (!settingsBridge.isDirectBlocked()) {
            try {
                if (value.isEmpty()) {
                    Settings.Global.putString(systemContext.getContentResolver(), StageConstants.SETTING_MUTED_APPS, null);
                    String check = Settings.Global.getString(systemContext.getContentResolver(), StageConstants.SETTING_MUTED_APPS);
                    directOk = (check == null || check.isEmpty());
                } else {
                    Settings.Global.putString(systemContext.getContentResolver(), StageConstants.SETTING_MUTED_APPS, value);
                    String check = Settings.Global.getString(systemContext.getContentResolver(), StageConstants.SETTING_MUTED_APPS);
                    directOk = value.equals(check);
                }
            } catch (Throwable ignored) {
            }
        }
        if (directOk) return;

        try {
            ProcessBuilder pb = value.isEmpty()
                    ? new ProcessBuilder("settings", "delete", "global", StageConstants.SETTING_MUTED_APPS)
                    : new ProcessBuilder("settings", "put", "global", StageConstants.SETTING_MUTED_APPS, value);
            Process p = pb.redirectErrorStream(true).start();
            p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to persist SETTING_MUTED_APPS via settings cmd: " + t.getMessage());
        }
    }

    private String readBackupFile() {
        try {
            java.io.File f = new java.io.File(mutedBackupPath);
            if (!f.isFile()) return null;
            return new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void writeBackupFile(String value) {
        try {
            java.io.File f = new java.io.File(mutedBackupPath);
            if (value == null || value.isEmpty()) {
                if (f.exists()) f.delete();
                return;
            }
            java.nio.file.Files.write(f.toPath(), value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private void notifyChanged() {
        if (onMuteStateChanged != null) {
            try {
                onMuteStateChanged.run();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String keyOf(int uid, String pkg) {
        return uid + ":" + pkg;
    }
}
