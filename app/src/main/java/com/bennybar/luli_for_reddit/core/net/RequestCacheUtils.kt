package com.bennybar.luli_for_reddit.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * Single-flight coroutine request coalescer.
 * Deduplicates concurrent in-flight network requests sharing the same key so multiple UI
 * observers share one network round-trip.
 */
class RequestCoalescer<K, V> {
    private val mutex = Mutex()
    private val inFlight = HashMap<K, CompletableDeferred<Result<V>>>()

    suspend fun run(key: K, block: suspend () -> Result<V>): Result<V> {
        val existing: CompletableDeferred<Result<V>>?
        val created: CompletableDeferred<Result<V>>?
        mutex.withLock {
            val current = inFlight[key]
            if (current != null && !current.isCompleted) {
                existing = current
                created = null
            } else {
                val d = CompletableDeferred<Result<V>>()
                inFlight[key] = d
                existing = null
                created = d
            }
        }
        if (existing != null) return existing.await()

        val deferred = created!!
        return try {
            val res = block()
            deferred.complete(res)
            res
        } catch (ce: CancellationException) {
            deferred.cancel(ce)
            throw ce
        } catch (t: Throwable) {
            val failure = Result.failure<V>(t)
            deferred.complete(failure)
            failure
        } finally {
            mutex.withLock {
                if (inFlight[key] === deferred) inFlight.remove(key)
            }
        }
    }
}
