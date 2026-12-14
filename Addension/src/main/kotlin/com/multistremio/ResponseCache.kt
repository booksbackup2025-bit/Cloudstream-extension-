package com.multistremio

import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Bounded in-memory LRU cache with per-entry expiration.
 * Thread-safe and Android-free so it can be tested directly on the JVM.
 */
internal class TtlLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMs: Long,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class Entry<V>(
        val value: V,
        val storedAtMs: Long,
    )

    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > maxEntries.coerceAtLeast(1)
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        val ageMs = clockMs() - entry.storedAtMs
        if (ageMs < 0L || ageMs > ttlMs) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        if (maxEntries <= 0 || ttlMs <= 0L) return
        entries[key] = Entry(value, clockMs())
    }

    @Synchronized
    fun removeWhere(predicate: (K) -> Boolean) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            if (predicate(iterator.next().key)) iterator.remove()
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size
}

/**
 * Coalesces identical concurrent network requests so two simultaneous callers share one HTTP call.
 * If the owning caller is cancelled while another waiter is still active, the active waiter
 * falls through and performs its own fetch.
 */
internal class SingleFlight<K : Any, V> {
    private val inFlight = ConcurrentHashMap<K, CompletableDeferred<V>>()

    suspend fun getOrFetch(key: K, fetch: suspend () -> V): V {
        while (true) {
            currentCoroutineContext().ensureActive()
            val existing = inFlight[key]
            if (existing != null) {
                try {
                    return existing.await()
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    // The owning coroutine was cancelled independently; retry as owner.
                    continue
                }
            }

            val created = CompletableDeferred<V>()
            if (inFlight.putIfAbsent(key, created) != null) continue

            try {
                val value = fetch()
                inFlight.remove(key, created)
                created.complete(value)
                return value
            } catch (t: Throwable) {
                inFlight.remove(key, created)
                created.completeExceptionally(t)
                throw t
            } finally {
                inFlight.remove(key, created)
            }
        }
    }
}

/**
 * Short-lived, credential-safe memory cache for Stremio stream and metadata lookups.
 * Stores pre-filter parsed items in memory only so reopening a title or switching profiles
 * avoids repeating identical network calls without caching private URLs on disk.
 */
internal object StremioResponseCache {
    private const val STREAM_TTL_MS = 2L * 60_000L
    private const val META_TTL_MS = 10L * 60_000L

    private val streamCache = TtlLruCache<String, ArrayParseResult<RawStream>>(
        maxEntries = 64,
        ttlMs = STREAM_TTL_MS,
    )
    private val metaCache = TtlLruCache<String, Meta>(
        maxEntries = 128,
        ttlMs = META_TTL_MS,
    )
    private val streamFlight = SingleFlight<String, ArrayParseResult<RawStream>>()
    private val metaFlight = SingleFlight<String, Meta?>()

    fun key(addon: AddonConfig, resource: String, type: String, id: String): String =
        "${addon.id}:${Hashing.sha256(addon.url).take(16)}:$resource:$type:$id"

    fun getStreams(key: String): ArrayParseResult<RawStream>? = streamCache.get(key)

    fun putStreams(key: String, result: ArrayParseResult<RawStream>) {
        streamCache.put(key, ArrayParseResult(result.items.toList(), result.status))
    }

    suspend fun singleFlightStreams(
        key: String,
        fetch: suspend () -> ArrayParseResult<RawStream>,
    ): ArrayParseResult<RawStream> = streamFlight.getOrFetch(key, fetch)

    fun getMeta(key: String): Meta? = metaCache.get(key)

    fun putMeta(key: String, meta: Meta) {
        metaCache.put(key, meta)
    }

    suspend fun singleFlightMeta(
        key: String,
        fetch: suspend () -> Meta?,
    ): Meta? = metaFlight.getOrFetch(key, fetch)

    fun clear() {
        streamCache.clear()
        metaCache.clear()
    }
}
