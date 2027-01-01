package com.safebrowse.android

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Shared colours and view builders, so every page uses the same look. */
internal object Palette {
    const val INDIGO = 0xFF24106D.toInt()
    const val PURPLE = 0xFF3420AD.toInt()
    const val PURPLE_TINT = 0xFFEDE9FF.toInt()
    const val GREEN = 0xFF19764B.toInt()
    const val GREEN_TINT = 0xFFDDF1E6.toInt()
    const val AMBER_TEXT = 0xFF7A4300.toInt()
    const val AMBER_TINT = 0xFFFFF0D9.toInt()
    const val TEXT_DARK = 0xFF211D32.toInt()
    const val TEXT_MUTED = 0xFF645F73.toInt()
    const val TEXT_DISABLED = 0xFFA9A4B5.toInt()
    const val SURFACE = 0xFFFFFFFF.toInt()
    const val BACKGROUND = 0xFFF5F4F9.toInt()
    const val OUTLINE = 0xFFE3E0EC.toInt()
}

internal fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

internal fun Context.rounded(color: Int, radius: Int, stroke: Int? = null, strokeWidth: Int = 1) =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(strokeWidth), stroke)
    }

internal fun Context.ripple(content: Drawable?, radius: Int, color: Int = 0x223420AD) =
    RippleDrawable(ColorStateList.valueOf(color), content, rounded(Color.WHITE, radius))

internal fun Context.label(value: String, size: Float, color: Int, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        setLineSpacing(dp(2).toFloat(), 1f)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

internal fun Context.column() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
}

internal fun Context.row() = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

internal fun Context.card() = column().apply {
    setPadding(dp(16), dp(16), dp(16), dp(16))
    background = rounded(Palette.SURFACE, 20, Palette.OUTLINE)
}

internal fun Context.divider() = View(this).apply { setBackgroundColor(Palette.OUTLINE) }

internal fun Context.actionButton(value: String, filled: Boolean = false, action: () -> Unit) =
    Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        stateListAnimator = null
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        setTextColor(if (filled) Color.WHITE else Palette.PURPLE)
        background = ripple(
            rounded(if (filled) Palette.PURPLE else Palette.PURPLE_TINT, 14),
            14,
            if (filled) 0x44FFFFFF else 0x223420AD
        )
        setOnClickListener { action() }
    }

internal fun Context.inputField(hintText: String) = EditText(this).apply {
    textSize = 16f
    setTextColor(Palette.TEXT_DARK)
    setHintTextColor(Palette.TEXT_MUTED)
    hint = hintText
    minHeight = dp(48)
    setPadding(dp(12), dp(10), dp(12), dp(10))
    background = rounded(Palette.BACKGROUND, 12, Palette.OUTLINE)
}

internal fun matchWrap(top: Int = 0) = LinearLayout.LayoutParams(
    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
).apply { topMargin = top }

internal fun weighted(weight: Float = 1f) =
    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight)
