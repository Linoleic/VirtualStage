package com.virtualstage.daemon

import android.content.Context
import android.provider.Settings
import com.virtualstage.model.AppAutomationConfig
import com.virtualstage.model.BackendMode
import com.virtualstage.model.StageConfig
import com.virtualstage.model.StageConstants
import com.virtualstage.model.StageResultParser
import com.virtualstage.util.RootShellExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ConfigSaveStatus {
    /** Persisted to local mirror and Settings.Global, and active backend was notified. */
    SYNCED,

    /** Applied to active Shizuku daemon & local mirror, while Settings.Global was blocked. */
    APPLIED_SHIZUKU_ONLY,

    /** Saved to local mirror only (pending sync once Root or Shizuku becomes available). */
    LOCAL_ONLY_PENDING_SYNC
}

sealed interface ConflatedWriteOutcome<out R> {
    data class Applied<R>(val result: R) : ConflatedWriteOutcome<R>
    data object Superseded : ConflatedWriteOutcome<Nothing>
}

/**
 * Serializes configuration writes through a shared [Mutex] while coalescing
 * intermediate bursts so older writes can never finish after and overwrite newer ones.
 */
internal class ConflatedConfigWriter<C, R>(
    val mutex: Mutex = Mutex(),
    private val persist: suspend (C) -> R
) {
    private class PendingWrite<C, R>(
        val seq: Long,
        val value: C,
        val deferred: CompletableDeferred<ConflatedWriteOutcome<R>>
    )

    private val lock = Any()
    private var nextSeq = 0L
    private var pending: PendingWrite<C, R>? = null

    suspend fun submit(config: C): ConflatedWriteOutcome<R> {
        val deferred = CompletableDeferred<ConflatedWriteOutcome<R>>()
        synchronized(lock) {
            nextSeq += 1L
            pending?.deferred?.complete(ConflatedWriteOutcome.Superseded)
            pending = PendingWrite(nextSeq, config, deferred)
        }
        drain()
        return deferred.await()
    }

    private suspend fun drain() {
        mutex.withLock {
            while (true) {
                val entry = synchronized(lock) {
                    val next = pending
                    pending = null
                    next
                } ?: return

                try {
                    val result = persist(entry.value)
                    val superseded = synchronized(lock) { nextSeq != entry.seq }
                    if (superseded) {
                        entry.deferred.complete(ConflatedWriteOutcome.Superseded)
                    } else {
                        entry.deferred.complete(ConflatedWriteOutcome.Applied(result))
                    }
                } catch (ce: CancellationException) {
                    synchronized(lock) {
                        if (pending == null && nextSeq == entry.seq) {
                            // Caller was cancelled mid-write; propagate cancellation cleanly.
                            entry.deferred.completeExceptionally(ce)
                        } else {
                            entry.deferred.complete(ConflatedWriteOutcome.Superseded)
                        }
                    }
                    throw ce
                } catch (t: Throwable) {
                    entry.deferred.completeExceptionally(t)
                }
            }
        }
    }
}

internal object ConfigRepository {
    private const val PREFS_NAME = "virtualstage_config_mirror"
    private const val PREF_CONFIG_JSON = "config_json"
    private const val PREF_BACKEND_MODE = "backend_mode"
    private const val PREF_PENDING_GLOBAL_SYNC = "pending_global_sync"
    private const val PREF_AUTOMATION_CONFIG_JSON = "automation_config_json"
    private const val PREF_PENDING_AUTOMATION_GLOBAL_SYNC = "pending_automation_global_sync"

    fun hasPendingGlobalSync(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(PREF_PENDING_GLOBAL_SYNC, false)
    }

    fun readConfig(context: Context): StageConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val globalJson = Settings.Global.getString(context.contentResolver, StageConstants.SETTING_CONFIG)
        val localJson = prefs.getString(PREF_CONFIG_JSON, null)
        val modeRaw = prefs.getString(PREF_BACKEND_MODE, null)
        val pendingGlobalSync = prefs.getBoolean(PREF_PENDING_GLOBAL_SYNC, false)
        return resolveEffectiveConfig(globalJson, localJson, modeRaw, pendingGlobalSync)
    }

    fun readAutomationConfig(context: Context): AppAutomationConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val globalJson = Settings.Global.getString(context.contentResolver, AppAutomationConfig.SETTING_KEY)
        val localJson = prefs.getString(PREF_AUTOMATION_CONFIG_JSON, null)
        val pendingSync = prefs.getBoolean(PREF_PENDING_AUTOMATION_GLOBAL_SYNC, false)
        return resolveEffectiveAutomationConfig(globalJson, localJson, pendingSync)
    }

    fun saveAutomationConfigDetailed(
        context: Context,
        automationConfig: AppAutomationConfig,
        backendMode: BackendMode
    ): ConfigSaveStatus {
        val json = automationConfig.toJson()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(PREF_AUTOMATION_CONFIG_JSON, json)
            .apply()

        fun markPending(pending: Boolean) {
            prefs.edit().putBoolean(PREF_PENDING_AUTOMATION_GLOBAL_SYNC, pending).apply()
        }

        fun saveViaShizuku(): ConfigSaveStatus? {
            if (!ShizukuBridge.isBound()) return null
            val resp = ShizukuBridge.executeCommand("SAVE_AUTOMATION_CONFIG $json") ?: return null
            val ack = StageResultParser.parseSaveConfigAck(resp).getOrNull() ?: return null
            if (!ack.daemonApplied) return null
            return if (ack.globalPersisted) {
                markPending(false)
                ConfigSaveStatus.SYNCED
            } else {
                markPending(true)
                ConfigSaveStatus.APPLIED_SHIZUKU_ONLY
            }
        }

        val directOk = try {
            Settings.Global.putString(context.contentResolver, AppAutomationConfig.SETTING_KEY, json)
        } catch (_: SecurityException) {
            if (backendMode != BackendMode.ROOT_LSPOSED && ShizukuBridge.isBound()) {
                return saveViaShizuku() ?: run {
                    markPending(true)
                    ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC
                }
            }
            val quoted = "'" + json.replace("'", "'\\''") + "'"
            val rootOk = RootShellExecutor.default.executeCommand(
                "settings put global ${AppAutomationConfig.SETTING_KEY} $quoted"
            )
            if (rootOk) {
                true
            } else {
                if (backendMode == BackendMode.AUTO) {
                    saveViaShizuku()?.let { return it }
                }
                false
            }
        }

        return if (directOk) {
            markPending(false)
            DaemonTransport.sendCommand("SYNC_AUTOMATION_CONFIG $json")
            ConfigSaveStatus.SYNCED
        } else {
            markPending(true)
            ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC
        }
    }

    fun saveConfigDetailed(
        context: Context,
        config: StageConfig,
        onConfigSyncedBroadcast: () -> Unit
    ): ConfigSaveStatus {
        val json = config.toJson()
        DaemonTransport.preferredBackendMode = config.backendMode
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(PREF_CONFIG_JSON, json)
            .putString(PREF_BACKEND_MODE, config.backendMode.name)
            .apply()

        fun markPending(pending: Boolean) {
            prefs.edit().putBoolean(PREF_PENDING_GLOBAL_SYNC, pending).apply()
        }

        fun saveViaShizuku(): ConfigSaveStatus? {
            if (!ShizukuBridge.isBound()) return null
            val resp = ShizukuBridge.executeCommand("SAVE_CONFIG $json") ?: return null
            val ack = StageResultParser.parseSaveConfigAck(resp).getOrNull() ?: return null
            if (!ack.daemonApplied) return null
            return if (ack.globalPersisted) {
                markPending(false)
                onConfigSyncedBroadcast()
                ConfigSaveStatus.SYNCED
            } else {
                markPending(true)
                ConfigSaveStatus.APPLIED_SHIZUKU_ONLY
            }
        }

        val directOk = try {
            Settings.Global.putString(context.contentResolver, StageConstants.SETTING_CONFIG, json)
        } catch (_: SecurityException) {
            if (config.backendMode != BackendMode.ROOT_LSPOSED && ShizukuBridge.isBound()) {
                return saveViaShizuku() ?: run {
                    markPending(true)
                    ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC
                }
            }
            val quoted = "'" + json.replace("'", "'\\''") + "'"
            val rootOk = RootShellExecutor.default.executeCommand(
                "settings put global ${StageConstants.SETTING_CONFIG} $quoted"
            )
            if (rootOk) {
                true
            } else {
                if (config.backendMode == BackendMode.AUTO) {
                    saveViaShizuku()?.let { return it }
                }
                false
            }
        }

        return if (directOk) {
            markPending(false)
            onConfigSyncedBroadcast()
            DaemonTransport.sendCommand("SYNC_CONFIG $json")
            ConfigSaveStatus.SYNCED
        } else {
            markPending(true)
            ConfigSaveStatus.LOCAL_ONLY_PENDING_SYNC
        }
    }

    /**
     * Resolves the effective [StageConfig] on startup.
     * When [pendingGlobalSync] is true, the local mirror holds newer edits that have
     * not yet reached Settings.Global, so it takes precedence over a stale global value.
     */
    fun resolveEffectiveConfig(
        globalJson: String?,
        localJson: String?,
        backendModePref: String?,
        pendingGlobalSync: Boolean
    ): StageConfig {
        val base = when {
            pendingGlobalSync && !localJson.isNullOrBlank() -> StageConfig.fromJson(localJson)
            !globalJson.isNullOrBlank() -> StageConfig.fromJson(globalJson)
            else -> StageConfig.fromJson(localJson)
        }
        return if (!backendModePref.isNullOrBlank()) {
            base.copy(backendMode = BackendMode.fromRaw(backendModePref))
        } else {
            base
        }
    }

    fun resolveEffectiveAutomationConfig(
        globalJson: String?,
        localJson: String?,
        pendingGlobalSync: Boolean
    ): AppAutomationConfig = when {
        pendingGlobalSync && !localJson.isNullOrBlank() -> AppAutomationConfig.fromJson(localJson)
        !globalJson.isNullOrBlank() -> AppAutomationConfig.fromJson(globalJson)
        else -> AppAutomationConfig.fromJson(localJson)
    }
}
