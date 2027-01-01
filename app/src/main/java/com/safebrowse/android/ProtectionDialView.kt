package com.safebrowse.android

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import kotlin.math.min

/** The large round ON/OFF control on Home. */
internal class ProtectionDialView(context: Context) : View(context) {

    enum class State { OFF, BUSY, ON }

    var state = State.OFF
        set(value) {
            if (field == value) return
            field = value
            updatePulse()
            invalidate()
        }

    var actionText = ""
        set(value) {
            if (field == value) return
            field = value
            contentDescription = value
            invalidate()
        }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val arc = RectF()
    private var pulse = 0f
    private var animator: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updatePulse()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    private fun updatePulse() {
        val run = state != State.OFF && isAttachedToWindow
        if (run && animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1_600L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener {
                    pulse = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else if (!run) {
            animator?.cancel()
            animator = null
            pulse = 0f
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val outer = min(width, height) / 2f
        val base = if (state == State.ON) Palette.GREEN else Palette.PURPLE
        val core = outer * 0.72f

        fill.color = base
        fill.alpha = 20
        canvas.drawCircle(cx, cy, outer * (0.93f + 0.07f * pulse), fill)
        fill.alpha = 38
        canvas.drawCircle(cx, cy, outer * (0.82f + 0.03f * pulse), fill)
        fill.color = if (isPressed) darker(base) else base
        canvas.drawCircle(cx, cy, core, fill)

        // Power symbol.
        val r = core * 0.27f
        val symbolY = cy - core * 0.17f
        glyph.strokeWidth = core * 0.075f
        arc.set(cx - r, symbolY - r, cx + r, symbolY + r)
        canvas.drawArc(arc, -52f, 284f, false, glyph)
        canvas.drawLine(cx, symbolY - r * 1.25f, cx, symbolY - r * 0.1f, glyph)

        // Shrink the caption when a large system font would spill out of the circle.
        @Suppress("DEPRECATION")
        textPaint.textSize = 18f * resources.displayMetrics.scaledDensity
        val widest = core * 1.5f
        val measured = textPaint.measureText(actionText)
        if (measured > widest) textPaint.textSize *= widest / measured
        canvas.drawText(actionText, cx, cy + core * 0.45f, textPaint)
    }

    private fun darker(color: Int) = Color.rgb(
        (Color.red(color) * 0.85f).toInt(),
        (Color.green(color) * 0.85f).toInt(),
        (Color.blue(color) * 0.85f).toInt()
    )
}
