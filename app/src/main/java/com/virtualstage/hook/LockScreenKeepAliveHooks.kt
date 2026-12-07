package com.virtualstage.hook

import android.util.Log
import com.virtualstage.model.StageConstants
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Hooks supporting Plan A (true lock-screen keep-alive):
 * 1. Normalizes Android 16 QPR DisplayGroupAllocator so OWN_DISPLAY_GROUP VirtualDisplays always
 *    receive a dedicated non-default DisplayGroup / PowerGroup instead of collapsing into Group 0.
 * 2. Prevents PowerManagerService from sleeping or dozing non-default PowerGroups owned by
 *    VirtualStage VirtualDisplays while Display 0 sleeps and locks behind Keyguard.
 * 3. Keeps DisplayContent awake and prevents KeyguardController from attaching a sleep token
 *    to staged VirtualDisplays.
 * 4. Exempts staged UIDs/packages from Doze (DeviceIdleController) and NetworkPolicyManager
 *    background network restrictions while Display 0 is locked.
 */
internal object LockScreenKeepAliveHooks {

    private const val WAKEFULNESS_ASLEEP = 0
    private const val WAKEFULNESS_AWAKE = 1
    private const val WAKEFULNESS_DREAMING = 2
    private const val WAKEFULNESS_DOZING = 3

    @Volatile private var powerGroupGetIdMethod: Method? = null
    @Volatile private var powerGroupGetWakefulnessMethod: Method? = null
    @Volatile private var pmsPowerGroupsField: Field? = null
    @Volatile private var displayContentIdField: Field? = null

    internal fun computeGlobalWakefulnessIgnoringPhantom(
        groupWakefulness: List<Pair<Int, Int>>,
        isPhantomGroup: (Int) -> Boolean
    ): Int? {
        if (groupWakefulness.none { (gid, _) -> gid > 0 && isPhantomGroup(gid) }) {
            return null
        }
        val nonPhantom = groupWakefulness.filterNot { (gid, _) -> gid > 0 && isPhantomGroup(gid) }
        if (nonPhantom.isEmpty()) {
            return null
        }
        var result = WAKEFULNESS_ASLEEP
        for ((_, w) in nonPhantom) {
            if (w == WAKEFULNESS_AWAKE) return WAKEFULNESS_AWAKE
            if (w == WAKEFULNESS_DREAMING) {
                if (result == WAKEFULNESS_ASLEEP || result == WAKEFULNESS_DOZING || result > WAKEFULNESS_DOZING) {
                    result = WAKEFULNESS_DREAMING
                }
            } else if (w == WAKEFULNESS_DOZING) {
                if (result == WAKEFULNESS_ASLEEP) result = WAKEFULNESS_DOZING
            } else if (w > WAKEFULNESS_DOZING) {
                if (result == WAKEFULNESS_ASLEEP) result = w
            }
        }
        return result
    }

    fun install(
        xposed: XposedInterface,
        cl: ClassLoader,
        isLockKeepAliveEnabled: () -> Boolean,
        isPhantomDisplay: (Int) -> Boolean,
        isPhantomGroup: (Int) -> Boolean,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Int {
        var count = 0
        count += hookLogicalDisplayMapper(xposed, cl)
        count += hookPowerManagerGroups(xposed, cl, isLockKeepAliveEnabled, isPhantomGroup)
        count += hookDisplayContentAndKeyguard(xposed, cl, isLockKeepAliveEnabled, isPhantomDisplay)
        count += hookDozeAndNetwork(xposed, cl, isLockKeepAliveEnabled, isUidExempt, isPackageExempt)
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
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[LockStage] Failed to hook ${method.declaringClass.simpleName}.${method.name}: ${t.message}")
            false
        }
    }

    private fun hookLogicalDisplayMapper(xposed: XposedInterface, cl: ClassLoader): Int {
        val mapperClass = runCatching {
            Class.forName("com.android.server.display.LogicalDisplayMapper", false, cl)
        }.getOrNull() ?: return 0

        // Only present with 6 args on Android 16 QPR where DisplayGroupAllocator returns 0 for "".
        val method = mapperClass.declaredMethods.firstOrNull { m ->
            m.name == "assignDisplayGroupIdLocked" &&
                m.parameterTypes.size == 6 &&
                m.parameterTypes[0] == Boolean::class.javaPrimitiveType &&
                m.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                m.parameterTypes[2] == String::class.java &&
                m.parameterTypes[5] == Int::class.javaPrimitiveType
        } ?: return 0

        val ok = hookMethodSafe(xposed, method) { chain ->
            val args = chain.args
            val isOwnDisplayGroup = (args.getOrNull(1) as? Boolean) == true
            val groupName = args.getOrNull(2) as? String
            val currentGroupId = (args.getOrNull(5) as? Number)?.toInt() ?: -1
            if (isOwnDisplayGroup && groupName.isNullOrEmpty() && currentGroupId == 0) {
                val fixed = Array<Any?>(args.size) { idx -> if (idx == 5) -1 else args[idx] }
                return@hookMethodSafe chain.proceed(fixed)
            }
            chain.proceed()
        }
        if (ok) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[LockStage] Hooked LogicalDisplayMapper.assignDisplayGroupIdLocked (QPR groupId fix)")
        }
        return if (ok) 1 else 0
    }

    private fun hookPowerManagerGroups(
        xposed: XposedInterface,
        cl: ClassLoader,
        isEnabled: () -> Boolean,
        isPhantomGroup: (Int) -> Boolean
    ): Int {
        val pmsClass = runCatching {
            Class.forName("com.android.server.power.PowerManagerService", false, cl)
        }.getOrNull() ?: return 0
        val pgClass = runCatching {
            Class.forName("com.android.server.power.PowerGroup", false, cl)
        }.getOrNull() ?: return 0

        powerGroupGetIdMethod = runCatching {
            pgClass.getDeclaredMethod("getGroupId").apply { isAccessible = true }
        }.getOrNull()
        powerGroupGetWakefulnessMethod = runCatching {
            pgClass.getDeclaredMethod("getWakefulnessLocked").apply { isAccessible = true }
        }.getOrNull()
        pmsPowerGroupsField = runCatching {
            pmsClass.getDeclaredField("mPowerGroups").apply { isAccessible = true }
        }.getOrNull()

        var hooked = 0
        for (methodName in listOf("sleepPowerGroupLocked", "dozePowerGroupLocked")) {
            pmsClass.declaredMethods.firstOrNull {
                it.name == methodName && it.parameterTypes.isNotEmpty() && it.parameterTypes[0] == pgClass
            }?.let { m ->
                val ok = hookMethodSafe(xposed, m) { chain ->
                    if (isEnabled()) {
                        val gid = readPowerGroupId(chain.args.firstOrNull())
                        if (gid > 0 && isPhantomGroup(gid)) {
                            return@hookMethodSafe false
                        }
                    }
                    chain.proceed()
                }
                if (ok) hooked++
            }
        }

        pmsClass.declaredMethods.firstOrNull {
            it.name == "isBeingKeptAwakeLocked" && it.parameterTypes.size == 1 && it.parameterTypes[0] == pgClass
        }?.let { m ->
            val ok = hookMethodSafe(xposed, m) { chain ->
                if (isEnabled()) {
                    val gid = readPowerGroupId(chain.args.firstOrNull())
                    if (gid > 0 && isPhantomGroup(gid)) {
                        return@hookMethodSafe true
                    }
                }
                chain.proceed()
            }
            if (ok) hooked++
        }

        // Deoptimize callers of recalculateGlobalWakefulnessLocked so ART does not inline it.
        for (callerName in listOf("updateGlobalWakefulnessLocked", "onPowerGroupEventLocked", "removePowerGroupLocked")) {
            pmsClass.declaredMethods.filter { it.name == callerName }.forEach { m ->
                runCatching {
                    m.isAccessible = true
                    xposed.deoptimize(m)
                }
            }
        }

        pmsClass.declaredMethods.firstOrNull {
            it.name == "recalculateGlobalWakefulnessLocked" &&
                it.parameterTypes.isEmpty() &&
                it.returnType == Int::class.javaPrimitiveType
        }?.let { m ->
            val ok = hookMethodSafe(xposed, m) { chain ->
                if (isEnabled()) {
                    val groupsField = pmsPowerGroupsField
                    val wakeMethod = powerGroupGetWakefulnessMethod
                    if (groupsField != null && wakeMethod != null) {
                        val groups = runCatching {
                            groupsField.get(chain.thisObject) as? android.util.SparseArray<*>
                        }.getOrNull()
                        if (groups != null && groups.size() > 1) {
                            val pairs = ArrayList<Pair<Int, Int>>(groups.size())
                            for (i in 0 until groups.size()) {
                                val pg = groups.valueAt(i) ?: continue
                                val gid = readPowerGroupId(pg)
                                val w = runCatching {
                                    (wakeMethod.invoke(pg) as? Number)?.toInt()
                                }.getOrNull() ?: continue
                                pairs.add(gid to w)
                            }
                            val computed = computeGlobalWakefulnessIgnoringPhantom(pairs, isPhantomGroup)
                            if (computed != null) {
                                return@hookMethodSafe computed
                            }
                        }
                    }
                }
                chain.proceed()
            }
            if (ok) hooked++
        }

        if (hooked > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[LockStage] Hooked PowerManagerService PowerGroup guards ($hooked methods)")
        }
        return hooked
    }

    private fun hookDisplayContentAndKeyguard(
        xposed: XposedInterface,
        cl: ClassLoader,
        isEnabled: () -> Boolean,
        isPhantomDisplay: (Int) -> Boolean
    ): Int {
        var hooked = 0
        val dcClass = runCatching {
            Class.forName("com.android.server.wm.DisplayContent", false, cl)
        }.getOrNull()
        if (dcClass != null) {
            displayContentIdField = runCatching {
                dcClass.getDeclaredField("mDisplayId").apply { isAccessible = true }
            }.getOrNull()

            dcClass.declaredMethods.firstOrNull {
                it.name == "shouldSleep" && it.parameterTypes.isEmpty()
            }?.let { m ->
                val ok = hookMethodSafe(xposed, m) { chain ->
                    if (isEnabled()) {
                        val did = readDisplayContentId(chain.thisObject)
                        if (did > 0 && isPhantomDisplay(did)) {
                            return@hookMethodSafe false
                        }
                    }
                    chain.proceed()
                }
                if (ok) hooked++
            }

            val kcClass = runCatching {
                Class.forName("com.android.server.wm.KeyguardController", false, cl)
            }.getOrNull()
            kcClass?.declaredMethods?.firstOrNull {
                it.name == "updateKeyguardSleepToken" && it.parameterTypes.size == 1 && it.parameterTypes[0] == dcClass
            }?.let { m ->
                val ok = hookMethodSafe(xposed, m) { chain ->
                    if (isEnabled()) {
                        val did = readDisplayContentId(chain.args.firstOrNull())
                        if (did > 0 && isPhantomDisplay(did)) {
                            return@hookMethodSafe null
                        }
                    }
                    chain.proceed()
                }
                if (ok) hooked++
            }
        }
        if (hooked > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[LockStage] Hooked WM DisplayContent/Keyguard guards ($hooked methods)")
        }
        return hooked
    }

    private fun hookDozeAndNetwork(
        xposed: XposedInterface,
        cl: ClassLoader,
        isEnabled: () -> Boolean,
        isUidExempt: (Int) -> Boolean,
        isPackageExempt: (String) -> Boolean
    ): Int {
        var hooked = 0
        val idleClass = runCatching {
            Class.forName("com.android.server.DeviceIdleController", false, cl)
        }.getOrNull()
        idleClass?.declaredMethods?.firstOrNull {
            it.name == "isPowerSaveWhitelistExceptIdleAppInternal" &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == String::class.java
        }?.let { m ->
            val ok = hookMethodSafe(xposed, m) { chain ->
                if (isEnabled()) {
                    val pkg = chain.args.firstOrNull() as? String
                    if (!pkg.isNullOrEmpty() && isPackageExempt(pkg)) {
                        return@hookMethodSafe true
                    }
                }
                chain.proceed()
            }
            if (ok) hooked++
        }

        val npmsClass = runCatching {
            Class.forName("com.android.server.net.NetworkPolicyManagerService", false, cl)
        }.getOrNull()
        npmsClass?.declaredMethods?.firstOrNull {
            it.name == "isUidExemptFromBackgroundRestrictions" &&
                it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType
        }?.let { m ->
            val ok = hookMethodSafe(xposed, m) { chain ->
                if (isEnabled()) {
                    val uid = (chain.args.firstOrNull() as? Number)?.toInt() ?: -1
                    if (uid > 0 && isUidExempt(uid)) {
                        return@hookMethodSafe true
                    }
                }
                chain.proceed()
            }
            if (ok) hooked++
        }

        if (hooked > 0) {
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[LockStage] Hooked Doze/Network exemption guards ($hooked methods)")
        }
        return hooked
    }

    private fun readPowerGroupId(powerGroup: Any?): Int {
        if (powerGroup == null) return -1
        return try {
            (powerGroupGetIdMethod?.invoke(powerGroup) as? Number)?.toInt() ?: -1
        } catch (_: Throwable) {
            -1
        }
    }

    private fun readDisplayContentId(dc: Any?): Int {
        if (dc == null) return -1
        return try {
            displayContentIdField?.getInt(dc) ?: -1
        } catch (_: Throwable) {
            -1
        }
    }
}
