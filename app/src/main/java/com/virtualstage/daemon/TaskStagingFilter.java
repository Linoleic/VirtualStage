package com.virtualstage.daemon;

/**
 * Pure-Java filter preventing SystemUI-hosted multi-window tasks (such as
 * Android Bubbles TaskViews, split-screen containers, and Picture-in-Picture
 * pinned tasks) on Display #0 from being migrated onto VirtualDisplays.
 */
final class TaskStagingFilter {
    static final int WINDOWING_MODE_UNDEFINED = 0;
    static final int WINDOWING_MODE_FULLSCREEN = 1;
    static final int WINDOWING_MODE_PINNED = 2;
    static final int WINDOWING_MODE_FREEFORM = 5;
    static final int WINDOWING_MODE_MULTI_WINDOW = 6;

    private static final String SYSTEM_UI_PACKAGE = "com.android.systemui";

    private TaskStagingFilter() {}

    static boolean isExcludedDisplay0WindowingMode(int windowingMode) {
        return windowingMode == WINDOWING_MODE_PINNED
                || windowingMode == WINDOWING_MODE_MULTI_WINDOW;
    }

    static boolean isDisplay0TaskStageable(
            int windowingMode,
            boolean isHome,
            String packageName,
            String selfPackage
    ) {
        if (isHome) return false;
        if (packageName == null || packageName.isEmpty()) return false;
        if (packageName.equals(selfPackage) || SYSTEM_UI_PACKAGE.equals(packageName)) {
            return false;
        }
        return !isExcludedDisplay0WindowingMode(windowingMode);
    }
}
