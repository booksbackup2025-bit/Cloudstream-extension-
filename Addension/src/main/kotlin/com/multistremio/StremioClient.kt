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

    private data class FetchResult(
        val body: String?,
        val status: String,
        val httpCode: Int? = null,
        val errorType: String? = null,
    )

    private suspend fun fetch(url: String, timeoutSec: Int? = null, retryOnce: Boolean = false): FetchResult {
        val first = fetchAttempt(url, timeoutSec)
        if (!retryOnce || first.status == "RECEIVED") return first
        return fetchAttempt(url, timeoutSec)
    }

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

    suspend fun catalog(addon: AddonConfig, type: String, catalogId: String, extra: String?, timeoutSec: Int? = addon.timeoutSec, retryOnce: Boolean = false): List<Meta> {
        val response = fetch(Urls.resource(addon.url, "catalog", type, catalogId, extra), timeoutSec, retryOnce)
        return Json.parseArray<Meta>(response.body, "metas")
    }

    private val CACHEABLE_PARSE_STATUSES = setOf("OK", "PARTIAL", "EMPTY")

    suspend fun meta(addon: AddonConfig, type: String, id: String, timeoutSec: Int? = addon.timeoutSec, retryOnce: Boolean = false): Meta? {
        val key = StremioResponseCache.key(addon, "meta", type, id)
        StremioResponseCache.getMeta(key)?.let { return it }
        return StremioResponseCache.singleFlightMeta(key) {
            StremioResponseCache.getMeta(key)?.let { return@singleFlightMeta it }
            val response = fetch(Urls.resource(addon.url, "meta", type, id), timeoutSec, retryOnce)
            val parsed = Json.parse<MetaResponse>(response.body)?.meta
            if (response.status == "RECEIVED" && parsed != null && (!parsed.name.isNullOrBlank() || !parsed.videos.isNullOrEmpty())) {
                StremioResponseCache.putMeta(key, parsed)
            }
            parsed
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
    ): List<RawStream> {
        val key = StremioResponseCache.key(addon, "stream", type, id)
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

        val started = System.nanoTime()
        var responseStatus: String? = null
        var httpCode: Int? = null
        var errorType: String? = null
        val parsed = StremioResponseCache.singleFlightStreams(key) {
            StremioResponseCache.getStreams(key)?.let { return@singleFlightStreams it }
            val response = fetch(Urls.resource(addon.url, "stream", type, id), timeoutSec, retryOnce)
            responseStatus = response.status
            httpCode = response.httpCode
            errorType = response.errorType
            val result = if (response.body == null) ArrayParseResult<RawStream>(emptyList(), response.status)
                else Json.parseArrayDetailed<RawStream>(response.body, "streams")
            if (response.status == "RECEIVED" && result.status in CACHEABLE_PARSE_STATUSES) {
                StremioResponseCache.putStreams(key, result)
            }
            result
        }
        if (diagnosticRunId != null) {
            StreamDiagnostics.markFirstStreamRequestCompleted(diagnosticRunId)
        }
        StreamDiagnostics.record(
            diagnosticRunId, addon.name, "Streams",
            (System.nanoTime() - started) / 1_000_000L,
            if (responseStatus == null) "CACHED" else parsed.status,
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
    ): List<RawSubtitle> {
        val started = System.nanoTime()
        val response = fetch(Urls.resource(addon.url, "subtitles", type, id), timeoutSec, retryOnce)
        val parsed = if (response.body == null) ArrayParseResult<RawSubtitle>(emptyList(), response.status)
            else Json.parseArrayDetailed<RawSubtitle>(response.body, "subtitles")
        StreamDiagnostics.record(
            diagnosticRunId, addon.name, "Subtitles",
            (System.nanoTime() - started) / 1_000_000L, parsed.status, parsed.items.size,
            queueWaitMs = queueWaitMs,
            httpCode = response.httpCode,
            errorType = response.errorType,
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
