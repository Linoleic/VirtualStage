package com.virtualstage.hook

internal object TaskReturnPolicy {
    data class PreReparentBehavior(
        val keepLayoutDeferred: Boolean,
        val hideSurface: Boolean
    )

    private const val DEFAULT_DISPLAY_ID = 0
    private const val FIRST_APPLICATION_UID = 10_000
    private const val PER_USER_RANGE = 100_000

    private fun isAppUid(uid: Int): Boolean {
        return uid >= FIRST_APPLICATION_UID && (uid % PER_USER_RANGE) >= FIRST_APPLICATION_UID
    }

    fun preReparentBehavior(transitionAlreadyActive: Boolean): PreReparentBehavior {
        return PreReparentBehavior(
            keepLayoutDeferred = !transitionAlreadyActive,
            hideSurface = !transitionAlreadyActive
        )
    }

    fun shouldPreReparentInExecuteRequest(
        targetPackage: String?,
        callingPackage: String?,
        hasOriginatingPendingIntent: Boolean,
        sourceIsPhantom: Boolean,
        requestedIsPhantom: Boolean,
        fromStagedCaller: Boolean
    ): Boolean {
        if (targetPackage.isNullOrEmpty()) return false
        if (targetPackage == callingPackage && !hasOriginatingPendingIntent) return false
        return !sourceIsPhantom && !requestedIsPhantom && !fromStagedCaller
    }

    fun shouldAbortStaleAutoStage(
        isAutoStage: Boolean,
        fromDisplayId: Int,
        isVisibleOnDisplay: Boolean
    ): Boolean {
        return isAutoStage && fromDisplayId == DEFAULT_DISPLAY_ID && isVisibleOnDisplay
    }

    /**
     * Decide whether an ActivityStarter launch targeting a phantom display should stay on that
     * phantom display instead of being treated as a user-initiated return to Display #0.
     *
     * Apps launched on a virtual display frequently transition from a splash/trampoline activity
     * (or an internal router) via `ApplicationContext.startActivity(FLAG_ACTIVITY_NEW_TASK)`,
     * which leaves `mSourceRecord == null` and `mOptions == null`. Treating every null-source
     * launch as a Home-launcher tap hijacks the app's own self-launch back to Display #0.
     */
    fun shouldKeepOnPhantomDisplay(
        sourceIsPhantom: Boolean,
        requestedDisplayId: Int,
        requestedIsPhantom: Boolean,
        hasOriginatingPendingIntent: Boolean,
        effectiveCallerUid: Int,
        targetUid: Int,
        callingPackage: String?,
        targetPackage: String?,
        isCallerUidStaged: Boolean,
        sourceDisplayId: Int = -1
    ): Boolean {
        if (sourceIsPhantom || requestedIsPhantom) return true
        if (sourceDisplayId == DEFAULT_DISPLAY_ID) return false
        if (requestedDisplayId == DEFAULT_DISPLAY_ID) return false
        if (hasOriginatingPendingIntent) return false

        if (isAppUid(effectiveCallerUid) && isAppUid(targetUid) && effectiveCallerUid == targetUid) {
            return true
        }
        if (effectiveCallerUid < 0 && !callingPackage.isNullOrEmpty() && callingPackage == targetPackage) {
            return true
        }
        if (isAppUid(effectiveCallerUid) && isCallerUidStaged) {
            return true
        }
        return false
    }
}
