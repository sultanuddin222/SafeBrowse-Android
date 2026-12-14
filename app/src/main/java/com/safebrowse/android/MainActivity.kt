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
    }

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) {
            val active = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CAPTURE_ACTIVE, false)
            if (active) {
                showCaptureStatus()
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
            text = "On-device content safety"
            textSize = 16f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(4), 0, dp(22))
        }
        page.addView(subtitle)

        val statusHeading = TextView(this).apply {
            text = "Capture test"
            textSize = 18f
            setTextColor(0xFF21166F.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        page.addView(statusHeading)

        statusText = TextView(this).apply {
            text = "Screen capture is off. Start the test to grant Android permission and begin a local capture session."
            textSize = 15f
            setTextColor(0xFF292637.toInt())
            setPadding(0, dp(10), 0, dp(20))
        }
        page.addView(statusText)

        val startButton = makeButton("Start screen-capture test")
        startButton.setOnClickListener { beginCaptureFlow() }
        page.addView(startButton, buttonParams())

        val stopButton = makeButton("Stop capture")
        stopButton.setOnClickListener { stopCapture() }
        page.addView(stopButton, buttonParams())

        val limits = TextView(this).apply {
            text = "What this test does\n\nAfter you approve Android's screen-capture prompt, SafeBrowse starts a visible foreground service and receives display frames locally in memory. The frames are immediately discarded; they are not saved or uploaded.\n\nDetection is not enabled yet\n\nThis build does not classify explicit images or video, send content alerts, or blur anything. The capture test verifies the Android screen-capture pipeline only. Some secure app surfaces may appear blank or be excluded by Android."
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
                    statusText.text = "Starting the capture service… Android will show a persistent notification while capture is active."
                } catch (e: Exception) {
                    statusText.text = "Could not start screen capture: ${e.message ?: "unknown error"}"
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
                statusText.text = "Notifications are needed to show the required ongoing capture-service notice. Enable notifications for SafeBrowse and try again."
            }
        }
    }

    private fun stopCapture() {
        val intent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_STOP
        }
        startService(intent)
        statusText.text = "Capture stop requested. Android will close the capture session and its ongoing notification."
    }

    private fun showCaptureStatus() {
        statusText.text = "Capture service is active. Display frames are being received in memory and discarded locally. Explicit-content detection and blur are not enabled in this build."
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
