package com.virtualstage.daemon;

import com.virtualstage.model.StageConfig;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Manages the lazy primary Virtual ADB listener plus up to {@link #MAX_EXTRA_BINDINGS}
 * dedicated per-display TCP listeners backed by shared bounded thread pools.
 */
final class VirtualAdbBridgeManager {
    static final int MAX_EXTRA_BINDINGS = 4;
    static final int MAX_PORT_SCAN_SPAN = 32;

    interface DisplayOps {
        VirtualAdbCommandRouter.BridgeBackend createPrimaryBackend(
                IntSupplier boundDisplayIdGetter,
                IntConsumer boundDisplayIdSetter
        );
        VirtualAdbCommandRouter.BridgeBackend createFixedDisplayBackend(int displayId);
        boolean pinDisplay(int displayId);
        void unpinDisplay(int displayId);
        void unpinAllDisplays();
        boolean isDisplayAlive(int displayId);
        String getDisplayPackageName(int displayId);
    }

    interface ServerFactory {
        VirtualAdbServer create(
                VirtualAdbCommandRouter.BridgeBackend backend,
                Runnable onBridgeDisabled,
                ExecutorService sharedClientExecutor,
                ExecutorService sharedStreamExecutor
        );
    }

    static final class BindResult {
        final boolean ok;
        final int displayId;
        final int port;
        final String error;

        BindResult(boolean ok, int displayId, int port, String error) {
            this.ok = ok;
            this.displayId = displayId;
            this.port = port;
            this.error = error != null ? error : "";
        }
    }

    private final DisplayOps ops;
    private final ServerFactory serverFactory;
    private final ExecutorService sharedClientExecutor;
    private final ExecutorService sharedStreamExecutor;
    private final VirtualAdbServer primary;
    private final LinkedHashMap<Integer, VirtualAdbServer> extraBindings = new LinkedHashMap<>();
    private volatile boolean currentAllowLan = false;
    private volatile int currentPrimaryPort = StageConfig.DEFAULT_ADB_BRIDGE_PORT;

    VirtualAdbBridgeManager(DisplayOps ops) {
        this(ops, VirtualAdbServer::new);
    }

    VirtualAdbBridgeManager(DisplayOps ops, ServerFactory serverFactory) {
        this.ops = ops;
        this.serverFactory = serverFactory;
        AtomicInteger clientSeq = new AtomicInteger(1);
        this.sharedClientExecutor = new ThreadPoolExecutor(
                2,
                16,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "VirtualStage-VirtualAdbClient-" + clientSeq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
        );
        ((ThreadPoolExecutor) this.sharedClientExecutor).allowCoreThreadTimeOut(true);

        AtomicInteger streamSeq = new AtomicInteger(1);
        this.sharedStreamExecutor = new ThreadPoolExecutor(
                2,
                32,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "VirtualStage-VirtualAdbStream-" + streamSeq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
        );
        ((ThreadPoolExecutor) this.sharedStreamExecutor).allowCoreThreadTimeOut(true);

        VirtualAdbServer[] holder = new VirtualAdbServer[1];
        VirtualAdbCommandRouter.BridgeBackend primaryBackend = ops.createPrimaryBackend(
                () -> holder[0] != null ? holder[0].getBoundDisplayId() : -1,
                id -> {
                    if (holder[0] != null) holder[0].setBoundDisplayId(id);
                }
        );
        this.primary = serverFactory.create(
                primaryBackend,
                ops::unpinAllDisplays,
                sharedClientExecutor,
                sharedStreamExecutor
        );
        holder[0] = this.primary;
    }

    static int selectCandidatePort(int basePort, Set<Integer> usedPorts, int requestedPort, int attemptIndex) {
        int min = StageConfig.MIN_ADB_BRIDGE_PORT;
        int max = StageConfig.MAX_ADB_BRIDGE_PORT;
        int span = max - min + 1;
        if (requestedPort >= min && requestedPort <= max) {
            if (attemptIndex == 0 && (usedPorts == null || !usedPorts.contains(requestedPort))) {
                return requestedPort;
            }
            return -1;
        }
        int start = Math.max(min, Math.min(max, basePort));
        int skipped = 0;
        for (int offset = 1; offset <= MAX_PORT_SCAN_SPAN + (usedPorts != null ? usedPorts.size() : 0); offset++) {
            int candidate = min + ((start - min + offset) % span);
            if (usedPorts != null && usedPorts.contains(candidate)) {
                continue;
            }
            if (skipped == attemptIndex) {
                return candidate;
            }
            skipped++;
        }
        return -1;
    }

    synchronized void reconfigure(StageConfig cfg) {
        if (cfg == null) return;
        boolean prevAllowLan = this.currentAllowLan;
        this.currentAllowLan = cfg.getAdbBridgeAllowLan();
        this.currentPrimaryPort = cfg.getAdbBridgePort();

        primary.reconfigure(cfg);
        if (!cfg.getAdbBridgeEnabled()) {
            stopAllExtraBindingsLocked();
            ops.unpinAllDisplays();
            return;
        }

        int primaryPort = primary.getListeningPort();
        boolean lanChanged = (prevAllowLan != this.currentAllowLan);
        List<Map.Entry<Integer, VirtualAdbServer>> entries = new ArrayList<>(extraBindings.entrySet());
        for (Map.Entry<Integer, VirtualAdbServer> entry : entries) {
            int did = entry.getKey();
            VirtualAdbServer server = entry.getValue();
            if (!ops.isDisplayAlive(did)) {
                extraBindings.remove(did);
                server.shutdown();
                continue;
            }
            boolean collidesWithPrimary = server.getListeningPort() == primaryPort;
            if (lanChanged || collidesWithPrimary) {
                int preferredPort = collidesWithPrimary ? 0 : server.getListeningPort();
                server.shutdown();
                extraBindings.remove(did);
                bindExtraLocked(did, preferredPort, cfg);
            }
        }
    }

    synchronized void retryIfNeeded(StageConfig cfg) {
        if (cfg != null) {
            primary.retryIfNeeded(cfg);
        }
        pruneDeadDisplayBindings();
    }

    synchronized BindResult bindDisplay(int displayId, int requestedPort, StageConfig cfg) {
        if (displayId <= 0 || !ops.isDisplayAlive(displayId)) {
            return new BindResult(false, displayId, -1, "display unavailable");
        }
        if (cfg == null || !cfg.getAdbBridgeEnabled()) {
            return new BindResult(false, displayId, -1, "adb bridge disabled");
        }
        this.currentAllowLan = cfg.getAdbBridgeAllowLan();
        this.currentPrimaryPort = cfg.getAdbBridgePort();

        if (primary.isRunning() && primary.getBoundDisplayId() == displayId) {
            return new BindResult(true, displayId, primary.getListeningPort(), "");
        }
        VirtualAdbServer existing = extraBindings.get(displayId);
        if (existing != null) {
            if (existing.isRunning() && (requestedPort <= 0 || requestedPort == existing.getListeningPort())) {
                return new BindResult(true, displayId, existing.getListeningPort(), "");
            }
            existing.shutdown();
            extraBindings.remove(displayId);
        }
        if (extraBindings.size() >= MAX_EXTRA_BINDINGS) {
            return new BindResult(false, displayId, -1, "max bindings reached");
        }
        return bindExtraLocked(displayId, requestedPort, cfg);
    }

    private BindResult bindExtraLocked(int displayId, int requestedPort, StageConfig cfg) {
        if (!ops.pinDisplay(displayId)) {
            return new BindResult(false, displayId, -1, "display unavailable");
        }
        Set<Integer> usedPorts = new HashSet<>();
        if (primary.isRunning()) {
            usedPorts.add(primary.getListeningPort());
        } else if (cfg.getAdbBridgeEnabled()) {
            usedPorts.add(cfg.getAdbBridgePort());
        }
        for (VirtualAdbServer s : extraBindings.values()) {
            if (s.isRunning()) {
                usedPorts.add(s.getListeningPort());
            }
        }

        VirtualAdbServer server = serverFactory.create(
                ops.createFixedDisplayBackend(displayId),
                null,
                sharedClientExecutor,
                sharedStreamExecutor
        );
        String lastErr = "no available port";
        int maxAttempts = requestedPort > 0 ? 1 : MAX_PORT_SCAN_SPAN;
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            int candidate = selectCandidatePort(currentPrimaryPort, usedPorts, requestedPort, attempt);
            if (candidate <= 0) {
                break;
            }
            if (server.startFixed(candidate, currentAllowLan, displayId)) {
                extraBindings.put(displayId, server);
                return new BindResult(true, displayId, server.getListeningPort(), "");
            }
            lastErr = server.getLastError().isEmpty() ? "bind failed on port " + candidate : server.getLastError();
            usedPorts.add(candidate);
        }
        server.shutdown();
        ops.unpinDisplay(displayId);
        return new BindResult(false, displayId, -1, lastErr);
    }

    synchronized boolean unbindDisplay(int displayId) {
        VirtualAdbServer extra = extraBindings.remove(displayId);
        if (extra != null) {
            extra.shutdown();
            ops.unpinDisplay(displayId);
            return true;
        }
        if (primary.getBoundDisplayId() == displayId) {
            primary.setBoundDisplayId(-1);
            ops.unpinDisplay(displayId);
            return true;
        }
        return false;
    }

    synchronized void pruneDeadDisplayBindings() {
        Iterator<Map.Entry<Integer, VirtualAdbServer>> it = extraBindings.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, VirtualAdbServer> entry = it.next();
            int did = entry.getKey();
            if (!ops.isDisplayAlive(did)) {
                it.remove();
                entry.getValue().shutdown();
            }
        }
        int primaryBound = primary.getBoundDisplayId();
        if (primaryBound > 0 && !ops.isDisplayAlive(primaryBound)) {
            primary.setBoundDisplayId(-1);
        }
    }

    synchronized void shutdown() {
        stopAllExtraBindingsLocked();
        primary.shutdown();
        ops.unpinAllDisplays();
        sharedClientExecutor.shutdownNow();
        sharedStreamExecutor.shutdownNow();
    }

    synchronized JSONObject buildStatusJson() {
        pruneDeadDisplayBindings();
        JSONObject root = primary.buildStatusJson();
        JSONArray bindings = new JSONArray();
        int primaryBound = primary.getBoundDisplayId();
        if (primary.isRunning() && primaryBound > 0) {
            bindings.put(buildBindingJson(
                    primaryBound,
                    primary.getListeningPort(),
                    primary.getBindHost(),
                    primary.isAllowLan(),
                    primary.getActiveClients(),
                    true,
                    safePackageName(primaryBound),
                    primary.getLastError()
            ));
        }
        for (Map.Entry<Integer, VirtualAdbServer> entry : extraBindings.entrySet()) {
            int did = entry.getKey();
            VirtualAdbServer server = entry.getValue();
            if (server.isRunning()) {
                bindings.put(buildBindingJson(
                        did,
                        server.getListeningPort(),
                        server.getBindHost(),
                        server.isAllowLan(),
                        server.getActiveClients(),
                        false,
                        safePackageName(did),
                        server.getLastError()
                ));
            }
        }
        try {
            root.put("bindings", bindings);
        } catch (Throwable ignored) {
        }
        return root;
    }

    private JSONObject buildBindingJson(
            int displayId,
            int port,
            String bindHost,
            boolean allowLan,
            int activeClients,
            boolean isPrimary,
            String packageName,
            String error
    ) {
        JSONObject obj = new JSONObject();
        try {
            obj.put("displayId", displayId);
            obj.put("port", port);
            obj.put("bindHost", bindHost != null ? bindHost : "127.0.0.1");
            obj.put("allowLan", allowLan);
            obj.put("activeClients", activeClients);
            obj.put("primary", isPrimary);
            obj.put("packageName", packageName != null ? packageName : "");
            obj.put("error", error != null ? error : "");
        } catch (Throwable ignored) {
        }
        return obj;
    }

    private String safePackageName(int displayId) {
        String pkg = ops.getDisplayPackageName(displayId);
        return pkg != null ? pkg : "";
    }

    private void stopAllExtraBindingsLocked() {
        for (VirtualAdbServer server : extraBindings.values()) {
            server.shutdown();
        }
        extraBindings.clear();
    }
}
