package com.phantomstage.util

object SuHelper {
    @Volatile
    private var activeFallback: Boolean = false

    @JvmStatic
    fun isModuleActiveInLSPosed(): Boolean = activeFallback

    fun isRootAvailable(): Boolean = RootShellExecutor.default.executeCommand("id | grep -q 'uid=0'", timeoutSeconds = 3)
}
