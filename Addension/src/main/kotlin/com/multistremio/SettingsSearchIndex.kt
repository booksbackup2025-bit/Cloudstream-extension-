package com.multistremio

import android.content.Context

/**
 * Cross-screen index for the main settings search. Each result routes to its owning screen and
 * seeds that screen's own search field with the same query so the user lands on the real control.
 */
internal object SettingsSearchIndex {
    fun items(ctx: Context): List<SettingItem> {
        val results = mutableListOf<SettingItem>()

        fun add(
            title: String,
            section: String,
            query: String,
            keywords: List<String> = emptyList(),
            seedQuery: Boolean = true,
            icon: String? = null,
            danger: Boolean = false,
            navigate: () -> Unit,
        ) {
            results += SettingItem(
                title = title,
                summary = breadcrumb(section, title),
                type = SettingItemType.Navigate,
                danger = danger,
                icon = icon,
                onClick = {
                    if (seedQuery) SettingsDialogHost.setNextMenuSearch(query)
                    else SettingsDialogHost.consumeNextMenuSearch()
                    navigate()
                },
                searchKeywords = (listOf(title, section, query) + keywords).distinct(),
            )
        }

        val settings = Config.snapshot()
        settings.addons.forEach { addon ->
            add(
                addon.name,
                "Addons · ${if (addon.enabled) "Enabled" else "Disabled"}",
                addon.name,
                listOf("addon", "source", "catalogs", "streams", "metadata", "subtitles", "filter", "universal filter"),
                seedQuery = false,
                icon = "addons",
            ) { AddonsSettingsScreen.showAddon(ctx, addon) }
            add(
                "${addon.name} filters",
                "Filters · Per-addon",
                "",
                listOf("filter", "addon filter", "universal filter", "custom filter", addon.name),
                seedQuery = false,
                icon = "filter",
            ) { FiltersSettingsScreen.showAddon(ctx, addon) }
        }
        add("Add addon", "Sources", "add", listOf("manifest", "URL", "paste"), seedQuery = false, icon = "plus") {
            AddonsSettingsScreen.show(ctx)
        }
        add("Addon priority", "Sources", "priority", listOf("reorder", "drag"), seedQuery = false, icon = "sort") {
            AddonsSettingsScreen.show(ctx)
        }
        add("Homepage rows", "Sources", "", listOf("catalog", "visibility", "rename", "row title"), seedQuery = false, icon = "rows") {
            CatalogRowsSettingsScreen.show(ctx)
        }
        add("Rename homepage row", "Sources · Homepage rows", "", listOf("custom title", "row name"), seedQuery = false, icon = "edit") {
            CatalogRowsSettingsScreen.show(ctx)
        }

        HomeRows.resolve(settings, ExternalHomeRowsCache.cachedOrRefresh()).forEach { row ->
            val title = HomeRows.homeTitle(row, settings)
            add(
                title,
                "Homepage row · ${row.sourceLabel}",
                title,
                listOf("homepage", "row", "rename", "visibility"),
                icon = "rows",
            ) {
                CatalogRowsSettingsScreen.show(ctx)
            }
        }
        add("Show addon name in row titles", "Behavior · Homepage", "Addon name in row titles", listOf("prefix", "suffix"), icon = "bolt") {
            GeneralSettingsScreen.show(ctx)
        }

        val filters = listOf(
            Triple("Quick filter preset", "Quick preset", listOf("balanced", "best quality", "data saver")),
            Triple("Allowed resolutions", "Allowed resolutions", listOf("4K", "2160p", "1440p", "1080p", "720p")),
            Triple("Hide CAM / telesync", "Hide CAM / telesync", listOf("cinema recording", "telesync")),
            Triple("Hide magnet links", "Hide magnet links", listOf("torrent")),
            Triple("Hide uncached debrid links", "Hide uncached debrid", listOf("debrid", "premium")),
            Triple("HEVC / x265", "HEVC / x265", listOf("codec", "x265")),
            Triple("HDR / Dolby Vision", "HDR / Dolby Vision", listOf("Dolby Vision", "DV")),
            Triple("Minimum file size", "Minimum file size", listOf("MB")),
            Triple("Maximum file size", "Maximum file size", listOf("GB")),
            Triple("Strict file size", "Strict file size", listOf("unknown size", "file size")),
            Triple("Minimum seeders", "Minimum seeders", listOf("torrent")),
            Triple("Strict seeders", "Strict seeders", listOf("unknown seeders", "torrent")),
            Triple("Exclude keywords", "Exclude keywords", listOf("block", "keywords", "regex")),
            Triple("Require keywords", "Require keywords", listOf("include", "keywords", "regex")),
            Triple("Maximum results per addon", "Maximum results per addon", listOf("limit")),
            Triple("Maximum results total", "Maximum results total", listOf("limit")),
            Triple("Universal filter per addon", "Universal filter per addon", listOf("addon filter", "universal filter", "enable", "disable", "toggle", "per addon")),
        )
        filters.forEach { (title, query, keywords) ->
            add(title, "Quality & Languages", query, keywords, icon = "filter") {
                FiltersSettingsScreen.show(ctx, FiltersSettingsScreen.TAB_RESOLUTIONS)
            }
        }

        val sorting = listOf(
            Triple("Sort order", "Ordering mode", listOf("quality", "seeders", "largest", "smallest")),
            Triple("Show torrents", "Show torrents", listOf("torrent", "magnet", "vpn")),
            Triple("Cached links first", "Cached debrid links first", listOf("debrid", "premium")),
            Triple("Prefer keywords", "Prefer keywords", listOf("priority", "regex")),
            Triple("Prefer video codecs", "Preferred video codecs", listOf("HEVC", "AV1", "AVC")),
            Triple("Prefer audio formats", "Preferred audio formats", listOf("Atmos", "TrueHD", "DTS-HD", "DD+", "AAC")),
            Triple("Use Addension's order instead of CloudStream's quality sorting", "Use Addension's order", listOf("resolution", "override")),
            Triple("Addon priority order", "Addon priority order", listOf("provider order", "reorder")),
        )
        sorting.forEach { (title, query, keywords) ->
            add(title, "Playback & Order", query, keywords, icon = "play") {
                FiltersSettingsScreen.show(ctx, FiltersSettingsScreen.TAB_PLAYBACK)
            }
        }

        val languages = listOf(
            Triple("Audio languages", "Audio Languages", listOf("audio language", "Hindi", "Bengali", "English", "Tamil")),
            Triple("Strict language", "Also hide streams whose language is unknown", listOf("unknown language")),
            Triple("Preferred languages", "Preferred Languages", listOf("priority", "Bangla", "Hindi", "English")),
        )
        languages.forEach { (title, query, keywords) ->
            add(title, "Audio Languages", query, keywords, icon = "caption") {
                FiltersSettingsScreen.show(ctx, FiltersSettingsScreen.TAB_LANGUAGES)
            }
        }

        add("Request timeout", "Behavior · 5–180 seconds", "Addon timeout", listOf("Fast 10s", "Normal 30s", "Patient 60s"), icon = "bolt") {
            GeneralSettingsScreen.show(ctx)
        }
        add("Link design", "Streams · Simple / Detailed / Custom", "Link style", listOf("formatter", "labels", "custom layout", "simple", "detailed", "custom design", "detailed default names"), seedQuery = false, icon = "caption") {
            GeneralSettingsScreen.showLinkNameDesign(ctx)
        }
        add("Profiles", "Streams · Active profile", "profile", listOf("home", "mobile data", "switch settings", "save snapshot"), seedQuery = false, icon = "profile") {
            ProfileSettingsScreen.show(ctx)
        }
        add("Fetch subtitles", "Behavior · Subtitles", "Fetch subtitles", listOf("captions", "addons"), icon = "caption") {
            GeneralSettingsScreen.showSubtitles(ctx)
        }
        add("Subtitle languages", "Behavior · Subtitles", "Languages", listOf("captions", "English", "Bengali"), icon = "caption") {
            GeneralSettingsScreen.showSubtitles(ctx)
        }
        add("Choose formatter fields", "Custom link design", "Information to show", listOf("quality", "source", "HDR", "codec"), icon = "caption") {
            FormatterSettingsScreen.show(ctx)
        }
        add("Reorder formatter fields", "Custom link design", "Field order", listOf("drag", "field order"), icon = "sort") {
            FormatterSettingsScreen.show(ctx)
        }
        add("Formatter separator", "Custom link design", "Separator", listOf("dot", "bullet", "dash"), icon = "caption") {
            FormatterSettingsScreen.show(ctx)
        }
        add("Show full field names", "Custom link design", "Show field names", listOf("labels"), icon = "caption") {
            FormatterSettingsScreen.show(ctx)
        }
        add("Preview stream names", "Custom link design", "Live preview", listOf("example"), icon = "caption") {
            FormatterSettingsScreen.show(ctx)
        }
        add("Backup and restore", "Data", "backup", listOf("copy", "export", "import", "restore"), seedQuery = false, icon = "backup") {
            BackupSettingsScreen.show(ctx)
        }
        add("Diagnostics", "Data", "diagnostics", listOf("debug", "requests", "performance"), seedQuery = false, icon = "diagnostics") {
            DiagnosticsSettingsScreen.show(ctx)
        }
        add("Danger zone", "Data · Destructive actions", "danger", listOf("remove all", "factory reset", "delete"), seedQuery = false, icon = "trash", danger = true) {
            DangerZoneSettingsScreen.show(ctx)
        }
        return results
    }

    private fun breadcrumb(section: String, title: String): String = when {
        section == "Quality & Languages" -> "Streams › Quality & Languages › $title"
        section == "Playback & Order" -> "Streams › Quality & Languages › Playback & Order › $title"
        section == "Audio Languages" -> "Streams › Quality & Languages › Audio Languages › $title"
        section == "Filters" -> "Streams › Quality & Languages › $title"
        section == "Sorting" -> "Streams › Quality & Languages › $title"
        section.startsWith("Custom link design") -> "Streams › Link design › $title"
        section.startsWith("Streams") -> "Streams › $title"
        section.startsWith("Homepage row") || section == "Sources" -> "Sources › ${if (section.startsWith("Homepage row")) "Homepage rows › " else ""}$title"
        section.startsWith("Behavior") -> "Behavior › $title"
        section == "App" -> "Data › $title"
        else -> "$section › $title"
    }
}
