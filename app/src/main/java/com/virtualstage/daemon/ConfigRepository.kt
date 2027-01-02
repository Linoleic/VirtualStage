package com.virtualstage.daemon

import com.virtualstage.model.BackendMode
import com.virtualstage.model.StageConfig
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
}
