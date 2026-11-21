package com.phantomstage.util

object SuHelper {
    @JvmStatic
    fun isModuleActiveInLSPosed(): Boolean = false

    fun isRootAvailable(): Boolean = RootShellExecutor.default.executeCommand("id | grep -q 'uid=0'", timeoutSeconds = 3)
}
