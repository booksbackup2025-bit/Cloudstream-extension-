package com.multistremio

import android.content.Context

/** Named snapshots for stream filters, ordering, link labels and subtitle preferences. */
internal object ProfileSettingsScreen {
    private const val MAX_PROFILES = 10

    private fun profileSummary(snapshot: ProfileSnapshot?): String {
        if (snapshot == null) return "Custom stream & subtitle preferences"
        val allowed = snapshot.filter.allowedResolutions
        val resText = when {
            allowed.isEmpty() || allowed.size >= 9 -> "Any res"
            allowed.size == 1 -> if (allowed[0] > 0) "${allowed[0]}p only" else "Unknown only"
            else -> allowed.filter { it > 0 }.maxOrNull()?.let { "≤${it}p" } ?: "Custom res"
        }
        val sizeText = if (snapshot.filter.maxSizeGb > 0) "≤${snapshot.filter.maxSizeGb} GB" else null
        val filterTags = listOfNotNull(
            if (snapshot.filter.hideMagnets) "No magnets" else null,
            if (snapshot.filter.hideUncachedDebrid) "Cached only" else null,
        ).firstOrNull()
        val sortText = if (snapshot.sort.preset.equals("CUSTOM", ignoreCase = true)) {
            "Custom order"
        } else {
            SortPreset.from(snapshot.sort.preset).label.substringBefore(" (")
        }
        val designText = when (snapshot.streamFormat.designPreset.uppercase()) {
            "COMPACT" -> "Compact"
            "DETAILED" -> "Detailed"
            "SIMPLE" -> "Simple"
            "CUSTOM" -> "Custom design"
            else -> if (snapshot.streamFormat.enabled) "Custom design" else if (snapshot.detailedLabels) "Detailed" else "Simple"
        }
        val subsText = if (snapshot.fetchSubtitles) "Subs on" else "Subs off"
        return listOfNotNull(resText, sizeText, filterTags, sortText, designText, subsText)
            .joinToString(" · ")
    }

    fun chooseFromHub(ctx: Context) {
        val settings = Config.snapshot()
        val items = buildList {
            settings.profiles.forEach { (name, snapshot) ->
                val active = name == settings.activeProfile
                add(SettingItem(
                    title = name,
                    summary = profileSummary(snapshot),
                    type = SettingItemType.Value,
                    valueLabel = if (active) "Active" else "Use",
                    badgeTone = if (active) StatusTone.Success else StatusTone.Neutral,
                    icon = "profile",
                    onClick = {
                        if (!active) {
                            activate(ctx, name, returnToHub = true)
                        } else {
                            profileDetail(ctx, name, onBack = { chooseFromHub(ctx) })
                        }
                    },
                    section = "Quick switch",
                ))
            }
            add(SettingItem(
                title = "Manage all profiles",
                summary = "Create, update, duplicate, rename, or delete saved profiles",
                icon = "edit",
                onClick = { show(ctx) },
                section = "More",
            ))
        }
        settingMenu(
            ctx = ctx,
            title = "Switch profile",
            items = items,
            back = { MainMenuSettingsScreen.show(ctx) },
            description = "Tap any profile to apply it instantly. Addons and homepage rows stay shared.",
            eyebrow = "ADDENSION  /  PROFILES",
            headerBadge = settings.activeProfile,
        )
    }

    fun show(ctx: Context) {
        val settings = Config.snapshot()
        val existingNames = settings.profiles.keys.map { it.lowercase() }.toSet()
        val items = buildList {
            settings.profiles.forEach { (name, snapshot) ->
                val active = name == settings.activeProfile
                add(SettingItem(
                    title = name,
                    summary = profileSummary(snapshot),
                    type = SettingItemType.Value,
                    valueLabel = if (active) "Active" else "Manage",
                    badgeTone = if (active) StatusTone.Success else StatusTone.Neutral,
                    icon = "profile",
                    onClick = { profileDetail(ctx, name, onBack = { show(ctx) }) },
                    section = "Saved profiles (${settings.profiles.size}/$MAX_PROFILES)",
                    searchKeywords = listOf("profile", name, if (active) "active" else "switch"),
                ))
            }
            add(SettingItem(
                title = "Save current as new profile",
                summary = "Snapshot your current filters, sorting, link design and subtitle settings",
                icon = "plus",
                onClick = { saveAs(ctx) },
                section = "Create",
                searchKeywords = listOf("save", "new profile", "snapshot", "create"),
            ))
            add(SettingItem(
                title = "Update active profile",
                summary = "Overwrite \"${settings.activeProfile}\" with your current live settings",
                type = SettingItemType.Value,
                valueLabel = settings.activeProfile,
                badgeTone = StatusTone.Accent,
                icon = "refresh",
                onClick = { updateSnapshot(ctx, settings.activeProfile, onBack = { show(ctx) }) },
                section = "Create",
                searchKeywords = listOf("update", "overwrite", "sync", "active profile"),
            ))
            val starters = listOf(
                Triple("Home", "All resolutions, hide CAM, best quality sort and subtitles on", "home"),
                Triple("Balanced", "Up to 1080p, hide CAM, balanced order and subtitles on", "rows"),
                Triple("Mobile data", "Up to 720p, max 4 GB, smallest first and subtitles off", "bolt"),
                Triple("Clean & fast", "Hide magnets, hide uncached debrid and cached links first", "filter"),
            )
            starters.forEach { (starterName, starterSummary, starterIcon) ->
                if (starterName.lowercase() !in existingNames) {
                    add(SettingItem(
                        title = "Create $starterName starter",
                        summary = starterSummary,
                        icon = starterIcon,
                        onClick = { createStarter(ctx, starterName) },
                        section = "Starter profiles",
                        searchKeywords = listOf("create", "starter", starterName.lowercase()),
                    ))
                }
            }
        }
        settingMenu(
            ctx = ctx,
            title = "Profiles",
            items = items,
            back = { MainMenuSettingsScreen.show(ctx) },
            description = "Tap any profile to activate, update, duplicate, rename, or delete it. Addons and homepage rows stay shared.",
            showRefreshNotice = true,
            eyebrow = "ADDENSION  /  PROFILES",
            headerBadge = settings.activeProfile,
        )
    }

    private fun profileDetail(ctx: Context, name: String, onBack: () -> Unit) {
        val settings = Config.snapshot()
        val snapshot = settings.profiles[name]
        if (snapshot == null) {
            show(ctx)
            return
        }
        val active = name == settings.activeProfile
        val items = buildList {
            if (!active) {
                add(SettingItem(
                    title = "Use this profile",
                    summary = "Apply filters, sorting, link design and subtitle settings from $name",
                    type = SettingItemType.Value,
                    valueLabel = "Apply",
                    badgeTone = StatusTone.Success,
                    icon = "check",
                    onClick = { activate(ctx, name, returnToHub = false) },
                    section = "Actions",
                ))
            }
            add(SettingItem(
                title = "Update with current settings",
                summary = "Replace $name's saved snapshot with your current live configuration",
                icon = "refresh",
                onClick = { updateSnapshot(ctx, name, onBack = { profileDetail(ctx, name, onBack) }) },
                section = "Actions",
            ))
            add(SettingItem(
                title = "Duplicate profile",
                summary = "Clone $name under a new name to customize safely",
                icon = "copy",
                onClick = { duplicate(ctx, name, onBack = { profileDetail(ctx, name, onBack) }) },
                section = "Actions",
            ))
            add(SettingItem(
                title = "Rename profile",
                summary = "Change the display name of $name",
                type = SettingItemType.Value,
                valueLabel = name,
                badgeTone = StatusTone.Neutral,
                icon = "edit",
                onClick = { rename(ctx, name, onBack = onBack) },
                section = "Manage",
            ))
            add(SettingItem(
                title = "Delete profile",
                summary = "The current live settings stay in effect (with automatic backup)",
                danger = true,
                icon = "trash",
                onClick = { delete(ctx, name, onCancelBack = { profileDetail(ctx, name, onBack) }) },
                section = "Manage",
            ))
        }
        settingMenu(
            ctx = ctx,
            title = name,
            items = items,
            back = onBack,
            description = profileSummary(snapshot),
            eyebrow = "ADDENSION  /  PROFILES",
            headerBadge = if (active) "Active" else "Saved",
        )
    }

    private fun activate(ctx: Context, name: String, returnToHub: Boolean) {
        Config.update {
            profiles[name]?.let { applyProfile(it) }
            activeProfile = name
        }
        toast(ctx, "Using $name profile.")
        if (returnToHub) MainMenuSettingsScreen.show(ctx) else show(ctx)
    }

    private fun updateSnapshot(ctx: Context, name: String, onBack: () -> Unit) {
        confirm(
            ctx,
            "Update $name?",
            "Overwrite the saved snapshot for \"$name\" with your current filters, sorting, link design and subtitle settings?",
            onCancel = onBack,
        ) {
            Config.update {
                profiles[name] = profileSnapshot()
            }
            toast(ctx, "Updated $name profile.")
            onBack()
        }
    }

    private fun duplicate(ctx: Context, sourceName: String, onBack: () -> Unit) {
        val settings = Config.snapshot()
        if (settings.profiles.size >= MAX_PROFILES) {
            toast(ctx, "You can save up to $MAX_PROFILES profiles.")
            onBack()
            return
        }
        val source = settings.profiles[sourceName] ?: run {
            show(ctx)
            return
        }
        prompt(
            ctx,
            "Duplicate $sourceName",
            "Choose a name for the copied profile.",
            "$sourceName copy".take(32),
            false,
            onCancel = onBack,
            validate = { raw ->
                val name = raw.trim().take(32)
                when {
                    name.isBlank() -> "Enter a profile name."
                    settings.profiles.keys.any { it.equals(name, ignoreCase = true) } ->
                        "A profile with that name already exists."
                    else -> null
                }
            },
        ) { raw ->
            val newName = raw.trim().take(32)
            Config.update {
                profiles[newName] = source.copy(
                    filter = source.filter.deepCopy(),
                    sort = source.sort.deepCopy(),
                    streamFormat = source.streamFormat.copy(fields = source.streamFormat.fields.toMutableList()),
                    subtitleLanguages = source.subtitleLanguages.toMutableList(),
                    addonFilters = source.addonFilters.mapValues { (_, v) ->
                        v.copy(addonFilter = v.addonFilter.deepCopy())
                    }.toMutableMap(),
                )
            }
            toast(ctx, "Duplicated to $newName.")
            show(ctx)
        }
    }

    private fun saveAs(ctx: Context) {
        val settings = Config.snapshot()
        if (settings.profiles.size >= MAX_PROFILES) {
            toast(ctx, "You can save up to $MAX_PROFILES profiles.")
            show(ctx)
            return
        }
        prompt(
            ctx,
            "Save current as profile",
            "Choose a name for this settings snapshot.",
            "",
            false,
            onCancel = { show(ctx) },
            validate = { raw ->
                val name = raw.trim().take(32)
                when {
                    name.isBlank() -> "Enter a profile name."
                    settings.profiles.keys.any { it.equals(name, ignoreCase = true) } ->
                        "A profile with that name already exists."
                    else -> null
                }
            },
        ) { raw ->
            val name = raw.trim().take(32)
            Config.update {
                profiles[name] = profileSnapshot()
                activeProfile = name
            }
            toast(ctx, "Saved $name profile.")
            show(ctx)
        }
    }

    private fun createStarter(ctx: Context, name: String) {
        val settings = Config.snapshot()
        if (settings.profiles.keys.any { it.equals(name, ignoreCase = true) }) {
            toast(ctx, "$name profile already exists.")
            show(ctx)
            return
        }
        if (settings.profiles.size >= MAX_PROFILES) {
            toast(ctx, "You can save up to $MAX_PROFILES profiles.")
            show(ctx)
            return
        }
        Config.update {
            val starter = profileSnapshot()
            when (name) {
                "Home" -> {
                    starter.filter = FilterSettings(hideCam = true)
                    starter.sort = SortSettings(preset = SortPreset.BEST_QUALITY.name)
                    starter.sort.customOrder = SortCriteria.defaults()
                    starter.fetchSubtitles = true
                    starter.detailedLabels = true
                    starter.filterPreset = "BEST_QUALITY"
                }
                "Balanced" -> {
                    starter.filter = FilterSettings(
                        allowedResolutions = mutableListOf(1080, 720, 576, 480, 360, 240, 0),
                        hideCam = true,
                    )
                    starter.sort = SortSettings(preset = SortPreset.BEST_QUALITY.name)
                    starter.sort.customOrder = SortCriteria.defaults()
                    starter.fetchSubtitles = true
                    starter.filterPreset = "CUSTOM"
                }
                "Mobile data" -> {
                    starter.filter = FilterSettings(
                        allowedResolutions = mutableListOf(720, 576, 480, 360, 240, 0),
                        hideCam = true,
                        maxSizeGb = 4,
                    )
                    starter.addonFilters = addons.associate { addon ->
                        addon.id to AddonProfileFilterSnapshot(
                            useUniversalFilter = true,
                            useAddonFilter = false,
                        )
                    }.toMutableMap()
                    starter.sort = SortSettings(preset = SortPreset.SMALLEST.name)
                    starter.sort.customOrder = SortCriteria.forPreset(SortPreset.SMALLEST)
                    starter.fetchSubtitles = false
                    starter.streamFormat = StreamFormatSettings(
                        enabled = true,
                        fields = mutableListOf("addon", "quality", "size"),
                        showLabels = false,
                        designPreset = "COMPACT",
                    )
                    starter.detailedLabels = true
                    starter.filterPreset = "CUSTOM"
                }
                "Clean & fast" -> {
                    starter.filter = FilterSettings(
                        hideCam = true,
                        hideMagnets = true,
                        hideUncachedDebrid = true,
                    )
                    starter.sort = SortSettings(
                        preset = SortPreset.BEST_QUALITY.name,
                        cachedFirst = true,
                    )
                    starter.sort.customOrder = SortCriteria.defaults()
                    starter.streamFormat = StreamFormatSettings(
                        enabled = true,
                        fields = mutableListOf("addon", "quality", "size"),
                        showLabels = false,
                        designPreset = "COMPACT",
                    )
                    starter.filterPreset = "CUSTOM"
                }
            }
            profiles[name] = starter
            applyProfile(starter)
            activeProfile = name
        }
        toast(ctx, "Created and switched to $name profile.")
        show(ctx)
    }

    private fun rename(ctx: Context, oldName: String, onBack: () -> Unit) {
        val settings = Config.snapshot()
        prompt(
            ctx,
            "Rename profile",
            null,
            oldName,
            false,
            onCancel = onBack,
            validate = { raw ->
                val newName = raw.trim().take(32)
                when {
                    newName.isBlank() -> "Enter a profile name."
                    newName != oldName && settings.profiles.keys.any { it.equals(newName, ignoreCase = true) } ->
                        "A profile with that name already exists."
                    else -> null
                }
            },
        ) { raw ->
            val newName = raw.trim().take(32)
            if (newName != oldName) {
                Config.update {
                    val value = profiles.remove(oldName)
                    if (value != null) profiles[newName] = value
                    if (activeProfile == oldName) activeProfile = newName
                }
                toast(ctx, "Renamed profile to $newName.")
            }
            show(ctx)
        }
    }

    private fun delete(ctx: Context, name: String, onCancelBack: () -> Unit) {
        val settings = Config.snapshot()
        if (settings.profiles.size <= 1) {
            toast(ctx, "Keep at least one profile.")
            onCancelBack()
            return
        }
        confirm(ctx, "Delete $name profile?", "This removes the saved snapshot. The current playback settings stay in effect.", onCancel = onCancelBack) {
            val beforeDeletion = Config.snapshot()
            if (AutomaticBackupStore(ctx).create("Before deleting $name profile", beforeDeletion) == null) {
                toast(ctx, "Profile deletion cancelled because the automatic backup could not be saved.")
                onCancelBack()
                return@confirm
            }
            Config.update {
                profiles.remove(name)
                if (activeProfile == name) activeProfile = profiles.keys.first()
            }
            show(ctx)
            showUndoSnackbar(ctx, "$name profile deleted") {
                Config.replace(beforeDeletion)
                toast(ctx, "$name profile restored.")
                show(ctx)
            }
        }
    }
}
