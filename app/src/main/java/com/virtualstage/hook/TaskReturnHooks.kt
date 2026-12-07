package com.virtualstage.hook

import android.app.ActivityOptions
import android.os.Binder
import android.os.Bundle
import android.util.Log
import android.view.Display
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

    private const val KEY_LAUNCH_DISPLAY_ID = "android.activity.launchDisplayId"

    @Volatile private var moveRootTaskToDisplayMethod: Method? = null
    @Volatile private var getAllRootTaskInfosMethod: Method? = null
    @Volatile private var taskIdField: Field? = null
    @Volatile private var starterServiceField: Field? = null
    @Volatile private var starterSourceField: Field? = null
    @Volatile private var starterOptionsField: Field? = null
    @Volatile private var starterRootWcField: Field? = null
    @Volatile private var starterPreferredTdaField: Field? = null
    @Volatile private var starterLaunchParamsField: Field? = null
    @Volatile private var starterTargetRootTaskField: Field? = null
    @Volatile private var getDefaultTdaMethod: Method? = null
    @Volatile private var launchParamsPreferredTdaField: Field? = null
    private val getDisplayIdMethodCache = ConcurrentHashMap<Class<*>, Optional<Method>>()

    fun install(
        xposed: XposedInterface,
        cl: ClassLoader,
        hasPhantomDisplays: () -> Boolean,
        isPhantomDisplay: (Int) -> Boolean,
        lookupCachedTaskDisplay: (Int) -> Int,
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
                        // Prefer single-transition native reparent via launchDisplayId=0 so Recents
                        // waits for Display #0 first frame instead of double-transition black flash.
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
            starterServiceField = runCatching { starterClass.getDeclaredField("mService").apply { isAccessible = true } }.getOrNull()
            starterSourceField = runCatching { starterClass.getDeclaredField("mSourceRecord").apply { isAccessible = true } }.getOrNull()
            starterOptionsField = runCatching { starterClass.getDeclaredField("mOptions").apply { isAccessible = true } }.getOrNull()
            starterRootWcField = runCatching { starterClass.getDeclaredField("mRootWindowContainer").apply { isAccessible = true } }.getOrNull()
            starterPreferredTdaField = runCatching { starterClass.getDeclaredField("mPreferredTaskDisplayArea").apply { isAccessible = true } }.getOrNull()
            starterLaunchParamsField = runCatching { starterClass.getDeclaredField("mLaunchParams").apply { isAccessible = true } }.getOrNull()
            starterTargetRootTaskField = runCatching { starterClass.getDeclaredField("mTargetRootTask").apply { isAccessible = true } }.getOrNull()

            runCatching {
                val rwcClass = Class.forName("com.android.server.wm.RootWindowContainer", false, cl)
                getDefaultTdaMethod = rwcClass.getDeclaredMethod("getDefaultTaskDisplayArea").apply { isAccessible = true }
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
                            if (!isPhantomDisplay(sourceDisplay) && !isPhantomDisplay(requestedDisplay)) {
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
                            if (!isPhantomDisplay(sourceDisplay) && !isPhantomDisplay(requestedDisplay)) {
                                val taskId = runCatching { taskIdField?.getInt(targetTask) ?: -1 }.getOrDefault(-1)
                                val atms = runCatching { starterServiceField?.get(chain.thisObject) }.getOrNull()
                                if (taskId > 0 && atms != null) {
                                    pullTaskToDisplay0(xposed, atms, taskId, taskDisplay, "launcher_reuse", onTaskReturned)
                                    redirectStarterToDefaultDisplay(chain.thisObject, isPhantomDisplay)
                                    val postMoveDisplay = readDisplayId(targetTask)
                                    if (postMoveDisplay != Display.DEFAULT_DISPLAY) {
                                        xposed.log(
                                            Log.WARN,
                                            StageConstants.HOOK_TAG,
                                            "[TaskReturn] Task #$taskId still on D#$postMoveDisplay after pullTaskToDisplay0"
                                        )
                                    }
                                    if (requestedDisplay > 0) {
                                        runCatching { options?.setLaunchDisplayId(Display.DEFAULT_DISPLAY) }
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

    private fun pullTaskToDisplay0(
        xposed: XposedInterface,
        atms: Any,
        taskId: Int,
        fromDisplayId: Int,
        reason: String,
        onTaskReturned: (Int, String) -> Unit
    ) {
        val token = Binder.clearCallingIdentity()
        try {
            TaskRelaunchGuardHooks.markTaskMigrating(taskId)
            moveRootTaskToDisplayMethod?.invoke(atms, taskId, Display.DEFAULT_DISPLAY)
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[TaskReturn] Returned task #$taskId from D#$fromDisplayId -> D#0 (reason=$reason)")
            onTaskReturned(taskId, reason)
        } catch (t: Throwable) {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[TaskReturn] Failed returning task #$taskId from D#$fromDisplayId: ${t.message}")
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }
}
