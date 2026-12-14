package com.multistremio

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

internal object CatalogRowsSettingsScreen {
    fun show(ctx: Context) = catalogRowsMenu(ctx)

    // ---- global catalog row manager ---------------------------------------------------------

    private data class CatalogRow(
        val key: String,
        val sourceLabel: String,
        val name: String,
        val displayName: String,
        val status: String,
        val rowEnabled: Boolean,
        val addon: AddonConfig? = null,
        val type: String? = null,
        val id: String? = null,
        val external: ExternalRowConfig? = null,
    )

    /**
     * Combines Stremio catalogs and selected rows from installed CloudStream extensions.
     * Unavailable external rows remain visible here so users can remove stale references.
     */
    private fun catalogRows(installedRows: List<InstalledExternalHomeRow> = ExternalHomeRowsCache.cachedOrRefresh()): List<CatalogRow> =
        HomeRows.resolve(Config.settings, installedRows) { Config.manifestOf(it) }.map { row ->
            CatalogRow(
                key = row.key,
                sourceLabel = row.sourceLabel,
                name = row.name,
                displayName = HomeRows.homeTitle(row, Config.settings),
                status = row.status,
                rowEnabled = row.rowEnabled,
                addon = row.addon,
                type = row.type,
                id = row.catalogId,
                external = row.external,
            )
        }

    private fun catalogRowsMenu(ctx: Context) {
        val installedRows = ExternalHomeRowsCache.snapshotIfFresh()
        if (installedRows == null) {
            val loading = shell(
                ctx = ctx,
                title = "Homepage rows",
                description = "Checking homepage rows from installed extensions…",
                backAction = { MainMenuSettingsScreen.show(ctx) },
                eyebrow = "ADDENSION  /  SOURCES",
            )
            loading.addView(text(ctx, "Loading installed extension rows…", 13f, palette(ctx).secondary).apply {
                setPadding(0, dp(ctx, 10), 0, dp(ctx, 14))
            })
            SettingsDialogHost.show(ctx, "catalog-rows", loading) { MainMenuSettingsScreen.show(ctx) }
            ExternalHomeRowsCache.loadAsync { available ->
                if (SettingsDialogHost.isCurrent("catalog-rows")) catalogRowsMenu(ctx, available)
            }
            return
        }
        catalogRowsMenu(ctx, installedRows)
    }

    private fun catalogRowsMenu(ctx: Context, installedRows: List<InstalledExternalHomeRow>) {
        val rows = catalogRows(installedRows)
        val colors = palette(ctx)
        val visibleCount = rows.count { it.rowEnabled }
        val root = shell(
            ctx = ctx,
            title = "Homepage rows",
            description = "Every row shares one global order. Drag the grip or edit a slot number to move rows; Stremio addon priority follows each addon's first row.",
            backAction = { MainMenuSettingsScreen.show(ctx) },
            eyebrow = "ADDENSION  /  SOURCES",
            headerBadge = if (rows.isEmpty()) "0 rows" else "$visibleCount/${rows.size} visible",
        )
        HomeRefreshNotice.addTo(ctx, root)

        val orderInputsByKey = linkedMapOf<String, EditText>()
        val rowViewsByKey = linkedMapOf<String, View>()
        val dragHandlesByKey = linkedMapOf<String, View>()
        val rowsByKey = rows.associateBy { it.key }
        var orderedRowKeys = rows.map { it.key }.toMutableList()
        var commitFocusedPosition: (() -> Unit)? = null
        var activeQuery = ""
        var groupBySource = false
        val collapsedSources = rows.filter { it.external != null }.map { it.sourceLabel }.toMutableSet()
        lateinit var appendNextPage: () -> Unit
        var persistDragOrder: (() -> Unit)? = null
        val scroll = IncrementalScrollView(ctx, dp(ctx, 240)) { appendNextPage() }.apply {
            clipToPadding = false
            tag = "settings.scroll"
        }

        val content = vertical(ctx)
        content.addView(sectionLabel(ctx, colors, "Global order · all sources").apply {
            setPadding(dp(ctx, 4), dp(ctx, 6), 0, dp(ctx, 6))
        })

        val rowList = vertical(ctx)
        val rowViewsInOrder = mutableListOf<Pair<CatalogRow, View>>()
        if (rows.isEmpty()) {
            val emptyCard = settingsCard(ctx, colors).apply {
                setPadding(dp(ctx, 18), dp(ctx, 20), dp(ctx, 18), dp(ctx, 20))
                gravity = Gravity.CENTER_HORIZONTAL
                iconTile(ctx, colors, "rows", StatusTone.Accent, 44, 10)?.let { tile ->
                    addView(tile, LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)).apply { bottomMargin = dp(ctx, 10) })
                }
                addView(text(ctx, "No homepage rows available yet", 14.5f, colors.primary, true).apply {
                    gravity = Gravity.CENTER
                })
                addView(text(ctx, "Add a Stremio addon or tap + above to import a row from another installed extension.", 12f, colors.secondary).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(ctx, 4), 0, 0)
                })
            }
            rowList.addView(emptyCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }

        fun applySwitchTint(sw: Switch, isOn: Boolean) {
            sw.thumbTintList = ColorStateList.valueOf(if (isOn) colors.accent else colors.secondary)
            sw.trackTintList = ColorStateList.valueOf(withAlpha(if (isOn) colors.accent else colors.secondary, 90))
        }

        fun createRow(index: Int, row: CatalogRow): View {
            val handle = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                minimumWidth = dp(ctx, 34)
                minimumHeight = dp(ctx, 48)
                contentDescription = "Drag to change position of ${row.displayName}"
                isFocusable = true
                addView(ImageView(ctx).apply {
                    setImageDrawable(IconDrawable(SettingsIcons.GRIP, colors.secondary))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
            }
            dragHandlesByKey[row.key] = handle
            val positionInput = EditText(ctx).apply {
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_NUMBER
                imeOptions = EditorInfo.IME_ACTION_DONE
                textSize = 13f
                setTextColor(colors.primary)
                gravity = Gravity.CENTER
                setText((index + 1).toString())
                setSelectAllOnFocus(true)
                setPadding(dp(ctx, 4), 0, dp(ctx, 4), 0)
                background = cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 10)
                contentDescription = "Global position of ${row.displayName}"
                isFocusable = true
                isFocusableInTouchMode = true
            }
            orderInputsByKey[row.key] = positionInput

            val name = text(ctx, row.displayName, 13.5f, colors.primary, true).apply {
                maxLines = 2
            }
            val source = text(
                ctx,
                if (row.external != null) "${row.sourceLabel} · Extension row" else "From ${row.sourceLabel}",
                11f,
                colors.secondary,
            ).apply {
                setPadding(0, dp(ctx, 2), 0, 0)
            }
            val details = vertical(ctx).apply {
                setPadding(dp(ctx, 2), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
                isClickable = true
                isFocusable = true
                contentDescription = "${row.displayName}, from ${row.sourceLabel}, open row options"
                addView(name)
                addView(source)
                setOnClickListener { commitFocusedPosition?.invoke(); catalogRowMenu(ctx, row) }
            }

            val manageImported = if (row.external != null) {
                iconButton(
                    ctx = ctx,
                    colors = colors,
                    iconName = SettingsIcons.EDIT,
                    description = "Manage or remove imported row ${row.displayName}",
                    tint = colors.secondary,
                    fill = colors.surfaceElevated,
                    sizeDp = 36,
                ) {
                    commitFocusedPosition?.invoke()
                    catalogRowMenu(ctx, row)
                }
            } else null

            val visibility = Switch(ctx).apply {
                isChecked = row.rowEnabled
                isFocusable = true
                applySwitchTint(this, row.rowEnabled)
                contentDescription = if (row.rowEnabled) {
                    "Hide homepage row ${row.displayName}"
                } else {
                    "Show homepage row ${row.displayName}"
                }
                setOnCheckedChangeListener { _, checked ->
                    commitFocusedPosition?.invoke()
                    setRowVisibility(ctx, row, checked)
                    applySwitchTint(this, checked)
                    contentDescription = if (checked) {
                        "Hide homepage row ${row.displayName}"
                    } else {
                        "Show homepage row ${row.displayName}"
                    }
                }
            }

            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 6), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
                background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
                minimumHeight = dp(ctx, 62)
                tag = row.key
                addView(handle, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 48)))
                addView(positionInput, LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 38)).apply {
                    marginEnd = dp(ctx, 8)
                })
                addView(details, LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                ))
                manageImported?.let {
                    addView(it, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)).apply {
                        marginEnd = dp(ctx, 6)
                    })
                }
                addView(visibility, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ))
            }

            rowViewsByKey[row.key] = item
            return item
        }

        fun renderRows() {
            rowList.removeAllViews()
            dragHandlesByKey.values.forEach { handle ->
                handle.visibility = if (groupBySource || activeQuery.isNotBlank()) View.GONE else View.VISIBLE
            }
            if (!groupBySource) {
                orderedRowKeys.mapNotNull { rowViewsByKey[it] }.forEach { view ->
                    (view.parent as? ViewGroup)?.removeView(view)
                    rowList.addView(view, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(ctx, 6) })
                }
                return
            }
            orderedRowKeys.mapNotNull { key -> rowsByKey[key]?.let { row -> rowViewsByKey[key]?.let { row to it } } }
                .groupBy { it.first.sourceLabel }.forEach { (source, sourceRows) ->
                val header = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(ctx, 46)
                    setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6))
                    background = cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 12)
                    val collapsed = source in collapsedSources
                    val sourceCount = rows.count { it.sourceLabel == source }
                    addView(text(ctx, "${if (collapsed) "▸" else "▾"}  $source", 13f, colors.primary, true).apply {
                        isFocusable = true
                        contentDescription = "$source group, ${if (collapsed) "collapsed" else "expanded"}"
                        setOnClickListener {
                            if (collapsed && rows.any { it.sourceLabel == source && it.key !in rowViewsByKey }) {
                                while (rowViewsByKey.size < rows.size) appendNextPage()
                            }
                            if (!collapsedSources.add(source)) collapsedSources.remove(source)
                            renderRows()
                        }
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(statusBadge(ctx, colors, "$sourceCount", StatusTone.Neutral),
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(ctx, 6)
                        })
                    addView(text(ctx, "Hide", 11f, colors.secondary, true).apply {
                        gravity = Gravity.CENTER
                        isFocusable = true
                        isClickable = true
                        contentDescription = "Hide all rows from $source"
                        setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5))
                        background = cardDrawable(ctx, colors.surface, colors.cardStroke, 8)
                        setOnClickListener { setSourceRowsVisibility(ctx, rows.filter { it.sourceLabel == source }, false); catalogRowsMenu(ctx, installedRows) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(ctx, 4)
                    })
                    addView(text(ctx, "Show", 11f, colors.accent, true).apply {
                        gravity = Gravity.CENTER
                        isFocusable = true
                        isClickable = true
                        contentDescription = "Show all rows from $source"
                        setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5))
                        background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 70), 8)
                        setOnClickListener { setSourceRowsVisibility(ctx, rows.filter { it.sourceLabel == source }, true); catalogRowsMenu(ctx, installedRows) }
                    })
                }
                rowList.addView(header, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(ctx, 6) })
                if (source !in collapsedSources) sourceRows.forEach { (_, view) ->
                    (view.parent as? ViewGroup)?.removeView(view)
                    rowList.addView(view, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = dp(ctx, 6) })
                }
            }
        }
        val pageSize = 50
        appendNextPage = {
            val nextKeys = orderedRowKeys.filter { it !in rowViewsByKey }.take(pageSize)
            nextKeys.forEach { key ->
                val row = rowsByKey[key] ?: return@forEach
                val view = createRow(orderedRowKeys.indexOf(key), row)
                rowViewsInOrder += row to view
                view.visibility = if (activeQuery.isBlank() || row.displayName.contains(activeQuery, true) || row.sourceLabel.contains(activeQuery, true) || row.status.contains(activeQuery, true)) View.VISIBLE else View.GONE
                dragHandlesByKey[key]?.let { handle ->
                    installDragReordering(ctx, handle, view, rowList, scroll, colors,
                        onDrop = { persistDragOrder?.invoke() }, onMoved = {})
                }
            }
            renderRows()
        }
        appendNextPage()

        lateinit var viewModeSwitch: View
        val viewModeOptions = listOf("All rows", "By source")
        viewModeSwitch = segmentedControl(ctx, colors, viewModeOptions, 0) { index ->
            groupBySource = index == 1
            updateSegmentedControl(ctx, colors, viewModeSwitch, viewModeOptions, index)
            renderRows()
        }
        content.addView(viewModeSwitch, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })
        content.addView(rowList)

        content.addView(sectionLabel(ctx, colors, "More actions"))
        val moreCard = settingsCard(ctx, colors)
        addCardRow(ctx, colors, moreCard, valueRow(
            ctx, colors,
            "Reset row order",
            "Return to the default addon/source order. Visibility and custom row names are unchanged.",
            "Reset",
            tone = StatusTone.Warning,
        ) {
            commitFocusedPosition?.invoke()
            confirm(
                ctx,
                "Reset homepage row order?",
                "Rows will return to their default addon/source order. Visibility settings are unchanged.",
                onCancel = { catalogRowsMenu(ctx) },
            ) {
                saveSettings(ctx) { catalogOrder.clear() }
                HomeRefreshNotice.mark()
                catalogRowsMenu(ctx, installedRows)
            }
        })
        addCardRow(ctx, colors, moreCard, valueRow(
            ctx, colors,
            "Unhide all Stremio homepage rows",
            "Make every Stremio catalog row visible again.",
            "Restore",
        ) {
            commitFocusedPosition?.invoke()
            confirm(
                ctx,
                "Show every Stremio homepage row?",
                "This clears row-level hiding. Disabled addons and disabled catalog use remain inactive. Imported extension rows are unchanged.",
                onCancel = { catalogRowsMenu(ctx) },
            ) {
                saveSettings(ctx) { addons.forEach { it.hiddenCatalogs.clear() } }
                HomeRefreshNotice.mark()
                catalogRowsMenu(ctx, installedRows)
            }
        })
        content.addView(moreCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 6) })

        fun renumberPositionInputs() {
            orderedRowKeys.forEachIndexed { index, key ->
                val input = orderInputsByKey[key] ?: return@forEachIndexed
                val expected = (index + 1).toString()
                if (input.text.toString() != expected) input.setText(expected)
            }
        }

        fun persistVisibleOrder(visibleOrder: List<String>): Boolean {
            val snapshot = Config.snapshot()
            val positions = visibleOrder.withIndex().associate { it.value to it.index + 1 }
            val orderedKeys = CatalogOrderMath.reorderAll(
                snapshot.catalogOrder,
                rows.map { it.key },
                positions,
            ) ?: return false
            val orderedAddonIds = orderedKeys.mapNotNull { rowsByKey[it]?.addon?.id }.distinct()
            val reorderedAddonIds = HomepageGroupOrderMath.reorderAddonSlots(
                snapshot.addons.map { it.id },
                orderedAddonIds,
            ) ?: return false

            Config.update {
                catalogOrder = orderedKeys.toMutableList()
                val byId = addons.associateBy { it.id }
                val reorderedAddons = reorderedAddonIds.mapNotNull { byId[it] }
                if (reorderedAddons.size == addons.size) {
                    addons = reorderedAddons.toMutableList()
                }
            }
            HomeRefreshNotice.mark()
            return true
        }

        persistDragOrder = {
            val loadedOrder = (0 until rowList.childCount).mapNotNull { rowList.getChildAt(it).tag as? String }
            val loaded = loadedOrder.toSet()
            val completeOrder = loadedOrder + orderedRowKeys.filter { it !in loaded }
            if (persistVisibleOrder(completeOrder)) {
                orderedRowKeys = completeOrder.toMutableList()
                renumberPositionInputs()
                renderRows()
                toastSaved(ctx)
            } else {
                renderRows()
                toast(ctx, "Could not save the homepage row order.")
            }
        }

        fun applyRequestedPosition(key: String) {
            val input = orderInputsByKey[key] ?: return
            val rawPosition = input.text.toString().trim()
            if (rawPosition.isEmpty()) {
                renumberPositionInputs()
                return
            }
            val requestedPosition = rawPosition.toIntOrNull()
            if (requestedPosition == null || requestedPosition !in 1..orderedRowKeys.size) {
                renumberPositionInputs()
                toast(ctx, "Choose a position from 1 to ${orderedRowKeys.size}.")
                return
            }

            val newOrder = CatalogOrderMath.moveToPosition(
                orderedRowKeys,
                key,
                requestedPosition,
            )
            if (newOrder == null) {
                renumberPositionInputs()
                toast(ctx, "Could not change the row position.")
                return
            }
            if (newOrder == orderedRowKeys) {
                renumberPositionInputs()
                return
            }
            if (!persistVisibleOrder(newOrder)) {
                renumberPositionInputs()
                toast(ctx, "Could not save the homepage row order.")
                return
            }

            orderedRowKeys = newOrder.toMutableList()
            renderRows()
            renumberPositionInputs()
            toast(ctx, "Moved to position $requestedPosition. Other rows renumbered.")
        }

        commitFocusedPosition = {
            orderInputsByKey.entries.firstOrNull { it.value.hasFocus() }?.key?.let {
                applyRequestedPosition(it)
            }
        }

        orderInputsByKey.forEach { (key, input) ->
            input.setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) applyRequestedPosition(key)
            }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_NEXT
                ) {
                    applyRequestedPosition(key)
                    input.clearFocus()
                    val keyboard = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    keyboard?.hideSoftInputFromWindow(input.windowToken, 0)
                    true
                } else {
                    false
                }
            }
        }

        val initialSearch = SettingsDialogHost.consumeNextMenuSearch()
        val (searchBarContainer, _) = searchBarWithClear(ctx, "Search homepage rows", colors, initialSearch) { query ->
            activeQuery = query.trim()
            if (activeQuery.isNotBlank()) while (rowViewsByKey.size < rows.size) appendNextPage()
            if (activeQuery.isNotBlank()) {
                collapsedSources.clear()
                renderRows()
            } else {
                renderRows()
            }
            rows.forEach { row ->
                val matches = activeQuery.isBlank() ||
                    row.displayName.contains(activeQuery, true) ||
                    row.sourceLabel.contains(activeQuery, true) ||
                    row.status.contains(activeQuery, true)
                rowViewsByKey[row.key]?.visibility =
                    if (activeQuery.isBlank() || matches) View.VISIBLE else View.GONE
            }
        }
        val addExtensionButton = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumWidth = dp(ctx, 46)
            minimumHeight = dp(ctx, 46)
            setPadding(dp(ctx, 11), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            val normalBg = RippleDrawable(
                ColorStateList.valueOf(colors.ripple),
                cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 80), 14),
                null,
            )
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, 14).apply {
                    setStroke(dp(ctx, 2), colors.accent)
                })
                addState(intArrayOf(), normalBg)
            }
            isClickable = true
            isFocusable = true
            contentDescription = "Add rows from installed extensions"
            addView(ImageView(ctx).apply {
                setImageDrawable(IconDrawable(SettingsIcons.PLUS, colors.accent))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(ctx, 17), dp(ctx, 17)).apply { marginEnd = dp(ctx, 4) })
            addView(text(ctx, "Add", 12.5f, colors.accent, true).apply { maxLines = 1 })
            setOnClickListener { addExternalRowsMenu(ctx) }
        }
        val searchRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(searchBarContainer, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 6)
            })
            addView(addExtensionButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(searchRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })

        scroll.apply {
            addView(content, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            minOf(dp(ctx, 460), dp(ctx, maxOf(190, minOf(rows.size, pageSize) * 74 + 170))),
        ))
        if (initialSearch.isNotBlank()) while (rowViewsByKey.size < rows.size) appendNextPage()
        addFooter(ctx, root, "Done", {
            commitFocusedPosition?.invoke()
            MainMenuSettingsScreen.show(ctx)
        })
        SettingsDialogHost.show(ctx, "catalog-rows", root) { MainMenuSettingsScreen.show(ctx) }
    }

    private fun setRowVisibility(
        ctx: Context,
        row: CatalogRow,
        visible: Boolean,
    ) {
        saveSettings(ctx) {
            val external = row.external
            if (external != null) {
                externalRows.firstOrNull { it.key == external.key }?.let { it.enabled = visible }
            } else {
                val addon = row.addon
                val type = row.type
                val id = row.id
                if (addon != null && type != null && id != null) {
                    val key = "$type/$id"
                    if (visible) addon.hiddenCatalogs.remove(key)
                    else if (key !in addon.hiddenCatalogs) addon.hiddenCatalogs.add(key)
                }
            }
        }
        HomeRefreshNotice.mark()
    }

    private fun setSourceRowsVisibility(ctx: Context, rows: List<CatalogRow>, visible: Boolean) {
        val beforeChange = Config.snapshot()
        Config.update {
            rows.forEach { row ->
                if (row.external != null) {
                    externalRows.firstOrNull { it.key == row.external.key }?.enabled = visible
                } else {
                    val addon = addons.firstOrNull { it.id == row.addon?.id } ?: return@forEach
                    val key = "${row.type}/${row.id}"
                    if (visible) addon.hiddenCatalogs.remove(key)
                    else if (key !in addon.hiddenCatalogs) addon.hiddenCatalogs.add(key)
                }
            }
        }
        HomeRefreshNotice.mark()
        showUndoSnackbar(ctx, if (visible) "Rows shown" else "Rows hidden") {
            Config.replace(beforeChange)
            HomeRefreshNotice.mark()
            catalogRowsMenu(ctx)
        }
    }

    private fun addExternalRowsMenu(ctx: Context) {
        val installed = ExternalHomeRowsCache.snapshotIfFresh()
        if (installed == null) {
            val loading = shell(
                ctx = ctx,
                title = "Add rows from extensions",
                description = "Checking installed extensions…",
                backAction = { catalogRowsMenu(ctx) },
                eyebrow = "ADDENSION  /  SOURCES",
            )
            loading.addView(text(ctx, "Loading available homepage rows…", 13f, palette(ctx).secondary).apply {
                setPadding(0, dp(ctx, 10), 0, dp(ctx, 14))
            })
            SettingsDialogHost.show(ctx, "external-row-picker:loading", loading) { catalogRowsMenu(ctx) }
            ExternalHomeRowsCache.loadAsync { available ->
                if (SettingsDialogHost.isCurrent("external-row-picker:loading")) {
                    SettingsDialogHost.back()
                    addExternalRowsMenu(ctx, available)
                }
            }
            return
        }
        addExternalRowsMenu(ctx, installed)
    }

    private fun addExternalRowsMenu(ctx: Context, installed: List<InstalledExternalHomeRow>) {
        val selected = Config.settings.externalRows.map { it.key }.toSet()
        val candidates = installed.filter { it.config.key !in selected }
        if (candidates.isEmpty()) {
            val message = if (installed.isEmpty()) {
                "No other installed extensions with homepage rows were found."
            } else {
                "All available extension homepage rows have already been added."
            }
            settingMenu(
                ctx = ctx,
                title = "Add rows from extensions",
                items = listOf(SettingItem(
                    message,
                    "Return to Homepage rows to manage your existing rows",
                    SettingItemType.Navigate,
                    icon = "rows",
                    onClick = { catalogRowsMenu(ctx) },
                )),
                back = { catalogRowsMenu(ctx) },
                eyebrow = "ADDENSION  /  SOURCES",
            )
            return
        }

        val items = candidates.map { candidate ->
            SettingItem(
                title = "${candidate.config.providerName} · ${candidate.row.name}",
                summary = "Add this installed extension row to your Addension homepage",
                type = SettingItemType.Navigate,
                icon = "plus",
                onClick = {
                    val chosen = candidate.config
                    // Preserve the effective order, including rows that were not previously persisted.
                    val currentOrder = catalogRows(installed).map { it.key }
                    Config.update {
                        if (externalRows.none { it.key == chosen.key }) externalRows.add(chosen)
                        catalogOrder = CatalogOrderMath.append(currentOrder, chosen.key).toMutableList()
                    }
                    HomeRefreshNotice.mark()
                    toast(ctx, "Added ${chosen.rowName} to homepage rows.")
                    catalogRowsMenu(ctx)
                },
                searchKeywords = listOf(candidate.config.providerName, candidate.row.name, candidate.config.sourcePlugin),
            )
        }
        settingMenu(
            ctx = ctx,
            title = "Add extension row",
            items = items,
            back = { catalogRowsMenu(ctx) },
            description = "Select a row to add it. The original extension remains unchanged.",
            eyebrow = "ADDENSION  /  SOURCES",
            headerBadge = "${candidates.size} available",
        )
    }

    private fun catalogRowMenu(ctx: Context, row: CatalogRow) {
        val external = row.external
        val currentName = Config.settings.customCatalogNames[row.key]?.takeIf { it.isNotBlank() } ?: row.name
        val items = listOf(
            SettingItem(
                title = "Rename homepage row",
                summary = "Choose a title that will appear on the home page",
                type = SettingItemType.Value,
                valueLabel = currentName,
                icon = "edit",
                section = "Row details",
                onClick = {
                    val current = Config.settings.customCatalogNames[row.key] ?: row.name
                    prompt(ctx, "Rename homepage row", "Leave blank to restore the original title.", current, false,
                        onCancel = { catalogRowMenu(ctx, row) }) { newName ->
                        saveSettings(ctx) {
                            if (newName.isBlank()) customCatalogNames.remove(row.key)
                            else customCatalogNames[row.key] = newName
                        }
                        HomeRefreshNotice.mark()
                        catalogRowsMenu(ctx)
                    }
                },
                searchKeywords = listOf("rename", "custom title", "row name", "homepage"),
            ),
            SettingItem(
                title = if (external != null) "Remove row from Addension" else "Manage addon settings",
                summary = if (external != null) "Remove only the imported row; keep its source extension installed"
                else "Open this row's source addon settings",
                type = SettingItemType.Navigate,
                icon = if (external != null) "trash" else "addons",
                danger = external != null,
                section = if (external != null) "Danger" else "Source",
                onClick = {
                    if (external != null) {
                        confirm(
                            ctx,
                            "Remove extension row?",
                            "This only removes the row from Addension. The source extension remains installed.",
                            onCancel = { catalogRowsMenu(ctx) },
                        ) {
                            val beforeRemoval = Config.snapshot()
                            Config.update { removeExternalHomeRow(external.key) }
                            HomeRefreshNotice.mark()
                            catalogRowsMenu(ctx)
                            showUndoSnackbar(ctx, "Homepage row removed") {
                                Config.replace(beforeRemoval)
                                HomeRefreshNotice.mark()
                                catalogRowsMenu(ctx)
                            }
                        }
                    } else {
                        row.addon?.let { AddonsSettingsScreen.showAddon(ctx, it) } ?: catalogRowsMenu(ctx)
                    }
                },
                searchKeywords = listOf("remove", "addon", "extension", "source", "settings"),
            ),
        )
        settingMenu(
            ctx = ctx,
            title = row.displayName,
            items = items,
            back = { catalogRowsMenu(ctx) },
            description = "Source: ${row.sourceLabel}. Rename this row or adjust its source.",
            screenKey = "catalog-row:${row.key}",
            showRefreshNotice = true,
            eyebrow = "ADDENSION  /  HOMEPAGE ROW",
            headerBadge = if (row.rowEnabled) "Visible" else "Hidden",
        )
    }
}
