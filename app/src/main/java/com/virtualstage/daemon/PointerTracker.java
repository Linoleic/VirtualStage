package com.virtualstage.daemon;

/**
 * Pure-JVM multi-touch pointer state tracker for virtual display input injection.
 * Inspired by scrcpy's PointersState.
 */
final class PointerTracker {

    static final int MAX_POINTERS = 10;
    static final int ACTION_DOWN = 0;
    static final int ACTION_UP = 1;
    static final int ACTION_MOVE = 2;
    static final int ACTION_CANCEL = 3;
    static final int ACTION_POINTER_DOWN = 5;
    static final int ACTION_POINTER_UP = 6;
    static final int ACTION_POINTER_INDEX_SHIFT = 8;

    static final class TouchFrame {
        final int androidAction;
        final long downTimeMs;
        final long eventTimeMs;
        final int pointerCount;
        final int[] pointerIds;
        final float[] xs;
        final float[] ys;
        final boolean isUpOrCancel;

        TouchFrame(
                int androidAction,
                long downTimeMs,
                long eventTimeMs,
                int pointerCount,
                int[] pointerIds,
                float[] xs,
                float[] ys,
                boolean isUpOrCancel
        ) {
            this.androidAction = androidAction;
            this.downTimeMs = downTimeMs;
            this.eventTimeMs = eventTimeMs;
            this.pointerCount = pointerCount;
            this.pointerIds = pointerIds;
            this.xs = xs;
            this.ys = ys;
            this.isUpOrCancel = isUpOrCancel;
        }
    }

    private final int[] activeIds = new int[MAX_POINTERS];
    private final float[] activeXs = new float[MAX_POINTERS];
    private final float[] activeYs = new float[MAX_POINTERS];
    private int count = 0;
    private long downTimeMs = 0L;

    TouchFrame apply(char action, int clientId, float x, float y, long nowMs) {
        switch (action) {
            case 'D':
                return handleDown(clientId, x, y, nowMs);
            case 'M':
                return handleMove(clientId, x, y, nowMs);
            case 'U':
                return handleUp(clientId, x, y, nowMs);
            case 'C':
                return cancelAll(nowMs);
            default:
                return null;
        }
    }

    TouchFrame cancelAll(long nowMs) {
        if (count == 0) {
            return null;
        }
        TouchFrame frame = snapshot(ACTION_CANCEL, nowMs, true);
        count = 0;
        downTimeMs = 0L;
        return frame;
    }

    int getActiveCount() {
        return count;
    }

    private TouchFrame handleDown(int clientId, float x, float y, long nowMs) {
        int existingIdx = indexOf(clientId);
        if (existingIdx >= 0) {
            activeXs[existingIdx] = x;
            activeYs[existingIdx] = y;
            return snapshot(ACTION_MOVE, nowMs, false);
        }
        if (count >= MAX_POINTERS) {
            return null;
        }
        int idx = count++;
        activeIds[idx] = clientId;
        if (Float.isFinite(x) && Float.isFinite(y)) {
            activeXs[idx] = x;
            activeYs[idx] = y;
        }
        if (count == 1) {
            downTimeMs = nowMs;
            return snapshot(ACTION_DOWN, nowMs, false);
        }
        int action = ACTION_POINTER_DOWN | (idx << ACTION_POINTER_INDEX_SHIFT);
        return snapshot(action, nowMs, false);
    }

    private TouchFrame handleMove(int clientId, float x, float y, long nowMs) {
        int idx = indexOf(clientId);
        if (idx < 0) {
            return null;
        }
        if (Float.isFinite(x) && Float.isFinite(y)) {
            activeXs[idx] = x;
            activeYs[idx] = y;
        }
        return snapshot(ACTION_MOVE, nowMs, false);
    }

    private TouchFrame handleUp(int clientId, float x, float y, long nowMs) {
        int idx = indexOf(clientId);
        if (idx < 0) {
            return null;
        }
        if (Float.isFinite(x) && Float.isFinite(y)) {
            activeXs[idx] = x;
            activeYs[idx] = y;
        }
        int androidAction = (count == 1)
                ? ACTION_UP
                : (ACTION_POINTER_UP | (idx << ACTION_POINTER_INDEX_SHIFT));
        TouchFrame frame = snapshot(androidAction, nowMs, true);
        removeAt(idx);
        if (count == 0) {
            downTimeMs = 0L;
        }
        return frame;
    }

    private int indexOf(int clientId) {
        for (int i = 0; i < count; i++) {
            if (activeIds[i] == clientId) {
                return i;
            }
        }
        return -1;
    }

    private void removeAt(int idx) {
        int tail = count - 1;
        for (int i = idx; i < tail; i++) {
            activeIds[i] = activeIds[i + 1];
            activeXs[i] = activeXs[i + 1];
            activeYs[i] = activeYs[i + 1];
        }
        count = tail;
    }

    private TouchFrame snapshot(int androidAction, long eventTimeMs, boolean isUpOrCancel) {
        int n = count;
        int[] ids = new int[n];
        float[] xs = new float[n];
        float[] ys = new float[n];
        System.arraycopy(activeIds, 0, ids, 0, n);
        System.arraycopy(activeXs, 0, xs, 0, n);
        System.arraycopy(activeYs, 0, ys, 0, n);
        return new TouchFrame(androidAction, downTimeMs, eventTimeMs, n, ids, xs, ys, isUpOrCancel);
    }
}
