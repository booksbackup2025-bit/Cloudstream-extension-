package com.multistremio

import com.lagradost.cloudstream3.app
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.cancellation.CancellationException

/** Talks to Stremio addons over HTTP. Every call isolates failures so one bad addon never breaks the rest. */
object StremioClient {
    // Enforce the cap from Content-Length when available and again while streaming the body.
    private const val MAX_RESPONSE_BYTES = 2L * 1024L * 1024L

    internal data class FetchResult(
        val body: String?,
        val status: String,
        val httpCode: Int? = null,
        val errorType: String? = null,
    )

    internal fun isRetryableFailure(status: String, httpCode: Int? = null): Boolean = when (status) {
        "TIMEOUT", "CONNECTION_ERROR", "NETWORK_ERROR" -> true
        "HTTP_ERROR" -> httpCode == null || httpCode == 408 || httpCode == 429 || httpCode in 500..599
        else -> false
    }

    internal suspend fun executeWithRetry(
        retryOnce: Boolean,
        attempt: suspend () -> FetchResult,
    ): FetchResult {
        val first = attempt()
        if (!retryOnce || !isRetryableFailure(first.status, first.httpCode)) return first
        return attempt()
    }

    private suspend fun fetch(url: String, timeoutSec: Int? = null, retryOnce: Boolean = false): FetchResult =
        executeWithRetry(retryOnce) { fetchAttempt(url, timeoutSec) }

    private suspend fun fetchAttempt(url: String, timeoutSec: Int? = null): FetchResult =
        try {
            val timeout = timeoutSec ?: Config.snapshot().timeoutSec
            val res = app.get(url, timeout = timeout.coerceIn(5, 180).toLong())
            try {
                val contentLength = res.size
                val httpCode = res.okhttpResponse.code
                when {
                    !res.isSuccessful -> FetchResult(null, "HTTP_ERROR", httpCode = httpCode)
                    // NiceHttp exposes Content-Length without consuming the response body. Avoid
                    // materializing large payloads when the server provides this header.
                    contentLength != null && contentLength > MAX_RESPONSE_BYTES -> FetchResult(null, "BODY_TOO_LARGE")
                    else -> {
                        val body = res.body.byteStream().use { input ->
                            readBoundedUtf8(input, MAX_RESPONSE_BYTES)
                        } ?: return FetchResult(null, "BODY_TOO_LARGE")
                        if (body.isBlank()) FetchResult(body, "EMPTY_BODY")
                        else FetchResult(body, "RECEIVED")
                    }
                }
            } finally {
                // Also close responses rejected before the bounded reader consumes their body.
                runCatching { res.okhttpResponse.close() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            classifyFailure(e)
        }

    /**
     * HTTP wrappers sometimes nest the actual socket/TLS error inside a generic IOException.
     * Inspect a bounded cause chain so diagnostics identify the root transport failure without
     * recording exception messages, request URLs or credentials.
     */
    private fun classifyFailure(error: Exception): FetchResult {
        val causes = generateSequence(error as Throwable?) { it.cause }.take(8).toList()
        val cause = causes.firstOrNull {
            it is InterruptedIOException ||
                it is UnknownHostException ||
                it is SSLException ||
                it is ConnectException
        }
        val status = when (cause) {
            is InterruptedIOException -> "TIMEOUT"
            is UnknownHostException -> "DNS_ERROR"
            is SSLException -> "TLS_ERROR"
            is ConnectException -> "CONNECTION_ERROR"
            else -> "NETWORK_ERROR"
        }
        return FetchResult(
            null,
            status,
            errorType = (cause ?: error).javaClass.simpleName,
        )
    }

    internal data class CatalogPageResult(
        val items: List<Meta>,
        val failed: Boolean,
    )

    suspend fun catalog(
        addon: AddonConfig,
        type: String,
        catalogId: String,
        extra: String?,
        timeoutSec: Int? = addon.timeoutSec,
        retryOnce: Boolean = false,
    ): List<Meta> = catalogWithFetcher(addon, type, catalogId, extra) { url ->
        fetch(url, timeoutSec, retryOnce)
    }

    internal suspend fun catalogDetailed(
        addon: AddonConfig,
        type: String,
        catalogId: String,
        extra: String?,
        timeoutSec: Int? = addon.timeoutSec,
        retryOnce: Boolean = false,
    ): CatalogPageResult = catalogDetailedWithFetcher(addon, type, catalogId, extra) { url ->
        fetch(url, timeoutSec, retryOnce)
    }

    internal suspend fun catalogWithFetcher(
        addon: AddonConfig,
        type: String,
        catalogId: String,
        extra: String?,
        fetcher: suspend (String) -> FetchResult,
    ): List<Meta> = catalogDetailedWithFetcher(addon, type, catalogId, extra, fetcher).items

    internal suspend fun catalogDetailedWithFetcher(
        addon: AddonConfig,
        type: String,
        catalogId: String,
        extra: String?,
        fetcher: suspend (String) -> FetchResult,
    ): CatalogPageResult {
        val key = StremioResponseCache.key(addon, "catalog", type, catalogId, extra)
        StremioResponseCache.getCatalog(key)?.let { return CatalogPageResult(it, failed = false) }
        val breakerKey = AddonCircuitBreaker.key(addon, "catalog")
        var fetchFailed = false
        val items = StremioResponseCache.singleFlightCatalog(key) {
            StremioResponseCache.getCatalog(key)?.let { return@singleFlightCatalog it }
            if (!AddonCircuitBreaker.tryAcquire(breakerKey)) {
                fetchFailed = true
                return@singleFlightCatalog emptyList()
            }
            var recordedOutcome = false
            try {
                val response = fetcher(Urls.resource(addon.url, "catalog", type, catalogId, extra))
                AddonCircuitBreaker.recordOutcome(breakerKey, response.status, response.httpCode)
                recordedOutcome = true
                val parsed = if (response.body == null) {
                    ArrayParseResult<Meta>(emptyList(), response.status)
                } else {
                    Json.parseArrayDetailed<Meta>(response.body, "metas")
                }
                if (response.status == "RECEIVED" && parsed.status in CACHEABLE_PARSE_STATUSES) {
                    StremioResponseCache.putCatalog(key, parsed.items)
                } else if (response.status != "RECEIVED" && response.status != "EMPTY_BODY") {
                    fetchFailed = true
                }
                parsed.items
            } finally {
                if (!recordedOutcome) AddonCircuitBreaker.releaseProbe(breakerKey)
            }
        }
        return CatalogPageResult(items, failed = fetchFailed && items.isEmpty() && StremioResponseCache.getCatalog(key) == null)
    }

    private val CACHEABLE_PARSE_STATUSES = setOf("OK", "PARTIAL", "EMPTY")

    suspend fun meta(
        addon: AddonConfig,
        type: String,
        id: String,
        timeoutSec: Int? = addon.timeoutSec,
        retryOnce: Boolean = false,
    ): Meta? = metaWithFetcher(addon, type, id) { url ->
        fetch(url, timeoutSec, retryOnce)
    }

    internal suspend fun metaWithFetcher(
        addon: AddonConfig,
        type: String,
        id: String,
        fetcher: suspend (String) -> FetchResult,
    ): Meta? {
        val key = StremioResponseCache.key(addon, "meta", type, id)
        StremioResponseCache.getMeta(key)?.let { return it }
        val breakerKey = AddonCircuitBreaker.key(addon, "meta")
        return StremioResponseCache.singleFlightMeta(key) {
            StremioResponseCache.getMeta(key)?.let { return@singleFlightMeta it }
            if (!AddonCircuitBreaker.tryAcquire(breakerKey)) return@singleFlightMeta null
            var recordedOutcome = false
            try {
                val response = fetcher(Urls.resource(addon.url, "meta", type, id))
                AddonCircuitBreaker.recordOutcome(breakerKey, response.status, response.httpCode)
                recordedOutcome = true
                val parsed = Json.parse<MetaResponse>(response.body)?.meta
                if (response.status == "RECEIVED" && parsed != null && (!parsed.name.isNullOrBlank() || !parsed.videos.isNullOrEmpty())) {
                    StremioResponseCache.putMeta(key, parsed)
                }
                parsed
            } finally {
                if (!recordedOutcome) AddonCircuitBreaker.releaseProbe(breakerKey)
            }
        }
    }

    suspend fun streams(
        addon: AddonConfig,
        type: String,
        id: String,
        diagnosticRunId: Long? = null,
        queueWaitMs: Long = 0L,
        timeoutSec: Int? = addon.timeoutSec,
        retryOnce: Boolean = false,
        bypassCache: Boolean = false,
    ): List<RawStream> = streamsWithFetcher(
        addon, type, id, diagnosticRunId, queueWaitMs, bypassCache,
    ) { url -> fetch(url, timeoutSec, retryOnce) }

    internal suspend fun streamsWithFetcher(
        addon: AddonConfig,
        type: String,
        id: String,
        diagnosticRunId: Long? = null,
        queueWaitMs: Long = 0L,
        bypassCache: Boolean = false,
        fetcher: suspend (String) -> FetchResult,
    ): List<RawStream> {
        val key = StremioResponseCache.key(addon, "stream", type, id)
        if (!bypassCache) {
            val cached = StremioResponseCache.getStreams(key)
            if (cached != null) {
                if (diagnosticRunId != null) {
                    StreamDiagnostics.markFirstStreamRequestCompleted(diagnosticRunId)
                }
                StreamDiagnostics.record(
                    diagnosticRunId, addon.name, "Streams",
                    0L, "CACHED", cached.items.size,
                    queueWaitMs = queueWaitMs,
                )
                return cached.items
            }
        }

        val breakerKey = AddonCircuitBreaker.key(addon, "stream")
        val started = System.nanoTime()
        var responseStatus: String? = null
        var httpCode: Int? = null
        var errorType: String? = null
        val fetchBlock: suspend () -> ArrayParseResult<RawStream> = {
            if (!bypassCache && !AddonCircuitBreaker.tryAcquire(breakerKey)) {
                ArrayParseResult(emptyList(), "CIRCUIT_OPEN")
            } else {
                var recordedOutcome = false
                try {
                    val response = fetcher(Urls.resource(addon.url, "stream", type, id))
                    AddonCircuitBreaker.recordOutcome(breakerKey, response.status, response.httpCode)
                    recordedOutcome = true
                    responseStatus = response.status
                    httpCode = response.httpCode
                    errorType = response.errorType
                    val result = if (response.body == null) ArrayParseResult<RawStream>(emptyList(), response.status)
                    else Json.parseArrayDetailed<RawStream>(response.body, "streams")
                    if (response.status == "RECEIVED" && result.status in CACHEABLE_PARSE_STATUSES) {
                        StremioResponseCache.putStreams(key, result)
                    }
                    result
                } finally {
                    if (!recordedOutcome) AddonCircuitBreaker.releaseProbe(breakerKey)
                }
            }
        }
        val parsed = if (bypassCache) {
            fetchBlock()
        } else {
            StremioResponseCache.singleFlightStreams(key) {
                StremioResponseCache.getStreams(key)?.let { return@singleFlightStreams it }
                fetchBlock()
            }
        }
        val resolvedStatus = when {
            responseStatus != null -> parsed.status
            parsed.status == "CIRCUIT_OPEN" -> "CIRCUIT_OPEN"
            parsed.status !in CACHEABLE_PARSE_STATUSES && StremioResponseCache.getStreams(key) == null -> parsed.status
            else -> "CACHED"
        }
        if (diagnosticRunId != null) {
            StreamDiagnostics.markFirstStreamRequestCompleted(diagnosticRunId)
        }
        StreamDiagnostics.record(
            diagnosticRunId, addon.name, "Streams",
            (System.nanoTime() - started) / 1_000_000L,
            resolvedStatus,
            parsed.items.size,
            queueWaitMs = queueWaitMs,
            httpCode = httpCode,
            errorType = errorType,
        )
        return parsed.items
    }

    suspend fun subtitles(
        addon: AddonConfig,
        type: String,
        id: String,
        diagnosticRunId: Long? = null,
        queueWaitMs: Long = 0L,
        timeoutSec: Int? = addon.timeoutSec,
        retryOnce: Boolean = false,
    ): List<RawSubtitle> = subtitlesWithFetcher(addon, type, id, diagnosticRunId, queueWaitMs) { url ->
        fetch(url, timeoutSec, retryOnce)
    }

    internal suspend fun subtitlesWithFetcher(
        addon: AddonConfig,
        type: String,
        id: String,
        diagnosticRunId: Long? = null,
        queueWaitMs: Long = 0L,
        fetcher: suspend (String) -> FetchResult,
    ): List<RawSubtitle> {
        val key = StremioResponseCache.key(addon, "subtitles", type, id)
        val cached = StremioResponseCache.getSubtitles(key)
        if (cached != null) {
            StreamDiagnostics.record(
                diagnosticRunId, addon.name, "Subtitles",
                0L, "CACHED", cached.items.size,
                queueWaitMs = queueWaitMs,
            )
            return cached.items
        }

        val breakerKey = AddonCircuitBreaker.key(addon, "subtitles")
        val started = System.nanoTime()
        var responseStatus: String? = null
        var httpCode: Int? = null
        var errorType: String? = null
        val parsed = StremioResponseCache.singleFlightSubtitles(key) {
            StremioResponseCache.getSubtitles(key)?.let { return@singleFlightSubtitles it }
            if (!AddonCircuitBreaker.tryAcquire(breakerKey)) {
                return@singleFlightSubtitles ArrayParseResult(emptyList(), "CIRCUIT_OPEN")
            }
            var recordedOutcome = false
            try {
                val response = fetcher(Urls.resource(addon.url, "subtitles", type, id))
                AddonCircuitBreaker.recordOutcome(breakerKey, response.status, response.httpCode)
                recordedOutcome = true
                responseStatus = response.status
                httpCode = response.httpCode
                errorType = response.errorType
                val result = if (response.body == null) {
                    ArrayParseResult<RawSubtitle>(emptyList(), response.status)
                } else {
                    Json.parseArrayDetailed<RawSubtitle>(response.body, "subtitles")
                }
                if (response.status == "RECEIVED" && result.status in CACHEABLE_PARSE_STATUSES) {
                    StremioResponseCache.putSubtitles(key, result)
                }
                result
            } finally {
                if (!recordedOutcome) AddonCircuitBreaker.releaseProbe(breakerKey)
            }
        }
        val resolvedStatus = when {
            responseStatus != null -> parsed.status
            parsed.status == "CIRCUIT_OPEN" -> "CIRCUIT_OPEN"
            parsed.status !in CACHEABLE_PARSE_STATUSES && StremioResponseCache.getSubtitles(key) == null -> parsed.status
            else -> "CACHED"
        }
        StreamDiagnostics.record(
            diagnosticRunId, addon.name, "Subtitles",
            (System.nanoTime() - started) / 1_000_000L,
            resolvedStatus,
            parsed.items.size,
            queueWaitMs = queueWaitMs,
            httpCode = httpCode,
            errorType = errorType,
        )
        return parsed.items
    }
}


/**
 * Reads UTF-8 response bytes without ever buffering more than [maxBytes].
 * Returns null as soon as the body crosses the limit, including chunked/unknown-length bodies.
 * The caller owns and closes [input].
 */
internal fun readBoundedUtf8(input: InputStream, maxBytes: Long): String? {
    val limit = maxBytes.coerceAtLeast(0L)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    var totalBytes = 0L

    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) continue

        if (count.toLong() > limit - totalBytes) return null
        totalBytes += count
        output.write(buffer, 0, count)
    }

    // JSON addons should send UTF-8. Remove an optional UTF-8 BOM just as text readers do.
    return String(output.toByteArray(), Charsets.UTF_8).removePrefix("\uFEFF")
}
