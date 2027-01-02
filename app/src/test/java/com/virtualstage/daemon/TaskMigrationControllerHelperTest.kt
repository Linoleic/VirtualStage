package com.virtualstage.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskMigrationControllerHelperTest {

    @Test
    fun extractPackageFromAmStartArgsHandlesComponentAndPackageFlags() {
        assertEquals(
            "com.hypergryph.arknights",
            TaskMigrationController.extractPackageFromAmStartArgs(
                listOf("-n", "com.hypergryph.arknights/com.u8.sdk.U8UnityContext")
            )
        )
        assertEquals(
            "com.android.settings",
            TaskMigrationController.extractPackageFromAmStartArgs(
                listOf("-a", "android.intent.action.MAIN", "-p", "com.android.settings")
            )
        )
        assertEquals(
            "com.example.pkg",
            TaskMigrationController.extractPackageFromAmStartArgs(
                listOf("-n", "com.example.pkg")
            )
        )
    }

    @Test
    fun extractPackageFromAmStartArgsReturnsNullWhenMissingOrEmpty() {
        assertNull(TaskMigrationController.extractPackageFromAmStartArgs(null))
        assertNull(TaskMigrationController.extractPackageFromAmStartArgs(emptyList()))
        assertNull(TaskMigrationController.extractPackageFromAmStartArgs(listOf("-a", "android.intent.action.MAIN")))
        assertNull(TaskMigrationController.extractPackageFromAmStartArgs(listOf("-n")))
        assertNull(TaskMigrationController.extractPackageFromAmStartArgs(listOf("-n", "")))
        assertNull(TaskMigrationController.extractPackageFromAmStartArgs(listOf("-p", "")))
    }
}
