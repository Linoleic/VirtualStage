package com.virtualstage.model

import org.json.JSONArray
import org.json.JSONObject

sealed interface StageResult<out T> {
    data class Success<T>(val value: T) : StageResult<T>
    data class Failure(val reason: String, val retryable: Boolean = true) : StageResult<Nothing>
    data object Timeout : StageResult<Nothing>
    data object Disconnected : StageResult<Nothing>

    val isSuccess: Boolean get() = this is Success<*>

    fun getOrNull(): T? = when (this) {
        is Success -> value
        else -> null
    }
}

data class UnstageOutcome(
    val status: DaemonStatus,
    val unstagedAll: Boolean,
    val failedTaskIds: List<Int> = emptyList(),
    val operationError: String = ""
)

data class StageTaskOutcome(
    val status: DaemonStatus,
    val stagedTaskId: Int,
    val staged: Boolean,
    val operationError: String = ""
)

data class SaveConfigDaemonAck(
    val daemonApplied: Boolean,
    val globalPersisted: Boolean
)

data class AdbBindOutcome(
    val status: DaemonStatus,
    val ok: Boolean,
    val displayId: Int,
    val port: Int,
    val operationError: String = ""
)

object StageResultParser {

    private fun parseJsonEnvelope(raw: String?): StageResult<JSONObject> {
        if (raw.isNullOrBlank()) return StageResult.Disconnected
        val obj = try {
            JSONObject(raw)
        } catch (t: Throwable) {
            return StageResult.Failure(t.message ?: "Invalid JSON", retryable = false)
        }
        if (!obj.optBoolean("ok", true)) {
            val err = obj.optString("error", "Command failed").ifBlank { "Command failed" }
            return StageResult.Failure(err, retryable = true)
        }
        return StageResult.Success(obj)
    }

    fun parseStatusResult(raw: String?): StageResult<DaemonStatus> = when (val env = parseJsonEnvelope(raw)) {
        is StageResult.Success -> StageResult.Success(DaemonStatus.fromJson(raw))
        is StageResult.Failure -> env
        StageResult.Timeout -> StageResult.Timeout
        StageResult.Disconnected -> StageResult.Disconnected
    }

    fun parseStageTaskResult(
        raw: String?,
        idKey: String = "stagedTaskId",
        flagKey: String = "staged"
    ): StageResult<StageTaskOutcome> = when (val env = parseJsonEnvelope(raw)) {
        is StageResult.Success -> {
            val obj = env.value
            val status = DaemonStatus.fromJson(raw)
            val id = obj.optInt(idKey, -1)
            val flag = if (obj.has(flagKey) && !obj.isNull(flagKey)) {
                obj.optBoolean(flagKey, id > 0)
            } else {
                id > 0
            }
            val opErr = obj.optString("operationError", "")
            StageResult.Success(
                StageTaskOutcome(
                    status = status,
                    stagedTaskId = id,
                    staged = flag,
                    operationError = opErr
                )
            )
        }
        is StageResult.Failure -> env
        StageResult.Timeout -> StageResult.Timeout
        StageResult.Disconnected -> StageResult.Disconnected
    }

    fun parseUnstageSingleResult(raw: String?, taskId: Int): StageResult<UnstageOutcome> =
        when (val env = parseJsonEnvelope(raw)) {
            is StageResult.Success -> {
                val obj = env.value
                val status = DaemonStatus.fromJson(raw)
                val unstaged = if (obj.has("unstaged") && !obj.isNull("unstaged")) {
                    obj.optBoolean("unstaged", false)
                } else {
                    status.stagedTasks.none { it.taskId == taskId }
                }
                val opErr = obj.optString("operationError", "")
                val failed = if (unstaged) emptyList() else listOf(taskId)
                StageResult.Success(
                    UnstageOutcome(
                        status = status,
                        unstagedAll = unstaged,
                        failedTaskIds = failed,
                        operationError = opErr
                    )
                )
            }
            is StageResult.Failure -> env
            StageResult.Timeout -> StageResult.Timeout
            StageResult.Disconnected -> StageResult.Disconnected
        }

    fun parseUnstageAllResult(raw: String?): StageResult<UnstageOutcome> =
        when (val env = parseJsonEnvelope(raw)) {
            is StageResult.Success -> {
                val obj = env.value
                val status = DaemonStatus.fromJson(raw)
                val failedIds = mutableListOf<Int>()
                val arr: JSONArray? = obj.optJSONArray("failedTaskIds")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val tid = arr.optInt(i, -1)
                        if (tid >= 0) failedIds.add(tid)
                    }
                }
                val unstagedAll = if (obj.has("unstagedAll") && !obj.isNull("unstagedAll")) {
                    obj.optBoolean("unstagedAll", false)
                } else {
                    status.stagedTasks.isEmpty()
                }
                val opErr = obj.optString("operationError", "")
                StageResult.Success(
                    UnstageOutcome(
                        status = status,
                        unstagedAll = unstagedAll,
                        failedTaskIds = failedIds,
                        operationError = opErr
                    )
                )
            }
            is StageResult.Failure -> env
            StageResult.Timeout -> StageResult.Timeout
            StageResult.Disconnected -> StageResult.Disconnected
        }

    fun parseSaveConfigAck(raw: String?): StageResult<SaveConfigDaemonAck> =
        when (val env = parseJsonEnvelope(raw)) {
            is StageResult.Success -> {
                val obj = env.value
                val daemonApplied = if (obj.has("daemonApplied") && !obj.isNull("daemonApplied")) {
                    obj.optBoolean("daemonApplied", true)
                } else {
                    true
                }
                val globalPersisted = if (obj.has("globalPersisted") && !obj.isNull("globalPersisted")) {
                    obj.optBoolean("globalPersisted", false)
                } else {
                    true
                }
                StageResult.Success(
                    SaveConfigDaemonAck(
                        daemonApplied = daemonApplied,
                        globalPersisted = globalPersisted
                    )
                )
            }
            is StageResult.Failure -> env
            StageResult.Timeout -> StageResult.Timeout
            StageResult.Disconnected -> StageResult.Disconnected
        }

    fun parseAdbBindResult(raw: String?): StageResult<AdbBindOutcome> =
        when (val env = parseJsonEnvelope(raw)) {
            is StageResult.Success -> {
                val obj = env.value
                val status = DaemonStatus.fromJson(raw)
                val bound = obj.optBoolean("bound", false)
                val did = obj.optInt("boundDisplayId", -1)
                val port = obj.optInt("boundPort", -1)
                val opErr = obj.optString("operationError", "")
                StageResult.Success(AdbBindOutcome(status, bound, did, port, opErr))
            }
            is StageResult.Failure -> env
            StageResult.Timeout -> StageResult.Timeout
            StageResult.Disconnected -> StageResult.Disconnected
        }

    fun parseAdbUnbindResult(raw: String?): StageResult<AdbBindOutcome> =
        when (val env = parseJsonEnvelope(raw)) {
            is StageResult.Success -> {
                val obj = env.value
                val status = DaemonStatus.fromJson(raw)
                val unbound = obj.optBoolean("unbound", false)
                val did = obj.optInt("unboundDisplayId", -1)
                StageResult.Success(AdbBindOutcome(status, unbound, did, -1, ""))
            }
            is StageResult.Failure -> env
            StageResult.Timeout -> StageResult.Timeout
            StageResult.Disconnected -> StageResult.Disconnected
        }
}
