package com.virtualstage.hook

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.Display
import android.view.SurfaceControl
import com.virtualstage.model.StageConstants
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * Intercepts user-initiated navigation back to a staged task (from Recents, Home screen icon,
 * or notifications) and reparents that task back to Display #0 before transition begins.
 */
internal object TaskReturnHooks {

    enum class SilentStageOutcome { MOVED, ABORTED, FAILED }

    data class SilentStageResult(
        val outcome: SilentStageOutcome,
        val packageName: String? = null
    )

    private data class SilentReparentResult(
        val moved: Boolean,
        val layoutDeferred: Boolean,
        val hiddenSurface: SurfaceControl? = null
    )

    private const val KEY_LAUNCH_DISPLAY_ID = "android.activity.launchDisplayId"

    @Volatile private var moveRootTaskToDisplayMethod: Method? = null
    @Volatile private var getAllRootTaskInfosMethod: Method? = null
    @Volatile private var taskIdField: Field? = null
    @Volatile private var taskEffectiveUidField: Field? = null
    @Volatile private var taskRealActivityField: Field? = null
    @Volatile private var taskOrigActivityField: Field? = null
    @Volatile private var starterServiceField: Field? = null
    @Volatile private var starterSourceField: Field? = null
    @Volatile private var starterOptionsField: Field? = null
    @Volatile private var starterRootWcField: Field? = null
    @Volatile private var starterPreferredTdaField: Field? = null
    @Volatile private var starterLaunchParamsField: Field? = null
    @Volatile private var starterTargetRootTaskField: Field? = null
    @Volatile private var starterCallingUidField: Field? = null
    @Volatile private var starterRealCallingUidField: Field? = null
    @Volatile private var starterRequestField: Field? = null
    @Volatile private var starterStartActivityField: Field? = null
    @Volatile private var getDefaultTdaMethod: Method? = null
    @Volatile private var launchParamsPreferredTdaField: Field? = null
    @Volatile private var atmsGlobalLockField: Field? = null
    @Volatile private var atmsRootWcField: Field? = null
    @Volatile private var atmsDeferWindowLayoutMethod: Method? = null
    @Volatile private var atmsContinueWindowLayoutMethod: Method? = null
    @Volatile private var rwcAnyTaskForIdMethod: Method? = null
    @Volatile private var rwcEnsureActivitiesVisibleMethod: Method? = null
    @Volatile private var rwcGetDisplayContentMethod: Method? = null
    @Volatile private var rwcResumeFocusedTasksMethod: Method? = null
    @Volatile private var dcGetDefaultTdaMethod: Method? = null
    @Volatile private var taskReparentToTdaMethod: Method? = null
    @Volatile private var reqIntentField: Field? = null
    @Volatile private var reqActivityInfoField: Field? = null
    @Volatile private var reqCallingPackageField: Field? = null
    @Volatile private var reqCallingUidField: Field? = null
    @Volatile private var reqRealCallingUidField: Field? = null
    @Volatile private var reqOriginatingPendingIntentField: Field? = null
    @Volatile private var reqResultToField: Field? = null
    @Volatile private var reqInTaskField: Field? = null
    @Volatile private var reqActivityOptionsField: Field? = null
    @Volatile private var safeOptsGetOriginalMethod: Method? = null
    @Volatile private var safeOptsOriginalField: Field? = null
    @Volatile private var arForTokenLockedMethod: Method? = null
    @Volatile private var arGetUidMethod: Method? = null
    @Volatile private var arPackageNameField: Field? = null
    @Volatile private var arInfoField: Field? = null
    @Volatile private var wcGetSurfaceControlMethod: Method? = null
    @Volatile private var wcIsVisibleMethod: Method? = null
    @Volatile private var wcIsVisibleRequestedMethod: Method? = null
    @Volatile private var txHideMethod: Method? = null
    @Volatile private var txShowMethod: Method? = null
    private val getDisplayIdMethodCache = ConcurrentHashMap<Class<*>, Optional<Method>>()

    fun install(
        xposed: XposedInterface,
        cl: ClassLoader,
        hasPhantomDisplays: () -> Boolean,
        isPhantomDisplay: (Int) -> Boolean,
        lookupCachedTaskDisplay: (Int) -> Int,
        lookupStagedTaskByPackage: (String) -> Int = { -1 },
        isStagedUid: (Int) -> Boolean = { false },
        isShellTransitionActive: () -> Boolean = { false },
        onTaskReturned: (Int, String) -> Unit
    ): Int {
        var count = 0
        val atmsClass = runCatching {
            Class.forName("com.android.server.wm.ActivityTaskManagerService", false, cl)
        }.getOrNull() ?: return 0

        moveRootTaskToDisplayMethod = runCatching {
            atmsClass.getMethod("moveRootTaskToDisplay", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        }.getOrNull()
        getAllRootTaskInfosMethod = runCatching {
            atmsClass.getMethod("getAllRootTaskInfos")
        }.getOrNull()

        if (moveRootTaskToDisplayMethod == null) {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[TaskReturn] moveRootTaskToDisplay not found")
            return 0
        }

        atmsGlobalLockField = findFieldDeep(atmsClass, "mGlobalLock")
        atmsRootWcField = findFieldDeep(atmsClass, "mRootWindowContainer")
        atmsDeferWindowLayoutMethod = runCatching {
            atmsClass.getDeclaredMethod("deferWindowLayout").apply { isAccessible = true }
        }.getOrNull()
        atmsContinueWindowLayoutMethod = runCatching {
            atmsClass.getDeclaredMethod("continueWindowLayout").apply { isAccessible = true }
        }.getOrNull()

        // 1. Recents task launch: ATMS.startActivityFromRecents(int taskId, Bundle bOptions)
        atmsClass.declaredMethods.firstOrNull { m ->
            m.name == "startActivityFromRecents" &&
                m.parameterTypes.size == 2 &&
                m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                m.parameterTypes[1] == Bundle::class.java
        }?.let { m ->
            if (hookMethodSafe(xposed, m) { chain ->
                    if (!hasPhantomDisplays()) return@hookMethodSafe chain.proceed()
                    val args = chain.args
                    val taskId = (args.getOrNull(0) as? Number)?.toInt() ?: -1
                    val bOptions = args.getOrNull(1) as? Bundle
                    val taskDisplay = resolveTaskDisplayId(chain.thisObject, taskId, lookupCachedTaskDisplay)
                    if (taskId > 0 && isPhantomDisplay(taskDisplay)) {
                        val preReparent = silentReparentToDisplay0Bottom(
                            xposed = xposed,
                            atms = chain.thisObject,
                            taskId = taskId,
                            fromDisplayId = taskDisplay,
                            isPhantomDisplay = isPhantomDisplay,
                            isShellTransitionActive = isShellTransitionActive,
                            keepLayoutDeferred = true
                        )
                        if (preReparent.moved) {
                            val normalizedOpts = normalizeLaunchDisplayOption(bOptions) ?: bOptions
                            val res = try {
                                chain.proceed(arrayOf<Any?>(args[0], normalizedOpts))
                            } finally {
                                if (preReparent.layoutDeferred) {
                                    continueWindowLayoutSafe(chain.thisObject)
                                }
                                val hiddenSc = preReparent.hiddenSurface
                                if (hiddenSc != null && !isShellTransitionActive()) {
                                    setSurfaceVisibility(hiddenSc, visible = true)
                                }
                            }
                            val liveDisplay = resolveLiveTaskDisplayId(chain.thisObject, taskId)
                            if (isPhantomDisplay(liveDisplay)) {
                                preReparent.hiddenSurface?.let { setSurfaceVisibility(it, visible = true) }
                                pullTaskToDisplay0(xposed, chain.thisObject, taskId, liveDisplay, "recents_fallback", onTaskReturned)
                            } else {
                                xposed.log(
                                    Log.INFO,
                                    StageConstants.HOOK_TAG,
                                    "[TaskReturn] Returned task #$taskId from D#$taskDisplay -> D#0 (reason=recents_silent_reparent)"
                                )
                                onTaskReturned(taskId, "recents_silent_reparent")
                            }
                            return@hookMethodSafe res
                        }

                        // Fallback to single-transition native reparent via launchDisplayId=0.
                        TaskRelaunchGuardHooks.markTaskMigrating(taskId)
                        val optsWithDisplay0 = ensureDefaultLaunchDisplayOption(bOptions)
                        val res = chain.proceed(arrayOf<Any?>(args[0], optsWithDisplay0))
                        val liveDisplay = resolveLiveTaskDisplayId(chain.thisObject, taskId)
                        if (isPhantomDisplay(liveDisplay)) {
                            pullTaskToDisplay0(xposed, chain.thisObject, taskId, liveDisplay, "recents_fallback", onTaskReturned)
                        } else {
                            xposed.log(
                                Log.INFO,
                                StageConstants.HOOK_TAG,
                                "[TaskReturn] Returned task #$taskId from D#$taskDisplay -> D#0 (reason=recents_single_transition)"
                            )
                            onTaskReturned(taskId, "recents_single_transition")
                        }
                        return@hookMethodSafe res
                    }
                    chain.proceed()
                }) {
                count++
            }
        }

        // 2. Explicit moveTaskToFront(IApplicationThread, String, int taskId, int flags, Bundle bOptions)
        atmsClass.declaredMethods.firstOrNull { m ->
            m.name == "moveTaskToFront" &&
                m.parameterTypes.size == 5 &&
                m.parameterTypes[2] == Int::class.javaPrimitiveType &&
                m.parameterTypes[4] == Bundle::class.java
        }?.let { m ->
            if (hookMethodSafe(xposed, m) { chain ->
                    if (!hasPhantomDisplays()) return@hookMethodSafe chain.proceed()
                    val args = chain.args
                    val taskId = (args.getOrNull(2) as? Number)?.toInt() ?: -1
                    val bOptions = args.getOrNull(4) as? Bundle
                    val taskDisplay = resolveTaskDisplayId(chain.thisObject, taskId, lookupCachedTaskDisplay)
                    if (taskId > 0 && isPhantomDisplay(taskDisplay)) {
                        pullTaskToDisplay0(xposed, chain.thisObject, taskId, taskDisplay, "moveTaskToFront", onTaskReturned)
                        val fixedOpts = normalizeLaunchDisplayOption(bOptions)
                        if (fixedOpts != null) {
                            return@hookMethodSafe chain.proceed(
                                Array<Any?>(args.size) { idx -> if (idx == 4) fixedOpts else args[idx] }
                            )
                        }
                    }
                    chain.proceed()
                }) {
                count++
            }
        }

        // 3. Home launcher icon / notification tap reusing an existing staged Task
        val starterClass = runCatching {
            Class.forName("com.android.server.wm.ActivityStarter", false, cl)
        }.getOrNull()
        val taskClass = runCatching {
            Class.forName("com.android.server.wm.Task", false, cl)
        }.getOrNull()
        if (starterClass != null && taskClass != null) {
            taskIdField = runCatching { taskClass.getDeclaredField("mTaskId").apply { isAccessible = true } }.getOrNull()
            taskEffectiveUidField = findFieldDeep(taskClass, "effectiveUid")
            taskRealActivityField = findFieldDeep(taskClass, "realActivity")
            taskOrigActivityField = findFieldDeep(taskClass, "origActivity")
            starterServiceField = runCatching { starterClass.getDeclaredField("mService").apply { isAccessible = true } }.getOrNull()
            starterSourceField = runCatching { starterClass.getDeclaredField("mSourceRecord").apply { isAccessible = true } }.getOrNull()
            starterOptionsField = runCatching { starterClass.getDeclaredField("mOptions").apply { isAccessible = true } }.getOrNull()
            starterRootWcField = runCatching { starterClass.getDeclaredField("mRootWindowContainer").apply { isAccessible = true } }.getOrNull()
            starterPreferredTdaField = runCatching { starterClass.getDeclaredField("mPreferredTaskDisplayArea").apply { isAccessible = true } }.getOrNull()
            starterLaunchParamsField = runCatching { starterClass.getDeclaredField("mLaunchParams").apply { isAccessible = true } }.getOrNull()
            starterTargetRootTaskField = runCatching { starterClass.getDeclaredField("mTargetRootTask").apply { isAccessible = true } }.getOrNull()
            starterCallingUidField = findFieldDeep(starterClass, "mCallingUid")
            starterRealCallingUidField = findFieldDeep(starterClass, "mRealCallingUid")
            starterRequestField = findFieldDeep(starterClass, "mRequest")
            starterStartActivityField = findFieldDeep(starterClass, "mStartActivity")

            runCatching {
                val rwcClass = Class.forName("com.android.server.wm.RootWindowContainer", false, cl)
                getDefaultTdaMethod = rwcClass.getDeclaredMethod("getDefaultTaskDisplayArea").apply { isAccessible = true }
                rwcAnyTaskForIdMethod = rwcClass.getDeclaredMethod("anyTaskForId", Int::class.javaPrimitiveType!!).apply {
                    isAccessible = true
                }
                rwcEnsureActivitiesVisibleMethod = rwcClass.getDeclaredMethod("ensureActivitiesVisible").apply {
                    isAccessible = true
                }
                rwcGetDisplayContentMethod = runCatching {
                    rwcClass.getDeclaredMethod("getDisplayContent", Int::class.javaPrimitiveType!!).apply {
                        isAccessible = true
                    }
                }.getOrElse {
                    rwcClass.getDeclaredMethod("getDisplayContentOrCreate", Int::class.javaPrimitiveType!!).apply {
                        isAccessible = true
                    }
                }
                rwcResumeFocusedTasksMethod = runCatching {
                    rwcClass.getDeclaredMethod("resumeFocusedTasksTopActivities").apply { isAccessible = true }
                }.getOrNull()
            }
            runCatching {
                val dcClass = Class.forName("com.android.server.wm.DisplayContent", false, cl)
                dcGetDefaultTdaMethod = dcClass.getDeclaredMethod("getDefaultTaskDisplayArea").apply {
                    isAccessible = true
                }
            }
            runCatching {
                val tdaClass = Class.forName("com.android.server.wm.TaskDisplayArea", false, cl)
                taskReparentToTdaMethod = taskClass.getDeclaredMethod(
                    "reparent",
                    tdaClass,
                    Boolean::class.javaPrimitiveType!!
                ).apply { isAccessible = true }
            }
            runCatching {
                val reqClass = Class.forName("com.android.server.wm.ActivityStarter\$Request", false, cl)
                reqIntentField = findFieldDeep(reqClass, "intent")
                reqActivityInfoField = findFieldDeep(reqClass, "activityInfo")
                reqCallingPackageField = findFieldDeep(reqClass, "callingPackage")
                reqCallingUidField = findFieldDeep(reqClass, "callingUid")
                reqRealCallingUidField = findFieldDeep(reqClass, "realCallingUid")
                reqOriginatingPendingIntentField = findFieldDeep(reqClass, "originatingPendingIntent")
                reqResultToField = findFieldDeep(reqClass, "resultTo")
                reqInTaskField = findFieldDeep(reqClass, "inTask")
                reqActivityOptionsField = findFieldDeep(reqClass, "activityOptions")
            }
            runCatching {
                val wcClass = Class.forName("com.android.server.wm.WindowContainer", false, cl)
                wcGetSurfaceControlMethod = wcClass.getDeclaredMethod("getSurfaceControl").apply {
                    isAccessible = true
                }
                wcIsVisibleMethod = runCatching {
                    wcClass.getDeclaredMethod("isVisible").apply { isAccessible = true }
                }.getOrNull()
                wcIsVisibleRequestedMethod = runCatching {
                    wcClass.getDeclaredMethod("isVisibleRequested").apply { isAccessible = true }
                }.getOrNull()
            }
            runCatching {
                val txClass = SurfaceControl.Transaction::class.java
                txHideMethod = txClass.getMethod("hide", SurfaceControl::class.java)
                txShowMethod = txClass.getMethod("show", SurfaceControl::class.java)
            }
            runCatching {
                val arClass = Class.forName("com.android.server.wm.ActivityRecord", false, cl)
                arForTokenLockedMethod = arClass.getDeclaredMethod("forTokenLocked", IBinder::class.java).apply {
                    isAccessible = true
                }
                arGetUidMethod = runCatching {
                    arClass.getDeclaredMethod("getUid").apply { isAccessible = true }
                }.getOrNull()
                arPackageNameField = findFieldDeep(arClass, "packageName")
                arInfoField = findFieldDeep(arClass, "info")
            }
            runCatching {
                val safeOptsClass = Class.forName("com.android.server.wm.SafeActivityOptions", false, cl)
                safeOptsGetOriginalMethod = runCatching {
                    safeOptsClass.getDeclaredMethod("getOriginalOptions").apply { isAccessible = true }
                }.getOrNull()
                safeOptsOriginalField = findFieldDeep(safeOptsClass, "mOriginalOptions")
            }
            runCatching {
                val lpClass = Class.forName("com.android.server.wm.LaunchParamsController\$LaunchParams", false, cl)
                launchParamsPreferredTdaField = lpClass.getDeclaredField("mPreferredTaskDisplayArea").apply { isAccessible = true }
            }

            // 3A. Redirect preferred TaskDisplayArea back to D#0 when computeLaunchParams targets a phantom VD
            starterClass.declaredMethods.firstOrNull { m ->
                m.name == "computeLaunchParams" &&
                    m.parameterTypes.size == 3 &&
                    taskClass.isAssignableFrom(m.parameterTypes[2])
            }?.let { m ->
                if (hookMethodSafe(xposed, m) { chain ->
                        val res = chain.proceed()
                        if (!hasPhantomDisplays()) return@hookMethodSafe res
                        val preferredTda = runCatching { starterPreferredTdaField?.get(chain.thisObject) }.getOrNull()
                        val preferredDisplayId = if (preferredTda != null) readDisplayId(preferredTda) else -1
                        if (isPhantomDisplay(preferredDisplayId)) {
                            val sourceRecord = chain.args.getOrNull(1)
                                ?: runCatching { starterSourceField?.get(chain.thisObject) }.getOrNull()
                            val sourceDisplay = if (sourceRecord != null) readDisplayId(sourceRecord) else -1
                            val options = runCatching { starterOptionsField?.get(chain.thisObject) as? ActivityOptions }.getOrNull()
                            val requestedDisplay = readLaunchDisplayId(options)
                            val startRecord = chain.args.getOrNull(0)
                            val targetTask = chain.args.getOrNull(2)
                            if (!shouldKeepStarterOnPhantomDisplay(
                                    starter = chain.thisObject,
                                    startRecord = startRecord,
                                    targetTask = targetTask,
                                    sourceDisplay = sourceDisplay,
                                    requestedDisplay = requestedDisplay,
                                    isPhantomDisplay = isPhantomDisplay,
                                    isStagedUid = isStagedUid
                                )
                            ) {
                                if (redirectStarterToDefaultDisplay(chain.thisObject, isPhantomDisplay)) {
                                    if (requestedDisplay > 0) {
                                        runCatching { options?.setLaunchDisplayId(Display.DEFAULT_DISPLAY) }
                                    }
                                    xposed.log(
                                        Log.INFO,
                                        StageConstants.HOOK_TAG,
                                        "[TaskReturn] Redirected computeLaunchParams from D#$preferredDisplayId -> D#0"
                                    )
                                }
                            }
                        }
                        res
                    }) {
                    count++
                }
            }

            // 3B. Home launcher icon / notification tap reusing an existing staged Task
            starterClass.declaredMethods.firstOrNull { m ->
                m.name == "recycleTask" &&
                    m.parameterTypes.isNotEmpty() &&
                    taskClass.isAssignableFrom(m.parameterTypes[0])
            }?.let { m ->
                if (hookMethodSafe(xposed, m) { chain ->
                        if (!hasPhantomDisplays()) return@hookMethodSafe chain.proceed()
                        val targetTask = chain.args.getOrNull(0) ?: return@hookMethodSafe chain.proceed()
                        val taskDisplay = readDisplayId(targetTask)
                        if (isPhantomDisplay(taskDisplay)) {
                            val sourceRecord = runCatching { starterSourceField?.get(chain.thisObject) }.getOrNull()
                            val sourceDisplay = if (sourceRecord != null) readDisplayId(sourceRecord) else -1
                            val options = runCatching { starterOptionsField?.get(chain.thisObject) as? ActivityOptions }.getOrNull()
                            val requestedDisplay = readLaunchDisplayId(options)
                            if (!shouldKeepStarterOnPhantomDisplay(
                                    starter = chain.thisObject,
                                    startRecord = null,
                                    targetTask = targetTask,
                                    sourceDisplay = sourceDisplay,
                                    requestedDisplay = requestedDisplay,
                                    isPhantomDisplay = isPhantomDisplay,
                                    isStagedUid = isStagedUid
                                )
                            ) {
                                val taskId = runCatching { taskIdField?.getInt(targetTask) ?: -1 }.getOrDefault(-1)
                                val atms = runCatching { starterServiceField?.get(chain.thisObject) }.getOrNull()
                                if (taskId > 0 && atms != null) {
                                    val silentMoved = silentReparentTaskToDisplay0Bottom(
                                        xposed = xposed,
                                        atms = atms,
                                        task = targetTask,
                                        taskId = taskId,
                                        fromDisplayId = taskDisplay,
                                        isPhantomDisplay = isPhantomDisplay
                                    )
                                    val returnReason = if (silentMoved) {
                                        "launcher_reuse_silent"
                                    } else {
                                        "launcher_reuse_fallback"
                                    }
                                    if (!silentMoved) {
                                        pullTaskToDisplay0(xposed, atms, taskId, taskDisplay, returnReason, onTaskReturned = null)
                                    }
                                    redirectStarterToDefaultDisplay(chain.thisObject, isPhantomDisplay)
                                    val postMoveDisplay = readDisplayId(targetTask)
                                    if (postMoveDisplay != Display.DEFAULT_DISPLAY) {
                                        xposed.log(
                                            Log.WARN,
                                            StageConstants.HOOK_TAG,
                                            "[TaskReturn] Task #$taskId still on D#$postMoveDisplay after $returnReason"
                                        )
                                    }
                                    if (requestedDisplay > 0) {
                                        runCatching { options?.setLaunchDisplayId(Display.DEFAULT_DISPLAY) }
                                    }
                                    val res = chain.proceed()
                                    if (silentMoved) {
                                        xposed.log(
                                            Log.INFO,
                                            StageConstants.HOOK_TAG,
                                            "[TaskReturn] Returned task #$taskId from D#$taskDisplay -> D#0 (reason=$returnReason)"
                                        )
                                    }
                                    onTaskReturned(taskId, returnReason)
                                    return@hookMethodSafe res
                                }
                            }
                        }
                        chain.proceed()
                    }) {
                    count++
                }
            }

            // 3C. Pre-reparent staged task to D#0 bottom before ActivityStarter starts its launch transition
            starterClass.declaredMethods.firstOrNull { m ->
                m.name == "executeRequest" &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0].name == "com.android.server.wm.ActivityStarter\$Request"
            }?.let { m ->
                if (hookMethodSafe(xposed, m) { chain ->
                        if (!hasPhantomDisplays()) return@hookMethodSafe chain.proceed()
                        val req = chain.args.getOrNull(0) ?: return@hookMethodSafe chain.proceed()
                        val resultTo = runCatching { reqResultToField?.get(req) }.getOrNull()
                        val inTask = runCatching { reqInTaskField?.get(req) }.getOrNull()
                        if (inTask == null) {
                            val targetPkg = resolveRequestTargetPackage(req)
                            val callingPkg = runCatching { reqCallingPackageField?.get(req) as? String }.getOrNull()
                            val hasPendingIntent = runCatching {
                                reqOriginatingPendingIntentField?.get(req) != null
                            }.getOrDefault(false)
                            val sourceDisplay = readSourceDisplayFromToken(resultTo)
                            val realUid = readIntField(reqRealCallingUidField, req)
                            val callUid = readIntField(reqCallingUidField, req)
                            val effectiveCallerUid = if (realUid >= 0) realUid else callUid
                            val requestedDisplay = readSafeActivityOptionsDisplayId(
                                runCatching { reqActivityOptionsField?.get(req) }.getOrNull()
                            )
                            val fromStagedCaller = requestedDisplay != Display.DEFAULT_DISPLAY && !hasPendingIntent &&
                                sourceDisplay < 0 && (
                                    (resultTo != null && callingPkg != null && lookupStagedTaskByPackage(callingPkg) > 0) ||
                                        isStagedUid(effectiveCallerUid)
                                    )
                            if (TaskReturnPolicy.shouldPreReparentInExecuteRequest(
                                    targetPackage = targetPkg,
                                    callingPackage = callingPkg,
                                    hasOriginatingPendingIntent = hasPendingIntent,
                                    sourceIsPhantom = isPhantomDisplay(sourceDisplay),
                                    requestedIsPhantom = isPhantomDisplay(requestedDisplay),
                                    fromStagedCaller = fromStagedCaller
                                )
                            ) {
                                val stagedTaskId = lookupStagedTaskByPackage(targetPkg!!)
                                if (stagedTaskId > 0) {
                                    val atms = runCatching { starterServiceField?.get(chain.thisObject) }.getOrNull()
                                    val taskDisplay = resolveTaskDisplayId(atms, stagedTaskId, lookupCachedTaskDisplay)
                                    if (atms != null && isPhantomDisplay(taskDisplay)) {
                                        val transitionAlreadyActive = isShellTransitionActive()
                                        val behavior = TaskReturnPolicy.preReparentBehavior(transitionAlreadyActive)
                                        val preReparent = silentReparentToDisplay0Bottom(
                                            xposed = xposed,
                                            atms = atms,
                                            taskId = stagedTaskId,
                                            fromDisplayId = taskDisplay,
                                            isPhantomDisplay = isPhantomDisplay,
                                            isShellTransitionActive = isShellTransitionActive,
                                            allowDuringTransition = true,
                                            keepLayoutDeferred = behavior.keepLayoutDeferred,
                                            hideSurface = behavior.hideSurface
                                        )
                                        if (preReparent.moved) {
                                            val returnReason = if (transitionAlreadyActive) {
                                                "launcher_silent_reparent_busy"
                                            } else {
                                                "launcher_silent_reparent"
                                            }
                                            val res = try {
                                                chain.proceed()
                                            } finally {
                                                if (preReparent.layoutDeferred) {
                                                    continueWindowLayoutSafe(atms)
                                                }
                                                val hiddenSc = preReparent.hiddenSurface
                                                if (hiddenSc != null && !isShellTransitionActive()) {
                                                    setSurfaceVisibility(hiddenSc, visible = true)
                                                }
                                            }
                                            xposed.log(
                                                Log.INFO,
                                                StageConstants.HOOK_TAG,
                                                "[TaskReturn] Returned task #$stagedTaskId from D#$taskDisplay -> D#0 (reason=$returnReason)"
                                            )
                                            onTaskReturned(stagedTaskId, returnReason)
                                            return@hookMethodSafe res
                                        }
                                    }
                                }
                            }
                        }
                        chain.proceed()
                    }) {
                    count++
                }
            }
        }

        xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[TaskReturn] Hooked Recents/Launcher return guards ($count methods)")
        return count
    }

    private inline fun hookMethodSafe(
        xposed: XposedInterface,
        method: Method,
        crossinline block: (XposedInterface.Chain) -> Any?
    ): Boolean {
        return try {
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain -> block(chain) }
            true
        } catch (t: Throwable) {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[TaskReturn] Failed to hook ${method.declaringClass.simpleName}.${method.name}: ${t.message}")
            false
        }
    }

    private fun resolveLiveTaskDisplayId(atms: Any?, taskId: Int): Int {
        if (atms == null || taskId <= 0) return -1
        return runCatching {
            val all = getAllRootTaskInfosMethod?.invoke(atms) as? List<*> ?: return -1
            for (obj in all) {
                if (obj == null) continue
                val tId = obj.javaClass.getField("taskId").getInt(obj)
                if (tId == taskId) {
                    return obj.javaClass.getField("displayId").getInt(obj)
                }
            }
            -1
        }.getOrDefault(-1)
    }

    private fun resolveTaskDisplayId(
        atms: Any?,
        taskId: Int,
        lookupCachedTaskDisplay: (Int) -> Int
    ): Int {
        if (taskId <= 0) return -1
        val cached = lookupCachedTaskDisplay(taskId)
        if (cached > 0) return cached
        return resolveLiveTaskDisplayId(atms, taskId)
    }

    private fun readDisplayId(obj: Any): Int {
        return runCatching {
            val cls = obj.javaClass
            val cached = getDisplayIdMethodCache.computeIfAbsent(cls) { start ->
                var c: Class<*>? = start
                var found: Method? = null
                while (c != null && found == null) {
                    found = runCatching {
                        c.getDeclaredMethod("getDisplayId").apply { isAccessible = true }
                    }.getOrNull()
                    c = c.superclass
                }
                Optional.ofNullable(found)
            }
            val method = cached.orElse(null) ?: return -1
            (method.invoke(obj) as? Number)?.toInt() ?: -1
        }.getOrDefault(-1)
    }

    private fun readLaunchDisplayId(options: ActivityOptions?): Int {
        if (options == null) return -1
        return runCatching {
            (ActivityOptions::class.java.getMethod("getLaunchDisplayId").invoke(options) as? Number)?.toInt() ?: -1
        }.getOrDefault(-1)
    }

    private fun ensureDefaultLaunchDisplayOption(bOptions: Bundle?): Bundle {
        val copy = if (bOptions != null) Bundle(bOptions) else Bundle()
        copy.putInt(KEY_LAUNCH_DISPLAY_ID, Display.DEFAULT_DISPLAY)
        return copy
    }

    private fun normalizeLaunchDisplayOption(bOptions: Bundle?): Bundle? {
        if (bOptions == null) return null
        if (!bOptions.containsKey(KEY_LAUNCH_DISPLAY_ID)) return null
        val launchDisplay = bOptions.getInt(KEY_LAUNCH_DISPLAY_ID, -1)
        if (launchDisplay <= 0) return null
        return Bundle(bOptions).apply {
            putInt(KEY_LAUNCH_DISPLAY_ID, Display.DEFAULT_DISPLAY)
        }
    }

    private fun redirectStarterToDefaultDisplay(
        starter: Any,
        isPhantomDisplay: (Int) -> Boolean
    ): Boolean {
        return runCatching {
            val rootWc = starterRootWcField?.get(starter) ?: return false
            val defaultTda = getDefaultTdaMethod?.invoke(rootWc) ?: return false
            starterPreferredTdaField?.set(starter, defaultTda)
            val lp = starterLaunchParamsField?.get(starter)
            if (lp != null) {
                launchParamsPreferredTdaField?.set(lp, defaultTda)
            }
            val targetRoot = starterTargetRootTaskField?.get(starter)
            if (targetRoot != null && isPhantomDisplay(readDisplayId(targetRoot))) {
                starterTargetRootTaskField?.set(starter, null)
            }
            true
        }.getOrDefault(false)
    }

    private fun findFieldDeep(startClass: Class<*>, name: String): Field? {
        var c: Class<*>? = startClass
        while (c != null) {
            val f = runCatching {
                c.getDeclaredField(name).apply { isAccessible = true }
            }.getOrNull()
            if (f != null) return f
            c = c.superclass
        }
        return null
    }

    private fun shouldKeepStarterOnPhantomDisplay(
        starter: Any,
        startRecord: Any?,
        targetTask: Any?,
        sourceDisplay: Int,
        requestedDisplay: Int,
        isPhantomDisplay: (Int) -> Boolean,
        isStagedUid: (Int) -> Boolean
    ): Boolean {
        val sourceIsPhantom = isPhantomDisplay(sourceDisplay)
        val requestedIsPhantom = isPhantomDisplay(requestedDisplay)
        if (sourceIsPhantom || requestedIsPhantom) return true
        if (sourceDisplay == Display.DEFAULT_DISPLAY) return false
        val req = runCatching { starterRequestField?.get(starter) }.getOrNull()
        val hasPendingIntent = req != null && runCatching {
            reqOriginatingPendingIntentField?.get(req) != null
        }.getOrDefault(false)
        val realUid = readIntField(starterRealCallingUidField, starter)
            .takeIf { it >= 0 }
            ?: readIntField(reqRealCallingUidField, req)
        val callUid = readIntField(starterCallingUidField, starter)
            .takeIf { it >= 0 }
            ?: readIntField(reqCallingUidField, req)
        val effectiveCallerUid = if (realUid >= 0) realUid else callUid

        val record = startRecord ?: runCatching { starterStartActivityField?.get(starter) }.getOrNull()
        val targetUid = readTaskEffectiveUid(targetTask)
            .takeIf { it >= 0 }
            ?: readRecordUid(record)
        val callingPkg = if (req != null) {
            runCatching { reqCallingPackageField?.get(req) as? String }.getOrNull()
        } else {
            null
        }
        val targetPkg = readTaskPackageName(targetTask)
            ?: readRecordPackageName(record)
            ?: if (req != null) resolveRequestTargetPackage(req) else null

        return TaskReturnPolicy.shouldKeepOnPhantomDisplay(
            sourceIsPhantom = false,
            requestedDisplayId = requestedDisplay,
            requestedIsPhantom = false,
            hasOriginatingPendingIntent = hasPendingIntent,
            effectiveCallerUid = effectiveCallerUid,
            targetUid = targetUid,
            callingPackage = callingPkg,
            targetPackage = targetPkg,
            isCallerUidStaged = effectiveCallerUid >= 0 && isStagedUid(effectiveCallerUid),
            sourceDisplayId = sourceDisplay
        )
    }

    private fun readIntField(field: Field?, target: Any?): Int {
        if (field == null || target == null) return -1
        return runCatching { field.getInt(target) }.getOrDefault(-1)
    }

    private fun readTaskEffectiveUid(task: Any?): Int {
        if (task == null) return -1
        return readIntField(taskEffectiveUidField, task)
    }

    private fun readTaskPackageName(task: Any?): String? {
        if (task == null) return null
        val real = runCatching { (taskRealActivityField?.get(task) as? ComponentName)?.packageName }.getOrNull()
        if (!real.isNullOrEmpty()) return real
        return runCatching { (taskOrigActivityField?.get(task) as? ComponentName)?.packageName }.getOrNull()
    }

    private fun readRecordUid(record: Any?): Int {
        if (record == null) return -1
        val viaMethod = runCatching { (arGetUidMethod?.invoke(record) as? Number)?.toInt() ?: -1 }.getOrDefault(-1)
        if (viaMethod >= 0) return viaMethod
        return runCatching {
            (arInfoField?.get(record) as? ActivityInfo)?.applicationInfo?.uid ?: -1
        }.getOrDefault(-1)
    }

    private fun readRecordPackageName(record: Any?): String? {
        if (record == null) return null
        val pkg = runCatching { arPackageNameField?.get(record) as? String }.getOrNull()
        if (!pkg.isNullOrEmpty()) return pkg
        return runCatching { (arInfoField?.get(record) as? ActivityInfo)?.packageName }.getOrNull()
    }

    private fun resolveRequestTargetPackage(req: Any): String? {
        val infoPkg = runCatching {
            (reqActivityInfoField?.get(req) as? ActivityInfo)?.packageName
        }.getOrNull()
        if (!infoPkg.isNullOrEmpty()) return infoPkg
        return runCatching {
            val intent = reqIntentField?.get(req) as? Intent ?: return@runCatching null
            intent.component?.packageName ?: intent.`package`
        }.getOrNull()
    }

    private fun readSourceDisplayFromToken(resultTo: Any?): Int {
        if (resultTo !is IBinder) return -1
        val ar = runCatching { arForTokenLockedMethod?.invoke(null, resultTo) }.getOrNull() ?: return -1
        return readDisplayId(ar)
    }

    private fun readSafeActivityOptionsDisplayId(safeOpts: Any?): Int {
        if (safeOpts == null) return -1
        val opts = runCatching {
            (safeOptsGetOriginalMethod?.invoke(safeOpts) as? ActivityOptions)
                ?: (safeOptsOriginalField?.get(safeOpts) as? ActivityOptions)
        }.getOrNull()
        return readLaunchDisplayId(opts)
    }

    fun silentReturnToDisplay0Background(
        xposed: XposedInterface,
        atms: Any,
        taskId: Int,
        fromDisplayId: Int,
        isPhantomDisplay: (Int) -> Boolean
    ): Boolean {
        val moved = silentReparentToDisplay0Bottom(
            xposed = xposed,
            atms = atms,
            taskId = taskId,
            fromDisplayId = fromDisplayId,
            isPhantomDisplay = isPhantomDisplay,
            isShellTransitionActive = { false },
            allowDuringTransition = true,
            keepLayoutDeferred = false,
            hideSurface = false
        ).moved
        if (moved) {
            xposed.log(
                Log.INFO,
                StageConstants.HOOK_TAG,
                "[TaskReturn] Returned task #$taskId from D#$fromDisplayId -> D#0 bottom (reason=background_unstage)"
            )
        }
        return moved
    }

    private fun isTaskVisibleOnDisplay(task: Any): Boolean {
        return runCatching {
            (wcIsVisibleMethod?.invoke(task) as? Boolean) == true ||
                (wcIsVisibleRequestedMethod?.invoke(task) as? Boolean) == true
        }.getOrDefault(false)
    }

    private fun silentReparentTaskToDisplay0Bottom(
        xposed: XposedInterface,
        atms: Any,
        task: Any,
        taskId: Int,
        fromDisplayId: Int,
        isPhantomDisplay: (Int) -> Boolean
    ): Boolean {
        val globalLock = runCatching { atmsGlobalLockField?.get(atms) }.getOrNull() ?: return false
        val defaultTdaMethod = getDefaultTdaMethod ?: return false
        val reparentMethod = taskReparentToTdaMethod ?: return false
        val deferMethod = atmsDeferWindowLayoutMethod
        val continueMethod = atmsContinueWindowLayoutMethod
        val canDefer = deferMethod != null && continueMethod != null
        val token = Binder.clearCallingIdentity()
        return try {
            TaskRelaunchGuardHooks.runInPhantomReparent(taskId) {
                synchronized(globalLock) {
                    val rwc = atmsRootWcField?.get(atms) ?: return@synchronized false
                    val liveDisplay = readDisplayId(task)
                    if (!isPhantomDisplay(liveDisplay)) return@synchronized false
                    val defaultTda = defaultTdaMethod.invoke(rwc) ?: return@synchronized false
                    var deferred = false
                    try {
                        if (canDefer) {
                            deferMethod.invoke(atms)
                            deferred = true
                        }
                        reparentMethod.invoke(task, defaultTda, false)
                    } finally {
                        if (deferred) {
                            runCatching { continueMethod?.invoke(atms) }
                        }
                    }
                    val moved = readDisplayId(task) == Display.DEFAULT_DISPLAY
                    if (moved) {
                        xposed.log(
                            Log.INFO,
                            StageConstants.HOOK_TAG,
                            "[TaskReturn] Silently reparented recycled task #$taskId from D#$fromDisplayId -> D#0 bottom"
                        )
                    }
                    moved
                }
            }
        } catch (t: Throwable) {
            xposed.log(
                Log.WARN,
                StageConstants.HOOK_TAG,
                "[TaskReturn] Silent recycle reparent failed for task #$taskId: ${t.message}"
            )
            false
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    fun silentStageToPhantomDisplay(
        xposed: XposedInterface,
        atms: Any,
        taskId: Int,
        targetDisplayId: Int,
        isShellTransitionActive: () -> Boolean,
        abortIfVisibleOnDisplay0: Boolean = false
    ): SilentStageResult {
        if (taskId <= 0 || targetDisplayId <= 0) return SilentStageResult(SilentStageOutcome.FAILED)
        val globalLock = runCatching { atmsGlobalLockField?.get(atms) }.getOrNull()
            ?: return SilentStageResult(SilentStageOutcome.FAILED)
        val anyTaskMethod = rwcAnyTaskForIdMethod ?: return SilentStageResult(SilentStageOutcome.FAILED)
        val getDcMethod = rwcGetDisplayContentMethod ?: return SilentStageResult(SilentStageOutcome.FAILED)
        val getDcDefaultTdaMethod = dcGetDefaultTdaMethod ?: return SilentStageResult(SilentStageOutcome.FAILED)
        val reparentMethod = taskReparentToTdaMethod ?: return SilentStageResult(SilentStageOutcome.FAILED)
        val deferMethod = atmsDeferWindowLayoutMethod
        val continueMethod = atmsContinueWindowLayoutMethod
        val canDefer = deferMethod != null && continueMethod != null
        val token = Binder.clearCallingIdentity()
        return try {
            TaskRelaunchGuardHooks.runInPhantomReparent(taskId) {
                synchronized(globalLock) {
                    val rwc = atmsRootWcField?.get(atms) ?: return@synchronized SilentStageResult(SilentStageOutcome.FAILED)
                    val task = anyTaskMethod.invoke(rwc, taskId) ?: return@synchronized SilentStageResult(SilentStageOutcome.FAILED)
                    val fromDisplay = readDisplayId(task)
                    val pkg = readTaskPackageName(task)
                    if (fromDisplay == targetDisplayId) {
                        return@synchronized SilentStageResult(SilentStageOutcome.MOVED, pkg)
                    }
                    if (TaskReturnPolicy.shouldAbortStaleAutoStage(
                            isAutoStage = abortIfVisibleOnDisplay0,
                            fromDisplayId = fromDisplay,
                            isVisibleOnDisplay = isTaskVisibleOnDisplay(task)
                        )
                    ) {
                        xposed.log(
                            Log.INFO,
                            StageConstants.HOOK_TAG,
                            "[TaskReturn] Aborted stale auto-stage for task #$taskId ($pkg): visible on D#0"
                        )
                        return@synchronized SilentStageResult(SilentStageOutcome.ABORTED, pkg)
                    }
                    val transitionActive = isShellTransitionActive()
                    val targetDc = getDcMethod.invoke(rwc, targetDisplayId)
                        ?: return@synchronized SilentStageResult(SilentStageOutcome.FAILED, pkg)
                    val targetTda = getDcDefaultTdaMethod.invoke(targetDc)
                        ?: return@synchronized SilentStageResult(SilentStageOutcome.FAILED, pkg)
                    var deferred = false
                    try {
                        if (canDefer) {
                            deferMethod.invoke(atms)
                            deferred = true
                        }
                        reparentMethod.invoke(task, targetTda, true)
                        runCatching { rwcResumeFocusedTasksMethod?.invoke(rwc) }
                        runCatching { rwcEnsureActivitiesVisibleMethod?.invoke(rwc) }
                    } finally {
                        if (deferred) {
                            runCatching { continueMethod?.invoke(atms) }
                        }
                    }
                    val moved = readDisplayId(task) == targetDisplayId
                    if (moved) {
                        xposed.log(
                            Log.INFO,
                            StageConstants.HOOK_TAG,
                            "[TaskReturn] Silently staged task #$taskId from D#$fromDisplay -> D#$targetDisplayId (transition=$transitionActive)"
                        )
                        SilentStageResult(SilentStageOutcome.MOVED, pkg)
                    } else {
                        SilentStageResult(SilentStageOutcome.FAILED, pkg)
                    }
                }
            }
        } catch (t: Throwable) {
            xposed.log(
                Log.WARN,
                StageConstants.HOOK_TAG,
                "[TaskReturn] Silent stage failed for task #$taskId -> D#$targetDisplayId: ${t.message}"
            )
            SilentStageResult(SilentStageOutcome.FAILED)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun silentReparentToDisplay0Bottom(
        xposed: XposedInterface,
        atms: Any,
        taskId: Int,
        fromDisplayId: Int,
        isPhantomDisplay: (Int) -> Boolean,
        isShellTransitionActive: () -> Boolean,
        allowDuringTransition: Boolean = false,
        keepLayoutDeferred: Boolean = false,
        hideSurface: Boolean = keepLayoutDeferred
    ): SilentReparentResult {
        if (taskId <= 0 || (!allowDuringTransition && isShellTransitionActive())) return SilentReparentResult(false, false)
        val globalLock = runCatching { atmsGlobalLockField?.get(atms) }.getOrNull()
            ?: return SilentReparentResult(false, false)
        val anyTaskMethod = rwcAnyTaskForIdMethod ?: return SilentReparentResult(false, false)
        val defaultTdaMethod = getDefaultTdaMethod ?: return SilentReparentResult(false, false)
        val reparentMethod = taskReparentToTdaMethod ?: return SilentReparentResult(false, false)
        val deferMethod = atmsDeferWindowLayoutMethod
        val continueMethod = atmsContinueWindowLayoutMethod
        val canDefer = deferMethod != null && continueMethod != null
        val token = Binder.clearCallingIdentity()
        return try {
            TaskRelaunchGuardHooks.runInPhantomReparent(taskId) {
                synchronized(globalLock) {
                    val rwc = atmsRootWcField?.get(atms) ?: return@synchronized SilentReparentResult(false, false)
                    val task = anyTaskMethod.invoke(rwc, taskId) ?: return@synchronized SilentReparentResult(false, false)
                    val liveDisplay = readDisplayId(task)
                    if (!isPhantomDisplay(liveDisplay)) return@synchronized SilentReparentResult(false, false)
                    val defaultTda = defaultTdaMethod.invoke(rwc) ?: return@synchronized SilentReparentResult(false, false)
                    var deferred = false
                    var moved = false
                    var hiddenSc: SurfaceControl? = null
                    try {
                        if (canDefer) {
                            deferMethod.invoke(atms)
                            deferred = true
                        }
                        reparentMethod.invoke(task, defaultTda, false)
                        runCatching { rwcEnsureActivitiesVisibleMethod?.invoke(rwc) }
                        moved = readDisplayId(task) == Display.DEFAULT_DISPLAY
                        if (moved && hideSurface) {
                            val sc = runCatching { wcGetSurfaceControlMethod?.invoke(task) as? SurfaceControl }.getOrNull()
                            if (sc != null && sc.isValid && setSurfaceVisibility(sc, visible = false)) {
                                hiddenSc = sc
                            }
                        }
                        if (moved) {
                            xposed.log(
                                Log.INFO,
                                StageConstants.HOOK_TAG,
                                "[TaskReturn] Silently pre-reparented task #$taskId from D#$fromDisplayId -> D#0 bottom (keepDeferred=${keepLayoutDeferred && deferred}, hiddenSurface=${hiddenSc != null})"
                            )
                        }
                    } finally {
                        if (deferred && !(moved && keepLayoutDeferred)) {
                            runCatching { continueMethod?.invoke(atms) }
                            deferred = false
                        }
                    }
                    SilentReparentResult(
                        moved = moved,
                        layoutDeferred = moved && deferred && keepLayoutDeferred,
                        hiddenSurface = hiddenSc
                    )
                }
            }
        } catch (t: Throwable) {
            xposed.log(
                Log.WARN,
                StageConstants.HOOK_TAG,
                "[TaskReturn] Silent pre-reparent failed for task #$taskId: ${t.message}"
            )
            SilentReparentResult(false, false)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun setSurfaceVisibility(sc: SurfaceControl, visible: Boolean): Boolean {
        if (!sc.isValid) return false
        val method = (if (visible) txShowMethod else txHideMethod) ?: return false
        return runCatching {
            val tx = SurfaceControl.Transaction()
            try {
                method.invoke(tx, sc)
                tx.apply()
                true
            } finally {
                tx.close()
            }
        }.getOrDefault(false)
    }

    private fun continueWindowLayoutSafe(atms: Any) {
        val token = Binder.clearCallingIdentity()
        try {
            val globalLock = runCatching { atmsGlobalLockField?.get(atms) }.getOrNull()
            if (globalLock != null) {
                synchronized(globalLock) {
                    runCatching { atmsContinueWindowLayoutMethod?.invoke(atms) }
                }
            } else {
                runCatching { atmsContinueWindowLayoutMethod?.invoke(atms) }
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun pullTaskToDisplay0(
        xposed: XposedInterface,
        atms: Any,
        taskId: Int,
        fromDisplayId: Int,
        reason: String,
        onTaskReturned: ((Int, String) -> Unit)?
    ) {
        val token = Binder.clearCallingIdentity()
        try {
            TaskRelaunchGuardHooks.markTaskMigrating(taskId)
            moveRootTaskToDisplayMethod?.invoke(atms, taskId, Display.DEFAULT_DISPLAY)
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[TaskReturn] Returned task #$taskId from D#$fromDisplayId -> D#0 (reason=$reason)")
            onTaskReturned?.invoke(taskId, reason)
        } catch (t: Throwable) {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[TaskReturn] Failed returning task #$taskId from D#$fromDisplayId: ${t.message}")
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }
}
