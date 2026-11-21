package com.phantomstage.daemon;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.hardware.display.VirtualDisplayConfig;
import android.media.Image;
import android.media.ImageReader;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import com.phantomstage.model.PreviewPacketCodec;
import com.phantomstage.model.StageConfig;
import com.phantomstage.model.StageConstants;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Root app_process daemon managing VirtualDisplay lifecycle, ImageReader consumer,
 * task staging (moveRootTaskToDisplay), PARTIAL_WAKE_LOCK, and battery/timeout watchdogs.
 */
@SuppressLint("PrivateApi")
public final class StageDaemon {
    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final String APP_PACKAGE = "io.github.linoleic.phantomstage";
    private static final int FLAG_RECEIVER_INCLUDE_BACKGROUND = 0x01000000;

    private final Context systemContext;
    private final DisplayManager displayManager;
    private final PowerManager powerManager;
    private final Object atm;
    private final Method moveRootTaskMethod;
    private final Method getTasksOnDisplayMethod;

    private final HandlerThread frameThread = new HandlerThread("PhantomStage-Frames");
    private final Handler frameHandler;
    private final Object vdLock = new Object();
    private final java.util.LinkedHashMap<Integer, StageSlot> slots = new java.util.LinkedHashMap<>();
    private final AtomicLong slotSeq = new AtomicLong(0L);
    private PowerManager.WakeLock wakeLock;

    private final AtomicLong frameCount = new AtomicLong(0L);
    private final AtomicLong lastFrameMs = new AtomicLong(0L);
    private final AtomicBoolean running = new AtomicBoolean(true);

    private int cachedAppUid = -1;

    private StageDaemon(Context ctx) throws Exception {
        this.systemContext = ctx;
        this.displayManager = ctx.getSystemService(DisplayManager.class);
        this.powerManager = ctx.getSystemService(PowerManager.class);

        Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
        this.atm = atmClass.getMethod("getService").invoke(null);
        this.moveRootTaskMethod = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
        this.getTasksOnDisplayMethod = atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class);

        this.frameThread.start();
        this.frameHandler = new Handler(frameThread.getLooper());
        refreshAppUid();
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

    public static void main(String[] args) throws Exception {
        if (args != null && args.length > 0 && !"--serve".equals(args[0])) {
            String cmd = "--cmd".equals(args[0]) && args.length > 1
                    ? String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))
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

    private static String sendLocalCommand(String cmd) {
        try (LocalSocket sock = new LocalSocket()) {
            sock.connect(new android.net.LocalSocketAddress(
                    StageConstants.DAEMON_SOCKET_NAME,
                    android.net.LocalSocketAddress.Namespace.ABSTRACT));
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
                    StageConfig cfg = readConfig();
                    int pct = readBatteryPercent();
                    if (pct >= 0 && cfg.getMinBatteryPercent() > 0 && pct <= cfg.getMinBatteryPercent()) {
                        if (isBlackoutActiveFromBeacon()) {
                            Log.w(TAG, "Battery " + pct + "% <= min " + cfg.getMinBatteryPercent() + "%, forcing blackout off");
                            sendSystemBroadcast(StageConstants.ACTION_BLACKOUT_OFF, "low_battery");
                        }
                    }
                    reapDeadSlots();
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
        LocalServerSocket server = new LocalServerSocket(StageConstants.DAEMON_SOCKET_NAME);
        Log.i(TAG, "StageDaemon listening on @" + StageConstants.DAEMON_SOCKET_NAME + " pid=" + Process.myPid());
        while (running.get()) {
            LocalSocket client = server.accept();
            new Thread(() -> handleClient(client), "PhantomStage-Client").start();
        }
        server.close();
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
            String line = readAsciiLine(rawIn, 4096);
            String trimmed = line == null ? "" : line.trim();
            String upper = trimmed.toUpperCase();
            if (upper.startsWith("SNAPSHOT_BIN")) {
                handleSnapshotBinCommand(trimmed, rawOut);
                return;
            }
            if (upper.startsWith("PREVIEW_STREAM")) {
                handlePreviewStreamCommand(trimmed, rawOut);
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

    private static String readAsciiLine(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(64);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r' && buf.size() < maxBytes) {
                buf.write(b);
            }
        }
        if (b == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private String handleCommand(String cmdLine) {
        try {
            if (cmdLine.isEmpty()) return errorJson("empty command");
            String[] parts = cmdLine.split("\\s+", 3);
            String op = parts[0].toUpperCase();
            switch (op) {
                case "PING":
                    return new JSONObject().put("ok", true).put("pid", Process.myPid()).toString();
                case "STATUS":
                    return buildStatusJson().toString();
                case "ENSURE_VD": {
                    StageConfig cfg = readConfig();
                    int id = ensureVirtualDisplay(cfg.getVirtualWidth(), cfg.getVirtualHeight(), cfg.getVirtualDpi());
                    return buildStatusJson().put("vdId", id).toString();
                }
                case "RELEASE_VD":
                    unstageAllTasks();
                    releaseVirtualDisplay();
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
                    reapReturnedTaskSlot(tid);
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
                case "SHUTDOWN":
                    unstageAllTasks();
                    releaseVirtualDisplay();
                    running.set(false);
                    return new JSONObject().put("ok", true).toString();
                default:
                    return errorJson("unknown command: " + op);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Command failed: " + cmdLine, t);
            return errorJson(t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private int ensureVirtualDisplay(int w, int h, int dpi) {
        reapDeadSlots();
        synchronized (vdLock) {
            for (StageSlot slot : slots.values()) {
                if (slot.width == w && slot.height == h && slot.dpi == dpi && slot.ownerTaskId <= 0) {
                    return slot.displayId;
                }
            }
            return createSlotLocked(w, h, dpi).displayId;
        }
    }

    private StageSlot createSlotLocked(int w, int h, int dpi) {
        long seq = slotSeq.incrementAndGet();
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 4);
        AtomicLong slotFrames = new AtomicLong(0L);
        AtomicLong slotLastMs = new AtomicLong(0L);
        FrameHolder frameHolder = new FrameHolder();
        reader.setOnImageAvailableListener(r -> {
            synchronized (frameHolder.lock) {
                if (frameHolder.released) {
                    try (Image ignored = r.acquireLatestImage()) {
                    } catch (Throwable ignored2) {
                    }
                    return;
                }
                Image next = null;
                try {
                    next = r.acquireLatestImage();
                } catch (Throwable t) {
                    if (frameHolder.heldImage != null) {
                        try { frameHolder.heldImage.close(); } catch (Throwable ignored) {}
                        frameHolder.heldImage = null;
                    }
                    try {
                        next = r.acquireLatestImage();
                    } catch (Throwable ignored) {
                    }
                }
                if (next != null) {
                    if (frameHolder.heldImage != null) {
                        try { frameHolder.heldImage.close(); } catch (Throwable ignored) {}
                    }
                    frameHolder.heldImage = next;
                    long now = System.currentTimeMillis();
                    long slotSeqNum = slotFrames.incrementAndGet();
                    frameHolder.heldFrameSeq = slotSeqNum;
                    slotLastMs.set(now);
                    frameCount.incrementAndGet();
                    lastFrameMs.set(now);
                    frameHolder.lock.notifyAll();
                }
            }
        }, frameHandler);

        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                | (1 << 6)   // SUPPORTS_TOUCH
                | (1 << 10)  // TRUSTED
                | (1 << 11)  // OWN_DISPLAY_GROUP
                | (1 << 12)  // ALWAYS_UNLOCKED
                | (1 << 14)  // OWN_FOCUS
                | (1 << 16); // STEAL_TOP_FOCUS_DISABLED

        VirtualDisplayConfig.Builder builder = new VirtualDisplayConfig.Builder("PhantomStage-" + seq, w, h, dpi)
                .setFlags(flags)
                .setSurface(reader.getSurface());
        try {
            VirtualDisplayConfig.Builder.class
                    .getMethod("setIgnoreActivitySizeRestrictions", boolean.class)
                    .invoke(builder, true);
        } catch (Throwable ignored) {
        }

        VirtualDisplay vd = displayManager.createVirtualDisplay(
                builder.build(),
                frameHandler,
                new VirtualDisplay.Callback() {
                    @Override public void onPaused() { Log.i(TAG, "VirtualDisplay #" + seq + " paused"); }
                    @Override public void onResumed() { Log.i(TAG, "VirtualDisplay #" + seq + " resumed"); }
                    @Override public void onStopped() { Log.i(TAG, "VirtualDisplay #" + seq + " stopped"); }
                }
        );
        int id = vd.getDisplay().getDisplayId();
        PowerManager.WakeLock displayWakeLock = acquireDisplayWakeLockIfIsolated(vd.getDisplay());
        StageSlot slot = new StageSlot(id, vd, reader, frameHolder, displayWakeLock, w, h, dpi, slotFrames, slotLastMs);
        slots.put(id, slot);
        Log.i(TAG, "Created VirtualDisplay slot #" + seq + " id=" + id + " (" + w + "x" + h + "@" + dpi + ") dispWL=" + (displayWakeLock != null));
        return slot;
    }

    @SuppressWarnings("deprecation")
    private PowerManager.WakeLock acquireDisplayWakeLockIfIsolated(android.view.Display display) {
        if (powerManager == null || display == null) return null;
        try {
            Class<?> diClass = Class.forName("android.view.DisplayInfo");
            Object info = diClass.getConstructor().newInstance();
            display.getClass().getMethod("getDisplayInfo", diClass).invoke(display, info);
            int groupId = diClass.getField("displayGroupId").getInt(info);
            if (groupId <= 0) {
                Log.i(TAG, "Display " + display.getDisplayId() + " shares group 0, skipping screen wakeLock");
                return null;
            }
            Method newWl = PowerManager.class.getMethod("newWakeLock", int.class, String.class, int.class);
            PowerManager.WakeLock wl = (PowerManager.WakeLock) newWl.invoke(
                    powerManager,
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK,
                    "PhantomStage:VD-" + display.getDisplayId(),
                    display.getDisplayId()
            );
            if (wl != null) {
                wl.setReferenceCounted(false);
                wl.acquire();
            }
            return wl;
        } catch (Throwable t) {
            Log.w(TAG, "Per-display wakeLock unavailable: " + t.getMessage());
            return null;
        }
    }

    private void releaseVirtualDisplay() {
        synchronized (vdLock) {
            for (StageSlot slot : new ArrayList<>(slots.values())) {
                releaseSlotLocked(slot);
            }
            slots.clear();
            releaseWakeLock();
        }
    }

    private void releaseSlotLocked(StageSlot slot) {
        slots.remove(slot.displayId);
        synchronized (slot.frameHolder.lock) {
            slot.frameHolder.released = true;
            if (slot.frameHolder.heldImage != null) {
                try { slot.frameHolder.heldImage.close(); } catch (Throwable ignored) {}
                slot.frameHolder.heldImage = null;
            }
            slot.frameHolder.lock.notifyAll();
        }
        if (slot.displayWakeLock != null) {
            try {
                if (slot.displayWakeLock.isHeld()) slot.displayWakeLock.release();
            } catch (Throwable ignored) {}
        }
        try { slot.virtualDisplay.release(); } catch (Throwable ignored) {}
        try { slot.imageReader.close(); } catch (Throwable ignored) {}
        Log.i(TAG, "Released VirtualDisplay id=" + slot.displayId);
    }

    private StageSlot findSlotByDisplayId(int displayId) {
        synchronized (vdLock) {
            return slots.get(displayId);
        }
    }

    private void handleSnapshotBinCommand(String cmdLine, OutputStream rawOut) throws IOException {
        String[] parts = cmdLine.split("\\s+");
        int displayId = parseIntOrDefault(parts, 1, -1);
        int maxEdge = clampInt(parseIntOrDefault(parts, 2, 320), 64, 2160);
        int quality = clampInt(parseIntOrDefault(parts, 3, 70), 20, 95);
        long knownSeq = parseLongOrDefault(parts, 4, -1L);

        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(rawOut));
        StageSlot slot = findSlotByDisplayId(displayId);
        if (slot == null) {
            PreviewPacketCodec.writePacket(out, StageConstants.PREVIEW_STATUS_UNAVAILABLE, 0, 0, 0L, null);
            out.flush();
            return;
        }
        CaptureResult res = captureSlotJpeg(slot, maxEdge, quality, knownSeq);
        PreviewPacketCodec.writePacket(out, res.status, res.width, res.height, res.frameSeq, res.jpeg);
        out.flush();
    }

    private void handlePreviewStreamCommand(String cmdLine, OutputStream rawOut) throws IOException {
        String[] parts = cmdLine.split("\\s+");
        int displayId = parseIntOrDefault(parts, 1, -1);
        int maxEdge = clampInt(parseIntOrDefault(parts, 2, 880), 160, 2160);
        int quality = clampInt(parseIntOrDefault(parts, 3, 78), 25, 95);
        int targetFps = clampInt(parseIntOrDefault(parts, 4, 15), 1, 24);
        long minIntervalMs = Math.max(40L, 1000L / targetFps);

        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(rawOut));
        long lastSentSeq = -1L;
        long lastPushMs = 0L;
        long lastHeartbeatMs = 0L;

        while (running.get()) {
            StageSlot slot = findSlotByDisplayId(displayId);
            if (slot == null || slot.frameHolder.released) {
                PreviewPacketCodec.writePacket(out, StageConstants.PREVIEW_STATUS_CLOSED, 0, 0, Math.max(0L, lastSentSeq), null);
                out.flush();
                break;
            }
            long now = System.currentTimeMillis();
            long elapsedSincePush = now - lastPushMs;
            if (lastSentSeq < 0 || elapsedSincePush >= minIntervalMs) {
                CaptureResult res = captureSlotJpeg(slot, maxEdge, quality, lastSentSeq);
                if (res.status == StageConstants.PREVIEW_STATUS_FRAME && res.jpeg != null) {
                    PreviewPacketCodec.writePacket(out, StageConstants.PREVIEW_STATUS_FRAME, res.width, res.height, res.frameSeq, res.jpeg);
                    out.flush();
                    lastSentSeq = res.frameSeq;
                    lastPushMs = System.currentTimeMillis();
                    lastHeartbeatMs = lastPushMs;
                    continue;
                }
            }

            if (System.currentTimeMillis() - lastHeartbeatMs >= 650L) {
                PreviewPacketCodec.writePacket(out, StageConstants.PREVIEW_STATUS_UNCHANGED, slot.width, slot.height, Math.max(0L, lastSentSeq), null);
                out.flush();
                lastHeartbeatMs = System.currentTimeMillis();
            }

            long waitMs = (lastSentSeq >= 0 && System.currentTimeMillis() - lastPushMs < minIntervalMs)
                    ? Math.max(15L, minIntervalMs - (System.currentTimeMillis() - lastPushMs))
                    : 300L;
            synchronized (slot.frameHolder.lock) {
                if (slot.frameHolder.released) continue;
                if (slot.frameHolder.heldFrameSeq == lastSentSeq || waitMs < minIntervalMs) {
                    try {
                        slot.frameHolder.lock.wait(waitMs);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }

    private CaptureResult captureSlotJpeg(StageSlot slot, int maxEdge, int quality, long knownSeq) {
        Bitmap copiedBmp = null;
        int imgW = 0;
        int imgH = 0;
        long seq = 0L;
        synchronized (slot.frameHolder.lock) {
            if (slot.frameHolder.released || slot.frameHolder.heldImage == null) {
                return new CaptureResult(StageConstants.PREVIEW_STATUS_UNAVAILABLE, slot.width, slot.height, slot.frameHolder.heldFrameSeq, null);
            }
            seq = slot.frameHolder.heldFrameSeq;
            if (knownSeq >= 0 && seq == knownSeq) {
                return new CaptureResult(StageConstants.PREVIEW_STATUS_UNCHANGED, slot.width, slot.height, seq, null);
            }
            Image img = slot.frameHolder.heldImage;
            Image.Plane[] planes = img.getPlanes();
            if (planes == null || planes.length == 0) {
                return new CaptureResult(StageConstants.PREVIEW_STATUS_UNAVAILABLE, slot.width, slot.height, seq, null);
            }
            imgW = img.getWidth();
            imgH = img.getHeight();
            Image.Plane plane = planes[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            buf.rewind();
            if (pixelStride == 4 && rowStride >= imgW * 4 && rowStride % 4 == 0) {
                int stridePixels = rowStride / 4;
                copiedBmp = Bitmap.createBitmap(stridePixels, imgH, Bitmap.Config.ARGB_8888);
                copiedBmp.copyPixelsFromBuffer(buf);
            } else {
                byte[] tight = new byte[imgW * imgH * 4];
                byte[] rowBuf = new byte[rowStride];
                int dstOff = 0;
                for (int y = 0; y < imgH; y++) {
                    int remaining = Math.min(rowStride, buf.remaining());
                    buf.get(rowBuf, 0, remaining);
                    if (pixelStride == 4) {
                        System.arraycopy(rowBuf, 0, tight, dstOff, imgW * 4);
                        dstOff += imgW * 4;
                    } else {
                        for (int x = 0; x < imgW; x++) {
                            int srcOff = x * pixelStride;
                            tight[dstOff++] = rowBuf[srcOff];
                            tight[dstOff++] = rowBuf[srcOff + 1];
                            tight[dstOff++] = rowBuf[srcOff + 2];
                            tight[dstOff++] = rowBuf[srcOff + 3];
                        }
                    }
                }
                copiedBmp = Bitmap.createBitmap(imgW, imgH, Bitmap.Config.ARGB_8888);
                copiedBmp.copyPixelsFromBuffer(ByteBuffer.wrap(tight));
            }
        }

        Bitmap cropped = null;
        Bitmap scaled = null;
        try {
            Bitmap active = copiedBmp;
            if (active.getWidth() != imgW || active.getHeight() != imgH) {
                cropped = Bitmap.createBitmap(active, 0, 0, imgW, imgH);
                active = cropped;
            }
            int longest = Math.max(imgW, imgH);
            if (maxEdge > 0 && longest > maxEdge) {
                float scale = (float) maxEdge / (float) longest;
                int tw = Math.max(1, Math.round(imgW * scale));
                int th = Math.max(1, Math.round(imgH * scale));
                scaled = Bitmap.createScaledBitmap(active, tw, th, true);
                active = scaled;
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream(32 * 1024);
            active.compress(Bitmap.CompressFormat.JPEG, quality, baos);
            return new CaptureResult(StageConstants.PREVIEW_STATUS_FRAME, imgW, imgH, seq, baos.toByteArray());
        } catch (Throwable t) {
            Log.w(TAG, "captureSlotJpeg failed on D#" + slot.displayId + ": " + t.getMessage());
            return new CaptureResult(StageConstants.PREVIEW_STATUS_UNAVAILABLE, imgW, imgH, seq, null);
        } finally {
            if (scaled != null && !scaled.isRecycled()) scaled.recycle();
            if (cropped != null && !cropped.isRecycled()) cropped.recycle();
            if (copiedBmp != null && !copiedBmp.isRecycled()) copiedBmp.recycle();
        }
    }

    private static int parseIntOrDefault(String[] parts, int idx, int def) {
        if (parts == null || idx >= parts.length) return def;
        try { return Integer.parseInt(parts[idx]); } catch (Throwable ignored) { return def; }
    }

    private static long parseLongOrDefault(String[] parts, int idx, long def) {
        if (parts == null || idx >= parts.length) return def;
        try { return Long.parseLong(parts[idx]); } catch (Throwable ignored) { return def; }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private List<StageSlot> snapshotSlots() {
        synchronized (vdLock) {
            return new ArrayList<>(slots.values());
        }
    }

    private void reapReturnedTaskSlot(int taskId) {
        if (taskId > 0) {
            synchronized (vdLock) {
                for (StageSlot slot : snapshotSlots()) {
                    if (slot.ownerTaskId == taskId) {
                        slot.stagingDeadlineMs = 0L;
                    }
                }
            }
        }
        reapDeadSlots();
        syncWakeLock();
    }

    private void reapDeadSlots() {
        long now = System.currentTimeMillis();
        for (StageSlot slot : snapshotSlots()) {
            if (slot.ownerTaskId <= 0 || now < slot.stagingDeadlineMs) continue;
            try {
                if (queryTasksOnDisplay(slot.displayId).isEmpty()) {
                    synchronized (vdLock) {
                        if (slots.containsKey(slot.displayId) && System.currentTimeMillis() >= slot.stagingDeadlineMs) {
                            releaseSlotLocked(slot);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private int allocateSlotForTask(int taskId, StageConfig cfg) {
        long deadline = System.currentTimeMillis() + 3000L;
        for (StageSlot slot : snapshotSlots()) {
            if (slot.ownerTaskId == taskId) {
                slot.stagingDeadlineMs = deadline;
                return slot.displayId;
            }
            try {
                for (TaskSummary t : queryTasksOnDisplay(slot.displayId)) {
                    if (t.taskId == taskId) {
                        slot.ownerTaskId = taskId;
                        slot.stagingDeadlineMs = deadline;
                        return slot.displayId;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        reapDeadSlots();
        synchronized (vdLock) {
            int w = cfg.getVirtualWidth();
            int h = cfg.getVirtualHeight();
            int dpi = cfg.getVirtualDpi();
            for (StageSlot slot : slots.values()) {
                if (slot.ownerTaskId <= 0 && slot.width == w && slot.height == h && slot.dpi == dpi) {
                    try {
                        if (queryTasksOnDisplay(slot.displayId).isEmpty()) {
                            slot.ownerTaskId = taskId;
                            slot.stagingDeadlineMs = deadline;
                            return slot.displayId;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            StageSlot created = createSlotLocked(w, h, dpi);
            created.ownerTaskId = taskId;
            created.stagingDeadlineMs = deadline;
            return created.displayId;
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
        // Check if already staged in any slot
        for (StageSlot slot : snapshotSlots()) {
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
        int targetVd = allocateSlotForTask(taskId, cfg);
        moveRootTaskMethod.invoke(atm, taskId, targetVd);
        syncWakeLock();
        Log.i(TAG, "Staged task #" + taskId + " -> D#" + targetVd + " (active VDs=" + snapshotSlots().size() + ")");
        return taskId;
    }

    private void unstageTask(int taskId) throws Exception {
        moveRootTaskMethod.invoke(atm, taskId, 0);
        for (StageSlot slot : snapshotSlots()) {
            boolean empty = false;
            try {
                empty = queryTasksOnDisplay(slot.displayId).isEmpty();
            } catch (Throwable ignored) {
            }
            if (slot.ownerTaskId == taskId || (slot.ownerTaskId > 0 && empty)) {
                synchronized (vdLock) {
                    if (slots.containsKey(slot.displayId)) {
                        releaseSlotLocked(slot);
                    }
                }
            }
        }
        syncWakeLock();
        Log.i(TAG, "Unstaged task #" + taskId + " -> D#0");
    }

    private void unstageAllTasks() {
        for (StageSlot slot : snapshotSlots()) {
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
            synchronized (vdLock) {
                if (slots.containsKey(slot.displayId)) {
                    releaseSlotLocked(slot);
                }
            }
        }
        syncWakeLock();
    }

    private void syncWakeLock() {
        boolean need = false;
        for (StageSlot slot : snapshotSlots()) {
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
            try { wakeLock.release(); } catch (Throwable ignored) {}
        }
    }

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
        reapDeadSlots();
        List<StageSlot> activeSlots = snapshotSlots();
        JSONArray vdIdsArr = new JSONArray();
        List<TaskSummary> staged = new ArrayList<>();
        int primaryVd = -1;
        for (StageSlot slot : activeSlots) {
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
                .put("frameCount", frameCount.get())
                .put("lastFrameMs", lastFrameMs.get())
                .put("wakeLockHeld", wakeLock != null && wakeLock.isHeld())
                .put("batteryPercent", readBatteryPercent())
                .put("stagedTasks", toJsonArray(staged))
                .put("display0Tasks", toJsonArray(d0));
    }

    private JSONObject buildPreviewJson() throws Exception {
        List<StageSlot> activeSlots = snapshotSlots();
        int primaryVd = activeSlots.isEmpty() ? -1 : activeSlots.get(0).displayId;
        return new JSONObject()
                .put("ok", true)
                .put("vdId", primaryVd)
                .put("vdCount", activeSlots.size())
                .put("frameCount", frameCount.get());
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
            try { userId = c.getField("userId").getInt(obj); } catch (Throwable ignored) {}
            boolean visible = c.getField("visible").getBoolean(obj);
            boolean isRunning = c.getField("isRunning").getBoolean(obj);
            Object top = c.getField("topActivity").get(obj);
            String topStr = top != null ? top.toString() : "";
            String pkg = "";
            if (top != null) {
                pkg = (String) top.getClass().getMethod("getPackageName").invoke(top);
            }
            boolean isHome = false;
            try {
                Object cfg = c.getField("configuration").get(obj);
                Object winCfg = cfg.getClass().getField("windowConfiguration").get(cfg);
                int actType = (int) winCfg.getClass().getMethod("getActivityType").invoke(winCfg);
                isHome = (actType == 2 || actType == 3); // ACTIVITY_TYPE_HOME or RECENTS
            } catch (Throwable ignored) {}
            if (!pkg.isEmpty()) {
                out.add(new TaskSummary(taskId, pkg, topStr, dId, userId, visible, isRunning, isHome));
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

    private static final class FrameHolder {
        final Object lock = new Object();
        Image heldImage = null;
        long heldFrameSeq = 0L;
        volatile boolean released = false;
    }

    private static final class CaptureResult {
        final int status;
        final int width;
        final int height;
        final long frameSeq;
        final byte[] jpeg;

        CaptureResult(int status, int width, int height, long frameSeq, byte[] jpeg) {
            this.status = status;
            this.width = width;
            this.height = height;
            this.frameSeq = frameSeq;
            this.jpeg = jpeg;
        }
    }

    private static final class StageSlot {
        final int displayId;
        final VirtualDisplay virtualDisplay;
        final ImageReader imageReader;
        final FrameHolder frameHolder;
        final PowerManager.WakeLock displayWakeLock;
        final int width;
        final int height;
        final int dpi;
        final AtomicLong frameCount;
        final AtomicLong lastFrameMs;
        volatile int ownerTaskId = -1;
        volatile long stagingDeadlineMs = 0L;

        StageSlot(int displayId, VirtualDisplay virtualDisplay, ImageReader imageReader,
                  FrameHolder frameHolder, PowerManager.WakeLock displayWakeLock,
                  int width, int height, int dpi, AtomicLong frameCount, AtomicLong lastFrameMs) {
            this.displayId = displayId;
            this.virtualDisplay = virtualDisplay;
            this.imageReader = imageReader;
            this.frameHolder = frameHolder;
            this.displayWakeLock = displayWakeLock;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            this.frameCount = frameCount;
            this.lastFrameMs = lastFrameMs;
        }
    }

    private static final class TaskSummary {
        final int taskId;
        final String packageName;
        final String topActivity;
        final int displayId;
        final int userId;
        final boolean visible;
        final boolean isRunning;
        final boolean isHome;
        long slotFrames = 0L;

        TaskSummary(int taskId, String packageName, String topActivity, int displayId, int userId, boolean visible, boolean isRunning, boolean isHome) {
            this.taskId = taskId;
            this.packageName = packageName;
            this.topActivity = topActivity;
            this.displayId = displayId;
            this.userId = userId;
            this.visible = visible;
            this.isRunning = isRunning;
            this.isHome = isHome;
        }
    }
}
