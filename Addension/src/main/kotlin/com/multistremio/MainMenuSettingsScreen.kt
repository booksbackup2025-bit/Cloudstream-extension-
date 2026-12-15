package com.multistremio

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout

internal object MainMenuSettingsScreen {
    fun show(ctx: Context) = mainMenu(ctx)

    private fun mainMenu(ctx: Context) {
        val settings = Config.snapshot()
        val colors = palette(ctx)
        val installedRows = ExternalHomeRowsCache.cachedOrRefresh()
        if (ExternalHomeRowsCache.snapshotIfFresh() == null) {
            ExternalHomeRowsCache.loadAsync {
                if (SettingsDialogHost.isCurrent("menu:Addension")) mainMenu(ctx)
            }
        }
        val homeRowCount = HomeRows.visibleCount(settings, installedExternalRows = installedRows)
        val enabledAddons = settings.addons.count { it.enabled }
        val allowed = settings.filter.allowedResolutions
        val highest = allowed.filter { it > 0 }.maxOrNull()
        val filterSummary = if (allowed.isEmpty() || allowed.size == 9) "Any resolution"
        else highest?.let { "up to ${it}p" } ?: "Unknown only"
        val healthWarnings = settings.addons.count { addon ->
            AddonHealthStore.get(addon.id)?.label(disabled = !addon.enabled) in setOf("Slow", "Failing")
        }
        val presetSummary = when (settings.filterPreset.uppercase()) {
            "BEST_QUALITY" -> "Best"
            "DATA_SAVER" -> "Saver"
            "CUSTOM" -> "Custom"
            else -> "Balanced"
        }
        val sortSummary = if (settings.sort.preset.equals("CUSTOM", ignoreCase = true)) {
            "Custom"
        } else {
            SortPreset.from(settings.sort.preset).label.substringBefore(" (")
        }
        val designSummary = when (settings.streamFormat.designPreset.uppercase()) {
            "SIMPLE" -> "Simple"
            "DETAILED" -> "Detailed"
            "COMPACT" -> "Compact"
            "CUSTOM" -> "Custom"
            else -> if (settings.streamFormat.enabled) "Custom" else if (settings.detailedLabels) "Detailed" else "Simple"
        }
        val snapshotCount = AutomaticBackupStore(ctx).list().size
        val lastLookup = StreamDiagnostics.latest()

        fun quickPill(label: String, iconName: String, tone: StatusTone = StatusTone.Accent, onClick: () -> Unit): View {
            val (bg, fg) = toneColors(colors, tone)
            val stroke = if (tone == StatusTone.Neutral) colors.cardStroke else withAlpha(fg, 70)
            return LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(ctx, 40)
                setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 11), dp(ctx, 7))
                val normal = RippleDrawable(
                    ColorStateList.valueOf(colors.ripple),
                    cardDrawable(ctx, bg, stroke, 12),
                    null,
                )
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, 12).apply {
                        setStroke(dp(ctx, 2), colors.accent)
                    })
                    addState(intArrayOf(), normal)
                }
                isClickable = true
                isFocusable = true
                contentDescription = label
                SettingsIcons.ALL[iconName]?.let { path ->
                    addView(ImageView(ctx).apply {
                        setImageDrawable(IconDrawable(path, fg))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 6) })
                }
                addView(text(ctx, label, 11.5f, fg, true).apply { maxLines = 1 })
                setOnClickListener { onClick() }
            }
        }

        val hero = vertical(ctx, dp(ctx, 13)).apply {
            background = cardDrawable(
                ctx,
                if (healthWarnings > 0) colors.warningContainer else colors.surfaceTinted,
                if (healthWarnings > 0) withAlpha(colors.warning, 95) else withAlpha(colors.accent, 80),
                16,
            )
            val topLine = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(vertical(ctx).apply {
                    addView(text(ctx, "$enabledAddons enabled addons · $homeRowCount rows visible", 14.5f, colors.primary, true))
                    val detailLine = buildString {
                        append("Filter: $presetSummary ($filterSummary)")
                        if (lastLookup != null) {
                            val hidden = (lastLookup.playableCandidates - lastLookup.keptAfterFilters).coerceAtLeast(0)
                            append(" · Last lookup kept ${lastLookup.keptAfterFilters} (hid $hidden)")
                        }
                    }
                    addView(text(ctx, detailLine, 11.5f, colors.secondary).apply {
                        setPadding(0, dp(ctx, 3), 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (healthWarnings > 0) {
                    addView(statusBadge(ctx, colors, "$healthWarnings alert", StatusTone.Warning))
                }
            }
            addView(topLine)

            if (healthWarnings > 0) {
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
                    background = cardDrawable(ctx, colors.surface, withAlpha(colors.warning, 90), 12)
                    isClickable = true
                    isFocusable = true
                    SettingsIcons.ALL["alert"]?.let { path ->
                        addView(ImageView(ctx).apply {
                            setImageDrawable(IconDrawable(path, colors.warning))
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }, LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)).apply { marginEnd = dp(ctx, 8) })
                    }
                    addView(text(ctx, "$healthWarnings addon(s) slow or failing · Tap to inspect", 11.5f, colors.warning, true),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    setOnClickListener { AddonsSettingsScreen.show(ctx) }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(ctx, 9)
                })
            }

            val quickActions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(quickPill("Profile: ${settings.activeProfile}", "profile", StatusTone.Accent) {
                    ProfileSettingsScreen.chooseFromHub(ctx)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 6) })
                addView(quickPill("Manage addons", "addons", StatusTone.Neutral) {
                    AddonsSettingsScreen.show(ctx)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            addView(quickActions, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(ctx, 10) })
        }

        val items = listOf(
            SettingItem(
                title = "Addons",
                summary = "${settings.addons.size} installed · manage availability, capabilities and priority",
                type = SettingItemType.Value,
                valueLabel = if (healthWarnings > 0) "$healthWarnings alert" else "$enabledAddons/${settings.addons.size} on",
                badgeTone = when {
                    healthWarnings > 0 -> StatusTone.Warning
                    enabledAddons > 0 -> StatusTone.Success
                    else -> StatusTone.Neutral
                },
                onClick = { AddonsSettingsScreen.show(ctx) },
                section = "Sources",
                searchKeywords = listOf("addons", "sources", "priority", "manifests"),
                icon = "addons",
            ),
            SettingItem(
                title = "Homepage rows",
                summary = "Choose which rows appear and arrange their order",
                type = SettingItemType.Value,
                valueLabel = "$homeRowCount visible",
                badgeTone = if (homeRowCount > 0) StatusTone.Accent else StatusTone.Neutral,
                onClick = { CatalogRowsSettingsScreen.show(ctx) },
                section = "Sources",
                searchKeywords = listOf("catalog", "homepage", "rows", "visibility", "order", "extensions"),
                icon = "rows",
            ),
            SettingItem(
                title = "Filters",
                summary = "Universal stream rules ($filterSummary), per-addon toggles and limits",
                type = SettingItemType.Value,
                valueLabel = presetSummary,
                onClick = { FiltersSettingsScreen.show(ctx) },
                section = "Streams",
                searchKeywords = listOf("filters", "universal filter", "per-addon", "resolution", "size", "language", "keywords", "HDR", "CAM"),
                icon = "filter",
            ),
            SettingItem(
                title = "Sorting",
                summary = "Control quality, language, codec and audio ranking",
                type = SettingItemType.Value,
                valueLabel = sortSummary,
                onClick = { SortingSettingsScreen.show(ctx) },
                section = "Streams",
                searchKeywords = listOf("sorting", "ranking", "quality", "seeders", "codec", "audio"),
                icon = "sort",
            ),
            SettingItem(
                title = "Link design",
                summary = "Choose Simple, Detailed, Compact or Custom layout",
                type = SettingItemType.Value,
                valueLabel = designSummary,
                onClick = { FormatterSettingsScreen.show(ctx) },
                section = "Streams",
                searchKeywords = listOf("formatter", "format", "labels", "link name", "layout", "design", "simple", "detailed", "custom design", "detailed default names"),
                icon = "caption",
            ),
            SettingItem(
                title = "Profiles",
                summary = "Save and switch filters, sorting, link design and subtitle preferences",
                type = SettingItemType.Value,
                valueLabel = settings.activeProfile,
                badgeTone = StatusTone.Success,
                onClick = { ProfileSettingsScreen.show(ctx) },
                section = "Streams",
                searchKeywords = listOf("profile", "home", "mobile data", "presets", "switch settings"),
                icon = "profile",
            ),
            SettingItem(
                title = "Behavior",
                summary = "Subtitles (${if (settings.fetchSubtitles) "on" else "off"}), request timeout and homepage titles",
                type = SettingItemType.Value,
                valueLabel = "${settings.timeoutSec}s",
                onClick = { GeneralSettingsScreen.show(ctx) },
                section = "Behavior",
                searchKeywords = listOf("behavior", "general", "timeout", "labels", "display", "subtitle", "language"),
                icon = "bolt",
            ),
            SettingItem(
                title = "Backup and restore",
                summary = "Export or restore your configuration and automatic snapshots",
                type = SettingItemType.Value,
                valueLabel = "$snapshotCount saved",
                badgeTone = StatusTone.Neutral,
                onClick = { BackupSettingsScreen.show(ctx) },
                section = "Data",
                searchKeywords = listOf("backup", "restore", "export", "import"),
                icon = "backup",
            ),
            SettingItem(
                title = "Diagnostics",
                summary = "Inspect recent source responses and filtered-link counts",
                type = SettingItemType.Value,
                valueLabel = lastLookup?.let { "${it.durationMs} ms" } ?: "Idle",
                badgeTone = if (lastLookup != null) StatusTone.Success else StatusTone.Neutral,
                onClick = { DiagnosticsSettingsScreen.show(ctx) },
                section = "Data",
                searchKeywords = listOf("diagnostics", "debug", "requests", "performance"),
                icon = "diagnostics",
            ),
            SettingItem(
                title = "Danger zone",
                summary = "Destructive actions, separate from backup and restore",
                onClick = { DangerZoneSettingsScreen.show(ctx) },
                section = "Data",
                danger = true,
                searchKeywords = listOf("remove all", "factory reset", "delete", "danger"),
                icon = "trash",
            ),
        )

        settingMenu(
            ctx = ctx,
            title = "Addension",
            items = items,
            back = null,
            description = "Search or jump by category. Changes save automatically.",
            forceSearch = true,
            globalSearchItems = SettingsSearchIndex.items(ctx),
            showRefreshNotice = true,
            eyebrow = "ADDENSION  /  CONTROL CENTER",
            headerBadge = settings.activeProfile,
            categories = listOf("All", "Sources", "Streams", "Behavior", "Data"),
            heroView = hero,
            helpAction = {
                confirm(
                    ctx,
                    "Addension settings",
                    "Search for any setting or filter by section tab above. Changes save immediately. Use Profiles to switch presets quickly, Backup and restore to export settings, and Diagnostics to inspect stream lookup timings.",
                    onCancel = { mainMenu(ctx) },
                ) { mainMenu(ctx) }
            },
        )
    }
}
