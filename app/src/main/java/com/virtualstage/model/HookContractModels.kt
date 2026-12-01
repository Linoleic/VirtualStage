package com.virtualstage.model

import org.json.JSONArray
import org.json.JSONObject

object StageConstants {
    const val HOOK_TAG = "VirtualStage-Hook"
    const val DAEMON_TAG = "VirtualStage-Daemon"
    const val DAEMON_SOCKET_NAME = "virtualstage_daemon_v1"

    // Settings.Global keys readable by app without root; written by system_server / root
    const val SETTING_BEACON = "virtualstage_beacon"
    const val SETTING_CONFIG = "virtualstage_config"
    const val SETTING_MUTED_APPS = "virtualstage_muted_apps"

    // Broadcast actions handled by system_server SystemCommandReceiver
    const val ACTION_BLACKOUT_ON = "com.virtualstage.ACTION_BLACKOUT_ON"
    const val ACTION_BLACKOUT_OFF = "com.virtualstage.ACTION_BLACKOUT_OFF"
    const val ACTION_BLACKOUT_TOGGLE = "com.virtualstage.ACTION_BLACKOUT_TOGGLE"
    const val ACTION_CONFIG_UPDATED = "com.virtualstage.ACTION_CONFIG_UPDATED"
    const val ACTION_PING_SYSTEM = "com.virtualstage.ACTION_PING_SYSTEM"

    const val EXTRA_REASON = "reason"

    // Binary preview framing ("PSF1") shared between StageDaemon and DaemonClient
    const val PREVIEW_MAGIC = 0x50534631
    const val PREVIEW_STATUS_FRAME = 1
    const val PREVIEW_STATUS_UNCHANGED = 0
    const val PREVIEW_STATUS_UNAVAILABLE = -1
    const val PREVIEW_STATUS_CLOSED = -2
}

data class StageConfig(
    val whitelistPackages: Set<String> = emptySet(),
    val powerKeyBlackoutOnStaged: Boolean = true,
    val powerKeyBlackoutOnWhitelistFront: Boolean = true,
    val autoStageOnLeave: Boolean = false,
    val lockScreenKeepAlive: Boolean = true,
    val powerKeyStageAndLock: Boolean = true,
    val keepScreenOnWhileStaged: Boolean = false,
    val muteStagedApps: Boolean = false,
    val blackoutTimeoutMinutes: Int = 120,
    val minBatteryPercent: Int = 15,
    val matchMainDisplay: Boolean = true,
    val virtualWidth: Int = 720,
    val virtualHeight: Int = 1280,
    val virtualDpi: Int = 320
) {
    fun toJson(): String = JSONObject().apply {
        put("whitelistPackages", JSONArray(whitelistPackages.sorted()))
        put("powerKeyBlackoutOnStaged", powerKeyBlackoutOnStaged)
        put("powerKeyBlackoutOnWhitelistFront", powerKeyBlackoutOnWhitelistFront)
        put("autoStageOnLeave", autoStageOnLeave)
        put("lockScreenKeepAlive", lockScreenKeepAlive)
        put("powerKeyStageAndLock", powerKeyStageAndLock)
        put("keepScreenOnWhileStaged", keepScreenOnWhileStaged)
        put("muteStagedApps", muteStagedApps)
        put("blackoutTimeoutMinutes", blackoutTimeoutMinutes)
        put("minBatteryPercent", minBatteryPercent)
        put("matchMainDisplay", matchMainDisplay)
        put("virtualWidth", virtualWidth)
        put("virtualHeight", virtualHeight)
        put("virtualDpi", virtualDpi)
    }.toString()

    companion object {
        const val MIN_VIRTUAL_WIDTH = 360
        const val MAX_VIRTUAL_WIDTH = 4096
        const val MIN_VIRTUAL_HEIGHT = 360
        const val MAX_VIRTUAL_HEIGHT = 4096
        const val MIN_VIRTUAL_DPI = 120
        const val MAX_VIRTUAL_DPI = 640

        fun sanitizeDimension(value: Int, min: Int, max: Int): Int =
            value.coerceIn(min, max) and 1.inv()

        fun fromJson(raw: String?): StageConfig {
            if (raw.isNullOrBlank()) return StageConfig()
            return try {
                val obj = JSONObject(raw)
                val arr = obj.optJSONArray("whitelistPackages")
                val pkgs = linkedSetOf<String>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val pkg = arr.optString(i).trim()
                        if (pkg.isNotEmpty()) pkgs.add(pkg)
                    }
                }
                StageConfig(
                    whitelistPackages = pkgs,
                    powerKeyBlackoutOnStaged = obj.optBoolean("powerKeyBlackoutOnStaged", true),
                    powerKeyBlackoutOnWhitelistFront = obj.optBoolean("powerKeyBlackoutOnWhitelistFront", true),
                    autoStageOnLeave = obj.optBoolean("autoStageOnLeave", false),
                    lockScreenKeepAlive = obj.optBoolean("lockScreenKeepAlive", true),
                    powerKeyStageAndLock = obj.optBoolean("powerKeyStageAndLock", true),
                    keepScreenOnWhileStaged = obj.optBoolean("keepScreenOnWhileStaged", false),
                    muteStagedApps = obj.optBoolean("muteStagedApps", false),
                    blackoutTimeoutMinutes = obj.optInt("blackoutTimeoutMinutes", 120).coerceIn(1, 1440),
                    minBatteryPercent = obj.optInt("minBatteryPercent", 15).coerceIn(0, 80),
                    matchMainDisplay = obj.optBoolean("matchMainDisplay", true),
                    virtualWidth = sanitizeDimension(obj.optInt("virtualWidth", 720), MIN_VIRTUAL_WIDTH, MAX_VIRTUAL_WIDTH),
                    virtualHeight = sanitizeDimension(obj.optInt("virtualHeight", 1280), MIN_VIRTUAL_HEIGHT, MAX_VIRTUAL_HEIGHT),
                    virtualDpi = obj.optInt("virtualDpi", 320).coerceIn(MIN_VIRTUAL_DPI, MAX_VIRTUAL_DPI)
                )
            } catch (_: Throwable) {
                StageConfig()
            }
        }
    }
}

data class StageBeacon(
    val systemPid: Int = -1,
    val moduleVersionCode: Long = -1L,
    val buildId: String = "",
    val hookHash: String = "",
    val stage: String = "",
    val powerKeyHooked: Boolean = false,
    val goToSleepHooked: Boolean = false,
    val freezerHooked: Boolean = false,
    val displayControlReady: Boolean = false,
    val audioFocusHooked: Boolean = false,
    val oemHooksCount: Int = 0,
    val lockScreenHooksCount: Int = 0,
    val blackoutActive: Boolean = false,
    val topDisplay0Package: String = "",
    val stagedCount: Int = 0,
    val writtenAtMs: Long = 0L
) {
    fun isBuildMismatched(expectedBuildId: String, expectedHookHash: String): Boolean {
        if (hookHash.isNotEmpty() && expectedHookHash.isNotEmpty()) {
            return hookHash != expectedHookHash
        }
        return buildId.isNotEmpty() && buildId != expectedBuildId
    }

    fun toJson(): String = JSONObject().apply {
        put("systemPid", systemPid)
        put("moduleVersionCode", moduleVersionCode)
        put("buildId", buildId)
        put("hookHash", hookHash)
        put("stage", stage)
        put("powerKeyHooked", powerKeyHooked)
        put("goToSleepHooked", goToSleepHooked)
        put("freezerHooked", freezerHooked)
        put("displayControlReady", displayControlReady)
        put("audioFocusHooked", audioFocusHooked)
        put("oemHooksCount", oemHooksCount)
        put("lockScreenHooksCount", lockScreenHooksCount)
        put("blackoutActive", blackoutActive)
        put("topDisplay0Package", topDisplay0Package)
        put("stagedCount", stagedCount)
        put("writtenAtMs", writtenAtMs)
    }.toString()

    companion object {
        fun fromJson(raw: String?): StageBeacon? {
            if (raw.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(raw)
                StageBeacon(
                    systemPid = obj.optInt("systemPid", -1),
                    moduleVersionCode = obj.optLong("moduleVersionCode", -1L),
                    buildId = obj.optString("buildId", ""),
                    hookHash = obj.optString("hookHash", ""),
                    stage = obj.optString("stage", ""),
                    powerKeyHooked = obj.optBoolean("powerKeyHooked", false),
                    goToSleepHooked = obj.optBoolean("goToSleepHooked", false),
                    freezerHooked = obj.optBoolean("freezerHooked", false),
                    displayControlReady = obj.optBoolean("displayControlReady", false),
                    audioFocusHooked = obj.optBoolean("audioFocusHooked", false),
                    oemHooksCount = obj.optInt("oemHooksCount", 0),
                    lockScreenHooksCount = obj.optInt("lockScreenHooksCount", 0),
                    blackoutActive = obj.optBoolean("blackoutActive", false),
                    topDisplay0Package = obj.optString("topDisplay0Package", ""),
                    stagedCount = obj.optInt("stagedCount", 0),
                    writtenAtMs = obj.optLong("writtenAtMs", 0L)
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}

data class MutedAppEntry(
    val uid: Int,
    val packageName: String,
    val prevMode: Int = 3
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("uid", uid)
        put("packageName", packageName)
        put("prevMode", prevMode)
    }

    companion object {
        @JvmStatic
        fun toJsonArrayString(entries: Collection<MutedAppEntry>): String {
            val arr = JSONArray()
            entries.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        @JvmStatic
        fun fromJsonArrayString(raw: String?): List<MutedAppEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<MutedAppEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val uid = obj.optInt("uid", -1)
                    val pkg = obj.optString("packageName", "").trim()
                    val prevMode = obj.optInt("prevMode", 3)
                    if (uid > 0 && pkg.isNotEmpty()) {
                        out.add(MutedAppEntry(uid = uid, packageName = pkg, prevMode = prevMode))
                    }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }

        @JvmStatic
        fun parseUids(raw: String?): Set<Int> {
            val entries = fromJsonArrayString(raw)
            if (entries.isEmpty()) return emptySet()
            return entries.mapTo(HashSet(entries.size)) { it.uid }
        }
    }
}
