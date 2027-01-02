package com.virtualstage.daemon;

import com.virtualstage.model.AppAdbPortRule;
import com.virtualstage.model.AppAutomationConfig;
import com.virtualstage.model.StageConfig;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure-Java coordinator that automatically binds dedicated Virtual ADB ports
 * for newly staged displays matching per-app {@link AppAdbPortRule} entries,
 * while respecting manual unbinds for the lifetime of that display.
 */
final class AdbAutoBindCoordinator {

    static final class StagedDisplayTask {
        final int displayId;
        final String packageName;

        StagedDisplayTask(int displayId, String packageName) {
            this.displayId = displayId;
            this.packageName = packageName;
        }
    }

    private static final class RuleSignature {
        final String packageName;
        final int preferredPort;

        RuleSignature(String packageName, int preferredPort) {
            this.packageName = packageName;
            this.preferredPort = preferredPort;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof RuleSignature)) return false;
            RuleSignature that = (RuleSignature) o;
            return preferredPort == that.preferredPort
                    && Objects.equals(packageName, that.packageName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(packageName, preferredPort);
        }
    }

    interface BindCallback {
        void bind(int displayId, int requestedPort, StageConfig cfg);
    }

    private boolean lastBridgeEnabled = false;
    private final Set<Integer> manuallyUnboundDisplayIds = new HashSet<>();
    private final Map<Integer, RuleSignature> attemptedDisplaySignatures = new HashMap<>();

    synchronized void onManualUnbind(int displayId) {
        if (displayId > 0) {
            manuallyUnboundDisplayIds.add(displayId);
        }
    }

    synchronized void resetForBridgeEnable() {
        attemptedDisplaySignatures.clear();
    }

    synchronized void resetAll() {
        lastBridgeEnabled = false;
        manuallyUnboundDisplayIds.clear();
        attemptedDisplaySignatures.clear();
    }

    synchronized void reconcile(
            List<StagedDisplayTask> staged,
            StageConfig cfg,
            AppAutomationConfig automationConfig,
            BindCallback binder
    ) {
        Set<Integer> aliveDisplays = new HashSet<>();
        if (staged != null) {
            for (StagedDisplayTask task : staged) {
                if (task != null && task.displayId > 0) {
                    aliveDisplays.add(task.displayId);
                }
            }
        }
        manuallyUnboundDisplayIds.retainAll(aliveDisplays);
        attemptedDisplaySignatures.keySet().retainAll(aliveDisplays);

        boolean bridgeEnabled = cfg != null && cfg.getAdbBridgeEnabled();
        if (!lastBridgeEnabled && bridgeEnabled) {
            attemptedDisplaySignatures.clear();
        }
        lastBridgeEnabled = bridgeEnabled;

        if (!bridgeEnabled || automationConfig == null || staged == null || binder == null) {
            return;
        }

        Set<Integer> visitedDisplays = new HashSet<>();
        for (StagedDisplayTask task : staged) {
            if (task == null || task.displayId <= 0 || task.packageName == null || task.packageName.isEmpty()) {
                continue;
            }
            if (!visitedDisplays.add(task.displayId)) {
                continue;
            }
            AppAdbPortRule rule = automationConfig.getAdbPortRule(task.packageName);
            if (rule == null || !rule.getAutoBind()) {
                attemptedDisplaySignatures.remove(task.displayId);
                continue;
            }
            RuleSignature sig = new RuleSignature(task.packageName, rule.getPreferredPort());
            RuleSignature prev = attemptedDisplaySignatures.get(task.displayId);
            if (sig.equals(prev)) {
                continue;
            }
            if (prev != null) {
                // Rule changed live while the display is active; allow applying the updated port.
                manuallyUnboundDisplayIds.remove(task.displayId);
            }
            if (manuallyUnboundDisplayIds.contains(task.displayId)) {
                continue;
            }
            attemptedDisplaySignatures.put(task.displayId, sig);
            binder.bind(task.displayId, rule.getPreferredPort(), cfg);
        }
    }
}
