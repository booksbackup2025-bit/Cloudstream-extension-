package com.multistremio

import android.app.AlertDialog
import android.app.Dialog
import android.content.ComponentCallbacks
import android.content.Context
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import java.net.URL
import kotlin.math.abs

internal val settingsMainHandler = Handler(Looper.getMainLooper())

internal enum class SettingItemType { Navigate, Switch, Value, InlineChoice }

internal enum class StatusTone { Neutral, Accent, Success, Warning, Danger }

internal data class SettingItem(
    val title: String,
    val summary: String? = null,
    val type: SettingItemType = SettingItemType.Navigate,
    val onClick: (() -> Unit)? = null,
    val searchKeywords: List<String> = emptyList(),
    val checked: Boolean? = null,
    val valueLabel: String? = null,
    val section: String? = null,
    val onToggle: ((Boolean) -> Unit)? = null,
    val danger: Boolean = false,
    val icon: String? = null,
    val choiceLabels: List<String> = emptyList(),
    val selectedChoice: Int = -1,
    val onChoice: ((Int) -> Unit)? = null,
    val badgeTone: StatusTone = StatusTone.Accent,
    val category: String? = null,
)

internal fun toast(ctx: Context, message: String) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
    } else {
        settingsMainHandler.post { Toast.makeText(ctx, message, Toast.LENGTH_LONG).show() }
    }
}

internal object HomeRefreshNotice {
    @Volatile private var pending = false
    fun mark() { pending = true }
    fun clear() { pending = false }
    fun addTo(ctx: Context, root: LinearLayout) {
        if (!pending) return
        val colors = palette(ctx)
        lateinit var banner: LinearLayout
        banner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 8), dp(ctx, 9))
            background = cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 110), 14)
            addView(ImageView(ctx).apply {
                setImageDrawable(IconDrawable(SettingsIcons.REFRESH, colors.accent))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)).apply {
                marginEnd = dp(ctx, 9)
            })
            addView(text(ctx, "Refresh the home page to apply changes.", 12f, colors.primary),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(text(ctx, "Dismiss", 11.5f, colors.accent, true).apply {
                minHeight = dp(ctx, 36)
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
                background = cardDrawable(ctx, colors.surface, colors.cardStroke, 10)
                isFocusable = true
                setOnClickListener {
                    clear()
                    (banner.parent as? ViewGroup)?.removeView(banner)
                }
            })
        }
        root.addView(banner, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 10) })
    }
}

internal fun dp(ctx: Context, value: Int) =
    (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

internal fun color(ctx: Context, attribute: Int, fallback: Int): Int {
    val value = TypedValue()
    if (!ctx.theme.resolveAttribute(attribute, value, true)) return fallback
    if (value.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) return value.data
    return if (value.resourceId != 0) {
        try { ctx.resources.getColor(value.resourceId) } catch (_: Exception) { fallback }
    } else fallback
}

internal fun withAlpha(color: Int, alpha: Int): Int =
    (color and 0x00ffffff) or (alpha.coerceIn(0, 255) shl 24)

internal fun blendColor(from: Int, to: Int, ratio: Float): Int {
    val clamped = ratio.coerceIn(0f, 1f)
    val inv = 1f - clamped
    val a = (((from ushr 24) and 0xff) * inv + ((to ushr 24) and 0xff) * clamped).toInt()
    val r = (((from ushr 16) and 0xff) * inv + ((to ushr 16) and 0xff) * clamped).toInt()
    val g = (((from ushr 8) and 0xff) * inv + ((to ushr 8) and 0xff) * clamped).toInt()
    val b = ((from and 0xff) * inv + (to and 0xff) * clamped).toInt()
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

internal fun cardDrawable(
    ctx: Context,
    fill: Int,
    stroke: Int = Color.TRANSPARENT,
    radiusDp: Int = 14,
): GradientDrawable = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = dp(ctx, radiusDp).toFloat()
    if (stroke != Color.TRANSPARENT) setStroke(dp(ctx, 1), stroke)
}

internal fun rounded(ctx: Context, fill: Int, stroke: Int = Color.TRANSPARENT): GradientDrawable =
    cardDrawable(ctx, fill, stroke, 14)

internal fun ripple(ctx: Context, fill: Int, colors: Palette, radiusDp: Int = 14): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(colors.ripple), cardDrawable(ctx, fill, colors.cardStroke, radiusDp), null)

internal fun text(ctx: Context, value: String, size: Float, tint: Int, bold: Boolean = false) =
    TextView(ctx).apply {
        text = value
        textSize = size
        setTextColor(tint)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        includeFontPadding = true
    }

internal fun vertical(ctx: Context, padding: Int = 0) =
    LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        if (padding > 0) setPadding(padding, padding, padding, padding)
    }

internal fun toneColors(colors: Palette, tone: StatusTone): Pair<Int, Int> = when (tone) {
    StatusTone.Accent -> colors.surfaceTinted to colors.accent
    StatusTone.Success -> colors.successContainer to colors.success
    StatusTone.Warning -> colors.warningContainer to colors.warning
    StatusTone.Danger -> colors.dangerContainer to colors.danger
    StatusTone.Neutral -> colors.surfaceElevated to colors.secondary
}

internal fun statusBadge(
    ctx: Context,
    colors: Palette,
    label: String,
    tone: StatusTone = StatusTone.Accent,
    tagValue: String? = null,
): TextView {
    val (bg, fg) = toneColors(colors, tone)
    val stroke = if (tone == StatusTone.Neutral) colors.cardStroke else withAlpha(fg, 72)
    return text(ctx, label, 11f, fg, true).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4))
        background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(ctx, 999).toFloat()
            setStroke(dp(ctx, 1), stroke)
        }
        if (tagValue != null) tag = tagValue
    }
}

internal fun iconTile(
    ctx: Context,
    colors: Palette,
    iconName: String,
    tone: StatusTone = StatusTone.Accent,
    sizeDp: Int = 36,
    iconInsetDp: Int = 8,
): FrameLayout? {
    val path = SettingsIcons.ALL[iconName] ?: return null
    val (bg, fg) = toneColors(colors, tone)
    val stroke = if (tone == StatusTone.Neutral) colors.cardStroke else withAlpha(fg, 58)
    return FrameLayout(ctx).apply {
        background = cardDrawable(ctx, bg, stroke, 11)
        isFocusable = false
        addView(ImageView(ctx).apply {
            setImageDrawable(IconDrawable(path, fg))
            setPadding(dp(ctx, iconInsetDp), dp(ctx, iconInsetDp), dp(ctx, iconInsetDp), dp(ctx, iconInsetDp))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp), Gravity.CENTER))
    }
}

internal fun iconButton(
    ctx: Context,
    colors: Palette,
    iconName: String,
    description: String,
    tint: Int = colors.primary,
    fill: Int = colors.surfaceElevated,
    sizeDp: Int = 44,
    onClick: () -> Unit,
): FrameLayout {
    val path = SettingsIcons.ALL[iconName]
        ?: iconName.takeIf { it in SettingsIcons.ALL.values }
        ?: SettingsIcons.CHEVRON_RIGHT
    return FrameLayout(ctx).apply {
        isClickable = true
        isFocusable = true
        contentDescription = description
        minimumWidth = dp(ctx, sizeDp)
        minimumHeight = dp(ctx, sizeDp)
        val normal = RippleDrawable(
            ColorStateList.valueOf(colors.ripple),
            cardDrawable(ctx, fill, colors.cardStroke, 12),
            null,
        )
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, 12).apply {
                setStroke(dp(ctx, 2), colors.accent)
            })
            addState(intArrayOf(), normal)
        }
        addView(ImageView(ctx).apply {
            setImageDrawable(IconDrawable(path, tint))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20), Gravity.CENTER))
        setOnClickListener { onClick() }
    }
}

internal fun chevronView(ctx: Context, colors: Palette, tint: Int = colors.secondary): ImageView =
    ImageView(ctx).apply {
        setImageDrawable(IconDrawable(SettingsIcons.CHEVRON_RIGHT, tint))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

internal fun shell(
    ctx: Context,
    title: String,
    description: String? = null,
    helpAction: (() -> Unit)? = null,
    backAction: (() -> Unit)? = null,
    eyebrow: String = "ADDENSION  /  SETTINGS",
    headerBadge: String? = null,
): LinearLayout {
    val colors = palette(ctx)
    val isPhone = ctx.resources.displayMetrics.widthPixels < dp(ctx, 640)
    val root = vertical(ctx, dp(ctx, if (isPhone) 13 else 16)).apply {
        background = cardDrawable(ctx, colors.background, colors.cardStroke, if (isPhone) 16 else 20)
        elevation = dp(ctx, 8).toFloat()
    }
    val header = vertical(ctx).apply {
        val topMetaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(ctx, eyebrow, 10f, colors.accent, true).apply {
                letterSpacing = 0.11f
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (!headerBadge.isNullOrBlank()) {
                addView(statusBadge(ctx, colors, headerBadge, StatusTone.Accent, tagValue = "shell.header-badge"))
            }
        }
        addView(topMetaRow)
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 6), 0, 0)
            if (backAction != null) {
                addView(
                    iconButton(ctx, colors, SettingsIcons.ARROW_LEFT, "Back", colors.primary, colors.surfaceElevated, 42, backAction),
                    LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42)).apply { marginEnd = dp(ctx, 10) },
                )
            }
            addView(text(ctx, title, 20f, colors.primary, true).apply {
                maxLines = 2
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            helpAction?.let { action ->
                addView(
                    iconButton(ctx, colors, SettingsIcons.HELP, "Help for $title", colors.accent, colors.surfaceTinted, 42, action),
                    LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42)).apply { marginStart = dp(ctx, 8) },
                )
            }
        }
        addView(titleRow)
        if (!description.isNullOrBlank()) {
            addView(text(ctx, description, 12.5f, colors.secondary).apply {
                setLineSpacing(dp(ctx, 2).toFloat(), 1.0f)
                setPadding(0, dp(ctx, 6), 0, dp(ctx, 2))
            })
        }
    }
    root.addView(header)
    root.addView(View(ctx).apply {
        setBackgroundColor(colors.cardStroke)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1)).apply {
            topMargin = dp(ctx, 12)
            bottomMargin = dp(ctx, 10)
        }
    })
    return root
}

internal fun addFooter(
    ctx: Context,
    root: LinearLayout,
    label: String,
    onClick: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    val colors = palette(ctx)
    val footer = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        setPadding(0, dp(ctx, 10), 0, 0)
    }
    fun buttonBg(fill: Int, stroke: Int): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, fill, colors.primary, 12).apply {
            setStroke(dp(ctx, 2), colors.primary)
        })
        addState(intArrayOf(), RippleDrawable(ColorStateList.valueOf(colors.ripple), cardDrawable(ctx, fill, stroke, 12), null))
    }
    if (secondaryLabel != null && onSecondary != null) {
        footer.addView(text(ctx, secondaryLabel.uppercase(), 12f, colors.primary, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(ctx, 44)
            isClickable = true
            isFocusable = true
            setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9))
            background = buttonBg(colors.surfaceElevated, colors.cardStroke)
            setOnClickListener { onSecondary() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(ctx, 8)
        })
    }
    footer.addView(text(ctx, label.uppercase(), 12f, colors.onAccent(), true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(ctx, 44)
        isClickable = true
        isFocusable = true
        setPadding(dp(ctx, 18), dp(ctx, 9), dp(ctx, 18), dp(ctx, 9))
        background = buttonBg(colors.accent, Color.TRANSPARENT)
        setOnClickListener { onClick() }
    })
    root.addView(footer)
}

internal fun updateShellHeaderBadge(root: View?, value: String) {
    val badge = root?.findViewWithTag<TextView>("shell.header-badge") ?: return
    badge.text = value
}

internal fun applySwitchTintCompat(sw: Switch, on: Boolean, colors: Palette) {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
        sw.thumbTintList = ColorStateList.valueOf(if (on) colors.accent else colors.secondary)
        sw.trackTintList = ColorStateList.valueOf(withAlpha(if (on) colors.accent else colors.secondary, 90))
    }
}

internal fun cappedMenuHeight(
    ctx: Context,
    preferredMaxDp: Int,
    contentEstimateDp: Int? = null,
    chromeReserveDp: Int = 280,
): Int {
    val screenH = ctx.resources.displayMetrics.heightPixels
    val minListPx = minOf(dp(ctx, 120), (screenH * 0.28f).toInt().coerceAtLeast(dp(ctx, 72)))
    val available = (screenH - dp(ctx, chromeReserveDp)).coerceAtLeast(minListPx)
    val maxPx = minOf(dp(ctx, preferredMaxDp), available)
    return if (contentEstimateDp != null) minOf(maxPx, dp(ctx, contentEstimateDp)) else maxPx
}

internal fun window(dialog: AlertDialog, ctx: Context) {
    dialog.show()
    // These settings screens have explicit Back/Cancel controls. Avoid accidental outside taps
    // dismissing an in-progress edit or silently navigating to its parent screen.
    dialog.setCanceledOnTouchOutside(false)
    dialog.window?.let { window ->
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.setLayout(minOf(dp(ctx, 560), ctx.resources.displayMetrics.widthPixels - dp(ctx, 24)), ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}

/**
 * A background settings task can outlive its dialog. Hide lets the user leave that flow;
 * completion callbacks must then report via a toast instead of reopening a screen.
 */
internal fun progress(
    ctx: Context,
    title: String,
    message: String,
    onHide: () -> Unit,
): AlertDialog {
    val dialog = AlertDialog.Builder(ctx)
        .setTitle(title)
        .setMessage(message)
        .setNegativeButton("Hide") { _, _ -> onHide() }
        .create()
    dialog.setOnCancelListener { onHide() }
    window(dialog, ctx)
    return dialog
}

internal fun palette(ctx: Context): Palette {
    val background = color(ctx, android.R.attr.colorBackground, Color.rgb(246, 247, 249))
    val primary = color(ctx, android.R.attr.textColorPrimary, Color.rgb(24, 26, 31))
    val secondary = color(ctx, android.R.attr.textColorSecondary, Color.rgb(104, 108, 118))
    // CloudStream skins frequently expose app-level attributes rather than Android's legacy accent.
    val accent = namedThemeColor(ctx, "colorAccent")
        ?: namedThemeColor(ctx, "colorPrimary")
        ?: color(ctx, android.R.attr.colorAccent, Color.rgb(59, 118, 246))
    val statusColors = StatusColors.forBackground(background)
    return Palette(
        background, primary, secondary, accent, withAlpha(secondary, 54), withAlpha(accent, 42),
        danger = statusColors.danger, success = statusColors.success, warning = statusColors.warning,
    )
}

internal data class Palette(
    val background: Int,
    val primary: Int,
    val secondary: Int,
    val accent: Int,
    val outline: Int,
    val ripple: Int,
    /** Destructive actions and failing status. Not taken from the theme, so it stays recognizable. */
    val danger: Int = StatusColors.LIGHT.danger,
    /** Healthy status. */
    val success: Int = StatusColors.LIGHT.success,
    /** Slow or needs-attention status. */
    val warning: Int = StatusColors.LIGHT.warning,
) {
    val isDark: Boolean
        get() = StatusColors.isDark(background)

    val isAmoled: Boolean
        get() = ((background shr 16) and 0xff) <= 8 &&
            ((background shr 8) and 0xff) <= 8 &&
            (background and 0xff) <= 8

    val surface: Int
        get() = when {
            isAmoled -> 0xff0f1116.toInt()
            isDark -> blendColor(background, Color.WHITE, 0.06f)
            else -> blendColor(background, Color.WHITE, 0.85f)
        }

    val surfaceElevated: Int
        get() = when {
            isAmoled -> 0xff181b22.toInt()
            isDark -> blendColor(surface, Color.WHITE, 0.055f)
            else -> blendColor(background, secondary, 0.07f)
        }

    val surfaceTinted: Int
        get() = withAlpha(accent, if (isDark) 30 else 18)

    val cardStroke: Int
        get() = when {
            isAmoled -> withAlpha(primary, 48)
            isDark -> withAlpha(primary, 32)
            else -> withAlpha(secondary, 36)
        }

    val dangerContainer: Int
        get() = withAlpha(danger, if (isDark) 32 else 18)

    val successContainer: Int
        get() = withAlpha(success, if (isDark) 32 else 18)

    val warningContainer: Int
        get() = withAlpha(warning, if (isDark) 34 else 20)

    fun onAccent(): Int = if (StatusColors.isDark(accent)) Color.WHITE else 0xff111318.toInt()
}

/**
 * Fixed status colors chosen for readable contrast on light and dark backgrounds. CloudStream
 * skins do not expose semantic status colors, so these are not read from the theme.
 */
internal data class StatusColors(val danger: Int, val success: Int, val warning: Int) {
    companion object {
        val LIGHT = StatusColors(0xffd32f2f.toInt(), 0xff2e7d32.toInt(), 0xffb26a00.toInt())
        val DARK = StatusColors(0xffff8a80.toInt(), 0xff81c784.toInt(), 0xffffb74d.toInt())

        /**
         * Perceived luminance below the midpoint counts as a dark background. Whole-number math
         * avoids floating-point error: the three weights sum to exactly 1000, so mid-gray
         * (128, 128, 128) is exactly on the boundary and counts as light.
         */
        fun isDark(background: Int): Boolean {
            val red = (background shr 16) and 0xff
            val green = (background shr 8) and 0xff
            val blue = background and 0xff
            return (299 * red + 587 * green + 114 * blue) < 128_000
        }

        fun forBackground(background: Int): StatusColors = if (isDark(background)) DARK else LIGHT
    }
}

private fun namedThemeColor(ctx: Context, name: String): Int? {
    val attribute = ctx.resources.getIdentifier(name, "attr", ctx.packageName)
        .takeIf { it != 0 } ?: return null
    val value = TypedValue()
    if (!ctx.theme.resolveAttribute(attribute, value, true)) return null
    if (value.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) return value.data
    if (value.resourceId != 0) {
        return runCatching { ctx.resources.getColor(value.resourceId) }.getOrNull()
    }
    return null
}

internal fun searchBox(
    ctx: Context,
    hint: String,
    colors: Palette,
    onQueryChanged: (String) -> Unit,
): EditText = EditText(ctx).apply {
    this.hint = hint
    textSize = 14f
    setTextColor(colors.primary)
    setHintTextColor(colors.secondary)
    setSingleLine(true)
    inputType = InputType.TYPE_CLASS_TEXT
    setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
    background = cardDrawable(ctx, colors.surface, colors.cardStroke, 12)
    tag = "settings.search"
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            onQueryChanged(s?.toString().orEmpty())
        }
        override fun afterTextChanged(s: Editable?) = Unit
    })
}

/** Modern pill search bar wrapping a standard [searchBox] with a leading search icon and 1-tap clear button. */
internal fun searchBarWithClear(
    ctx: Context,
    hint: String,
    colors: Palette,
    initialQuery: String = "",
    onQueryChanged: (String) -> Unit,
): Pair<LinearLayout, EditText> {
    lateinit var clearBtn: View
    lateinit var input: EditText
    input = searchBox(ctx, hint, colors) { query ->
        clearBtn.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        onQueryChanged(query)
    }.apply {
        background = null
        setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6))
    }
    clearBtn = iconButton(ctx, colors, SettingsIcons.CLOSE, "Clear search", colors.secondary, Color.TRANSPARENT, 36) {
        input.setText("")
        input.requestFocus()
    }.apply {
        visibility = if (initialQuery.isEmpty()) View.GONE else View.VISIBLE
    }
    val container = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(ctx, 46)
        setPadding(dp(ctx, 12), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2))
        background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
        addView(ImageView(ctx).apply {
            setImageDrawable(IconDrawable(SettingsIcons.SEARCH, colors.secondary))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)).apply {
            marginEnd = dp(ctx, 6)
        })
        addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(clearBtn, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)))
    }
    if (initialQuery.isNotBlank()) {
        input.setText(initialQuery)
        clearBtn.visibility = View.VISIBLE
    }
    return container to input
}

private data class SettingsScreenEntry(
    val key: String,
    var root: View,
    var onBack: (() -> Unit)?,
    var scrollY: Int = 0,
    var searchText: String = "",
)

/**
 * Owns one visible settings dialog. Navigating swaps its content and keeps a small in-memory
 * back stack, so moving between menus no longer dismisses and recreates Android dialogs.
 */
/**
 * Outer fallback ScrollView that yields vertical drags to any scrollable inner ScrollView under the
 * pointer so nested settings lists never lock up or refuse to scroll.
 */
private class NonStealingOuterScrollView(ctx: Context) : ScrollView(ctx) {
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downY = 0f
    private var activeInnerScroll: ScrollView? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.y
                activeInnerScroll = findScrollableChildAt(this, ev.x, ev.y)
                super.onInterceptTouchEvent(ev)
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                val inner = activeInnerScroll
                if (inner != null && inner.isAttachedToWindow) {
                    val dy = ev.y - downY
                    if (abs(dy) < touchSlop) return false
                    if (dy < 0f && inner.canScrollVertically(1)) return false
                    if (dy > 0f && inner.canScrollVertically(-1)) return false
                }
                return super.onInterceptTouchEvent(ev)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeInnerScroll = null
                return super.onInterceptTouchEvent(ev)
            }
            else -> return super.onInterceptTouchEvent(ev)
        }
    }

    private fun findScrollableChildAt(group: ViewGroup, x: Float, y: Float): ScrollView? {
        for (i in group.childCount - 1 downTo 0) {
            val child = group.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            val localX = x + group.scrollX - child.left
            val localY = y + group.scrollY - child.top
            if (localX < 0f || localX > child.width || localY < 0f || localY > child.height) continue
            if (child is ScrollView) {
                findScrollableChildAt(child, localX, localY)?.let { return it }
                if (child.canScrollVertically(1) || child.canScrollVertically(-1)) return child
            } else if (child is ViewGroup) {
                findScrollableChildAt(child, localX, localY)?.let { return it }
            }
        }
        return null
    }
}

internal object SettingsDialogHost {
    private val stack = mutableListOf<SettingsScreenEntry>()
    private var nextMenuSearch: String? = null

    fun setNextMenuSearch(query: String) { nextMenuSearch = query }
    fun consumeNextMenuSearch(): String = nextMenuSearch.orEmpty().also { nextMenuSearch = null }
    private var dialog: Dialog? = null
    private var container: FrameLayout? = null
    private var appContext: Context? = null
    private var configCallbacks: ComponentCallbacks? = null

    internal fun currentScreenRoot(): View? = stack.lastOrNull()?.root

    private fun applyDialogWindowLayout(hostDialog: Dialog, ctx: Context) {
        hostDialog.window?.let { window ->
            window.setBackgroundDrawableResource(android.R.color.transparent)
            val density = ctx.resources.displayMetrics.density
            val screenW = ctx.resources.displayMetrics.widthPixels
            val isPhone = screenW < (640 * density + 0.5f).toInt()
            val width = if (isPhone) {
                screenW - (8 * density + 0.5f).toInt()
            } else {
                minOf(
                    (560 * density + 0.5f).toInt(),
                    screenW - (24 * density + 0.5f).toInt(),
                )
            }
            window.setLayout(width.coerceAtLeast(1), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun findScroll(root: View): ScrollView? {
        if (root is ScrollView) return root
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findScroll(root.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun findSearch(root: View): EditText? {
        if (root is EditText && root.tag == "settings.search") return root
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findSearch(root.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun findFocusedDescription(root: View): CharSequence? {
        if (root.isFocused && root.contentDescription != null) return root.contentDescription
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findFocusedDescription(root.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun findFocusedTag(root: View): Any? {
        if (root.isFocused && root.tag != null) return root.tag
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findFocusedTag(root.getChildAt(index))?.let { return it }
        }
        return null
    }

    private fun findByDescription(root: View, description: CharSequence): View? {
        if (root.contentDescription == description) return root
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findByDescription(root.getChildAt(index), description)?.let { return it }
        }
        return null
    }

    private fun findByTag(root: View, tag: Any): View? {
        if (root.tag == tag) return root
        if (root !is ViewGroup) return null
        for (index in 0 until root.childCount) {
            findByTag(root.getChildAt(index), tag)?.let { return it }
        }
        return null
    }

    /** Replace a screen's content while retaining its attached root and scroll container. */
    private fun updateInPlace(entry: SettingsScreenEntry, newRoot: View): Boolean {
        val oldRoot = entry.root as? LinearLayout ?: return false
        val replacementRoot = newRoot as? LinearLayout ?: return false
        val oldScroll = findScroll(oldRoot) ?: return false
        val newScroll = findScroll(replacementRoot) ?: return false
        val focusDescription = findFocusedDescription(oldRoot)
        val focusTag = findFocusedTag(oldRoot)
        val savedScrollY = entry.scrollY
        findSearch(replacementRoot)?.let { search ->
            if (search.text.toString() != entry.searchText) search.setText(entry.searchText)
        }

        val newContent = newScroll.getChildAt(0)
        if (newContent != null) {
            newScroll.removeView(newContent)
            oldScroll.removeAllViews()
            oldScroll.addView(newContent, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }

        val replacements = (0 until replacementRoot.childCount).map { replacementRoot.getChildAt(it) }
        oldRoot.removeAllViews()
        replacements.forEach { child ->
            val params = child.layoutParams
            replacementRoot.removeView(child)
            oldRoot.addView(if (child === newScroll) oldScroll else child, params)
        }
        oldScroll.post { oldScroll.scrollTo(0, savedScrollY.coerceAtLeast(0)) }
        if (focusTag != null || focusDescription != null) {
            oldRoot.post {
                (focusTag?.let { findByTag(oldRoot, it) }
                    ?: focusDescription?.let { findByDescription(oldRoot, it) })?.requestFocus()
            }
        }
        return true
    }

    private fun capture(entry: SettingsScreenEntry?) {
        if (entry == null) return
        entry.scrollY = findScroll(entry.root)?.scrollY ?: entry.scrollY
        entry.searchText = findSearch(entry.root)?.text?.toString().orEmpty()
    }

    private fun registerConfigCallbacks(ctx: Context) {
        if (configCallbacks != null) return
        val app = ctx.applicationContext ?: return
        val callbacks = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                val hostDialog = dialog ?: return
                if (!hostDialog.isShowing) return
                val hostCtx = container?.context ?: app
                applyDialogWindowLayout(hostDialog, hostCtx)
            }

            override fun onLowMemory() = Unit
        }
        runCatching {
            app.registerComponentCallbacks(callbacks)
            appContext = app
            configCallbacks = callbacks
        }
    }

    private fun unregisterConfigCallbacks() {
        val callbacks = configCallbacks ?: return
        runCatching { appContext?.unregisterComponentCallbacks(callbacks) }
        configCallbacks = null
        appContext = null
    }

    private fun ensureDialog(ctx: Context) {
        if (dialog?.isShowing == true && container != null) return
        val frame = FrameLayout(ctx)
        val hostDialog = Dialog(ctx)
        hostDialog.setContentView(frame)
        hostDialog.setCancelable(false)
        hostDialog.setCanceledOnTouchOutside(false)
        hostDialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_BACK) false
            else {
                if (event.action == KeyEvent.ACTION_UP) back()
                true
            }
        }
        dialog = hostDialog
        container = frame
        registerConfigCallbacks(ctx)
    }

    private fun render(ctx: Context) {
        val entry = stack.lastOrNull() ?: return
        ensureDialog(ctx)
        val frame = container ?: return
        frame.removeAllViews()
        entry.root.parent?.let { parent ->
            (parent as? ViewGroup)?.removeView(entry.root)
        }
        // Fallback outer scroll guarantees footers stay reachable on compact landscape viewports
        // without stealing vertical drag gestures from inner ScrollViews (nested scrolling fix).
        val outerScroll = NonStealingOuterScrollView(ctx).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            tag = "settings.outer-scroll"
            addView(entry.root, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        frame.addView(outerScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        findSearch(entry.root)?.let { search ->
            if (search.text.toString() != entry.searchText) search.setText(entry.searchText)
        }
        findScroll(entry.root)?.let { scroll ->
            scroll.post { scroll.scrollTo(0, entry.scrollY.coerceAtLeast(0)) }
        }
        val hostDialog = dialog
        if (hostDialog != null) {
            if (!hostDialog.isShowing) hostDialog.show()
            applyDialogWindowLayout(hostDialog, ctx)
        }
    }

    fun show(ctx: Context, key: String, root: View, onBack: (() -> Unit)? = null) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            settingsMainHandler.post { show(ctx, key, root, onBack) }
            return
        }
        val requestedSearch = findSearch(root)?.text?.toString().orEmpty()
        val existingIndex = stack.indexOfLast { it.key == key }
        if (existingIndex >= 0) {
            val existing = stack[existingIndex]
            capture(existing)
            if (requestedSearch.isNotBlank() && requestedSearch != existing.searchText) {
                existing.searchText = requestedSearch
                existing.scrollY = 0
            }
            val canUpdateInPlace = existingIndex == stack.lastIndex &&
                existing.root !== root && updateInPlace(existing, root)
            if (!canUpdateInPlace) existing.root = root
            existing.onBack = onBack
            while (stack.size > existingIndex + 1) stack.removeAt(stack.lastIndex)
            if (canUpdateInPlace) return
        } else {
            capture(stack.lastOrNull())
            val entry = SettingsScreenEntry(key, root, onBack)
            entry.searchText = requestedSearch
            stack += entry
        }
        render(ctx)
    }

    fun back() {
        if (stack.size > 1) {
            capture(stack.lastOrNull())
            stack.removeAt(stack.lastIndex)
            // A screen's context is stable for one plugin settings session.
            val ctx = container?.context ?: return
            render(ctx)
            return
        }
        val callback = stack.lastOrNull()?.onBack
        if (callback != null) callback() else dismiss()
    }

    fun dismiss() {
        unregisterConfigCallbacks()
        dialog?.dismiss()
        dialog = null
        container = null
        nextMenuSearch = null
        stack.clear()
    }

    fun isCurrent(key: String): Boolean =
        dialog?.isShowing == true && stack.lastOrNull()?.key == key
}

/** Preferred typed menu API. Existing screens can migrate without changing the shared renderer. */
internal fun settingMenu(
    ctx: Context,
    title: String,
    items: List<SettingItem>,
    back: (() -> Unit)?,
    description: String? = null,
    screenKey: String? = null,
    forceSearch: Boolean = false,
    globalSearchItems: List<SettingItem> = emptyList(),
    showRefreshNotice: Boolean = false,
    helpAction: (() -> Unit)? = null,
    eyebrow: String = "ADDENSION  /  SETTINGS",
    headerBadge: String? = null,
    categories: List<String> = emptyList(),
    heroView: View? = null,
    footerActionLabel: String? = null,
    onFooterAction: (() -> Unit)? = null,
) {
    val colors = palette(ctx)
    val root = shell(
        ctx = ctx,
        title = title,
        description = description ?: "Choose an item to manage this section.",
        helpAction = helpAction,
        backAction = back,
        eyebrow = eyebrow,
        headerBadge = headerBadge,
    )
    if (showRefreshNotice) HomeRefreshNotice.addTo(ctx, root)
    val list = vertical(ctx)
    val scroll = ScrollView(ctx).apply {
        isFillViewport = false
        tag = "settings.scroll"
        addView(list, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
    }

    fun makeRow(item: SettingItem): View {
        val isOverview = item.section == "Overview"
        val titleColor = if (item.danger) colors.danger else colors.primary
        val summaryColor = if (item.danger) withAlpha(colors.danger, 215) else colors.secondary
        val body = vertical(ctx).apply {
            addView(text(ctx, item.title, 14f, titleColor, true))
            if (!item.summary.isNullOrBlank()) {
                addView(text(ctx, item.summary, 11.5f, summaryColor).apply {
                    setPadding(0, dp(ctx, 2), 0, 0)
                })
            }
        }
        lateinit var row: LinearLayout
        row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                dp(ctx, 12),
                dp(ctx, if (isOverview) 12 else 10),
                dp(ctx, 10),
                dp(ctx, if (isOverview) 12 else 10),
            )
            val normalBackground = when {
                isOverview -> RippleDrawable(
                    ColorStateList.valueOf(colors.ripple),
                    cardDrawable(ctx, colors.surfaceTinted, withAlpha(colors.accent, 75), 14),
                    null,
                )
                item.danger -> RippleDrawable(
                    ColorStateList.valueOf(withAlpha(colors.danger, 40)),
                    cardDrawable(ctx, colors.dangerContainer, Color.TRANSPARENT, 12),
                    null,
                )
                else -> RippleDrawable(
                    ColorStateList.valueOf(colors.ripple),
                    cardDrawable(ctx, Color.TRANSPARENT, Color.TRANSPARENT, 12),
                    null,
                )
            }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, 12).apply {
                    setStroke(dp(ctx, 2), colors.accent)
                })
                addState(intArrayOf(), normalBackground)
            }
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = false
            contentDescription = buildString {
                append(item.title)
                item.valueLabel?.let { append(", ").append(it) }
                if (item.type == SettingItemType.Switch) append(if (item.checked == true) ", on" else ", off")
                if (item.type == SettingItemType.InlineChoice) {
                    item.choiceLabels.getOrNull(item.selectedChoice)?.let { append(", ").append(it) }
                }
            }
            minimumHeight = dp(ctx, if (isOverview) 68 else 52)
            item.icon?.let { iconName ->
                val tone = if (item.danger) StatusTone.Danger else item.badgeTone
                iconTile(ctx, colors, iconName, tone, sizeDp = 36, iconInsetDp = 8)?.let { tile ->
                    addView(tile, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)).apply {
                        marginEnd = dp(ctx, 12)
                    })
                }
            }
            addView(body, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            when (item.type) {
                SettingItemType.Switch -> {
                    val switchView = Switch(ctx).apply {
                        isChecked = item.checked ?: false
                        isClickable = true
                        isFocusable = true
                        applySwitchTintCompat(this, isChecked, colors)
                        contentDescription = "${item.title}, ${if (isChecked) "on" else "off"}"
                        setOnCheckedChangeListener { _, checked ->
                            applySwitchTintCompat(this, checked, colors)
                            contentDescription = "${item.title}, ${if (checked) "on" else "off"}"
                            row.contentDescription = "${item.title}, ${if (checked) "on" else "off"}"
                            val onToggle = item.onToggle
                            if (onToggle != null) onToggle(checked) else item.onClick?.invoke()
                        }
                    }
                    if (item.onClick != null && item.onToggle != null) {
                        addView(chevronView(ctx, colors).apply {
                            contentDescription = "Open ${item.title} options"
                            setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 6), dp(ctx, 8))
                            setOnClickListener { item.onClick.invoke() }
                        }, LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 34)))
                    }
                    addView(switchView, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = dp(ctx, 6) })
                    setOnClickListener {
                        if (item.onToggle != null) switchView.toggle() else item.onClick?.invoke()
                    }
                }
                SettingItemType.Value -> {
                    if (!item.valueLabel.isNullOrBlank()) {
                        val badgeTone = if (item.danger) StatusTone.Danger else item.badgeTone
                        addView(statusBadge(ctx, colors, item.valueLabel, badgeTone), LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            marginStart = dp(ctx, 8)
                            if (item.onClick != null) marginEnd = dp(ctx, 4)
                        })
                    }
                    if (item.onClick != null) {
                        addView(chevronView(ctx, colors, if (item.danger) colors.danger else colors.secondary),
                            LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)).apply { marginStart = dp(ctx, 2) })
                        setOnClickListener { item.onClick.invoke() }
                    } else {
                        isClickable = false
                    }
                }
                SettingItemType.Navigate -> {
                    if (!item.valueLabel.isNullOrBlank()) {
                        val badgeTone = if (item.danger) StatusTone.Danger else item.badgeTone
                        addView(statusBadge(ctx, colors, item.valueLabel, badgeTone), LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            marginStart = dp(ctx, 8)
                            marginEnd = dp(ctx, 4)
                        })
                    }
                    addView(chevronView(ctx, colors, if (item.danger) colors.danger else colors.secondary),
                        LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)).apply { marginStart = dp(ctx, 4) })
                    setOnClickListener { item.onClick?.invoke() }
                }
                SettingItemType.InlineChoice -> {
                    removeView(body)
                    orientation = LinearLayout.VERTICAL
                    addView(body, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ))
                    val choices = segmentedControl(
                        ctx,
                        colors,
                        item.choiceLabels,
                        item.selectedChoice,
                    ) { index -> item.onChoice?.invoke(index) }
                    addView(choices, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(ctx, 8) })
                    setOnClickListener(null)
                }
            }
        }
        return row
    }

    val rowViews = items.map { item -> makeRow(item) to item }
    val builtGlobalRows = arrayOfNulls<View>(globalSearchItems.size)
    var activeCategory = categories.firstOrNull() ?: "All"
    var currentQuery = ""
    val categoryButtons = linkedMapOf<String, TextView>()
    var categoryStrip: HorizontalScrollView? = null

    fun refreshCategoryStyles() {
        categoryButtons.forEach { (cat, chip) ->
            val selected = cat == activeCategory
            chip.setTextColor(if (selected) colors.onAccent() else colors.secondary)
            chip.setTypeface(chip.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
            chip.contentDescription = if (selected) "$cat tab, selected" else "$cat tab"
            chip.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, 999).apply {
                    setStroke(dp(ctx, 2), colors.accent)
                })
                addState(
                    intArrayOf(),
                    cardDrawable(
                        ctx,
                        if (selected) colors.accent else colors.surface,
                        if (selected) Color.TRANSPARENT else colors.cardStroke,
                        999,
                    ),
                )
            }
        }
    }

    fun matchesSearch(item: SettingItem, query: String): Boolean {
        val keywords = item.searchKeywords.ifEmpty { listOfNotNull(item.title, item.summary, item.valueLabel) }
        return keywords.any { it.contains(query, ignoreCase = true) }
    }

    fun render(filter: String = currentQuery) {
        currentQuery = filter
        list.removeAllViews()
        val searching = filter.isNotBlank()
        categoryStrip?.visibility = if (searching) View.GONE else View.VISIBLE

        val matchingLocal = when {
            searching -> rowViews.filter { (_, item) -> matchesSearch(item, filter) }
            categories.isNotEmpty() && activeCategory != "All" -> rowViews.filter { (_, item) ->
                (item.category ?: item.section).equals(activeCategory, ignoreCase = true)
            }
            else -> rowViews
        }.map { (row, item) -> Triple(row, item, false) }

        val matchingGlobal = if (searching && globalSearchItems.isNotEmpty()) {
            globalSearchItems.mapIndexedNotNull { index, item ->
                if (!matchesSearch(item, filter)) null
                else {
                    val row = builtGlobalRows[index] ?: makeRow(item).also { builtGlobalRows[index] = it }
                    Triple(row, item, true)
                }
            }
        } else emptyList()

        val matching = matchingLocal + matchingGlobal

        if (!searching && heroView != null && (categories.isEmpty() || activeCategory == "All")) {
            (heroView.parent as? ViewGroup)?.removeView(heroView)
            list.addView(heroView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(ctx, 8) })
        }

        if (matching.isEmpty()) {
            val emptyCard = settingsCard(ctx, colors).apply {
                setPadding(dp(ctx, 16), dp(ctx, 20), dp(ctx, 16), dp(ctx, 20))
                gravity = Gravity.CENTER
                addView(text(ctx, "No matching settings", 14f, colors.primary, true).apply { gravity = Gravity.CENTER })
                addView(text(ctx, "Try a different keyword or clear the search.", 12f, colors.secondary).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(ctx, 4), 0, 0)
                })
            }
            list.addView(emptyCard, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            return
        }

        var currentSection: String? = null
        var currentCard: LinearLayout? = null

        matching.forEach { (row, item, isGlobal) ->
            (row.parent as? ViewGroup)?.removeView(row)
            val section = if (isGlobal) "MATCHING SETTINGS" else item.section
            if (section == "Overview" && !searching) {
                currentCard = null
                currentSection = null
                list.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(ctx, 6) })
                return@forEach
            }

            if (currentCard == null || section != currentSection) {
                currentSection = section
                if (!section.isNullOrBlank() && section != "Overview") {
                    list.addView(text(
                        ctx,
                        section.uppercase(),
                        10.5f,
                        if (section.contains("danger", true)) colors.danger else colors.accent,
                        true,
                    ).apply {
                        letterSpacing = 0.09f
                        setPadding(dp(ctx, 4), dp(ctx, if (list.childCount == 0) 2 else 10), 0, dp(ctx, 5))
                    })
                }
                currentCard = settingsCard(ctx, colors).also { card ->
                    list.addView(card, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (section.isNullOrBlank()) topMargin = dp(ctx, 2)
                        bottomMargin = dp(ctx, 6)
                    })
                }
            }

            val targetCard = currentCard!!
            if (targetCard.childCount > 0) {
                targetCard.addView(View(ctx).apply {
                    setBackgroundColor(colors.cardStroke)
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(ctx, 1),
                ).apply {
                    leftMargin = dp(ctx, 12)
                    rightMargin = dp(ctx, 12)
                })
            }
            targetCard.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
    }

    val initialSearch = SettingsDialogHost.consumeNextMenuSearch()
    val showSearch = forceSearch || items.size >= 8 || globalSearchItems.isNotEmpty()
    if (showSearch) {
        val (searchBar, _) = searchBarWithClear(ctx, "Search settings", colors, initialSearch) { query ->
            render(query)
        }
        root.addView(searchBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })
    }

    if (categories.isNotEmpty()) {
        val chipRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        categories.forEachIndexed { idx, cat ->
            val chip = text(ctx, cat, 11.5f, colors.secondary).apply {
                gravity = Gravity.CENTER
                minHeight = dp(ctx, 34)
                isClickable = true
                isFocusable = true
                setPadding(dp(ctx, 9), dp(ctx, 5), dp(ctx, 9), dp(ctx, 5))
                setOnClickListener {
                    activeCategory = cat
                    refreshCategoryStyles()
                    render(currentQuery)
                    scroll.post { scroll.scrollTo(0, 0) }
                }
            }
            categoryButtons[cat] = chip
            chipRow.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (idx < categories.lastIndex) marginEnd = dp(ctx, 4)
            })
        }
        refreshCategoryStyles()
        categoryStrip = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        root.addView(categoryStrip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })
    }

    render(initialSearch)
    val menuChromeReserveDp = 290 +
        (if (showSearch) 64 else 0) +
        (if (categories.isNotEmpty()) 52 else 0)
    root.addView(scroll, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        cappedMenuHeight(ctx, 560, chromeReserveDp = menuChromeReserveDp),
    ))
    addFooter(
        ctx = ctx,
        root = root,
        label = if (back != null) "Back" else "Close",
        onClick = { if (back != null) back() else SettingsDialogHost.dismiss() },
        secondaryLabel = footerActionLabel,
        onSecondary = onFooterAction,
    )
    SettingsDialogHost.show(ctx, screenKey ?: "menu:$title", root, back)
}

internal fun prompt(
    ctx: Context, title: String, message: String?, initial: String, numeric: Boolean,
    onCancel: (() -> Unit)? = null,
    showPasteButton: Boolean = false,
    validate: ((String) -> String?)? = null,
    onOk: (String) -> Unit,
) {
    val colors = palette(ctx)
    val backFn = { if (onCancel != null) onCancel() else SettingsDialogHost.back() }
    val root = shell(ctx, title, message ?: "Enter a value below.", backAction = backFn)
    val input = EditText(ctx).apply {
        setText(initial)
        textSize = 16f
        setTextColor(colors.primary)
        setHintTextColor(colors.secondary)
        if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
        setPadding(dp(ctx, 14), dp(ctx, 13), dp(ctx, 14), dp(ctx, 13))
        background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
        tag = "settings.input"
    }
    root.addView(input, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(ctx, 4) })
    val validationError = text(ctx, "", 12f, colors.danger, true).apply {
        visibility = View.GONE
        tag = "settings.validation-error"
        setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        background = cardDrawable(ctx, colors.dangerContainer, withAlpha(colors.danger, 90), 10)
    }
    root.addView(validationError, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(ctx, 6) })
    input.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            validationError.visibility = View.GONE
        }
        override fun afterTextChanged(s: Editable?) = Unit
    })
    if (showPasteButton) {
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipboardText = runCatching {
            clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim().orEmpty()
        }.getOrDefault("")
        val manifestSuggestion = clipboardText.isNotBlank() &&
            Urls.isValidAddonUrl(clipboardText) &&
            (clipboardText.startsWith("stremio://", ignoreCase = true) ||
                clipboardText.substringBefore('?').substringBefore('#').endsWith("/manifest.json", ignoreCase = true))
        val pasteLabel = if (manifestSuggestion) "Manifest link found in clipboard · Use" else "Paste from clipboard"
        root.addView(text(
            ctx,
            pasteLabel,
            12.5f,
            colors.accent,
            true,
        ).apply {
            isFocusable = true
            isClickable = true
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = if (manifestSuggestion) "Use detected addon manifest link from clipboard" else "Paste from clipboard"
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            minHeight = dp(ctx, 44)
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), cardDrawable(ctx, colors.surfaceTinted, colors.accent, 12).apply {
                    setStroke(dp(ctx, 2), colors.accent)
                })
                addState(intArrayOf(), ripple(ctx, colors.surfaceTinted, colors, 12))
            }
            setOnClickListener {
                val pasted = if (manifestSuggestion) clipboardText else runCatching {
                    clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                }.getOrDefault("")
                if (pasted.isNotBlank()) input.setText(pasted) else toast(ctx, "Clipboard is empty.")
            }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(ctx, 8) })
    }
    addFooter(ctx, root, "Save", {
        val value = input.text.toString().trim()
        val error = validate?.invoke(value)
        if (error != null) {
            validationError.text = error
            validationError.visibility = View.VISIBLE
            input.requestFocus()
        } else onOk(value)
    }, "Cancel", backFn)
    SettingsDialogHost.show(ctx, "prompt:$title", root, onCancel)
    input.requestFocus()
    input.post {
        input.setSelection(input.text.length)
        val manager = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        manager?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }
}

internal fun confirm(
    ctx: Context,
    title: String,
    message: String,
    onCancel: (() -> Unit)? = null,
    onYes: () -> Unit,
) {
    val backFn = { if (onCancel != null) onCancel() else SettingsDialogHost.back() }
    val root = shell(ctx, title, message, backAction = backFn)
    addFooter(ctx, root, "Continue", onYes, "Cancel", backFn)
    SettingsDialogHost.show(ctx, "confirm:$title", root, onCancel)
}

internal fun choose(
    ctx: Context,
    title: String,
    labels: List<String>,
    checked: Int,
    onCancel: (() -> Unit)? = null,
    onPick: (Int) -> Unit,
) {
    val items = labels.mapIndexed { index, label ->
        val selected = index == checked
        SettingItem(
            title = label,
            type = SettingItemType.Value,
            valueLabel = if (selected) "Selected" else null,
            badgeTone = if (selected) StatusTone.Success else StatusTone.Neutral,
            icon = if (selected) "check" else null,
            onClick = { onPick(index) },
            searchKeywords = listOf(label),
        )
    }
    settingMenu(ctx, title, items, onCancel, "Select one option. Your choice is saved immediately.")
}

internal fun multi(
    ctx: Context,
    title: String,
    labels: List<String>,
    initial: List<Boolean>,
    description: String = "Select all options that should remain enabled.",
    onCancel: (() -> Unit)? = null,
    onSave: (List<Boolean>) -> Unit,
) {
    val colors = palette(ctx)
    val state = BooleanArray(labels.size) { initial.getOrElse(it) { false } }
    val backFn = { if (onCancel != null) onCancel() else SettingsDialogHost.back() }
    val root = shell(ctx, title, description, backAction = backFn)
    val list = settingsCard(ctx, colors)
    lateinit var countBadge: TextView

    fun refreshCount() {
        val count = state.count { it }
        countBadge.text = "$count of ${state.size} selected"
    }

    val checks = labels.mapIndexed { index, label ->
        val check = CheckBox(ctx).apply {
            text = label
            textSize = 14f
            setTextColor(colors.primary)
            isChecked = state[index]
            buttonTintList = ColorStateList.valueOf(colors.accent)
            setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
            minHeight = dp(ctx, 48)
            setOnCheckedChangeListener { _, checked ->
                state[index] = checked
                refreshCount()
            }
        }
        check to label
    }

    var activeQuery = ""
    fun render(query: String = activeQuery) {
        activeQuery = query
        list.removeAllViews()
        val matching = checks.filter { (_, label) -> label.contains(query, ignoreCase = true) }
        if (matching.isEmpty()) {
            list.addView(text(ctx, "No matching options.", 13f, colors.secondary).apply {
                setPadding(dp(ctx, 14), dp(ctx, 16), dp(ctx, 14), dp(ctx, 16))
            })
        } else {
            matching.forEach { (check, _) ->
                addCardRow(ctx, colors, list, check)
            }
        }
    }

    if (labels.size >= 8) {
        val (searchBar, _) = searchBarWithClear(ctx, "Search options", colors) { render(it) }
        root.addView(searchBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(ctx, 8) })
    }

    countBadge = statusBadge(ctx, colors, "", StatusTone.Accent)
    refreshCount()
    if (labels.size >= 4) {
        val utilityBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 2), 0, dp(ctx, 2), dp(ctx, 6))
            addView(countBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            addView(text(ctx, "All", 12f, colors.accent, true).apply {
                setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
                background = rounded(ctx, colors.surfaceTinted, withAlpha(colors.accent, 60))
                isFocusable = true
                setOnClickListener {
                    checks.filter { (_, label) -> activeQuery.isBlank() || label.contains(activeQuery, ignoreCase = true) }
                        .forEach { (c, _) -> c.isChecked = true }
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(ctx, 6)
            })
            addView(text(ctx, "None", 12f, colors.secondary, true).apply {
                setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
                background = rounded(ctx, colors.surfaceElevated, colors.cardStroke)
                isFocusable = true
                setOnClickListener {
                    checks.filter { (_, label) -> activeQuery.isBlank() || label.contains(activeQuery, ignoreCase = true) }
                        .forEach { (c, _) -> c.isChecked = false }
                }
            })
        }
        root.addView(utilityBar)
    }

    render()
    val scroll = ScrollView(ctx).apply {
        tag = "settings.scroll"
        addView(list, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
    }
    root.addView(scroll, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        cappedMenuHeight(ctx, 430, maxOf(72, labels.size * 54)),
    ))
    addFooter(ctx, root, "Save", { onSave(state.toList()) }, "Cancel", backFn)
    SettingsDialogHost.show(ctx, "multi:$title", root, onCancel)
}

internal fun csv(list: List<String>) = if (list.isEmpty()) "none" else list.joinToString(", ")
internal fun parseCsv(s: String) = s.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()

/** Reject invalid slash-delimited regex filters instead of silently saving rules that match nothing. */
internal fun keywordList(
    ctx: Context,
    title: String,
    description: String,
    initial: String,
    onCancel: (() -> Unit)? = null,
    onSave: (MutableList<String>) -> Unit,
) {
    prompt(
        ctx = ctx,
        title = title,
        message = description,
        initial = initial,
        numeric = false,
        onCancel = onCancel,
        validate = { value ->
            val invalid = StreamFilter.invalidRegexPatterns(parseCsv(value))
            if (invalid.isNotEmpty()) "Invalid regular expression: ${invalid.first()}." else null
        },
    ) { value ->
        onSave(parseCsv(value))
    }
}
internal fun onOff(b: Boolean) = if (b) "ON" else "OFF"
internal fun limit(n: Int, unit: String) = if (n <= 0) "off" else if (unit.isEmpty()) n.toString() else "$n $unit"
internal fun modeLabel(m: Int) = when (m) { MODE_HIDE -> "hide"; MODE_ONLY -> "only"; else -> "any" }

internal fun host(url: String) = try { URL(url).host } catch (e: Exception) { url }
