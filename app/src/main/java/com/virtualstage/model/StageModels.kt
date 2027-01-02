package com.virtualstage.model

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

data class TaskResourceMetrics(
    val uid: Int = -1,
    val pidCount: Int = 0,
    val cpuPercent: Float = -1f,
    val memoryPssKb: Long = -1L,
    val fps: Float = -1f,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val sessionDurationSec: Long = 0L,
    val muted: Boolean = false
) {
    companion object {
        fun fromJson(obj: JSONObject?): TaskResourceMetrics {
            if (obj == null) return TaskResourceMetrics()
            return TaskResourceMetrics(
                uid = obj.optInt("uid", -1),
                pidCount = obj.optInt("pidCount", 0),
                cpuPercent = optFloatOrDefault(obj, "cpuPercent", -1f),
                memoryPssKb = obj.optLong("memoryPssKb", -1L),
                fps = optFloatOrDefault(obj, "fps", -1f),
                rxBytes = obj.optLong("rxBytes", 0L).coerceAtLeast(0L),
                txBytes = obj.optLong("txBytes", 0L).coerceAtLeast(0L),
                sessionDurationSec = obj.optLong("sessionDurationSec", 0L).coerceAtLeast(0L),
                muted = obj.optBoolean("muted", false)
            )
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
    val slotFrames: Long = 0L,
    val metrics: TaskResourceMetrics = TaskResourceMetrics()
)

data class AdbBridgeBinding(
    val displayId: Int,
    val port: Int,
    val bindHost: String = "127.0.0.1",
    val allowLan: Boolean = false,
    val activeClients: Int = 0,
    val primary: Boolean = false,
    val packageName: String = "",
    val error: String = ""
) {
    companion object {
        fun fromJson(obj: JSONObject?): AdbBridgeBinding? {
            if (obj == null) return null
            val did = obj.optInt("displayId", -1)
            val port = obj.optInt("port", -1)
            if (did <= 0 || port <= 0) return null
            return AdbBridgeBinding(
                displayId = did,
                port = port,
                bindHost = obj.optString("bindHost", "127.0.0.1"),
                allowLan = obj.optBoolean("allowLan", false),
                activeClients = obj.optInt("activeClients", 0).coerceAtLeast(0),
                primary = obj.optBoolean("primary", false),
                packageName = obj.optString("packageName", ""),
                error = obj.optString("error", "")
            )
        }
    }
}

data class AdbBridgeStatus(
    val running: Boolean = false,
    val bindHost: String = "127.0.0.1",
    val lanIp: String = "",
    val port: Int = StageConfig.DEFAULT_ADB_BRIDGE_PORT,
    val allowLan: Boolean = false,
    val boundDisplayId: Int = -1,
    val activeClients: Int = 0,
    val error: String = "",
    val bindings: List<AdbBridgeBinding> = emptyList()
) {
    companion object {
        fun fromJson(obj: JSONObject?): AdbBridgeStatus {
            if (obj == null) return AdbBridgeStatus()
            val bindingsList = mutableListOf<AdbBridgeBinding>()
            val arr = obj.optJSONArray("bindings")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    AdbBridgeBinding.fromJson(arr.optJSONObject(i))?.let { bindingsList.add(it) }
                }
            }
            return AdbBridgeStatus(
                running = obj.optBoolean("running", false),
                bindHost = obj.optString("bindHost", "127.0.0.1"),
                lanIp = obj.optString("lanIp", ""),
                port = obj.optInt("port", StageConfig.DEFAULT_ADB_BRIDGE_PORT),
                allowLan = obj.optBoolean("allowLan", false),
                boundDisplayId = obj.optInt("boundDisplayId", -1),
                activeClients = obj.optInt("activeClients", 0).coerceAtLeast(0),
                error = obj.optString("error", ""),
                bindings = bindingsList
            )
        }
    }
}

data class DaemonStatus(
    val connected: Boolean = false,
    val pid: Int = -1,
    val uid: Int = -1,
    val mode: String = "",
    val virtualDisplayId: Int = -1,
    val vdIds: List<Int> = emptyList(),
    val vdCount: Int = 0,
    val frameCount: Long = 0L,
    val lastFrameMs: Long = 0L,
    val wakeLockHeld: Boolean = false,
    val batteryPercent: Int = -1,
    val batteryTempC: Float = Float.NaN,
    val powerWatts: Float = Float.NaN,
    val isCharging: Boolean = false,
    val sessionHistoryCount: Int = 0,
    val sessionHistoryRevision: Long = -1L,
    val stagedTasks: List<StagedTaskInfo> = emptyList(),
    val display0Tasks: List<StagedTaskInfo> = emptyList(),
    val adbBridge: AdbBridgeStatus = AdbBridgeStatus(),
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
                                slotFrames = t.optLong("slotFrames", 0L),
                                metrics = TaskResourceMetrics.fromJson(t.optJSONObject("metrics"))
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
                    uid = obj.optInt("uid", -1),
                    mode = obj.optString("mode", ""),
                    virtualDisplayId = primaryVdId,
                    vdIds = vdIds,
                    vdCount = vdCount,
                    frameCount = obj.optLong("frameCount", 0L),
                    lastFrameMs = obj.optLong("lastFrameMs", 0L),
                    wakeLockHeld = obj.optBoolean("wakeLockHeld", false),
                    batteryPercent = obj.optInt("batteryPercent", -1),
                    batteryTempC = optFloatOrDefault(obj, "batteryTempC", Float.NaN),
                    powerWatts = optFloatOrDefault(obj, "powerWatts", Float.NaN),
                    isCharging = obj.optBoolean("isCharging", false),
                    sessionHistoryCount = obj.optInt("sessionHistoryCount", 0).coerceAtLeast(0),
                    sessionHistoryRevision = obj.optLong("sessionHistoryRevision", -1L),
                    stagedTasks = parseTaskList("stagedTasks"),
                    display0Tasks = parseTaskList("display0Tasks"),
                    adbBridge = AdbBridgeStatus.fromJson(obj.optJSONObject("adbBridge")),
                    error = obj.optString("error", "")
                )
            } catch (t: Throwable) {
                DaemonStatus(connected = false, error = t.message ?: "Parse failed")
            }
        }
    }
}

data class StageSessionRecord(
    val id: String,
    val packageName: String,
    val userId: Int = 0,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationSec: Long,
    val endReason: String,
    val startBatteryPercent: Int = -1,
    val endBatteryPercent: Int = -1,
    val peakBatteryTempC: Float = Float.NaN,
    val avgCpuPercent: Float = -1f,
    val peakCpuPercent: Float = -1f,
    val avgMemoryPssKb: Long = -1L,
    val peakMemoryPssKb: Long = -1L,
    val avgFps: Float = -1f,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val wasMuted: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("packageName", packageName)
        put("userId", userId)
        put("startTimeMs", startTimeMs)
        put("endTimeMs", endTimeMs)
        put("durationSec", durationSec)
        put("endReason", endReason)
        put("startBatteryPercent", startBatteryPercent)
        put("endBatteryPercent", endBatteryPercent)
        if (peakBatteryTempC.isFinite()) put("peakBatteryTempC", peakBatteryTempC.toDouble())
        put("avgCpuPercent", avgCpuPercent.toDouble())
        put("peakCpuPercent", peakCpuPercent.toDouble())
        put("avgMemoryPssKb", avgMemoryPssKb)
        put("peakMemoryPssKb", peakMemoryPssKb)
        put("avgFps", avgFps.toDouble())
        put("rxBytes", rxBytes)
        put("txBytes", txBytes)
        put("wasMuted", wasMuted)
    }

    companion object {
        fun fromJson(obj: JSONObject?): StageSessionRecord? {
            if (obj == null) return null
            val pkg = obj.optString("packageName", "").trim()
            if (pkg.isEmpty()) return null
            val id = obj.optString("id", "").ifEmpty { "${pkg}_${obj.optLong("startTimeMs", 0L)}" }
            return StageSessionRecord(
                id = id,
                packageName = pkg,
                userId = obj.optInt("userId", 0),
                startTimeMs = obj.optLong("startTimeMs", 0L),
                endTimeMs = obj.optLong("endTimeMs", 0L),
                durationSec = obj.optLong("durationSec", 0L).coerceAtLeast(0L),
                endReason = obj.optString("endReason", ""),
                startBatteryPercent = obj.optInt("startBatteryPercent", -1),
                endBatteryPercent = obj.optInt("endBatteryPercent", -1),
                peakBatteryTempC = optFloatOrDefault(obj, "peakBatteryTempC", Float.NaN),
                avgCpuPercent = optFloatOrDefault(obj, "avgCpuPercent", -1f),
                peakCpuPercent = optFloatOrDefault(obj, "peakCpuPercent", -1f),
                avgMemoryPssKb = obj.optLong("avgMemoryPssKb", -1L),
                peakMemoryPssKb = obj.optLong("peakMemoryPssKb", -1L),
                avgFps = optFloatOrDefault(obj, "avgFps", -1f),
                rxBytes = obj.optLong("rxBytes", 0L).coerceAtLeast(0L),
                txBytes = obj.optLong("txBytes", 0L).coerceAtLeast(0L),
                wasMuted = obj.optBoolean("wasMuted", false)
            )
        }

        fun listFromJson(raw: String?): List<StageSessionRecord> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr: JSONArray = if (raw.trimStart().startsWith("[")) {
                    JSONArray(raw)
                } else {
                    JSONObject(raw).optJSONArray("sessions") ?: return emptyList()
                }
                val out = ArrayList<StageSessionRecord>(arr.length())
                for (i in 0 until arr.length()) {
                    fromJson(arr.optJSONObject(i))?.let { out.add(it) }
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }
}

private fun optFloatOrDefault(obj: JSONObject, key: String, fallback: Float): Float {
    if (!obj.has(key) || obj.isNull(key)) return fallback
    val d = obj.optDouble(key, Double.NaN)
    return if (d.isFinite()) d.toFloat() else fallback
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
