package com.virtualstage.ui

import com.virtualstage.model.StageSessionRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Ensures at most one refresh pass executes at a time while coalescing
 * overlapping requests into a single trailing-edge pass. Every awaiting
 * caller is guaranteed that a pass started at or after its request completes.
 */
internal class SingleFlightRefreshRunner(
    private val block: suspend () -> Unit
) {
    private val lock = Any()
    private val runMutex = Mutex()
    private var nextTargetGen = 0L
    private var lastStartedGen = 0L
    private var completedGen = 0L
    private var waiters = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()

    suspend fun refresh() {
        val myGen: Long
        val deferred = CompletableDeferred<Unit>()
        synchronized(lock) {
            myGen = if (lastStartedGen >= nextTargetGen) {
                nextTargetGen += 1L
                nextTargetGen
            } else {
                nextTargetGen
            }
            waiters.add(myGen to deferred)
        }
        drainIfIdle()
        deferred.await()
    }

    fun triggerAsync(scope: CoroutineScope) {
        scope.launch {
            refresh()
        }
    }

    private suspend fun drainIfIdle() {
        if (!runMutex.tryLock()) return
        try {
            while (true) {
                val targetGen = synchronized(lock) {
                    if (lastStartedGen >= nextTargetGen) {
                        return
                    }
                    lastStartedGen = nextTargetGen
                    lastStartedGen
                }
                var failure: Throwable? = null
                try {
                    block()
                } catch (t: Throwable) {
                    failure = t
                } finally {
                    val toRelease = synchronized(lock) {
                        completedGen = maxOf(completedGen, targetGen)
                        val ready = mutableListOf<CompletableDeferred<Unit>>()
                        val remaining = mutableListOf<Pair<Long, CompletableDeferred<Unit>>>()
                        for (pair in waiters) {
                            if (pair.first <= targetGen) {
                                ready.add(pair.second)
                            } else {
                                remaining.add(pair)
                            }
                        }
                        waiters = remaining
                        ready
                    }
                    for (w in toRelease) {
                        if (failure != null) {
                            w.completeExceptionally(failure)
                        } else {
                            w.complete(Unit)
                        }
                    }
                }
            }
        } finally {
            runMutex.unlock()
            // Guard against a request arriving between checking lastStartedGen >= nextTargetGen and unlock().
            val needRestart = synchronized(lock) { lastStartedGen < nextTargetGen }
            if (needRestart) {
                drainIfIdle()
            }
        }
    }
}

/**
 * Tracks session history synchronization using the daemon's monotonic
 * [sessionHistoryRevision] (with count fallback for older daemons) and
 * only advances the cursor after a successful fetch.
 */
internal class SessionHistorySyncTracker {
    private var lastRevision: Long = -1L
    private var lastCount: Int = -1

    fun shouldFetch(connected: Boolean, statusCount: Int, statusRevision: Long): Boolean {
        if (!connected) return false
        return if (statusRevision >= 0L) {
            statusRevision != lastRevision
        } else {
            lastCount < 0 || statusCount != lastCount
        }
    }

    fun onFetchResult(
        statusCount: Int,
        statusRevision: Long,
        fetched: List<StageSessionRecord>?
    ): List<StageSessionRecord>? {
        if (fetched == null) return null
        lastRevision = statusRevision
        lastCount = statusCount
        return fetched
    }

    fun onCleared() {
        lastRevision = -1L
        lastCount = 0
    }
}
