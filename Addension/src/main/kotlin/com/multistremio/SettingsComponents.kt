package com.multistremio

import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.Typeface
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Building blocks for the redesigned settings pages. They are plain code-built views, like the
 * rest of [UiKit], and read every color from [palette] so they follow the CloudStream theme.
 */

/** A [ScrollView] that grows with its content up to [maxHeightPx], then scrolls. */
internal class MaxHeightScrollView(ctx: Context, private val maxHeightPx: Int) : ScrollView(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, capped)
    }
}

/** Scroll container that asks its owner to bind another page before the user reaches the end. */
internal class IncrementalScrollView(
    ctx: Context,
    private val prefetchPx: Int,
    private val onNearEnd: () -> Unit,
) : ScrollView(ctx) {
    override fun onScrollChanged(left: Int, top: Int, oldLeft: Int, oldTop: Int) {
        super.onScrollChanged(left, top, oldLeft, oldTop)
        requestMoreIfNeeded()
    }

    fun requestMoreIfNeeded() {
        post {
            val content = getChildAt(0) ?: return@post
            if (scrollY + height >= content.height - prefetchPx) onNearEnd()
        }
    }
}

/** Share of the screen height a settings page may use before its content scrolls. */
internal const val PAGE_MAX_HEIGHT_FRACTION = 0.74f

private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private var activeSavedToast: java.lang.ref.WeakReference<Toast>? = null

/** Persists a user edit and confirms it briefly without replacing the home-refresh notice. */
internal fun saveSettings(ctx: Context, update: Settings.() -> Unit) {
    Config.update(update)
    toastSaved(ctx)
}

internal fun toastSaved(ctx: Context) {
    val showToast = {
        activeSavedToast?.get()?.cancel()
        val toast = Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT)
        activeSavedToast = java.lang.ref.WeakReference(toast)
        toast.show()
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
        showToast()
    } else {
        settingsMainHandler.post { showToast() }
    }
}

/** Brief in-app undo action for destructive changes. */
internal fun showUndoSnackbar(ctx: Context, message: String, undo: () -> Unit) {
    var current = ctx
    val visited = HashSet<Context>()
    while (visited.add(current) && current !is android.app.Activity && current is ContextWrapper) {
        current = current.baseContext
    }
    val activity = current as? android.app.Activity ?: return
    val colors = palette(ctx)
    val popup = PopupWindow(ctx).apply {
        contentView = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
            background = cardDrawable(ctx, colors.primary, colors.cardStroke, 14)
            addView(text(ctx, message, 13f, colors.background), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(text(ctx, "UNDO", 12f, colors.accent, true).apply {
                isFocusable = true
                isClickable = true
                minHeight = dp(ctx, 36)
                gravity = Gravity.CENTER
                contentDescription = "Undo $message"
                setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
                background = cardDrawable(ctx, withAlpha(colors.background, 26), Color.TRANSPARENT, 10)
                setOnClickListener { dismiss(); undo() }
            })
        }
        width = minOf(dp(ctx, 420), ctx.resources.displayMetrics.widthPixels - dp(ctx, 32))
        height = ViewGroup.LayoutParams.WRAP_CONTENT
        isFocusable = true
        elevation = dp(ctx, 10).toFloat()
    }
    runCatching { popup.showAtLocation(activity.window.decorView, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(ctx, 24)) }
        .onSuccess { settingsMainHandler.postDelayed({ runCatching { popup.dismiss() } }, 10_000) }
}

/**
 * Shows a scrolling settings page in the shared dialog host. [build] fills the page body; call
 * the same function again to rebuild after a change (scroll position is kept by the host).
 */
internal fun settingsPage(
    ctx: Context,
    key: String,
    title: String,
    description: String?,
    back: (() -> Unit)?,
    showRefreshNotice: Boolean = false,
    eyebrow: String = "ADDENSION  /  SETTINGS",
    headerBadge: String? = null,
    secondaryFooterLabel: String? = null,
    onSecondaryFooter: (() -> Unit)? = null,
    build: (body: LinearLayout, colors: Palette) -> Unit,
) {
    val focusQuery = SettingsDialogHost.consumeNextMenuSearch().trim()
    val colors = palette(ctx)
    val root = shell(
        ctx = ctx,
        title = title,
        description = description,
        backAction = back,
        eyebrow = eyebrow,
        headerBadge = headerBadge,
    )
    if (showRefreshNotice) HomeRefreshNotice.addTo(ctx, root)
    val body = vertical(ctx)
    build(body, colors)
    val screenHeight = ctx.resources.displayMetrics.heightPixels
    val minHeightPx = minOf(dp(ctx, 120), (screenHeight * 0.28f).toInt().coerceAtLeast(dp(ctx, 72)))
    val maxHeight = minOf(
        (screenHeight * PAGE_MAX_HEIGHT_FRACTION).toInt(),
        (screenHeight - dp(ctx, 225)).coerceAtLeast(minHeightPx),
    )
    val scroll = MaxHeightScrollView(ctx, maxHeight).apply {
        isFillViewport = false
        tag = "settings.scroll"
        addView(body, ViewGroup.LayoutParams(MATCH, WRAP))
    }
    root.addView(scroll, LinearLayout.LayoutParams(MATCH, WRAP))
    addFooter(
        ctx = ctx,
        root = root,
        label = if (back != null) "Back" else "Close",
        onClick = { if (back != null) back() else SettingsDialogHost.dismiss() },
        secondaryLabel = secondaryFooterLabel,
        onSecondary = onSecondaryFooter,
    )
    SettingsDialogHost.show(ctx, key, root, back)
    if (focusQuery.isNotBlank()) {
        val currentRoot = SettingsDialogHost.currentScreenRoot()
        val activeScroll = currentRoot?.findViewWithTag<ScrollView>("settings.scroll") ?: scroll
        findDeepLinkTarget(activeScroll, focusQuery)?.let { target ->
            activeScroll.post {
                val top = offsetTopRelativeTo(target, activeScroll)
                activeScroll.scrollTo(0, (top - dp(ctx, 16)).coerceAtLeast(0))
                findFirstFocusableView(target)?.requestFocus()
            }
        }
    }
}

private fun findDeepLinkTarget(view: View, query: String): View? {
    if (view is TextView) {
        val textMatch = view.text?.toString()?.contains(query, ignoreCase = true) == true
        val descMatch = view.contentDescription?.toString()?.contains(query, ignoreCase = true) == true
        if (textMatch || descMatch) return view
    }
    if (view is ViewGroup) {
        for (index in 0 until view.childCount) {
            findDeepLinkTarget(view.getChildAt(index), query)?.let { return it }
        }
    }
    return null
}

private fun findFirstFocusableView(view: View): View? {
    var current: View? = view
    while (current != null) {
        if (current.isFocusable) return current
        current = current.parent as? View
    }
    return null
}

private fun offsetTopRelativeTo(view: View, ancestor: ViewGroup): Int {
    var top = 0
    var current: View? = view
    while (current != null && current !== ancestor) {
        top += current.top
        val parent = current.parent as? View ?: break
        if (parent === ancestor) return top
        current = parent
    }
    return 0
}

/** Small all-caps label above a group of rows. */
internal fun sectionLabel(ctx: Context, colors: Palette, label: String, danger: Boolean = false): TextView =
    text(ctx, label.uppercase(), 10.5f, if (danger) colors.danger else colors.accent, true).apply {
        letterSpacing = 0.09f
        setPadding(dp(ctx, 4), dp(ctx, 14), 0, dp(ctx, 6))
    }

/** A rounded card that holds rows separated by hairlines. */
internal fun settingsCard(ctx: Context, colors: Palette): LinearLayout =
    vertical(ctx).apply { background = cardDrawable(ctx, colors.surface, colors.cardStroke, 16) }

/** Adds [row] to [card], with an inset hairline divider above it unless it is the first row. */
internal fun addCardRow(ctx: Context, colors: Palette, card: LinearLayout, row: View) {
    if (card.childCount > 0) {
        card.addView(View(ctx).apply {
            setBackgroundColor(colors.cardStroke)
        }, LinearLayout.LayoutParams(MATCH, dp(ctx, 1)).apply {
            leftMargin = dp(ctx, 12)
            rightMargin = dp(ctx, 12)
        })
    }
    card.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
}

internal fun plainRipple(ctx: Context, colors: Palette, radiusDp: Int = 12): RippleDrawable {
    val mask = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = dp(ctx, radiusDp).toFloat()
    }
    return RippleDrawable(ColorStateList.valueOf(colors.ripple), null, mask)
}

internal fun focusAwareBackground(ctx: Context, colors: Palette, normal: Drawable, radiusDp: Int = 12): StateListDrawable =
    StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, radiusDp).apply {
            setStroke(dp(ctx, 2), colors.accent)
        })
        addState(intArrayOf(), normal)
    }

/** A titled row with a switch on the right. The whole row toggles. */
internal fun switchRow(
    ctx: Context,
    colors: Palette,
    title: String,
    summary: String?,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
): View {
    lateinit var row: LinearLayout
    val toggle = Switch(ctx).apply {
        isChecked = checked
        isFocusable = true
        contentDescription = "$title, ${if (checked) "on" else "off"}"
        applySwitchTintCompat(this, checked, colors)
        setOnCheckedChangeListener { _, value ->
            applySwitchTintCompat(this, value, colors)
            contentDescription = "$title, ${if (value) "on" else "off"}"
            row.contentDescription = "$title, ${if (value) "on" else "off"}"
            onToggle(value)
        }
    }
    row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(ctx, 58)
        setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        background = focusAwareBackground(ctx, colors, plainRipple(ctx, colors))
        isClickable = true
        isFocusable = true
        contentDescription = "$title, ${if (checked) "on" else "off"}"
        setOnClickListener { toggle.toggle() }
        val labels = vertical(ctx).apply {
            addView(text(ctx, title, 14f, colors.primary, true))
            if (!summary.isNullOrBlank()) {
                addView(text(ctx, summary, 11.5f, colors.secondary).apply { setPadding(0, dp(ctx, 2), 0, 0) })
            }
        }
        addView(labels, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(ctx, 8) })
        addView(toggle, LinearLayout.LayoutParams(WRAP, WRAP))
    }
    return row
}

/** A tappable row that shows a current value pill and opens a longer picker. */
internal fun valueRow(
    ctx: Context,
    colors: Palette,
    title: String,
    summary: String?,
    value: String,
    tone: StatusTone = StatusTone.Accent,
    onClick: () -> Unit,
): View = LinearLayout(ctx).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = dp(ctx, 58)
    setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
    background = focusAwareBackground(ctx, colors, plainRipple(ctx, colors))
    isClickable = true
    isFocusable = true
    contentDescription = "$title, $value"
    setOnClickListener { onClick() }
    val labels = vertical(ctx).apply {
        addView(text(ctx, title, 14f, if (tone == StatusTone.Danger) colors.danger else colors.primary, true))
        if (!summary.isNullOrBlank()) {
            addView(text(ctx, summary, 11.5f, colors.secondary).apply { setPadding(0, dp(ctx, 2), 0, 0) })
        }
    }
    addView(labels, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(ctx, 8) })
    val badgeTone = if (value.equals("off", ignoreCase = true) || value.equals("none", ignoreCase = true)) {
        StatusTone.Neutral
    } else tone
    addView(statusBadge(ctx, colors, value, badgeTone, tagValue = "value-row:$title"), LinearLayout.LayoutParams(WRAP, WRAP).apply {
        marginEnd = dp(ctx, 6)
    })
    addView(chevronView(ctx, colors), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)))
}

/** A row with a tappable label/value area on the left and an independent switch on the right. */
internal fun switchActionRow(
    ctx: Context,
    colors: Palette,
    title: String,
    summary: String?,
    value: String,
    checked: Boolean,
    switchDescription: String = title,
    actionDescription: String = title,
    onAction: () -> Unit,
    onToggle: (Boolean, (newSummary: String, newValue: String) -> Unit) -> Unit,
): View {
    val summaryView = if (!summary.isNullOrBlank()) {
        text(ctx, summary, 11.5f, colors.secondary).apply { setPadding(0, dp(ctx, 2), 0, 0) }
    } else null
    val valueView = statusBadge(ctx, colors, value, if (checked) StatusTone.Accent else StatusTone.Neutral)
    val actionArea = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(ctx, 58)
        setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 8), dp(ctx, 10))
        background = focusAwareBackground(ctx, colors, plainRipple(ctx, colors))
        isClickable = true
        isFocusable = true
        contentDescription = "$actionDescription, $value"
        setOnClickListener { onAction() }
        val labels = vertical(ctx).apply {
            addView(text(ctx, title, 14f, colors.primary, true))
            summaryView?.let { addView(it) }
        }
        addView(labels, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = dp(ctx, 6) })
        addView(valueView, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(ctx, 4) })
        addView(chevronView(ctx, colors), LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16)))
    }
    val toggle = Switch(ctx).apply {
        isChecked = checked
        isFocusable = true
        setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
        contentDescription = "$switchDescription, ${if (checked) "on" else "off"}"
        applySwitchTintCompat(this, checked, colors)
        setOnCheckedChangeListener { _, enabled ->
            applySwitchTintCompat(this, enabled, colors)
            contentDescription = "$switchDescription, ${if (enabled) "on" else "off"}"
            onToggle(enabled) { newSummary, newValue ->
                summaryView?.text = newSummary
                valueView.text = newValue
                val (bg, fg) = toneColors(colors, if (enabled) StatusTone.Accent else StatusTone.Neutral)
                val stroke = if (enabled) withAlpha(fg, 72) else colors.cardStroke
                valueView.setTextColor(fg)
                valueView.background = GradientDrawable().apply {
                    setColor(bg)
                    cornerRadius = dp(ctx, 999).toFloat()
                    setStroke(dp(ctx, 1), stroke)
                }
                actionArea.contentDescription = "$actionDescription, $newValue"
            }
        }
    }
    return LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(actionArea, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(View(ctx).apply {
            setBackgroundColor(colors.cardStroke)
        }, LinearLayout.LayoutParams(dp(ctx, 1), dp(ctx, 28)).apply {
            marginStart = dp(ctx, 2)
            marginEnd = dp(ctx, 2)
        })
        addView(toggle, LinearLayout.LayoutParams(WRAP, WRAP))
    }
}

/**
 * A title with a live value badge on the right and [content] (usually a [segmentedControl]) below it.
 * Use it for a choice with a handful of options so no popup is needed.
 */
internal fun controlBlock(
    ctx: Context,
    colors: Palette,
    title: String,
    value: String?,
    hint: String?,
    content: View,
): View = vertical(ctx).apply {
    setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 14))
    val header = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(text(ctx, title, 14f, colors.primary, true), LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            marginEnd = dp(ctx, 8)
        })
        if (!value.isNullOrBlank()) {
            addView(statusBadge(ctx, colors, value, StatusTone.Accent, tagValue = "control-value:$title"))
        }
    }
    addView(header)
    if (!hint.isNullOrBlank()) {
        addView(text(ctx, hint, 11.5f, colors.secondary).apply { setPadding(0, dp(ctx, 3), 0, 0) })
    }
    addView(content, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(ctx, 10) })
}

/**
 * Equal-width segments for 2 to 4 short options. [selectedIndex] may be -1 for "none". Each
 * segment is focusable and announces whether it is selected.
 */
internal fun segmentedControl(
    ctx: Context,
    colors: Palette,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
): LinearLayout = LinearLayout(ctx).apply {
    orientation = LinearLayout.VERTICAL
    val largeFont = ctx.resources.displayMetrics.scaledDensity / ctx.resources.displayMetrics.density >= 1.2f
    val columns = if (!largeFont) options.size.coerceAtLeast(1) else when (options.size) {
        4, 3 -> 2
        2 -> if (options.any { it.length > 12 }) 1 else 2
        else -> 1
    }
    setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4))
    background = cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 13)
    options.chunked(columns).forEachIndexed { rowIndex, rowOptions ->
        val optionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            if (rowIndex > 0) setPadding(0, dp(ctx, 4), 0, 0)
        }
        rowOptions.forEach { label ->
            val index = options.indexOf(label)
            val selected = index == selectedIndex
            val option = text(ctx, label, 12.5f, if (selected) colors.accent else colors.secondary, selected).apply {
                gravity = Gravity.CENTER
                minHeight = dp(ctx, 40)
                maxLines = 2
                tag = "segmented-option:$label"
                setPadding(dp(ctx, 6), dp(ctx, 7), dp(ctx, 6), dp(ctx, 7))
                val normalBackground = if (selected) {
                    GradientDrawable().apply {
                        setColor(if (colors.isDark) colors.surfaceTinted else colors.surface)
                        cornerRadius = dp(ctx, 10).toFloat()
                        setStroke(dp(ctx, 1).coerceAtLeast(2), colors.accent)
                    }
                } else plainRipple(ctx, colors, 10)
                background = focusAwareBackground(ctx, colors, normalBackground, 10)
                isClickable = true
                isFocusable = true
                contentDescription = if (selected) "$label, selected" else label
                setOnClickListener { onSelect(index) }
            }
            optionRow.addView(option, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                if (optionRow.childCount > 0) marginStart = dp(ctx, 4)
            })
        }
        repeat(columns - rowOptions.size) {
            optionRow.addView(View(ctx), LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                if (optionRow.childCount > 0) marginStart = dp(ctx, 4)
            })
        }
        addView(optionRow, LinearLayout.LayoutParams(MATCH, WRAP))
    }
}

internal fun updateSegmentedControl(
    ctx: Context,
    colors: Palette,
    control: View,
    options: List<String>,
    selectedIndex: Int,
) {
    fun visit(view: View) {
        if (view is TextView) {
            val label = (view.tag as? String)?.takeIf { it.startsWith("segmented-option:") }
                ?.removePrefix("segmented-option:")
            val index = label?.let(options::indexOf) ?: -1
            if (index >= 0) {
                val selected = index == selectedIndex
                view.isSelected = selected
                view.setTypeface(view.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                view.setTextColor(if (selected) colors.accent else colors.secondary)
                view.contentDescription = if (selected) "$label, selected" else label
                view.background = focusAwareBackground(ctx, colors, if (selected) {
                    GradientDrawable().apply {
                        setColor(if (colors.isDark) colors.surfaceTinted else colors.surface)
                        cornerRadius = dp(ctx, 10).toFloat()
                        setStroke(dp(ctx, 1).coerceAtLeast(2), colors.accent)
                    }
                } else plainRipple(ctx, colors, 10), 10)
            }
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
    }
    visit(control)
}

internal fun updateControlValue(root: View, title: String, value: String) {
    fun visit(view: View): Boolean {
        if (view is TextView && view.tag == "control-value:$title") {
            view.text = value
            return true
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            if (visit(view.getChildAt(index))) return true
        }
        return false
    }
    visit(root)
}

internal fun updateValueRow(root: View, title: String, value: String) {
    fun visit(view: View): Boolean {
        if (view is TextView && view.tag == "value-row:$title") {
            view.text = value
            view.contentDescription = "$title, $value"
            return true
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            if (visit(view.getChildAt(index))) return true
        }
        return false
    }
    visit(root)
}

/**
 * Compact, wrapping choice chips for option sets that are too wide for a segmented control.
 * Every chip remains a 48dp touch target and exposes its selected state to accessibility services.
 */
internal fun choiceChipGrid(
    ctx: Context,
    colors: Palette,
    options: List<String>,
    selectedIndices: Set<Int>,
    columns: Int = 3,
    onSelect: (Int) -> Unit,
): LinearLayout = vertical(ctx).apply {
    val requestedColumns = columns.coerceIn(1, 5)
    val fontScale = ctx.resources.displayMetrics.scaledDensity / ctx.resources.displayMetrics.density
    val safeColumns = responsiveChoiceChipColumns(requestedColumns, fontScale)
    options.forEachIndexed { index, label ->
        val rowIndex = index / safeColumns
        val columnIndex = index % safeColumns
        if (columnIndex == 0) {
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                tag = "choice-chip-row:$rowIndex"
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                if (rowIndex > 0) topMargin = dp(ctx, 6)
            })
        }
        val row = getChildAt(childCount - 1) as LinearLayout
        val selected = index in selectedIndices
        val chip = text(ctx, label, 12f, if (selected) colors.accent else colors.primary, selected).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 48)
            tag = "choice-chip:$index"
            setPadding(dp(ctx, 6), dp(ctx, 7), dp(ctx, 6), dp(ctx, 7))
            val normalBackground = GradientDrawable().apply {
                setColor(if (selected) colors.surfaceTinted else colors.surfaceElevated)
                cornerRadius = dp(ctx, 11).toFloat()
                setStroke(
                    if (selected) dp(ctx, 1).coerceAtLeast(2) else dp(ctx, 1),
                    if (selected) colors.accent else colors.cardStroke,
                )
            }
            background = focusAwareBackground(ctx, colors, normalBackground, 11)
            isClickable = true
            isFocusable = true
            isSelected = selected
            contentDescription = if (selected) "$label, selected" else label
            setOnClickListener { onSelect(index) }
        }
        row.addView(chip, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
            marginEnd = dp(ctx, if (columnIndex < safeColumns - 1) 6 else 0)
        })
    }
    val lastRow = getChildAt(childCount - 1) as? LinearLayout
    val remainder = options.size % safeColumns
    if (lastRow != null && remainder != 0) {
        repeat(safeColumns - remainder) {
            lastRow.addView(View(ctx), LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                marginEnd = dp(ctx, 6)
            })
        }
    }
}

internal fun responsiveChoiceChipColumns(requestedColumns: Int, fontScale: Float): Int {
    val requested = requestedColumns.coerceIn(1, 5)
    return if (fontScale >= 1.6f) minOf(requested, 2) else requested
}

internal fun updateChoiceChipGrid(
    ctx: Context,
    colors: Palette,
    grid: View,
    options: List<String>,
    selectedIndices: Set<Int>,
) {
    fun visit(view: View) {
        if (view is TextView) {
            val index = (view.tag as? String)?.removePrefix("choice-chip:")?.toIntOrNull()
            if (index != null && index in options.indices) {
                val selected = index in selectedIndices
                view.isSelected = selected
                view.setTypeface(view.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                view.setTextColor(if (selected) colors.accent else colors.primary)
                view.contentDescription = if (selected) "${options[index]}, selected" else options[index]
                val normal = GradientDrawable().apply {
                    setColor(if (selected) colors.surfaceTinted else colors.surfaceElevated)
                    cornerRadius = dp(ctx, 11).toFloat()
                    setStroke(
                        if (selected) dp(ctx, 1).coerceAtLeast(2) else dp(ctx, 1),
                        if (selected) colors.accent else colors.cardStroke,
                    )
                }
                view.background = focusAwareBackground(ctx, colors, normal, 11)
            }
        }
        if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
    }
    visit(grid)
}
