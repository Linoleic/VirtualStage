package com.virtualstage.daemon;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure-Java coordinator for returning staged tasks to Display #0 and deciding
 * whether VirtualDisplay slots may be released safely.
 */
final class TaskUnstageCoordinator {
    static final long RECHECK_DELAY_MS = 60L;
    static final int SINGLE_RECHECK_ATTEMPTS = 3;

    static final class SlotRef {
        final int displayId;
        final int ownerTaskId;

        SlotRef(int displayId, int ownerTaskId) {
            this.displayId = displayId;
            this.ownerTaskId = ownerTaskId;
        }
    }

    interface UnstageBackend {
        List<SlotRef> snapshotSlots();
        List<Integer> queryTaskIdsOnDisplay(int displayId) throws Exception;
        boolean tryStartFromRecents(int taskId) throws Exception;
        void moveTaskToDisplay0Front(int taskId) throws Exception;
        void moveTaskToDisplay0Bottom(int taskId) throws Exception;
        void markAnimatedReturnPendingReap(int displayId, int taskId);
        void releaseSlotIfPresent(int displayId);
        void sleepMs(long ms);
    }

    static final class SingleUnstageResult {
        final boolean unstaged;
        final boolean animatedReturn;
        final String error;

        SingleUnstageResult(boolean unstaged, boolean animatedReturn, String error) {
            this.unstaged = unstaged;
            this.animatedReturn = animatedReturn;
            this.error = error != null ? error : "";
        }
    }

    static final class BatchUnstageResult {
        final boolean unstagedAll;
        final List<Integer> failedTaskIds;
        final String error;

        BatchUnstageResult(boolean unstagedAll, List<Integer> failedTaskIds, String error) {
            this.unstagedAll = unstagedAll;
            this.failedTaskIds = failedTaskIds != null ? failedTaskIds : Collections.emptyList();
            this.error = error != null ? error : "";
        }
    }

    SingleUnstageResult unstageSingle(int taskId, boolean bringToFront, UnstageBackend backend) {
        List<SlotRef> initialSlots = backend.snapshotSlots();
        boolean initiallyPresent = false;
        boolean anyInitialQueryFailed = false;
        for (SlotRef slot : initialSlots) {
            try {
                List<Integer> ids = backend.queryTaskIdsOnDisplay(slot.displayId);
                if (ids.contains(taskId)) {
                    initiallyPresent = true;
                    break;
                }
            } catch (Throwable ignored) {
                anyInitialQueryFailed = true;
            }
        }
        if (!initiallyPresent && !anyInitialQueryFailed) {
            for (SlotRef slot : initialSlots) {
                try {
                    if (backend.queryTaskIdsOnDisplay(slot.displayId).isEmpty()) {
                        backend.releaseSlotIfPresent(slot.displayId);
                    }
                } catch (Throwable ignored) {
                }
            }
            return new SingleUnstageResult(true, false, "");
        }

        if (bringToFront) {
            try {
                boolean started = backend.tryStartFromRecents(taskId);
                if (started) {
                    boolean stillOnSlot = false;
                    boolean queryFailed = false;
                    for (SlotRef slot : backend.snapshotSlots()) {
                        try {
                            if (backend.queryTaskIdsOnDisplay(slot.displayId).contains(taskId)) {
                                stillOnSlot = true;
                                break;
                            }
                        } catch (Throwable ignored) {
                            queryFailed = true;
                        }
                    }
                    if (!stillOnSlot && !queryFailed) {
                        for (SlotRef slot : backend.snapshotSlots()) {
                            if (slot.ownerTaskId == taskId) {
                                backend.markAnimatedReturnPendingReap(slot.displayId, taskId);
                            }
                        }
                        return new SingleUnstageResult(true, true, "");
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        String migrationErr = null;
        try {
            if (bringToFront) {
                backend.moveTaskToDisplay0Front(taskId);
            } else {
                backend.moveTaskToDisplay0Bottom(taskId);
            }
        } catch (Throwable t) {
            migrationErr = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
        }

        boolean taskStillPresent = true;
        boolean anyQueryFailed = false;
        for (int attempt = 0; attempt < SINGLE_RECHECK_ATTEMPTS; attempt++) {
            taskStillPresent = false;
            anyQueryFailed = false;
            for (SlotRef slot : backend.snapshotSlots()) {
                try {
                    List<Integer> ids = backend.queryTaskIdsOnDisplay(slot.displayId);
                    if (ids.contains(taskId)) {
                        taskStillPresent = true;
                    }
                    if (ids.isEmpty()) {
                        backend.releaseSlotIfPresent(slot.displayId);
                    }
                } catch (Throwable t) {
                    anyQueryFailed = true;
                    if (migrationErr == null) {
                        migrationErr = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    }
                }
            }
            if (!taskStillPresent && !anyQueryFailed) {
                return new SingleUnstageResult(true, false, "");
            }
            if (attempt < SINGLE_RECHECK_ATTEMPTS - 1) {
                backend.sleepMs(RECHECK_DELAY_MS);
            }
        }

        String err = migrationErr != null
                ? migrationErr
                : "Task #" + taskId + " remained on virtual display";
        return new SingleUnstageResult(false, false, err);
    }

    BatchUnstageResult unstageAll(boolean forceReleaseSlots, UnstageBackend backend) {
        List<SlotRef> snapshot = backend.snapshotSlots();
        String firstErr = null;

        for (SlotRef slot : snapshot) {
            try {
                List<Integer> staged = backend.queryTaskIdsOnDisplay(slot.displayId);
                for (int taskId : staged) {
                    try {
                        backend.moveTaskToDisplay0Bottom(taskId);
                    } catch (Throwable tr) {
                        if (firstErr == null) {
                            firstErr = tr.getMessage() != null ? tr.getMessage() : tr.getClass().getSimpleName();
                        }
                    }
                }
            } catch (Throwable t) {
                if (firstErr == null) {
                    firstErr = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                }
            }
            if (forceReleaseSlots) {
                backend.releaseSlotIfPresent(slot.displayId);
            }
        }

        if (forceReleaseSlots) {
            return new BatchUnstageResult(true, Collections.emptyList(), "");
        }

        Set<Integer> failedIds = new LinkedHashSet<>();
        boolean queryFailed = false;
        for (int attempt = 0; attempt < 2; attempt++) {
            failedIds.clear();
            queryFailed = false;
            for (SlotRef slot : backend.snapshotSlots()) {
                try {
                    List<Integer> remaining = backend.queryTaskIdsOnDisplay(slot.displayId);
                    if (remaining.isEmpty()) {
                        backend.releaseSlotIfPresent(slot.displayId);
                    } else {
                        failedIds.addAll(remaining);
                    }
                } catch (Throwable t) {
                    queryFailed = true;
                    if (slot.ownerTaskId > 0) {
                        failedIds.add(slot.ownerTaskId);
                    }
                    if (firstErr == null) {
                        firstErr = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    }
                }
            }
            if (failedIds.isEmpty() && !queryFailed) {
                return new BatchUnstageResult(true, Collections.emptyList(), "");
            }
            if (attempt == 0) {
                backend.sleepMs(RECHECK_DELAY_MS);
            }
        }

        List<Integer> failedList = new ArrayList<>(failedIds);
        String msg;
        if (!failedList.isEmpty()) {
            msg = "Failed to return tasks: " + failedList;
        } else if (firstErr != null) {
            msg = firstErr;
        } else {
            msg = "Failed to verify returned tasks";
        }
        return new BatchUnstageResult(false, failedList, msg);
    }
}
