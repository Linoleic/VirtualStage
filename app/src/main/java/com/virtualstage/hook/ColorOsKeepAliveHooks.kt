package com.virtualstage.hook

import android.util.Log
import com.virtualstage.model.StageConstants
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method

/**
 * ColorOS / OxygenOS / Realme UI specific keep-alive hooks inside system_server.
 *
 * On non-Oplus devices (HyperOS, Pixel), these classes are absent and cleanly skipped (returns 0).
 * On ColorOS (Android 15/16), they exempt staged or blackout-protected apps from Oplus HANS
 * process freezing, strict-mode background blocking, and network firewall restrictions.
 */
internal object ColorOsKeepAliveHooks {

    @Volatile private var hansPkgGetUidMethod: Method? = null
    @Volatile private var hansPkgGetNameMethod: Method? = null

    fun install(
        xposed: XposedInterface,
        cl: ClassLoader,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Int {
        val hansPkgClass = runCatching {
            Class.forName("com.android.server.hans.OplusHansPackage", false, cl)
        }.getOrNull() ?: return 0

        hansPkgGetUidMethod = runCatching {
            hansPkgClass.getMethod("getUid").apply { isAccessible = true }
        }.getOrNull()
        hansPkgGetNameMethod = runCatching {
            hansPkgClass.getMethod("getPkgName").apply { isAccessible = true }
        }.getOrNull()

        var count = 0
        count += hookHansCGroup(xposed, cl, hansPkgClass, isUidExempt, isPackageExempt)
        count += hookHansImportance(xposed, cl, hansPkgClass, isUidExempt, isPackageExempt)
        count += hookOplusHansManager(xposed, cl, hansPkgClass, isUidExempt, isPackageExempt)
        count += hookHansRestriction(xposed, cl, isUidExempt, isPackageExempt)
        if (count > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[ColorOS] Installed HANS keep-alive hooks ($count methods)")
        }
        return count
    }

    internal fun isHansPackageExempt(
        hansPkg: Any?,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Boolean {
        if (hansPkg == null) return false
        val uid = readHansUid(hansPkg)
        if (uid > 0 && isUidExempt(uid)) return true
        val pkg = readHansPkgName(hansPkg)
        if (!pkg.isNullOrEmpty() && isPackageExempt(pkg)) return true
        return false
    }

    private fun readHansUid(hansPkg: Any): Int {
        return runCatching {
            val cached = hansPkgGetUidMethod
            val m = if (cached != null && cached.declaringClass.isInstance(hansPkg)) {
                cached
            } else {
                hansPkg.javaClass.getMethod("getUid").apply { isAccessible = true }
            }
            (m.invoke(hansPkg) as? Number)?.toInt() ?: -1
        }.getOrDefault(-1)
    }

    private fun readHansPkgName(hansPkg: Any): String? {
        return runCatching {
            val cached = hansPkgGetNameMethod
            val m = if (cached != null && cached.declaringClass.isInstance(hansPkg)) {
                cached
            } else {
                hansPkg.javaClass.getMethod("getPkgName").apply { isAccessible = true }
            }
            m.invoke(hansPkg) as? String
        }.getOrNull()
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
            xposed.log(
                Log.WARN,
                StageConstants.HOOK_TAG,
                "[ColorOS] Failed to hook ${method.declaringClass.simpleName}.${method.name}: ${t.message}"
            )
            false
        }
    }

    private fun hookHansCGroup(
        xposed: XposedInterface,
        cl: ClassLoader,
        hansPkgClass: Class<*>,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Int {
        val cgroupClass = runCatching {
            Class.forName("com.android.server.hans.freeze.HansCGroup", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        cgroupClass.declaredMethods.filter { m ->
            m.name == "hansFreezeLocked" &&
                m.parameterTypes.isNotEmpty() &&
                m.parameterTypes[0] == hansPkgClass
        }.forEach { m ->
            val ret = HookExemptionPolicy.defaultExemptReturnValue(m.returnType)
            if (ret.supported) {
                if (hookMethodSafe(xposed, m) { chain ->
                        if (isHansPackageExempt(chain.args.firstOrNull(), isUidExempt, isPackageExempt)) {
                            return@hookMethodSafe ret.value
                        }
                        chain.proceed()
                    }
                ) {
                    hooked++
                }
            }
        }
        return hooked
    }

    private fun hookHansImportance(
        xposed: XposedInterface,
        cl: ClassLoader,
        hansPkgClass: Class<*>,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Int {
        val importanceClass = runCatching {
            Class.forName("com.android.server.hans.OplusHansImportance", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        importanceClass.declaredMethods.filter { m ->
            m.name == "isImportantPkg" &&
                m.parameterTypes.isNotEmpty() &&
                m.parameterTypes[0] == hansPkgClass &&
                m.returnType == Boolean::class.javaPrimitiveType
        }.forEach { m ->
            if (hookMethodSafe(xposed, m) { chain ->
                    if (isHansPackageExempt(chain.args.firstOrNull(), isUidExempt, isPackageExempt)) {
                        return@hookMethodSafe true
                    }
                    chain.proceed()
                }
            ) {
                hooked++
            }
        }
        return hooked
    }

    private fun hookOplusHansManager(
        xposed: XposedInterface,
        cl: ClassLoader,
        hansPkgClass: Class<*>,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Int {
        val managerClass = runCatching {
            Class.forName("com.android.server.am.OplusHansManager", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        for (name in listOf("isHansCoreApp", "isLcdOnNonRestrictPkg")) {
            managerClass.declaredMethods.firstOrNull { m ->
                m.name == name &&
                    m.parameterTypes.size == 2 &&
                    m.parameterTypes[0] == Int::class.javaPrimitiveType &&
                    m.parameterTypes[1] == String::class.java &&
                    m.returnType == Boolean::class.javaPrimitiveType
            }?.let { m ->
                if (hookMethodSafe(xposed, m) { chain ->
                        val uid = (chain.args.getOrNull(0) as? Number)?.toInt() ?: -1
                        val pkg = chain.args.getOrNull(1) as? String
                        if ((uid > 0 && isUidExempt(uid)) || (!pkg.isNullOrEmpty() && isPackageExempt(pkg))) {
                            return@hookMethodSafe true
                        }
                        chain.proceed()
                    }
                ) {
                    hooked++
                }
            }
        }

        managerClass.declaredMethods.firstOrNull { m ->
            m.name == "nwPowerSetFirewall" &&
                m.parameterTypes.size == 4 &&
                m.parameterTypes[0] == hansPkgClass &&
                m.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                m.returnType == Void.TYPE
        }?.let { m ->
            if (hookMethodSafe(xposed, m) { chain ->
                    val allow = (chain.args.getOrNull(1) as? Boolean) == true
                    if (!allow && isHansPackageExempt(chain.args.firstOrNull(), isUidExempt, isPackageExempt)) {
                        return@hookMethodSafe null
                    }
                    chain.proceed()
                }
            ) {
                hooked++
            }
        }

        managerClass.declaredMethods.firstOrNull { m ->
            m.name == "restrictRStateNonKeyProcsNet" &&
                m.parameterTypes.size == 3 &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType &&
                m.parameterTypes[2] == String::class.java &&
                m.returnType == Boolean::class.javaPrimitiveType
        }?.let { m ->
            if (hookMethodSafe(xposed, m) { chain ->
                    val uid = (chain.args.getOrNull(1) as? Number)?.toInt() ?: -1
                    val pkg = chain.args.getOrNull(2) as? String
                    if ((uid > 0 && isUidExempt(uid)) || (!pkg.isNullOrEmpty() && isPackageExempt(pkg))) {
                        return@hookMethodSafe false
                    }
                    chain.proceed()
                }
            ) {
                hooked++
            }
        }
        return hooked
    }

    private fun hookHansRestriction(
        xposed: XposedInterface,
        cl: ClassLoader,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Int {
        val restrictionClass = runCatching {
            Class.forName("com.android.server.hans.OplusHansRestriction", false, cl)
        }.getOrNull() ?: return 0

        var hooked = 0
        restrictionClass.declaredMethods.firstOrNull { m ->
            m.name == "isBlockedForStrictMode" &&
                m.parameterTypes.size >= 5 &&
                m.parameterTypes[4] == String::class.java &&
                m.returnType == Boolean::class.javaPrimitiveType
        }?.let { m ->
            if (hookMethodSafe(xposed, m) { chain ->
                    val uid = (chain.args.getOrNull(3) as? Number)?.toInt() ?: -1
                    val pkg = chain.args.getOrNull(4) as? String
                    if ((uid > 0 && isUidExempt(uid)) || (!pkg.isNullOrEmpty() && isPackageExempt(pkg))) {
                        return@hookMethodSafe false
                    }
                    chain.proceed()
                }
            ) {
                hooked++
            }
        }
        return hooked
    }
}
