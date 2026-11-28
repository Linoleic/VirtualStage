package com.virtualstage.hook

internal object RelaunchGuardPolicy {
    const val CONFIG_LOCALE: Int = 0x0004
    const val CONFIG_ASSETS_PATHS: Int = -0x80000000

    fun shouldSuppressRelaunch(changes: Int, isPhantomOrMigrating: Boolean): Boolean {
        if (!isPhantomOrMigrating) return false
        if ((changes and (CONFIG_LOCALE or CONFIG_ASSETS_PATHS)) != 0) return false
        return true
    }
}
