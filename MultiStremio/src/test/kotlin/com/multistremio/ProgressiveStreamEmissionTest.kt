package com.multistremio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressiveStreamEmissionTest {
    @Test
    fun doesNotEmitTheSameDirectLinkAgainWhenAnotherAddonReturnsItLater() {
        val filter = FilterSettings()
        val sort = SortSettings()
        val tracker = StreamEmissionTracker(filter)
        val fastAddon = stream(1, "https://cdn.example.test/movie.mkv", "1080p")
        val slowAddonDuplicate = stream(0, "https://cdn.example.test/movie.mkv", "2160p")

        val firstBatch = StreamPipeline.process(
            listOf(fastAddon), filter, sort, applyLimits = false,
        )
        assertEquals(1, tracker.takeNew(firstBatch).size)

        val cumulativeBatch = StreamPipeline.process(
            listOf(fastAddon, slowAddonDuplicate), filter, sort, applyLimits = false,
        )
        assertTrue(tracker.takeNew(cumulativeBatch).isEmpty())
        assertEquals(1, tracker.emittedCount)
    }

    @Test
    fun enforcesGlobalLimitAcrossProgressiveBatches() {
        val filter = FilterSettings(maxTotal = 2)
        val tracker = StreamEmissionTracker(filter)
        val sort = SortSettings()
        val first = stream(0, "https://cdn.example.test/one.mkv", "1080p")
        val second = stream(1, "https://cdn.example.test/two.mkv", "720p")
        val third = stream(2, "https://cdn.example.test/three.mkv", "2160p")

        val firstBatch = StreamPipeline.process(
            listOf(first, second), filter, sort, applyLimits = false,
        )
        assertEquals(2, tracker.takeNew(firstBatch).size)

        val laterBatch = StreamPipeline.process(
            listOf(first, second, third), filter, sort, applyLimits = false,
        )
        assertTrue(tracker.takeNew(laterBatch).isEmpty())
        assertEquals(2, tracker.emittedCount)
    }

    @Test
    fun enforcesPerAddonLimitAcrossBatchesWithoutBlockingOtherAddons() {
        val filter = FilterSettings(maxPerAddon = 1)
        val tracker = StreamEmissionTracker(filter)
        val sort = SortSettings()
        val firstFromAddon = stream(0, "https://cdn.example.test/first.mkv", "1080p")
        val secondFromSameAddon = stream(0, "https://cdn.example.test/second.mkv", "2160p")
        val fromOtherAddon = stream(1, "https://cdn.example.test/other.mkv", "720p")

        val firstBatch = StreamPipeline.process(
            listOf(firstFromAddon), filter, sort, applyLimits = false,
        )
        assertEquals(1, tracker.takeNew(firstBatch).size)

        val cumulativeBatch = StreamPipeline.process(
            listOf(firstFromAddon, secondFromSameAddon, fromOtherAddon),
            filter,
            sort,
            applyLimits = false,
        )
        val additions = tracker.takeNew(cumulativeBatch)
        assertEquals(listOf("https://cdn.example.test/other.mkv"), additions.map { it.raw.url })
        assertEquals(2, tracker.emittedCount)
    }

    @Test
    fun reserveGlobalSlotsPreventsFastAddonFromExhaustingTotalLimitBeforeSlowAddonFinishes() {
        val filter = FilterSettings(maxTotal = 2)
        val sort = SortSettings()
        val tracker = StreamEmissionTracker(filter)
        val fast1 = stream(0, "https://cdn.example.test/fast-1.mkv", "720p")
        val fast2 = stream(0, "https://cdn.example.test/fast-2.mkv", "720p")
        val slowBetter = stream(1, "https://cdn.example.test/slow-4k.mkv", "2160p")

        val firstBatch = StreamPipeline.process(listOf(fast1, fast2), filter, sort, applyLimits = false)
        val emittedFirst = tracker.takeNew(firstBatch, reserveGlobalSlots = 1)
        assertEquals(1, emittedFirst.size)
        assertEquals(1, tracker.emittedCount)

        val finalBatch = StreamPipeline.process(listOf(fast1, fast2, slowBetter), filter, sort, applyLimits = false)
        val emittedFinal = tracker.takeNew(finalBatch, reserveGlobalSlots = 0)
        assertEquals(listOf("https://cdn.example.test/slow-4k.mkv"), emittedFinal.map { it.raw.url })
        assertEquals(2, tracker.emittedCount)
    }

    @Test
    fun tryTakeExternalDeduplicatesAndEnforcesPerAddonAndGlobalLimits() {
        val filter = FilterSettings(maxPerAddon = 1, maxTotal = 2)
        val tracker = StreamEmissionTracker(filter, perAddonLimits = mapOf(1 to 1))
        val extA1 = StreamParser.parsed(0, "Addon 0", RawStream(name = "Trailer 1", externalUrl = "https://youtu.be/aaa"))
        val extA1Dup = StreamParser.parsed(1, "Addon 1", RawStream(name = "Trailer 1", externalUrl = "https://youtu.be/aaa"))
        val extA2 = StreamParser.parsed(0, "Addon 0", RawStream(name = "Trailer 2", ytId = "bbb"))
        val extB1 = StreamParser.parsed(1, "Addon 1", RawStream(name = "Trailer 3", ytId = "ccc"))
        val extC1 = StreamParser.parsed(2, "Addon 2", RawStream(name = "Trailer 4", ytId = "ddd"))

        assertTrue(tracker.tryTakeExternal(extA1))
        assertTrue(!tracker.tryTakeExternal(extA1Dup))
        assertTrue(!tracker.tryTakeExternal(extA2))
        assertTrue(tracker.tryTakeExternal(extB1))
        assertTrue(!tracker.tryTakeExternal(extC1))
        assertEquals(2, tracker.emittedCount)
    }

    private fun stream(addonIndex: Int, url: String, resolution: String): ParsedStream =
        StreamParser.parsed(
            addonIndex,
            "Addon $addonIndex",
            RawStream(
                name = "Test.Movie.$resolution.WEB-DL",
                title = "Test Movie $resolution",
                url = url,
            ),
        )
}
