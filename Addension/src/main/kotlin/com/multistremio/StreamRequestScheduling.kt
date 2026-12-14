package com.multistremio

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Starts addon subtitle requests only after a playable link has been handed to CloudStream.
 * With no playable link there is no video to attach those tracks to, so subtitle calls are skipped.
 */
internal class SubtitleRequestStartGate {
    private var started = false

    fun tryStart(firstPlayableLinkEmitted: Boolean): Boolean {
        if (started || !firstPlayableLinkEmitted) return false
        started = true
        return true
    }
}

/**
 * Resolves metadata by giving the origin addon a brief head start, then querying fallback
 * metadata addons concurrently if the origin addon is slow or fails—so a hung catalog addon
 * cannot stall opening a title details screen for its full network timeout.
 */
internal object MetadataResolver {
    private const val DEFAULT_HEAD_START_MS = 450L
    private const val DEFAULT_ORIGIN_GRACE_MS = 1_200L

    private data class OriginOutcome(val meta: Meta?)

    private sealed interface LookupEvent {
        data class Origin(val meta: Meta?) : LookupEvent
        data class Alt(val index: Int, val meta: Meta?) : LookupEvent
    }

    suspend fun <T> resolve(
        origin: T?,
        alternatives: List<T>,
        otherSource: Boolean,
        maxConcurrent: Int = 8,
        headStartMs: Long = DEFAULT_HEAD_START_MS,
        originGraceMs: Long = DEFAULT_ORIGIN_GRACE_MS,
        fetch: suspend (T) -> Meta?,
    ): Meta? = coroutineScope {
        if (otherSource) {
            return@coroutineScope origin?.let { fetch(it) }
        }

        val limiter = Semaphore(maxConcurrent.coerceAtLeast(1))
        if (origin == null) {
            if (alternatives.isEmpty()) return@coroutineScope null
            val events = Channel<LookupEvent.Alt>(Channel.UNLIMITED)
            val jobs = alternatives.mapIndexed { index, addon ->
                launch {
                    val meta = limiter.withPermit { fetch(addon) }
                    events.send(LookupEvent.Alt(index, meta))
                }
            }
            var sparse: Pair<Int, Meta>? = null
            repeat(alternatives.size) {
                val event = events.receive()
                val meta = event.meta ?: return@repeat
                if (!meta.name.isNullOrBlank()) {
                    jobs.forEach { it.cancel() }
                    return@coroutineScope meta
                }
                if (sparse == null || event.index < sparse!!.first) {
                    sparse = event.index to meta
                }
            }
            return@coroutineScope sparse?.second
        }

        val startedNanos = System.nanoTime()
        val originDeferred = async { limiter.withPermit { fetch(origin) } }
        val early = if (headStartMs > 0L) {
            withTimeoutOrNull(headStartMs) { OriginOutcome(originDeferred.await()) }
        } else null

        if (early != null && !early.meta?.name.isNullOrBlank()) {
            return@coroutineScope early.meta
        }
        if (alternatives.isEmpty()) {
            return@coroutineScope if (early != null) early.meta else originDeferred.await()
        }

        val events = Channel<LookupEvent>(Channel.UNLIMITED)
        val fallbackJobs = alternatives.mapIndexed { index, addon ->
            launch {
                val meta = limiter.withPermit { fetch(addon) }
                events.send(LookupEvent.Alt(index, meta))
            }
        }
        val originWatcher = if (early == null) {
            launch { events.send(LookupEvent.Origin(originDeferred.await())) }
        } else null

        var originDone = early != null
        var originMeta = early?.meta
        var pendingEvents = alternatives.size + if (early == null) 1 else 0
        var namedFallback: Pair<Int, Meta>? = null
        var sparseFallback: Pair<Int, Meta>? = null

        fun cancelAll() {
            originDeferred.cancel()
            originWatcher?.cancel()
            fallbackJobs.forEach { it.cancel() }
        }

        while (pendingEvents > 0) {
            val event = if (!originDone && namedFallback != null) {
                val elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L
                val remainingGraceMs = (originGraceMs - elapsedMs).coerceAtLeast(0L)
                if (remainingGraceMs == 0L) {
                    cancelAll()
                    return@coroutineScope namedFallback!!.second
                }
                withTimeoutOrNull(remainingGraceMs) { events.receive() } ?: run {
                    cancelAll()
                    return@coroutineScope namedFallback!!.second
                }
            } else {
                events.receive()
            }

            pendingEvents--
            when (event) {
                is LookupEvent.Origin -> {
                    originDone = true
                    originMeta = event.meta
                    if (!event.meta?.name.isNullOrBlank()) {
                        cancelAll()
                        return@coroutineScope event.meta
                    }
                    namedFallback?.let {
                        cancelAll()
                        return@coroutineScope it.second
                    }
                }
                is LookupEvent.Alt -> {
                    val meta = event.meta ?: continue
                    if (!meta.name.isNullOrBlank()) {
                        if (namedFallback == null || event.index < namedFallback!!.first) {
                            namedFallback = event.index to meta
                        }
                        if (originDone) {
                            cancelAll()
                            return@coroutineScope namedFallback!!.second
                        }
                        val elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L
                        if (elapsedMs >= originGraceMs) {
                            cancelAll()
                            return@coroutineScope namedFallback!!.second
                        }
                    } else if (sparseFallback == null || event.index < sparseFallback!!.first) {
                        sparseFallback = event.index to meta
                    }
                }
            }
        }

        return@coroutineScope originMeta ?: sparseFallback?.second
    }
}
