package com.multistremio

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout

internal fun number(
    ctx: Context,
    title: String,
    current: Int,
    description: String = "Enter a whole number. Use 0 to turn this limit off.",
    onCancel: (() -> Unit)? = null,
    onOk: (Int) -> Unit,
) {
    prompt(
        ctx = ctx,
        title = title,
        message = description,
        initial = current.toString(),
        numeric = true,
        onCancel = onCancel,
        validate = { value ->
            val parsed = value.toIntOrNull()
            when {
                value.isBlank() -> "Enter 0 or a positive whole number."
                parsed == null -> "That number is invalid or too large."
                parsed < 0 -> "Enter 0 or a positive whole number."
                else -> null
            }
        },
    ) { value ->
        val parsed = value.toIntOrNull()
        onOk((parsed ?: 0).coerceAtLeast(0))
    }
}

/** Range-checked numeric input with inline feedback; invalid values are never silently clamped. */
internal fun boundedNumber(
    ctx: Context,
    title: String,
    current: Int,
    minimum: Int,
    maximum: Int,
    description: String,
    onCancel: (() -> Unit)? = null,
    onOk: (Int) -> Unit,
) {
    val colors = palette(ctx)
    val backFn = { if (onCancel != null) onCancel() else SettingsDialogHost.back() }
    val root = shell(
        ctx = ctx,
        title = title,
        description = description,
        backAction = backFn,
        eyebrow = "ADDENSION  /  VALUE",
        headerBadge = "$minimum–$maximum",
    )
    val input = EditText(ctx).apply {
        setText(current.toString())
        textSize = 16f
        setTextColor(colors.primary)
        setHintTextColor(colors.secondary)
        inputType = InputType.TYPE_CLASS_NUMBER
        setSingleLine(true)
        setPadding(dp(ctx, 14), dp(ctx, 13), dp(ctx, 14), dp(ctx, 13))
        background = cardDrawable(ctx, colors.surface, colors.cardStroke, 14)
        selectAll()
    }
    val validation = text(ctx, "Allowed range: $minimum–$maximum.", 12f, colors.secondary, true).apply {
        setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
        background = cardDrawable(ctx, colors.surfaceElevated, colors.cardStroke, 10)
    }
    root.addView(input, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(ctx, 6) })
    root.addView(validation, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(ctx, 8) })

    fun validate(showError: Boolean): Int? {
        val value = input.text.toString().toIntOrNull()
        val valid = value != null && value in minimum..maximum
        validation.text = when {
            valid -> "Valid value."
            value != null -> "Value must be between $minimum and $maximum."
            showError -> "Enter a whole number from $minimum to $maximum."
            else -> "Allowed range: $minimum–$maximum."
        }
        val (bg, fg, stroke) = when {
            valid -> Triple(colors.successContainer, colors.success, withAlpha(colors.success, 75))
            showError || value != null -> Triple(colors.dangerContainer, colors.danger, withAlpha(colors.danger, 90))
            else -> Triple(colors.surfaceElevated, colors.secondary, colors.cardStroke)
        }
        validation.setTextColor(fg)
        validation.background = cardDrawable(ctx, bg, stroke, 10)
        return value.takeIf { valid }
    }
    input.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { validate(false) }
        override fun afterTextChanged(s: Editable?) = Unit
    })
    addFooter(ctx, root, "Save", {
        val parsed = validate(true)
        if (parsed != null) {
            val manager = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            manager?.hideSoftInputFromWindow(input.windowToken, 0)
            onOk(parsed)
        }
    }, "Cancel", backFn)
    SettingsDialogHost.show(ctx, "bounded-number:$title", root, onCancel)
    input.requestFocus()
    input.post {
        input.selectAll()
        val manager = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        manager?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }
}
