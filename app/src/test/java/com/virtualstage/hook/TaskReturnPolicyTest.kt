package com.virtualstage.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskReturnPolicyTest {

    @Test
    fun selfLaunchFromApplicationContextStaysOnPhantomDisplay() {
        assertTrue(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = -1,
                requestedIsPhantom = false,
                hasOriginatingPendingIntent = false,
                effectiveCallerUid = 10428,
                targetUid = 10428,
                callingPackage = "io.dcloud.H576E6CC7",
                targetPackage = "io.dcloud.H576E6CC7",
                isCallerUidStaged = false
            )
        )
    }

    @Test
    fun launcherIconTapReturnsToDisplay0() {
        assertFalse(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = -1,
                requestedIsPhantom = false,
                hasOriginatingPendingIntent = false,
                effectiveCallerUid = 10248,
                targetUid = 10428,
                callingPackage = "com.android.launcher",
                targetPackage = "io.dcloud.H576E6CC7",
                isCallerUidStaged = false
            )
        )
    }

    @Test
    fun notificationPendingIntentReturnsToDisplay0EvenIfPackageMatches() {
        assertFalse(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = -1,
                requestedIsPhantom = false,
                hasOriginatingPendingIntent = true,
                effectiveCallerUid = 10428,
                targetUid = 10428,
                callingPackage = "io.dcloud.H576E6CC7",
                targetPackage = "io.dcloud.H576E6CC7",
                isCallerUidStaged = true
            )
        )
    }

    @Test
    fun explicitDisplay0RequestAlwaysReturnsToDisplay0() {
        assertFalse(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = 0,
                requestedIsPhantom = false,
                hasOriginatingPendingIntent = false,
                effectiveCallerUid = 0,
                targetUid = 10428,
                callingPackage = null,
                targetPackage = "io.dcloud.H576E6CC7",
                isCallerUidStaged = false
            )
        )
        assertFalse(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = 0,
                requestedIsPhantom = false,
                hasOriginatingPendingIntent = false,
                effectiveCallerUid = 10428,
                targetUid = 10428,
                callingPackage = "io.dcloud.H576E6CC7",
                targetPackage = "io.dcloud.H576E6CC7",
                isCallerUidStaged = true
            )
        )
    }

    @Test
    fun stagedAppLaunchingAnotherActivityWithoutSourceStaysOnPhantomDisplay() {
        assertTrue(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = -1,
                requestedIsPhantom = false,
                hasOriginatingPendingIntent = false,
                effectiveCallerUid = 10428,
                targetUid = 10375,
                callingPackage = "io.dcloud.H576E6CC7",
                targetPackage = "com.taobao.idlefish",
                isCallerUidStaged = true
            )
        )
    }

    @Test
    fun sourceOnDisplay0ReturnsToDisplay0EvenWhenUidMatchesOrStaged() {
        assertFalse(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = -1,
                requestedIsPhantom = false,
                hasOriginatingPendingIntent = false,
                effectiveCallerUid = 10428,
                targetUid = 10428,
                callingPackage = "io.dcloud.H576E6CC7",
                targetPackage = "io.dcloud.H576E6CC7",
                isCallerUidStaged = true,
                sourceDisplayId = 0
            )
        )
    }

    @Test
    fun sourceOnDisplay0WithExplicitPhantomDisplayStaysOnPhantomDisplay() {
        assertTrue(
            TaskReturnPolicy.shouldKeepOnPhantomDisplay(
                sourceIsPhantom = false,
                requestedDisplayId = 7,
                requestedIsPhantom = true,
                hasOriginatingPendingIntent = false,
                effectiveCallerUid = 10428,
                targetUid = 10428,
                callingPackage = "io.dcloud.H576E6CC7",
                targetPackage = "io.dcloud.H576E6CC7",
                isCallerUidStaged = true,
                sourceDisplayId = 0
            )
        )
    }

    @Test
    fun preReparentBehaviorSkipsDeferAndHideDuringActiveTransition() {
        assertEquals(
            TaskReturnPolicy.PreReparentBehavior(keepLayoutDeferred = true, hideSurface = true),
            TaskReturnPolicy.preReparentBehavior(transitionAlreadyActive = false)
        )
        assertEquals(
            TaskReturnPolicy.PreReparentBehavior(keepLayoutDeferred = false, hideSurface = false),
            TaskReturnPolicy.preReparentBehavior(transitionAlreadyActive = true)
        )
    }

    @Test
    fun shouldPreReparentInExecuteRequestHandlesLauncherNotificationAndSelfLaunches() {
        assertTrue(
            TaskReturnPolicy.shouldPreReparentInExecuteRequest(
                targetPackage = "com.tencent.mobileqq",
                callingPackage = "com.miui.home",
                hasOriginatingPendingIntent = false,
                sourceIsPhantom = false,
                requestedIsPhantom = false,
                fromStagedCaller = false
            )
        )
        assertTrue(
            TaskReturnPolicy.shouldPreReparentInExecuteRequest(
                targetPackage = "com.tencent.mobileqq",
                callingPackage = "com.tencent.mobileqq",
                hasOriginatingPendingIntent = true,
                sourceIsPhantom = false,
                requestedIsPhantom = false,
                fromStagedCaller = false
            )
        )
        assertFalse(
            TaskReturnPolicy.shouldPreReparentInExecuteRequest(
                targetPackage = "com.tencent.mobileqq",
                callingPackage = "com.tencent.mobileqq",
                hasOriginatingPendingIntent = false,
                sourceIsPhantom = false,
                requestedIsPhantom = false,
                fromStagedCaller = false
            )
        )
        assertFalse(
            TaskReturnPolicy.shouldPreReparentInExecuteRequest(
                targetPackage = "com.tencent.mobileqq",
                callingPackage = "com.miui.home",
                hasOriginatingPendingIntent = false,
                sourceIsPhantom = true,
                requestedIsPhantom = false,
                fromStagedCaller = false
            )
        )
        assertFalse(
            TaskReturnPolicy.shouldPreReparentInExecuteRequest(
                targetPackage = "com.tencent.mobileqq",
                callingPackage = "com.miui.home",
                hasOriginatingPendingIntent = false,
                sourceIsPhantom = false,
                requestedIsPhantom = true,
                fromStagedCaller = false
            )
        )
        assertFalse(
            TaskReturnPolicy.shouldPreReparentInExecuteRequest(
                targetPackage = "com.tencent.mobileqq",
                callingPackage = "com.miui.home",
                hasOriginatingPendingIntent = false,
                sourceIsPhantom = false,
                requestedIsPhantom = false,
                fromStagedCaller = true
            )
        )
    }

    @Test
    fun shouldAbortStaleAutoStageOnlyForVisibleDisplay0AutoStage() {
        assertTrue(
            TaskReturnPolicy.shouldAbortStaleAutoStage(
                isAutoStage = true,
                fromDisplayId = 0,
                isVisibleOnDisplay = true
            )
        )
        assertFalse(
            TaskReturnPolicy.shouldAbortStaleAutoStage(
                isAutoStage = true,
                fromDisplayId = 0,
                isVisibleOnDisplay = false
            )
        )
        assertFalse(
            TaskReturnPolicy.shouldAbortStaleAutoStage(
                isAutoStage = false,
                fromDisplayId = 0,
                isVisibleOnDisplay = true
            )
        )
    }
}
