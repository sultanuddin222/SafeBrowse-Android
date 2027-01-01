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
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Simple five-second acknowledgement overlay. User system navigation remains available. */
internal class WarningOverlayController(context: Context) {
    private val appContext = context.applicationContext
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var rootView: View? = null
    private var timer: Runnable? = null

    fun show(message: String) {
        handler.post {
            dismiss()
            if (!Settings.canDrawOverlays(appContext)) return@post

            val root = FrameLayout(appContext).apply {
                setBackgroundColor(0xE6100D1E.toInt())
            }
            val card = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(26), dp(28), dp(26), dp(26))
                background = GradientDrawable().apply {
                    setColor(0xFF211B38.toInt())
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), 0xFF62558D.toInt())
                }
            }

            val title = TextView(appContext).apply {
                text = "Pause for a moment"
                textSize = 23f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(16))
            }
            card.addView(title)

            val body = TextView(appContext).apply {
                text = message
                textSize = 17f
                setTextColor(0xFFF0EDF8.toInt())
                gravity = Gravity.CENTER
                setLineSpacing(dp(4).toFloat(), 1f)
            }
            card.addView(body)

            val countdown = TextView(appContext).apply {
                textSize = 16f
                setTextColor(0xFFC8C0DD.toInt())
                gravity = Gravity.CENTER
                setPadding(0, dp(22), 0, dp(12))
            }
            card.addView(countdown)

            val okay = Button(appContext).apply {
                text = "Please wait…"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                isAllCaps = false
                isEnabled = false
                stateListAnimator = null
                setTextColor(0xFFC8C0DD.toInt())
                background = appContext.rounded(0xFF3A3158.toInt(), 14)
            }
            card.addView(okay, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(54)
            ))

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
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.CENTER }

            try {
                windowManager.addView(root, params)
                rootView = root
            } catch (_: RuntimeException) {
                rootView = null
                return@post
            }

            val endAt = SystemClock.elapsedRealtime() + COUNTDOWN_MS
            val runnable = object : Runnable {
                override fun run() {
                    if (rootView !== root) return
                    val remaining = (endAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                    if (remaining > 0L) {
                        countdown.text = "You can dismiss this warning in " +
                            ((remaining + 999L) / 1000L) + " seconds"
                        handler.postDelayed(this, 250L)
                    } else {
                        countdown.text = "Take a breath, then continue mindfully."
                        okay.text = "OK"
                        okay.isEnabled = true
                        okay.setTextColor(Palette.INDIGO)
                        okay.background = appContext.rounded(Color.WHITE, 14)
                    }
                }
            }
            timer = runnable
            okay.setOnClickListener { dismiss() }
            runnable.run()
        }
    }

    fun dismiss() {
        handler.removeCallbacksAndMessages(null)
        val current = rootView
        rootView = null
        if (current != null) {
            try { windowManager.removeView(current) } catch (_: RuntimeException) {}
        }
    }

    private fun dp(value: Int): Int =
        (value * appContext.resources.displayMetrics.density).toInt()

    companion object {
        private const val COUNTDOWN_MS = 5_000L
    }
}
