package com.phantomstage.model

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

object StageConstants {
    const val HOOK_TAG = "PhantomStage-Hook"
    const val DAEMON_TAG = "PhantomStage-Daemon"
    const val DAEMON_SOCKET_NAME = "phantomstage_daemon_v1"

    // Settings.Global keys readable by app without root; written by system_server / root
    const val SETTING_BEACON = "phantomstage_beacon"
    const val SETTING_CONFIG = "phantomstage_config"

    // Broadcast actions handled by system_server SystemCommandReceiver
    const val ACTION_BLACKOUT_ON = "com.phantomstage.ACTION_BLACKOUT_ON"
    const val ACTION_BLACKOUT_OFF = "com.phantomstage.ACTION_BLACKOUT_OFF"
    const val ACTION_BLACKOUT_TOGGLE = "com.phantomstage.ACTION_BLACKOUT_TOGGLE"
    const val ACTION_CONFIG_UPDATED = "com.phantomstage.ACTION_CONFIG_UPDATED"
    const val ACTION_PING_SYSTEM = "com.phantomstage.ACTION_PING_SYSTEM"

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

data class StagedTaskInfo(
    val taskId: Int,
    val packageName: String,
    val topActivity: String,
    val displayId: Int,
    val userId: Int = 0,
    val visible: Boolean,
    val isRunning: Boolean,
    val slotFrames: Long = 0L
)

data class DaemonStatus(
    val connected: Boolean = false,
    val pid: Int = -1,
    val virtualDisplayId: Int = -1,
    val vdIds: List<Int> = emptyList(),
    val vdCount: Int = 0,
    val frameCount: Long = 0L,
    val lastFrameMs: Long = 0L,
    val wakeLockHeld: Boolean = false,
    val batteryPercent: Int = -1,
    val stagedTasks: List<StagedTaskInfo> = emptyList(),
    val display0Tasks: List<StagedTaskInfo> = emptyList(),
    val error: String = ""
) {
    companion object {
        fun fromJson(raw: String?): DaemonStatus {
            if (raw.isNullOrBlank()) return DaemonStatus(connected = false, error = "Empty response")
            return try {
                val obj = JSONObject(raw)
                fun parseTaskList(key: String): List<StagedTaskInfo> {
                    val arr = obj.optJSONArray(key) ?: return emptyList()
                    val out = ArrayList<StagedTaskInfo>(arr.length())
                    for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i) ?: continue
                        out.add(
                            StagedTaskInfo(
                                taskId = t.optInt("taskId", -1),
                                packageName = t.optString("packageName", ""),
                                topActivity = t.optString("topActivity", ""),
                                displayId = t.optInt("displayId", -1),
                                userId = t.optInt("userId", 0),
                                visible = t.optBoolean("visible", false),
                                isRunning = t.optBoolean("isRunning", false),
                                slotFrames = t.optLong("slotFrames", 0L)
                            )
                        )
                    }
                    return out
                }
                val primaryVdId = obj.optInt("vdId", -1)
                val vdIds = mutableListOf<Int>()
                val vdArr = obj.optJSONArray("vdIds")
                if (vdArr != null) {
                    for (i in 0 until vdArr.length()) {
                        val id = vdArr.optInt(i, -1)
                        if (id > 0) vdIds.add(id)
                    }
                } else if (primaryVdId > 0) {
                    vdIds.add(primaryVdId)
                }
                val vdCount = obj.optInt("vdCount", vdIds.size)
                DaemonStatus(
                    connected = obj.optBoolean("ok", true),
                    pid = obj.optInt("pid", -1),
                    virtualDisplayId = primaryVdId,
                    vdIds = vdIds,
                    vdCount = vdCount,
                    frameCount = obj.optLong("frameCount", 0L),
                    lastFrameMs = obj.optLong("lastFrameMs", 0L),
                    wakeLockHeld = obj.optBoolean("wakeLockHeld", false),
                    batteryPercent = obj.optInt("batteryPercent", -1),
                    stagedTasks = parseTaskList("stagedTasks"),
                    display0Tasks = parseTaskList("display0Tasks"),
                    error = obj.optString("error", "")
                )
            } catch (t: Throwable) {
                DaemonStatus(connected = false, error = t.message ?: "Parse failed")
            }
        }
    }
}

data class PreviewPacket(
    val status: Int,
    val displayWidth: Int,
    val displayHeight: Int,
    val frameSeq: Long,
    val jpegBytes: ByteArray
)

object PreviewPacketCodec {
    private const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024

    @JvmStatic
    @Throws(IOException::class)
    fun writePacket(
        out: DataOutputStream,
        status: Int,
        displayWidth: Int,
        displayHeight: Int,
        frameSeq: Long,
        jpegBytes: ByteArray?
    ) {
        val len = if (jpegBytes != null && status == StageConstants.PREVIEW_STATUS_FRAME) jpegBytes.size else 0
        out.writeInt(StageConstants.PREVIEW_MAGIC)
        out.writeByte(status)
        out.writeInt(displayWidth)
        out.writeInt(displayHeight)
        out.writeLong(frameSeq)
        out.writeInt(len)
        if (len > 0 && jpegBytes != null) {
            out.write(jpegBytes, 0, len)
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun readPacket(input: DataInputStream): PreviewPacket {
        val magic = input.readInt()
        if (magic != StageConstants.PREVIEW_MAGIC) {
            throw IOException("Invalid preview magic: 0x${magic.toString(16)}")
        }
        val status = input.readByte().toInt()
        val width = input.readInt()
        val height = input.readInt()
        val seq = input.readLong()
        val len = input.readInt()
        if (len < 0 || len > MAX_PAYLOAD_BYTES) {
            throw IOException("Invalid preview payload length: $len")
        }
        val bytes = if (len > 0) {
            ByteArray(len).also { input.readFully(it) }
        } else {
            ByteArray(0)
        }
        return PreviewPacket(
            status = status,
            displayWidth = width,
            displayHeight = height,
            frameSeq = seq,
            jpegBytes = bytes
        )
    }
}
