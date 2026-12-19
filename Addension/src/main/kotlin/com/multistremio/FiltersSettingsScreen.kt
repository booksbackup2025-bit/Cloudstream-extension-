package com.multistremio

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView

internal object FiltersSettingsScreen {
    const val TAB_RESOLUTIONS = 0
    const val TAB_PLAYBACK = 1
    const val TAB_LANGUAGES = 2

    fun show(ctx: Context, initialTab: Int = TAB_RESOLUTIONS) =
        qualityPage(ctx, initialTab = initialTab.coerceIn(TAB_RESOLUTIONS, TAB_LANGUAGES))

    fun showAddon(
        ctx: Context,
        addon: AddonConfig,
        back: () -> Unit = { AddonsSettingsScreen.showAddon(ctx, addon) },
        initialTab: Int = TAB_RESOLUTIONS,
    ) = addonFiltersPage(ctx, addon, back, initialTab.coerceIn(TAB_RESOLUTIONS, TAB_LANGUAGES))

    fun showCatalog(
        ctx: Context,
        catalogKey: String,
        catalogTitle: String,
        back: () -> Unit,
        initialTab: Int = TAB_RESOLUTIONS,
    ) = catalogFiltersPage(ctx, catalogKey, catalogTitle, back, initialTab.coerceIn(TAB_RESOLUTIONS, TAB_LANGUAGES))

    internal fun addonFilterStatusLabel(addon: AddonConfig): String = when {
        addon.useUniversalFilter && addon.useAddonFilter -> "Universal + custom"
        addon.useUniversalFilter -> "Universal"
        addon.useAddonFilter -> "Custom only"
        else -> "Off"
    }

    internal fun catalogFilterStatusLabel(config: CatalogFilterConfig?): String =
        config?.statusLabel() ?: "Universal"

    internal fun summaryBadge(settings: Settings): String {
        val allowed = settings.filter.allowedResolutions
        return when {
            allowed.isEmpty() || allowed.size == RES_OPTIONS.size -> "All Qualities"
            allowed.size == 1 -> "${RES_OPTIONS.firstOrNull { it.res == allowed[0] }?.chipLabel ?: "${allowed[0]}p"} only"
            else -> "${allowed.size} qualities"
        }
    }

    private data class ResOption(
        val res: Int,
        val badge: String,
        val chipLabel: String,
        val subtitle: String,
    )

    private val RES_OPTIONS = listOf(
        ResOption(2160, "4K", "4K", "2160p UHD"),
        ResOption(1440, "2K", "1440p", "1440p QHD"),
        ResOption(1080, "FHD", "1080p", "1080p HD"),
        ResOption(720, "HD", "720p", "720p HD"),
        ResOption(576, "576p", "576p", "576p SD"),
        ResOption(480, "SD", "480p", "480p SD"),
        ResOption(360, "360p", "360p", "360p Low"),
        ResOption(240, "240p", "240p", "240p Low"),
        ResOption(0, "?", "Unknown", "Unlabeled"),
    )

    private val COMMON_LANGUAGES = listOf(
        "hi" to "Hindi",
        "en" to "English",
        "ta" to "Tamil",
        "te" to "Telugu",
        "ml" to "Malayalam",
        "kn" to "Kannada",
        "bn" to "Bengali",
        "mr" to "Marathi",
        "pa" to "Punjabi",
        "gu" to "Gujarati",
        "ur" to "Urdu",
        "or" to "Odia",
        "ja" to "Japanese",
        "ko" to "Korean",
        "zh" to "Chinese",
        "es" to "Spanish",
        "fr" to "French",
        "de" to "German",
        "it" to "Italian",
        "pt" to "Portuguese",
        "ru" to "Russian",
        "ar" to "Arabic",
        "tr" to "Turkish",
        "th" to "Thai",
        "id" to "Indonesian",
        "tl" to "Filipino",
    )

    private val MIN_SIZE_PRESETS = listOf(
        0 to "No Min",
        200 to "200 MB",
        500 to "500 MB",
        1024 to "1 GB",
        2048 to "2 GB",
        5120 to "5 GB",
    )

    private val MAX_SIZE_PRESETS = listOf(
        0 to "Unlimited",
        2 to "2 GB",
        5 to "5 GB",
        10 to "10 GB",
        20 to "20 GB",
        40 to "40 GB",
        80 to "80 GB",
    )

    private val PER_ADDON_LIMIT_PRESETS = listOf(
        0 to "All",
        1 to "1",
        2 to "2",
        3 to "3",
        5 to "5",
    )

    private fun qualityPage(ctx: Context, initialTab: Int = TAB_RESOLUTIONS) {
        val current = Config.snapshot()
        settingsPage(
            ctx,
            key = "page:filters",
            title = "Quality & Languages",
            description = "Filter video resolutions, stream limits, and playback preferences for this profile.",
            back = { MainMenuSettingsScreen.show(ctx) },
            eyebrow = "ADDENSION  /  STREAMS",
            headerBadge = summaryBadge(current),
        ) { body, colors ->
            filtersBody(ctx, colors, Config.snapshot(), body, initialTab)
        }
    }

    private fun addonFiltersPage(
        ctx: Context,
        addon: AddonConfig,
        back: () -> Unit,
        initialTab: Int = TAB_RESOLUTIONS,
    ) {
        val current = Config.snapshot().addons.firstOrNull { it.id == addon.id } ?: addon
        settingsPage(
            ctx,
            key = "page:addon-filters:${current.id}",
            title = "${current.name} filters",
            description = "Toggle the universal filter or define stream rules specifically for ${current.name}.",
            back = back,
            eyebrow = "ADDENSION  /  ADDON FILTERS",
            headerBadge = addonFilterStatusLabel(current),
        ) { body, colors ->
            addonFiltersBody(ctx, colors, Config.snapshot(), current, body, back, initialTab)
        }
    }

    private fun catalogFiltersPage(
        ctx: Context,
        catalogKey: String,
        catalogTitle: String,
        back: () -> Unit,
        initialTab: Int = TAB_RESOLUTIONS,
    ) {
        val current = Config.snapshot().catalogFilters[catalogKey]
        settingsPage(
            ctx,
            key = "page:catalog-filters:$catalogKey",
            title = "$catalogTitle filter",
            description = "Use the universal Quality & Languages rules or customize them only for this catalog row.",
            back = back,
            eyebrow = "ADDENSION  /  CATALOG FILTER",
            headerBadge = catalogFilterStatusLabel(current),
        ) { body, colors ->
            catalogFiltersBody(ctx, colors, Config.snapshot(), catalogKey, catalogTitle, body, back, initialTab)
        }
    }

    internal fun body(
        ctx: Context,
        colors: Palette,
        settings: Settings,
        body: LinearLayout,
    ) = filtersBody(ctx, colors, settings, body, TAB_RESOLUTIONS)

    private class UnifiedControlHandles(
        val hevcSegment: View,
        val hdrSegment: View,
        val hevcBlock: View,
        val hdrBlock: View,
        val resolutionBlock: View,
        val resolutionCards: Map<Int, LinearLayout>,
        val resolutionBadges: Map<Int, TextView>,
        val resolutionChecks: Map<Int, ImageView>,
        val minSizeBlock: View,
        val minSizeChips: Map<Int, TextView>,
        val maxSizeBlock: View,
        val maxSizeChips: Map<Int, TextView>,
        val maxPerAddonBlock: View,
        val maxPerAddonChips: Map<Int, TextView>,
        val hideMagnetsSwitch: Switch?,
        val langHeaderBadge: TextView?,
        val langFilterChips: MutableMap<String, TextView>,
        val langOrderChips: MutableMap<String, TextView>,
        val strictLanguageSwitch: Switch?,
        val syncCallbacks: MutableList<() -> Unit> = mutableListOf(),
    )

    private fun buildTabSwitcher(
        ctx: Context,
        colors: Palette,
        activeTab: Int,
        onSelect: (Int) -> Unit,
    ): LinearLayout {
        val tabs = listOf(
            Triple(TAB_RESOLUTIONS, "Resolutions\n& Limits", "rows"),
            Triple(TAB_PLAYBACK, "Playback\n& Order", "play"),
            Triple(TAB_LANGUAGES, "Audio\nLanguages", "caption"),
        )
        val buttons = mutableListOf<LinearLayout>()
        val iconViews = mutableListOf<ImageView>()
        val labelViews = mutableListOf<TextView>()

        fun applySelection(selected: Int) {
            buttons.forEachIndexed { idx, btn ->
                val isSelected = idx == selected
                val normalBg = if (isSelected) {
                    GradientDrawable().apply {
                        setColor(if (colors.isDark) colors.surfaceTinted else colors.surface)
                        cornerRadius = dp(ctx, 11).toFloat()
                        setStroke(dp(ctx, 1).coerceAtLeast(2), colors.accent)
                    }
                } else {
                    plainRipple(ctx, colors, 11)
                }
                btn.background = focusAwareBackground(ctx, colors, normalBg, 11)
                btn.contentDescription = "${tabs[idx].second.replace('\n', ' ')}, ${if (isSelected) "selected" else "tab"}"
                val fg = if (isSelected) colors.primary else colors.secondary
                iconViews[idx].setImageDrawable(
                    SettingsIcons.ALL[tabs[idx].third]?.let { path ->
                        IconDrawable(path, if (isSelected) colors.accent else colors.secondary)
                    },
                )
                labelViews[idx].setTextColor(fg)
                labelViews[idx].setTypeface(labelViews[idx].typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4))
            background = cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 14)

            tabs.forEachIndexed { idx, (tabIndex, label, iconName) ->
                val iconView = ImageView(ctx).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val labelView = text(ctx, label, 11.5f, colors.secondary).apply {
                    gravity = Gravity.CENTER
                    maxLines = 2
                }
                val btn = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(ctx, 50)
                    tag = "ql-tab:$tabIndex"
                    setPadding(dp(ctx, 6), dp(ctx, 7), dp(ctx, 6), dp(ctx, 7))
                    isClickable = true
                    isFocusable = true
                    addView(iconView, LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply {
                        bottomMargin = dp(ctx, 3)
                    })
                    addView(labelView)
                    setOnClickListener {
                        applySelection(tabIndex)
                        onSelect(tabIndex)
                    }
                }
                buttons += btn
                iconViews += iconView
                labelViews += labelView
                addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(ctx, 4)
                })
            }
            applySelection(activeTab)
        }
    }

    private fun filtersBody(
        ctx: Context,
        colors: Palette,
        settings: Settings,
        body: LinearLayout,
        initialTab: Int,
    ) {
        val f = settings.filter
        var activeTab = initialTab
        val again = { qualityPage(ctx, activeTab) }
        val modeOptions = listOf("Any", "Hide", "Only")
        val presetOptions = listOf("Balanced", "Best", "Saver", "Custom")
        lateinit var presetSegment: View
        lateinit var presetBlock: View
        lateinit var impactSummaryView: TextView
        lateinit var impactDetailView: TextView
        lateinit var impactProgressBar: ProgressBar
        lateinit var handles: UnifiedControlHandles

        val tabResolutions = vertical(ctx)
        val tabPlayback = vertical(ctx)
        val tabLanguages = vertical(ctx)

        fun showTab(index: Int) {
            activeTab = index
            tabResolutions.visibility = if (index == TAB_RESOLUTIONS) View.VISIBLE else View.GONE
            tabPlayback.visibility = if (index == TAB_PLAYBACK) View.VISIBLE else View.GONE
            tabLanguages.visibility = if (index == TAB_LANGUAGES) View.VISIBLE else View.GONE
        }

        body.addView(
            buildTabSwitcher(ctx, colors, activeTab) { selected -> showTab(selected) },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) },
        )

        fun refreshIndicators() {
            val current = Config.snapshot()
            val presetIdx = when (current.filterPreset.uppercase()) {
                "BEST_QUALITY" -> 1
                "DATA_SAVER" -> 2
                "CUSTOM" -> 3
                else -> 0
            }
            updateControlValue(presetBlock, "Quick preset", presetOptions[presetIdx])
            updateSegmentedControl(ctx, colors, presetSegment, presetOptions, presetIdx)
            updateShellHeaderBadge(SettingsDialogHost.currentScreenRoot(), summaryBadge(current))
            refreshUnifiedHandles(ctx, colors, handles, current.filter, current.sort, modeOptions)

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

        // Quick preset + impact card inside Resolutions & Limits
        val presetCard = settingsCard(ctx, colors)
        val initialPresetIdx = when (settings.filterPreset.uppercase()) {
            "BEST_QUALITY" -> 1
            "DATA_SAVER" -> 2
            "CUSTOM" -> 3
            else -> 0
        }
        presetSegment = segmentedControl(ctx, colors, presetOptions, initialPresetIdx) { index ->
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
                else -> {
                    saveSettings(ctx) { filterPreset = "CUSTOM" }
                    refreshIndicators()
                }
            }
        }
        presetBlock = controlBlock(
            ctx, colors, "Quick preset", presetOptions[initialPresetIdx],
            "Applies balanced defaults for both filtering and sorting.",
            presetSegment,
        )
        addCardRow(ctx, colors, presetCard, presetBlock)
        addSection(ctx, colors, tabResolutions, "Quick preset", presetCard)

        val impact = StreamDiagnostics.filterImpact(
            f,
            settings.addonFilterRules(),
            settings.addonLimits(),
            settings.addonFilterRulesById(),
            settings.addonLimitsById(),
        )
        val impactCard = vertical(ctx, dp(ctx, 13)).apply {
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 14)
            impactSummaryView = text(ctx, "", 13f, colors.primary, true)
            addView(impactSummaryView)
            impactProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1_000
                progressTintList = ColorStateList.valueOf(colors.accent)
                progressBackgroundTintList = ColorStateList.valueOf(withAlpha(colors.secondary, 45))
            }
            addView(
                impactProgressBar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 6)).apply {
                    topMargin = dp(ctx, 7)
                    bottomMargin = dp(ctx, 5)
                },
            )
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
        tabResolutions.addView(
            impactCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(ctx, 4)
            },
        )

        handles = buildTabbedControls(
            ctx = ctx,
            colors = colors,
            resolutionsTab = tabResolutions,
            playbackTab = tabPlayback,
            languagesTab = tabLanguages,
            f = f,
            s = settings.sort,
            includeMaxTotal = true,
            includeAddonPriority = settings.addons.size >= 2,
            maxPerAddonTitle = "Maximum results per addon",
            readFilter = { Config.snapshot().filter },
            readSort = { Config.snapshot().sort },
            updateFilter = { update ->
                saveSettings(ctx) {
                    filter.update()
                    if (!filterPreset.equals("CUSTOM", ignoreCase = true)) filterPreset = "CUSTOM"
                }
            },
            updateSort = { update ->
                saveSettings(ctx) {
                    sort.update()
                    if (!filterPreset.equals("CUSTOM", ignoreCase = true)) filterPreset = "CUSTOM"
                }
            },
            onCancelNavigation = again,
            onControlChanged = { refreshIndicators() },
            onAfterDialogEdit = again,
        )

        // Preserve Per-Addon Universal Filter section on tab 0
        if (settings.addons.isNotEmpty()) {
            val perAddonCard = settingsCard(ctx, colors)
            if (settings.addons.size >= 2) {
                val enabledCount = settings.addons.count { it.useUniversalFilter }
                addCardRow(
                    ctx, colors, perAddonCard,
                    valueRow(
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
                            saveSettings(ctx) {
                                addons.forEach {
                                    it.useUniversalFilter = enableAll
                                    if (enableAll) it.useAddonFilter = false
                                }
                            }
                            again()
                        }
                    },
                )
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
                addCardRow(
                    ctx, colors, perAddonCard,
                    switchActionRow(
                        ctx = ctx,
                        colors = colors,
                        title = addon.name,
                        summary = summaryFor(addon.useUniversalFilter),
                        value = addonFilterStatusLabel(addon),
                        checked = addon.useUniversalFilter,
                        switchDescription = "Use universal filter for ${addon.name}",
                        actionDescription = "Open ${addon.name} filters",
                        onAction = { addonFiltersPage(ctx, addon, { qualityPage(ctx, activeTab) }) },
                    ) { enabled, updateDisplay ->
                        saveSettings(ctx) {
                            addons.firstOrNull { it.id == addon.id }?.let { target ->
                                target.useUniversalFilter = enabled
                                if (enabled) target.useAddonFilter = false
                            }
                        }
                        val updated = Config.snapshot().addons.firstOrNull { it.id == addon.id }
                            ?: addon.copy(useUniversalFilter = enabled, useAddonFilter = if (enabled) false else addon.useAddonFilter)
                        updateDisplay(summaryFor(updated.useUniversalFilter), addonFilterStatusLabel(updated))
                        refreshIndicators()
                    },
                )
            }
            addSection(ctx, colors, tabResolutions, "Universal filter per addon", perAddonCard)
        }

        body.addView(tabResolutions)
        body.addView(tabPlayback)
        body.addView(tabLanguages)
        showTab(activeTab)
    }

    private fun addonFiltersBody(
        ctx: Context,
        colors: Palette,
        settings: Settings,
        addon: AddonConfig,
        body: LinearLayout,
        back: () -> Unit,
        initialTab: Int,
    ) {
        val a = settings.addons.firstOrNull { it.id == addon.id } ?: addon
        var activeTab = initialTab
        val again = { addonFiltersPage(ctx, a, back, activeTab) }
        val modeOptions = listOf("Any", "Hide", "Only")

        var syncingCustomToggle = false
        lateinit var customToggleRow: View
        var customToggleSwitch: Switch? = null
        lateinit var impactSummaryView: TextView
        lateinit var impactDetailView: TextView
        lateinit var impactProgressBar: ProgressBar
        lateinit var handles: UnifiedControlHandles

        val tabResolutions = vertical(ctx)
        val tabPlayback = vertical(ctx)
        val tabLanguages = vertical(ctx)
        val customSectionContainer = vertical(ctx)
        lateinit var universalActiveCard: View

        fun showTab(index: Int) {
            activeTab = index
            tabResolutions.visibility = if (index == TAB_RESOLUTIONS) View.VISIBLE else View.GONE
            tabPlayback.visibility = if (index == TAB_PLAYBACK) View.VISIBLE else View.GONE
            tabLanguages.visibility = if (index == TAB_LANGUAGES) View.VISIBLE else View.GONE
        }

        fun applyUniversalVisibility(useUniversal: Boolean) {
            universalActiveCard.visibility = if (useUniversal) View.VISIBLE else View.GONE
            customToggleRow.visibility = if (useUniversal) View.GONE else View.VISIBLE
            customSectionContainer.visibility = if (useUniversal) View.GONE else View.VISIBLE
        }

        fun saveAddon(block: AddonConfig.() -> Unit) {
            saveSettings(ctx) { addons.firstOrNull { it.id == a.id }?.block() }
        }

        fun refreshAddonIndicators() {
            val currentSettings = Config.snapshot()
            val currentIndex = currentSettings.addons.indexOfFirst { it.id == a.id }
            val currentAddon = if (currentIndex >= 0) currentSettings.addons[currentIndex] else a
            updateShellHeaderBadge(SettingsDialogHost.currentScreenRoot(), addonFilterStatusLabel(currentAddon))
            applyUniversalVisibility(currentAddon.useUniversalFilter)
            refreshUnifiedHandles(ctx, colors, handles, currentAddon.addonFilter, currentSettings.sort, modeOptions)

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
        addCardRow(
            ctx, colors, behaviorCard,
            switchRow(
                ctx, colors,
                "Use universal filter",
                "Also require streams to pass the global Quality & Languages rules (on by default)",
                a.useUniversalFilter,
            ) { enabled ->
                saveAddon {
                    useUniversalFilter = enabled
                    if (enabled) useAddonFilter = false
                }
                refreshAddonIndicators()
            },
        )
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
        addCardRow(
            ctx, colors, behaviorCard,
            valueRow(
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
            },
        )
        addCardRow(
            ctx, colors, behaviorCard,
            valueRow(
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
            },
        )
        addSection(ctx, colors, body, "Filter behavior", behaviorCard)

        universalActiveCard = vertical(ctx, dp(ctx, 13)).apply {
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 14)
            addView(text(ctx, "Universal filter is active", 13.5f, colors.primary, true))
            addView(text(
                ctx,
                "${a.name} is using the global Quality & Languages rules. Turn off \"Use universal filter\" above to configure addon-specific filters.",
                12f,
                colors.secondary,
            ).apply { setPadding(0, dp(ctx, 4), 0, 0) })
        }
        body.addView(
            universalActiveCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) },
        )

        customSectionContainer.addView(
            buildTabSwitcher(ctx, colors, activeTab) { selected -> showTab(selected) },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) },
        )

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
        val impactCard = vertical(ctx, dp(ctx, 13)).apply {
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 14)
            impactSummaryView = text(ctx, "", 13f, colors.primary, true)
            addView(impactSummaryView)
            impactProgressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1_000
                progressTintList = ColorStateList.valueOf(colors.accent)
                progressBackgroundTintList = ColorStateList.valueOf(withAlpha(colors.secondary, 45))
            }
            addView(
                impactProgressBar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 6)).apply {
                    topMargin = dp(ctx, 7)
                    bottomMargin = dp(ctx, 5)
                },
            )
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
        tabResolutions.addView(
            impactCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(ctx, 4)
            },
        )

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

        handles = buildTabbedControls(
            ctx = ctx,
            colors = colors,
            resolutionsTab = tabResolutions,
            playbackTab = tabPlayback,
            languagesTab = tabLanguages,
            f = a.addonFilter,
            s = settings.sort,
            includeMaxTotal = false,
            includeAddonPriority = false,
            maxPerAddonTitle = "Maximum results from this addon",
            maxPerAddonSummary = maxPerAddonSummary,
            readFilter = { Config.snapshot().addons.firstOrNull { it.id == a.id }?.addonFilter ?: FilterSettings() },
            readSort = { Config.snapshot().sort },
            updateFilter = { update ->
                saveAddon {
                    useAddonFilter = true
                    addonFilter.update()
                }
            },
            updateSort = { update -> saveSettings(ctx) { sort.update() } },
            onCancelNavigation = again,
            onControlChanged = { refreshAddonIndicators() },
            onAfterDialogEdit = again,
        )

        customSectionContainer.addView(tabResolutions)
        customSectionContainer.addView(tabPlayback)
        customSectionContainer.addView(tabLanguages)
        body.addView(customSectionContainer)
        showTab(activeTab)
        applyUniversalVisibility(a.useUniversalFilter)
    }

    private fun catalogFiltersBody(
        ctx: Context,
        colors: Palette,
        settings: Settings,
        catalogKey: String,
        catalogTitle: String,
        body: LinearLayout,
        back: () -> Unit,
        initialTab: Int,
    ) {
        val currentCfg = settings.catalogFilters[catalogKey] ?: CatalogFilterConfig()
        var activeTab = initialTab
        val again = { catalogFiltersPage(ctx, catalogKey, catalogTitle, back, activeTab) }
        val modeOptions = listOf("Any", "Hide", "Only")

        var syncingCustomToggle = false
        lateinit var customToggleRow: View
        var customToggleSwitch: Switch? = null
        lateinit var handles: UnifiedControlHandles

        val tabResolutions = vertical(ctx)
        val tabPlayback = vertical(ctx)
        val tabLanguages = vertical(ctx)
        val customSectionContainer = vertical(ctx)
        lateinit var universalActiveCard: View

        fun showTab(index: Int) {
            activeTab = index
            tabResolutions.visibility = if (index == TAB_RESOLUTIONS) View.VISIBLE else View.GONE
            tabPlayback.visibility = if (index == TAB_PLAYBACK) View.VISIBLE else View.GONE
            tabLanguages.visibility = if (index == TAB_LANGUAGES) View.VISIBLE else View.GONE
        }

        fun applyUniversalVisibility(useUniversal: Boolean) {
            universalActiveCard.visibility = if (useUniversal) View.VISIBLE else View.GONE
            customToggleRow.visibility = if (useUniversal) View.GONE else View.VISIBLE
            customSectionContainer.visibility = if (useUniversal) View.GONE else View.VISIBLE
        }

        fun ensureCatalogConfig(target: Settings): CatalogFilterConfig =
            target.catalogFilters.getOrPut(catalogKey) {
                CatalogFilterConfig(
                    useUniversalFilter = true,
                    useCatalogFilter = false,
                    filter = target.filter.deepCopy(),
                    sort = target.sort.deepCopy(),
                )
            }

        fun saveCatalog(block: CatalogFilterConfig.() -> Unit) {
            saveSettings(ctx) {
                val cfg = ensureCatalogConfig(this)
                cfg.block()
            }
        }

        fun refreshCatalogIndicators() {
            val updated = Config.snapshot().catalogFilters[catalogKey] ?: CatalogFilterConfig()
            updateShellHeaderBadge(SettingsDialogHost.currentScreenRoot(), catalogFilterStatusLabel(updated))
            applyUniversalVisibility(updated.useUniversalFilter)
            refreshUnifiedHandles(ctx, colors, handles, updated.filter, updated.sort, modeOptions)

            customToggleSwitch?.let { toggle ->
                if (toggle.isChecked != updated.useCatalogFilter) {
                    syncingCustomToggle = true
                    toggle.isChecked = updated.useCatalogFilter
                    syncingCustomToggle = false
                }
            }
            customToggleRow.contentDescription =
                "Enable catalog-specific filter, ${if (updated.useCatalogFilter) "on" else "off"}"
        }

        val behaviorCard = settingsCard(ctx, colors)
        addCardRow(
            ctx, colors, behaviorCard,
            switchRow(
                ctx, colors,
                "Use universal filter",
                "Apply global Quality & Languages rules to titles opened from this catalog",
                currentCfg.useUniversalFilter,
            ) { enabled ->
                saveCatalog {
                    useUniversalFilter = enabled
                    if (enabled) useCatalogFilter = false
                }
                refreshCatalogIndicators()
            },
        )
        customToggleRow = switchRow(
            ctx, colors,
            "Enable catalog-specific filter",
            "Use the custom Quality & Languages rules below for this catalog row",
            currentCfg.useCatalogFilter,
        ) { enabled ->
            if (!syncingCustomToggle) {
                saveCatalog { useCatalogFilter = enabled }
                refreshCatalogIndicators()
            }
        }
        customToggleSwitch = findSwitchView(customToggleRow)
        addCardRow(ctx, colors, behaviorCard, customToggleRow)
        addCardRow(
            ctx, colors, behaviorCard,
            valueRow(
                ctx, colors,
                "Copy universal filter",
                "Copy global rules as a standalone filter for $catalogTitle (turns universal off)",
                "Copy",
            ) {
                saveSettings(ctx) {
                    catalogFilters[catalogKey] = CatalogFilterConfig(
                        useUniversalFilter = false,
                        useCatalogFilter = true,
                        filter = filter.deepCopy(),
                        sort = sort.deepCopy(),
                    )
                }
                toast(ctx, "Copied universal rules to $catalogTitle as a catalog-only filter.")
                again()
            },
        )
        addCardRow(
            ctx, colors, behaviorCard,
            valueRow(
                ctx, colors,
                "Reset catalog filter",
                "Remove custom rules and use the universal filter again",
                "Reset",
                tone = StatusTone.Danger,
            ) {
                confirm(
                    ctx,
                    "Reset $catalogTitle filter?",
                    "This removes the catalog-specific rules and restores the universal Quality & Languages filter.",
                    onCancel = again,
                ) {
                    saveSettings(ctx) { catalogFilters.remove(catalogKey) }
                    again()
                }
            },
        )
        addSection(ctx, colors, body, "Filter behavior", behaviorCard)

        universalActiveCard = vertical(ctx, dp(ctx, 13)).apply {
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 14)
            addView(text(ctx, "Universal filter is active", 13.5f, colors.primary, true))
            addView(text(
                ctx,
                "$catalogTitle is using the global Quality & Languages rules. Turn off \"Use universal filter\" above to configure catalog-specific filters.",
                12f,
                colors.secondary,
            ).apply { setPadding(0, dp(ctx, 4), 0, 0) })
        }
        body.addView(
            universalActiveCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) },
        )

        customSectionContainer.addView(
            buildTabSwitcher(ctx, colors, activeTab) { selected -> showTab(selected) },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) },
        )

        handles = buildTabbedControls(
            ctx = ctx,
            colors = colors,
            resolutionsTab = tabResolutions,
            playbackTab = tabPlayback,
            languagesTab = tabLanguages,
            f = currentCfg.filter,
            s = currentCfg.sort,
            includeMaxTotal = true,
            includeAddonPriority = false,
            maxPerAddonTitle = "Maximum results per addon",
            readFilter = { Config.snapshot().catalogFilters[catalogKey]?.filter ?: Config.snapshot().filter },
            readSort = { Config.snapshot().catalogFilters[catalogKey]?.sort ?: Config.snapshot().sort },
            updateFilter = { update ->
                saveCatalog {
                    useCatalogFilter = true
                    filter.update()
                }
            },
            updateSort = { update ->
                saveCatalog {
                    useCatalogFilter = true
                    sort.update()
                }
            },
            onCancelNavigation = again,
            onControlChanged = { refreshCatalogIndicators() },
            onAfterDialogEdit = again,
        )

        customSectionContainer.addView(tabResolutions)
        customSectionContainer.addView(tabPlayback)
        customSectionContainer.addView(tabLanguages)
        body.addView(customSectionContainer)
        showTab(activeTab)
        applyUniversalVisibility(currentCfg.useUniversalFilter)
    }

    private fun buildTabbedControls(
        ctx: Context,
        colors: Palette,
        resolutionsTab: LinearLayout,
        playbackTab: LinearLayout,
        languagesTab: LinearLayout,
        f: FilterSettings,
        s: SortSettings,
        includeMaxTotal: Boolean,
        includeAddonPriority: Boolean,
        maxPerAddonTitle: String,
        maxPerAddonSummary: String = "0 means no per-addon limit",
        readFilter: () -> FilterSettings,
        readSort: () -> SortSettings,
        updateFilter: (FilterSettings.() -> Unit) -> Unit,
        updateSort: (SortSettings.() -> Unit) -> Unit,
        onCancelNavigation: () -> Unit,
        onControlChanged: () -> Unit,
        onAfterDialogEdit: () -> Unit,
    ): UnifiedControlHandles {
        val modeOptions = listOf("Any", "Hide", "Only")
        val allResolutions = RES_OPTIONS.map { it.res }
        val selectedResolutions = if (f.allowedResolutions.isEmpty()) allResolutions.toSet() else f.allowedResolutions.toSet()

        // ---------------- TAB 0: RESOLUTIONS & LIMITS ----------------
        val resCard = settingsCard(ctx, colors)
        val resCardsMap = linkedMapOf<Int, LinearLayout>()
        val resBadgesMap = linkedMapOf<Int, TextView>()
        val resChecksMap = linkedMapOf<Int, ImageView>()

        val resGrid = vertical(ctx)
        RES_OPTIONS.chunked(2).forEachIndexed { rowIdx, pair ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                if (rowIdx > 0) setPadding(0, dp(ctx, 7), 0, 0)
            }
            pair.forEachIndexed { colIdx, opt ->
                val isSelected = opt.res in selectedResolutions
                val badgeView = text(ctx, opt.badge, 10.5f, if (isSelected) colors.onAccent() else colors.secondary, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(ctx, 7), dp(ctx, 3), dp(ctx, 7), dp(ctx, 3))
                    background = cardDrawable(
                        ctx,
                        if (isSelected) colors.accent else colors.surfaceElevated,
                        Color.TRANSPARENT,
                        7,
                    )
                }
                val titleView = text(ctx, opt.chipLabel, 13f, colors.primary, true).apply { maxLines = 1 }
                val subView = text(ctx, opt.subtitle, 10.5f, colors.secondary).apply { maxLines = 1 }
                val textCol = vertical(ctx).apply {
                    addView(titleView)
                    addView(subView)
                }
                val checkView = ImageView(ctx).apply {
                    setImageDrawable(
                        SettingsIcons.ALL["check"]?.let { path ->
                            IconDrawable(path, colors.onAccent())
                        },
                    )
                    setPadding(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isSelected) colors.accent else Color.TRANSPARENT)
                        setStroke(dp(ctx, 1).coerceAtLeast(2), if (isSelected) colors.accent else colors.cardStroke)
                    }
                    alpha = if (isSelected) 1f else 0.45f
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(ctx, 50)
                    setPadding(dp(ctx, 9), dp(ctx, 8), dp(ctx, 9), dp(ctx, 8))
                    background = focusAwareBackground(
                        ctx,
                        colors,
                        cardDrawable(
                            ctx,
                            if (isSelected) colors.surfaceTinted else colors.surfaceElevated,
                            if (isSelected) colors.accent else colors.cardStroke,
                            11,
                        ),
                        11,
                    )
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${opt.chipLabel}, ${if (isSelected) "selected" else "not selected"}"
                    addView(badgeView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(ctx, 7)
                    })
                    addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(ctx, 6)
                    })
                    addView(checkView, LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)))
                    setOnClickListener {
                        val current = readFilter().allowedResolutions
                        val allowed = if (current.isEmpty()) allResolutions.toMutableSet() else current.toMutableSet()
                        if (opt.res in allowed) {
                            if (allowed.size <= 1) {
                                toast(ctx, "Keep at least one resolution selected.")
                                return@setOnClickListener
                            }
                            allowed.remove(opt.res)
                        } else {
                            allowed.add(opt.res)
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
                }
                titleView.setOnClickListener { card.performClick() }
                titleView.isFocusable = false
                resCardsMap[opt.res] = card
                resBadgesMap[opt.res] = badgeView
                resChecksMap[opt.res] = checkView
                row.addView(
                    card,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(ctx, 7)
                    },
                )
            }
            if (pair.size == 1) {
                row.addView(
                    View(ctx),
                    LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(ctx, 7) },
                )
            }
            resGrid.addView(row)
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
        val resContainer = vertical(ctx).apply {
            addView(resGrid)
            addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    setPadding(0, dp(ctx, 8), 0, 0)
                    addView(anyResolutionAction)
                },
            )
        }
        val resolutionBlock = controlBlock(
            ctx, colors,
            "Allowed resolutions",
            if (selectedResolutions.size == allResolutions.size) "Any" else "${selectedResolutions.size} selected",
            "Keep only streams matching the resolutions you select.",
            resContainer,
        )
        addCardRow(ctx, colors, resCard, resolutionBlock)
        addSection(ctx, colors, resolutionsTab, "Allowed resolutions", resCard)

        // Content Filters Card
        val contentCard = settingsCard(ctx, colors)
        addCardRow(
            ctx, colors, contentCard,
            switchRow(ctx, colors, "Hide CAM / telesync", "Exclude bootleg cinema recordings and telesyncs", f.hideCam) { enabled ->
                updateFilter { hideCam = enabled }
                onControlChanged()
            },
        )
        val hideMagnetsRow = switchRow(
            ctx, colors, "Hide magnet links", "Remove peer-to-peer torrent magnet links", f.hideMagnets,
        ) { enabled ->
            if (readFilter().hideMagnets != enabled) {
                updateFilter { hideMagnets = enabled }
                onControlChanged()
            }
        }
        val hideMagnetsSwitch = findSwitchView(hideMagnetsRow)
        addCardRow(ctx, colors, contentCard, hideMagnetsRow)
        addCardRow(
            ctx, colors, contentCard,
            switchRow(ctx, colors, "Hide uncached debrid links", "Keep cached debrid links and direct sources", f.hideUncachedDebrid) { enabled ->
                updateFilter { hideUncachedDebrid = enabled }
                onControlChanged()
            },
        )
        val hevcSegment = segmentedControl(ctx, colors, modeOptions, f.hevcMode.coerceIn(0, 2)) { mode ->
            updateFilter { hevcMode = mode }
            onControlChanged()
        }
        val hevcBlock = controlBlock(
            ctx, colors, "HEVC / x265", modeOptions[f.hevcMode.coerceIn(0, 2)],
            "Control streams encoded with HEVC.",
            hevcSegment,
        )
        addCardRow(ctx, colors, contentCard, hevcBlock)
        val hdrSegment = segmentedControl(ctx, colors, modeOptions, f.hdrMode.coerceIn(0, 2)) { mode ->
            updateFilter { hdrMode = mode }
            onControlChanged()
        }
        val hdrBlock = controlBlock(
            ctx, colors, "HDR / Dolby Vision", modeOptions[f.hdrMode.coerceIn(0, 2)],
            "Control HDR and Dolby Vision streams.",
            hdrSegment,
        )
        addCardRow(ctx, colors, contentCard, hdrBlock)
        addSection(ctx, colors, resolutionsTab, "Content filters", contentCard)

        // Stream Limits Card (preset chips matching screenshots + custom dialogs)
        val limitsCard = settingsCard(ctx, colors)
        val minSizeChips = linkedMapOf<Int, TextView>()
        val minSizeContainer = buildPresetChipWrap(ctx, colors, MIN_SIZE_PRESETS, f.minSizeMb, minSizeChips) { chosenMb ->
            updateFilter { minSizeMb = chosenMb }
            onControlChanged()
        }
        minSizeContainer.addView(
            actionPill(ctx, colors, "Custom") {
                val current = readFilter().minSizeMb
                boundedNumber(
                    ctx, "Minimum file size (MB; 0 = off)", current, 0, 1_000_000,
                    "Enter a whole number from 0 to 1,000,000 MB.",
                    onCancel = onCancelNavigation,
                ) { value ->
                    updateFilter { minSizeMb = value }
                    onAfterDialogEdit()
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, 6)
            },
        )
        val minSizeBlock = controlBlock(
            ctx, colors, "Minimum file size", minSizeLabel(f.minSizeMb),
            "Exclude files smaller than this threshold.",
            minSizeContainer,
        )
        addCardRow(ctx, colors, limitsCard, minSizeBlock)

        val maxSizeChips = linkedMapOf<Int, TextView>()
        val maxSizeContainer = buildPresetChipWrap(ctx, colors, MAX_SIZE_PRESETS, f.maxSizeGb, maxSizeChips) { chosenGb ->
            updateFilter { maxSizeGb = chosenGb }
            onControlChanged()
        }
        maxSizeContainer.addView(
            actionPill(ctx, colors, "Custom") {
                val current = readFilter().maxSizeGb
                boundedNumber(
                    ctx, "Maximum file size (GB; 0 = off)", current, 0, 1_000_000,
                    "Enter a whole number from 0 to 1,000,000 GB.",
                    onCancel = onCancelNavigation,
                ) { value ->
                    updateFilter { maxSizeGb = value }
                    onAfterDialogEdit()
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, 6)
            },
        )
        val maxSizeBlock = controlBlock(
            ctx, colors, "Maximum file size", maxSizeLabel(f.maxSizeGb),
            "Exclude files exceeding this threshold.",
            maxSizeContainer,
        )
        addCardRow(ctx, colors, limitsCard, maxSizeBlock)

        addCardRow(
            ctx, colors, limitsCard,
            switchRow(
                ctx, colors, "Strict file size",
                "Hide streams with unknown file size when a size limit is set",
                f.strictSize,
            ) { enabled ->
                updateFilter { strictSize = enabled }
                onControlChanged()
            },
        )

        val maxPerAddonChips = linkedMapOf<Int, TextView>()
        val maxPerAddonContainer = buildPresetChipWrap(ctx, colors, PER_ADDON_LIMIT_PRESETS, f.maxPerAddon, maxPerAddonChips) { chosen ->
            updateFilter { maxPerAddon = chosen }
            onControlChanged()
        }
        maxPerAddonContainer.addView(
            actionPill(ctx, colors, "Custom") {
                val current = readFilter().maxPerAddon
                boundedNumber(
                    ctx, "$maxPerAddonTitle (0 = off)", current, 0, 50_000,
                    "Enter a whole number from 0 to 50,000.",
                    onCancel = onCancelNavigation,
                ) { value ->
                    updateFilter { maxPerAddon = value }
                    onAfterDialogEdit()
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, 6)
            },
        )
        val maxPerAddonBlock = controlBlock(
            ctx, colors, maxPerAddonTitle, limit(f.maxPerAddon, ""),
            maxPerAddonSummary,
            maxPerAddonContainer,
        )
        addCardRow(ctx, colors, limitsCard, maxPerAddonBlock)

        if (includeMaxTotal) {
            addCardRow(
                ctx, colors, limitsCard,
                valueRow(
                    ctx, colors, "Maximum results total", "Applied after filtering and sorting", limit(f.maxTotal, ""),
                ) {
                    boundedNumber(
                        ctx, "Maximum results total (0 = off)", readFilter().maxTotal, 0, 50_000,
                        "Enter a whole number from 0 to 50,000.",
                        onCancel = onCancelNavigation,
                    ) { value ->
                        updateFilter { maxTotal = value }
                        onAfterDialogEdit()
                    }
                },
            )
        }
        addCardRow(
            ctx, colors, limitsCard,
            valueRow(
                ctx, colors, "Minimum seeders",
                "Streams without seeder data are kept unless Strict seeders is on",
                limit(f.minSeeders, ""),
            ) {
                boundedNumber(
                    ctx, "Minimum seeders (0 = off)", readFilter().minSeeders, 0, 10_000_000,
                    "Enter a whole number from 0 to 10,000,000.",
                    onCancel = onCancelNavigation,
                ) { value ->
                    updateFilter { minSeeders = value }
                    onAfterDialogEdit()
                }
            },
        )
        addCardRow(
            ctx, colors, limitsCard,
            switchRow(
                ctx, colors, "Strict seeders",
                "Hide streams without seeder data when minimum seeders is set",
                f.strictSeeders,
            ) { enabled ->
                updateFilter { strictSeeders = enabled }
                onControlChanged()
            },
        )
        addSection(ctx, colors, resolutionsTab, "Stream limits", limitsCard)

        val keywordsCard = settingsCard(ctx, colors)
        addCardRow(
            ctx, colors, keywordsCard,
            keywordEditor(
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
            ),
        )
        addCardRow(
            ctx, colors, keywordsCard,
            keywordEditor(
                ctx, colors, "Require keywords (any)", "A stream must match at least one term",
                f.requireKeywords,
                editDescription = "Comma separated. Wrap regex in slashes, such as /x26[45]/. Leave empty to disable.",
                onCancel = onCancelNavigation,
                onEdit = { values ->
                    updateFilter { requireKeywords = values }
                    onAfterDialogEdit()
                },
                onSuggestion = {},
            ),
        )
        addSection(ctx, colors, resolutionsTab, "Keywords", keywordsCard)

        // ---------------- TAB 1: PLAYBACK & ORDER ----------------
        val orderCard = settingsCard(ctx, colors)
        val isCustomSort = s.preset.equals("CUSTOM", ignoreCase = true)
        addCardRow(
            ctx, colors, orderCard,
            controlBlock(
                ctx, colors, "Ordering mode", if (isCustomSort) "Custom" else "Preset",
                "Preset is simpler. Custom lets you rank each comparison rule.",
                segmentedControl(ctx, colors, listOf("Preset", "Custom"), if (isCustomSort) 1 else 0) { index ->
                    updateSort {
                        preset = if (index == 1) "CUSTOM" else SortPreset.BEST_QUALITY.name
                    }
                    onAfterDialogEdit()
                },
            ),
        )
        if (isCustomSort) {
            addCardRow(
                ctx, colors, orderCard,
                valueRow(
                    ctx, colors, "Custom priority",
                    s.customOrder.joinToString(" → ") { SortCriteria.all.firstOrNull { d -> d.id == it.id }?.title ?: it.id },
                    "${s.customOrder.size} rules",
                ) {
                    SortingSettingsScreen.showCustomOrderDialog(
                        ctx = ctx,
                        initial = readSort().customOrder,
                        onBack = onCancelNavigation,
                        onSave = { result ->
                            updateSort {
                                customOrder = result.toMutableList()
                                preset = "CUSTOM"
                            }
                            onAfterDialogEdit()
                        },
                    )
                },
            )
        } else {
            val presetNames = SortPreset.values().map { it.label.substringBefore(" (") }
            val selectedPreset = SortPreset.values().indexOf(SortPreset.from(s.preset))
            addCardRow(
                ctx, colors, orderCard,
                controlBlock(
                    ctx, colors, "Sort streams order", presetNames.getOrElse(selectedPreset) { "Best quality" },
                    "Choose how links are ordered in results.",
                    choiceChipGrid(ctx, colors, presetNames, setOf(selectedPreset), columns = 2) { index ->
                        val presetObj = SortPreset.values()[index]
                        updateSort {
                            preset = presetObj.name
                            customOrder = SortCriteria.forPreset(presetObj)
                        }
                        onAfterDialogEdit()
                    },
                ),
            )
        }
        addSection(ctx, colors, playbackTab, "Grouping & sorting", orderCard)

        val prefCard = settingsCard(ctx, colors)
        addCardRow(
            ctx, colors, prefCard,
            switchRow(
                ctx, colors, "Cached debrid links first", "Prefer links already cached by a debrid service", s.cachedFirst,
            ) { enabled -> updateSort { cachedFirst = enabled } },
        )
        addCardRow(
            ctx, colors, prefCard,
            switchRow(
                ctx, colors,
                "Use Addension's order over CloudStream's",
                "Let Addension rank across resolutions instead of CloudStream's quality profile",
                s.overrideAppQuality,
            ) { enabled -> updateSort { overrideAppQuality = enabled } },
        )
        addCardRow(
            ctx, colors, prefCard,
            valueRow(
                ctx, colors, "Prefer keywords", "Matching release names move higher",
                if (s.preferKeywords.isEmpty()) "Off" else "${s.preferKeywords.size} terms",
            ) {
                keywordList(
                    ctx, "Prefer keywords",
                    "Streams containing any term are ranked higher. Comma separated; slash-delimited regex is supported with safety limits.",
                    readSort().preferKeywords.joinToString(", "),
                    onCancel = onCancelNavigation,
                ) { values ->
                    updateSort { preferKeywords = values }
                    onAfterDialogEdit()
                }
            },
        )
        addCardRow(
            ctx, colors, prefCard,
            valueRow(
                ctx, colors, "Preferred video codecs", "Rank codecs such as AV1, HEVC and AVC",
                if (s.preferCodecs.isEmpty()) "Off" else "${s.preferCodecs.size} selected",
            ) {
                stringListPicker(
                    ctx, "Preferred video codecs",
                    "Earlier codecs have higher priority. Unlisted codecs follow these.",
                    SettingsChoiceLists.codecs, readSort().preferCodecs,
                    onCancel = onCancelNavigation,
                    orderSensitive = true,
                ) { values ->
                    updateSort { preferCodecs = values }
                    onAfterDialogEdit()
                }
            },
        )
        addCardRow(
            ctx, colors, prefCard,
            valueRow(
                ctx, colors, "Preferred audio formats", "Rank Atmos, TrueHD, DTS-HD, DD+ and AAC",
                if (s.preferAudio.isEmpty()) "Off" else "${s.preferAudio.size} selected",
            ) {
                stringListPicker(
                    ctx, "Preferred audio formats",
                    "Earlier formats have higher priority.",
                    SettingsChoiceLists.audioFormats, readSort().preferAudio,
                    onCancel = onCancelNavigation,
                    orderSensitive = true,
                ) { values ->
                    updateSort { preferAudio = values }
                    onAfterDialogEdit()
                }
            },
        )
        addSection(ctx, colors, playbackTab, "Playback preferences", prefCard)

        if (includeAddonPriority) {
            val priorityCard = settingsCard(ctx, colors)
            val streamAddons = Config.snapshot().addons.filter { it.enabled && it.useStreams }
            if (streamAddons.isNotEmpty()) {
                val listHolder = vertical(ctx)
                fun rebuildPriorityRows() {
                    listHolder.removeAllViews()
                    val snapshotAddons = Config.snapshot().addons
                    val orderedEnabled = snapshotAddons.filter { it.enabled && it.useStreams }
                    orderedEnabled.forEachIndexed { idx, addon ->
                        val row = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
                            background = cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 10)
                            addView(
                                text(ctx, "${idx + 1}. ${addon.name}", 13f, colors.primary, true).apply { maxLines = 1 },
                                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 8) },
                            )
                            val moveUp = iconButton(ctx, colors, SettingsIcons.ARROW_UP, "Move ${addon.name} up", colors.secondary, colors.surface, 32) {
                                if (idx > 0) {
                                    val neighborId = orderedEnabled[idx - 1].id
                                    saveSettings(ctx) {
                                        val i1 = addons.indexOfFirst { it.id == addon.id }
                                        val i2 = addons.indexOfFirst { it.id == neighborId }
                                        if (i1 >= 0 && i2 >= 0) {
                                            val tmp = addons[i1]
                                            addons[i1] = addons[i2]
                                            addons[i2] = tmp
                                        }
                                    }
                                    rebuildPriorityRows()
                                }
                            }.apply {
                                val canMoveUp = idx > 0
                                isEnabled = canMoveUp
                                isClickable = canMoveUp
                                isFocusable = canMoveUp
                                alpha = if (canMoveUp) 1f else 0.35f
                            }
                            val moveDown = iconButton(ctx, colors, SettingsIcons.ARROW_DOWN, "Move ${addon.name} down", colors.secondary, colors.surface, 32) {
                                if (idx < orderedEnabled.lastIndex) {
                                    val neighborId = orderedEnabled[idx + 1].id
                                    saveSettings(ctx) {
                                        val i1 = addons.indexOfFirst { it.id == addon.id }
                                        val i2 = addons.indexOfFirst { it.id == neighborId }
                                        if (i1 >= 0 && i2 >= 0) {
                                            val tmp = addons[i1]
                                            addons[i1] = addons[i2]
                                            addons[i2] = tmp
                                        }
                                    }
                                    rebuildPriorityRows()
                                }
                            }.apply {
                                val canMoveDown = idx < orderedEnabled.lastIndex
                                isEnabled = canMoveDown
                                isClickable = canMoveDown
                                isFocusable = canMoveDown
                                alpha = if (canMoveDown) 1f else 0.35f
                            }
                            addView(moveUp, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)).apply { marginEnd = dp(ctx, 4) })
                            addView(moveDown, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)))
                        }
                        listHolder.addView(
                            row,
                            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                if (idx > 0) topMargin = dp(ctx, 6)
                            },
                        )
                    }
                }
                rebuildPriorityRows()
                addCardRow(
                    ctx, colors, priorityCard,
                    controlBlock(
                        ctx, colors, "Addon priority order", "${streamAddons.size} active",
                        "Addons appear in this order within tie-breaks and Addon Order mode.",
                        listHolder,
                    ),
                )
                addSection(ctx, colors, playbackTab, "Priority", priorityCard)
            }
        }

        // ---------------- TAB 2: AUDIO LANGUAGES ----------------
        val langCard = settingsCard(ctx, colors)
        val langFilterChips = linkedMapOf<String, TextView>()
        val langOrderChips = linkedMapOf<String, TextView>()

        val langHeaderBadge = statusBadge(
            ctx, colors,
            if (f.requireLanguages.isEmpty()) "All Languages" else "${f.requireLanguages.size} selected",
            if (f.requireLanguages.isEmpty()) StatusTone.Success else StatusTone.Accent,
        )
        val langTopBlock = vertical(ctx).apply {
            setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 14))
            addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        text(ctx, "Audio Languages", 15f, colors.primary, true),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 8) },
                    )
                    addView(langHeaderBadge)
                },
            )
            addView(
                text(
                    ctx,
                    "Only show streams with one of these audio languages. Nothing ticked = every language.",
                    12f,
                    colors.secondary,
                ).apply { setPadding(0, dp(ctx, 4), 0, dp(ctx, 8)) },
            )
            addView(
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        actionPill(ctx, colors, "Clear") {
                            updateFilter { requireLanguages = mutableListOf() }
                            onControlChanged()
                        },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(ctx, 8)
                        },
                    )
                    addView(
                        actionPill(ctx, colors, "+ Custom") {
                            stringListPicker(
                                ctx, "Required languages",
                                "Select languages or add a custom regional tag.",
                                SettingsChoiceLists.languages, readFilter().requireLanguages,
                                onCancel = onCancelNavigation,
                            ) { values ->
                                updateFilter { requireLanguages = values }
                                onAfterDialogEdit()
                            }
                        },
                    )
                },
            )
            val allFilterLangOptions = mergeLanguageOptions(f.requireLanguages)
            addView(
                buildLanguageChipGrid(ctx, colors, allFilterLangOptions, langFilterChips, showOrder = false) { code ->
                    val current = readFilter().requireLanguages.toMutableList()
                    val existing = current.firstOrNull { it.equals(code, ignoreCase = true) }
                    if (existing != null) current.remove(existing) else current.add(code)
                    updateFilter { requireLanguages = current }
                    onControlChanged()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(ctx, 10)
                },
            )
        }
        addCardRow(ctx, colors, langCard, langTopBlock)

        val strictLangRow = switchRow(
            ctx, colors,
            "Also hide streams whose language is unknown",
            "Only applies when at least one language above is ticked",
            f.strictLanguage,
        ) { enabled ->
            updateFilter { strictLanguage = enabled }
            onControlChanged()
        }
        val strictLangSwitch = findSwitchView(strictLangRow)
        addCardRow(ctx, colors, langCard, strictLangRow)

        val preferLangBlock = vertical(ctx).apply {
            setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 14))
            addView(text(ctx, "Preferred Languages", 14.5f, colors.primary, true))
            addView(
                text(
                    ctx,
                    "In the order you tick them: streams in these languages come first inside each quality group. Nothing is hidden by this.",
                    11.5f,
                    colors.secondary,
                ).apply { setPadding(0, dp(ctx, 4), 0, dp(ctx, 10)) },
            )
            val allOrderLangOptions = mergeLanguageOptions(s.preferLanguages)
            addView(
                buildLanguageChipGrid(ctx, colors, allOrderLangOptions, langOrderChips, showOrder = true) { code ->
                    val current = readSort().preferLanguages.toMutableList()
                    val existing = current.firstOrNull { it.equals(code, ignoreCase = true) }
                    if (existing != null) current.remove(existing) else current.add(code)
                    updateSort { preferLanguages = current }
                    onControlChanged()
                },
            )
            addView(
                actionPill(ctx, colors, "+ Custom / reorder") {
                    stringListPicker(
                        ctx, "Preferred languages",
                        "Earlier languages have higher priority.",
                        SettingsChoiceLists.languages, readSort().preferLanguages,
                        onCancel = onCancelNavigation,
                        orderSensitive = true,
                    ) { values ->
                        updateSort { preferLanguages = values }
                        onAfterDialogEdit()
                    }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(ctx, 8)
                },
            )
        }
        addCardRow(ctx, colors, langCard, preferLangBlock)
        addSection(ctx, colors, languagesTab, "Audio & preference", langCard)

        return UnifiedControlHandles(
            hevcSegment = hevcSegment,
            hdrSegment = hdrSegment,
            hevcBlock = hevcBlock,
            hdrBlock = hdrBlock,
            resolutionBlock = resolutionBlock,
            resolutionCards = resCardsMap,
            resolutionBadges = resBadgesMap,
            resolutionChecks = resChecksMap,
            minSizeBlock = minSizeBlock,
            minSizeChips = minSizeChips,
            maxSizeBlock = maxSizeBlock,
            maxSizeChips = maxSizeChips,
            maxPerAddonBlock = maxPerAddonBlock,
            maxPerAddonChips = maxPerAddonChips,
            hideMagnetsSwitch = hideMagnetsSwitch,
            langHeaderBadge = langHeaderBadge,
            langFilterChips = langFilterChips,
            langOrderChips = langOrderChips,
            strictLanguageSwitch = strictLangSwitch,
        ).also { created ->
            refreshUnifiedHandles(ctx, colors, created, f, s, modeOptions)
        }
    }

    private fun refreshUnifiedHandles(
        ctx: Context,
        colors: Palette,
        handles: UnifiedControlHandles,
        f: FilterSettings,
        s: SortSettings,
        modeOptions: List<String>,
    ) {
        updateControlValue(handles.hevcBlock, "HEVC / x265", modeOptions[f.hevcMode.coerceIn(0, 2)])
        updateSegmentedControl(ctx, colors, handles.hevcSegment, modeOptions, f.hevcMode.coerceIn(0, 2))
        updateControlValue(handles.hdrBlock, "HDR / Dolby Vision", modeOptions[f.hdrMode.coerceIn(0, 2)])
        updateSegmentedControl(ctx, colors, handles.hdrSegment, modeOptions, f.hdrMode.coerceIn(0, 2))

        val allResolutions = RES_OPTIONS.map { it.res }
        val selectedRes = if (f.allowedResolutions.isEmpty()) allResolutions.toSet() else f.allowedResolutions.toSet()
        updateControlValue(
            handles.resolutionBlock,
            "Allowed resolutions",
            if (selectedRes.size == allResolutions.size) "Any" else "${selectedRes.size} selected",
        )
        RES_OPTIONS.forEach { opt ->
            val isSelected = opt.res in selectedRes
            handles.resolutionCards[opt.res]?.let { card ->
                card.background = focusAwareBackground(
                    ctx, colors,
                    cardDrawable(
                        ctx,
                        if (isSelected) colors.surfaceTinted else colors.surfaceElevated,
                        if (isSelected) colors.accent else colors.cardStroke,
                        11,
                    ),
                    11,
                )
                card.contentDescription = "${opt.chipLabel}, ${if (isSelected) "selected" else "not selected"}"
            }
            handles.resolutionBadges[opt.res]?.let { badge ->
                badge.setTextColor(if (isSelected) colors.onAccent() else colors.secondary)
                badge.background = cardDrawable(
                    ctx,
                    if (isSelected) colors.accent else colors.surface,
                    Color.TRANSPARENT,
                    7,
                )
            }
            handles.resolutionChecks[opt.res]?.let { check ->
                check.alpha = if (isSelected) 1f else 0.45f
                check.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (isSelected) colors.accent else Color.TRANSPARENT)
                    setStroke(dp(ctx, 1).coerceAtLeast(2), if (isSelected) colors.accent else colors.cardStroke)
                }
            }
        }

        updateControlValue(handles.minSizeBlock, "Minimum file size", minSizeLabel(f.minSizeMb))
        refreshPresetChips(ctx, colors, handles.minSizeChips, f.minSizeMb)
        updateControlValue(handles.maxSizeBlock, "Maximum file size", maxSizeLabel(f.maxSizeGb))
        refreshPresetChips(ctx, colors, handles.maxSizeChips, f.maxSizeGb)
        updateControlValue(handles.maxPerAddonBlock, "Maximum results per addon", limit(f.maxPerAddon, ""))
        updateControlValue(handles.maxPerAddonBlock, "Maximum results from this addon", limit(f.maxPerAddon, ""))
        refreshPresetChips(ctx, colors, handles.maxPerAddonChips, f.maxPerAddon)

        handles.hideMagnetsSwitch?.let { toggle ->
            if (toggle.isChecked != f.hideMagnets) toggle.isChecked = f.hideMagnets
        }
        handles.strictLanguageSwitch?.let { toggle ->
            if (toggle.isChecked != f.strictLanguage) toggle.isChecked = f.strictLanguage
        }

        handles.langHeaderBadge?.let { badge ->
            val count = f.requireLanguages.size
            val tone = if (count == 0) StatusTone.Success else StatusTone.Accent
            val (bg, fg) = toneColors(colors, tone)
            badge.text = if (count == 0) "All Languages" else "$count selected"
            badge.setTextColor(fg)
            badge.background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(ctx, 999).toFloat()
                setStroke(dp(ctx, 1), withAlpha(fg, 72))
            }
        }
        val selectedFilterLangs = f.requireLanguages.map { it.lowercase() }.toSet()
        handles.langFilterChips.forEach { (code, chip) ->
            val isSelected = code.lowercase() in selectedFilterLangs
            val label = languageLabel(code)
            chip.text = if (isSelected) "☑ $label" else "☐ $label"
            chip.setTextColor(if (isSelected) colors.onAccent() else colors.primary)
            chip.setTypeface(chip.typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            chip.background = focusAwareBackground(
                ctx, colors,
                cardDrawable(
                    ctx,
                    if (isSelected) colors.accent else colors.surfaceElevated,
                    if (isSelected) colors.accent else colors.cardStroke,
                    10,
                ),
                10,
            )
            chip.contentDescription = "$label, ${if (isSelected) "selected" else "not selected"}"
        }

        val orderList = s.preferLanguages.map { it.lowercase() }
        handles.langOrderChips.forEach { (code, chip) ->
            val idx = orderList.indexOf(code.lowercase())
            val isSelected = idx >= 0
            val label = languageLabel(code)
            chip.text = if (isSelected) "${idx + 1} · $label" else label
            chip.setTextColor(if (isSelected) colors.onAccent() else colors.secondary)
            chip.setTypeface(chip.typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            chip.background = focusAwareBackground(
                ctx, colors,
                cardDrawable(
                    ctx,
                    if (isSelected) colors.accent else colors.surfaceElevated,
                    if (isSelected) colors.accent else colors.cardStroke,
                    10,
                ),
                10,
            )
            chip.contentDescription = "$label preferred, ${if (isSelected) "rank ${idx + 1}" else "not selected"}"
        }
    }

    private fun buildPresetChipWrap(
        ctx: Context,
        colors: Palette,
        presets: List<Pair<Int, String>>,
        selectedValue: Int,
        outChips: MutableMap<Int, TextView>,
        onPick: (Int) -> Unit,
    ): LinearLayout {
        val wrapper = vertical(ctx)
        presets.chunked(3).forEachIndexed { rowIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                if (rowIdx > 0) setPadding(0, dp(ctx, 6), 0, 0)
            }
            rowItems.forEachIndexed { colIdx, (value, label) ->
                val chip = text(ctx, label, 12f, colors.secondary, value == selectedValue).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(ctx, 36)
                    setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onPick(value) }
                }
                outChips[value] = chip
                row.addView(
                    chip,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(ctx, 6)
                    },
                )
            }
            repeat(3 - rowItems.size) {
                row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(ctx, 6) })
            }
            wrapper.addView(row)
        }
        refreshPresetChips(ctx, colors, outChips, selectedValue)
        return wrapper
    }

    private fun refreshPresetChips(
        ctx: Context,
        colors: Palette,
        chips: Map<Int, TextView>,
        selectedValue: Int,
    ) {
        chips.forEach { (value, chip) ->
            val isSelected = value == selectedValue
            chip.setTextColor(if (isSelected) colors.onAccent() else colors.primary)
            chip.setTypeface(chip.typeface, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
            chip.background = focusAwareBackground(
                ctx, colors,
                cardDrawable(
                    ctx,
                    if (isSelected) colors.accent else colors.surfaceElevated,
                    if (isSelected) colors.accent else colors.cardStroke,
                    10,
                ),
                10,
            )
        }
    }

    private fun buildLanguageChipGrid(
        ctx: Context,
        colors: Palette,
        options: List<Pair<String, String>>,
        outChips: MutableMap<String, TextView>,
        showOrder: Boolean,
        onToggle: (String) -> Unit,
    ): LinearLayout {
        val wrapper = vertical(ctx)
        val columns = if (ctx.resources.displayMetrics.scaledDensity / ctx.resources.displayMetrics.density >= 1.5f) 2 else 3
        options.chunked(columns).forEachIndexed { rowIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                if (rowIdx > 0) setPadding(0, dp(ctx, 6), 0, 0)
            }
            rowItems.forEachIndexed { colIdx, (code, label) ->
                val chip = text(ctx, if (showOrder) label else "☐ $label", 11.5f, colors.primary).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = dp(ctx, 36)
                    maxLines = 1
                    setPadding(dp(ctx, 9), dp(ctx, 5), dp(ctx, 9), dp(ctx, 5))
                    isClickable = true
                    isFocusable = true
                    background = focusAwareBackground(
                        ctx, colors,
                        cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 10),
                        10,
                    )
                    setOnClickListener { onToggle(code) }
                }
                outChips[code] = chip
                row.addView(
                    chip,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(ctx, 6)
                    },
                )
            }
            repeat(columns - rowItems.size) {
                row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(ctx, 6) })
            }
            wrapper.addView(row)
        }
        return wrapper
    }

    private fun actionPill(ctx: Context, colors: Palette, label: String, onClick: () -> Unit): TextView =
        text(ctx, label, 11.5f, colors.accent, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 32)
            setPadding(dp(ctx, 11), dp(ctx, 5), dp(ctx, 11), dp(ctx, 5))
            background = focusAwareBackground(
                ctx, colors,
                cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 75), 9),
                9,
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun mergeLanguageOptions(selected: List<String>): List<Pair<String, String>> {
        val known = COMMON_LANGUAGES.map { it.first.lowercase() }.toSet()
        val extras = selected
            .filter { it.isNotBlank() && it.lowercase() !in known }
            .distinctBy { it.lowercase() }
            .map { it to languageLabel(it) }
        return COMMON_LANGUAGES + extras
    }

    private fun languageLabel(code: String): String =
        COMMON_LANGUAGES.firstOrNull { it.first.equals(code, ignoreCase = true) }?.second
            ?: SettingsChoiceLists.languages.firstOrNull { it.value.equals(code, ignoreCase = true) }
                ?.label?.substringBefore(" (")
            ?: code.uppercase()

    private fun minSizeLabel(mb: Int): String = when {
        mb <= 0 -> "No Min"
        mb % 1024 == 0 -> "${mb / 1024} GB"
        else -> "$mb MB"
    }

    private fun maxSizeLabel(gb: Int): String = when {
        gb <= 0 -> "Unlimited"
        else -> "$gb GB"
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
        body.addView(
            card,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(ctx, 8)
            },
        )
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
        val all = RES_OPTIONS.map { it.res }
        saveSettings(ctx) {
            when (index) {
                1 -> {
                    filter = FilterSettings(allowedResolutions = all.toMutableList(), hideCam = true)
                    sort = SortSettings(preset = SortPreset.BEST_QUALITY.name)
                    sort.customOrder = SortCriteria.defaults()
                    filterPreset = "BEST_QUALITY"
                }
                2 -> {
                    filter = FilterSettings(
                        allowedResolutions = mutableListOf(720, 576, 480, 360, 240, 0),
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
        val controls = vertical(ctx)
        if (suggestions.isNotEmpty()) {
            controls.addView(
                choiceChipGrid(
                    ctx,
                    colors,
                    suggestions,
                    suggestions.indices.filterTo(mutableSetOf()) { suggestion ->
                        values.any { it.equals(suggestions[suggestion], ignoreCase = true) }
                    },
                    columns = 4,
                ) { index -> onSuggestion(suggestions[index]) },
            )
        }
        controls.addView(
            valueRow(
                ctx, colors, "Edit custom terms", values.joinToString(", ").ifBlank { "No terms" },
                if (values.isEmpty()) "Add" else "${values.size} terms",
            ) {
                keywordList(ctx, title, editDescription, values.joinToString(", "), onCancel = onCancel, onSave = onEdit)
            },
        )
        val invalid = StreamFilter.invalidRegexPatterns(values)
        if (invalid.isNotEmpty()) {
            controls.addView(
                text(
                    ctx,
                    "Invalid regular expression: ${invalid.joinToString(", ")}",
                    11f,
                    colors.danger,
                ).apply { setPadding(dp(ctx, 12), dp(ctx, 4), dp(ctx, 12), dp(ctx, 6)) },
            )
        }
        return controlBlock(
            ctx, colors, title,
            if (values.isEmpty()) "Off" else "${values.size} terms",
            summary,
            controls,
        )
    }
}
