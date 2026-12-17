package com.multistremio

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.lagradost.cloudstream3.utils.SubtitleHelper
import java.util.Locale

internal data class StringListOption(val value: String, val label: String = value)

internal object SettingsChoiceLists {
    val languages: List<StringListOption> = Langs.supportedCodes().map { code ->
        val name = SubtitleHelper.fromTagToLanguageName(code)
            ?: Locale.forLanguageTag(code)
                .getDisplayLanguage(Locale.ENGLISH)
                .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
            ?: code.uppercase(Locale.ROOT)
        StringListOption(code, "$name ($code)")
    }
    val codecs = listOf("HEVC", "AV1", "AVC").map { StringListOption(it) }
    val audioFormats = listOf("Atmos", "TrueHD", "DTS-HD", "DD+", "AAC").map { StringListOption(it) }
}

internal fun stringListPicker(
    ctx: Context,
    title: String,
    description: String,
    options: List<StringListOption>,
    initial: List<String>,
    onCancel: (() -> Unit)? = null,
    orderSensitive: Boolean = false,
    onSave: (MutableList<String>) -> Unit,
) {
    val colors = palette(ctx)
    val selected = initial.distinct().toMutableList()
    var currentOptions = (options + selected.filter { value -> options.none { it.value.equals(value, true) } }
        .map { StringListOption(it) }).distinctBy { it.value.lowercase() }
    val backFn = { if (onCancel != null) onCancel() else SettingsDialogHost.back() }
    val root = shell(
        ctx = ctx,
        title = title,
        description = description,
        backAction = backFn,
        eyebrow = "ADDENSION  /  SELECTION",
    )
    val list = settingsCard(ctx, colors)
    val scroll = ScrollView(ctx).apply {
        tag = "settings.scroll"
        addView(list, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
    }

    lateinit var countBadge: TextView
    fun refreshCount() {
        countBadge.text = if (selected.isEmpty()) "None selected" else "${selected.size} selected"
    }

    fun render(query: String = "") {
        list.removeAllViews()
        val matching = currentOptions.filter { it.label.contains(query, true) || it.value.contains(query, true) }
        if (matching.isEmpty()) {
            list.addView(text(ctx, "No matching options.", 13f, colors.secondary).apply {
                setPadding(dp(ctx, 14), dp(ctx, 16), dp(ctx, 14), dp(ctx, 16))
            })
        } else {
            matching.forEach { option ->
                val check = CheckBox(ctx).apply {
                    text = option.label
                    textSize = 14f
                    setTextColor(colors.primary)
                    isChecked = selected.any { it.equals(option.value, true) }
                    buttonTintList = ColorStateList.valueOf(colors.accent)
                    setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
                    minHeight = dp(ctx, 48)
                    setOnCheckedChangeListener { _, checked ->
                        selected.removeAll { it.equals(option.value, true) }
                        if (checked) selected.add(option.value)
                        refreshCount()
                    }
                }
                addCardRow(ctx, colors, list, check)
            }
        }
    }

    val (searchBar, searchInput) = searchBarWithClear(ctx, "Search options", colors) { render(it) }
    root.addView(searchBar, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { bottomMargin = dp(ctx, 8) })

    countBadge = statusBadge(ctx, colors, "", StatusTone.Accent)
    refreshCount()

    fun pillAction(label: String, accent: Boolean = true, callback: () -> Unit): TextView =
        text(ctx, label, 12f, if (accent) colors.accent else colors.secondary, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 36)
            isClickable = true
            isFocusable = true
            setPadding(dp(ctx, 11), dp(ctx, 6), dp(ctx, 11), dp(ctx, 6))
            background = cardDrawable(
                ctx,
                if (accent) colors.surfaceTinted else colors.surfaceElevated,
                if (accent) withAlpha(colors.accent, 70) else colors.cardStroke,
                10,
            )
            setOnClickListener { callback() }
        }

    val utilityBar = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(ctx, 2), 0, dp(ctx, 2), dp(ctx, 8))
        addView(countBadge)
        addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        addView(pillAction("+ Custom", true) {
            prompt(ctx, "Add custom value", "Enter a language code or custom value.", "", false, onCancel = {
                SettingsDialogHost.show(ctx, "string-picker:$title", root, onCancel)
            }) { raw ->
                val value = raw.trim()
                if (value.isNotEmpty()) {
                    val existing = currentOptions.firstOrNull { it.value.equals(value, true) }
                    if (existing != null) {
                        if (selected.none { it.equals(existing.value, true) }) {
                            selected.add(existing.value)
                        }
                    } else {
                        currentOptions = currentOptions + StringListOption(value)
                        selected.add(value)
                    }
                }
                refreshCount()
                render(searchInput.text.toString())
                SettingsDialogHost.show(ctx, "string-picker:$title", root, onCancel)
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(ctx, 6)
        })
        if (orderSensitive) {
            addView(pillAction("Reorder", true) {
                if (selected.size < 2) {
                    toast(ctx, "Select at least two values to arrange their priority.")
                } else {
                    reorderStringValues(ctx, title, selected, {
                        SettingsDialogHost.show(ctx, "string-picker:$title", root, onCancel)
                    }) { reordered ->
                        selected.clear()
                        selected.addAll(reordered)
                        refreshCount()
                        SettingsDialogHost.show(ctx, "string-picker:$title", root, onCancel)
                    }
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(ctx, 6)
            })
        }
        addView(pillAction("Clear", false) {
            selected.clear()
            refreshCount()
            render(searchInput.text.toString())
        })
    }
    root.addView(utilityBar)

    render()
    root.addView(scroll, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        cappedMenuHeight(ctx, 370, maxOf(100, currentOptions.size * 52)),
    ))
    addFooter(ctx, root, "Save", {
        onSave(selected.toMutableList())
    }, "Cancel", backFn)
    SettingsDialogHost.show(ctx, "string-picker:$title", root, onCancel)
}

private fun reorderStringValues(
    ctx: Context,
    title: String,
    initial: List<String>,
    onCancel: (() -> Unit)?,
    onSave: (List<String>) -> Unit,
) {
    val order = initial.toMutableList()
    val colors = palette(ctx)
    val backFn = { if (onCancel != null) onCancel() else SettingsDialogHost.back() }
    val root = shell(
        ctx = ctx,
        title = "Arrange $title",
        description = "The first value has the highest priority. Drag the grip or use the arrows.",
        backAction = backFn,
        eyebrow = "ADDENSION  /  PRIORITY",
        headerBadge = "${order.size} items",
    )
    val scroll = ScrollView(ctx).apply { tag = "settings.scroll" }
    val list = vertical(ctx)
    fun refresh() {
        for (index in 0 until list.childCount) {
            val row = list.getChildAt(index) as? LinearLayout ?: continue
            val label = row.getChildAt(1) as? TextView ?: continue
            label.text = "${index + 1}. ${row.tag as? String ?: ""}"
        }
    }
    order.forEachIndexed { index, value ->
        val handle = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            minimumWidth = dp(ctx, 34)
            minimumHeight = dp(ctx, 48)
            contentDescription = "Drag to reorder $value"
            addView(ImageView(ctx).apply {
                setImageDrawable(IconDrawable(SettingsIcons.GRIP, colors.secondary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)))
        }
        val label = text(ctx, "${index + 1}. $value", 14f, colors.primary, true)
        lateinit var row: LinearLayout
        val up = iconButton(ctx, colors, SettingsIcons.ARROW_UP, "Move $value up", colors.secondary, colors.surfaceElevated, 36) {
            val position = list.indexOfChild(row)
            if (position > 0) {
                list.removeView(row)
                list.addView(row, position - 1)
                refresh()
            }
        }
        val down = iconButton(ctx, colors, SettingsIcons.ARROW_DOWN, "Move $value down", colors.secondary, colors.surfaceElevated, 36) {
            val position = list.indexOfChild(row)
            if (position in 0 until list.childCount - 1) {
                list.removeView(row)
                list.addView(row, position + 1)
                refresh()
            }
        }
        row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 6), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8))
            background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
            tag = value
            addView(handle, LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 48)))
            addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(ctx, 6)
            })
            addView(up, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)).apply { marginEnd = dp(ctx, 4) })
            addView(down, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)))
        }
        list.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 6) })
        installDragReordering(ctx, handle, row, list, scroll, colors) { refresh() }
    }
    scroll.addView(list, ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ))
    root.addView(scroll, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        cappedMenuHeight(ctx, 370, maxOf(100, order.size * 58)),
    ))
    addFooter(ctx, root, "Save order", {
        onSave((0 until list.childCount).mapNotNull { list.getChildAt(it).tag as? String })
    }, "Back", backFn)
    SettingsDialogHost.show(ctx, "string-reorder:$title", root, onCancel)
}
