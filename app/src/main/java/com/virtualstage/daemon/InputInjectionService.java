package com.virtualstage.daemon;

import android.annotation.SuppressLint;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import com.virtualstage.model.StageConstants;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-memory InputEvent injection service for managed VirtualStage virtual displays.
 * Reflection patterns follow scrcpy's InputManager wrapper for Android 11-17 compatibility.
 */
@SuppressLint({"PrivateApi", "BlockedPrivateApi"})
final class InputInjectionService {

    private static final String TAG = StageConstants.DAEMON_TAG;
    private static final int INJECT_INPUT_EVENT_MODE_ASYNC = 0;

    private final VirtualDisplayPool pool;
    private final AtomicBoolean running;

    private final Object inputManager;
    private final Method injectInputEventMethod;
    private final boolean injectHasTargetUid;
    private final Method setDisplayIdMethod;
    private final String backendName;

    InputInjectionService(VirtualDisplayPool pool, AtomicBoolean running) {
        this.pool = pool;
        this.running = running;

        Method setDisp = null;
        try {
            setDisp = InputEvent.class.getMethod("setDisplayId", int.class);
        } catch (Throwable ignored) {
            try {
                setDisp = InputEvent.class.getDeclaredMethod("setDisplayId", int.class);
                setDisp.setAccessible(true);
            } catch (Throwable t) {
                Log.w(TAG, "InputEvent.setDisplayId unavailable: " + t.getMessage());
            }
        }
        this.setDisplayIdMethod = setDisp;

        Object mgr = null;
        Method inject = null;
        boolean hasTargetUid = false;
        String backend = "none";

        // 1. Android 14+ (API 34-37): InputManagerGlobal
        try {
            Class<?> imgClass = Class.forName("android.hardware.input.InputManagerGlobal");
            Method getInstance = imgClass.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            mgr = getInstance.invoke(null);
            if (mgr != null) {
                try {
                    inject = imgClass.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class);
                    inject.setAccessible(true);
                    backend = "InputManagerGlobal";
                } catch (NoSuchMethodException e) {
                    inject = imgClass.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class, int.class);
                    inject.setAccessible(true);
                    hasTargetUid = true;
                    backend = "InputManagerGlobal(uid)";
                }
            }
        } catch (Throwable ignored) {
            mgr = null;
            inject = null;
        }

        // 2. Android 11-13 (API 30-33): InputManager.getInstance()
        if (mgr == null || inject == null) {
            try {
                Class<?> imClass = Class.forName("android.hardware.input.InputManager");
                Method getInstance = imClass.getDeclaredMethod("getInstance");
                getInstance.setAccessible(true);
                mgr = getInstance.invoke(null);
                if (mgr != null) {
                    inject = imClass.getDeclaredMethod("injectInputEvent", InputEvent.class, int.class);
                    inject.setAccessible(true);
                    hasTargetUid = false;
                    backend = "InputManager";
                }
            } catch (Throwable ignored) {
                mgr = null;
                inject = null;
            }
        }

        // 3. Fallback: ServiceManager("input") -> IInputManager$Stub.asInterface
        if (mgr == null || inject == null) {
            try {
                Class<?> smClass = Class.forName("android.os.ServiceManager");
                IBinder binder = (IBinder) smClass.getMethod("getService", String.class).invoke(null, "input");
                if (binder != null) {
                    Class<?> stubClass = Class.forName("android.hardware.input.IInputManager$Stub");
                    mgr = stubClass.getMethod("asInterface", IBinder.class).invoke(null, binder);
                    if (mgr != null) {
                        inject = mgr.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                        hasTargetUid = false;
                        backend = "IInputManager";
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "IInputManager fallback failed: " + t.getMessage());
            }
        }

        this.inputManager = mgr;
        this.injectInputEventMethod = inject;
        this.injectHasTargetUid = hasTargetUid;
        this.backendName = backend;
        Log.i(TAG, "InputInjectionService backend=" + backendName + " setDisplayId=" + (setDisplayIdMethod != null));
    }

    boolean isReady() {
        return inputManager != null && injectInputEventMethod != null && setDisplayIdMethod != null;
    }

    String getBackendName() {
        return backendName;
    }

    boolean injectTap(int displayId, float x, float y) {
        VirtualDisplayPool.StageSlot slot = activeSlot(displayId);
        if (slot == null || !isReady()) return false;
        PointerTracker tracker = new PointerTracker();
        long downAt = SystemClock.uptimeMillis();
        PointerTracker.TouchFrame down = tracker.apply('D', 0, x, y, downAt);
        if (down == null || !injectTouchFrame(slot, down)) return false;
        try {
            Thread.sleep(40L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long upAt = SystemClock.uptimeMillis();
        if (upAt <= downAt) upAt = downAt + 40L;
        PointerTracker.TouchFrame up = tracker.apply('U', 0, x, y, upAt);
        return up != null && injectTouchFrame(slot, up);
    }

    boolean injectSwipe(int displayId, float x1, float y1, float x2, float y2, long durationMs) {
        VirtualDisplayPool.StageSlot slot = activeSlot(displayId);
        if (slot == null || !isReady()) return false;
        long clampedMs = Math.max(16L, Math.min(10_000L, durationMs <= 0L ? 300L : durationMs));
        int steps = Math.max(1, (int) (clampedMs / 16L));
        PointerTracker tracker = new PointerTracker();
        long startAt = SystemClock.uptimeMillis();
        PointerTracker.TouchFrame down = tracker.apply('D', 0, x1, y1, startAt);
        if (down == null || !injectTouchFrame(slot, down)) return false;
        for (int i = 1; i <= steps; i++) {
            float t = (float) i / (float) steps;
            float cx = x1 + (x2 - x1) * t;
            float cy = y1 + (y2 - y1) * t;
            long targetTime = startAt + Math.round(clampedMs * t);
            long now = SystemClock.uptimeMillis();
            if (targetTime > now) {
                try {
                    Thread.sleep(targetTime - now);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            PointerTracker.TouchFrame move = tracker.apply('M', 0, cx, cy, SystemClock.uptimeMillis());
            if (move != null) {
                injectTouchFrame(slot, move);
            }
        }
        long endAt = SystemClock.uptimeMillis();
        if (endAt <= startAt) endAt = startAt + 16L;
        PointerTracker.TouchFrame up = tracker.apply('U', 0, x2, y2, endAt);
        return up != null && injectTouchFrame(slot, up);
    }

    boolean injectKeyAction(int displayId, int keyCode, boolean down) {
        VirtualDisplayPool.StageSlot slot = activeSlot(displayId);
        if (slot == null || !isReady() || keyCode <= 0) return false;
        long now = SystemClock.uptimeMillis();
        KeyEvent ev = new KeyEvent(
                now, now,
                down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP,
                keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD
        );
        return injectEventOnDisplay(ev, displayId);
    }

    boolean injectTouchAction(int displayId, PointerTracker tracker, char actionChar, int pointerId, float x, float y) {
        VirtualDisplayPool.StageSlot slot = activeSlot(displayId);
        if (slot == null || !isReady() || tracker == null) return false;
        PointerTracker.TouchFrame frame = tracker.apply(actionChar, pointerId, x, y, SystemClock.uptimeMillis());
        return frame != null && injectTouchFrame(slot, frame);
    }

    void cancelTouchTracker(int displayId, PointerTracker tracker) {
        if (tracker == null) return;
        VirtualDisplayPool.StageSlot slot = pool.findSlotByDisplayId(displayId);
        PointerTracker.TouchFrame cancel = tracker.cancelAll(SystemClock.uptimeMillis());
        if (cancel != null && slot != null && !slot.frameHolder.released) {
            injectTouchFrame(slot, cancel);
        }
    }

    boolean injectKey(int displayId, int keyCode) {
        VirtualDisplayPool.StageSlot slot = activeSlot(displayId);
        if (slot == null || !isReady() || keyCode <= 0) return false;
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(
                now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD
        );
        KeyEvent up = new KeyEvent(
                now, now, KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD
        );
        return injectEventOnDisplay(down, displayId) && injectEventOnDisplay(up, displayId);
    }

    boolean injectText(int displayId, String text) {
        VirtualDisplayPool.StageSlot slot = activeSlot(displayId);
        if (slot == null || !isReady() || text == null || text.isEmpty()) return false;
        KeyCharacterMap kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        KeyEvent[] events = kcm.getEvents(text.toCharArray());
        if (events == null || events.length == 0) return false;
        boolean allOk = true;
        for (int i = 0; i < events.length; i++) {
            KeyEvent ev = events[i];
            if (!injectEventOnDisplay(ev, displayId)) {
                allOk = false;
            }
            if ((i + 1) % 8 == 0) {
                try {
                    Thread.sleep(4L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return allOk;
    }

    void handleInputStream(String cmdLine, InputStream rawIn) throws IOException {
        int displayId = DaemonCommandParser.parseInputStreamDisplayId(cmdLine);
        VirtualDisplayPool.StageSlot initialSlot = activeSlot(displayId);
        if (initialSlot == null || !isReady()) {
            Log.w(TAG, "INPUT_STREAM rejected for D#" + displayId + " (ready=" + isReady() + ")");
            return;
        }
        PointerTracker tracker = new PointerTracker();
        try {
            while (running.get()) {
                String line = DaemonCommandParser.readAsciiLine(rawIn, 256);
                if (line == null) break;
                DaemonCommandParser.InputStreamEvent ev = DaemonCommandParser.parseInputStreamLine(line);
                if (ev == null) continue;

                VirtualDisplayPool.StageSlot slot = activeSlot(displayId);
                if (slot == null) break;

                long now = SystemClock.uptimeMillis();
                switch (ev.type) {
                    case TOUCH: {
                        PointerTracker.TouchFrame frame = tracker.apply(ev.actionChar, ev.pointerId, ev.x, ev.y, now);
                        if (frame != null) {
                            injectTouchFrame(slot, frame);
                        }
                        break;
                    }
                    case KEY:
                        injectKey(displayId, ev.keyCode);
                        break;
                    case RESET: {
                        PointerTracker.TouchFrame cancel = tracker.cancelAll(now);
                        if (cancel != null) {
                            injectTouchFrame(slot, cancel);
                        }
                        break;
                    }
                }
            }
        } finally {
            VirtualDisplayPool.StageSlot slot = pool.findSlotByDisplayId(displayId);
            PointerTracker.TouchFrame cancel = tracker.cancelAll(SystemClock.uptimeMillis());
            if (cancel != null && slot != null && !slot.frameHolder.released) {
                injectTouchFrame(slot, cancel);
            }
        }
    }

    private VirtualDisplayPool.StageSlot activeSlot(int displayId) {
        if (displayId <= 0) return null;
        VirtualDisplayPool.StageSlot slot = pool.findSlotByDisplayId(displayId);
        if (slot == null || slot.frameHolder.released) return null;
        return slot;
    }

    private boolean injectTouchFrame(VirtualDisplayPool.StageSlot slot, PointerTracker.TouchFrame frame) {
        if (!isReady()) return false;
        int[] bounds = resolveDisplayBounds(slot);
        float maxX = Math.max(0f, bounds[0] - 1f);
        float maxY = Math.max(0f, bounds[1] - 1f);

        int count = frame.pointerCount;
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        float pressure = frame.isUpOrCancel ? 0f : 1f;

        for (int i = 0; i < count; i++) {
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            p.id = frame.pointerIds[i];
            p.toolType = MotionEvent.TOOL_TYPE_FINGER;
            props[i] = p;

            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            c.x = clamp(frame.xs[i], 0f, maxX);
            c.y = clamp(frame.ys[i], 0f, maxY);
            c.pressure = pressure;
            c.size = 1f;
            coords[i] = c;
        }

        MotionEvent event = MotionEvent.obtain(
                frame.downTimeMs,
                frame.eventTimeMs,
                frame.androidAction,
                count,
                props,
                coords,
                0,
                0,
                1f,
                1f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0
        );
        if (event == null) return false;
        try {
            return injectEventOnDisplay(event, slot.displayId);
        } finally {
            event.recycle();
        }
    }

    private boolean injectEventOnDisplay(InputEvent event, int displayId) {
        try {
            setDisplayIdMethod.invoke(event, displayId);
            Object res = injectHasTargetUid
                    ? injectInputEventMethod.invoke(inputManager, event, INJECT_INPUT_EVENT_MODE_ASYNC, -1)
                    : injectInputEventMethod.invoke(inputManager, event, INJECT_INPUT_EVENT_MODE_ASYNC);
            return !(res instanceof Boolean) || (Boolean) res;
        } catch (Throwable t) {
            Log.w(TAG, "injectEventOnDisplay D#" + displayId + " failed: " + t.getMessage());
            return false;
        }
    }

    private int[] resolveDisplayBounds(VirtualDisplayPool.StageSlot slot) {
        VirtualDisplayPool.DisplayGeometry geo = pool.queryDisplayGeometry(slot);
        return new int[] { geo.logicalWidth, geo.logicalHeight };
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
