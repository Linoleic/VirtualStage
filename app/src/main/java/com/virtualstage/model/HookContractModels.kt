package com.virtualstage.model

import org.json.JSONArray
import org.json.JSONObject

object StageConstants {
    const val HOOK_TAG = "VirtualStage-Hook"
    const val DAEMON_TAG = "VirtualStage-Daemon"
    const val DAEMON_SOCKET_NAME = "virtualstage_daemon_v1"
    const val DAEMON_LOOPBACK_HOST = "127.0.0.1"
    const val DAEMON_AUTH_PREFIX = "AUTH "
    const val DAEMON_AUTH_OK = "OK"
    const val DAEMON_APP_ENDPOINT_FILE = ".daemon_endpoint.json"
    const val DAEMON_SYS_ENDPOINT_PATH = "/data/system/virtualstage_daemon_endpoint.json"

    // Internal negative displayId sentinel used by StageDaemon (uid 0) to request
    // silent background return to Display #0 bottom via TaskRelaunchGuardHooks.
    const val DISPLAY_ID_RETURN_D0_BOTTOM = -100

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

    const val ACTION_SAFETY_ALERT = "com.virtualstage.ACTION_SAFETY_ALERT"
    const val ACTION_STAGED_STATUS = "com.virtualstage.ACTION_STAGED_STATUS"
    const val EXTRA_VALUE = "value"
    const val EXTRA_COUNT = "count"
    const val EXTRA_PAYLOAD = "payload"
}

enum class BackendMode {
    AUTO,
    ROOT_LSPOSED,
    SHIZUKU;

    companion object {
        fun fromRaw(raw: String?): BackendMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

enum class RuntimeMode {
    NONE,
    ROOT_LSPOSED,
    ROOT_ONLY,
    SHIZUKU
}

data class RuntimeCapabilities(
    val blackout: Boolean = false,
    val silentBgReturn: Boolean = false,
    val relaunchGuard: Boolean = false,
    val keepAliveHooks: Boolean = false,
    val audioFocusBlock: Boolean = false,
    val virtualAdbBridge: Boolean = false,
    val autoStageOnLeave: Boolean = false
) {
    companion object {
        fun forMode(mode: RuntimeMode): RuntimeCapabilities = when (mode) {
            RuntimeMode.ROOT_LSPOSED -> RuntimeCapabilities(
                blackout = true,
                silentBgReturn = true,
                relaunchGuard = true,
                keepAliveHooks = true,
                audioFocusBlock = true,
                virtualAdbBridge = true,
                autoStageOnLeave = true
            )
            RuntimeMode.ROOT_ONLY -> RuntimeCapabilities(
                blackout = false,
                silentBgReturn = false,
                relaunchGuard = false,
                keepAliveHooks = false,
                audioFocusBlock = false,
                virtualAdbBridge = true,
                autoStageOnLeave = false
            )
            RuntimeMode.SHIZUKU -> RuntimeCapabilities(
                blackout = false,
                silentBgReturn = false,
                relaunchGuard = false,
                keepAliveHooks = false,
                audioFocusBlock = false,
                virtualAdbBridge = true,
                autoStageOnLeave = false
            )
            RuntimeMode.NONE -> RuntimeCapabilities()
        }
    }
}

data class AppStagePolicy(
    val muteOverride: Boolean? = null,
    val autoStageOnLeaveOverride: Boolean? = null,
    val matchMainDisplayOverride: Boolean? = null,
    val virtualWidth: Int? = null,
    val virtualHeight: Int? = null,
    val virtualDpi: Int? = null
) {
    fun isDefault(): Boolean =
        muteOverride == null &&
            autoStageOnLeaveOverride == null &&
            matchMainDisplayOverride == null &&
            virtualWidth == null &&
            virtualHeight == null &&
            virtualDpi == null

    fun toJson(): JSONObject = JSONObject().apply {
        muteOverride?.let { put("muteOverride", it) }
        autoStageOnLeaveOverride?.let { put("autoStageOnLeaveOverride", it) }
        matchMainDisplayOverride?.let { put("matchMainDisplayOverride", it) }
        virtualWidth?.let { put("virtualWidth", it) }
        virtualHeight?.let { put("virtualHeight", it) }
        virtualDpi?.let { put("virtualDpi", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject?): AppStagePolicy {
            if (obj == null) return AppStagePolicy()
            val mute = if (obj.has("muteOverride") && !obj.isNull("muteOverride")) {
                obj.optBoolean("muteOverride")
            } else null
            val autoStage = if (obj.has("autoStageOnLeaveOverride") && !obj.isNull("autoStageOnLeaveOverride")) {
                obj.optBoolean("autoStageOnLeaveOverride")
            } else null
            val matchMain = if (obj.has("matchMainDisplayOverride") && !obj.isNull("matchMainDisplayOverride")) {
                obj.optBoolean("matchMainDisplayOverride")
            } else null
            val width = if (obj.has("virtualWidth") && !obj.isNull("virtualWidth")) {
                StageConfig.sanitizeDimension(
                    obj.optInt("virtualWidth", 720),
                    StageConfig.MIN_VIRTUAL_WIDTH,
                    StageConfig.MAX_VIRTUAL_WIDTH
                )
            } else null
            val height = if (obj.has("virtualHeight") && !obj.isNull("virtualHeight")) {
                StageConfig.sanitizeDimension(
                    obj.optInt("virtualHeight", 1280),
                    StageConfig.MIN_VIRTUAL_HEIGHT,
                    StageConfig.MAX_VIRTUAL_HEIGHT
                )
            } else null
            val dpi = if (obj.has("virtualDpi") && !obj.isNull("virtualDpi")) {
                obj.optInt("virtualDpi", 320)
                    .coerceIn(StageConfig.MIN_VIRTUAL_DPI, StageConfig.MAX_VIRTUAL_DPI)
            } else null
            return AppStagePolicy(
                muteOverride = mute,
                autoStageOnLeaveOverride = autoStage,
                matchMainDisplayOverride = matchMain,
                virtualWidth = width,
                virtualHeight = height,
                virtualDpi = dpi
            )
        }
    }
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
    val maxBatteryTempC: Int = 45,
    val lowBatteryStopStaged: Boolean = true,
    val persistentStageNotification: Boolean = true,
    val matchMainDisplay: Boolean = true,
    val virtualWidth: Int = 720,
    val virtualHeight: Int = 1280,
    val virtualDpi: Int = 320,
    val adbBridgeEnabled: Boolean = false,
    val adbBridgePort: Int = DEFAULT_ADB_BRIDGE_PORT,
    val adbBridgeAllowLan: Boolean = false,
    val adbBridgeWidth: Int = DEFAULT_ADB_BRIDGE_WIDTH,
    val adbBridgeHeight: Int = DEFAULT_ADB_BRIDGE_HEIGHT,
    val adbBridgeDpi: Int = DEFAULT_ADB_BRIDGE_DPI,
    val backendMode: BackendMode = BackendMode.AUTO,
    val perAppPolicies: Map<String, AppStagePolicy> = emptyMap()
) {
    fun resolveConfigForPackage(pkg: String?): StageConfig {
        if (pkg.isNullOrBlank()) return this
        val policy = perAppPolicies[pkg] ?: return this
        if (policy.isDefault()) return this
        return copy(
            muteStagedApps = policy.muteOverride ?: muteStagedApps,
            autoStageOnLeave = policy.autoStageOnLeaveOverride ?: autoStageOnLeave,
            matchMainDisplay = policy.matchMainDisplayOverride ?: matchMainDisplay,
            virtualWidth = policy.virtualWidth ?: virtualWidth,
            virtualHeight = policy.virtualHeight ?: virtualHeight,
            virtualDpi = policy.virtualDpi ?: virtualDpi
        )
    }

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
        put("maxBatteryTempC", maxBatteryTempC)
        put("lowBatteryStopStaged", lowBatteryStopStaged)
        put("persistentStageNotification", persistentStageNotification)
        put("matchMainDisplay", matchMainDisplay)
        put("virtualWidth", virtualWidth)
        put("virtualHeight", virtualHeight)
        put("virtualDpi", virtualDpi)
        put("adbBridgeEnabled", adbBridgeEnabled)
        put("adbBridgePort", adbBridgePort)
        put("adbBridgeAllowLan", adbBridgeAllowLan)
        put("adbBridgeWidth", adbBridgeWidth)
        put("adbBridgeHeight", adbBridgeHeight)
        put("adbBridgeDpi", adbBridgeDpi)
        put("backendMode", backendMode.name)
        if (perAppPolicies.isNotEmpty()) {
            val policiesObj = JSONObject()
            perAppPolicies.toSortedMap().forEach { (pkg, policy) ->
                if (!policy.isDefault()) {
                    policiesObj.put(pkg, policy.toJson())
                }
            }
            if (policiesObj.length() > 0) {
                put("perAppPolicies", policiesObj)
            }
        }
    }.toString()

    companion object {
        const val MIN_VIRTUAL_WIDTH = 360
        const val MAX_VIRTUAL_WIDTH = 4096
        const val MIN_VIRTUAL_HEIGHT = 360
        const val MAX_VIRTUAL_HEIGHT = 4096
        const val MIN_VIRTUAL_DPI = 120
        const val MAX_VIRTUAL_DPI = 640
        const val DEFAULT_ADB_BRIDGE_PORT = 5556
        const val MIN_ADB_BRIDGE_PORT = 1024
        const val MAX_ADB_BRIDGE_PORT = 65535
        const val DEFAULT_ADB_BRIDGE_WIDTH = 1280
        const val DEFAULT_ADB_BRIDGE_HEIGHT = 720
        const val DEFAULT_ADB_BRIDGE_DPI = 320
        const val MIN_BATTERY_TEMP_C = 35
        const val MAX_BATTERY_TEMP_C = 60

        fun sanitizeDimension(value: Int, min: Int, max: Int): Int =
            value.coerceIn(min, max) and 1.inv()

        fun sanitizeMaxBatteryTempC(value: Int): Int =
            if (value <= 0) 0 else value.coerceIn(MIN_BATTERY_TEMP_C, MAX_BATTERY_TEMP_C)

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
                val policiesObj = obj.optJSONObject("perAppPolicies")
                val policies = linkedMapOf<String, AppStagePolicy>()
                if (policiesObj != null) {
                    val keys = policiesObj.keys()
                    while (keys.hasNext()) {
                        val pkg = keys.next().trim()
                        if (pkg.isNotEmpty()) {
                            val policy = AppStagePolicy.fromJson(policiesObj.optJSONObject(pkg))
                            if (!policy.isDefault()) {
                                policies[pkg] = policy
                            }
                        }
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
                    maxBatteryTempC = sanitizeMaxBatteryTempC(obj.optInt("maxBatteryTempC", 45)),
                    lowBatteryStopStaged = obj.optBoolean("lowBatteryStopStaged", true),
                    persistentStageNotification = obj.optBoolean("persistentStageNotification", true),
                    matchMainDisplay = obj.optBoolean("matchMainDisplay", true),
                    virtualWidth = sanitizeDimension(obj.optInt("virtualWidth", 720), MIN_VIRTUAL_WIDTH, MAX_VIRTUAL_WIDTH),
                    virtualHeight = sanitizeDimension(obj.optInt("virtualHeight", 1280), MIN_VIRTUAL_HEIGHT, MAX_VIRTUAL_HEIGHT),
                    virtualDpi = obj.optInt("virtualDpi", 320).coerceIn(MIN_VIRTUAL_DPI, MAX_VIRTUAL_DPI),
                    adbBridgeEnabled = obj.optBoolean("adbBridgeEnabled", false),
                    adbBridgePort = obj.optInt("adbBridgePort", DEFAULT_ADB_BRIDGE_PORT)
                        .coerceIn(MIN_ADB_BRIDGE_PORT, MAX_ADB_BRIDGE_PORT),
                    adbBridgeAllowLan = obj.optBoolean("adbBridgeAllowLan", false),
                    adbBridgeWidth = sanitizeDimension(
                        obj.optInt("adbBridgeWidth", DEFAULT_ADB_BRIDGE_WIDTH),
                        MIN_VIRTUAL_WIDTH,
                        MAX_VIRTUAL_WIDTH
                    ),
                    adbBridgeHeight = sanitizeDimension(
                        obj.optInt("adbBridgeHeight", DEFAULT_ADB_BRIDGE_HEIGHT),
                        MIN_VIRTUAL_HEIGHT,
                        MAX_VIRTUAL_HEIGHT
                    ),
                    adbBridgeDpi = obj.optInt("adbBridgeDpi", DEFAULT_ADB_BRIDGE_DPI)
                        .coerceIn(MIN_VIRTUAL_DPI, MAX_VIRTUAL_DPI),
                    backendMode = BackendMode.fromRaw(obj.optString("backendMode", BackendMode.AUTO.name)),
                    perAppPolicies = policies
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
