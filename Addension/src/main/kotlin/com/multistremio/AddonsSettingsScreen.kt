package com.multistremio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.URL
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

internal object AddonsSettingsScreen {
    fun show(ctx: Context) = addonsMenu(ctx)
    fun showAddon(ctx: Context, addon: AddonConfig, onBack: () -> Unit = { addonsMenu(ctx) }) = addonMenu(ctx, addon, onBack)

    private fun addonsMenu(ctx: Context, initialFilter: String = "All") {
        val initialQuery = SettingsDialogHost.consumeNextMenuSearch()
        val settings = Config.snapshot()
        val addons = settings.addons
        val addonRows = linkedMapOf<String, LinearLayout>()
        val dragHandlesById = linkedMapOf<String, View>()
        val colors = palette(ctx)
        val enabledCount = addons.count { it.enabled }
        val root = shell(
            ctx = ctx,
            title = "Addons",
            description = "Drag the grip to set priority. Tap an addon to configure capabilities, timeouts, and filters.",
            backAction = { MainMenuSettingsScreen.show(ctx) },
            eyebrow = "ADDENSION  /  SOURCES",
            headerBadge = if (addons.isEmpty()) "0 sources" else "$enabledCount/${addons.size} active",
        )
        HomeRefreshNotice.addTo(ctx, root)
        val pageSize = 50
        var renderedCount = 0
        var activeFilter = initialFilter
        var currentQuery = initialQuery
        lateinit var appendNextPage: () -> Unit
        val scroll = IncrementalScrollView(ctx, dp(ctx, 240)) { appendNextPage() }.apply { clipToPadding = false }
        val list = vertical(ctx)
        if (addons.isEmpty()) {
            val emptyCard = settingsCard(ctx, colors).apply {
                setPadding(dp(ctx, 18), dp(ctx, 22), dp(ctx, 18), dp(ctx, 22))
                gravity = Gravity.CENTER_HORIZONTAL
                iconTile(ctx, colors, "addons", StatusTone.Accent, 44, 10)?.let { tile ->
                    addView(tile, LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)).apply { bottomMargin = dp(ctx, 10) })
                }
                addView(text(ctx, "No addons installed yet", 15f, colors.primary, true).apply { gravity = Gravity.CENTER })
                addView(text(ctx, "Tap Add addon below to paste a Stremio manifest URL.", 12.5f, colors.secondary).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(ctx, 4), 0, 0)
                })
            }
            list.addView(emptyCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun badgeFor(addon: AddonConfig): Pair<String, StatusTone> {
            val label = addonHealthLabel(addon)
            val elapsed = AddonHealthStore.get(addon.id)?.elapsedMs
            val badgeText = if (elapsed != null && label in setOf("OK", "Slow")) "$label · ${elapsed}ms" else label
            val tone = when (label) {
                "OK" -> StatusTone.Success
                "Slow" -> StatusTone.Warning
                "Failing" -> StatusTone.Danger
                else -> StatusTone.Neutral
            }
            return badgeText to tone
        }

        fun applyBadgeStyle(badge: TextView, addon: AddonConfig) {
            val (badgeText, tone) = badgeFor(addon)
            val (bg, fg) = toneColors(colors, tone)
            val stroke = if (tone == StatusTone.Neutral) colors.cardStroke else withAlpha(fg, 72)
            badge.text = badgeText
            badge.setTextColor(fg)
            badge.background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(ctx, 999).toFloat()
                setStroke(dp(ctx, 1), stroke)
            }
        }

        appendNextPage = {
            val pageEnd = minOf(renderedCount + pageSize, addons.size)
            while (renderedCount < pageEnd) {
                val addon = addons[renderedCount++]
                val handle = LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER
                    contentDescription = "Drag to change priority for ${addon.name}"
                    isFocusable = true
                    minimumWidth = dp(ctx, 38)
                    minimumHeight = dp(ctx, 48)
                    addView(ImageView(ctx).apply {
                        setImageDrawable(IconDrawable(SettingsIcons.GRIP, colors.secondary))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
                }
                dragHandlesById[addon.id] = handle
                val healthBadge = statusBadge(ctx, colors, "", StatusTone.Neutral, tagValue = "addon-health:${addon.id}").apply {
                    applyBadgeStyle(this, addon)
                }
                val capsText = text(ctx, addonCapabilitiesLine(addon), 11.5f, colors.secondary).apply {
                    setPadding(0, dp(ctx, 4), 0, 0)
                }
                val labels = vertical(ctx).apply {
                    val titleRow = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(ctx, addon.name, 14.5f, colors.primary, true).apply {
                            maxLines = 1
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(ctx, 6)
                        })
                        addView(healthBadge)
                    }
                    addView(titleRow)
                    addView(capsText)
                    setOnClickListener {
                        commitAddonListOrder(ctx, list)
                        addonMenu(ctx, Config.snapshot().addons.firstOrNull { it.id == addon.id } ?: addon) {
                            addonsMenu(ctx, activeFilter)
                        }
                    }
                    isClickable = true
                    isFocusable = true
                    contentDescription = "${addon.name}, ${addonSummary(addon)}"
                }
                val toggle = android.widget.Switch(ctx).apply {
                    isChecked = addon.enabled
                    isFocusable = true
                    applySwitchTintCompat(this, addon.enabled, colors)
                    contentDescription = "${addon.name}, ${if (addon.enabled) "enabled" else "disabled"}"
                    setOnCheckedChangeListener { _, enabled ->
                        applySwitchTintCompat(this, enabled, colors)
                        saveSettings(ctx) { this.setAddonEnabled(addon.id, enabled) }
                        HomeRefreshNotice.mark()
                        contentDescription = "${addon.name}, ${if (enabled) "enabled" else "disabled"}"
                        val snapshotAddons = Config.snapshot().addons
                        val current = snapshotAddons.firstOrNull { it.id == addon.id } ?: addon.copy(enabled = enabled)
                        applyBadgeStyle(healthBadge, current)
                        capsText.text = addonCapabilitiesLine(current)
                        labels.contentDescription = "${current.name}, ${addonSummary(current)}"
                        val activeCount = snapshotAddons.count { it.enabled }
                        updateShellHeaderBadge(
                            SettingsDialogHost.currentScreenRoot(),
                            if (snapshotAddons.isEmpty()) "0 sources" else "$activeCount/${snapshotAddons.size} active",
                        )
                    }
                }
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(ctx, 6), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
                    background = cardDrawable(ctx, colors.surface, colors.cardStroke, 15)
                    minimumHeight = dp(ctx, 68)
                    tag = addon.id
                    addView(handle, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 48)))
                    addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(ctx, 8)
                    })
                    addView(toggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                addonRows[addon.id] = row
                list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(ctx, 6)
                })
                installDragReordering(ctx, handle, row, list, scroll, colors,
                    onDrop = { saveAddonPriority(ctx, list) }, onMoved = {})
            }
        }

        appendNextPage()
        if (initialQuery.isNotBlank()) while (renderedCount < addons.size) appendNextPage()

        fun matchesQuery(addon: AddonConfig, query: String): Boolean {
            val latest = Config.snapshot().addons.firstOrNull { it.id == addon.id } ?: addon
            val filterMatch = when (activeFilter) {
                "Enabled" -> latest.enabled
                "Alerts" -> addonHealthLabel(latest) in setOf("Slow", "Failing")
                else -> true
            }
            if (!filterMatch) return false
            return query.isBlank() ||
                query.trim().lowercase() in setOf("priority", "order", "reorder", "drag") ||
                listOf(latest.name, latest.url, addonHealthLabel(latest), addonCapabilities(latest))
                    .any { it.contains(query.trim(), ignoreCase = true) }
        }

        fun applyListFilter(query: String = currentQuery) {
            currentQuery = query
            val isFiltered = query.isNotBlank() || activeFilter != "All"
            if (isFiltered) {
                while (renderedCount < addons.size) appendNextPage()
            }
            addons.forEach { addon ->
                addonRows[addon.id]?.visibility = if (matchesQuery(addon, query)) View.VISIBLE else View.GONE
                dragHandlesById[addon.id]?.visibility = if (isFiltered) View.GONE else View.VISIBLE
            }
        }
        if (initialQuery.isNotBlank() || activeFilter != "All") applyListFilter(initialQuery)

        val (searchContainer, _) = searchBarWithClear(ctx, "Search addons", colors, initialQuery) { query ->
            applyListFilter(query)
        }
        root.addView(searchContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 8)
        })

        if (addons.size >= 2) {
            val filterOptions = listOf("All", "Enabled", "Alerts")
            val filterButtons = linkedMapOf<String, TextView>()
            fun refreshFilterChips() {
                filterButtons.forEach { (label, chip) ->
                    val selected = label == activeFilter
                    chip.setTextColor(if (selected) colors.onAccent() else colors.secondary)
                    chip.setTypeface(chip.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    chip.background = cardDrawable(
                        ctx,
                        if (selected) colors.accent else colors.surface,
                        if (selected) Color.TRANSPARENT else colors.cardStroke,
                        999,
                    )
                }
            }
            val chipRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            filterOptions.forEachIndexed { idx, label ->
                val chip = text(ctx, label, 12f, colors.secondary).apply {
                    gravity = Gravity.CENTER
                    minHeight = dp(ctx, 34)
                    isClickable = true
                    isFocusable = true
                    setPadding(dp(ctx, 13), dp(ctx, 5), dp(ctx, 13), dp(ctx, 5))
                    setOnClickListener {
                        activeFilter = label
                        refreshFilterChips()
                        applyListFilter(currentQuery)
                    }
                }
                filterButtons[label] = chip
                chipRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx < filterOptions.lastIndex) marginEnd = dp(ctx, 6)
                })
            }
            refreshFilterChips()
            root.addView(HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                addView(chipRow)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(ctx, 8)
            })
        }

        scroll.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val scrollHeight = if (addons.isEmpty()) {
            ViewGroup.LayoutParams.WRAP_CONTENT
        } else {
            cappedMenuHeight(ctx, 540, maxOf(160, addons.size * 76), chromeReserveDp = 310)
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            scrollHeight,
        ).apply { topMargin = dp(ctx, 2) })
        addFooter(ctx, root, "Add addon", { addAddon(ctx) }, "Test all", {
            checkAddonConnections(ctx, activeFilter) {
                addons.forEach { addon ->
                    val badge = list.findViewWithTag<TextView>("addon-health:${addon.id}") ?: return@forEach
                    val current = Config.snapshot().addons.firstOrNull { it.id == addon.id } ?: addon
                    applyBadgeStyle(badge, current)
                }
            }
        })
        SettingsDialogHost.show(ctx, "menu:Addons", root) { MainMenuSettingsScreen.show(ctx) }
    }

    private fun addonHealthLabel(addon: AddonConfig): String {
        val health = AddonHealthStore.get(addon.id)
        return health?.label(disabled = !addon.enabled) ?: if (addon.enabled) "Not checked" else "Disabled"
    }

    private fun addonCapabilities(addon: AddonConfig): String = listOfNotNull(
        if (addon.useCatalogs) "catalogs" else null,
        if (addon.useOther) "other" else null,
        if (addon.useMeta) "metadata" else null,
        if (addon.useStreams) "streams" else null,
        if (addon.useSubtitles) "subtitles" else null,
    ).joinToString(" · ").ifBlank { "No capabilities enabled" }

    private fun addonCapabilitiesLine(addon: AddonConfig): String = buildString {
        append(addonCapabilities(addon))
        if (!addon.useUniversalFilter) append(" · universal off")
        if (addon.useAddonFilter) append(" · custom filter")
    }

    private fun addonSummary(addon: AddonConfig): String = buildString {
        append(addonHealthLabel(addon))
        AddonHealthStore.get(addon.id)?.let { append(" · ${it.elapsedMs} ms") }
        append(" · ").append(addonCapabilitiesLine(addon))
    }

    private fun commitAddonListOrder(ctx: Context, list: LinearLayout) {
        val ids = (0 until list.childCount).mapNotNull { list.getChildAt(it).tag as? String }
        val currentIds = Config.snapshot().addons.map { it.id }
        if (ids.isNotEmpty() && ids.size <= currentIds.size && ids.toSet() == currentIds.take(ids.size).toSet()) {
            Config.update {
                val byId = addons.associateBy { it.id }
                val loaded = ids.toSet()
                addons = (ids + currentIds.filter { it !in loaded }).mapNotNull { byId[it] }.toMutableList()
            }
        }
    }

    private fun addonPriorityDialog(ctx: Context) {
        val ordered = Config.snapshot().addons
        if (ordered.size < 2) {
            toast(ctx, "Add at least two addons to change their priority.")
            addonsMenu(ctx)
            return
        }
        val colors = palette(ctx)
        val root = shell(
            ctx = ctx,
            title = "Addon priority",
            description = "Higher addons are queried first for stream tie-breaking and metadata. Drag the grip or use arrows.",
            backAction = { addonsMenu(ctx) },
            eyebrow = "ADDENSION  /  SOURCES",
        )
        val scroll = ScrollView(ctx)
        val list = vertical(ctx)
        fun refreshNumbers() {
            for (index in 0 until list.childCount) {
                val row = list.getChildAt(index) as? LinearLayout ?: continue
                val label = row.getChildAt(1) as? TextView ?: continue
                label.text = "${index + 1}. ${label.tag as? String ?: ""}"
            }
        }
        ordered.forEachIndexed { index, addon ->
            val handle = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                contentDescription = "Drag to change priority for ${addon.name}"
                addView(ImageView(ctx).apply {
                    setImageDrawable(IconDrawable(SettingsIcons.GRIP, colors.secondary))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
            }
            val label = text(ctx, "${index + 1}. ${addon.name}", 14f, colors.primary, true).apply {
                tag = addon.name
            }
            lateinit var row: LinearLayout
            row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
                background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
                tag = addon.id
                addView(handle, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 44)))
                addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val controls = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(iconButton(ctx, colors, SettingsIcons.ARROW_UP, "Move ${addon.name} up", colors.primary, colors.surfaceElevated, 38) {
                        val position = list.indexOfChild(row)
                        if (position > 0) {
                            list.removeView(row)
                            list.addView(row, position - 1)
                            refreshNumbers()
                            saveAddonPriority(ctx, list)
                        }
                    }, LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38)).apply { marginEnd = dp(ctx, 4) })
                    addView(iconButton(ctx, colors, SettingsIcons.ARROW_DOWN, "Move ${addon.name} down", colors.primary, colors.surfaceElevated, 38) {
                        val position = list.indexOfChild(row)
                        if (position in 0 until list.childCount - 1) {
                            list.removeView(row)
                            list.addView(row, position + 1)
                            refreshNumbers()
                            saveAddonPriority(ctx, list)
                        }
                    }, LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38)))
                }
                addView(controls, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            list.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 6) })
            installDragReordering(
                ctx, handle, row, list, scroll, colors,
                onDrop = {
                    saveAddonPriority(ctx, list)
                    refreshNumbers()
                },
                onMoved = { refreshNumbers() },
            )
        }
        scroll.addView(list, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            cappedMenuHeight(ctx, 380, maxOf(100, ordered.size * 56)),
        ))
        addFooter(ctx, root, "Done", { addonsMenu(ctx) })
        SettingsDialogHost.show(ctx, "addon-priority", root, { addonsMenu(ctx) })
    }

    private fun saveAddonPriority(ctx: Context, list: LinearLayout) {
        val ids = (0 until list.childCount).mapNotNull { list.getChildAt(it).tag as? String }
        val currentIds = Config.snapshot().addons.map { it.id }
        if (ids.isEmpty() || ids.size > currentIds.size || ids.toSet() != currentIds.take(ids.size).toSet()) {
            toast(ctx, "Could not save addon priority.")
            return
        }
        Config.update {
            val byId = addons.associateBy { it.id }
            val loaded = ids.toSet()
            addons = (ids + currentIds.filter { it !in loaded }).mapNotNull { byId[it] }.toMutableList()
        }
        toast(ctx, "Addon priority saved.")
    }

    private data class AddonHealthResult(
        val name: String,
        val success: Boolean,
        val elapsedMs: Long,
        val detail: String,
    )

    /** Checks addon manifests off the UI thread, with bounded concurrency and no URL/token exposure. */
    private fun checkAddonConnections(ctx: Context, returnFilter: String = "All", onComplete: (() -> Unit)? = null) {
        val installed = Config.snapshot().addons
        if (installed.isEmpty()) {
            toast(ctx, "Add an addon before running a connection check.")
            addonsMenu(ctx, returnFilter)
            return
        }
        var hidden = false
        val progressDialog = progress(
            ctx,
            "Checking addon connections",
            "Checking ${installed.size} addon(s). Hide this dialog to leave settings; the checks will continue.",
        ) { hidden = true }

        thread(start = true, name = "multistremio-health-check") {
            val executor = Executors.newFixedThreadPool(minOf(4, installed.size))
            val results = try {
                installed.map { addon ->
                    addon to executor.submit<AddonHealthResult> {
                        val started = System.nanoTime()
                        val response = SimpleHttp.getDetailed(Urls.manifest(addon.url), timeoutMs = 8000)
                        val manifest = Json.parse<Manifest>(response.body)
                        val assessment = AddonHealthClassifier.assess(response, manifest)
                        val success = assessment.success
                        val elapsed = (System.nanoTime() - started) / 1_000_000L
                        AddonHealthStore.record(addon.id, success, elapsed)

                        if (success && response.body != null && manifest != null) {
                            AddonCircuitBreaker.clearAddon(addon)
                            StremioResponseCache.clearAddon(addon)
                            Config.update {
                                val saved = this.addons.firstOrNull {
                                    it.id == addon.id && it.url == addon.url
                                }
                                if (saved != null) {
                                    saved.manifest = response.body
                                    saved.manifestFetchedAt = System.currentTimeMillis()
                                    if (saved.name.isBlank()) saved.name = manifest.name.orEmpty()
                                }
                            }
                        }

                        val cached = Config.manifestOf(addon) != null
                        val detail = if (success) buildString {
                            append(StreamDiagnostics.safeAddonName(manifest?.name?.takeIf { it.isNotBlank() } ?: addon.name))
                            manifest?.version?.takeIf { it.isNotBlank() }?.let { append(" · v").append(it) }
                            append(" · ${manifest?.catalogs.orEmpty().size} catalogs")
                        } else assessment.detail + if (cached) " · saved manifest retained" else ""
                        AddonHealthResult(StreamDiagnostics.safeAddonName(addon.name), success, elapsed, detail)
                    }
                }.map { (addon, future) ->
                    runCatching { future.get() }.getOrElse {
                        AddonHealthResult(StreamDiagnostics.safeAddonName(addon.name), false, 0L, "The connection check could not be completed")
                    }
                }
            } finally {
                executor.shutdownNow()
            }

            settingsMainHandler.post {
                progressDialog.dismiss()
                val usable = results.count { it.success }
                toast(ctx, "Addon check complete: $usable of ${results.size} returned usable manifests.")
                if (hidden) {
                    if (SettingsDialogHost.isCurrent("menu:Addons")) onComplete?.invoke() ?: addonsMenu(ctx, returnFilter)
                } else {
                    onComplete?.invoke()
                    showAddonHealthReport(ctx, results, returnFilter)
                }
            }
        }
    }

    private fun showAddonHealthReport(ctx: Context, results: List<AddonHealthResult>, returnFilter: String = "All") {
        val colors = palette(ctx)
        val working = results.count { it.success }
        val root = shell(
            ctx = ctx,
            title = "Addon health",
            description = "$working of ${results.size} addons returned usable manifests. Checks use an 8-second timeout and never display addon URLs or access tokens.",
            backAction = { addonsMenu(ctx, returnFilter) },
            eyebrow = "ADDENSION  /  SOURCES",
            headerBadge = "$working/${results.size} healthy",
        )
        val list = vertical(ctx)
        results.forEach { result ->
            val tone = if (result.success) StatusTone.Success else StatusTone.Danger
            val card = vertical(ctx, dp(ctx, 12)).apply {
                background = cardDrawable(
                    ctx,
                    if (result.success) colors.surface else colors.dangerContainer,
                    if (result.success) colors.cardStroke else withAlpha(colors.danger, 90),
                    14,
                )
                val headerRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(ctx, result.name, 14f, colors.primary, true),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 8) })
                    addView(statusBadge(ctx, colors, if (result.success) "OK · ${result.elapsedMs}ms" else "Failed", tone))
                }
                addView(headerRow)
                addView(text(ctx, result.detail, 12f, colors.secondary).apply {
                    setPadding(0, dp(ctx, 4), 0, 0)
                })
            }
            list.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) })
        }
        val scroll = ScrollView(ctx).apply {
            addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            cappedMenuHeight(ctx, 360, maxOf(96, results.size * 76)),
        ))
        val report = buildString {
            appendLine("Addension addon health: $working/${results.size} usable manifests")
            results.forEach {
                append(if (it.success) "OK" else "FAILED")
                append(" · ").append(it.name)
                if (it.elapsedMs > 0) append(" · ").append(it.elapsedMs).append(" ms")
                append(" · ").append(it.detail).append('\n')
            }
        }
        addFooter(ctx, root, "Back", {
            addonsMenu(ctx, returnFilter)
        }, "Copy report", {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Addension addon health", report))
            toast(ctx, "Connection report copied")
        })
        SettingsDialogHost.show(ctx, "addon-health", root) { addonsMenu(ctx, returnFilter) }
    }

    private fun addAddon(ctx: Context) {
        prompt(
            ctx, "Add addon",
            "Paste the addon's manifest link (https://…/manifest.json or stremio://…). " +
                "Links often contain your personal keys, so keep them private.",
            "", false,
            onCancel = { addonsMenu(ctx) },
            showPasteButton = true,
            validate = { raw ->
                if (Urls.isValidAddonUrl(raw)) null else "Enter a valid HTTP, HTTPS, or Stremio addon link."
            },
        ) { raw ->
            val url = Urls.normalizeAddonUrl(raw)
            if (url.isEmpty()) {
                toast(ctx, "Enter a valid addon manifest link.")
                addonsMenu(ctx)
                return@prompt
            }
            val existing = Config.snapshot().addons.firstOrNull { it.url == url }
            if (existing != null) {
                choose(ctx, "Addon already added", listOf("Open ${existing.name}", "Cancel"), 0,
                    onCancel = { addonsMenu(ctx) }) { action ->
                    if (action == 0) addonMenu(ctx, existing) else addonsMenu(ctx)
                }
                return@prompt
            }

            var hidden = false
            val startedAt = System.nanoTime()
            val progressDialog = progress(
                ctx,
                "Checking addon",
                "Fetching and validating its manifest. You will review the result before it is saved.",
            ) { hidden = true }

            thread(start = true, name = "multistremio-add-addon") {
                val manifestText = SimpleHttp.get(Urls.manifest(url))
                val manifest = Json.parse<Manifest>(manifestText)
                settingsMainHandler.post {
                    progressDialog.dismiss()
                    if (manifestText == null || manifest == null || !manifest.isUsableByMultiStremio()) {
                        toast(ctx, "Couldn't reach that address. Check the link and try again.")
                        if (!hidden) addonsMenu(ctx)
                        return@post
                    }

                    val addon = AddonConfig(
                        id = Config.idFor(url),
                        url = url,
                        name = manifest.name?.takeIf { it.isNotBlank() } ?: host(url),
                        useCatalogs = manifest.hasResource("catalog") && manifest.catalogs.orEmpty().isNotEmpty(),
                        useOther = manifest.hasResource("catalog") && manifest.catalogs.orEmpty().any { it.isSearchable() },
                        useMeta = manifest.hasResource("meta"),
                        useStreams = manifest.hasResource("stream"),
                        useSubtitles = manifest.hasResource("subtitles"),
                        manifest = manifestText,
                        manifestFetchedAt = System.currentTimeMillis(),
                    )
                    if (hidden) {
                        toast(ctx, "Manifest checked. Reopen Add addon to review and save it.")
                        return@post
                    }
                    reviewAddon(ctx, addon, manifest, ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(0))
                }
            }
        }
    }

    private fun reviewAddon(ctx: Context, addon: AddonConfig, manifest: Manifest, elapsedMs: Long) {
        val colors = palette(ctx)
        val root = shell(
            ctx = ctx,
            title = "Review addon",
            description = "Check the manifest details and capabilities before adding this source.",
            backAction = { addonsMenu(ctx) },
            eyebrow = "ADDENSION  /  ADD SOURCE",
            headerBadge = "${elapsedMs}ms",
        )
        val body = vertical(ctx)
        val metaCard = settingsCard(ctx, colors)
        listOf(
            "Name" to addon.name,
            "Version" to (manifest.version?.takeIf { it.isNotBlank() } ?: "Not provided"),
            "Response" to "${elapsedMs} ms",
            "Catalogs" to manifest.catalogs.orEmpty().size.toString(),
        ).forEach { (label, value) ->
            addCardRow(ctx, colors, metaCard, LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
                addView(text(ctx, label, 13f, colors.secondary, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(text(ctx, value, 13f, colors.primary, true))
            })
        }
        body.addView(metaCard)
        body.addView(sectionLabel(ctx, colors, "Use this addon for"))
        val capCard = settingsCard(ctx, colors)
        listOf(
            Triple("Catalogs and search", "Show catalog rows on the homepage and use them in search", "useCatalogs"),
            Triple("Separate search rows", "Give searchable catalogs their own search section", "useOther"),
            Triple("Metadata", "Use this addon for title details and episode lists", "useMeta"),
            Triple("Streams", "Use this addon to find playable links", "useStreams"),
            Triple("Subtitles", "Use this addon to find subtitles", "useSubtitles"),
        ).forEach { (title, summary, capability) ->
            val checked = when (capability) {
                "useCatalogs" -> addon.useCatalogs
                "useOther" -> addon.useOther
                "useMeta" -> addon.useMeta
                "useStreams" -> addon.useStreams
                else -> addon.useSubtitles
            }
            addCardRow(ctx, colors, capCard, switchRow(ctx, colors, title, summary, checked) { enabled ->
                when (capability) {
                    "useCatalogs" -> addon.useCatalogs = enabled
                    "useOther" -> addon.useOther = enabled
                    "useMeta" -> addon.useMeta = enabled
                    "useStreams" -> addon.useStreams = enabled
                    else -> addon.useSubtitles = enabled
                }
            })
        }
        body.addView(capCard)
        body.addView(sectionLabel(ctx, colors, "Stream filtering"))
        val filterCard = settingsCard(ctx, colors)
        addCardRow(ctx, colors, filterCard, switchRow(
            ctx,
            colors,
            "Use universal filter",
            "Apply the global Quality & Languages rules to this addon (on by default)",
            addon.useUniversalFilter,
        ) { enabled ->
            addon.useUniversalFilter = enabled
        })
        body.addView(filterCard)
        val screenH = ctx.resources.displayMetrics.heightPixels
        val maxHeight = minOf(
            (screenH * PAGE_MAX_HEIGHT_FRACTION).toInt(),
            (screenH - dp(ctx, 200)).coerceAtLeast(dp(ctx, 120)),
        )
        root.addView(MaxHeightScrollView(ctx, maxHeight).apply {
            tag = "settings.scroll"
            addView(body, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        addFooter(ctx, root, "Add addon", {
            var added = false
            Config.update {
                if (addons.none { it.url == addon.url }) {
                    addons.add(addon)
                    added = true
                }
            }
            if (added) {
                HomeRefreshNotice.mark()
                toast(ctx, "Added ${addon.name}.")
                addonsMenu(ctx)
            } else {
                val existing = Config.snapshot().addons.firstOrNull { it.url == addon.url }
                if (existing != null) {
                    choose(ctx, "Addon already added", listOf("Open ${existing.name}", "Close"), 0,
                        onCancel = { addonsMenu(ctx) }) { action ->
                        if (action == 0) addonMenu(ctx, existing) else addonsMenu(ctx)
                    }
                } else addonsMenu(ctx)
            }
        }, "Cancel", { addonsMenu(ctx) })
        SettingsDialogHost.show(ctx, "addon-review", root) { addonsMenu(ctx) }
    }

    private fun addonMenu(ctx: Context, addon: AddonConfig, onBack: () -> Unit = { addonsMenu(ctx) }) {
        // Refresh from persisted settings each time this detail screen is reopened.
        val a = Config.snapshot().addons.firstOrNull { it.id == addon.id } ?: addon
        val again = { addonMenu(ctx, Config.snapshot().addons.firstOrNull { it.id == a.id } ?: a, onBack) }
        val healthStatus = addonHealthLabel(a)
        val items = listOf(
            SettingItem(
                "Addon enabled",
                "Keep this addon saved; change only whether it is used",
                SettingItemType.Switch,
                onToggle = { enabled ->
                    a.enabled = enabled
                    saveSettings(ctx) { this.setAddonEnabled(a.id, enabled) }
                    HomeRefreshNotice.mark()
                    val latest = Config.snapshot().addons.firstOrNull { it.id == a.id } ?: a
                    updateShellHeaderBadge(SettingsDialogHost.currentScreenRoot(), addonHealthLabel(latest))
                },
                checked = a.enabled,
                section = "Status & capabilities",
                icon = "addons",
                searchKeywords = listOf("enable", "disable", "active", "addon"),
            ),
            SettingItem(
                "Catalogs and search", "Use this addon for homepage catalogs and search", SettingItemType.Switch,
                onToggle = { enabled ->
                    updateCapability(ctx, a) { useCatalogs = enabled }
                    a.useCatalogs = enabled
                    // Rebuild this screen in place so its conditional catalog control follows the
                    // capability switch while keeping the dialog, scroll position and focus.
                    again()
                },
                checked = a.useCatalogs, section = "Status & capabilities", searchKeywords = listOf("catalogs", "search", "homepage"),
            ),
            SettingItem(
                "Separate search rows", "Include this addon's catalogs in its own search section", SettingItemType.Switch,
                onToggle = { enabled ->
                    a.useOther = enabled
                    updateCapability(ctx, a) { useOther = enabled }
                },
                checked = a.useOther, section = "Status & capabilities", searchKeywords = listOf("other", "separate", "search rows"),
            ),
            SettingItem(
                "Metadata", "Use this addon for titles, details and episode lists", SettingItemType.Switch,
                onToggle = { enabled ->
                    a.useMeta = enabled
                    updateCapability(ctx, a) { useMeta = enabled }
                },
                checked = a.useMeta, section = "Status & capabilities", searchKeywords = listOf("metadata", "details", "episodes"),
            ),
            SettingItem(
                "Streams", "Use this addon to find playable links", SettingItemType.Switch,
                onToggle = { enabled ->
                    a.useStreams = enabled
                    updateCapability(ctx, a) { useStreams = enabled }
                },
                checked = a.useStreams, section = "Status & capabilities", searchKeywords = listOf("streams", "links", "playback"),
            ),
            SettingItem(
                "Subtitles", "Use this addon to find subtitles", SettingItemType.Switch,
                onToggle = { enabled ->
                    a.useSubtitles = enabled
                    updateCapability(ctx, a) { useSubtitles = enabled }
                },
                checked = a.useSubtitles, section = "Status & capabilities", searchKeywords = listOf("subtitles", "captions"),
            ),
            SettingItem(
                "Request timeout",
                "Current: ${a.timeoutSec?.let { "$it seconds" } ?: "Global (${Config.snapshot().timeoutSec}s)"}",
                SettingItemType.InlineChoice,
                valueLabel = a.timeoutSec?.let { "$it seconds" } ?: "Global (${Config.snapshot().timeoutSec}s)",
                choiceLabels = listOf("Global", "10s", "30s", "60s"),
                selectedChoice = listOf<Int?>(null, 10, 30, 60).indexOf(a.timeoutSec),
                onChoice = { index ->
                    val values = listOf<Int?>(null, 10, 30, 60)
                    saveSettings(ctx) { addons.firstOrNull { it.id == a.id }?.timeoutSec = values[index] }
                    again()
                },
                section = "Limits & filtering",
                searchKeywords = listOf("timeout", "slow", "request", "seconds", "global"),
            ),
            SettingItem(
                "Maximum links from this addon",
                run {
                    val cfg = Config.snapshot()
                    val otherCaps = buildList {
                        if (a.useUniversalFilter && cfg.filter.maxPerAddon > 0) {
                            add("universal cap: ${cfg.filter.maxPerAddon}")
                        }
                        if (a.useAddonFilter && a.addonFilter.maxPerAddon > 0) {
                            add("custom filter cap: ${a.addonFilter.maxPerAddon}")
                        }
                    }
                    if (otherCaps.isNotEmpty()) {
                        "0 means off · Smallest active limit wins (${otherCaps.joinToString(", ")})"
                    } else {
                        "0 means no per-addon limit"
                    }
                },
                SettingItemType.Value,
                valueLabel = limit(a.maxLinks, ""),
                onClick = {
                    boundedNumber(
                        ctx, "Maximum links from ${a.name}", a.maxLinks, 0, 50_000,
                        "Enter a whole number from 0 to 50,000. 0 means no per-addon limit.",
                        onCancel = again,
                    ) { value ->
                        saveSettings(ctx) { addons.firstOrNull { it.id == a.id }?.maxLinks = value }
                        again()
                    }
                },
                section = "Limits & filtering",
                icon = "bolt",
                searchKeywords = listOf("maximum", "links", "limit", "results", "per-addon"),
            ),
            SettingItem(
                "Use universal filter",
                if (a.useUniversalFilter) {
                    "ON — using global Quality & Languages rules. Turn off to show addon-specific filters."
                } else {
                    "OFF — configure addon-specific Quality & Languages rules below."
                },
                SettingItemType.Switch,
                onToggle = { enabled ->
                    saveSettings(ctx) {
                        addons.firstOrNull { it.id == a.id }?.let { target ->
                            target.useUniversalFilter = enabled
                            if (enabled) target.useAddonFilter = false
                        }
                    }
                    again()
                },
                checked = a.useUniversalFilter,
                section = "Limits & filtering",
                icon = "filter",
                searchKeywords = listOf("filter", "universal", "global", "streams"),
            ),
            SettingItem(
                "Addon filters",
                "Customize Quality & Languages rules specifically for ${a.name}",
                SettingItemType.Value,
                valueLabel = FiltersSettingsScreen.addonFilterStatusLabel(a),
                onClick = { FiltersSettingsScreen.showAddon(ctx, a, back = { again() }) },
                section = "Limits & filtering",
                icon = "filter",
                searchKeywords = listOf("filter", "addon filter", "custom", "resolution", "keywords", "streams"),
            ),
            run {
                val filterSnapshot = Config.snapshot()
                val addonRows = HomeRows.resolve(filterSnapshot).filter { it.addon?.id == a.id }
                val customCount = addonRows.count {
                    FiltersSettingsScreen.catalogFilterStatusLabel(filterSnapshot.catalogFilters[it.key]) != "Universal"
                }
                val summaryLabel = when {
                    addonRows.isEmpty() -> "No catalogs"
                    customCount == 0 -> "All universal"
                    else -> "$customCount custom"
                }
                SettingItem(
                    title = "Catalog filters",
                    summary = "Set universal or catalog-specific Quality & Languages rules for each catalog in this addon",
                    type = SettingItemType.Value,
                    valueLabel = summaryLabel,
                    badgeTone = if (customCount > 0) StatusTone.Accent else StatusTone.Neutral,
                    onClick = { catalogFiltersMenu(ctx, a, onBack) },
                    section = "Limits & filtering",
                    icon = "filter",
                    searchKeywords = listOf("catalog filter", "quality", "languages", "sorting", "universal", "per catalog"),
                )
            },
            SettingItem(
                "Home catalogs to show",
                "Select the catalog rows this addon contributes to the home page.",
                SettingItemType.Value,
                valueLabel = "${HomeRows.resolve(Config.snapshot()).count { it.addon?.id == a.id && it.visibleOnHome }} visible",
                onClick = { catalogPicker(ctx, a, onBack) },
                section = "Order & catalogs",
                icon = "rows",
                searchKeywords = listOf("home", "catalog", "homepage", "rows", "visibility"),
            ),
            SettingItem(
                "Move up (higher source priority)",
                "Give this addon higher priority for matching results",
                SettingItemType.Navigate,
                onClick = {
                    if (move(a.id, -1)) toast(ctx, "Addon priority increased.")
                    else toast(ctx, "This addon is already at the top of the priority list.")
                    onBack()
                },
                section = "Order & catalogs",
                icon = "arrow-up",
                searchKeywords = listOf("priority", "move up", "ranking"),
            ),
            SettingItem(
                "Move down (lower source priority)",
                "Give this addon lower priority for matching results",
                SettingItemType.Navigate,
                onClick = {
                    if (move(a.id, +1)) toast(ctx, "Addon priority decreased.")
                    else toast(ctx, "This addon is already at the bottom of the priority list.")
                    onBack()
                },
                section = "Order & catalogs",
                icon = "arrow-down",
                searchKeywords = listOf("priority", "move down", "ranking"),
            ),
            SettingItem(
                "Manifest URL", "Hidden by default because it may contain private keys", SettingItemType.Value,
                valueLabel = "••••${host(a.url)}",
                badgeTone = StatusTone.Neutral,
                onClick = {
                    choose(ctx, "Manifest URL", listOf("Show URL", "Copy URL"), 0, onCancel = again) { action ->
                        if (action == 0) {
                            confirm(ctx, "Private manifest URL", a.url, onCancel = again) { again() }
                        } else {
                            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Addon manifest URL", a.url))
                            toast(ctx, "Manifest URL copied. Keep it private.")
                            again()
                        }
                    }
                },
                section = "Details & testing",
                icon = "link",
                searchKeywords = listOf("manifest", "URL", "copy", "private key", "endpoint"),
            ),
            SettingItem(
                "Rename addon",
                "Set the display name for this addon",
                SettingItemType.Value,
                valueLabel = a.name,
                onClick = {
                    prompt(ctx, "Rename addon", null, a.name, false, onCancel = again) { newName ->
                        if (newName.isNotEmpty()) {
                            Config.update {
                                val saved = addons.firstOrNull { it.id == a.id }
                                if (saved != null) saved.name = newName
                            }
                            HomeRefreshNotice.mark()
                            again()
                        } else again()
                    }
                },
                section = "Details & testing",
                icon = "edit",
                searchKeywords = listOf("rename", "display name"),
            ),
            SettingItem(
                "Refresh & test manifest",
                "Download the manifest again and update cached capabilities",
                SettingItemType.Navigate,
                onClick = {
                    var hidden = false
                    val progressDialog = progress(
                        ctx,
                        "Refreshing addon",
                        "Downloading and validating the manifest. Hide this dialog to leave settings; the refresh will continue.",
                    ) { hidden = true }
                    thread(start = true, name = "multistremio-refresh-addon") {
                        val ok = Config.refreshManifest(a)
                        val refreshedAddon = Config.snapshot().addons.firstOrNull { it.id == a.id && it.url == a.url } ?: a
                        if (ok) {
                            AddonCircuitBreaker.clearAddon(refreshedAddon)
                            StremioResponseCache.clearAddon(refreshedAddon)
                        }
                        val manifest = Config.manifestOf(refreshedAddon)
                        val resources = manifest?.resources.orEmpty().mapNotNull {
                            if (it is String) it else (it as? Map<*, *>)?.get("name") as? String
                        }.distinct()

                        settingsMainHandler.post {
                            progressDialog.dismiss()
                            toast(
                                ctx,
                                if (ok) "OK: ${manifest?.name ?: a.name} v${manifest?.version ?: "?"}, ${manifest?.catalogs.orEmpty().size} catalogs, " +
                                    "provides ${resources.joinToString(", ").ifEmpty { "nothing" }}"
                                else "Could not download the manifest",
                            )
                            if (!hidden) {
                                val current = Config.snapshot().addons.firstOrNull { it.id == a.id && it.url == a.url }
                                if (current != null) addonMenu(ctx, current, onBack) else onBack()
                            }
                        }
                    }
                },
                section = "Details & testing",
                icon = "refresh",
                searchKeywords = listOf("refresh", "manifest", "test", "connection", "capabilities"),
            ),
            SettingItem(
                "Test with an item ID",
                "Run a stream lookup against this addon only (IMDb, Kitsu, TMDB, etc.)",
                SettingItemType.Navigate,
                onClick = { testAddonWithTitle(ctx, a, again) },
                section = "Details & testing",
                icon = "play",
                searchKeywords = listOf("test", "title", "IMDb", "kitsu", "tmdb", "lookup", "streams"),
            ),
            SettingItem(
                "Remove addon",
                "Delete this addon and its saved homepage rows from Addension",
                SettingItemType.Navigate,
                danger = true,
                section = "Danger",
                icon = "trash",
                onClick = {
                    confirm(
                        ctx,
                        "Remove ${a.name}?",
                        "This only removes it from Addension. Its catalog rows and saved row-order entries will also be removed.",
                        onCancel = again,
                    ) {
                        val beforeRemoval = Config.snapshot()
                        if (AutomaticBackupStore(ctx).create("Before removing ${a.name}", beforeRemoval) == null) {
                            toast(ctx, "Addon removal cancelled because an automatic backup could not be saved.")
                            again()
                            return@confirm
                        }
                        Config.update { removeAddon(a.id) }
                        HomeRefreshNotice.mark()
                        onBack()
                        showUndoSnackbar(ctx, "${a.name} removed") {
                            Config.replace(beforeRemoval)
                            HomeRefreshNotice.mark()
                            toast(ctx, "${a.name} restored.")
                            onBack()
                        }
                    }
                },
                searchKeywords = listOf("remove", "delete", "source", "addon"),
            ),
        ).filterNot {
            ((it.title == "Home catalogs to show" || it.title == "Catalog filters") && !a.useCatalogs) ||
                (it.title == "Addon filters" && a.useUniversalFilter)
        }
        settingMenu(
            ctx,
            a.name,
            items,
            onBack,
            "Addon priority affects stream tie-breaking and metadata fallback. Homepage rows are arranged separately.",
            screenKey = "addon:${a.id}",
            showRefreshNotice = true,
            eyebrow = "ADDENSION  /  ADDON",
            headerBadge = healthStatus,
        )
    }

    private fun move(addonId: String, delta: Int): Boolean {
        var moved = false
        Config.update {
            val i = addons.indexOfFirst { it.id == addonId }
            val j = i + delta
            if (i >= 0 && j in addons.indices) {
                addons[i] = addons[j].also { addons[j] = addons[i] }
                moved = true
            }
        }
        return moved
    }

    private fun updateCapability(ctx: Context, addon: AddonConfig, update: AddonConfig.() -> Unit) {
        saveSettings(ctx) { addons.firstOrNull { it.id == addon.id }?.update() }
        HomeRefreshNotice.mark()
    }

    private fun testAddonWithTitle(ctx: Context, addon: AddonConfig, onBack: () -> Unit) {
        val itemIdPattern = Regex("""^(?:(movie|series|anime|tv|channel)/)?([A-Za-z0-9][A-Za-z0-9._:/-]{1,127})$""")
        prompt(
            ctx,
            "Test ${addon.name} with an item ID",
            "Enter an IMDb ID (tt1234567, tt1234567:1:1) or addon item ID (kitsu:123:1, series/tmdb:456:1:1). This sends one live request to this addon only.",
            "",
            false,
            onCancel = onBack,
            validate = { raw ->
                val trimmed = raw.trim()
                val match = itemIdPattern.matchEntire(trimmed)
                if (match != null && !trimmed.contains("://") && trimmed.none { it.isWhitespace() }) null
                else "Enter a valid ID like tt1234567, tt1234567:1:1, or kitsu:123:1."
            },
        ) { rawInput ->
            val trimmed = rawInput.trim()
            val match = itemIdPattern.matchEntire(trimmed) ?: return@prompt
            val explicitType = match.groupValues[1].takeIf { it.isNotEmpty() }
            val id = match.groupValues[2]
            val settings = Config.snapshot()
            val current = settings.addons.firstOrNull { it.id == addon.id && it.enabled && it.useStreams }
            val manifest = current?.let { Config.manifestOf(it) }
            val candidates = if (explicitType != null) {
                listOf(explicitType)
            } else if (':' in id) {
                listOf("series", "anime", "movie", "tv", "channel")
            } else {
                listOf("movie", "series", "anime", "tv", "channel")
            }
            val mediaType = candidates.firstOrNull { manifest?.supports("stream", it, id) == true }
            if (current == null || mediaType == null) {
                toast(ctx, "This addon is disabled or does not support streams for that ID.")
                onBack()
                return@prompt
            }
            var hidden = false
            val dialog = progress(ctx, "Testing addon", "Requesting $mediaType streams for $id.") { hidden = true }
            thread(start = true, name = "multistremio-addon-title-test") {
                val result = runCatching {
                    runBlocking {
                        StremioClient.streams(
                            current,
                            mediaType,
                            id,
                            timeoutSec = current.timeoutSec ?: settings.timeoutSec,
                            retryOnce = settings.retryFailedAddonOnce,
                            bypassCache = true,
                        )
                    }
                }
                settingsMainHandler.post {
                    dialog.dismiss()
                    val summary = result.fold(
                        onSuccess = { streams ->
                            val playable = streams.count { !it.url.isNullOrBlank() || !it.infoHash.isNullOrBlank() }
                            "Received ${streams.size} stream response(s), including $playable playable candidate(s)."
                        },
                        onFailure = { "The stream request failed: ${it.javaClass.simpleName}." },
                    )
                    if (hidden) toast(ctx, summary) else confirm(ctx, "${addon.name} test", summary, onCancel = onBack) { onBack() }
                }
            }
        }
    }

    private fun catalogPicker(ctx: Context, a: AddonConfig, onAddonBack: () -> Unit = { addonsMenu(ctx) }) {
        val manifest = Config.manifestOf(a)
        val cats = HomeRows.catalogCandidates(manifest)
        if (cats.isEmpty()) { toast(ctx, "This addon has no browsable catalogs"); addonMenu(ctx, a, onAddonBack); return }
        val keys = cats.map { "${it.type}/${it.id}" }
        multi(
            ctx, "Catalogs on the home page",
            cats.map { "${it.name ?: it.id} (${it.type})" },
            keys.map { it !in a.hiddenCatalogs },
            onCancel = { addonMenu(ctx, a, onAddonBack) },
        ) { v ->
            Config.update {
                val saved = addons.firstOrNull { it.id == a.id }
                if (saved != null) {
                    saved.hiddenCatalogs = keys.filterIndexed { i, _ -> !v[i] }.toMutableList()
                }
            }
            HomeRefreshNotice.mark()
            toast(ctx, "Homepage row visibility saved.")
            addonMenu(ctx, a, onAddonBack)
        }
    }

    private fun catalogFiltersMenu(
        ctx: Context,
        addon: AddonConfig,
        onAddonBack: () -> Unit = { addonsMenu(ctx) },
    ) {
        val snapshot = Config.snapshot()
        val currentAddon = snapshot.addons.firstOrNull { it.id == addon.id } ?: addon
        val rows = HomeRows.resolve(snapshot).filter { it.addon?.id == currentAddon.id }
        if (rows.isEmpty()) {
            toast(ctx, "No catalogs found for ${currentAddon.name}.")
            addonMenu(ctx, currentAddon, onAddonBack)
            return
        }
        val visibleRows = rows.filter { it.visibleOnHome }
        val hiddenRows = rows.filterNot { it.visibleOnHome }
        fun toCatalogItem(row: HomeRowEntry, section: String, isHidden: Boolean): SettingItem {
            val title = snapshot.customCatalogNames[row.key]?.takeIf { it.isNotBlank() } ?: row.name
            val label = FiltersSettingsScreen.catalogFilterStatusLabel(snapshot.catalogFilters[row.key])
            val typeSuffix = row.type?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            val statusPrefix = if (isHidden) "Hidden (${row.status})" else row.status
            return SettingItem(
                title = title,
                summary = "$statusPrefix$typeSuffix · Tap to configure filter",
                type = SettingItemType.Value,
                valueLabel = label,
                badgeTone = when {
                    isHidden -> StatusTone.Neutral
                    label == "Universal" -> StatusTone.Neutral
                    else -> StatusTone.Accent
                },
                icon = "filter",
                section = section,
                onClick = {
                    FiltersSettingsScreen.showCatalog(
                        ctx = ctx,
                        catalogKey = row.key,
                        catalogTitle = title,
                        back = { catalogFiltersMenu(ctx, currentAddon, onAddonBack) },
                    )
                },
                searchKeywords = listOf("filter", "quality", "languages", "sorting", "universal", "catalog filter", title),
            )
        }
        val items = buildList {
            visibleRows.forEach { add(toCatalogItem(it, "Visible catalogs", isHidden = false)) }
            hiddenRows.forEach { add(toCatalogItem(it, "Hidden catalogs", isHidden = true)) }
        }
        val customCount = rows.count {
            FiltersSettingsScreen.catalogFilterStatusLabel(snapshot.catalogFilters[it.key]) != "Universal"
        }
        settingMenu(
            ctx,
            "${currentAddon.name} catalog filters",
            items,
            { addonMenu(ctx, currentAddon, onAddonBack) },
            "Visible catalogs are listed first. Tap any catalog to use the universal filter or its own catalog-specific rules.",
            screenKey = "addon:${currentAddon.id}:catalog-filters",
            eyebrow = "ADDENSION  /  ADDON",
            headerBadge = if (customCount == 0) "All universal" else "$customCount custom",
        )
    }
}
