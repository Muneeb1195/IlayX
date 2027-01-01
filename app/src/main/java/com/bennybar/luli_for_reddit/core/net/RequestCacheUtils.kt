package com.bennybar.luli_for_reddit.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Cancellation-safe variant of [runCatching] that always rethrows [CancellationException]
 * so Kotlin structured concurrency is never broken by broad error boundaries.
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (ce: CancellationException) {
    throw ce
} catch (t: Throwable) {
    Result.failure(t)
}

/**
 * Cancellation-safe variant of [Result.mapCatching] that rethrows [CancellationException]
 * instead of wrapping it as a failed [Result].
 */
inline fun <T, R> Result<T>.mapCatchingCancellable(transform: (T) -> R): Result<R> = fold(
    onSuccess = { value -> runCatchingCancellable { transform(value) } },
    onFailure = { err ->
        if (err is CancellationException) throw err
        Result.failure(err)
    },
)

/**
 * Cancellation-safe variant of [Result.recoverCatching] that rethrows [CancellationException].
 */
inline fun <T> Result<T>.recoverCatchingCancellable(transform: (Throwable) -> T): Result<T> = fold(
    onSuccess = { Result.success(it) },
    onFailure = { err ->
        if (err is CancellationException) throw err
        runCatchingCancellable { transform(err) }
    },
)

/**
 * Thread-safe bounded LRU cache with per-entry TTL expiration.
 * Uses LinkedHashMap in access-order mode to cap memory cleanly across long sessions.
 */
class BoundedTtlCache<K, V>(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry<V>(val value: V, val expiresAtMs: Long)

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = map[key] ?: return null
        if (clock() > entry.expiresAtMs) {
            map.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V, customTtlMs: Long = ttlMs) {
        map[key] = Entry(value, clock() + customTtlMs)
    }

    @Synchronized
    fun remove(key: K) {
        map.remove(key)
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size
}

/**
 * Waiter-isolated single-flight coroutine request coalescer.
 *
 * - Deduplicates concurrent in-flight requests sharing the same key so multiple UI observers
 *   share one network round-trip.
 * - Isolates individual caller cancellation: if one observer navigates away and cancels,
 *   active sibling waiters still receive the result.
 * - Cancels the shared upstream task immediately once the *last* active waiter cancels.
 * - Runs all map cleanup under [NonCancellable] so cancelled calls never leak entries.
 */
class RequestCoalescer<K, V> {
    private class InFlightEntry<V>(
        val workJob: Job,
        val deferred: Deferred<Result<V>>,
        var waiters: Int = 1,
    )

    private val mutex = Mutex()
    private val inFlight = HashMap<K, InFlightEntry<V>>()

    internal suspend fun inFlightSize(): Int = mutex.withLock { inFlight.size }

    suspend fun run(key: K, block: suspend () -> Result<V>): Result<V> {
        val callerContext = currentCoroutineContext().minusKey(Job)
        val entry = mutex.withLock {
            val current = inFlight[key]
            if (current != null && !current.deferred.isCompleted && !current.deferred.isCancelled) {
                current.waiters++
                current
            } else {
                val workJob = Job()
                lateinit var created: InFlightEntry<V>
                val deferred = CoroutineScope(callerContext + workJob).async {
                    try {
                        block()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    } finally {
                        withContext(NonCancellable) {
                            mutex.withLock {
                                if (inFlight[key] === created) {
                                    inFlight.remove(key)
                                }
                            }
                        }
                    }
                }
                created = InFlightEntry(workJob = workJob, deferred = deferred, waiters = 1)
                workJob.complete()
                inFlight[key] = created
                created
            }
        }

        return try {
            entry.deferred.await()
        } finally {
            withContext(NonCancellable) {
                var shouldCancelUpstream = false
                mutex.withLock {
                    entry.waiters = (entry.waiters - 1).coerceAtLeast(0)
                    if (entry.waiters == 0 && !entry.deferred.isCompleted) {
                        if (inFlight[key] === entry) {
                            inFlight.remove(key)
                        }
                        shouldCancelUpstream = true
                    }
                }
                if (shouldCancelUpstream) {
                    entry.workJob.cancel()
                }
            }
        }
    }
}
