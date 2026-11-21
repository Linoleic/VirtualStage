package com.phantomstage.hook

import android.app.ActivityOptions
import android.os.Binder
import android.os.Bundle
import android.util.Log
import android.view.Display
import com.phantomstage.model.StageConstants
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method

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
                        pullTaskToDisplay0(xposed, chain.thisObject, taskId, taskDisplay, "recents", onTaskReturned)
                        val fixedOpts = normalizeLaunchDisplayOption(bOptions)
                        if (fixedOpts != null) {
                            return@hookMethodSafe chain.proceed(arrayOf<Any?>(args[0], fixedOpts))
                        }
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
            xposed.hook(method).intercept { chain -> block(chain) }
            true
        } catch (t: Throwable) {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[TaskReturn] Failed to hook ${method.declaringClass.simpleName}.${method.name}: ${t.message}")
            false
        }
    }

    private fun resolveTaskDisplayId(
        atms: Any?,
        taskId: Int,
        lookupCachedTaskDisplay: (Int) -> Int
    ): Int {
        if (taskId <= 0) return -1
        val cached = lookupCachedTaskDisplay(taskId)
        if (cached > 0) return cached
        if (atms == null) return -1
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

    private fun readDisplayId(obj: Any): Int {
        return runCatching {
            (obj.javaClass.getMethod("getDisplayId").invoke(obj) as? Number)?.toInt() ?: -1
        }.getOrDefault(-1)
    }

    private fun readLaunchDisplayId(options: ActivityOptions?): Int {
        if (options == null) return -1
        return runCatching {
            (ActivityOptions::class.java.getMethod("getLaunchDisplayId").invoke(options) as? Number)?.toInt() ?: -1
        }.getOrDefault(-1)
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
