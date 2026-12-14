package com.safebrowse.android

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** User-dismissible warning overlay. Android system navigation remains available. */
internal class WarningOverlayController(context: Context) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private var rootView: View? = null
    private var ticker: Runnable? = null
    private var holdRunnable: Runnable? = null
    private var completion: (() -> Unit)? = null
    private var phase = PHASE_READY
    private var deadline = 0L
    private var ready = false

    fun show(severity: ProtectionSeverity, onDone: () -> Unit) {
        handler.post {
            removeOverlay(false)
            if (!Settings.canDrawOverlays(appContext)) return@post

            completion = onDone
            ready = false

            val root = FrameLayout(appContext).apply {
                setBackgroundColor(0xEE100D1E.toInt())
                isFocusable = true
                isFocusableInTouchMode = true
            }
            val card = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(26), dp(30), dp(26), dp(28))
                background = GradientDrawable().apply {
                    setColor(0xFF211B38.toInt())
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), 0xFF62558D.toInt())
                }
            }

            card.addView(makeText("SAFEBROWSE  •  " + severity.title.uppercase(), 13f, 0xFFC5B9FF.toInt(), true))
            val heading = when (severity) {
                ProtectionSeverity.MEDIUM -> "Pause for a moment"
                ProtectionSeverity.HIGH -> "Protect your attention"
                ProtectionSeverity.VERY_HIGH -> "Step away and reflect"
                ProtectionSeverity.EXTREME -> "Stop. Reflect. Make a choice."
                ProtectionSeverity.LOW -> "SafeBrowse alert"
            }
            val title = makeText(heading, 24f, Color.WHITE, true).apply {
                setPadding(0, dp(22), 0, dp(14))
            }
            card.addView(title)
            card.addView(makeText(severity.warningMessage, 17f, 0xFFF0EDF8.toInt(), false))

            val countdown = makeText("", 15f, 0xFFC8C0DD.toInt(), false).apply {
                setPadding(0, dp(24), 0, dp(14))
            }
            card.addView(countdown)

            val button = Button(appContext).apply {
                text = "Please wait…"
                isAllCaps = false
                textSize = 16f
                isEnabled = false
            }
            card.addView(button, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) })

            card.addView(makeText(
                "This is an automated estimate and may be wrong. Android system controls and the SafeBrowse Stop action remain available.",
                11f, 0xFFB8B1C9.toInt(), false
            ).apply { setPadding(0, dp(18), 0, 0) })

            root.addView(card, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply {
                leftMargin = dp(20)
                rightMargin = dp(20)
            })

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                dimAmount = 0.72f
            }

            try {
                windowManager.addView(root, params)
                rootView = root
            } catch (_: RuntimeException) {
                completion = null
                return@post
            }

            phase = if (severity.reflectionMillis > 0L) PHASE_REFLECTION else PHASE_READY
            deadline = SystemClock.elapsedRealtime() + severity.reflectionMillis

            if (severity.holdMillis == 0L) {
                button.setOnClickListener { if (ready) finishOverlay() }
            } else {
                button.setOnTouchListener { _, event ->
                    if (!ready) return@setOnTouchListener true
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            button.text = "Keep holding…"
                            val runnable = Runnable {
                                button.text = "Acknowledged"
                                finishOverlay()
                            }
                            holdRunnable = runnable
                            handler.postDelayed(runnable, severity.holdMillis)
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            holdRunnable?.let { handler.removeCallbacks(it) }
                            holdRunnable = null
                            if (ready) button.text = holdText(severity)
                            true
                        }
                        else -> true
                    }
                }
            }

            val timer = object : Runnable {
                override fun run() {
                    if (rootView !== root) return
                    val now = SystemClock.elapsedRealtime()
                    val remaining = (deadline - now).coerceAtLeast(0L)

                    when (phase) {
                        PHASE_REFLECTION -> if (remaining == 0L) {
                            if (severity.cooldownMillis > 0L) {
                                phase = PHASE_COOLDOWN
                                deadline = now + severity.cooldownMillis
                            } else phase = PHASE_READY
                        }
                        PHASE_COOLDOWN -> if (remaining == 0L) phase = PHASE_READY
                    }

                    when (phase) {
                        PHASE_REFLECTION -> {
                            countdown.text = "Reflection time: " + seconds(deadline - now) + " seconds"
                            button.text = "Please wait…"
                            button.isEnabled = false
                        }
                        PHASE_COOLDOWN -> {
                            countdown.text = "Cooldown: " + seconds(deadline - now) + " seconds remaining"
                            button.text = "Cooldown in progress…"
                            button.isEnabled = false
                        }
                        else -> {
                            ready = true
                            countdown.text = if (severity.holdMillis > 0L) {
                                "When ready, press and hold the button to continue."
                            } else "You can acknowledge this warning now."
                            button.text = holdText(severity)
                            button.isEnabled = true
                        }
                    }
                    if (!ready) handler.postDelayed(this, 1_000L)
                }
            }
            ticker = timer
            timer.run()
        }
    }

    fun dismissImmediately() {
        handler.post { removeOverlay(false) }
    }

    private fun finishOverlay() = removeOverlay(true)

    private fun removeOverlay(runCompletion: Boolean) {
        ticker?.let { handler.removeCallbacks(it) }
        ticker = null
        holdRunnable?.let { handler.removeCallbacks(it) }
        holdRunnable = null
        rootView?.let { view ->
            try { windowManager.removeView(view) } catch (_: RuntimeException) {}
        }
        rootView = null
        val callback = completion
        completion = null
        if (runCompletion) callback?.invoke()
    }

    private fun makeText(value: String, size: Float, color: Int, bold: Boolean) =
        TextView(appContext).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(dp(4).toFloat(), 1.05f)
        }

    private fun holdText(severity: ProtectionSeverity): String =
        if (severity.holdMillis > 0L) {
            "Hold to continue (" + (severity.holdMillis / 1000L) + "s)"
        } else "I Understand"

    private fun seconds(millis: Long): Long = (millis.coerceAtLeast(0L) + 999L) / 1000L

    private fun dp(value: Int): Int =
        (value * appContext.resources.displayMetrics.density).toInt()

    companion object {
        private const val PHASE_REFLECTION = 0
        private const val PHASE_COOLDOWN = 1
        private const val PHASE_READY = 2
    }
}
