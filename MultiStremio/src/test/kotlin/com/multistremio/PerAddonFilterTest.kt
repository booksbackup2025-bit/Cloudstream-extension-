package com.multistremio

import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], manifest = org.robolectric.annotation.Config.NONE)
class PerAddonFilterTest {
    @Test
    fun addonUniversalFilterDefaultsToEnabledEvenForLegacyJson() {
        val defaultAddon = AddonConfig(id = "a", url = "https://a.example", name = "A")
        assertTrue(defaultAddon.useUniversalFilter)
        assertFalse(defaultAddon.useAddonFilter)

        val parsed = Json.parse<Settings>(
            """{"addons":[{"id":"legacy","url":"https://legacy.example","name":"Legacy"}],"filter":{},"sort":{}}""",
        )
        assertNotNull(parsed)
        val addon = parsed!!.addons.single()
        assertTrue(addon.useUniversalFilter)
        assertFalse(addon.useAddonFilter)
        assertEquals(listOf(0), listOf(addon.addonFilter.minSeeders))
    }

    @Test
    fun disablingUniversalFilterOnOneAddonBypassesGlobalRulesOnlyForThatAddon() {
        val universal = FilterSettings(
            allowedResolutions = mutableListOf(1080, 2160),
            hideCam = true,
            hideMagnets = true,
            maxPerAddon = 1,
        )
        val settings = Settings(
            addons = mutableListOf(
                AddonConfig(id = "bypass", url = "https://bypass.example", name = "Bypass", useUniversalFilter = false),
                AddonConfig(id = "standard", url = "https://standard.example", name = "Standard", useUniversalFilter = true),
            ),
            filter = universal,
        )

        val streams = listOf(
            StreamParser.parsed(0, "Bypass", RawStream(name = "Movie.720p.CAM", infoHash = "hash0a")),
            StreamParser.parsed(0, "Bypass", RawStream(name = "Movie.720p.WEB-DL", url = "https://cdn.example/b2.mkv")),
            StreamParser.parsed(1, "Standard", RawStream(name = "Movie.720p.WEB-DL", url = "https://cdn.example/s1.mkv")),
            StreamParser.parsed(1, "Standard", RawStream(name = "Movie.1080p.CAM", infoHash = "hash1a")),
            StreamParser.parsed(1, "Standard", RawStream(name = "Movie.1080p.WEB-DL", url = "https://cdn.example/s2.mkv")),
            StreamParser.parsed(1, "Standard", RawStream(name = "Movie.2160p.WEB-DL", url = "https://cdn.example/s3.mkv")),
        )

        val kept = StreamPipeline.process(
            streams,
            settings.filter,
            settings.sort,
            addonFilters = settings.addonFilterRules(),
        )
        assertEquals(
            listOf("https://cdn.example/s3.mkv", "https://cdn.example/b2.mkv", "hash0a"),
            kept.map { it.raw.url ?: it.raw.infoHash },
        )
    }

    @Test
    fun addonSpecificFilterAppliesIndependentlyAndStacksWithUniversalFilter() {
        val universal = FilterSettings(
            allowedResolutions = mutableListOf(1080, 2160),
            hideCam = true,
            maxPerAddon = 2,
        )
        val settings = Settings(
            addons = mutableListOf(
                AddonConfig(
                    id = "custom-only",
                    url = "https://custom.example",
                    name = "CustomOnly",
                    useUniversalFilter = false,
                    useAddonFilter = true,
                    addonFilter = FilterSettings(
                        allowedResolutions = mutableListOf(720),
                        hideCam = false,
                        excludeKeywords = mutableListOf("Dub"),
                        maxPerAddon = 1,
                    ),
                ),
                AddonConfig(
                    id = "stacked",
                    url = "https://stacked.example",
                    name = "Stacked",
                    useUniversalFilter = true,
                    useAddonFilter = true,
                    addonFilter = FilterSettings(
                        requireKeywords = mutableListOf("HEVC"),
                        maxPerAddon = 1,
                    ),
                ),
            ),
            filter = universal,
        )

        val candidates = listOf(
            StreamParser.parsed(0, "CustomOnly", RawStream(name = "Movie.720p.Dub", url = "https://cdn.example/c-dub.mkv")),
            StreamParser.parsed(0, "CustomOnly", RawStream(name = "Movie.720p.CAM", url = "https://cdn.example/c-cam.mkv")),
            StreamParser.parsed(0, "CustomOnly", RawStream(name = "Movie.720p.WEB-DL", url = "https://cdn.example/c-web.mkv")),
            StreamParser.parsed(0, "CustomOnly", RawStream(name = "Movie.1080p.WEB-DL", url = "https://cdn.example/c-1080.mkv")),
            StreamParser.parsed(1, "Stacked", RawStream(name = "Movie.1080p.x264", url = "https://cdn.example/st-264.mkv")),
            StreamParser.parsed(1, "Stacked", RawStream(name = "Movie.1080p.HEVC", url = "https://cdn.example/st-hevc1.mkv")),
            StreamParser.parsed(1, "Stacked", RawStream(name = "Movie.2160p.HEVC", url = "https://cdn.example/st-hevc2.mkv")),
            StreamParser.parsed(1, "Stacked", RawStream(name = "Movie.720p.HEVC", url = "https://cdn.example/st-720.mkv")),
        )

        val tracker = StreamEmissionTracker(settings.filter, addonFilters = settings.addonFilterRules())
        val processed = StreamPipeline.process(
            candidates,
            settings.filter,
            settings.sort,
            applyLimits = false,
            addonFilters = settings.addonFilterRules(),
        )
        val emitted = tracker.takeNew(processed)

        assertEquals(
            listOf("https://cdn.example/st-hevc2.mkv", "https://cdn.example/c-web.mkv"),
            emitted.map { it.raw.url },
        )
    }

    @Test
    fun sanitizationNormalizesAddonFiltersAndDiagnosticsPreviewsRespectRules() {
        val dirty = Settings(
            addons = mutableListOf(
                AddonConfig(
                    id = "a",
                    url = "https://a.example",
                    name = "A",
                    useUniversalFilter = false,
                    useAddonFilter = true,
                    addonFilter = FilterSettings(
                        hevcMode = 99,
                        minSeeders = -5,
                        excludeKeywords = mutableListOf("  CAM ", "CAM", ""),
                        maxPerAddon = -1,
                    ),
                ),
            ),
        ).sanitized()

        val cleanedFilter = dirty.addons.single().addonFilter
        assertEquals(MODE_ONLY, cleanedFilter.hevcMode)
        assertEquals(0, cleanedFilter.minSeeders)
        assertEquals(listOf("CAM"), cleanedFilter.excludeKeywords)
        assertEquals(0, cleanedFilter.maxPerAddon)

        val candidates = listOf(
            StreamParser.parsed(0, "A", RawStream(name = "Movie.1080p.CAM", url = "https://a.example/1.mkv")),
            StreamParser.parsed(0, "A", RawStream(name = "Movie.1080p.HEVC", url = "https://a.example/2.mkv")),
        )
        val run = StreamDiagnostics.begin()
        StreamDiagnostics.finish(run, 2, 0, 2, 1, 1, filterCandidates = candidates)

        val impact = StreamDiagnostics.filterImpactForAddon(
            0,
            FilterSettings(hideCam = false),
            AddonFilterRule(
                useUniversalFilter = false,
                addonFilter = FilterSettings(hideCam = false, excludeKeywords = mutableListOf("CAM")),
            ),
        )
        assertNotNull(impact)
        assertEquals(2, impact!!.totalCandidates)
        assertEquals(1, impact.hidden)
        assertEquals(1, impact.reasons["Excluded keyword"])
    }

    @Test
    fun addonDetailAndFilterScreensToggleUniversalAndAddonSpecificFilters() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val addon = AddonConfig(id = "per-addon-ui", url = "https://example.test", name = "UI Addon")
        try {
            Config.replace(Settings(addons = mutableListOf(addon)))
            AddonsSettingsScreen.showAddon(ctx, addon)
            val menuRoot = SettingsDialogHost.currentScreenRoot()!!
            val universalToggle = findSwitch(menuRoot, "Use universal filter, on")
            assertNotNull("Universal filter toggle should default to ON on addon menu", universalToggle)
            universalToggle!!.performClick()

            assertFalse("Toggling universal filter off should persist", Config.snapshot().addons.single().useUniversalFilter)

            FiltersSettingsScreen.showAddon(ctx, addon)
            val addonFiltersRoot = SettingsDialogHost.currentScreenRoot()!!
            val hideMagnetsSwitch = findSwitch(addonFiltersRoot, "Hide magnet links, off")
            assertNotNull("Per-addon Hide magnet links switch should be visible", hideMagnetsSwitch)
            hideMagnetsSwitch!!.performClick()

            val updated = Config.snapshot()
            assertTrue("Editing an addon filter control should enable addon-specific filters", updated.addons.single().useAddonFilter)
            assertTrue("Addon-specific hideMagnets should persist", updated.addons.single().addonFilter.hideMagnets)
            assertFalse("Global universal filter hideMagnets should stay untouched", updated.filter.hideMagnets)
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    @Test
    fun filtersScreenShowsAndTogglesUniversalFilterPerAddon() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = Config.snapshot()
        val addonA = AddonConfig(id = "addon-a", url = "https://a.example", name = "Alpha")
        val addonB = AddonConfig(id = "addon-b", url = "https://b.example", name = "Beta")
        try {
            Config.replace(Settings(addons = mutableListOf(addonA, addonB)))
            FiltersSettingsScreen.show(ctx)
            val filtersRoot = SettingsDialogHost.currentScreenRoot()!!

            val alphaToggle = findSwitch(filtersRoot, "Use universal filter for Alpha, on")
            val betaToggle = findSwitch(filtersRoot, "Use universal filter for Beta, on")
            assertNotNull("Alpha universal filter toggle should be shown on Filters screen", alphaToggle)
            assertNotNull("Beta universal filter toggle should be shown on Filters screen", betaToggle)

            alphaToggle!!.performClick()

            val afterToggle = Config.snapshot()
            assertFalse("Alpha universal filter should persist off", afterToggle.addons[0].useUniversalFilter)
            assertTrue("Beta universal filter should remain on", afterToggle.addons[1].useUniversalFilter)
            assertNotNull(
                "Toggling universal filter off should update the action status badge",
                findByDescription(filtersRoot, "Open Alpha filters, Off"),
            )

            findByDescription(filtersRoot, "Open Alpha filters, Off")!!.performClick()
            val addonScreenRoot = SettingsDialogHost.currentScreenRoot()!!
            assertNotNull(
                "Clicking the addon row should open Alpha's per-addon filter screen",
                findSwitch(addonScreenRoot, "Use universal filter, off"),
            )
        } finally {
            SettingsDialogHost.dismiss()
            Config.replace(previous)
        }
    }

    private fun findByDescription(view: View, description: String): View? {
        if (view.contentDescription == description) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) findByDescription(view.getChildAt(index), description)?.let { return it }
        return null
    }

    private fun findSwitch(view: View, description: String): Switch? {
        if (view is Switch && view.contentDescription == description) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) findSwitch(view.getChildAt(index), description)?.let { return it }
        return null
    }
}
