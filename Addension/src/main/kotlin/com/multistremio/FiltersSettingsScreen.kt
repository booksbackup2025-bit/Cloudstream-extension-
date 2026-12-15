package com.multistremio

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView

internal object FiltersSettingsScreen {
    fun show(ctx: Context) = filtersPage(ctx)

    fun showAddon(
        ctx: Context,
        addon: AddonConfig,
        back: () -> Unit = { AddonsSettingsScreen.showAddon(ctx, addon) },
    ) = addonFiltersPage(ctx, addon, back)

    internal fun addonFilterStatusLabel(addon: AddonConfig): String = when {
        addon.useUniversalFilter && addon.useAddonFilter -> "Universal + custom"
        addon.useUniversalFilter -> "Universal"
        addon.useAddonFilter -> "Custom only"
        else -> "Off"
    }

    private val RES_OPTIONS = listOf(
        2160 to "4K", 1440 to "1440p", 1080 to "1080p", 720 to "720p",
        576 to "576p", 480 to "480p", 360 to "360p", 240 to "240p", 0 to "Unknown",
    )

    private fun presetDisplayName(raw: String): String = when (raw.uppercase()) {
        "BEST_QUALITY" -> "Best"
        "DATA_SAVER" -> "Saver"
        "CUSTOM" -> "Custom"
        else -> "Balanced"
    }

    private fun filtersPage(ctx: Context) {
        val current = Config.snapshot()
        settingsPage(
            ctx,
            key = "page:filters",
            title = "Filters",
            description = "Universal stream rules applied to all addons unless turned off per addon. Changes apply to the next lookup.",
            back = { MainMenuSettingsScreen.show(ctx) },
            eyebrow = "ADDENSION  /  STREAMS",
            headerBadge = presetDisplayName(current.filterPreset),
        ) { body, colors ->
            filtersBody(ctx, colors, Config.snapshot(), body)
        }
    }

    private fun addonFiltersPage(ctx: Context, addon: AddonConfig, back: () -> Unit) {
        val current = Config.snapshot().addons.firstOrNull { it.id == addon.id } ?: addon
        settingsPage(
            ctx,
            key = "page:addon-filters:${current.id}",
            title = "${current.name} filters",
            description = "Toggle the universal filter from the Filters tab or define stream rules specifically for ${current.name}.",
            back = back,
            eyebrow = "ADDENSION  /  ADDON FILTERS",
            headerBadge = addonFilterStatusLabel(current),
        ) { body, colors ->
            addonFiltersBody(ctx, colors, Config.snapshot(), current, body, back)
        }
    }

    internal fun body(
        ctx: Context,
        colors: Palette,
        settings: Settings,
        body: LinearLayout,
    ) = filtersBody(ctx, colors, settings, body)

    private class FilterControlsHandles(
        val hevcSegment: View,
        val hdrSegment: View,
        val hevcBlock: View,
        val hdrBlock: View,
        val resolutionGrid: View,
        val resolutionBlock: View,
    )

    private fun filtersBody(ctx: Context, colors: Palette, settings: Settings, body: LinearLayout) {
        val f = settings.filter
        val again = { filtersPage(ctx) }
        val presetOptions = listOf("Balanced", "Best", "Saver", "Custom")
        val modeOptions = listOf("Any", "Hide", "Only")
        val allResolutions = RES_OPTIONS.map { it.first }
        val resolutionLabels = RES_OPTIONS.map { it.second }
        lateinit var presetSegment: View
        lateinit var presetBlock: View
        lateinit var impactSummaryView: TextView
        lateinit var impactDetailView: TextView
        lateinit var impactProgressBar: ProgressBar
        lateinit var controls: FilterControlsHandles

        fun refreshFilterIndicators() {
            val current = Config.snapshot()
            val currentPresetIndex = when (current.filterPreset.uppercase()) {
                "BEST_QUALITY" -> 1
                "DATA_SAVER" -> 2
                "CUSTOM" -> 3
                else -> 0
            }
            updateControlValue(presetBlock, "Filter preset", presetOptions[currentPresetIndex])
            updateSegmentedControl(ctx, colors, presetSegment, presetOptions, currentPresetIndex)
            updateShellHeaderBadge(SettingsDialogHost.currentScreenRoot(), presetDisplayName(current.filterPreset))
            refreshSharedIndicators(ctx, colors, controls, current.filter, modeOptions, allResolutions, resolutionLabels)

            val impact = StreamDiagnostics.filterImpact(
                current.filter,
                current.addonFilterRules(),
                current.addonLimits(),
                current.addonFilterRulesById(),
                current.addonLimitsById(),
            )
            bindImpactViews(
                impact,
                impactSummaryView,
                impactDetailView,
                impactProgressBar,
                emptyMessage = "No playable links were found in the last lookup.",
            )
        }

        val presetCard = settingsCard(ctx, colors)
        val presetIndex = when (settings.filterPreset.uppercase()) {
            "BEST_QUALITY" -> 1
            "DATA_SAVER" -> 2
            "CUSTOM" -> 3
            else -> 0
        }
        presetSegment = segmentedControl(ctx, colors, presetOptions, presetIndex) { index ->
            when (index) {
                0, 1, 2 -> {
                    val s = Config.snapshot().sort
                    val hasCustomSorting = s.preset.equals("CUSTOM", true) ||
                        s.cachedFirst ||
                        s.overrideAppQuality ||
                        s.preferKeywords.isNotEmpty() ||
                        s.preferLanguages.isNotEmpty() ||
                        s.preferCodecs.isNotEmpty() ||
                        s.preferAudio.isNotEmpty()
                    if (hasCustomSorting) {
                        confirm(
                            ctx,
                            "Replace sorting settings?",
                            "Switching to ${presetOptions[index]} replaces both filters and your custom sorting preferences.",
                            onCancel = again,
                        ) {
                            applyPreset(ctx, index)
                            again()
                        }
                    } else {
                        applyPreset(ctx, index)
                        again()
                    }
                }
                else -> { saveSettings(ctx) { filterPreset = "CUSTOM" }; refreshFilterIndicators() }
            }
        }
        presetBlock = controlBlock(
            ctx, colors, "Filter preset", presetOptions[presetIndex],
            "A preset changes both filtering and sorting. Manual edits switch to Custom.",
            presetSegment,
        )
        addCardRow(ctx, colors, presetCard, presetBlock)
        addSection(ctx, colors, body, "Quick preset", presetCard)

        val impact = StreamDiagnostics.filterImpact(
            f,
            settings.addonFilterRules(),
            settings.addonLimits(),
            settings.addonFilterRulesById(),
            settings.addonLimitsById(),
        )
        body.addView(sectionLabel(ctx, colors, "Last lookup"))
        val impactCard = vertical(ctx, dp(ctx, 14)).apply {
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 16)
            impactSummaryView = text(ctx, "", 13.5f, colors.primary, true)
            addView(impactSummaryView)
            impactProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1_000
                progressTintList = ColorStateList.valueOf(colors.accent)
                progressBackgroundTintList = ColorStateList.valueOf(withAlpha(colors.secondary, 45))
            }
            addView(impactProgressBar, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(ctx, 6),
            ).apply { topMargin = dp(ctx, 8); bottomMargin = dp(ctx, 6) })
            impactDetailView = text(ctx, "", 11.5f, colors.secondary)
            addView(impactDetailView)
            bindImpactViews(
                impact,
                impactSummaryView,
                impactDetailView,
                impactProgressBar,
                emptyMessage = "No playable links were found in the last lookup.",
            )
        }
        body.addView(impactCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })

        controls = renderFilterRuleControls(
            ctx = ctx,
            colors = colors,
            body = body,
            f = f,
            includeMaxTotal = true,
            maxPerAddonTitle = "Maximum results per addon",
            readFilter = { Config.snapshot().filter },
            updateFilter = { update -> saveSettings(ctx) { filter.update() } },
            onCancelNavigation = again,
            onControlChanged = { refreshFilterIndicators() },
            onAfterDialogEdit = again,
        )

        if (settings.addons.isNotEmpty()) {
            val perAddonCard = settingsCard(ctx, colors)
            if (settings.addons.size >= 2) {
                val enabledCount = settings.addons.count { it.useUniversalFilter }
                addCardRow(ctx, colors, perAddonCard, valueRow(
                    ctx, colors,
                    "Apply to all addons",
                    "Turn the universal filter on or off for every addon at once",
                    "$enabledCount/${settings.addons.size} on",
                ) {
                    choose(
                        ctx,
                        "Universal filter for all addons",
                        listOf("Enable for all addons", "Disable for all addons"),
                        if (enabledCount == settings.addons.size) 0 else 1,
                        onCancel = again,
                    ) { choice ->
                        val enableAll = choice == 0
                        saveSettings(ctx) { addons.forEach { it.useUniversalFilter = enableAll } }
                        again()
                    }
                })
            }
            settings.addons.forEach { addon ->
                val activeCapNote = buildList {
                    if (addon.maxLinks > 0) add("menu cap ${addon.maxLinks}")
                    if (addon.useAddonFilter && addon.addonFilter.maxPerAddon > 0) add("custom cap ${addon.addonFilter.maxPerAddon}")
                }.joinToString(", ")
                fun summaryFor(useUniversal: Boolean): String {
                    val base = if (useUniversal) "Universal filter on" else "Universal filter off"
                    return if (activeCapNote.isNotEmpty()) "$base · $activeCapNote" else base
                }
                addCardRow(ctx, colors, perAddonCard, switchActionRow(
                    ctx = ctx,
                    colors = colors,
                    title = addon.name,
                    summary = summaryFor(addon.useUniversalFilter),
                    value = addonFilterStatusLabel(addon),
                    checked = addon.useUniversalFilter,
                    switchDescription = "Use universal filter for ${addon.name}",
                    actionDescription = "Open ${addon.name} filters",
                    onAction = { addonFiltersPage(ctx, addon) { filtersPage(ctx) } },
                ) { enabled, updateDisplay ->
                    saveSettings(ctx) { addons.firstOrNull { it.id == addon.id }?.useUniversalFilter = enabled }
                    val updated = Config.snapshot().addons.firstOrNull { it.id == addon.id }
                        ?: addon.copy(useUniversalFilter = enabled)
                    updateDisplay(
                        summaryFor(updated.useUniversalFilter),
                        addonFilterStatusLabel(updated),
                    )
                    refreshFilterIndicators()
                })
            }
            addSection(ctx, colors, body, "Universal filter per addon", perAddonCard)
        }
    }

    private fun addonFiltersBody(
        ctx: Context,
        colors: Palette,
        settings: Settings,
        addon: AddonConfig,
        body: LinearLayout,
        back: () -> Unit,
    ) {
        val a = settings.addons.firstOrNull { it.id == addon.id } ?: addon
        val again = { addonFiltersPage(ctx, a, back) }
        val modeOptions = listOf("Any", "Hide", "Only")
        val allResolutions = RES_OPTIONS.map { it.first }
        val resolutionLabels = RES_OPTIONS.map { it.second }

        var syncingCustomToggle = false
        lateinit var customToggleRow: View
        var customToggleSwitch: Switch? = null
        lateinit var impactSummaryView: TextView
        lateinit var impactDetailView: TextView
        lateinit var impactProgressBar: ProgressBar
        lateinit var controls: FilterControlsHandles

        fun saveAddon(block: AddonConfig.() -> Unit) {
            saveSettings(ctx) { addons.firstOrNull { it.id == a.id }?.block() }
        }

        fun refreshAddonIndicators() {
            val currentSettings = Config.snapshot()
            val currentIndex = currentSettings.addons.indexOfFirst { it.id == a.id }
            val currentAddon = if (currentIndex >= 0) currentSettings.addons[currentIndex] else a
            updateShellHeaderBadge(SettingsDialogHost.currentScreenRoot(), addonFilterStatusLabel(currentAddon))
            refreshSharedIndicators(
                ctx, colors, controls, currentAddon.addonFilter, modeOptions, allResolutions, resolutionLabels,
            )

            customToggleSwitch?.let { toggle ->
                if (toggle.isChecked != currentAddon.useAddonFilter) {
                    syncingCustomToggle = true
                    toggle.isChecked = currentAddon.useAddonFilter
                    syncingCustomToggle = false
                }
            }
            customToggleRow.contentDescription =
                "Enable addon-specific filters, ${if (currentAddon.useAddonFilter) "on" else "off"}"

            val impact = if (currentIndex >= 0) {
                StreamDiagnostics.filterImpactForAddon(
                    addonId = currentAddon.id,
                    addonIndex = currentIndex,
                    universalFilter = currentSettings.filter,
                    rule = AddonFilterRule(
                        useUniversalFilter = currentAddon.useUniversalFilter,
                        addonFilter = if (currentAddon.useAddonFilter) currentAddon.addonFilter else null,
                    ),
                    addonMenuLimit = currentAddon.maxLinks,
                )
            } else null
            bindImpactViews(
                impact,
                impactSummaryView,
                impactDetailView,
                impactProgressBar,
                emptyMessage = "No links from ${currentAddon.name} were found in the last lookup.",
            )
        }

        val behaviorCard = settingsCard(ctx, colors)
        addCardRow(ctx, colors, behaviorCard, switchRow(
            ctx, colors,
            "Use universal filter",
            "Also require streams to pass the global Filters tab rules (on by default)",
            a.useUniversalFilter,
        ) { enabled ->
            saveAddon { useUniversalFilter = enabled }
            refreshAddonIndicators()
        })
        customToggleRow = switchRow(
            ctx, colors,
            "Enable addon-specific filters",
            "Requires custom rules below for ${a.name} (combined with universal filter when both are on)",
            a.useAddonFilter,
        ) { enabled ->
            if (!syncingCustomToggle) {
                saveAddon { useAddonFilter = enabled }
                refreshAddonIndicators()
            }
        }
        customToggleSwitch = findSwitchView(customToggleRow)
        addCardRow(ctx, colors, behaviorCard, customToggleRow)
        addCardRow(ctx, colors, behaviorCard, valueRow(
            ctx, colors,
            "Copy universal filter",
            "Copy global rules as a standalone filter (turns universal filter off for ${a.name})",
            "Copy",
        ) {
            saveSettings(ctx) {
                val universalCopy = filter.deepCopy()
                addons.firstOrNull { it.id == a.id }?.let { target ->
                    target.addonFilter = universalCopy
                    target.useUniversalFilter = false
                    target.useAddonFilter = true
                }
            }
            toast(ctx, "Copied universal rules to ${a.name} as a standalone filter.")
            again()
        })
        addCardRow(ctx, colors, behaviorCard, valueRow(
            ctx, colors,
            "Reset addon filters",
            "Clear custom rules for ${a.name}",
            "Reset",
            tone = StatusTone.Danger,
        ) {
            confirm(
                ctx,
                "Reset ${a.name} filters?",
                "Custom filter rules for ${a.name} will be cleared. Your universal filter toggle stays unchanged.",
                onCancel = again,
            ) {
                saveAddon {
                    addonFilter = FilterSettings()
                    useAddonFilter = false
                }
                again()
            }
        })
        addSection(ctx, colors, body, "Filter behavior", behaviorCard)

        val addonIndex = settings.addons.indexOfFirst { it.id == a.id }
        val impact = if (addonIndex >= 0) {
            StreamDiagnostics.filterImpactForAddon(
                addonId = a.id,
                addonIndex = addonIndex,
                universalFilter = settings.filter,
                rule = AddonFilterRule(
                    useUniversalFilter = a.useUniversalFilter,
                    addonFilter = if (a.useAddonFilter) a.addonFilter else null,
                ),
                addonMenuLimit = a.maxLinks,
            )
        } else null
        body.addView(sectionLabel(ctx, colors, "Last lookup"))
        val impactCard = vertical(ctx, dp(ctx, 14)).apply {
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 16)
            impactSummaryView = text(ctx, "", 13.5f, colors.primary, true)
            addView(impactSummaryView)
            impactProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1_000
                progressTintList = ColorStateList.valueOf(colors.accent)
                progressBackgroundTintList = ColorStateList.valueOf(withAlpha(colors.secondary, 45))
            }
            addView(impactProgressBar, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(ctx, 6),
            ).apply { topMargin = dp(ctx, 8); bottomMargin = dp(ctx, 6) })
            impactDetailView = text(ctx, "", 11.5f, colors.secondary)
            addView(impactDetailView)
            bindImpactViews(
                impact,
                impactSummaryView,
                impactDetailView,
                impactProgressBar,
                emptyMessage = "No links from ${a.name} were found in the last lookup.",
            )
        }
        body.addView(impactCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })

        val otherLimits = buildList {
            if (a.maxLinks > 0) add("addon menu cap ${a.maxLinks}")
            if (a.useUniversalFilter && settings.filter.maxPerAddon > 0) {
                add("universal per-addon ${settings.filter.maxPerAddon}")
            }
        }
        val maxPerAddonSummary = if (otherLimits.isNotEmpty()) {
            "0 means off · Smallest active limit applies (${otherLimits.joinToString(", ")})"
        } else {
            "0 means no custom per-addon limit"
        }

        controls = renderFilterRuleControls(
            ctx = ctx,
            colors = colors,
            body = body,
            f = a.addonFilter,
            includeMaxTotal = false,
            maxPerAddonTitle = "Maximum results from this addon",
            maxPerAddonSummary = maxPerAddonSummary,
            readFilter = {
                Config.snapshot().addons.firstOrNull { it.id == a.id }?.addonFilter ?: FilterSettings()
            },
            updateFilter = { update ->
                saveAddon {
                    useAddonFilter = true
                    addonFilter.update()
                }
            },
            onCancelNavigation = again,
            onControlChanged = { refreshAddonIndicators() },
            onAfterDialogEdit = again,
        )
    }

    private fun renderFilterRuleControls(
        ctx: Context,
        colors: Palette,
        body: LinearLayout,
        f: FilterSettings,
        includeMaxTotal: Boolean,
        maxPerAddonTitle: String,
        maxPerAddonSummary: String = "0 means no per-addon limit",
        readFilter: () -> FilterSettings,
        updateFilter: (FilterSettings.() -> Unit) -> Unit,
        onCancelNavigation: () -> Unit,
        onControlChanged: () -> Unit,
        onAfterDialogEdit: () -> Unit,
    ): FilterControlsHandles {
        val modeOptions = listOf("Any", "Hide", "Only")
        val allResolutions = RES_OPTIONS.map { it.first }
        val resolutionLabels = RES_OPTIONS.map { it.second }

        val qualityCard = settingsCard(ctx, colors)
        val selectedResolutions = if (f.allowedResolutions.isEmpty()) allResolutions.toSet()
        else f.allowedResolutions.toSet()
        val resolutionGrid = choiceChipGrid(
            ctx, colors, resolutionLabels,
            RES_OPTIONS.indices.filterTo(mutableSetOf()) { RES_OPTIONS[it].first in selectedResolutions },
            columns = 3,
        ) { index ->
            val current = readFilter().allowedResolutions
            val allowed = (if (current.isEmpty()) allResolutions.toMutableSet() else current.toMutableSet())
            val resolution = RES_OPTIONS[index].first
            if (resolution in allowed) {
                if (allowed.size <= 1) {
                    toast(ctx, "Keep at least one resolution selected.")
                    return@choiceChipGrid
                }
                allowed.remove(resolution)
            } else {
                allowed.add(resolution)
            }
            updateFilter {
                allowedResolutions = if (allowed.size == allResolutions.size) {
                    mutableListOf()
                } else {
                    allResolutions.filter { it in allowed }.toMutableList()
                }
            }
            onControlChanged()
        }
        val anyResolutionAction = text(ctx, "Any (reset all)", 11.5f, colors.accent, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 32)
            isClickable = true
            isFocusable = true
            contentDescription = "Select all resolutions"
            setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 9)
            setOnClickListener {
                updateFilter { allowedResolutions = mutableListOf() }
                onControlChanged()
            }
        }
        val resolutionContainer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(resolutionGrid)
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(ctx, 6), 0, 0)
                addView(anyResolutionAction)
            })
        }
        val resolutionBlock = controlBlock(
            ctx, colors,
            "Allowed resolutions",
            if (selectedResolutions.size == allResolutions.size) "Any" else "${selectedResolutions.size} selected",
            "Choose every resolution you want to keep.",
            resolutionContainer,
        )
        addCardRow(ctx, colors, qualityCard, resolutionBlock)
        addCardRow(ctx, colors, qualityCard, switchRow(
            ctx, colors, "Hide CAM / telesync", "Remove cinema recordings", f.hideCam,
        ) { enabled ->
            updateFilter { hideCam = enabled }
            onControlChanged()
        })
        val hevcSegment = segmentedControl(ctx, colors, modeOptions, f.hevcMode.coerceIn(0, 2)) { mode ->
            updateFilter { hevcMode = mode }
            onControlChanged()
        }
        val hevcBlock = controlBlock(
            ctx, colors, "HEVC / x265", modeOptions[f.hevcMode.coerceIn(0, 2)],
            "Control streams encoded with HEVC.",
            hevcSegment,
        )
        addCardRow(ctx, colors, qualityCard, hevcBlock)
        val hdrSegment = segmentedControl(ctx, colors, modeOptions, f.hdrMode.coerceIn(0, 2)) { mode ->
            updateFilter { hdrMode = mode }
            onControlChanged()
        }
        val hdrBlock = controlBlock(
            ctx, colors, "HDR / Dolby Vision", modeOptions[f.hdrMode.coerceIn(0, 2)],
            "Control HDR and Dolby Vision streams.",
            hdrSegment,
        )
        addCardRow(ctx, colors, qualityCard, hdrBlock)
        addSection(ctx, colors, body, "Quality", qualityCard)

        val sourceCard = settingsCard(ctx, colors)
        addCardRow(ctx, colors, sourceCard, switchRow(
            ctx, colors, "Hide magnet links", "Remove torrent magnet links", f.hideMagnets,
        ) { enabled ->
            updateFilter { hideMagnets = enabled }
            onControlChanged()
        })
        addCardRow(ctx, colors, sourceCard, switchRow(
            ctx, colors, "Hide uncached debrid links", "Keep cached debrid links and other sources", f.hideUncachedDebrid,
        ) { enabled ->
            updateFilter { hideUncachedDebrid = enabled }
            onControlChanged()
        })
        addSection(ctx, colors, body, "Sources", sourceCard)

        val moreCard = settingsCard(ctx, colors)
        addCardRow(ctx, colors, moreCard, valueRow(
            ctx, colors, "Minimum file size", "Smaller files are hidden", limit(f.minSizeMb, "MB"),
        ) {
            boundedNumber(ctx, "Minimum file size (MB; 0 = off)", f.minSizeMb, 0, 1_000_000,
                "Enter a whole number from 0 to 1,000,000 MB.", onCancel = onCancelNavigation) { value ->
                updateFilter { minSizeMb = value }
                onAfterDialogEdit()
            }
        })
        addCardRow(ctx, colors, moreCard, valueRow(
            ctx, colors, "Maximum file size", "Larger files are hidden", limit(f.maxSizeGb, "GB"),
        ) {
            boundedNumber(ctx, "Maximum file size (GB; 0 = off)", f.maxSizeGb, 0, 1_000_000,
                "Enter a whole number from 0 to 1,000,000 GB.", onCancel = onCancelNavigation) { value ->
                updateFilter { maxSizeGb = value }
                onAfterDialogEdit()
            }
        })
        addCardRow(ctx, colors, moreCard, switchRow(
            ctx, colors, "Strict file size",
            "Hide streams with unknown file size when a size limit is set",
            f.strictSize,
        ) { enabled ->
            updateFilter { strictSize = enabled }
            onControlChanged()
        })
        addCardRow(ctx, colors, moreCard, valueRow(
            ctx, colors, "Minimum seeders",
            "Streams without seeder data are kept unless Strict seeders is on",
            limit(f.minSeeders, ""),
        ) {
            boundedNumber(ctx, "Minimum seeders (0 = off)", f.minSeeders, 0, 10_000_000,
                "Enter a whole number from 0 to 10,000,000.", onCancel = onCancelNavigation) { value ->
                updateFilter { minSeeders = value }
                onAfterDialogEdit()
            }
        })
        addCardRow(ctx, colors, moreCard, switchRow(
            ctx, colors, "Strict seeders",
            "Hide streams without seeder data when minimum seeders is set",
            f.strictSeeders,
        ) { enabled ->
            updateFilter { strictSeeders = enabled }
            onControlChanged()
        })
        addCardRow(ctx, colors, moreCard, keywordEditor(
            ctx, colors, "Exclude keywords", "Matching terms hide a stream",
            f.excludeKeywords,
            suggestions = listOf("TS", "Hardsub", "3D", "Dub"),
            editDescription = "Comma separated and case-insensitive. Wrap regex in slashes, such as /x26[45]/.",
            onCancel = onCancelNavigation,
            onEdit = { values ->
                updateFilter { excludeKeywords = values }
                onAfterDialogEdit()
            },
            onSuggestion = { value ->
                updateFilter {
                    val current = excludeKeywords.toMutableList()
                    val existing = current.firstOrNull { it.equals(value, ignoreCase = true) }
                    if (existing != null) current.remove(existing) else current.add(value)
                    excludeKeywords = current
                }
                onAfterDialogEdit()
            },
        ))
        addCardRow(ctx, colors, moreCard, keywordEditor(
            ctx, colors, "Require keywords (any)", "A stream must match at least one term",
            f.requireKeywords,
            editDescription = "Comma separated. Wrap regex in slashes, such as /x26[45]/. Leave empty to disable.",
            onCancel = onCancelNavigation,
            onEdit = { values ->
                updateFilter { requireKeywords = values }
                onAfterDialogEdit()
            },
            onSuggestion = {},
        ))
        addCardRow(ctx, colors, moreCard, valueRow(
            ctx, colors, "Required languages", "Keep streams matching at least one language",
            if (f.requireLanguages.isEmpty()) "Any" else "${f.requireLanguages.size} selected",
        ) {
            stringListPicker(
                ctx, "Required languages",
                "A stream must match one selected language. Add a custom regional tag when needed.",
                SettingsChoiceLists.languages, f.requireLanguages, onCancel = onCancelNavigation,
            ) { values ->
                updateFilter { requireLanguages = values }
                onAfterDialogEdit()
            }
        })
        addCardRow(ctx, colors, moreCard, switchRow(
            ctx, colors, "Strict language", "Hide streams whose audio language is unknown", f.strictLanguage,
        ) { enabled ->
            updateFilter { strictLanguage = enabled }
            onControlChanged()
        })
        addSection(ctx, colors, body, "Keywords & languages", moreCard)

        val limitsCard = settingsCard(ctx, colors)
        addCardRow(ctx, colors, limitsCard, valueRow(
            ctx, colors, maxPerAddonTitle, maxPerAddonSummary, limit(f.maxPerAddon, ""),
        ) {
            boundedNumber(ctx, "$maxPerAddonTitle (0 = off)", f.maxPerAddon, 0, 50_000,
                "Enter a whole number from 0 to 50,000.", onCancel = onCancelNavigation) { value ->
                updateFilter { maxPerAddon = value }
                onAfterDialogEdit()
            }
        })
        if (includeMaxTotal) {
            addCardRow(ctx, colors, limitsCard, valueRow(
                ctx, colors, "Maximum results total", "Applied after filtering and sorting", limit(f.maxTotal, ""),
            ) {
                boundedNumber(ctx, "Maximum results total (0 = off)", f.maxTotal, 0, 50_000,
                    "Enter a whole number from 0 to 50,000.", onCancel = onCancelNavigation) { value ->
                    updateFilter { maxTotal = value }
                    onAfterDialogEdit()
                }
            })
        }
        addSection(ctx, colors, body, if (includeMaxTotal) "Result limits" else "Result limit", limitsCard)

        return FilterControlsHandles(
            hevcSegment = hevcSegment,
            hdrSegment = hdrSegment,
            hevcBlock = hevcBlock,
            hdrBlock = hdrBlock,
            resolutionGrid = resolutionGrid,
            resolutionBlock = resolutionBlock,
        )
    }

    private fun refreshSharedIndicators(
        ctx: Context,
        colors: Palette,
        controls: FilterControlsHandles,
        f: FilterSettings,
        modeOptions: List<String>,
        allResolutions: List<Int>,
        resolutionLabels: List<String>,
    ) {
        updateControlValue(controls.hevcBlock, "HEVC / x265", modeOptions[f.hevcMode.coerceIn(0, 2)])
        updateSegmentedControl(ctx, colors, controls.hevcSegment, modeOptions, f.hevcMode.coerceIn(0, 2))
        updateControlValue(controls.hdrBlock, "HDR / Dolby Vision", modeOptions[f.hdrMode.coerceIn(0, 2)])
        updateSegmentedControl(ctx, colors, controls.hdrSegment, modeOptions, f.hdrMode.coerceIn(0, 2))
        val selectedResolutions = if (f.allowedResolutions.isEmpty()) allResolutions.toSet()
        else f.allowedResolutions.toSet()
        updateControlValue(
            controls.resolutionBlock,
            "Allowed resolutions",
            if (selectedResolutions.size == allResolutions.size) "Any" else "${selectedResolutions.size} selected",
        )
        updateChoiceChipGrid(
            ctx, colors, controls.resolutionGrid, resolutionLabels,
            RES_OPTIONS.indices.filterTo(mutableSetOf()) { RES_OPTIONS[it].first in selectedResolutions },
        )
    }

    private fun bindImpactViews(
        impact: FilterImpactEstimate?,
        summaryView: TextView,
        detailView: TextView,
        progressBar: ProgressBar,
        emptyMessage: String,
    ) {
        summaryView.text = when {
            impact == null -> "Run a stream lookup to preview how these filters affect links."
            impact.totalCandidates == 0 -> emptyMessage
            else -> "About ${impact.hidden} of ${impact.totalCandidates} links hidden" +
                if (impact.sampled) " (sampled)" else ""
        }
        if (impact == null || impact.totalCandidates <= 0) {
            progressBar.visibility = View.GONE
        } else {
            val kept = (impact.totalCandidates - impact.hidden).coerceIn(0, impact.totalCandidates)
            progressBar.visibility = View.VISIBLE
            progressBar.progress = ((kept * 1_000L) / impact.totalCandidates).toInt()
        }
        detailView.text = impact?.reasons.orEmpty().entries
            .sortedByDescending { it.value }
            .take(3)
            .joinToString(" · ") { "${it.key}: ${it.value}" }
            .ifBlank { "Updates as you change filters" }
    }

    private fun addSection(ctx: Context, colors: Palette, body: LinearLayout, label: String, card: LinearLayout) {
        body.addView(sectionLabel(ctx, colors, label))
        body.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })
    }

    private fun findSwitchView(view: View): Switch? {
        if (view is Switch) return view
        if (view !is ViewGroup) return null
        for (index in 0 until view.childCount) {
            findSwitchView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun applyPreset(ctx: Context, index: Int) {
        val all = RES_OPTIONS.map { it.first }
        saveSettings(ctx) {
            when (index) {
                1 -> {
                    filter = FilterSettings(
                        allowedResolutions = all.toMutableList(),
                        hideCam = true,
                    )
                    sort = SortSettings(preset = SortPreset.BEST_QUALITY.name)
                    sort.customOrder = SortCriteria.defaults()
                    filterPreset = "BEST_QUALITY"
                }
                2 -> {
                    filter = FilterSettings(
                        allowedResolutions = mutableListOf(720, 576, 480, 360, 240),
                        hideCam = true,
                    )
                    sort = SortSettings(preset = SortPreset.SMALLEST.name)
                    sort.customOrder = SortCriteria.forPreset(SortPreset.SMALLEST)
                    filterPreset = "DATA_SAVER"
                }
                else -> {
                    filter = FilterSettings()
                    sort = SortSettings()
                    filterPreset = "BALANCED"
                }
            }
        }
    }

    private fun keywordEditor(
        ctx: Context,
        colors: Palette,
        title: String,
        summary: String,
        values: List<String>,
        suggestions: List<String> = emptyList(),
        editDescription: String,
        onCancel: () -> Unit,
        onEdit: (MutableList<String>) -> Unit,
        onSuggestion: (String) -> Unit,
    ): View {
        val controls = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (suggestions.isNotEmpty()) {
            controls.addView(choiceChipGrid(
                ctx,
                colors,
                suggestions,
                suggestions.indices.filterTo(mutableSetOf()) { suggestion ->
                    values.any { it.equals(suggestions[suggestion], ignoreCase = true) }
                },
                columns = 4,
            ) { index -> onSuggestion(suggestions[index]) })
        }
        controls.addView(valueRow(
            ctx, colors, "Edit custom terms", values.joinToString(", ").ifBlank { "No terms" },
            if (values.isEmpty()) "Add" else "${values.size} terms",
        ) {
            keywordList(ctx, title, editDescription, values.joinToString(", "), onCancel = onCancel, onSave = onEdit)
        })
        val invalid = StreamFilter.invalidRegexPatterns(values)
        if (invalid.isNotEmpty()) {
            controls.addView(text(
                ctx,
                "Invalid regular expression: ${invalid.joinToString(", ")}",
                11f,
                colors.danger,
            ).apply { setPadding(dp(ctx, 12), dp(ctx, 4), dp(ctx, 12), dp(ctx, 6)) })
        }
        return controlBlock(
            ctx, colors, title,
            if (values.isEmpty()) "Off" else "${values.size} terms",
            summary,
            controls,
        )
    }
}
