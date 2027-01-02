package com.virtualstage.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * Per-package Virtual ADB auto-bind rule.
 * Stored outside [HookContractModels] so Hook ABI hash stays unchanged on upgrade.
 */
data class AppAdbPortRule(
    val autoBind: Boolean = false,
    val preferredPort: Int = 0
) {
    fun isDefault(): Boolean = !autoBind && preferredPort == 0

    fun toJson(): JSONObject = JSONObject().apply {
        put("autoBind", autoBind)
        if (preferredPort > 0) {
            put("preferredPort", preferredPort)
        }
    }

    companion object {
        fun sanitizePort(port: Int): Int {
            if (port <= 0) return 0
            return port.coerceIn(StageConfig.MIN_ADB_BRIDGE_PORT, StageConfig.MAX_ADB_BRIDGE_PORT)
        }

        fun fromJson(obj: JSONObject?): AppAdbPortRule {
            if (obj == null) return AppAdbPortRule()
            val autoBind = obj.optBoolean("autoBind", false)
            val rawPort = obj.optInt("preferredPort", 0)
            return AppAdbPortRule(
                autoBind = autoBind,
                preferredPort = if (rawPort <= 0) 0 else sanitizePort(rawPort)
            )
        }
    }
}

sealed interface FixedPortConflict {
    data object MatchesPrimaryPort : FixedPortConflict
    data class UsedByPackage(val packageName: String) : FixedPortConflict
}

/**
 * Persistent automation configuration shared between the UI app and StageDaemon.
 * Contains per-app fixed Virtual ADB port rules and the saved one-tap batch staging preset.
 */
data class AppAutomationConfig(
    val adbPortRules: Map<String, AppAdbPortRule> = emptyMap(),
    val batchStagePackages: List<String> = emptyList()
) {
    fun getAdbPortRule(packageName: String?): AppAdbPortRule? {
        if (packageName.isNullOrBlank()) return null
        return adbPortRules[packageName]
    }

    fun findFixedPortConflict(
        packageName: String,
        port: Int,
        primaryBridgePort: Int
    ): FixedPortConflict? {
        if (port <= 0) return null
        if (port == primaryBridgePort) {
            return FixedPortConflict.MatchesPrimaryPort
        }
        adbPortRules.forEach { (pkg, rule) ->
            if (pkg != packageName && rule.autoBind && rule.preferredPort == port) {
                return FixedPortConflict.UsedByPackage(pkg)
            }
        }
        return null
    }

    fun isEmpty(): Boolean = adbPortRules.isEmpty() && batchStagePackages.isEmpty()

    fun toJson(): String = JSONObject().apply {
        if (adbPortRules.isNotEmpty()) {
            val rulesObj = JSONObject()
            adbPortRules.toSortedMap().forEach { (pkg, rule) ->
                if (!rule.isDefault()) {
                    rulesObj.put(pkg, rule.toJson())
                }
            }
            if (rulesObj.length() > 0) {
                put("adbPortRules", rulesObj)
            }
        }
        if (batchStagePackages.isNotEmpty()) {
            put("batchStagePackages", JSONArray(batchStagePackages))
        }
    }.toString()

    companion object {
        const val SETTING_KEY = "virtualstage_automation_config"

        fun fromJson(raw: String?): AppAutomationConfig {
            if (raw.isNullOrBlank()) return AppAutomationConfig()
            return try {
                val obj = JSONObject(raw)
                val rulesObj = obj.optJSONObject("adbPortRules")
                val rules = linkedMapOf<String, AppAdbPortRule>()
                if (rulesObj != null) {
                    val keys = rulesObj.keys()
                    while (keys.hasNext()) {
                        val pkg = keys.next().trim()
                        if (pkg.isNotEmpty()) {
                            val rule = AppAdbPortRule.fromJson(rulesObj.optJSONObject(pkg))
                            if (!rule.isDefault()) {
                                rules[pkg] = rule
                            }
                        }
                    }
                }
                val batchArr = obj.optJSONArray("batchStagePackages")
                val batch = linkedSetOf<String>()
                if (batchArr != null) {
                    for (i in 0 until batchArr.length()) {
                        val pkg = batchArr.optString(i).trim()
                        if (pkg.isNotEmpty()) {
                            batch.add(pkg)
                        }
                    }
                }
                AppAutomationConfig(
                    adbPortRules = rules,
                    batchStagePackages = batch.toList()
                )
            } catch (_: Throwable) {
                AppAutomationConfig()
            }
        }
    }
}
