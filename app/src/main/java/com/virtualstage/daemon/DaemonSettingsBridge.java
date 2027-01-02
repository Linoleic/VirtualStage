package com.virtualstage.daemon;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;
import com.virtualstage.model.AppAutomationConfig;
import com.virtualstage.model.StageConfig;
import com.virtualstage.model.StageConstants;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Bridges {@code Settings.Global} reads for UID 0 {@code app_process}.
 * On Android 16+, {@code Settings.Global.getString} from a non-registered
 * {@code app_process} caller can throw {@code SecurityException} /
 * {@code IllegalStateException} ("Unable to find app for caller ...").
 * This bridge latches to {@code settings get global} + cached JSON + backup file
 * so config, beacon, and stale mute recovery keep working cleanly.
 */
final class DaemonSettingsBridge {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final long CONFIG_CACHE_TTL_MS = 3000L;
    private static final long BEACON_CACHE_TTL_MS = 1500L;
    private static final String DEFAULT_CONFIG_BACKUP_PATH = "/data/local/tmp/virtualstage_config.json";
    private static final String DEFAULT_AUTOMATION_BACKUP_PATH = "/data/local/tmp/virtualstage_automation_config.json";

    interface DirectReader {
        String read(String key) throws Throwable;
    }

    interface CmdReader {
        String read(String key) throws Throwable;
    }

    interface Clock {
        long nowMs();
    }

    interface ProcessStarter {
        Process start(List<String> command) throws IOException;
    }

    static final ProcessStarter DEFAULT_PROCESS_STARTER =
            cmd -> new ProcessBuilder(cmd).redirectErrorStream(true).start();

    private final DirectReader directReader;
    private final CmdReader cmdReader;
    private final Clock clock;
    private final File configBackupFile;
    private final File automationBackupFile;

    private volatile boolean directBlocked = false;
    private volatile boolean loggedFallback = false;

    private StageConfig cachedConfig = null;
    private long cachedConfigAtMs = 0L;
    private AppAutomationConfig cachedAutomationConfig = null;
    private long cachedAutomationConfigAtMs = 0L;
    private String cachedBeaconRaw = null;
    private long cachedBeaconAtMs = 0L;

    DaemonSettingsBridge(Context systemContext) {
        this(systemContext, new File(DEFAULT_CONFIG_BACKUP_PATH));
    }

    DaemonSettingsBridge(Context systemContext, File configBackupFile) {
        this(systemContext, configBackupFile, false);
    }

    DaemonSettingsBridge(Context systemContext, File configBackupFile, boolean skipDirectContentResolver) {
        this(
                key -> Settings.Global.getString(systemContext.getContentResolver(), key),
                DaemonSettingsBridge::readViaSettingsCli,
                System::currentTimeMillis,
                configBackupFile
        );
        if (skipDirectContentResolver) {
            this.directBlocked = true;
            this.loggedFallback = true;
        }
    }

    DaemonSettingsBridge(DirectReader directReader, CmdReader cmdReader, Clock clock, File configBackupFile) {
        this.directReader = directReader;
        this.cmdReader = cmdReader;
        this.clock = clock;
        this.configBackupFile = configBackupFile;
        if (configBackupFile == null) {
            this.automationBackupFile = null;
        } else if (DEFAULT_CONFIG_BACKUP_PATH.equals(configBackupFile.getPath())) {
            this.automationBackupFile = new File(DEFAULT_AUTOMATION_BACKUP_PATH);
        } else {
            File parent = configBackupFile.getParentFile();
            this.automationBackupFile = parent != null
                    ? new File(parent, "virtualstage_automation_config.json")
                    : new File("virtualstage_automation_config.json");
        }
    }

    static String normalizeSettingsOutput(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "null".equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed;
    }

    boolean isDirectBlocked() {
        return directBlocked;
    }

    String readGlobalString(String key) {
        if (!directBlocked) {
            try {
                return directReader.read(key);
            } catch (Throwable t) {
                markDirectBlocked(t);
            }
        }
        try {
            return normalizeSettingsOutput(cmdReader.read(key));
        } catch (Throwable ignored) {
            return null;
        }
    }

    synchronized void updateConfigCache(StageConfig cfg, String rawJson) {
        if (cfg != null) {
            this.cachedConfig = cfg;
            this.cachedConfigAtMs = clock.nowMs();
        }
        if (rawJson != null && !rawJson.isEmpty()) {
            writeBackupFile(configBackupFile, rawJson);
        }
    }

    synchronized void updateAutomationConfigCache(AppAutomationConfig cfg, String rawJson) {
        if (cfg != null) {
            this.cachedAutomationConfig = cfg;
            this.cachedAutomationConfigAtMs = clock.nowMs();
        }
        if (rawJson != null && !rawJson.isEmpty()) {
            writeBackupFile(automationBackupFile, rawJson);
        }
    }

    synchronized AppAutomationConfig readAutomationConfig(boolean forceRefresh) {
        long now = clock.nowMs();
        if (!directBlocked) {
            try {
                String raw = directReader.read(AppAutomationConfig.SETTING_KEY);
                AppAutomationConfig parsed = AppAutomationConfig.Companion.fromJson(raw);
                cachedAutomationConfig = parsed;
                cachedAutomationConfigAtMs = now;
                return parsed;
            } catch (Throwable t) {
                markDirectBlocked(t);
            }
        }

        if (!forceRefresh && cachedAutomationConfig != null && (now - cachedAutomationConfigAtMs) < CONFIG_CACHE_TTL_MS) {
            return cachedAutomationConfig;
        }

        try {
            String raw = normalizeSettingsOutput(cmdReader.read(AppAutomationConfig.SETTING_KEY));
            if (raw != null) {
                AppAutomationConfig parsed = AppAutomationConfig.Companion.fromJson(raw);
                cachedAutomationConfig = parsed;
                cachedAutomationConfigAtMs = now;
                writeBackupFile(automationBackupFile, raw);
                return parsed;
            }
        } catch (Throwable ignored) {
        }

        if (cachedAutomationConfig != null) {
            return cachedAutomationConfig;
        }

        String backup = readBackupFile(automationBackupFile);
        if (backup != null) {
            AppAutomationConfig parsed = AppAutomationConfig.Companion.fromJson(backup);
            cachedAutomationConfig = parsed;
            cachedAutomationConfigAtMs = now;
            return parsed;
        }
        return new AppAutomationConfig();
    }

    synchronized StageConfig readConfig(boolean forceRefresh) {
        long now = clock.nowMs();
        if (!directBlocked) {
            try {
                String raw = directReader.read(StageConstants.SETTING_CONFIG);
                StageConfig parsed = StageConfig.Companion.fromJson(raw);
                cachedConfig = parsed;
                cachedConfigAtMs = now;
                return parsed;
            } catch (Throwable t) {
                markDirectBlocked(t);
            }
        }

        if (!forceRefresh && cachedConfig != null && (now - cachedConfigAtMs) < CONFIG_CACHE_TTL_MS) {
            return cachedConfig;
        }

        try {
            String raw = normalizeSettingsOutput(cmdReader.read(StageConstants.SETTING_CONFIG));
            if (raw != null) {
                StageConfig parsed = StageConfig.Companion.fromJson(raw);
                cachedConfig = parsed;
                cachedConfigAtMs = now;
                writeBackupFile(configBackupFile, raw);
                return parsed;
            }
        } catch (Throwable ignored) {
        }

        if (cachedConfig != null) {
            return cachedConfig;
        }

        String backup = readBackupFile(configBackupFile);
        if (backup != null) {
            StageConfig parsed = StageConfig.Companion.fromJson(backup);
            cachedConfig = parsed;
            cachedConfigAtMs = now;
            return parsed;
        }
        return new StageConfig();
    }

    synchronized String readBeaconRaw() {
        long now = clock.nowMs();
        if (!directBlocked) {
            try {
                String raw = directReader.read(StageConstants.SETTING_BEACON);
                cachedBeaconRaw = raw;
                cachedBeaconAtMs = now;
                return raw;
            } catch (Throwable t) {
                markDirectBlocked(t);
            }
        }

        if (cachedBeaconRaw != null && (now - cachedBeaconAtMs) < BEACON_CACHE_TTL_MS) {
            return cachedBeaconRaw;
        }

        try {
            String raw = normalizeSettingsOutput(cmdReader.read(StageConstants.SETTING_BEACON));
            cachedBeaconRaw = raw;
            cachedBeaconAtMs = now;
            return raw;
        } catch (Throwable ignored) {
            return cachedBeaconRaw;
        }
    }

    private void markDirectBlocked(Throwable t) {
        directBlocked = true;
        if (!loggedFallback) {
            loggedFallback = true;
            try {
                Log.i(TAG, "ContentResolver Settings.Global unavailable in daemon, switching to settings CLI/cache fallback: " + t.getMessage());
            } catch (Throwable ignored) {
            }
        }
    }

    private String readBackupFile(File targetFile) {
        if (targetFile == null || !targetFile.isFile()) return null;
        try {
            return normalizeSettingsOutput(new String(Files.readAllBytes(targetFile.toPath()), StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void writeBackupFile(File targetFile, String rawJson) {
        if (targetFile == null) return;
        try {
            Files.write(targetFile.toPath(), rawJson.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    boolean writeGlobalConfigViaCli(String payload, long timeoutMs) {
        return writeGlobalStringViaCli(DEFAULT_PROCESS_STARTER, StageConstants.SETTING_CONFIG, payload, timeoutMs);
    }

    boolean writeGlobalAutomationConfigViaCli(String payload, long timeoutMs) {
        return writeGlobalStringViaCli(DEFAULT_PROCESS_STARTER, AppAutomationConfig.SETTING_KEY, payload, timeoutMs);
    }

    static boolean writeGlobalStringViaCli(ProcessStarter starter, String key, String value, long timeoutMs) {
        Process p = null;
        try {
            p = starter.start(Arrays.asList("settings", "put", "global", key, value));
            boolean finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                p.destroyForcibly();
                try {
                    Log.w(TAG, "settings put global " + key + " timed out after " + timeoutMs + "ms");
                } catch (Throwable ignored) {
                }
                return false;
            }
            return p.exitValue() == 0;
        } catch (Throwable t) {
            try {
                Log.w(TAG, "settings put global " + key + " failed: " + t.getMessage());
            } catch (Throwable ignored) {
            }
            return false;
        } finally {
            if (p != null) {
                try {
                    p.getInputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.getOutputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.getErrorStream().close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readViaSettingsCli(String key) throws Exception {
        Process p = new ProcessBuilder("settings", "get", "global", key)
                .redirectErrorStream(true)
                .start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream is = p.getInputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
        if (!p.waitFor(2, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            return null;
        }
        if (p.exitValue() != 0) {
            return null;
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
