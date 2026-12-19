package com.virtualstage.hook

import android.os.Binder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.virtualstage.model.StageConstants
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * Prevents destructive Activity relaunches (e.g. Unity/Unreal games restarting due to
 * CONFIG_COLOR_MODE HDR/wide-gamut mismatch or OEM display flags) while a task is
 * migrating to/from or running inside a VirtualStage VirtualDisplay.
 */
internal object TaskRelaunchGuardHooks {

    private const val MIGRATION_GRACE_MS = 3000L
    private const val STAGE_TRANSITION_POLL_MS = 20L
    private const val STAGE_TRANSITION_MAX_WAIT_MS = 1000L

    private val migratingTaskDeadlines = ConcurrentHashMap<Int, Long>()
    private val inPhantomReparent = ThreadLocal.withInitial { false }

    @Volatile private var getAllRootTaskInfosMethod: Method? = null
    @Volatile private var arGetDisplayIdMethod: Method? = null
    @Volatile private var arGetTaskMethod: Method? = null
    @Volatile private var arPackageField: Field? = null
    @Volatile private var arDisplayContentField: Field? = null
    @Volatile private var dcDisplayInfoField: Field? = null
    @Volatile private var displayInfoNameField: Field? = null
    @Volatile private var taskIdField: Field? = null
    @Volatile private var policyActivityRecordField: Field? = null

    fun markTaskMigrating(taskId: Int) {
        if (taskId > 0) {
            migratingTaskDeadlines[taskId] = SystemClock.uptimeMillis() + MIGRATION_GRACE_MS
        }
    }

    internal inline fun <T> runInPhantomReparent(taskId: Int, block: () -> T): T {
        markTaskMigrating(taskId)
        val prev = inPhantomReparent.get() == true
        inPhantomReparent.set(true)
        return try {
            block()
        } finally {
            inPhantomReparent.set(prev)
        }
    }

    fun install(
        xposed: XposedInterface,
        cl: ClassLoader,
        hasPhantomDisplays: () -> Boolean,
        isPhantomDisplay: (Int) -> Boolean,
        probePhantomDisplay: (Int) -> Boolean,
        lookupCachedTaskDisplay: (Int) -> Int,
        isShellTransitionActive: () -> Boolean = { false },
        onTaskReturningToDisplay0: (Int) -> Unit = {},
        isAutoStagePending: (Int) -> Boolean = { false },
        onTaskStaged: (Int, Int, String?) -> Unit = { _, _, _ -> }
    ): Int {
        var count = 0
        var arHooked = 0
        var appCompatHooked = 0
        var deoptCount = 0

        val atmsClass = runCatching {
            Class.forName("com.android.server.wm.ActivityTaskManagerService", false, cl)
        }.getOrNull()
        if (atmsClass != null) {
            getAllRootTaskInfosMethod = runCatching {
                atmsClass.getMethod("getAllRootTaskInfos")
            }.getOrNull()

            for (methodName in arrayOf("moveRootTaskToDisplay", "moveRootTaskToDisplayToBottom")) {
                atmsClass.declaredMethods.firstOrNull { m ->
                    m.name == methodName &&
                        m.parameterTypes.size == 2 &&
                        m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                        m.parameterTypes[1] == Int::class.javaPrimitiveType
                }?.let { m ->
                    if (hookMethodSafe(xposed, m) { chain ->
                            val args = chain.args
                            val taskId = (args.getOrNull(0) as? Number)?.toInt() ?: -1
                            val targetDisplayId = (args.getOrNull(1) as? Number)?.toInt() ?: -1
                            val cachedDisplay = lookupCachedTaskDisplay(taskId)
                            val isPrivilegedCaller = Binder.getCallingUid().let { it == 0 || it == Process.SYSTEM_UID }

                            val isBackgroundReturnRequest = taskId > 0 && isPrivilegedCaller && (
                                targetDisplayId == StageConstants.DISPLAY_ID_RETURN_D0_BOTTOM ||
                                    (methodName == "moveRootTaskToDisplayToBottom" && targetDisplayId == 0)
                                )
                            if (isBackgroundReturnRequest && (
                                isPhantomDisplay(cachedDisplay) ||
                                    (hasPhantomDisplays() && isTaskOnPhantomDisplay(chain.thisObject, taskId, probePhantomDisplay))
                                )
                            ) {
                                onTaskReturningToDisplay0(taskId)
                                markTaskMigrating(taskId)
                                if (TaskReturnHooks.silentReturnToDisplay0Background(
                                        xposed = xposed,
                                        atms = chain.thisObject,
                                        taskId = taskId,
                                        fromDisplayId = cachedDisplay,
                                        isPhantomDisplay = isPhantomDisplay
                                    )
                                ) {
                                    return@hookMethodSafe null
                                }
                                if (methodName == "moveRootTaskToDisplayToBottom") {
                                    return@hookMethodSafe runInPhantomReparent(taskId) { chain.proceed() }
                                }
                                return@hookMethodSafe chain.proceed()
                            }

                            if (taskId > 0 && targetDisplayId > 0 && probePhantomDisplay(targetDisplayId)) {
                                if (Looper.myLooper() != Looper.getMainLooper()) {
                                    waitForActiveTransitionBeforeStaging(
                                        xposed = xposed,
                                        taskId = taskId,
                                        targetDisplayId = targetDisplayId,
                                        isShellTransitionActive = isShellTransitionActive
                                    )
                                }
                                markTaskMigrating(taskId)
                                if (isPrivilegedCaller && methodName == "moveRootTaskToDisplay") {
                                    val stageRes = TaskReturnHooks.silentStageToPhantomDisplay(
                                        xposed = xposed,
                                        atms = chain.thisObject,
                                        taskId = taskId,
                                        targetDisplayId = targetDisplayId,
                                        isShellTransitionActive = isShellTransitionActive,
                                        abortIfVisibleOnDisplay0 = isAutoStagePending(taskId)
                                    )
                                    when (stageRes.outcome) {
                                        TaskReturnHooks.SilentStageOutcome.MOVED -> {
                                            onTaskStaged(taskId, targetDisplayId, stageRes.packageName)
                                            return@hookMethodSafe null
                                        }
                                        TaskReturnHooks.SilentStageOutcome.ABORTED -> {
                                            return@hookMethodSafe null
                                        }
                                        TaskReturnHooks.SilentStageOutcome.FAILED -> Unit
                                    }
                                }
                                val res = runInPhantomReparent(taskId) { chain.proceed() }
                                onTaskStaged(taskId, targetDisplayId, null)
                                return@hookMethodSafe res
                            }

                            if (methodName == "moveRootTaskToDisplay" && targetDisplayId == 0 && taskId > 0 && (
                                isPhantomDisplay(cachedDisplay) ||
                                    (hasPhantomDisplays() && isTaskOnPhantomDisplay(chain.thisObject, taskId, probePhantomDisplay))
                                )
                            ) {
                                onTaskReturningToDisplay0(taskId)
                                return@hookMethodSafe runInPhantomReparent(taskId) { chain.proceed() }
                            }

                            chain.proceed()
                        }) {
                        count++
                    }
                }
            }
        }

        val arClass = runCatching {
            Class.forName("com.android.server.wm.ActivityRecord", false, cl)
        }.getOrNull()
        if (arClass != null) {
            arGetDisplayIdMethod = findNoArgMethod(arClass, "getDisplayId")
            arGetTaskMethod = findNoArgMethod(arClass, "getTask")
            arPackageField = findField(arClass, "packageName")
            arDisplayContentField = findField(arClass, "mDisplayContent")
            runCatching {
                val dcClass = Class.forName("com.android.server.wm.DisplayContent", false, cl)
                dcDisplayInfoField = findField(dcClass, "mDisplayInfo")
            }
            runCatching {
                val diClass = Class.forName("android.view.DisplayInfo", false, cl)
                displayInfoNameField = findField(diClass, "name")
            }
            runCatching {
                val taskClass = Class.forName("com.android.server.wm.Task", false, cl)
                taskIdField = findField(taskClass, "mTaskId")
            }

            if (arGetDisplayIdMethod == null || arGetTaskMethod == null || taskIdField == null) {
                xposed.log(
                    Log.WARN,
                    StageConstants.HOOK_TAG,
                    "[RelaunchGuard] Missing reflection targets: getDisplayId=${arGetDisplayIdMethod != null}, getTask=${arGetTaskMethod != null}, mTaskId=${taskIdField != null}"
                )
            }

            // Deoptimize callers so ART does not inline private shouldRelaunchLocked.
            for (m in arClass.declaredMethods) {
                if (m.name == "ensureActivityConfiguration" || m.name == "updateReportedConfigurationAndSend") {
                    if (runCatching {
                            m.isAccessible = true
                            xposed.deoptimize(m)
                            true
                        }.getOrDefault(false)
                    ) {
                        deoptCount++
                    }
                }
            }

            arClass.declaredMethods.firstOrNull { m ->
                m.name == "shouldRelaunchLocked" &&
                    m.parameterTypes.isNotEmpty() &&
                    m.parameterTypes[0] == Int::class.javaPrimitiveType
            }?.let { m ->
                if (hookMethodSafe(xposed, m) { chain ->
                        val ar = chain.thisObject ?: return@hookMethodSafe chain.proceed()
                        handleShouldRelaunchLocked(xposed, chain, ar, hasPhantomDisplays, isPhantomDisplay)
                    }) {
                    count++
                    arHooked++
                }
            }
        }

        // Android 17+ moved shouldRelaunchLocked into AppCompatRecreateOnConfigChangePolicy.
        val policyClass = runCatching {
            Class.forName("com.android.server.wm.AppCompatRecreateOnConfigChangePolicy", false, cl)
        }.getOrNull()
        if (policyClass != null) {
            policyActivityRecordField = findField(policyClass, "mActivityRecord")
            policyClass.declaredMethods.firstOrNull { m ->
                m.name == "shouldRelaunchLocked" &&
                    m.parameterTypes.isNotEmpty() &&
                    m.parameterTypes[0] == Int::class.javaPrimitiveType
            }?.let { m ->
                if (hookMethodSafe(xposed, m) { chain ->
                        val policy = chain.thisObject ?: return@hookMethodSafe chain.proceed()
                        val ar = runCatching { policyActivityRecordField?.get(policy) }.getOrNull()
                            ?: return@hookMethodSafe chain.proceed()
                        handleShouldRelaunchLocked(xposed, chain, ar, hasPhantomDisplays, isPhantomDisplay)
                    }) {
                    count++
                    appCompatHooked++
                }
            }
        }

        val reflectionOk = arGetDisplayIdMethod != null && arGetTaskMethod != null && taskIdField != null
        xposed.log(
            Log.INFO,
            StageConstants.HOOK_TAG,
            "[RelaunchGuard] Hooked $count methods (arShouldRelaunch=$arHooked, appCompatShouldRelaunch=$appCompatHooked, deopt=$deoptCount, reflectionOk=$reflectionOk)"
        )
        return count
    }

    private fun waitForActiveTransitionBeforeStaging(
        xposed: XposedInterface,
        taskId: Int,
        targetDisplayId: Int,
        isShellTransitionActive: () -> Boolean
    ) {
        if (!isShellTransitionActive()) return
        val start = SystemClock.uptimeMillis()
        while (isShellTransitionActive() && SystemClock.uptimeMillis() - start < STAGE_TRANSITION_MAX_WAIT_MS) {
            try {
                Thread.sleep(STAGE_TRANSITION_POLL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
        val waitedMs = SystemClock.uptimeMillis() - start
        if (waitedMs > 0) {
            xposed.log(
                Log.INFO,
                StageConstants.HOOK_TAG,
                "[RelaunchGuard] Waited ${waitedMs}ms for active transition before staging task #$taskId -> D#$targetDisplayId"
            )
        }
    }

    private fun handleShouldRelaunchLocked(
        xposed: XposedInterface,
        chain: XposedInterface.Chain,
        ar: Any,
        hasPhantomDisplays: () -> Boolean,
        isPhantomDisplay: (Int) -> Boolean
    ): Any? {
        val inReparent = inPhantomReparent.get() == true
        val displayId = readActivityDisplayId(ar)
        if (!inReparent && !hasPhantomDisplays() && migratingTaskDeadlines.isEmpty() && displayId <= 0) {
            return chain.proceed()
        }
        val taskId = readActivityTaskId(ar)
        val isPhantomOrMigrating = inReparent ||
            isPhantomDisplay(displayId) ||
            isTaskMigrating(taskId) ||
            (displayId > 0 && isActivityOnPhantomDisplayInMemory(ar))
        val changes = (chain.args.getOrNull(0) as? Number)?.toInt() ?: 0
        if (RelaunchGuardPolicy.shouldSuppressRelaunch(changes, isPhantomOrMigrating)) {
            val pkg = readActivityPackage(ar)
            xposed.log(
                Log.INFO,
                StageConstants.HOOK_TAG,
                "[RelaunchGuard] Suppressed relaunch for $pkg (task=#$taskId, D#$displayId, changes=0x${Integer.toHexString(changes)}, inReparent=$inReparent)"
            )
            return false
        }
        return chain.proceed()
    }

    private fun isActivityOnPhantomDisplayInMemory(ar: Any): Boolean {
        return runCatching {
            val dc = arDisplayContentField?.get(ar) ?: return false
            val info = dcDisplayInfoField?.get(dc) ?: return false
            val name = displayInfoNameField?.get(info) as? String
            name?.startsWith("VirtualStage-") == true
        }.getOrDefault(false)
    }

    private fun findNoArgMethod(startClass: Class<*>, name: String): Method? {
        var c: Class<*>? = startClass
        while (c != null) {
            val m = runCatching {
                c.getDeclaredMethod(name).apply { isAccessible = true }
            }.getOrNull()
            if (m != null) return m
            c = c.superclass
        }
        return null
    }

    private fun findField(startClass: Class<*>, name: String): Field? {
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
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[RelaunchGuard] Failed to hook ${method.declaringClass.simpleName}.${method.name}: ${t.message}")
            false
        }
    }

    private fun isTaskMigrating(taskId: Int): Boolean {
        if (taskId <= 0) return false
        val deadline = migratingTaskDeadlines[taskId] ?: return false
        if (SystemClock.uptimeMillis() <= deadline) {
            return true
        }
        migratingTaskDeadlines.remove(taskId, deadline)
        return false
    }

    private fun isTaskOnPhantomDisplay(atms: Any?, taskId: Int, isPhantomDisplay: (Int) -> Boolean): Boolean {
        if (atms == null || taskId <= 0) return false
        return runCatching {
            val all = getAllRootTaskInfosMethod?.invoke(atms) as? List<*> ?: return false
            for (obj in all) {
                if (obj == null) continue
                val tId = obj.javaClass.getField("taskId").getInt(obj)
                if (tId == taskId) {
                    val dId = obj.javaClass.getField("displayId").getInt(obj)
                    return isPhantomDisplay(dId)
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun readActivityDisplayId(ar: Any): Int {
        return runCatching {
            (arGetDisplayIdMethod?.invoke(ar) as? Number)?.toInt() ?: -1
        }.getOrDefault(-1)
    }

    private fun readActivityTaskId(ar: Any): Int {
        return runCatching {
            val task = arGetTaskMethod?.invoke(ar) ?: return -1
            taskIdField?.getInt(task) ?: -1
        }.getOrDefault(-1)
    }

    private fun readActivityPackage(ar: Any): String {
        return runCatching {
            arPackageField?.get(ar) as? String ?: ""
        }.getOrDefault("")
    }
}
