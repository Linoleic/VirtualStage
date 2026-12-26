package com.virtualstage.ui

import com.virtualstage.model.BackendMode
import com.virtualstage.model.RuntimeMode

internal object BackendModeSwitchPolicy {
    fun wouldChangeActiveBackend(
        activeRuntimeMode: RuntimeMode,
        targetMode: BackendMode,
        rootAvailable: Boolean
    ): Boolean = when (activeRuntimeMode) {
        RuntimeMode.SHIZUKU -> targetMode == BackendMode.ROOT_LSPOSED ||
            (targetMode == BackendMode.AUTO && rootAvailable)
        RuntimeMode.ROOT_LSPOSED,
        RuntimeMode.ROOT_ONLY -> targetMode == BackendMode.SHIZUKU
        RuntimeMode.NONE -> false
    }
}
