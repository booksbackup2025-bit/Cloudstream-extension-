package com.multistremio

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class StreamOptimizationTest {
    @After
    fun clearDiagnostics() {
        StreamDiagnostics.clearForTests()
    }

    @Test
    fun ttlLruCacheExpiresEntriesAndEvictsLeastRecentlyUsed() {
        var now = 1_000L
        val cache = TtlLruCache<String, String>(maxEntries = 2, ttlMs = 500L) { now }

        cache.put("a", "alpha")
        cache.put("b", "beta")
        // Touch "a" so "b" becomes least recently used.
        assertEquals("alpha", cache.get("a"))

        cache.put("c", "gamma")
        assertNull(cache.get("b"))
        assertEquals("alpha", cache.get("a"))
        assertEquals("gamma", cache.get("c"))

        now += 501L
        assertNull(cache.get("a"))
        assertNull(cache.get("c"))
        assertEquals(0, cache.size())
    }

    @Test
    fun singleFlightCoalescesConcurrentIdenticalRequests() = runBlocking {
        val singleFlight = SingleFlight<String, String>()
        val calls = AtomicInteger(0)

        val results = (0 until 5).map {
            async {
                singleFlight.getOrFetch("same-key") {
                    calls.incrementAndGet()
                    delay(60L)
                    "shared-response"
                }
            }
        }.awaitAll()

        assertEquals(1, calls.get())
        assertTrue(results.all { it == "shared-response" })
    }

    @Test
    fun responseCacheKeyDoesNotExposeRawAddonUrlOrCredentials() {
        val secretUrl = "https://private.addon.example/token=super-secret-key-123"
        val addon = AddonConfig(id = "addon-1", url = secretUrl, name = "Private")
        val key = StremioResponseCache.key(addon, "stream", "movie", "tt1234567")

        assertFalse(key.contains("super-secret-key-123"))
        assertFalse(key.contains("private.addon.example"))
    }

    @Test
    fun metadataResolverSkipsFallbacksWhenOriginRespondsQuickly() = runBlocking {
        val fallbackCalls = AtomicInteger(0)
        val result = MetadataResolver.resolve(
            origin = "origin",
            alternatives = listOf("alt-1", "alt-2"),
            otherSource = false,
            headStartMs = 200L,
            originGraceMs = 500L,
        ) { source ->
            if (source == "origin") {
                delay(20L)
                Meta(id = "tt1", type = "movie", name = "Fast Origin")
            } else {
                fallbackCalls.incrementAndGet()
                Meta(id = "tt1", type = "movie", name = "Fallback")
            }
        }

        assertEquals("Fast Origin", result?.name)
        assertEquals(0, fallbackCalls.get())
    }

    @Test
    fun metadataResolverReturnsFallbackWithoutWaitingForHungOrigin() = runBlocking {
        val started = System.nanoTime()
        val result = MetadataResolver.resolve(
            origin = "hung-origin",
            alternatives = listOf("fast-cinemeta"),
            otherSource = false,
            headStartMs = 40L,
            originGraceMs = 120L,
        ) { source ->
            if (source == "hung-origin") {
                delay(5_000L)
                Meta(id = "tt1", type = "movie", name = "Too Late")
            } else {
                delay(20L)
                Meta(id = "tt1", type = "movie", name = "Cinemeta")
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L

        assertEquals("Cinemeta", result?.name)
        assertTrue("Hung origin should not stall metadata resolution ($elapsedMs ms)", elapsedMs < 1_000L)
    }

    @Test
    fun metadataResolverLetsSlightlySlowOriginWinWithinGraceWindow() = runBlocking {
        val result = MetadataResolver.resolve(
            origin = "origin",
            alternatives = listOf("fast-fallback"),
            otherSource = false,
            headStartMs = 30L,
            originGraceMs = 350L,
        ) { source ->
            if (source == "origin") {
                delay(90L)
                Meta(id = "tt1", type = "movie", name = "Origin Won")
            } else {
                delay(15L)
                Meta(id = "tt1", type = "movie", name = "Fallback")
            }
        }

        assertNotNull(result)
        assertEquals("Origin Won", result?.name)
    }

    @Test
    fun metadataResolverKeepsOtherSourceRowsOriginOnly() = runBlocking {
        val fallbackCalls = AtomicInteger(0)
        val result = MetadataResolver.resolve(
            origin = "origin",
            alternatives = listOf("alt-1"),
            otherSource = true,
            headStartMs = 30L,
            originGraceMs = 100L,
        ) { source ->
            if (source == "origin") {
                null
            } else {
                fallbackCalls.incrementAndGet()
                Meta(id = "tt1", type = "movie", name = "Unrelated")
            }
        }

        assertNull(result)
        assertEquals(0, fallbackCalls.get())
    }

    @Test
    fun retryPolicySkipsPermanentFailuresAndRetriesTransientOnes() = runBlocking {
        for (code in listOf(400, 401, 403, 404, 410, 422, 451)) {
            assertFalse(
                "HTTP $code should not be retried",
                StremioClient.isRetryableFailure("HTTP_ERROR", code),
            )
            val attempts = AtomicInteger(0)
            val result = StremioClient.executeWithRetry(retryOnce = true) {
                attempts.incrementAndGet()
                StremioClient.FetchResult(null, "HTTP_ERROR", httpCode = code)
            }
            assertEquals(1, attempts.get())
            assertEquals(code, result.httpCode)
        }

        for (status in listOf("RECEIVED", "EMPTY_BODY", "BODY_TOO_LARGE", "DNS_ERROR", "TLS_ERROR")) {
            assertFalse(
                "$status should not be retried",
                StremioClient.isRetryableFailure(status, null),
            )
            val attempts = AtomicInteger(0)
            StremioClient.executeWithRetry(retryOnce = true) {
                attempts.incrementAndGet()
                StremioClient.FetchResult(null, status)
            }
            assertEquals(1, attempts.get())
        }

        for (code in listOf(408, 429, 500, 502, 503, 504)) {
            assertTrue(
                "HTTP $code should be retried",
                StremioClient.isRetryableFailure("HTTP_ERROR", code),
            )
            val attempts = AtomicInteger(0)
            val result = StremioClient.executeWithRetry(retryOnce = true) {
                if (attempts.incrementAndGet() == 1) {
                    StremioClient.FetchResult(null, "HTTP_ERROR", httpCode = code)
                } else {
                    StremioClient.FetchResult("{}", "RECEIVED")
                }
            }
            assertEquals(2, attempts.get())
            assertEquals("RECEIVED", result.status)
        }

        for (status in listOf("TIMEOUT", "CONNECTION_ERROR", "NETWORK_ERROR")) {
            assertTrue(
                "$status should be retried",
                StremioClient.isRetryableFailure(status, null),
            )
            val attempts = AtomicInteger(0)
            val result = StremioClient.executeWithRetry(retryOnce = true) {
                if (attempts.incrementAndGet() == 1) {
                    StremioClient.FetchResult(null, status)
                } else {
                    StremioClient.FetchResult("{}", "RECEIVED")
                }
            }
            assertEquals(2, attempts.get())
            assertEquals("RECEIVED", result.status)
        }
    }

    @Test
    fun responseCacheKeyDistinguishesCatalogExtrasWithoutLeakingQueryText() {
        val addon = AddonConfig(id = "cat-addon", url = "https://addon.example/secret-token", name = "Catalog")
        val baseKey = StremioResponseCache.key(addon, "catalog", "movie", "top", null)
        val blankKey = StremioResponseCache.key(addon, "catalog", "movie", "top", "   ")
        val page2Key = StremioResponseCache.key(addon, "catalog", "movie", "top", "skip=20")
        val searchKey = StremioResponseCache.key(addon, "catalog", "movie", "top", "search=private-query")

        assertEquals(baseKey, blankKey)
        assertNotEquals(baseKey, page2Key)
        assertNotEquals(page2Key, searchKey)
        assertFalse(searchKey.contains("private-query"))
        assertFalse(searchKey.contains("secret-token"))
    }

    @Test
    fun catalogWithFetcherCachesValidResponsesCoalescesConcurrentCallsAndSkipsErrors() = runBlocking {
        StremioResponseCache.clear()
        val addon = AddonConfig(id = "cat-1", url = "https://catalog.invalid/a", name = "CatalogAddon")
        val calls = AtomicInteger(0)

        // Concurrent identical requests coalesce into a single fetch.
        val concurrent = (0 until 4).map {
            async {
                StremioClient.catalogWithFetcher(addon, "movie", "top", "skip=20") {
                    calls.incrementAndGet()
                    delay(40L)
                    StremioClient.FetchResult(
                        """{"metas":[{"id":"tt01","type":"movie","name":"Cached Movie"}]}""",
                        "RECEIVED",
                    )
                }
            }
        }.awaitAll()

        assertEquals(1, calls.get())
        assertTrue(concurrent.all { it.size == 1 && it[0].name == "Cached Movie" })

        // Subsequent call within TTL hits memory cache without fetching again.
        val cached = StremioClient.catalogWithFetcher(addon, "movie", "top", "skip=20") {
            calls.incrementAndGet()
            StremioClient.FetchResult(null, "TIMEOUT")
        }
        assertEquals(1, calls.get())
        assertEquals("Cached Movie", cached.single().name)

        // Failed fetch is never poisoned into the cache.
        val failed = StremioClient.catalogWithFetcher(addon, "movie", "top", "skip=40") {
            calls.incrementAndGet()
            StremioClient.FetchResult(null, "TIMEOUT")
        }
        assertTrue(failed.isEmpty())
        assertEquals(2, calls.get())

        val recovered = StremioClient.catalogWithFetcher(addon, "movie", "top", "skip=40") {
            calls.incrementAndGet()
            StremioClient.FetchResult(
                """{"metas":[{"id":"tt02","type":"movie","name":"Recovered"}]}""",
                "RECEIVED",
            )
        }
        assertEquals(3, calls.get())
        assertEquals("Recovered", recovered.single().name)
        StremioResponseCache.clear()
    }

    @Test
    fun subtitlesWithFetcherCachesCoalescesAndRecordsCachedDiagnostics() = runBlocking {
        StremioResponseCache.clear()
        val addon = AddonConfig(id = "sub-1", url = "https://subs.invalid/s", name = "SubsAddon")
        val calls = AtomicInteger(0)
        val runId = StreamDiagnostics.begin()

        val concurrent = (0 until 3).map {
            async {
                StremioClient.subtitlesWithFetcher(addon, "movie", "tt999", diagnosticRunId = runId) {
                    calls.incrementAndGet()
                    delay(40L)
                    StremioClient.FetchResult(
                        """{"subtitles":[{"id":"s1","url":"https://subs.invalid/en.srt","lang":"en"}]}""",
                        "RECEIVED",
                    )
                }
            }
        }.awaitAll()

        assertEquals(1, calls.get())
        assertTrue(concurrent.all { it.size == 1 && it[0].lang == "en" })

        // Failed subtitle lookups are not cached.
        val failedSubs = StremioClient.subtitlesWithFetcher(addon, "movie", "tt888") {
            calls.incrementAndGet()
            StremioClient.FetchResult(null, "HTTP_ERROR", httpCode = 404)
        }
        assertTrue(failedSubs.isEmpty())
        assertEquals(2, calls.get())

        val secondHit = StremioClient.subtitlesWithFetcher(addon, "movie", "tt999", diagnosticRunId = runId) {
            calls.incrementAndGet()
            StremioClient.FetchResult(null, "TIMEOUT")
        }
        assertEquals(2, calls.get())
        assertEquals("en", secondHit.single().lang)

        StreamDiagnostics.finish(
            runId = runId,
            rawStreams = 0,
            addonSubtitles = secondHit.size,
            playableCandidates = 0,
            keptAfterFilters = 0,
            emittedLinks = 0,
        )
        val diag = StreamDiagnostics.latest()
        assertNotNull(diag)
        assertTrue(diag!!.requests.any { it.resource == "Subtitles" && it.status == "CACHED" })
        StremioResponseCache.clear()
    }

    @Test
    fun diagnosticsStatusToneTreatsCachedEmptyAndPartialAsNonErrors() {
        assertFalse(DiagnosticsSettingsScreen.isErrorStatus("OK"))
        assertFalse(DiagnosticsSettingsScreen.isErrorStatus("CACHED"))
        assertFalse(DiagnosticsSettingsScreen.isErrorStatus("EMPTY"))
        assertFalse(DiagnosticsSettingsScreen.isErrorStatus("PARTIAL"))
        assertTrue(DiagnosticsSettingsScreen.isErrorStatus("TIMEOUT"))
        assertTrue(DiagnosticsSettingsScreen.isErrorStatus("HTTP_ERROR"))

        assertEquals(StatusTone.Success, DiagnosticsSettingsScreen.requestStatusTone("CACHED", 10L))
        assertEquals(StatusTone.Success, DiagnosticsSettingsScreen.requestStatusTone("OK", 400L))
        assertEquals(StatusTone.Warning, DiagnosticsSettingsScreen.requestStatusTone("OK", 3_500L))
        assertEquals(StatusTone.Neutral, DiagnosticsSettingsScreen.requestStatusTone("EMPTY", 100L))
        assertEquals(StatusTone.Warning, DiagnosticsSettingsScreen.requestStatusTone("PARTIAL", 100L))
        assertEquals(StatusTone.Danger, DiagnosticsSettingsScreen.requestStatusTone("HTTP_ERROR", 100L))
    }

    @Test
    fun streamsWithFetcherBypassesCacheWhenRequested() = runBlocking {
        StremioResponseCache.clear()
        val addon = AddonConfig(id = "stream-1", url = "https://stream.invalid/a", name = "StreamAddon")
        val calls = AtomicInteger(0)

        val first = StremioClient.streamsWithFetcher(addon, "movie", "tt111", bypassCache = false) {
            calls.incrementAndGet()
            StremioClient.FetchResult("""{"streams":[{"url":"https://cdn.invalid/v1.mkv"}]}""", "RECEIVED")
        }
        assertEquals(1, calls.get())
        assertEquals("https://cdn.invalid/v1.mkv", first.single().url)

        val cached = StremioClient.streamsWithFetcher(addon, "movie", "tt111", bypassCache = false) {
            calls.incrementAndGet()
            StremioClient.FetchResult("""{"streams":[{"url":"https://cdn.invalid/v2.mkv"}]}""", "RECEIVED")
        }
        assertEquals(1, calls.get())
        assertEquals("https://cdn.invalid/v1.mkv", cached.single().url)

        val live = StremioClient.streamsWithFetcher(addon, "movie", "tt111", bypassCache = true) {
            calls.incrementAndGet()
            StremioClient.FetchResult("""{"streams":[{"url":"https://cdn.invalid/v2.mkv"}]}""", "RECEIVED")
        }
        assertEquals(2, calls.get())
        assertEquals("https://cdn.invalid/v2.mkv", live.single().url)
        StremioResponseCache.clear()
    }

    @Test
    fun profileSnapshotPreservesFilterPresetAcrossSwitch() {
        val settings = Settings(filterPreset = "BEST_QUALITY")
        val bestSnapshot = settings.profileSnapshot()
        assertEquals("BEST_QUALITY", bestSnapshot.filterPreset)

        settings.filterPreset = "BALANCED"
        settings.applyProfile(bestSnapshot)
        assertEquals("BEST_QUALITY", settings.filterPreset)
    }

    @Test
    fun catalogOffsetCacheFingerprintDetectsDuplicatePages() {
        val page1 = listOf(Meta(id = "tt1", name = "Alpha"), Meta(id = "tt2", name = "Beta"))
        val repeated = listOf(Meta(id = "tt1", name = "Alpha"), Meta(id = "tt2", name = "Beta"))
        val page2 = listOf(Meta(id = "tt3", name = "Gamma"), Meta(id = "tt4", name = "Delta"))

        val fp1 = CatalogOffsetCache.fingerprint(page1)
        assertEquals(fp1, CatalogOffsetCache.fingerprint(repeated))
        assertNotEquals(fp1, CatalogOffsetCache.fingerprint(page2))

        val cache = CatalogOffsetCache()
        cache.put("row1", 2, fp1)
        assertEquals(fp1, cache.getFingerprint("row1"))
    }

    @Test
    fun circuitBreakerTripsAfterConsecutiveTransientFailuresAndRecoversAfterCooldown() = runBlocking {
        var now = 10_000L
        val breaker = CircuitBreaker(failureThreshold = 2, cooldownMs = 60_000L) { now }
        val key = "addon:stream"

        // Permanent HTTP 404 should not trip the breaker.
        assertTrue(breaker.tryAcquire(key))
        breaker.recordFailure(key, AddonCircuitBreaker.isTripStatus("HTTP_ERROR", 404))
        assertFalse(breaker.isOpen(key))

        // Two consecutive timeouts open the circuit for 60s.
        assertTrue(breaker.tryAcquire(key))
        breaker.recordFailure(key, AddonCircuitBreaker.isTripStatus("TIMEOUT"))
        assertFalse(breaker.isOpen(key))

        assertTrue(breaker.tryAcquire(key))
        breaker.recordFailure(key, AddonCircuitBreaker.isTripStatus("TIMEOUT"))
        assertTrue(breaker.isOpen(key))
        assertFalse(breaker.tryAcquire(key))

        // After cooldown expires, one half-open probe is permitted and success resets it.
        now += 60_001L
        assertTrue(breaker.tryAcquire(key))
        assertFalse(breaker.tryAcquire(key)) // Concurrent callers wait until probe completes
        breaker.recordSuccess(key)
        assertFalse(breaker.isOpen(key))
        assertTrue(breaker.tryAcquire(key))
    }

    @Test
    fun streamsWithFetcherSkipsOpenCircuitUntilRecovery() = runBlocking {
        StremioResponseCache.clear()
        AddonCircuitBreaker.clear()
        val addon = AddonConfig(id = "cb-1", url = "https://cb.invalid/a", name = "FailingAddon")
        val calls = AtomicInteger(0)

        // Two timeouts open the circuit.
        repeat(2) {
            StremioClient.streamsWithFetcher(addon, "movie", "tt001") {
                calls.incrementAndGet()
                StremioClient.FetchResult(null, "TIMEOUT")
            }
        }
        assertEquals(2, calls.get())

        // Subsequent request is short-circuited without invoking fetcher.
        val skipped = StremioClient.streamsWithFetcher(addon, "movie", "tt002") {
            calls.incrementAndGet()
            StremioClient.FetchResult("""{"streams":[{"url":"https://cb.invalid/v.mkv"}]}""", "RECEIVED")
        }
        assertTrue(skipped.isEmpty())
        assertEquals(2, calls.get())
        assertEquals(StatusTone.Warning, DiagnosticsSettingsScreen.requestStatusTone("CIRCUIT_OPEN", 0L))

        AddonCircuitBreaker.clear()
        StremioResponseCache.clear()
    }

    @Test
    fun searchFanoutDoesNotWaitForHungCatalogOnceResultsArrive() = runBlocking {
        val started = System.nanoTime()
        val results = SearchFanout.collect(
            items = listOf("fast", "hung"),
            maxConcurrent = 4,
            graceAfterFirstNonEmptyMs = 80L,
        ) { source ->
            if (source == "fast") {
                delay(15L)
                listOf("Hit 1", "Hit 2")
            } else {
                delay(5_000L)
                listOf("Too Late")
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L

        assertEquals(listOf("Hit 1", "Hit 2"), results)
        assertTrue("Hung catalog stalled search ($elapsedMs ms)", elapsedMs < 1_000L)
    }

    @Test
    fun applyProfileResetsPerAddonOverridesForAddonsAddedAfterProfileWasSaved() {
        val olderProfile = ProfileSnapshot()
        val existing = AddonConfig(id = "a1", url = "https://a1.invalid", name = "A1", useUniversalFilter = false, useAddonFilter = true)
        val newlyAdded = AddonConfig(id = "a2", url = "https://a2.invalid", name = "A2", useUniversalFilter = false, useAddonFilter = true)
        val settings = Settings(addons = mutableListOf(existing, newlyAdded))

        settings.applyProfile(olderProfile)

        assertTrue(existing.useUniversalFilter)
        assertFalse(existing.useAddonFilter)
        assertTrue(newlyAdded.useUniversalFilter)
        assertFalse(newlyAdded.useAddonFilter)
    }

    @Test
    fun searchFanoutCapsHungCatalogWhenOnlyEmptyResultsArrive() = runBlocking {
        val started = System.nanoTime()
        val results = SearchFanout.collect(
            items = listOf("empty", "hung"),
            maxConcurrent = 4,
            graceAfterFirstNonEmptyMs = 80L,
            graceAfterFirstEmptyMs = 100L,
        ) { source ->
            if (source == "empty") {
                delay(10L)
                emptyList<String>()
            } else {
                delay(5_000L)
                listOf("Too Late")
            }
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L

        assertTrue(results.isEmpty())
        assertTrue("Hung catalog stalled empty search ($elapsedMs ms)", elapsedMs < 1_000L)
    }

    @Test
    fun catalogDetailedDistinguishesNetworkFailureFromValidEmptyCatalog() = runBlocking {
        StremioResponseCache.clear()
        AddonCircuitBreaker.clear()
        val addon = AddonConfig(id = "cat-det", url = "https://catdet.invalid/a", name = "CatDet")

        val validEmpty = StremioClient.catalogDetailedWithFetcher(addon, "movie", "top", "skip=20") {
            StremioClient.FetchResult("""{"metas":[]}""", "RECEIVED")
        }
        assertFalse(validEmpty.failed)
        assertTrue(validEmpty.items.isEmpty())

        val timedOut = StremioClient.catalogDetailedWithFetcher(addon, "movie", "top", "skip=40") {
            StremioClient.FetchResult(null, "TIMEOUT")
        }
        assertTrue(timedOut.failed)
        assertTrue(timedOut.items.isEmpty())

        AddonCircuitBreaker.clear()
        StremioResponseCache.clear()
    }

    @Test
    fun circuitBreakerClearAddonOnlyResetsTargetAddon() = runBlocking {
        StremioResponseCache.clear()
        AddonCircuitBreaker.clear()
        val a1 = AddonConfig(id = "cb-a1", url = "https://a1.invalid", name = "A1")
        val a2 = AddonConfig(id = "cb-a2", url = "https://a2.invalid", name = "A2")
        val a1Calls = AtomicInteger(0)
        val a2Calls = AtomicInteger(0)

        repeat(2) {
            StremioClient.streamsWithFetcher(a1, "movie", "tt1") {
                a1Calls.incrementAndGet()
                StremioClient.FetchResult(null, "TIMEOUT")
            }
            StremioClient.streamsWithFetcher(a2, "movie", "tt1") {
                a2Calls.incrementAndGet()
                StremioClient.FetchResult(null, "TIMEOUT")
            }
        }
        assertEquals(2, a1Calls.get())
        assertEquals(2, a2Calls.get())

        AddonCircuitBreaker.clearAddon(a1)
        StremioClient.streamsWithFetcher(a1, "movie", "tt2") {
            a1Calls.incrementAndGet()
            StremioClient.FetchResult("""{"streams":[]}""", "RECEIVED")
        }
        StremioClient.streamsWithFetcher(a2, "movie", "tt2") {
            a2Calls.incrementAndGet()
            StremioClient.FetchResult("""{"streams":[]}""", "RECEIVED")
        }

        assertEquals(3, a1Calls.get())
        assertEquals(2, a2Calls.get())

        AddonCircuitBreaker.clear()
        StremioResponseCache.clear()
    }

    @Test
    fun configUpdateClearsCachesOnTimeoutChangeAndKeepsPresetOnProfileSwitch() = runBlocking {
        val previous = Config.snapshot()
        StremioResponseCache.clear()
        AddonCircuitBreaker.clear()
        val addon = AddonConfig(id = "cfg-a", url = "https://cfg.invalid", name = "CfgAddon")
        val bestProfile = ProfileSnapshot(
            filter = FilterSettings(hideCam = true),
            sort = SortSettings(preset = SortPreset.BEST_QUALITY.name),
            filterPreset = "BEST_QUALITY",
        )
        try {
            Config.replace(
                Settings(
                    timeoutSec = 30,
                    activeProfile = "Default",
                    filterPreset = "BALANCED",
                    profiles = linkedMapOf("Default" to ProfileSnapshot(), "Best" to bestProfile),
                    addons = mutableListOf(addon),
                ),
            )
            Config.update {
                profiles["Best"]?.let { applyProfile(it) }
                activeProfile = "Best"
            }
            assertEquals("BEST_QUALITY", Config.snapshot().filterPreset)

            val calls = AtomicInteger(0)
            StremioClient.streamsWithFetcher(addon, "movie", "tt777") {
                calls.incrementAndGet()
                StremioClient.FetchResult("""{"streams":[]}""", "RECEIVED")
            }
            assertEquals(1, calls.get())

            Config.update { timeoutSec = 45 }

            StremioClient.streamsWithFetcher(addon, "movie", "tt777") {
                calls.incrementAndGet()
                StremioClient.FetchResult("""{"streams":[]}""", "RECEIVED")
            }
            assertEquals(2, calls.get())
        } finally {
            Config.replace(previous)
            AddonCircuitBreaker.clear()
            StremioResponseCache.clear()
        }
    }
}
