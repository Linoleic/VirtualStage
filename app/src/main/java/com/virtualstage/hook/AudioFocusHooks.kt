package com.virtualstage.hook

import android.os.Binder
import android.os.Process
import android.util.Log
import com.virtualstage.model.StageConstants
import io.github.libxposed.api.XposedInterface

/**
 * Isolates audio focus requests from muted staged apps inside `system_server`
 * (`MediaFocusControl.requestAudioFocus`) so background tasks keep running without
 * stealing audio focus from foreground apps on Display 0.
 */
internal object AudioFocusHooks {
    private const val AUDIOFOCUS_REQUEST_GRANTED = 1

    fun shouldBlockFocus(
        callingUid: Int,
        stagedUids: Set<Int>,
        mutedUids: Set<Int>,
        globalMuteEnabled: Boolean,
        hasMutedSettingSynced: Boolean = true
    ): Boolean {
        if (callingUid < Process.FIRST_APPLICATION_UID) return false
        if (callingUid !in stagedUids) return false
        if (callingUid in mutedUids) return true
        return globalMuteEnabled && !hasMutedSettingSynced
    }

    fun install(
        xposed: XposedInterface,
        cl: ClassLoader,
        shouldBlockAudioFocus: (callingUid: Int, callingPackage: String?) -> Boolean
    ): Boolean {
        return try {
            val mfcClass = Class.forName("com.android.server.audio.MediaFocusControl", false, cl)
            var hooked = 0
            for (method in mfcClass.declaredMethods) {
                if (method.name != "requestAudioFocus") continue
                if (method.returnType != Int::class.javaPrimitiveType) continue
                if (method.parameterTypes.size < 6) continue

                method.isAccessible = true
                xposed.deoptimize(method)
                xposed.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept { chain ->
                        val callingUid = Binder.getCallingUid()
                        if (callingUid >= Process.FIRST_APPLICATION_UID) {
                            val callingPkg = chain.args.getOrNull(5) as? String
                            if (shouldBlockAudioFocus(callingUid, callingPkg)) {
                                return@intercept AUDIOFOCUS_REQUEST_GRANTED
                            }
                        }
                        chain.proceed()
                    }
                hooked++
            }
            if (hooked > 0) {
                xposed.log(Log.INFO, StageConstants.HOOK_TAG, "[AudioFocus] Hooked MediaFocusControl.requestAudioFocus ($hooked)")
            } else {
                xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[AudioFocus] No matching MediaFocusControl.requestAudioFocus found")
            }
            hooked > 0
        } catch (t: Throwable) {
            xposed.log(Log.WARN, StageConstants.HOOK_TAG, "[AudioFocus] MediaFocusControl hook failed: ${t.message}")
            false
        }
    }
}
