package com.phantomstage.hook

import android.util.Log
import com.phantomstage.model.StageConstants
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method

/**
 * HyperOS / MIUI specific keep-alive hooks inside system_server.
 *
 * On AOSP devices (e.g. Pixel), these OEM classes are absent and cleanly skipped (returns 0).
 * On HyperOS 3 / MIUI, they prevent Millet freezer (Greeze), SmartPower v2 freezer,
 * power resource release, and background ProcessKiller from suspending or killing
 * tasks staged on VirtualDisplays or whitelisted during physical display blackout.
 */
internal object HyperOsKeepAliveHooks {

    fun install(
        xposed: XposedInterface,
        cl: ClassLoader,
        isUidExempt: (Int) -> Boolean,
        isProcessExempt: (Any) -> Boolean
    ): Int {
        var count = 0
        count += hookGreezeManager(xposed, cl, isUidExempt)
        count += hookPowerFrozenManager(xposed, cl, isUidExempt)
        count += hookAppPowerResourceManager(xposed, cl, isUidExempt)
        count += hookProcessKiller(xposed, cl, isProcessExempt)
        return count
    }

    private fun resolveExemptReturn(xposed: XposedInterface, method: Method): HookExemptionPolicy.ExemptReturnResult? {
        val result = HookExemptionPolicy.defaultExemptReturnValue(method.returnType)
        if (!result.supported) {
            xposed.log(
                Log.WARN,
                StageConstants.HOOK_TAG,
                "Skipped ${method.declaringClass.simpleName}.${method.name}: unsupported return type ${method.returnType.name}"
            )
            return null
        }
        return result
    }

    private fun hookUidGuard(
        xposed: XposedInterface,
        method: Method,
        isUidExempt: (Int) -> Boolean
    ): Boolean {
        val exemptRet = resolveExemptReturn(xposed, method) ?: return false
        return try {
            method.isAccessible = true
            xposed.deoptimize(method)
            xposed.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                val uid = (chain.args.firstOrNull() as? Number)?.toInt() ?: -1
                if (isUidExempt(uid)) {
                    return@intercept exemptRet.value
                }
                chain.proceed()
            }
            true
        } catch (t: Throwable) {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "Failed to hook ${method.declaringClass.simpleName}.${method.name}: ${t.message}")
            false
        }
    }

    private fun hookGreezeManager(
        xposed: XposedInterface,
        cl: ClassLoader,
        isUidExempt: (Int) -> Boolean
    ): Int {
        val greezeClass = runCatching {
            Class.forName("com.miui.server.greeze.GreezeManagerService", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        greezeClass.declaredMethods.firstOrNull {
            it.name == "freezeUid" && it.parameterTypes.isNotEmpty() && it.parameterTypes[0] == Int::class.javaPrimitiveType
        }?.let { m ->
            if (hookUidGuard(xposed, m, isUidExempt)) hooked++
        }

        greezeClass.declaredMethods.firstOrNull {
            it.name == "freezeUids" && it.parameterTypes.isNotEmpty() && it.parameterTypes[0] == IntArray::class.java
        }?.let { m ->
            val exemptRet = resolveExemptReturn(xposed, m)
            if (exemptRet != null) {
                val ok = runCatching {
                    m.isAccessible = true
                    xposed.deoptimize(m)
                    xposed.hook(m)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                        val rawUids = chain.args.firstOrNull() as? IntArray
                        if (rawUids != null && rawUids.isNotEmpty()) {
                            var hasExempt = false
                            for (u in rawUids) {
                                if (isUidExempt(u)) {
                                    hasExempt = true
                                    break
                                }
                            }
                            if (hasExempt) {
                                val filtered = rawUids.filterNot(isUidExempt).toIntArray()
                                if (filtered.isEmpty()) {
                                    return@intercept exemptRet.value
                                }
                                val args = chain.args
                                val newArgs = Array<Any?>(args.size) { idx ->
                                    if (idx == 0) filtered else args[idx]
                                }
                                return@intercept chain.proceed(newArgs)
                            }
                        }
                        chain.proceed()
                    }
                    true
                }.getOrElse { t ->
                    xposed.log(Log.WARN, StageConstants.HOOK_TAG, "GreezeManagerService.freezeUids hook failed: ${t.message}")
                    false
                }
                if (ok) hooked++
            }
        }

        greezeClass.declaredMethods.firstOrNull {
            it.name == "freezeProcess" && it.parameterTypes.isNotEmpty()
        }?.let { m ->
            val exemptRet = resolveExemptReturn(xposed, m)
            if (exemptRet != null) {
                val ok = runCatching {
                    m.isAccessible = true
                    xposed.deoptimize(m)
                    xposed.hook(m)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                        val proc = chain.args.firstOrNull()
                        if (proc != null) {
                            val uid = runCatching { proc.javaClass.getField("uid").getInt(proc) }.getOrDefault(-1)
                            if (isUidExempt(uid)) {
                                return@intercept exemptRet.value
                            }
                        }
                        chain.proceed()
                    }
                    true
                }.getOrElse { t ->
                    xposed.log(Log.WARN, StageConstants.HOOK_TAG, "GreezeManagerService.freezeProcess hook failed: ${t.message}")
                    false
                }
                if (ok) hooked++
            }
        }

        if (hooked > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[HyperOS] Hooked GreezeManagerService ($hooked methods)")
        }
        return hooked
    }

    private fun hookPowerFrozenManager(
        xposed: XposedInterface,
        cl: ClassLoader,
        isUidExempt: (Int) -> Boolean
    ): Int {
        val pfClass = runCatching {
            Class.forName("com.miui.server.smartpower.PowerFrozenManager", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        pfClass.declaredMethods.filter {
            it.name == "frozenProcess" && it.parameterTypes.isNotEmpty() && it.parameterTypes[0] == Int::class.javaPrimitiveType
        }.forEach { m ->
            if (hookUidGuard(xposed, m, isUidExempt)) hooked++
        }

        pfClass.declaredMethods.filter {
            it.name == "addFrozenPid" && it.parameterTypes.isNotEmpty() && it.parameterTypes[0] == Int::class.javaPrimitiveType
        }.forEach { m ->
            if (hookUidGuard(xposed, m, isUidExempt)) hooked++
        }

        if (hooked > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[HyperOS] Hooked PowerFrozenManager ($hooked methods)")
        }
        return hooked
    }

    private fun hookAppPowerResourceManager(
        xposed: XposedInterface,
        cl: ClassLoader,
        isUidExempt: (Int) -> Boolean
    ): Int {
        val aprClass = runCatching {
            Class.forName("com.miui.server.smartpower.AppPowerResourceManager", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        aprClass.declaredMethods.filter {
            (it.name == "releaseAppAllPowerResources" || it.name == "releaseAppPowerResources") &&
                it.parameterTypes.isNotEmpty() &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType
        }.forEach { m ->
            if (hookUidGuard(xposed, m, isUidExempt)) hooked++
        }

        if (hooked > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[HyperOS] Hooked AppPowerResourceManager ($hooked methods)")
        }
        return hooked
    }

    private fun hookProcessKiller(
        xposed: XposedInterface,
        cl: ClassLoader,
        isProcessExempt: (Any) -> Boolean
    ): Int {
        val pkClass = runCatching {
            Class.forName("com.android.server.am.ProcessKiller", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        pkClass.declaredMethods.firstOrNull {
            it.name == "killBackgroundApplication" && it.parameterTypes.size == 2
        }?.let { m ->
            val exemptRet = resolveExemptReturn(xposed, m)
            if (exemptRet != null) {
                val ok = runCatching {
                    m.isAccessible = true
                    xposed.deoptimize(m)
                    xposed.hook(m)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                        val proc = chain.args.firstOrNull()
                        if (proc != null && isProcessExempt(proc)) {
                            return@intercept exemptRet.value
                        }
                        chain.proceed()
                    }
                    true
                }.getOrElse { t ->
                    xposed.log(Log.WARN, StageConstants.HOOK_TAG, "ProcessKiller.killBackgroundApplication hook failed: ${t.message}")
                    false
                }
                if (ok) hooked++
            }
        }

        if (hooked > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[HyperOS] Hooked ProcessKiller ($hooked methods)")
        }
        return hooked
    }
}
