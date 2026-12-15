package com.multistremio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal object FormatterSettingsScreen {
    private val compactFields = mutableListOf("addon", "quality", "codec", "size", "cache")

    fun show(ctx: Context) = linkDesignPage(ctx)

    private fun linkDesignPage(ctx: Context) {
        val presetLabel = when (currentPreset(Config.snapshot())) {
            "SIMPLE" -> "Simple"
            "DETAILED" -> "Detailed"
            "COMPACT" -> "Compact"
            else -> "Custom"
        }
        settingsPage(
            ctx,
            key = "page:link-design",
            title = "Link design",
            description = "Choose how each stream appears in the link list. Preview uses an example release.",
            back = { MainMenuSettingsScreen.show(ctx) },
            eyebrow = "ADDENSION  /  STREAMS",
            headerBadge = presetLabel,
        ) { body, colors ->
            linkDesignBody(ctx, colors, Config.snapshot(), body)
        }
    }

    internal fun body(ctx: Context, colors: Palette, settings: Settings, body: LinearLayout) =
        linkDesignBody(ctx, colors, settings, body)

    private fun currentPreset(settings: Settings): String {
        val preset = settings.streamFormat.designPreset.uppercase()
        if (preset != "AUTO") return preset
        return when {
            settings.streamFormat.enabled -> "CUSTOM"
            settings.detailedLabels -> "DETAILED"
            else -> "SIMPLE"
        }
    }

    private fun selectPreset(ctx: Context, preset: String) {
        saveSettings(ctx) {
            when (preset) {
                "SIMPLE" -> {
                    detailedLabels = false
                    streamFormat.enabled = false
                    streamFormat.designPreset = "SIMPLE"
                }
                "DETAILED" -> {
                    detailedLabels = true
                    streamFormat.enabled = false
                    streamFormat.designPreset = "DETAILED"
                }
                "COMPACT" -> {
                    detailedLabels = true
                    streamFormat.enabled = true
                    streamFormat.fields = compactFields.toMutableList()
                    streamFormat.separator = " · "
                    streamFormat.showLabels = false
                    streamFormat.designPreset = "COMPACT"
                }
                else -> {
                    detailedLabels = true
                    streamFormat.enabled = true
                    if (streamFormat.fields.isEmpty()) {
                        streamFormat.fields = StreamFormatFields.defaultOrder.toMutableList()
                    }
                    streamFormat.designPreset = "CUSTOM"
                }
            }
        }
    }

    private fun linkDesignBody(ctx: Context, colors: Palette, settings: Settings, body: LinearLayout) {
        val selected = currentPreset(settings)
        val previewViews = mutableMapOf<String, TextView>()
        fun refreshCustomPreview() {
            val current = Config.snapshot().streamFormat
            val lastStream = StreamDiagnostics.latestPreview()
            previewViews["CUSTOM"]?.text = if (lastStream == null) {
                StreamLabels.previewDesign("CUSTOM", current)
            } else {
                StreamLabels.previewDesign("CUSTOM", current, lastStream)
            }
        }
        val choices = listOf(
            Triple("SIMPLE", "Simple", "Addon name and original release text"),
            Triple("DETAILED", "Detailed", "Quality, source, HDR, codec, audio and more"),
            Triple("COMPACT", "Compact", "A short summary: addon, quality, codec, size and cache"),
            Triple("CUSTOM", "Custom", "Choose fields, order, labels and separator"),
        )
        choices.forEach { (id, title, summary) ->
            val active = id == selected
            val lastStream = StreamDiagnostics.latestPreview()
            val preview = if (lastStream == null) {
                StreamLabels.previewDesign(id, settings.streamFormat)
            } else {
                StreamLabels.previewDesign(id, settings.streamFormat, lastStream)
            }
            val normalBg = RippleDrawable(
                ColorStateList.valueOf(colors.ripple),
                cardDrawable(
                    ctx,
                    if (active) colors.surfaceTinted else colors.surface,
                    if (active) colors.accent else colors.cardStroke,
                    15,
                ).apply {
                    if (active) setStroke(dp(ctx, 2), colors.accent)
                },
                null,
            )
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, 15).apply {
                        setStroke(dp(ctx, 2), colors.accent)
                    })
                    addState(intArrayOf(), normalBg)
                }
                isClickable = true
                isFocusable = true
                contentDescription = "$title link design" + if (active) ", selected" else ""
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(ctx, title, 14.5f, colors.primary, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (active) addView(statusBadge(ctx, colors, "Active", StatusTone.Success))
                })
                addView(text(ctx, summary, 11.5f, colors.secondary).apply {
                    setPadding(0, dp(ctx, 3), 0, dp(ctx, 8))
                })
                val previewBox = vertical(ctx).apply {
                    setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 9))
                    background = cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 11)
                    addView(text(ctx, "LIVE PREVIEW", 9.5f, colors.secondary, true).apply {
                        letterSpacing = 0.08f
                        setPadding(0, 0, 0, dp(ctx, 3))
                    })
                    val previewView = text(ctx, preview, 12f, colors.primary).apply { maxLines = 3 }
                    previewViews[id] = previewView
                    addView(previewView)
                }
                addView(previewBox)
                setOnClickListener {
                    if (id != selected) selectPreset(ctx, id)
                    linkDesignPage(ctx)
                }
            }
            body.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) })
        }

        if (selected == "CUSTOM") {
            body.addView(sectionLabel(ctx, colors, "Customize"))
            val card = settingsCard(ctx, colors)
            val format = settings.streamFormat
            val validFields = StreamFormatFields.all.map { it.id }.toSet()
            val selectedFields = format.fields.filter { it in validFields }.toSet()
            lateinit var informationRow: View
            informationRow = valueRow(
                ctx, colors, "Information to show", "Choose the details included in each link",
                "${selectedFields.size} fields",
            ) {
                val currentFields = Config.snapshot().streamFormat.fields.filter { it in validFields }.toSet()
                multi(
                    ctx, "Information to display",
                    StreamFormatFields.all.map { "${it.title} — ${it.description}" },
                    StreamFormatFields.all.map { it.id in currentFields },
                    description = "Select the details to include. Empty values are skipped automatically.",
                    onCancel = { linkDesignPage(ctx) },
                ) { chosen ->
                    val wanted = StreamFormatFields.all.filterIndexed { index, _ -> chosen.getOrElse(index) { false } }
                        .map { it.id }.toSet()
                    val existingOrder = Config.snapshot().streamFormat.fields.filter { it in wanted }
                    val newlySelected = StreamFormatFields.all.map { it.id }.filter { it in wanted && it !in existingOrder }
                    saveSettings(ctx) {
                        streamFormat.fields = (existingOrder + newlySelected).toMutableList()
                        streamFormat.designPreset = "CUSTOM"
                        streamFormat.enabled = true
                    }
                    updateValueRow(informationRow, "Information to show", "${wanted.size} fields")
                    refreshCustomPreview()
                    linkDesignPage(ctx)
                }
            }
            addCardRow(ctx, colors, card, informationRow)
            addCardRow(ctx, colors, card, valueRow(
                ctx, colors, "Field order", "Drag fields into the order they should appear", "Arrange",
            ) { streamFormatReorderDialog(ctx) })
            val separatorLabels = listOf("Dot ·", "Bar |", "Bullet •", "Dash —", "Slash /", "New line")
            val separators = listOf(" · ", " | ", " • ", " — ", " / ", "\n")
            val separatorIndex = separators.indexOf(format.separator).takeIf { it >= 0 } ?: 0
            lateinit var separatorGrid: View
            lateinit var separatorBlock: View
            separatorGrid = choiceChipGrid(ctx, colors, separatorLabels, setOf(separatorIndex), columns = 3) { index ->
                saveSettings(ctx) { streamFormat.separator = separators[index]; streamFormat.designPreset = "CUSTOM" }
                updateControlValue(separatorBlock, "Separator", separatorLabels[index])
                updateChoiceChipGrid(ctx, colors, separatorGrid, separatorLabels, setOf(index))
                refreshCustomPreview()
            }
            separatorBlock = controlBlock(
                ctx, colors, "Separator", separatorLabels[separatorIndex], "Text placed between each detail.",
                separatorGrid,
            )
            addCardRow(ctx, colors, card, separatorBlock)
            addCardRow(ctx, colors, card, switchRow(
                ctx, colors, "Show field names", "For example, Quality: 4K instead of 4K", format.showLabels,
            ) { enabled ->
                saveSettings(ctx) { streamFormat.showLabels = enabled; streamFormat.designPreset = "CUSTOM" }
                refreshCustomPreview()
            })
            addCardRow(ctx, colors, card, valueRow(
                ctx, colors, "Copy design", "Copy this layout as portable JSON", "Copy",
            ) { copyDesign(ctx) })
            addCardRow(ctx, colors, card, valueRow(
                ctx, colors, "Paste design", "Import a previously copied layout", "Paste",
            ) { pasteDesign(ctx) })
            addCardRow(ctx, colors, card, valueRow(
                ctx, colors, "Reset custom layout", "Restore the recommended custom field set", "Reset",
                tone = StatusTone.Danger,
            ) {
                confirm(
                    ctx, "Reset link design?",
                    "This restores the default field order and separator. The Simple, Detailed and Compact presets are unchanged.",
                    onCancel = { linkDesignPage(ctx) },
                ) {
                    saveSettings(ctx) {
                        streamFormat = StreamFormatSettings(
                            enabled = true,
                            designPreset = "CUSTOM",
                        )
                    }
                    linkDesignPage(ctx)
                }
            })
            body.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) })
        }
    }

    private fun copyDesign(ctx: Context) {
        val format = Config.snapshot().streamFormat.copy(designPreset = "CUSTOM", enabled = true)
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard == null) {
            toast(ctx, "Clipboard is unavailable.")
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("Addension link design", Json.toJson(format)))
        toast(ctx, "Link design copied.")
    }

    private fun pasteDesign(ctx: Context) {
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val payload = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
        if (payload.isNullOrBlank()) {
            toast(ctx, "Clipboard is empty.")
            return
        }
        val imported = runCatching { Json.parse<StreamFormatSettings>(payload) }.getOrNull()
        if (imported == null) {
            toast(ctx, "That text is not an Addension link design.")
            return
        }
        val safe = Settings(streamFormat = imported).sanitized().streamFormat.apply {
            enabled = true
            designPreset = "CUSTOM"
        }
        Config.update { streamFormat = safe }
        toast(ctx, "Link design imported.")
        linkDesignPage(ctx)
    }

    /** Drag selected information blocks into the exact order wanted in the link list. */
    private fun streamFormatReorderDialog(ctx: Context) {
        val format = Config.snapshot().streamFormat
        val orderedIds = format.fields.distinct()
            .filter { id -> StreamFormatFields.all.any { it.id == id } }
            .toMutableList()
        if (orderedIds.size < 2) {
            toast(ctx, "Choose at least two fields before reordering.")
            linkDesignPage(ctx)
            return
        }

        val titles = StreamFormatFields.all.associate { it.id to it.title }
        val colors = palette(ctx)
        val root = shell(
            ctx = ctx,
            title = "Arrange link details",
            description = "Drag the grip or use the arrows. The first field appears first. Tap Save when finished.",
            backAction = { linkDesignPage(ctx) },
            eyebrow = "ADDENSION  /  STREAMS",
            headerBadge = "${orderedIds.size} fields",
        )
        val scroll = ScrollView(ctx).apply { clipToPadding = false; tag = "settings.scroll" }
        val list = vertical(ctx)
        fun refreshNumbers() {
            for (position in 0 until list.childCount) {
                val item = list.getChildAt(position) as? LinearLayout ?: continue
                val id = item.tag as? String ?: continue
                val description = item.getChildAt(1) as? LinearLayout ?: continue
                val title = description.getChildAt(0) as? TextView ?: continue
                title.text = "${position + 1}. ${titles[id].orEmpty()}"
            }
        }
        scroll.addView(list, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        orderedIds.forEachIndexed { index, id ->
            val handle = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                minimumWidth = dp(ctx, 34)
                minimumHeight = dp(ctx, 48)
                contentDescription = "Drag to reorder ${titles[id].orEmpty()}"
                addView(ImageView(ctx).apply {
                    setImageDrawable(IconDrawable(SettingsIcons.GRIP, colors.secondary))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
            }
            val detail = StreamFormatFields.all.first { it.id == id }.description
            val description = vertical(ctx).apply {
                addView(text(ctx, "${index + 1}. ${titles[id].orEmpty()}", 13.5f, colors.primary, true))
                addView(text(ctx, detail, 11f, colors.secondary).apply { setPadding(0, dp(ctx, 2), 0, 0) })
            }
            lateinit var item: LinearLayout
            val up = iconButton(ctx, colors, SettingsIcons.ARROW_UP, "Move ${titles[id].orEmpty()} up", colors.secondary, colors.surfaceElevated, 36) {
                val current = list.indexOfChild(item)
                if (current > 0) {
                    list.removeView(item); list.addView(item, current - 1); refreshNumbers()
                }
            }
            val down = iconButton(ctx, colors, SettingsIcons.ARROW_DOWN, "Move ${titles[id].orEmpty()} down", colors.secondary, colors.surfaceElevated, 36) {
                val current = list.indexOfChild(item)
                if (current in 0 until list.childCount - 1) {
                    list.removeView(item); list.addView(item, current + 1); refreshNumbers()
                }
            }
            item = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 6), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
                background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
                tag = id
                addView(handle, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 48)))
                addView(description, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(ctx, 6)
                })
                addView(up, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)).apply { marginEnd = dp(ctx, 4) })
                addView(down, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)))
            }
            list.addView(item, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 6) })
            installDragReordering(ctx, handle, item, list, scroll, colors) { refreshNumbers() }
        }

        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            cappedMenuHeight(ctx, 460, maxOf(120, orderedIds.size * 62)),
        ))
        addFooter(ctx, root, "Save order", {
            val order = (0 until list.childCount).mapNotNull { list.getChildAt(it).tag as? String }
            if (order.size == orderedIds.size && order.toSet() == orderedIds.toSet()) {
                saveSettings(ctx) {
                    streamFormat.fields = order.toMutableList()
                    streamFormat.designPreset = "CUSTOM"
                    streamFormat.enabled = true
                }
                linkDesignPage(ctx)
            } else {
                toast(ctx, "Could not save the field order. Please try again.")
            }
        }, "Cancel", { linkDesignPage(ctx) })
        SettingsDialogHost.show(ctx, "link-design:reorder", root) { linkDesignPage(ctx) }
    }
}
