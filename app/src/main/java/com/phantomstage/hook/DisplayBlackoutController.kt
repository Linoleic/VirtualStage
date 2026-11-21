package com.phantomstage.hook

import android.content.Context
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.phantomstage.model.StageConstants
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Controls physical built-in display power mode inside system_server where libandroid_servers.so
 * is loaded, allowing the physical panel to power off without putting PowerManagerService to sleep.
 */
internal class DisplayBlackoutController(
    private val xposed: XposedInterface,
    private val classLoader: ClassLoader,
    private val onStateChanged: (blackoutActive: Boolean, reason: String) -> Unit
) {
    companion object {
        private const val POWER_MODE_OFF = 0
        private const val POWER_MODE_NORMAL = 2
    }

    private val blackoutActive = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var timeoutRunnable: Runnable? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var getPhysicalDisplayIdsMethod: Method? = null
    private var getPhysicalDisplayTokenMethod: Method? = null
    private var setDisplayPowerModeMethod: Method? = null

    @Volatile
    var isDisplayControlReady: Boolean = false
        private set

    init {
        resolveDisplayMethods()
    }

    private fun resolveDisplayMethods() {
        try {
            val dcClass = Class.forName("com.android.server.display.DisplayControl", false, classLoader)
            getPhysicalDisplayIdsMethod = dcClass.getMethod("getPhysicalDisplayIds")
            getPhysicalDisplayTokenMethod = dcClass.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)

            val scClass = Class.forName("android.view.SurfaceControl", false, classLoader)
            setDisplayPowerModeMethod = scClass.getMethod(
                "setDisplayPowerMode",
                IBinder::class.java,
                Int::class.javaPrimitiveType
            )
            isDisplayControlReady = true
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[DisplayControl] Physical display control methods resolved.")
        } catch (t: Throwable) {
            isDisplayControlReady = false
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[DisplayControl] Failed to resolve display methods: ${t.message}")
        }
    }

    fun isBlackoutActive(): Boolean = blackoutActive.get()

    @Synchronized
    fun setBlackout(active: Boolean, timeoutMinutes: Int, reason: String): Boolean {
        if (!isDisplayControlReady) resolveDisplayMethods()
        if (!isDisplayControlReady) return false

        val token = getPrimaryPhysicalToken() ?: run {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[DisplayControl] Primary physical display token is null")
            return false
        }

        return try {
            cancelSafetyTimeout()
            if (active) {
                acquireWakeLock()
                setDisplayPowerModeMethod?.invoke(null, token, POWER_MODE_OFF)
                blackoutActive.set(true)
                scheduleSafetyTimeout(timeoutMinutes)
                xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[Blackout] Physical display OFF (reason=$reason, timeout=${timeoutMinutes}m)")
            } else {
                setDisplayPowerModeMethod?.invoke(null, token, POWER_MODE_NORMAL)
                blackoutActive.set(false)
                nudgeUserActivity()
                releaseWakeLock()
                xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[Blackout] Physical display NORMAL (reason=$reason)")
            }
            onStateChanged(blackoutActive.get(), reason)
            true
        } catch (t: Throwable) {
            xposed.log(Log.ERROR, StageConstants.HOOK_TAG, "[Blackout] Failed to switch display power mode: ${t.message}", t)
            false
        }
    }

    fun toggleBlackout(timeoutMinutes: Int, reason: String): Boolean =
        setBlackout(!blackoutActive.get(), timeoutMinutes, reason)

    private fun getPrimaryPhysicalToken(): IBinder? {
        val ids = getPhysicalDisplayIdsMethod?.invoke(null) as? LongArray ?: return null
        if (ids.isEmpty()) return null
        return getPhysicalDisplayTokenMethod?.invoke(null, ids[0]) as? IBinder
    }

    private fun scheduleSafetyTimeout(timeoutMinutes: Int) {
        val delayMs = timeoutMinutes.coerceIn(1, 1440) * 60_000L
        val r = Runnable {
            if (blackoutActive.get()) {
                xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[Blackout] Safety timeout (${timeoutMinutes}m) reached, restoring physical display")
                setBlackout(false, timeoutMinutes, "safety_timeout")
            }
        }
        timeoutRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelSafetyTimeout() {
        timeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        timeoutRunnable = null
    }

    private fun acquireWakeLock() {
        val ctx = SystemServerEnv.systemContext() ?: return
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhantomStage:SysBlackout").apply {
                setReferenceCounted(false)
            }
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire()
        }
    }

    private fun releaseWakeLock() {
        if (wakeLock?.isHeld == true) {
            runCatching { wakeLock?.release() }
        }
    }

    private fun nudgeUserActivity() {
        val ctx = SystemServerEnv.systemContext() ?: return
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            PowerManager::class.java
                .getMethod("userActivity", Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                .invoke(pm, SystemClock.uptimeMillis(), false)
        } catch (_: Throwable) {
        }
    }
}
