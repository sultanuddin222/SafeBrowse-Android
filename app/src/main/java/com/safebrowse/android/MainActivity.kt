package com.safebrowse.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_SCREEN_CAPTURE = 4101
        private const val REQUEST_NOTIFICATIONS = 4102
        private const val PREFS_NAME = "safebrowse_state"
        private const val KEY_CAPTURE_ACTIVE = "capture_active"
        private const val KEY_MODEL_READY = "model_ready"
    }

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val active = prefs.getBoolean(KEY_CAPTURE_ACTIVE, false)
            val modelReady = prefs.getBoolean(KEY_MODEL_READY, false)
            if (active) {
                statusText.text = if (modelReady) {
                    "Protection is active. The on-device NSFW model is analysing sampled screen frames. Alerts are enabled; visual blurring is not implemented yet."
                } else {
                    "Screen capture is active, but the on-device AI model has not loaded. Detection is currently unavailable."
                }
            }
        }
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            setBackgroundColor(0xFFF7F6FC.toInt())
        }

        val title = TextView(this).apply {
            text = "SafeBrowse"
            textSize = 30f
            setTextColor(0xFF21166F.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        page.addView(title)

        val subtitle = TextView(this).apply {
            text = "Private, on-device content screening"
            textSize = 16f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(4), 0, dp(22))
        }
        page.addView(subtitle)

        val statusHeading = TextView(this).apply {
            text = "Protection status"
            textSize = 18f
            setTextColor(0xFF21166F.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        page.addView(statusHeading)

        statusText = TextView(this).apply {
            text = "Protection is off. Start protection to grant Android screen-capture permission and begin local AI scanning."
            textSize = 15f
            setTextColor(0xFF292637.toInt())
            setPadding(0, dp(10), 0, dp(20))
        }
        page.addView(statusText)

        val startButton = makeButton("Start protection and AI scanning")
        startButton.setOnClickListener { beginCaptureFlow() }
        page.addView(startButton, buttonParams())

        val stopButton = makeButton("Stop protection")
        stopButton.setOnClickListener { stopCapture() }
        page.addView(stopButton, buttonParams())

        val limits = TextView(this).apply {
            text = "How scanning works\n\nSafeBrowse samples the captured display approximately every 1.5 seconds and runs a small image-classification model locally on your phone. A high model score triggers a notification. Frames are processed in memory and discarded; they are not saved or uploaded. The model is included in the APK, so detection does not need a cloud API or model download after installation.\n\nModel limitations\n\nThis first classifier is designed mainly for pornographic imagery. It can miss explicit content, especially small images, and can flag safe content by mistake. It does not reliably identify every type of nudity, drawings, cartoons, or graphic violence. Detection is not continuous at every video frame. Blurring and selective overlays are not implemented in this version. Android may exclude secure app surfaces from screen capture."
            textSize = 14f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(20), 0, dp(12))
        }
        page.addView(limits)

        setContentView(ScrollView(this).apply { addView(page) })
    }

    private fun beginCaptureFlow() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        requestScreenCaptureConsent()
    }

    private fun requestScreenCaptureConsent() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
    }

    @Deprecated("Used to support the Android 15 target on this prototype.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQUEST_SCREEN_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                    action = ScreenCaptureService.ACTION_START
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    statusText.text = "Starting protection. The AI model is loading; watch for the updated SafeBrowse notification."
                } catch (e: Exception) {
                    statusText.text = "Could not start screen scanning: ${e.message ?: "unknown error"}"
                }
            } else {
                statusText.text = "Screen-capture permission was not granted. No screen content is accessed."
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                requestScreenCaptureConsent()
            } else {
                statusText.text = "Notifications are needed for the ongoing protection status and detection alerts. Enable notifications for SafeBrowse and try again."
            }
        }
    }

    private fun stopCapture() {
        val intent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_STOP
        }
        startService(intent)
        statusText.text = "Stop requested. SafeBrowse will close the capture session and end local AI scanning."
    }

    private fun makeButton(label: String) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
    }

    private fun buttonParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        bottomMargin = dp(10)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
