package com.virtualstage.daemon;

import android.os.IBinder;
import android.os.RemoteException;
import android.view.Surface;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Tracks cross-process Binder Direct Surface preview leases per VirtualDisplay,
 * guarded by caller death tokens so stale closes never clobber newer previews
 * and client crashes automatically restore the fallback ImageReader surface.
 */
final class DirectSurfaceLeaseManager {

    static final class Geometry {
        final int logicalWidth;
        final int logicalHeight;
        final int rotation;
        final int slotWidth;
        final int slotHeight;

        Geometry(int logicalWidth, int logicalHeight, int rotation, int slotWidth, int slotHeight) {
            this.logicalWidth = logicalWidth;
            this.logicalHeight = logicalHeight;
            this.rotation = rotation;
            this.slotWidth = slotWidth;
            this.slotHeight = slotHeight;
        }
    }

    static final class AttachHandle {
        final Object leaseHandle;
        final Geometry geometry;

        AttachHandle(Object leaseHandle, Geometry geometry) {
            this.leaseHandle = leaseHandle;
            this.geometry = geometry;
        }
    }

    interface SurfaceLeaseBackend {
        AttachHandle attach(int displayId, Surface surface);
        boolean isLeaseActive(Object leaseHandle);
        void detach(Object leaseHandle);
        Geometry queryGeometry(int displayId);
    }

    interface DeathMonitor {
        void link(IBinder token, IBinder.DeathRecipient recipient) throws RemoteException;
        void unlink(IBinder token, IBinder.DeathRecipient recipient);
    }

    static final DeathMonitor DEFAULT_DEATH_MONITOR = new DeathMonitor() {
        @Override
        public void link(IBinder token, IBinder.DeathRecipient recipient) throws RemoteException {
            token.linkToDeath(recipient, 0);
        }

        @Override
        public void unlink(IBinder token, IBinder.DeathRecipient recipient) {
            try {
                token.unlinkToDeath(recipient, 0);
            } catch (NoSuchElementException ignored) {
            }
        }
    };

    static final class AttachResult {
        final boolean ok;
        final int displayId;
        final Geometry geometry;
        final String error;

        private AttachResult(boolean ok, int displayId, Geometry geometry, String error) {
            this.ok = ok;
            this.displayId = displayId;
            this.geometry = geometry;
            this.error = error;
        }

        static AttachResult ok(int displayId, Geometry geometry) {
            return new AttachResult(true, displayId, geometry, "");
        }

        static AttachResult error(String error) {
            return new AttachResult(false, -1, null, error != null ? error : "unknown error");
        }
    }

    static final class QueryResult {
        final boolean active;
        final Geometry geometry;

        private QueryResult(boolean active, Geometry geometry) {
            this.active = active;
            this.geometry = geometry;
        }

        static QueryResult active(Geometry geometry) {
            return new QueryResult(true, geometry);
        }

        static QueryResult inactive() {
            return new QueryResult(false, null);
        }
    }

    private static final class ActiveLease {
        final int displayId;
        final Object leaseHandle;
        final IBinder deathToken;
        final IBinder.DeathRecipient recipient;
        final Runnable releaseSurface;

        ActiveLease(
                int displayId,
                Object leaseHandle,
                IBinder deathToken,
                IBinder.DeathRecipient recipient,
                Runnable releaseSurface
        ) {
            this.displayId = displayId;
            this.leaseHandle = leaseHandle;
            this.deathToken = deathToken;
            this.recipient = recipient;
            this.releaseSurface = releaseSurface;
        }
    }

    private final SurfaceLeaseBackend backend;
    private final DeathMonitor deathMonitor;
    private final Object lock = new Object();
    private final Map<Integer, ActiveLease> activeLeases = new HashMap<>();

    DirectSurfaceLeaseManager(SurfaceLeaseBackend backend) {
        this(backend, DEFAULT_DEATH_MONITOR);
    }

    DirectSurfaceLeaseManager(SurfaceLeaseBackend backend, DeathMonitor deathMonitor) {
        this.backend = backend;
        this.deathMonitor = deathMonitor;
    }

    AttachResult attach(
            int displayId,
            Surface surface,
            boolean surfaceValid,
            IBinder deathToken,
            Runnable releaseSurface
    ) {
        if (displayId <= 0 || surface == null || !surfaceValid || deathToken == null) {
            runQuietly(releaseSurface);
            return AttachResult.error("invalid direct surface arguments");
        }

        final AttachHandle handle;
        final ActiveLease previous;
        final IBinder.DeathRecipient recipient = () -> detach(displayId, deathToken);

        synchronized (lock) {
            handle = backend.attach(displayId, surface);
            if (handle == null || handle.leaseHandle == null || handle.geometry == null) {
                runQuietly(releaseSurface);
                return AttachResult.error("display unavailable");
            }

            try {
                deathMonitor.link(deathToken, recipient);
            } catch (RemoteException e) {
                safeDetach(handle.leaseHandle);
                runQuietly(releaseSurface);
                return AttachResult.error("client binder dead");
            }

            previous = activeLeases.put(
                    displayId,
                    new ActiveLease(displayId, handle.leaseHandle, deathToken, recipient, releaseSurface)
            );
        }

        if (previous != null) {
            safeUnlink(previous.deathToken, previous.recipient);
            runQuietly(previous.releaseSurface);
        }

        return AttachResult.ok(displayId, handle.geometry);
    }

    boolean detach(int displayId, IBinder deathToken) {
        if (displayId <= 0 || deathToken == null) {
            return false;
        }
        final ActiveLease active;
        synchronized (lock) {
            ActiveLease cur = activeLeases.get(displayId);
            if (cur == null || cur.deathToken != deathToken) {
                return false;
            }
            activeLeases.remove(displayId);
            active = cur;
        }
        safeUnlink(active.deathToken, active.recipient);
        safeDetach(active.leaseHandle);
        runQuietly(active.releaseSurface);
        return true;
    }

    Geometry querySlotGeometry(int displayId) {
        return displayId > 0 ? backend.queryGeometry(displayId) : null;
    }

    QueryResult queryState(int displayId, IBinder deathToken) {
        if (displayId <= 0 || deathToken == null) {
            return QueryResult.inactive();
        }
        final ActiveLease staleToCleanup;
        synchronized (lock) {
            ActiveLease cur = activeLeases.get(displayId);
            if (cur == null || cur.deathToken != deathToken) {
                return QueryResult.inactive();
            }
            boolean stillActive = backend.isLeaseActive(cur.leaseHandle);
            Geometry geo = stillActive ? backend.queryGeometry(displayId) : null;
            if (!stillActive || geo == null) {
                activeLeases.remove(displayId);
                staleToCleanup = cur;
            } else {
                return QueryResult.active(geo);
            }
        }
        safeUnlink(staleToCleanup.deathToken, staleToCleanup.recipient);
        runQuietly(staleToCleanup.releaseSurface);
        return QueryResult.inactive();
    }

    void releaseAll() {
        final List<ActiveLease> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(activeLeases.values());
            activeLeases.clear();
        }
        for (ActiveLease lease : snapshot) {
            safeUnlink(lease.deathToken, lease.recipient);
            safeDetach(lease.leaseHandle);
            runQuietly(lease.releaseSurface);
        }
    }

    private void safeUnlink(IBinder token, IBinder.DeathRecipient recipient) {
        try {
            deathMonitor.unlink(token, recipient);
        } catch (Throwable ignored) {
        }
    }

    private void safeDetach(Object leaseHandle) {
        try {
            backend.detach(leaseHandle);
        } catch (Throwable ignored) {
        }
    }

    private static void runQuietly(Runnable runnable) {
        if (runnable == null) return;
        try {
            runnable.run();
        } catch (Throwable ignored) {
        }
    }
}
