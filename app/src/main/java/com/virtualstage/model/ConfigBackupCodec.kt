package com.virtualstage.model

import org.json.JSONObject

object ConfigBackupCodec {
    const val FORMAT_ID = "virtualstage-backup"
    const val CURRENT_SCHEMA_VERSION = 1

    private val KNOWN_CONFIG_KEYS = setOf(
        "whitelistPackages",
        "minBatteryPercent",
        "lockScreenKeepAlive",
        "maxBatteryTempC",
        "perAppPolicies",
        "persistentStageNotification"
    )

    data class DecodedBackup(
        val config: StageConfig,
        val appVersion: String,
        val exportedAtMs: Long
    )

    sealed interface DecodeResult {
        data class Success(val backup: DecodedBackup) : DecodeResult
        data class Error(val reason: String) : DecodeResult
    }

    fun encode(
        config: StageConfig,
        appVersion: String,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String {
        val root = JSONObject().apply {
            put("format", FORMAT_ID)
            put("schemaVersion", CURRENT_SCHEMA_VERSION)
            put("exportedAtMs", exportedAtMs)
            put("appVersion", appVersion)
            put("config", JSONObject(config.toJson()))
        }
        return root.toString(2)
    }

    fun decode(raw: String?): DecodeResult {
        if (raw.isNullOrBlank()) {
            return DecodeResult.Error("Empty backup content")
        }
        return try {
            val obj = JSONObject(raw)
            if (obj.has("format")) {
                val format = obj.optString("format", "")
                if (format != FORMAT_ID) {
                    return DecodeResult.Error("Unsupported backup format: $format")
                }
                val schema = obj.optInt("schemaVersion", -1)
                if (schema <= 0 || schema > CURRENT_SCHEMA_VERSION) {
                    return DecodeResult.Error("Unsupported schema version: $schema")
                }
                val cfgObj = obj.optJSONObject("config")
                    ?: return DecodeResult.Error("Missing config object")
                val cfg = StageConfig.fromJson(cfgObj.toString())
                DecodeResult.Success(
                    DecodedBackup(
                        config = cfg,
                        appVersion = obj.optString("appVersion", ""),
                        exportedAtMs = obj.optLong("exportedAtMs", 0L)
                    )
                )
            } else if (KNOWN_CONFIG_KEYS.any { obj.has(it) }) {
                val cfg = StageConfig.fromJson(raw)
                DecodeResult.Success(
                    DecodedBackup(
                        config = cfg,
                        appVersion = "",
                        exportedAtMs = 0L
                    )
                )
            } else {
                DecodeResult.Error("Unrecognized configuration JSON")
            }
        } catch (t: Throwable) {
            DecodeResult.Error(t.message ?: "Invalid JSON")
        }
    }
}
