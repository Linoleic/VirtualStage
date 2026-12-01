package com.virtualstage.hook

import android.content.Context
import android.os.Process
import android.provider.Settings
import com.virtualstage.BuildConfig
import com.virtualstage.model.StageBeacon
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageConstants

internal object SystemServerEnv {
    fun systemContext(): Context? = try {
        val atClass = Class.forName("android.app.ActivityThread")
        val current = atClass.getMethod("currentActivityThread").invoke(null)
        current?.let { atClass.getMethod("getSystemContext").invoke(it) as? Context }
    } catch (_: Throwable) {
        null
    }

    fun readConfig(ctx: Context?): StageConfig {
        val context = ctx ?: systemContext() ?: return StageConfig()
        return try {
            val raw = Settings.Global.getString(context.contentResolver, StageConstants.SETTING_CONFIG)
            StageConfig.fromJson(raw)
        } catch (_: Throwable) {
            StageConfig()
        }
    }

    fun readMutedAppsRaw(ctx: Context?): String? {
        val context = ctx ?: systemContext() ?: return null
        return try {
            Settings.Global.getString(context.contentResolver, StageConstants.SETTING_MUTED_APPS)
        } catch (_: Throwable) {
            null
        }
    }

    fun writeMutedAppsRaw(ctx: Context?, raw: String) {
        val context = ctx ?: systemContext() ?: return
        try {
            Settings.Global.putString(context.contentResolver, StageConstants.SETTING_MUTED_APPS, raw)
        } catch (_: Throwable) {
        }
    }

    fun publishBeacon(
        ctx: Context?,
        stage: String,
        powerKeyHooked: Boolean,
        goToSleepHooked: Boolean,
        freezerHooked: Boolean,
        displayControlReady: Boolean,
        audioFocusHooked: Boolean,
        oemHooksCount: Int,
        lockScreenHooksCount: Int,
        blackoutActive: Boolean,
        topDisplay0Package: String,
        stagedCount: Int
    ) {
        val context = ctx ?: systemContext() ?: return
        try {
            val beacon = StageBeacon(
                systemPid = Process.myPid(),
                moduleVersionCode = BuildConfig.VERSION_CODE.toLong(),
                buildId = BuildConfig.HOOK_BUILD_ID,
                hookHash = BuildConfig.HOOK_CONTENT_HASH,
                stage = stage,
                powerKeyHooked = powerKeyHooked,
                goToSleepHooked = goToSleepHooked,
                freezerHooked = freezerHooked,
                displayControlReady = displayControlReady,
                audioFocusHooked = audioFocusHooked,
                oemHooksCount = oemHooksCount,
                lockScreenHooksCount = lockScreenHooksCount,
                blackoutActive = blackoutActive,
                topDisplay0Package = topDisplay0Package,
                stagedCount = stagedCount,
                writtenAtMs = System.currentTimeMillis()
            )
            Settings.Global.putString(context.contentResolver, StageConstants.SETTING_BEACON, beacon.toJson())
        } catch (_: Throwable) {
        }
    }
}
