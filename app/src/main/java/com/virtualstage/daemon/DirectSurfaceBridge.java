package com.virtualstage.daemon;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import android.view.Surface;
import com.virtualstage.model.StageConstants;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONObject;

/**
 * Bridges VirtualDisplay preview Surface leases for both Shizuku AIDL callers
 * and Root ExternalProviderCaller nonce handoffs.
 */
final class DirectSurfaceBridge {
    private static final String TAG = StageConstants.DAEMON_TAG;

    private final Context systemContext;
    private final String appPackage;
    private final VirtualDisplayPool displayPool;
    private final DirectSurfaceLeaseManager leaseManager;
    private final ConcurrentHashMap<String, IBinder> rootTokens = new ConcurrentHashMap<>();

    DirectSurfaceBridge(Context systemContext, String appPackage, VirtualDisplayPool displayPool) {
        this.systemContext = systemContext;
        this.appPackage = appPackage;
        this.displayPool = displayPool;
        this.leaseManager = new DirectSurfaceLeaseManager(createBackend());
    }

    void releaseAll() {
        leaseManager.releaseAll();
        rootTokens.clear();
    }

    String attach(int displayId, Surface surface, IBinder deathToken) {
        return attachInternal(displayId, surface, deathToken, null);
    }

    void detach(int displayId, IBinder deathToken) {
        if (leaseManager.detach(displayId, deathToken)) {
            Log.i(TAG, "PREVIEW_DIRECT stopped D#" + displayId);
        }
    }

    String queryState(int displayId, IBinder deathToken) {
        if (deathToken == null) {
            DirectSurfaceLeaseManager.Geometry geo = leaseManager.querySlotGeometry(displayId);
            try {
                if (geo == null) {
                    return new JSONObject()
                            .put("ok", false)
                            .put("active", false)
                            .put("error", "display unavailable")
                            .toString();
                }
                return new JSONObject()
                        .put("ok", true)
                        .put("active", false)
                        .put("logicalWidth", geo.logicalWidth)
                        .put("logicalHeight", geo.logicalHeight)
                        .put("rotation", geo.rotation)
                        .put("slotWidth", geo.slotWidth)
                        .put("slotHeight", geo.slotHeight)
                        .toString();
            } catch (Throwable t) {
                return StageDaemon.errorJson(t.getMessage());
            }
        }
        DirectSurfaceLeaseManager.QueryResult res = leaseManager.queryState(displayId, deathToken);
        try {
            if (!res.active || res.geometry == null) {
                return new JSONObject()
                        .put("ok", true)
                        .put("active", false)
                        .toString();
            }
            return new JSONObject()
                    .put("ok", true)
                    .put("active", true)
                    .put("logicalWidth", res.geometry.logicalWidth)
                    .put("logicalHeight", res.geometry.logicalHeight)
                    .put("rotation", res.geometry.rotation)
                    .put("slotWidth", res.geometry.slotWidth)
                    .put("slotHeight", res.geometry.slotHeight)
                    .toString();
        } catch (Throwable t) {
            return StageDaemon.errorJson(t.getMessage());
        }
    }

    String handleRootAttachCommand(String cmdLine) throws Exception {
        String[] dsParts = cmdLine.split("\\s+");
        if (dsParts.length < 3) return StageDaemon.errorJson("missing DIRECT_SURFACE_ATTACH args");
        int did = Integer.parseInt(dsParts[1]);
        String nonce = dsParts[2].trim();
        if (did <= 0 || nonce.isEmpty() || nonce.length() > 64) {
            return StageDaemon.errorJson("invalid DIRECT_SURFACE_ATTACH args");
        }
        int userId = 0;
        if (dsParts.length >= 4) {
            userId = Math.max(0, Integer.parseInt(dsParts[3]));
        }
        Bundle result = ExternalProviderCaller.call(
                systemContext,
                appPackage + DirectSurfaceProvider.AUTHORITY_SUFFIX,
                userId,
                DirectSurfaceProvider.METHOD_TAKE_SURFACE,
                nonce,
                null
        );
        if (result == null) {
            return new JSONObject()
                    .put("ok", false)
                    .put("active", false)
                    .put("error", "surface handoff failed")
                    .toString();
        }
        result.setClassLoader(Surface.class.getClassLoader());
        int offeredDisplayId = result.getInt(DirectSurfaceProvider.EXTRA_DISPLAY_ID, -1);
        Surface surface = Build.VERSION.SDK_INT >= 33
                ? result.getParcelable(DirectSurfaceProvider.EXTRA_SURFACE, Surface.class)
                : readLegacyParcelableSurface(result);
        IBinder deathToken = result.getBinder(DirectSurfaceProvider.EXTRA_DEATH_TOKEN);
        if (offeredDisplayId != did || surface == null || deathToken == null) {
            if (surface != null) {
                try {
                    surface.release();
                } catch (Throwable ignored) {
                }
            }
            return new JSONObject()
                    .put("ok", false)
                    .put("active", false)
                    .put("error", "invalid surface handoff bundle")
                    .toString();
        }
        rootTokens.put(nonce, deathToken);
        return attachInternal(
                did,
                surface,
                deathToken,
                () -> rootTokens.remove(nonce, deathToken)
        );
    }

    String handleRootDetachCommand(String cmdLine) throws Exception {
        String[] dsParts = cmdLine.split("\\s+");
        if (dsParts.length < 3) return StageDaemon.errorJson("missing DIRECT_SURFACE_DETACH args");
        int did = Integer.parseInt(dsParts[1]);
        String nonce = dsParts[2].trim();
        IBinder token = rootTokens.remove(nonce);
        if (token != null) {
            detach(did, token);
        }
        return new JSONObject().put("ok", true).toString();
    }

    String handleRootQueryCommand(String cmdLine) throws Exception {
        String[] dsParts = cmdLine.split("\\s+");
        if (dsParts.length < 2) return StageDaemon.errorJson("missing displayId");
        int did = Integer.parseInt(dsParts[1]);
        if (dsParts.length < 3) {
            return queryState(did, null);
        }
        String nonce = dsParts[2].trim();
        IBinder token = rootTokens.get(nonce);
        if (token == null) {
            return new JSONObject().put("ok", true).put("active", false).toString();
        }
        return queryState(did, token);
    }

    private String attachInternal(
            int displayId,
            Surface surface,
            IBinder deathToken,
            Runnable extraCleanup
    ) {
        Runnable releaseSurface = () -> {
            if (extraCleanup != null) {
                try {
                    extraCleanup.run();
                } catch (Throwable ignored) {
                }
            }
            try {
                if (surface != null) surface.release();
            } catch (Throwable ignored) {
            }
        };
        DirectSurfaceLeaseManager.AttachResult res = leaseManager.attach(
                displayId,
                surface,
                surface != null && surface.isValid(),
                deathToken,
                releaseSurface
        );
        try {
            if (!res.ok || res.geometry == null) {
                return new JSONObject()
                        .put("ok", false)
                        .put("active", false)
                        .put("error", res.error)
                        .toString();
            }
            Log.i(TAG, "PREVIEW_DIRECT started D#" + displayId
                    + " logical=" + res.geometry.logicalWidth + "x" + res.geometry.logicalHeight
                    + " slot=" + res.geometry.slotWidth + "x" + res.geometry.slotHeight
                    + " rot=" + res.geometry.rotation);
            return new JSONObject()
                    .put("ok", true)
                    .put("active", true)
                    .put("displayId", displayId)
                    .put("logicalWidth", res.geometry.logicalWidth)
                    .put("logicalHeight", res.geometry.logicalHeight)
                    .put("rotation", res.geometry.rotation)
                    .put("slotWidth", res.geometry.slotWidth)
                    .put("slotHeight", res.geometry.slotHeight)
                    .toString();
        } catch (Throwable t) {
            return StageDaemon.errorJson(t.getMessage());
        }
    }

    private DirectSurfaceLeaseManager.SurfaceLeaseBackend createBackend() {
        return new DirectSurfaceLeaseManager.SurfaceLeaseBackend() {
            @Override
            public DirectSurfaceLeaseManager.AttachHandle attach(int displayId, Surface surface) {
                VirtualDisplayPool.SurfaceLease lease = displayPool.attachPreviewSurface(displayId, surface);
                if (lease == null) return null;
                VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
                if (slot == null || slot.frameHolder.released) {
                    displayPool.detachPreviewSurface(lease);
                    return null;
                }
                VirtualDisplayPool.DisplayGeometry geo = displayPool.queryDisplayGeometry(slot);
                return new DirectSurfaceLeaseManager.AttachHandle(
                        lease,
                        new DirectSurfaceLeaseManager.Geometry(
                                geo.logicalWidth,
                                geo.logicalHeight,
                                geo.rotation,
                                slot.width,
                                slot.height
                        )
                );
            }

            @Override
            public boolean isLeaseActive(Object leaseHandle) {
                return leaseHandle instanceof VirtualDisplayPool.SurfaceLease
                        && displayPool.isLeaseActive((VirtualDisplayPool.SurfaceLease) leaseHandle);
            }

            @Override
            public void detach(Object leaseHandle) {
                if (leaseHandle instanceof VirtualDisplayPool.SurfaceLease) {
                    displayPool.detachPreviewSurface((VirtualDisplayPool.SurfaceLease) leaseHandle);
                }
            }

            @Override
            public DirectSurfaceLeaseManager.Geometry queryGeometry(int displayId) {
                VirtualDisplayPool.StageSlot slot = displayPool.findSlotByDisplayId(displayId);
                if (slot == null || slot.frameHolder.released) return null;
                VirtualDisplayPool.DisplayGeometry geo = displayPool.queryDisplayGeometry(slot);
                return new DirectSurfaceLeaseManager.Geometry(
                        geo.logicalWidth,
                        geo.logicalHeight,
                        geo.rotation,
                        slot.width,
                        slot.height
                );
            }
        };
    }

    @SuppressWarnings("deprecation")
    private static Surface readLegacyParcelableSurface(Bundle bundle) {
        return bundle.getParcelable(DirectSurfaceProvider.EXTRA_SURFACE);
    }
}
