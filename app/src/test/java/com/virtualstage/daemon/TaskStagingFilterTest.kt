package com.virtualstage.daemon

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskStagingFilterTest {

    @Test
    fun excludesMultiWindowAndPinnedModesOnly() {
        assertTrue(TaskStagingFilter.isExcludedDisplay0WindowingMode(TaskStagingFilter.WINDOWING_MODE_MULTI_WINDOW))
        assertTrue(TaskStagingFilter.isExcludedDisplay0WindowingMode(TaskStagingFilter.WINDOWING_MODE_PINNED))

        assertFalse(TaskStagingFilter.isExcludedDisplay0WindowingMode(TaskStagingFilter.WINDOWING_MODE_UNDEFINED))
        assertFalse(TaskStagingFilter.isExcludedDisplay0WindowingMode(TaskStagingFilter.WINDOWING_MODE_FULLSCREEN))
        assertFalse(TaskStagingFilter.isExcludedDisplay0WindowingMode(TaskStagingFilter.WINDOWING_MODE_FREEFORM))
    }

    @Test
    fun display0TaskStageableFiltersHomeSelfSystemUiEmptyAndMultiWindow() {
        val selfPkg = "io.github.linoleic.virtualstage"

        assertTrue(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_FULLSCREEN,
                false,
                "com.example.app",
                selfPkg
            )
        )
        assertTrue(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_FREEFORM,
                false,
                "com.example.app",
                selfPkg
            )
        )
        assertTrue(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_UNDEFINED,
                false,
                "com.example.app",
                selfPkg
            )
        )

        assertFalse(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_MULTI_WINDOW,
                false,
                "com.google.android.apps.antigravity",
                selfPkg
            )
        )
        assertFalse(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_PINNED,
                false,
                "com.google.android.youtube",
                selfPkg
            )
        )
        assertFalse(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_FULLSCREEN,
                true,
                "com.google.android.apps.nexuslauncher",
                selfPkg
            )
        )
        assertFalse(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_FULLSCREEN,
                false,
                selfPkg,
                selfPkg
            )
        )
        assertFalse(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_FULLSCREEN,
                false,
                "com.android.systemui",
                selfPkg
            )
        )
        assertFalse(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_FULLSCREEN,
                false,
                "",
                selfPkg
            )
        )
        assertFalse(
            TaskStagingFilter.isDisplay0TaskStageable(
                TaskStagingFilter.WINDOWING_MODE_FULLSCREEN,
                false,
                null,
                selfPkg
            )
        )
    }
}
