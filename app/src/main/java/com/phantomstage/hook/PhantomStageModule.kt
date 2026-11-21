package com.phantomstage.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.phantomstage.BuildConfig
import com.phantomstage.model.StageConfig
import com.phantomstage.model.StageConstants
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class PhantomStageModule : XposedModule() {

    private var blackoutController: DisplayBlackoutController? = null
    private var sysClassLoader: ClassLoader? = null

    @Volatile private var powerKeyHooked = false
    @Volatile private var goToSleepHooked = false
    @Volatile private var freezerHooked = false
    @Volatile private var oemHooksCount = 0
    @Volatile private var lockScreenHooksCount = 0
    @Volatile private var topDisplay0Package = ""
    @Volatile private var prevDisplay0Package = ""
    @Volatile private var topDisplay0TaskId = -1
    @Volatile private var prevDisplay0TaskId = -1
    @Volatile private var stagedCount = 0

    private val stagedUids = ConcurrentHashMap.newKeySet<Int>()
    private val stagedDisplayIds = ConcurrentHashMap.newKeySet<Int>()
    private val stagedPackages = ConcurrentHashMap.newKeySet<String>()
    private val stagedTaskDisplays = ConcurrentHashMap<Int, Int>()
    private val phantomDisplayToGroup = ConcurrentHashMap<Int, Int>()
    private val receiverRegistered = AtomicBoolean(false)
    private val taskListenerRegistered = AtomicBoolean(false)
    private val displayListenerRegistered = AtomicBoolean(false)

    @Volatile private var cachedConfig = StageConfig()

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        super.onModuleLoaded(param)
        if (param.processName == BuildConfig.APPLICATION_ID) {
            hookSelfActive(null, "onModuleLoaded")
        }
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        super.onPackageLoaded(param)
        if (param.packageName == BuildConfig.APPLICATION_ID) {
            hookSelfActive(param.defaultClassLoader, "onPackageLoaded")
        }
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        super.onSystemServerStarting(param)
        val cl = param.classLoader
        sysClassLoader = cl
        log(Log.INFO, StageConstants.HOOK_TAG, "PhantomStage initializing inside system_server (build=${BuildConfig.HOOK_BUILD_ID})")

        blackoutController = DisplayBlackoutController(this, cl) { _, _ ->
            publishCurrentBeacon("blackout_changed")
        }

        installPowerKeyHook(cl)
        installGoToSleepHook(cl)
        installFreezerHook(cl)
        oemHooksCount = HyperOsKeepAliveHooks.install(this, cl, ::isUidExempt, ::shouldExemptProcessFromFreeze)
        lockScreenHooksCount = LockScreenKeepAliveHooks.install(
            xposed = this,
            cl = cl,
            isLockKeepAliveEnabled = { cachedConfig.lockScreenKeepAlive },
            isPhantomDisplay = ::isPhantomDisplayActive,
            isPhantomGroup = ::isPhantomGroupActive,
            isUidExempt = ::isUidExempt,
            isPackageExempt = ::isPackageExempt
        )
        TaskReturnHooks.install(
            xposed = this,
            cl = cl,
            hasPhantomDisplays = { stagedDisplayIds.isNotEmpty() || phantomDisplayToGroup.isNotEmpty() },
            isPhantomDisplay = ::isPhantomDisplayActive,
            lookupCachedTaskDisplay = { taskId -> stagedTaskDisplays[taskId] ?: -1 },
            onTaskReturned = ::onTaskReturnedToDisplay0
        )
        startWatchdog()
    }

    private fun hookSelfActive(cl: ClassLoader?, source: String) {
        try {
            val helper = if (cl != null) {
                Class.forName("com.phantomstage.util.SuHelper", false, cl)
            } else {
                Class.forName("com.phantomstage.util.SuHelper")
            }
            val method = helper.getDeclaredMethod("isModuleActiveInLSPosed")
            deoptimize(method)
            hook(method).intercept { true }
            log(Log.INFO, StageConstants.HOOK_TAG, "Hooked SuHelper.isModuleActiveInLSPosed in $source")
        } catch (t: Throwable) {
            log(Log.WARN, StageConstants.HOOK_TAG, "Failed to hook SuHelper in $source: ${t.message}")
        }
    }

    private fun installPowerKeyHook(cl: ClassLoader) {
        try {
            val pwmClass = Class.forName("com.android.server.policy.PhoneWindowManager", false, cl)
            val method = pwmClass.declaredMethods.firstOrNull {
                it.name == "sleepDefaultDisplayFromPowerButton" && it.parameterTypes.size == 2
            } ?: return
            method.isAccessible = true
            deoptimize(method)
            hook(method).intercept { chain ->
                val ctrl = blackoutController
                if (ctrl != null) {
                    refreshRuntimeState()
                    if (ctrl.isBlackoutActive()) {
                        ctrl.setBlackout(false, cachedConfig.blackoutTimeoutMinutes, "power_key_exit")
                        return@intercept false
                    }
                    val cfg = cachedConfig
                    if (cfg.powerKeyStageAndLock && cfg.lockScreenKeepAlive) {
                        if (topDisplay0TaskId > 0 && topDisplay0Package in cfg.whitelistPackages) {
                            sendDaemonSocketCommand("STAGE_TASK $topDisplay0TaskId", timeoutMs = 800)
                            refreshTaskStateSnapshot()
                            syncPhantomDisplays()
                            publishCurrentBeacon("power_key_stage_lock")
                        }
                        return@intercept chain.proceed()
                    }
                    if (shouldTriggerBlackoutOnSleep()) {
                        if (ctrl.setBlackout(true, cfg.blackoutTimeoutMinutes, "power_key_enter")) {
                            return@intercept false
                        }
                    }
                }
                chain.proceed()
            }
            powerKeyHooked = true
            log(Log.INFO, StageConstants.HOOK_TAG, "Hooked PhoneWindowManager.sleepDefaultDisplayFromPowerButton")
        } catch (t: Throwable) {
            log(Log.WARN, StageConstants.HOOK_TAG, "PhoneWindowManager hook failed: ${t.message}")
        }
    }

    private fun installGoToSleepHook(cl: ClassLoader) {
        try {
            val pmsClass = Class.forName("com.android.server.power.PowerManagerService", false, cl)
            val method = pmsClass.declaredMethods.firstOrNull {
                it.name == "goToSleepInternal" && it.parameterTypes.size == 4
            } ?: return
            method.isAccessible = true
            deoptimize(method)
            hook(method).intercept { chain ->
                val ctrl = blackoutController
                if (ctrl != null && ctrl.isBlackoutActive()) {
                    val reason = (chain.args.getOrNull(2) as? Number)?.toInt() ?: -1
                    // Reason 4 = GO_TO_SLEEP_REASON_POWER_BUTTON, 2 = TIMEOUT; keep panel dark without deep sleep.
                    if (reason == 2 || reason == 4) {
                        log(Log.INFO, StageConstants.HOOK_TAG, "Suppressed goToSleepInternal(reason=$reason) while blackout active")
                        return@intercept null
                    }
                }
                chain.proceed()
            }
            goToSleepHooked = true
            log(Log.INFO, StageConstants.HOOK_TAG, "Hooked PowerManagerService.goToSleepInternal")
        } catch (t: Throwable) {
            log(Log.WARN, StageConstants.HOOK_TAG, "PowerManagerService.goToSleepInternal hook failed: ${t.message}")
        }
    }

    private fun installFreezerHook(cl: ClassLoader) {
        try {
            val caoClass = Class.forName("com.android.server.am.CachedAppOptimizer", false, cl)
            val method = caoClass.declaredMethods.firstOrNull {
                it.name == "freezeAppAsyncInternalLSP" && it.parameterTypes.size == 3
            } ?: caoClass.declaredMethods.firstOrNull {
                it.name == "freezeAppAsyncLSP" && it.parameterTypes.size == 2
            } ?: return
            method.isAccessible = true
            deoptimize(method)
            hook(method).intercept { chain ->
                val proc = chain.args.firstOrNull()
                if (proc != null && shouldExemptProcessFromFreeze(proc)) {
                    return@intercept null
                }
                chain.proceed()
            }
            freezerHooked = true
            log(Log.INFO, StageConstants.HOOK_TAG, "Hooked CachedAppOptimizer.${method.name}")
        } catch (t: Throwable) {
            log(Log.WARN, StageConstants.HOOK_TAG, "CachedAppOptimizer hook failed: ${t.message}")
        }
    }

    private fun isUidExempt(uid: Int): Boolean {
        if (uid <= 0) return false
        if (stagedUids.contains(uid)) return true
        if (blackoutController?.isBlackoutActive() == true) {
            val wl = cachedConfig.whitelistPackages
            if (wl.isNotEmpty()) {
                val pkgs = runCatching {
                    SystemServerEnv.systemContext()?.packageManager?.getPackagesForUid(uid)
                }.getOrNull()
                if (pkgs != null && pkgs.any { it in wl }) return true
            }
        }
        return false
    }

    private fun shouldExemptProcessFromFreeze(proc: Any): Boolean {
        return try {
            val uidField = proc.javaClass.getField("uid")
            val uid = uidField.getInt(proc)
            if (isUidExempt(uid)) return true
            if (blackoutController?.isBlackoutActive() == true) {
                val info = proc.javaClass.getField("info").get(proc)
                val pkg = info?.javaClass?.getField("packageName")?.get(info) as? String
                if (pkg != null && pkg in cachedConfig.whitelistPackages) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun isPackageExempt(pkg: String): Boolean {
        if (pkg in stagedPackages) return true
        if (blackoutController?.isBlackoutActive() == true && pkg in cachedConfig.whitelistPackages) return true
        return false
    }

    private fun isPhantomDisplayActive(displayId: Int): Boolean {
        if (displayId <= 0) return false
        return phantomDisplayToGroup.containsKey(displayId) || stagedDisplayIds.contains(displayId)
    }

    private fun isPhantomGroupActive(groupId: Int): Boolean {
        if (groupId <= 0) return false
        return phantomDisplayToGroup.containsValue(groupId)
    }

    private fun shouldTriggerBlackoutOnSleep(): Boolean {
        val cfg = cachedConfig
        if (cfg.powerKeyBlackoutOnStaged && stagedCount > 0) return true
        if (cfg.powerKeyBlackoutOnWhitelistFront && topDisplay0Package in cfg.whitelistPackages) return true
        return false
    }

    private fun refreshRuntimeState() {
        cachedConfig = SystemServerEnv.readConfig(null)
        refreshTaskStateSnapshot()
    }

    private fun refreshTaskStateSnapshot() {
        try {
            val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null) ?: return
            val getAll = atm.javaClass.getMethod("getAllRootTaskInfos")
            val all = getAll.invoke(atm) as? List<*> ?: return

            var newTopD0 = ""
            var newTopD0TaskId = -1
            var newStagedCount = 0
            val newStagedUids = HashSet<Int>()
            val newStagedDisplayIds = HashSet<Int>()
            val newStagedPackages = HashSet<String>()
            val newStagedTaskDisplays = HashMap<Int, Int>()
            val ctx = SystemServerEnv.systemContext()
            val pm = ctx?.packageManager

            for (obj in all) {
                if (obj == null) continue
                val cls = obj.javaClass
                val taskId = cls.getField("taskId").getInt(obj)
                val dId = cls.getField("displayId").getInt(obj)
                val visible = cls.getField("visible").getBoolean(obj)
                val top = cls.getField("topActivity").get(obj) ?: continue
                val pkg = top.javaClass.getMethod("getPackageName").invoke(top) as? String ?: continue
                if (dId == 0 && visible && newTopD0.isEmpty()) {
                    newTopD0 = pkg
                    newTopD0TaskId = taskId
                } else if (dId > 0) {
                    newStagedCount++
                    newStagedDisplayIds.add(dId)
                    newStagedPackages.add(pkg)
                    newStagedTaskDisplays[taskId] = dId
                    if (pm != null) {
                        val userId = runCatching { cls.getField("userId").getInt(obj) }.getOrDefault(0)
                        val uid = runCatching {
                            pm.javaClass.getMethod("getPackageUidAsUser", String::class.java, Int::class.javaPrimitiveType)
                                .invoke(pm, pkg, userId) as? Int
                        }.getOrNull() ?: runCatching { pm.getPackageUid(pkg, 0) }.getOrNull()
                        uid?.let { newStagedUids.add(it) }
                    }
                }
            }

            if (newTopD0.isNotEmpty() && newTopD0TaskId > 0 && newTopD0TaskId != topDisplay0TaskId) {
                prevDisplay0Package = topDisplay0Package
                prevDisplay0TaskId = topDisplay0TaskId
                topDisplay0Package = newTopD0
                topDisplay0TaskId = newTopD0TaskId
                handleAutoStageOnLeave(prevDisplay0TaskId, prevDisplay0Package, newTopD0)
            }
            stagedCount = newStagedCount
            stagedUids.clear()
            stagedUids.addAll(newStagedUids)
            stagedDisplayIds.clear()
            stagedDisplayIds.addAll(newStagedDisplayIds)
            stagedPackages.clear()
            stagedPackages.addAll(newStagedPackages)
            stagedTaskDisplays.clear()
            stagedTaskDisplays.putAll(newStagedTaskDisplays)
        } catch (_: Throwable) {
        }
    }

    private fun onTaskReturnedToDisplay0(taskId: Int, reason: String) {
        stagedTaskDisplays.remove(taskId)
        stateWorker.execute {
            sendDaemonSocketCommand("REAP $taskId", timeoutMs = 400)
            syncPhantomDisplays()
            refreshTaskStateSnapshot()
            publishCurrentBeacon("returned_$reason")
        }
    }

    private fun handleAutoStageOnLeave(leftTaskId: Int, leftPkg: String, enteredPkg: String) {
        val cfg = cachedConfig
        if (!cfg.autoStageOnLeave) return
        if (leftTaskId <= 0 || leftPkg.isEmpty()) return
        if (leftPkg !in cfg.whitelistPackages) return
        if (enteredPkg == BuildConfig.APPLICATION_ID || enteredPkg == "com.android.systemui") return

        Thread {
            sendDaemonSocketCommand("STAGE_TASK $leftTaskId")
            syncPhantomDisplays()
            refreshTaskStateSnapshot()
            publishCurrentBeacon("auto_staged")
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun sendDaemonSocketCommand(cmd: String, timeoutMs: Int = 1500) {
        try {
            LocalSocket().use { sock ->
                sock.connect(LocalSocketAddress(StageConstants.DAEMON_SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
                sock.soTimeout = timeoutMs
                val writer = BufferedWriter(OutputStreamWriter(sock.outputStream, StandardCharsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(sock.inputStream, StandardCharsets.UTF_8))
                writer.write(cmd)
                writer.newLine()
                writer.flush()
                reader.readLine()
            }
        } catch (_: Throwable) {
        }
    }

    private fun startWatchdog() {
        Thread {
            try {
                Thread.sleep(10_000L)
                awaitBootCompleted()
                registerCommandReceiver()
                registerDisplayListener()
                registerTaskListener()
                refreshRuntimeState()
                publishCurrentBeacon("ready")
                wakeDaemonOnBoot()
            } catch (t: Throwable) {
                log(Log.WARN, StageConstants.HOOK_TAG, "Watchdog error: ${t.message}")
            }
        }.apply {
            isDaemon = true
            name = "PhantomStage-SysWatchdog"
            start()
        }
    }

    private fun registerDisplayListener() {
        if (!displayListenerRegistered.compareAndSet(false, true)) return
        val ctx = SystemServerEnv.systemContext() ?: run {
            displayListenerRegistered.set(false)
            return
        }
        val dm = ctx.getSystemService(DisplayManager::class.java) ?: run {
            displayListenerRegistered.set(false)
            return
        }
        syncPhantomDisplays()
        dm.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                updatePhantomDisplayEntry(dm, displayId)
            }

            override fun onDisplayRemoved(displayId: Int) {
                phantomDisplayToGroup.remove(displayId)
            }

            override fun onDisplayChanged(displayId: Int) {
                updatePhantomDisplayEntry(dm, displayId)
            }
        }, Handler(Looper.getMainLooper()))
    }

    private fun syncPhantomDisplays() {
        val dm = SystemServerEnv.systemContext()?.getSystemService(DisplayManager::class.java) ?: return
        runCatching {
            val current = dm.displays
            val aliveIds = HashSet<Int>(current.size)
            for (d in current) {
                if (d.displayId > 0 && d.name?.startsWith("PhantomStage-") == true) {
                    aliveIds.add(d.displayId)
                    phantomDisplayToGroup[d.displayId] = readDisplayGroupId(d)
                }
            }
            phantomDisplayToGroup.keys.retainAll(aliveIds)
        }
    }

    private fun updatePhantomDisplayEntry(dm: DisplayManager, displayId: Int) {
        if (displayId <= 0) return
        runCatching {
            val d = dm.getDisplay(displayId)
            if (d != null && d.name?.startsWith("PhantomStage-") == true) {
                phantomDisplayToGroup[displayId] = readDisplayGroupId(d)
            } else {
                phantomDisplayToGroup.remove(displayId)
            }
        }
    }

    private fun readDisplayGroupId(display: android.view.Display): Int {
        return try {
            val diClass = Class.forName("android.view.DisplayInfo")
            val info = diClass.getConstructor().newInstance()
            display.javaClass.getMethod("getDisplayInfo", diClass).invoke(display, info)
            diClass.getField("displayGroupId").getInt(info)
        } catch (_: Throwable) {
            0
        }
    }

    private fun awaitBootCompleted() {
        val sp = Class.forName("android.os.SystemProperties")
        val get = sp.getMethod("get", String::class.java, String::class.java)
        val deadline = System.currentTimeMillis() + 180_000L
        while (System.currentTimeMillis() < deadline) {
            val done = get.invoke(null, "sys.boot_completed", "0") as? String
            if (done == "1") return
            Thread.sleep(2000L)
        }
    }

    private fun registerCommandReceiver() {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val ctx = SystemServerEnv.systemContext() ?: run {
            receiverRegistered.set(false)
            return
        }
        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val senderUid = runCatching {
                        if (Build.VERSION.SDK_INT >= 34) {
                            (BroadcastReceiver::class.java.getMethod("getSentFromUid").invoke(this) as? Number)?.toInt()
                        } else {
                            val m = BroadcastReceiver::class.java.getDeclaredMethod("getSendingUid")
                            m.isAccessible = true
                            (m.invoke(this) as? Number)?.toInt()
                        }
                    }.getOrNull()
                        ?: runCatching {
                            val m = BroadcastReceiver::class.java.getDeclaredMethod("getSendingUid")
                            m.isAccessible = true
                            (m.invoke(this) as? Number)?.toInt()
                        }.getOrNull()
                    val appUid = context?.packageManager?.let { pm ->
                        runCatching { pm.getPackageUid(BuildConfig.APPLICATION_ID, 0) }.getOrNull()
                    }
                    if (senderUid != 0 && senderUid != Process.myUid() && senderUid != appUid) {
                        log(Log.WARN, StageConstants.HOOK_TAG, "Ignored unauthorized broadcast from uid=$senderUid")
                        return
                    }

                    refreshRuntimeState()
                    val ctrl = blackoutController ?: return
                    val reason = intent?.getStringExtra(StageConstants.EXTRA_REASON) ?: "broadcast"
                    when (intent?.action) {
                        StageConstants.ACTION_BLACKOUT_ON ->
                            ctrl.setBlackout(true, cachedConfig.blackoutTimeoutMinutes, reason)
                        StageConstants.ACTION_BLACKOUT_OFF ->
                            ctrl.setBlackout(false, cachedConfig.blackoutTimeoutMinutes, reason)
                        StageConstants.ACTION_BLACKOUT_TOGGLE ->
                            ctrl.toggleBlackout(cachedConfig.blackoutTimeoutMinutes, reason)
                        StageConstants.ACTION_CONFIG_UPDATED,
                        StageConstants.ACTION_PING_SYSTEM ->
                            publishCurrentBeacon(reason)
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(StageConstants.ACTION_BLACKOUT_ON)
                addAction(StageConstants.ACTION_BLACKOUT_OFF)
                addAction(StageConstants.ACTION_BLACKOUT_TOGGLE)
                addAction(StageConstants.ACTION_CONFIG_UPDATED)
                addAction(StageConstants.ACTION_PING_SYSTEM)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(receiver, filter)
            }
            log(Log.INFO, StageConstants.HOOK_TAG, "Registered system_server command receiver")
        } catch (t: Throwable) {
            receiverRegistered.set(false)
            log(Log.WARN, StageConstants.HOOK_TAG, "Failed to register command receiver: ${t.message}")
        }
    }

    private val stateWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "PhantomStage-StateWorker").apply { isDaemon = true }
    }
    @Volatile private var lastRefreshMs = 0L

    private fun registerTaskListener() {
        if (!taskListenerRegistered.compareAndSet(false, true)) return
        val cl = sysClassLoader ?: return
        try {
            val tcClass = Class.forName("com.android.server.wm.TaskChangeNotificationController", false, cl)
            val method = tcClass.declaredMethods.firstOrNull {
                it.name == "notifyTaskStackChanged" && it.parameterTypes.isEmpty()
            } ?: return
            method.isAccessible = true
            deoptimize(method)
            hook(method).intercept { chain ->
                val res = chain.proceed()
                val now = System.currentTimeMillis()
                if (now - lastRefreshMs > 250L) {
                    lastRefreshMs = now
                    stateWorker.execute {
                        refreshRuntimeState()
                        publishCurrentBeacon("task_changed")
                    }
                }
                res
            }
            log(Log.INFO, StageConstants.HOOK_TAG, "Hooked TaskChangeNotificationController.notifyTaskStackChanged")
        } catch (t: Throwable) {
            taskListenerRegistered.set(false)
            log(Log.WARN, StageConstants.HOOK_TAG, "TaskChangeNotificationController hook skipped: ${t.message}")
        }
    }

    private fun wakeDaemonOnBoot() {
        val ctx = SystemServerEnv.systemContext() ?: return
        runCatching {
            val intent = Intent(StageConstants.ACTION_PING_SYSTEM).apply {
                setClassName(BuildConfig.APPLICATION_ID, "com.phantomstage.receiver.BootCompletedReceiver")
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or 0x01000000)
            }
            if (Build.VERSION.SDK_INT >= 34) {
                val opts = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
                ctx.sendBroadcast(intent, null, opts)
            } else {
                ctx.sendBroadcast(intent)
            }
            log(Log.INFO, StageConstants.HOOK_TAG, "Sent boot wakeup broadcast to BootCompletedReceiver")
        }
    }

    private fun publishCurrentBeacon(stage: String) {
        SystemServerEnv.publishBeacon(
            ctx = null,
            stage = stage,
            powerKeyHooked = powerKeyHooked,
            goToSleepHooked = goToSleepHooked,
            freezerHooked = freezerHooked,
            displayControlReady = blackoutController?.isDisplayControlReady == true,
            oemHooksCount = oemHooksCount,
            lockScreenHooksCount = lockScreenHooksCount,
            blackoutActive = blackoutController?.isBlackoutActive() == true,
            topDisplay0Package = topDisplay0Package,
            stagedCount = stagedCount
        )
    }
}
