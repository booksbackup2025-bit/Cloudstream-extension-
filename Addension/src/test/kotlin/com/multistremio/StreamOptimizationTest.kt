package com.multistremio

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class StreamOptimizationTest {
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
}
