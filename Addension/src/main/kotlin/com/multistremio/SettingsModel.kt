package com.multistremio

import java.util.Locale

// Plain data that is persisted as JSON (see Config). No Android dependencies here.

const val MODE_ANY = 0
const val MODE_HIDE = 1
const val MODE_ONLY = 2

enum class SortPreset(val label: String) {
    BEST_QUALITY("Best quality (resolution, source, HDR, size)"),
    QUALITY_SEEDERS("Resolution, then most seeders"),
    LARGEST("Largest file first"),
    SMALLEST("Smallest file first (data saver)"),
    MOST_SEEDERS("Most seeders first"),
    ADDON_ORDER("Addon order (your priority list)");

    companion object {
        fun from(name: String?): SortPreset =
            values().firstOrNull { it.name == name } ?: BEST_QUALITY
    }
}

data class AddonConfig(
    var id: String = "",
    /** Base url without a trailing "/manifest.json" or "/". May contain the user's own config/keys. */
    var url: String = "",
    var name: String = "",
    var enabled: Boolean = true,
    var useCatalogs: Boolean = true,
    /** Search this addon's own catalog rows in separate CloudStream search sections. */
    var useOther: Boolean = false,
    var useMeta: Boolean = true,
    var useStreams: Boolean = true,
    var useSubtitles: Boolean = true,
    /** "type/id" of catalogs the user switched off for the home page. */
    var hiddenCatalogs: MutableList<String> = mutableListOf(),
    /** Raw manifest.json text, cached so the home page can be built without a network call. */
    var manifest: String? = null,
    var manifestFetchedAt: Long = 0L,
    /** Null inherits the global timeout. */
    var timeoutSec: Int? = null,
    /** Zero means no per-addon cap. */
    var maxLinks: Int = 0,
    /** When true (default), the global Quality & Languages rules also apply to this addon's streams. */
    var useUniversalFilter: Boolean = true,
    /** When true, [addonFilter] applies specifically to streams from this addon. */
    var useAddonFilter: Boolean = false,
    /** Stream filter overrides scoped to this addon only. */
    var addonFilter: FilterSettings = FilterSettings(),
)

/** Updates an addon's persisted enabled state without mutating a menu snapshot. */
internal fun Settings.setAddonEnabled(addonId: String, enabled: Boolean): Boolean {
    val addon = this.addons.firstOrNull { it.id == addonId } ?: return false
    addon.enabled = enabled
    return true
}

/** Removes an addon and only the homepage configuration owned by that addon. */
internal fun Settings.removeAddon(addonId: String): Boolean {
    if (!addons.removeAll { it.id == addonId }) return false
    val prefix = "$addonId|"
    catalogOrder.removeAll { it.startsWith(prefix) }
    customCatalogNames.keys.removeAll { it.startsWith(prefix) }
    catalogFilters.keys.removeAll { it.startsWith(prefix) }
    return true
}

/** Removes an imported row from MultiStremio without touching its source extension. */
internal fun Settings.removeExternalHomeRow(key: String): Boolean {
    if (!externalRows.removeAll { it.key == key }) return false
    catalogOrder.removeAll { it == key }
    customCatalogNames.remove(key)
    catalogFilters.remove(key)
    return true
}

data class FilterSettings(
    /** Allowed resolution buckets; 0 means "unknown resolution". */
    var allowedResolutions: MutableList<Int> = mutableListOf(2160, 1440, 1080, 720, 576, 480, 360, 240, 0),
    var hideCam: Boolean = true,
    var hideMagnets: Boolean = false,
    var hideUncachedDebrid: Boolean = false,
    var hevcMode: Int = MODE_ANY,
    var hdrMode: Int = MODE_ANY,
    var minSizeMb: Int = 0,
    var maxSizeGb: Int = 0,
    var strictSize: Boolean = false,
    var minSeeders: Int = 0,
    var strictSeeders: Boolean = false,
    var excludeKeywords: MutableList<String> = mutableListOf(),
    var requireKeywords: MutableList<String> = mutableListOf(),
    var requireLanguages: MutableList<String> = mutableListOf(),
    var strictLanguage: Boolean = false,
    var maxPerAddon: Int = 0,
    var maxTotal: Int = 0,
)

data class AddonFilterRule(
    val useUniversalFilter: Boolean = true,
    val addonFilter: FilterSettings? = null,
)

fun FilterSettings.deepCopy(): FilterSettings = copy(
    allowedResolutions = allowedResolutions.toMutableList(),
    excludeKeywords = excludeKeywords.toMutableList(),
    requireKeywords = requireKeywords.toMutableList(),
    requireLanguages = requireLanguages.toMutableList(),
)

private fun FilterSettings.sanitizeInPlace() {
    val validResolutions = setOf(2160, 1440, 1080, 720, 576, 480, 360, 240, 0)
    allowedResolutions = allowedResolutions
        .filter { it in validResolutions }
        .distinct()
        .toMutableList()
    hevcMode = hevcMode.coerceIn(MODE_ANY, MODE_ONLY)
    hdrMode = hdrMode.coerceIn(MODE_ANY, MODE_ONLY)
    minSizeMb = minSizeMb.coerceAtLeast(0)
    maxSizeGb = maxSizeGb.coerceAtLeast(0)
    minSeeders = minSeeders.coerceAtLeast(0)
    maxPerAddon = maxPerAddon.coerceAtLeast(0)
    maxTotal = maxTotal.coerceAtLeast(0)
    excludeKeywords = excludeKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
    requireKeywords = requireKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
    requireLanguages = requireLanguages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
}

data class SortCriterionSetting(
    var id: String = "resolution",
    /** true = descending; false = ascending. */
    var descending: Boolean = true,
)

data class SortCriterionDefinition(
    val id: String,
    val title: String,
    val description: String,
)

object SortCriteria {
    val all = listOf(
        SortCriterionDefinition("resolution", "Resolution", "Higher or lower video resolution"),
        SortCriterionDefinition("source", "Source", "REMUX, BluRay, WEB-DL and other source types"),
        SortCriterionDefinition("hdr", "HDR", "Dolby Vision, HDR10+ and other HDR formats"),
        SortCriterionDefinition("seeders", "Seeders", "Number of available torrent seeders"),
        SortCriterionDefinition("size", "File size", "Larger or smaller files"),
        SortCriterionDefinition("addon", "Addon order", "Position of the addon in your priority list"),
    )
    val ids = all.map { it.id }
    fun defaults() = mutableListOf(
        SortCriterionSetting("resolution", true),
        SortCriterionSetting("source", true),
        SortCriterionSetting("hdr", true),
        SortCriterionSetting("seeders", true),
        SortCriterionSetting("size", true),
        SortCriterionSetting("addon", false),
    )

    fun forPreset(preset: SortPreset): MutableList<SortCriterionSetting> = when (preset) {
        SortPreset.BEST_QUALITY -> listOf("resolution", "source", "hdr", "size", "addon")
            .map { SortCriterionSetting(it, it != "addon") }.toMutableList()
        SortPreset.QUALITY_SEEDERS -> listOf("resolution", "seeders", "size", "addon")
            .map { SortCriterionSetting(it, it != "addon") }.toMutableList()
        SortPreset.LARGEST -> listOf("size", "resolution", "addon")
            .map { SortCriterionSetting(it, it != "addon") }.toMutableList()
        SortPreset.SMALLEST -> listOf("size", "resolution", "addon")
            .map { SortCriterionSetting(it, it != "addon") }.toMutableList()
        SortPreset.MOST_SEEDERS -> listOf("seeders", "resolution", "addon")
            .map { SortCriterionSetting(it, it != "addon") }.toMutableList()
        SortPreset.ADDON_ORDER -> listOf("addon", "resolution", "size")
            .map { SortCriterionSetting(it, it != "addon") }.toMutableList()
    }
}

data class SortSettings(
    var preset: String = SortPreset.BEST_QUALITY.name,
    var cachedFirst: Boolean = false,
    var preferKeywords: MutableList<String> = mutableListOf(),
    var preferLanguages: MutableList<String> = mutableListOf(),
    /** Preferred codec order, e.g. HEVC, AV1, AVC. Empty means no extra codec preference. */
    var preferCodecs: MutableList<String> = mutableListOf(),
    /** Preferred audio format order, e.g. Atmos, TrueHD, DTS-HD, DD+, AAC. */
    var preferAudio: MutableList<String> = mutableListOf(),
    /**
     * CloudStream sorts quality before arrival order. Enabling this makes our comparator decisive;
     * resolution remains visible in the link label.
     */
    var overrideAppQuality: Boolean = false,
    /** First criterion wins; following criteria break ties when preset is CUSTOM. */
    var customOrder: MutableList<SortCriterionSetting> = SortCriteria.defaults(),
)

fun SortSettings.deepCopy(): SortSettings = copy(
    preferKeywords = preferKeywords.toMutableList(),
    preferLanguages = preferLanguages.toMutableList(),
    preferCodecs = preferCodecs.toMutableList(),
    preferAudio = preferAudio.toMutableList(),
    customOrder = customOrder.map { it.copy() }.toMutableList(),
)

private fun SortSettings.sanitizeInPlace() {
    preset = if (preset.equals("CUSTOM", true)) "CUSTOM" else SortPreset.from(preset).name
    preferKeywords = preferKeywords.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
    preferLanguages = preferLanguages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
    preferCodecs = preferCodecs.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
    preferAudio = preferAudio.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
    val savedOrder = customOrder
        .filter { it.id in SortCriteria.ids }
        .distinctBy { it.id }
        .map { it.copy() }
        .toMutableList()
    val presentCriteria = savedOrder.mapTo(mutableSetOf()) { it.id }
    customOrder = (savedOrder + SortCriteria.defaults().filter { it.id !in presentCriteria })
        .map { it.copy() }
        .toMutableList()
}

data class CatalogFilterConfig(
    var useUniversalFilter: Boolean = true,
    var useCatalogFilter: Boolean = false,
    var filter: FilterSettings = FilterSettings(),
    var sort: SortSettings = SortSettings(),
)

fun CatalogFilterConfig.deepCopy(): CatalogFilterConfig = copy(
    filter = filter.deepCopy(),
    sort = sort.deepCopy(),
)

internal fun CatalogFilterConfig.statusLabel(): String = when {
    useUniversalFilter && useCatalogFilter -> "Universal + custom"
    useUniversalFilter -> "Universal"
    useCatalogFilter -> "Catalog only"
    else -> "Off"
}

/**
 * Resolves the effective universal filter, sort order, and optional extra catalog filter rule
 * for playback started from a specific homepage catalog row.
 */
internal fun resolveCatalogStreamRules(
    universalFilter: FilterSettings,
    universalSort: SortSettings,
    catalogConfig: CatalogFilterConfig?,
): Triple<FilterSettings, SortSettings, FilterSettings?> = when {
    catalogConfig == null || (catalogConfig.useUniversalFilter && !catalogConfig.useCatalogFilter) ->
        Triple(universalFilter, universalSort, null)
    !catalogConfig.useUniversalFilter && catalogConfig.useCatalogFilter ->
        Triple(catalogConfig.filter, catalogConfig.sort, null)
    catalogConfig.useUniversalFilter && catalogConfig.useCatalogFilter ->
        Triple(universalFilter, catalogConfig.sort, catalogConfig.filter)
    else ->
        Triple(FilterSettings(hideCam = false), universalSort, null)
}

/**
 * Computes the insertion slot among the remaining (non-dragged) row centers.
 * The result is directly usable with LinearLayout.addView after removing the dragged row.
 */
object DragReorderMath {
    fun insertionIndex(otherItemCenters: List<Float>, pointerY: Float): Int =
        otherItemCenters.count { pointerY >= it }.coerceIn(0, otherItemCenters.size)
}

/** Stable list operations shared by the catalog-row UI and its JVM regression tests. */
object CatalogOrderMath {
    /**
     * Applies serial numbers to one addon section without moving rows across other sections.
     *
     * Positive positions may repeat. Rows tied on a position keep their current relative order,
     * making ties predictable and preventing an arbitrary jump. Gaps are allowed. Blank, zero,
     * negative or missing positions are rejected. The original group slots are retained.
     */
    fun reorderGroup(
        currentOrder: List<String>,
        groupKeys: List<String>,
        positions: Map<String, Int>,
    ): List<String>? {
        if (groupKeys.isEmpty()) return currentOrder.toList()
        val groupKeySet = groupKeys.toSet()
        if (groupKeySet.size != groupKeys.size || positions.keys != groupKeySet) return null

        val requested = groupKeys.map { key -> positions[key] ?: return null }
        if (requested.any { it <= 0 }) return null

        val groupIndexes = currentOrder.indices.filter { currentOrder[it] in groupKeySet }
        if (groupIndexes.size != groupKeys.size) return null

        // The explicit original index is the tie-breaker: duplicate positions never cause a
        // row to jump unpredictably, even if the sorting implementation changes.
        val sortedGroup = groupKeys.withIndex()
            .sortedWith(
                compareBy<IndexedValue<String>> { positions.getValue(it.value) }
                    .thenBy { it.index },
            )
            .map { it.value }

        return currentOrder.toMutableList().apply {
            groupIndexes.forEachIndexed { index, currentIndex ->
                this[currentIndex] = sortedGroup[index]
            }
        }
    }

    /**
     * Applies one global position sequence across every addon and imported extension row.
     *
     * Positive positions may repeat; tied rows keep their current relative order. Rows missing
     * from the current screen (for example, because an addon's manifest is temporarily unavailable)
     * retain their saved keys after the rows that can currently be edited.
     */
    fun reorderAll(
        currentOrder: List<String>,
        rowKeys: List<String>,
        positions: Map<String, Int>,
    ): List<String>? {
        if (rowKeys.isEmpty()) return currentOrder.distinct()
        val rowKeySet = rowKeys.toSet()
        if (rowKeySet.size != rowKeys.size || positions.keys != rowKeySet) return null
        if (positions.values.any { it <= 0 }) return null

        val orderedRows = rowKeys.withIndex()
            .sortedWith(
                compareBy<IndexedValue<String>> { positions.getValue(it.value) }
                    .thenBy { it.index },
            )
            .map { it.value }
        val unavailableKeys = currentOrder.filterNot { it in rowKeySet }.distinct()
        return orderedRows + unavailableKeys
    }

    /**
     * Moves one row to a 1-based position, shifting every row between its old and new
     * positions by one. Unlike sorting arbitrary serial values, this is an insertion operation:
     * moving row 50 to position 5 makes the old rows 5 through 49 become rows 6 through 50.
     */
    fun moveToPosition(
        currentOrder: List<String>,
        rowKey: String,
        requestedPosition: Int,
    ): List<String>? {
        if (currentOrder.isEmpty() || currentOrder.size != currentOrder.toSet().size) return null
        val currentIndex = currentOrder.indexOf(rowKey)
        if (currentIndex < 0 || requestedPosition !in 1..currentOrder.size) return null
        if (currentIndex == requestedPosition - 1) return currentOrder.toList()

        return currentOrder.toMutableList().apply {
            removeAt(currentIndex)
            add(requestedPosition - 1, rowKey)
        }
    }

    /** Seed every currently visible row before appending a newly imported row. */
    fun append(keys: List<String>, newKey: String): List<String> =
        (keys + newKey).distinct()
}

/**
 * Reorders complete homepage source groups without changing the order of rows inside a group.
 * Existing order keys for temporarily unavailable rows are retained after the visible groups.
 */
object HomepageGroupOrderMath {
    fun reorderCatalogGroups(
        currentOrder: List<String>,
        groupRows: Map<String, List<String>>,
        orderedGroupKeys: List<String>,
    ): List<String>? {
        if (groupRows.keys != orderedGroupKeys.toSet() || orderedGroupKeys.size != groupRows.size) return null
        val allRowKeys = groupRows.values.flatten()
        if (allRowKeys.size != allRowKeys.toSet().size) return null

        val visibleOrder = orderedGroupKeys.flatMap { groupRows[it] ?: return null }
        val visibleKeys = allRowKeys.toSet()
        val unavailableKeys = currentOrder.filterNot { it in visibleKeys }
        return visibleOrder + unavailableKeys
    }

    /**
     * Reorders only addons represented by homepage sections, leaving addons without homepage
     * rows in their existing slots. This keeps their relative priority stable.
     */
    fun reorderAddonSlots(
        currentAddonIds: List<String>,
        orderedGroupAddonIds: List<String>,
    ): List<String>? {
        if (orderedGroupAddonIds.isEmpty()) return currentAddonIds.toList()
        val selected = orderedGroupAddonIds.toSet()
        if (selected.size != orderedGroupAddonIds.size) return null
        val currentSelected = currentAddonIds.filter { it in selected }
        if (currentSelected.size != selected.size || currentSelected.toSet() != selected) return null

        val iterator = orderedGroupAddonIds.iterator()
        return currentAddonIds.map { id -> if (id in selected) iterator.next() else id }
    }
}

/** Stable identity for a catalog row across app launches and addon manifest refreshes. */
fun catalogOrderKey(addonId: String, type: String, catalogId: String): String =
    "$addonId|$type|$catalogId"

/** A stable reference to a homepage row owned by another installed CloudStream extension. */
data class ExternalRowConfig(
    var key: String = "",
    var providerName: String = "",
    var providerClass: String = "",
    var sourcePlugin: String = "",
    var rowName: String = "",
    /** Used only to resolve legacy duplicate rows when their opaque data has not changed. */
    var dataHash: String = "",
    var horizontalImages: Boolean = false,
    var enabled: Boolean = true,
)

/**
 * Identity for imported rows deliberately excludes their opaque request data and display name.
 * Those values can change when an extension updates without changing the logical homepage row.
 */
object ExternalRowIdentity {
    fun descriptor(
        sourcePlugin: String,
        providerClass: String,
        rowName: String,
        horizontalImages: Boolean,
    ): String = listOf(sourcePlugin, providerClass, rowName, horizontalImages.toString())
        .joinToString("\u0000")

    fun key(descriptor: String, occurrence: Int): String =
        "external:" + Hashing.sha256("$descriptor\u0000$occurrence")

    fun matches(saved: ExternalRowConfig, current: ExternalRowConfig): Boolean =
        saved.sourcePlugin == current.sourcePlugin &&
            saved.providerClass == current.providerClass &&
            saved.rowName == current.rowName &&
            saved.horizontalImages == current.horizontalImages
}

data class StreamFormatField(val id: String, val title: String, val description: String)

object StreamFormatFields {
    val all = listOf(
        StreamFormatField("addon", "Addon name", "The outer extension supplying streams, e.g. CNCVerse"),
        StreamFormatField("provider", "Provider / source name", "The inner provider of an aggregator addon, e.g. MovieBox or Vega Movies"),
        StreamFormatField("quality", "Video quality", "4K, 1080p, 720p and similar"),
        StreamFormatField("source", "Video source", "WEB-DL, BluRay, REMUX and similar"),
        StreamFormatField("hdr", "HDR format", "HDR10, Dolby Vision and similar"),
        StreamFormatField("codec", "Video codec", "HEVC, AV1 or AVC"),
        StreamFormatField("audio", "Audio format", "Atmos, TrueHD, DTS, AAC and similar"),
        StreamFormatField("language", "Audio language", "Languages detected from the release name"),
        StreamFormatField("subtitles", "Subtitle languages", "Languages available as subtitle tracks"),
        StreamFormatField("size", "File size", "Approximate size reported by the addon"),
        StreamFormatField("seeders", "Seeders", "Seeder count for torrent streams"),
        StreamFormatField("cache", "Cache status", "Cached or uncached"),
        StreamFormatField("link_type", "Link type", "Direct link or magnet link"),
        StreamFormatField("release", "Release name", "The original filename or release title"),
    )
    // Provider is optional: many addons expose no separate inner-provider name.
    val defaultOrder = all.map { it.id }.filterNot { it == "provider" }
}

data class StreamFormatSettings(
    var enabled: Boolean = false,
    var fields: MutableList<String> = StreamFormatFields.defaultOrder.toMutableList(),
    var separator: String = " · ",
    var showLabels: Boolean = false,
    /** AUTO preserves behavior from settings saved before named layouts were introduced. */
    var designPreset: String = "AUTO",
)

data class AddonProfileFilterSnapshot(
    var useUniversalFilter: Boolean = true,
    var useAddonFilter: Boolean = false,
    var addonFilter: FilterSettings = FilterSettings(),
)

/** A profile contains personal playback preferences and per-addon filter overrides; addon sources stay shared. */
data class ProfileSnapshot(
    var filter: FilterSettings = FilterSettings(),
    var addonFilters: MutableMap<String, AddonProfileFilterSnapshot> = mutableMapOf(),
    var sort: SortSettings = SortSettings(),
    var detailedLabels: Boolean = true,
    var streamFormat: StreamFormatSettings = StreamFormatSettings(),
    var fetchSubtitles: Boolean = true,
    var subtitleLanguages: MutableList<String> = mutableListOf(),
    var filterPreset: String = "AUTO",
)

fun Settings.profileSnapshot(): ProfileSnapshot = ProfileSnapshot(
    filter = filter.deepCopy(),
    addonFilters = addons.associate { addon ->
        addon.id to AddonProfileFilterSnapshot(
            useUniversalFilter = addon.useUniversalFilter,
            useAddonFilter = addon.useAddonFilter,
            addonFilter = addon.addonFilter.deepCopy(),
        )
    }.toMutableMap(),
    sort = sort.deepCopy(),
    detailedLabels = detailedLabels,
    streamFormat = streamFormat.copy(fields = streamFormat.fields.toMutableList()),
    fetchSubtitles = fetchSubtitles,
    subtitleLanguages = subtitleLanguages.toMutableList(),
    filterPreset = filterPreset,
)

fun Settings.applyProfile(profile: ProfileSnapshot) {
    filter = profile.filter.deepCopy()
    addons.forEach { addon ->
        val saved = profile.addonFilters[addon.id]
        if (saved != null) {
            addon.useUniversalFilter = saved.useUniversalFilter
            addon.useAddonFilter = saved.useAddonFilter
            addon.addonFilter = saved.addonFilter.deepCopy()
        } else {
            addon.useUniversalFilter = true
            addon.useAddonFilter = false
            addon.addonFilter = FilterSettings()
        }
    }
    sort = profile.sort.deepCopy()
    detailedLabels = profile.detailedLabels
    streamFormat = profile.streamFormat.copy(fields = profile.streamFormat.fields.toMutableList())
    fetchSubtitles = profile.fetchSubtitles
    subtitleLanguages = profile.subtitleLanguages.toMutableList()
    filterPreset = when (val preset = profile.filterPreset.uppercase(Locale.ROOT)) {
        "BALANCED", "BEST_QUALITY", "DATA_SAVER", "CUSTOM" -> preset
        else -> if (filter == FilterSettings() && sort == SortSettings()) "BALANCED" else "CUSTOM"
    }
}

data class Settings(
    var addons: MutableList<AddonConfig> = mutableListOf(),
    /** Stable keys defining the user's global order for all homepage rows. */
    var catalogOrder: MutableList<String> = mutableListOf(),
    /** Homepage rows selected from other installed CloudStream extensions. */
    var externalRows: MutableList<ExternalRowConfig> = mutableListOf(),
    var filter: FilterSettings = FilterSettings(),
    var sort: SortSettings = SortSettings(),
    var timeoutSec: Int = 30,
    var fetchSubtitles: Boolean = true,
    var subtitleLanguages: MutableList<String> = mutableListOf(),
    var detailedLabels: Boolean = true,
    var streamFormat: StreamFormatSettings = StreamFormatSettings(),
    var retryFailedAddonOnce: Boolean = false,
    var progressiveLinks: Boolean = true,
    var maxParallelAddonRequests: Int = 8,
    var manifestRefreshSchedule: String = "DAILY",
    /** Last selected quick filter profile; manual edits are marked CUSTOM by Config.update. */
    var filterPreset: String = "BALANCED",
    /** Optional user labels keyed by stable homepage-row identity. */
    var customCatalogNames: MutableMap<String, String> = mutableMapOf(),
    /** Optional per-catalog Quality & Languages overrides keyed by stable homepage-row identity. */
    var catalogFilters: MutableMap<String, CatalogFilterConfig> = mutableMapOf(),
    /** OFF, PREFIX or SUFFIX. */
    var rowTitleMode: String = "OFF",
    var seeded: Boolean = false,
    var profiles: MutableMap<String, ProfileSnapshot> = mutableMapOf(),
    var activeProfile: String = "Default",
)

/**
 * Copies every mutable settings collection while sharing immutable strings and cached manifest
 * text. Provider code uses this before iterating settings that the UI can update concurrently.
 */
fun Settings.addonFilterRules(): Map<Int, AddonFilterRule> =
    addons.withIndex().associate { (index, addon) ->
        index to AddonFilterRule(
            useUniversalFilter = addon.useUniversalFilter,
            addonFilter = if (addon.useAddonFilter) addon.addonFilter else null,
        )
    }

fun Settings.addonFilterRulesById(): Map<String, AddonFilterRule> =
    addons.associate { addon ->
        addon.id to AddonFilterRule(
            useUniversalFilter = addon.useUniversalFilter,
            addonFilter = if (addon.useAddonFilter) addon.addonFilter else null,
        )
    }

fun Settings.addonLimits(): Map<Int, Int> =
    addons.withIndex().mapNotNull { (index, addon) ->
        addon.maxLinks.takeIf { it > 0 }?.let { index to it }
    }.toMap()

fun Settings.addonLimitsById(): Map<String, Int> =
    addons.mapNotNull { addon ->
        addon.maxLinks.takeIf { it > 0 }?.let { addon.id to it }
    }.toMap()

fun Settings.snapshot(): Settings = copy(
    addons = addons.map { addon ->
        addon.copy(
            hiddenCatalogs = addon.hiddenCatalogs.toMutableList(),
            addonFilter = addon.addonFilter.deepCopy(),
        )
    }.toMutableList(),
    catalogOrder = catalogOrder.toMutableList(),
    externalRows = externalRows.map { it.copy() }.toMutableList(),
    customCatalogNames = customCatalogNames.toMutableMap(),
    catalogFilters = catalogFilters.mapValues { (_, cfg) -> cfg.deepCopy() }.toMutableMap(),
    filter = filter.deepCopy(),
    sort = sort.copy(
        preferKeywords = sort.preferKeywords.toMutableList(),
        preferLanguages = sort.preferLanguages.toMutableList(),
        preferCodecs = sort.preferCodecs.toMutableList(),
        preferAudio = sort.preferAudio.toMutableList(),
        customOrder = sort.customOrder.map { it.copy() }.toMutableList(),
    ),
    subtitleLanguages = subtitleLanguages.toMutableList(),
    streamFormat = streamFormat.copy(fields = streamFormat.fields.toMutableList()),
    profiles = profiles.mapValues { (_, profile) ->
        profile.copy(
            filter = profile.filter.deepCopy(),
            addonFilters = profile.addonFilters.mapValues { (_, addonProfile) ->
                addonProfile.copy(addonFilter = addonProfile.addonFilter.deepCopy())
            }.toMutableMap(),
            sort = profile.sort.copy(
                preferKeywords = profile.sort.preferKeywords.toMutableList(),
                preferLanguages = profile.sort.preferLanguages.toMutableList(),
                preferCodecs = profile.sort.preferCodecs.toMutableList(),
                preferAudio = profile.sort.preferAudio.toMutableList(),
                customOrder = profile.sort.customOrder.map { it.copy() }.toMutableList(),
            ),
            streamFormat = profile.streamFormat.copy(fields = profile.streamFormat.fields.toMutableList()),
            subtitleLanguages = profile.subtitleLanguages.toMutableList(),
        )
    }.toMutableMap(),
)


/**
 * Normalizes persisted/imported preferences before they reach network and playback code.
 * This keeps old backups and hand-edited JSON from creating invalid timeouts or filter states.
 */
fun Settings.sanitized(): Settings = sanitizeSettings(includeProfiles = true)

private fun Settings.sanitizeSettings(includeProfiles: Boolean): Settings {
    // Older settings files predate the preset label. Preserve manually customised values as Custom.
    if (filterPreset == "BALANCED" && (filter != FilterSettings() || sort != SortSettings())) {
        filterPreset = "CUSTOM"
    }

    timeoutSec = timeoutSec.coerceIn(5, 180)
    maxParallelAddonRequests = maxParallelAddonRequests.coerceIn(1, 16)
    manifestRefreshSchedule = manifestRefreshSchedule.uppercase(Locale.ROOT)
        .takeIf { it in setOf("MANUAL", "WEEKLY", "DAILY") } ?: "DAILY"

    filter.sanitizeInPlace()

    sort.sanitizeInPlace()

    val validDesignPresets = setOf("AUTO", "SIMPLE", "DETAILED", "COMPACT", "CUSTOM")
    streamFormat.designPreset = streamFormat.designPreset.uppercase(Locale.ROOT)
        .takeIf { it in validDesignPresets } ?: "AUTO"

    val validFieldIds = StreamFormatFields.all.map { it.id }.toSet()
    streamFormat.fields = streamFormat.fields.filter { it in validFieldIds }.distinct().toMutableList()
    if (streamFormat.separator !in setOf(" · ", " | ", " • ", " — ", " / ", "\n")) {
        streamFormat.separator = " · "
    }

    addons = addons.asSequence()
        .filter { it.url.isNotBlank() }
        .distinctBy { it.url }
        .onEach { addon ->
            if (addon.id.isBlank()) addon.id = Hashing.sha256(addon.url)
            if (addon.name.isBlank()) {
                addon.name = runCatching { java.net.URI(addon.url).host }.getOrNull().orEmpty().ifBlank { addon.url }
            }
            addon.timeoutSec = addon.timeoutSec?.coerceIn(5, 180)
            addon.maxLinks = addon.maxLinks.coerceIn(0, 50_000)
            addon.hiddenCatalogs = addon.hiddenCatalogs.filter { it.isNotBlank() }.distinct().toMutableList()
            addon.addonFilter.sanitizeInPlace()
        }
        .toMutableList()
    catalogOrder = catalogOrder.filter { it.isNotBlank() }.distinct().toMutableList()
    externalRows = externalRows.filter { it.key.isNotBlank() }.distinctBy { it.key }.toMutableList()
    subtitleLanguages = subtitleLanguages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().toMutableList()
    filterPreset = filterPreset.uppercase().takeIf { it in setOf("BALANCED", "BEST_QUALITY", "DATA_SAVER", "CUSTOM") } ?: "CUSTOM"
    rowTitleMode = rowTitleMode.uppercase().takeIf { it in setOf("OFF", "PREFIX", "SUFFIX") } ?: "OFF"
    customCatalogNames = customCatalogNames.mapValues { it.value.trim() }
        .filterValues { it.isNotBlank() }.toMutableMap()
    catalogFilters = catalogFilters
        .filterKeys { it.isNotBlank() }
        .mapValues { (_, cfg) ->
            cfg.deepCopy().apply {
                filter.sanitizeInPlace()
                sort.sanitizeInPlace()
            }
        }.toMutableMap()
    if (includeProfiles) {
        if (profiles.isEmpty()) profiles["Default"] = profileSnapshot()
        profiles = profiles.entries.asSequence()
            .map { (rawName, profile) -> rawName.trim().take(32) to profile }
            .filter { (name, _) -> name.isNotBlank() }
            .distinctBy { it.first.lowercase(Locale.ROOT) }
            .take(10)
            .associate { (name, profile) ->
                val normalizedProfilePreset = profile.filterPreset.uppercase(Locale.ROOT)
                    .takeIf { it in setOf("BALANCED", "BEST_QUALITY", "DATA_SAVER", "CUSTOM") }
                    ?: "AUTO"
                val profileSettings = Settings(
                    filter = profile.filter,
                    sort = profile.sort,
                    detailedLabels = profile.detailedLabels,
                    streamFormat = profile.streamFormat,
                    fetchSubtitles = profile.fetchSubtitles,
                    subtitleLanguages = profile.subtitleLanguages,
                    filterPreset = if (normalizedProfilePreset == "AUTO") "BALANCED" else normalizedProfilePreset,
                ).sanitizeSettings(includeProfiles = false)
                val sanitizedSnapshot = profileSettings.profileSnapshot()
                if (normalizedProfilePreset == "AUTO" && profile.filter == FilterSettings() && profile.sort == SortSettings()) {
                    sanitizedSnapshot.filterPreset = "AUTO"
                }
                sanitizedSnapshot.addonFilters = profile.addonFilters
                    .filterKeys { it.isNotBlank() }
                    .mapValues { (_, entry) ->
                        entry.copy(
                            addonFilter = entry.addonFilter.deepCopy().apply { sanitizeInPlace() },
                        )
                    }.toMutableMap()
                name to sanitizedSnapshot
            }.toMutableMap()
        if (profiles.isEmpty()) profiles["Default"] = profileSnapshot()
        if (activeProfile !in profiles) activeProfile = profiles.keys.first()
    }
    return this
}
