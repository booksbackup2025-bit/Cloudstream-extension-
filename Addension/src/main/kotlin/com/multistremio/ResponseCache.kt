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
    private const val CATALOG_TTL_MS = 3L * 60_000L
    private const val SUBTITLE_TTL_MS = 5L * 60_000L

    private val streamCache = TtlLruCache<String, ArrayParseResult<RawStream>>(
        maxEntries = 64,
        ttlMs = STREAM_TTL_MS,
    )
    private val metaCache = TtlLruCache<String, Meta>(
        maxEntries = 128,
        ttlMs = META_TTL_MS,
    )
    private val catalogCache = TtlLruCache<String, List<Meta>>(
        maxEntries = 96,
        ttlMs = CATALOG_TTL_MS,
    )
    private val subtitleCache = TtlLruCache<String, ArrayParseResult<RawSubtitle>>(
        maxEntries = 128,
        ttlMs = SUBTITLE_TTL_MS,
    )
    private val streamFlight = SingleFlight<String, ArrayParseResult<RawStream>>()
    private val metaFlight = SingleFlight<String, Meta?>()
    private val catalogFlight = SingleFlight<String, List<Meta>>()
    private val subtitleFlight = SingleFlight<String, ArrayParseResult<RawSubtitle>>()

    fun key(
        addon: AddonConfig,
        resource: String,
        type: String,
        id: String,
        extra: String? = null,
    ): String {
        val extraPart = extra?.takeIf { it.isNotBlank() }?.let { ":${Hashing.sha256(it).take(16)}" }.orEmpty()
        return "${addon.id}:${Hashing.sha256(addon.url).take(16)}:$resource:$type:$id$extraPart"
    }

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

    fun getCatalog(key: String): List<Meta>? = catalogCache.get(key)

    fun putCatalog(key: String, items: List<Meta>) {
        catalogCache.put(key, items.toList())
    }

    suspend fun singleFlightCatalog(
        key: String,
        fetch: suspend () -> List<Meta>,
    ): List<Meta> = catalogFlight.getOrFetch(key, fetch)

    fun getSubtitles(key: String): ArrayParseResult<RawSubtitle>? = subtitleCache.get(key)

    fun putSubtitles(key: String, result: ArrayParseResult<RawSubtitle>) {
        subtitleCache.put(key, ArrayParseResult(result.items.toList(), result.status))
    }

    suspend fun singleFlightSubtitles(
        key: String,
        fetch: suspend () -> ArrayParseResult<RawSubtitle>,
    ): ArrayParseResult<RawSubtitle> = subtitleFlight.getOrFetch(key, fetch)

    fun addonPrefix(addon: AddonConfig): String =
        "${addon.id}:${Hashing.sha256(addon.url).take(16)}:"

    fun clearAddon(addon: AddonConfig) {
        val prefix = addonPrefix(addon)
        streamCache.removeWhere { it.startsWith(prefix) }
        metaCache.removeWhere { it.startsWith(prefix) }
        catalogCache.removeWhere { it.startsWith(prefix) }
        subtitleCache.removeWhere { it.startsWith(prefix) }
    }

    fun clear() {
        streamCache.clear()
        metaCache.clear()
        catalogCache.clear()
        subtitleCache.clear()
    }
}

/**
 * In-memory per-endpoint circuit breaker so repeatedly failing or timing-out addons are skipped
 * temporarily instead of stalling every catalog, search, metadata, or stream lookup for the full timeout.
 */
internal class CircuitBreaker(
    private val failureThreshold: Int = 2,
    private val cooldownMs: Long = 60_000L,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class EndpointState(
        var consecutiveFailures: Int = 0,
        var openUntilMs: Long = 0L,
        var probeInFlight: Boolean = false,
    )

    private val endpoints = HashMap<String, EndpointState>()

    @Synchronized
    fun tryAcquire(key: String): Boolean {
        val state = endpoints[key] ?: return true
        val now = clockMs()
        if (state.openUntilMs <= 0L) return true
        if (now < state.openUntilMs) return false
        if (state.probeInFlight) return false
        state.probeInFlight = true
        return true
    }

    @Synchronized
    fun recordSuccess(key: String) {
        endpoints.remove(key)
    }

    @Synchronized
    fun recordFailure(key: String, tripsBreaker: Boolean) {
        val state = endpoints.getOrPut(key) { EndpointState() }
        state.probeInFlight = false
        if (!tripsBreaker) {
            state.openUntilMs = 0L
            return
        }
        state.consecutiveFailures++
        if (state.consecutiveFailures >= failureThreshold) {
            state.openUntilMs = clockMs() + cooldownMs
        }
    }

    @Synchronized
    fun releaseProbeWithoutOutcome(key: String) {
        endpoints[key]?.probeInFlight = false
    }

    @Synchronized
    fun isOpen(key: String): Boolean {
        val state = endpoints[key] ?: return false
        return state.openUntilMs > clockMs()
    }

    @Synchronized
    fun removeByPrefix(prefix: String) {
        val iterator = endpoints.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().key.startsWith(prefix)) iterator.remove()
        }
    }

    @Synchronized
    fun clear() {
        endpoints.clear()
    }
}

internal object AddonCircuitBreaker {
    private val breaker = CircuitBreaker()

    fun key(addon: AddonConfig, resource: String): String =
        StremioResponseCache.key(addon, resource, "*", "*")

    fun isTripStatus(status: String, httpCode: Int? = null): Boolean = when (status) {
        "TIMEOUT", "DNS_ERROR", "TLS_ERROR", "CONNECTION_ERROR", "NETWORK_ERROR" -> true
        "HTTP_ERROR" -> httpCode == null || httpCode == 408 || httpCode == 429 || httpCode in 500..599
        else -> false
    }

    fun tryAcquire(key: String): Boolean = breaker.tryAcquire(key)

    fun recordOutcome(key: String, status: String, httpCode: Int? = null) {
        when (status) {
            "RECEIVED", "EMPTY_BODY" -> breaker.recordSuccess(key)
            else -> breaker.recordFailure(key, isTripStatus(status, httpCode))
        }
    }

    fun releaseProbe(key: String) = breaker.releaseProbeWithoutOutcome(key)

    fun clearAddon(addon: AddonConfig) = breaker.removeByPrefix(StremioResponseCache.addonPrefix(addon))

    fun clear() = breaker.clear()
}

