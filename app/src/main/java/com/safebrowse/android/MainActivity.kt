package com.safebrowse.android

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_SCREEN_CAPTURE = 4101
        private const val REQUEST_NOTIFICATIONS = 4102
        private const val CHANNEL_ID = "safebrowse_status"
        private const val NOTIFICATION_ID = 1
    }

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
        buildScreen()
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
            text = "Current build status"
            textSize = 18f
            setTextColor(0xFF21166F.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        page.addView(statusHeading)

        statusText = TextView(this).apply {
            text = "This is the initial installation and permissions test build. Explicit-content image/video detection is not active yet."
            textSize = 15f
            setTextColor(0xFF292637.toInt())
            setPadding(0, dp(10), 0, dp(20))
        }
        page.addView(statusText)

        val captureButton = makeButton("Test screen-capture permission")
        captureButton.setOnClickListener { requestScreenCaptureConsent() }
        page.addView(captureButton, buttonParams())

        val notificationButton = makeButton("Send a test notification")
        notificationButton.setOnClickListener { sendTestNotification() }
        page.addView(notificationButton, buttonParams())

        val limits = TextView(this).apply {
            text = "Important Android limitations\n\nSystem-wide scanning and selective blurring are not implemented in this build. Android requires the user to approve screen capture, shows a persistent system indicator while capture is active, and may block secure app surfaces. An overlay cannot reliably blur only an offending image inside every other app.\n\nPrivacy\n\nThis test build does not capture, store, analyse, or upload screen content or browsing history."
            textSize = 14f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(20), 0, dp(12))
        }
        page.addView(limits)

        val scroll = ScrollView(this).apply {
            addView(page)
        }
        setContentView(scroll)
    }

    private fun requestScreenCaptureConsent() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
    }

    @Deprecated("Used for compatibility with the initial prototype permission test.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SCREEN_CAPTURE) {
            statusText.text = if (resultCode == RESULT_OK && data != null) {
                "Screen-capture permission was granted. This prototype deliberately does not start capture or analyse content yet; detection is not active."
            } else {
                "Screen-capture permission was not granted. No screen content is accessed."
            }
        }
    }

    private fun sendTestNotification() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        postNotification()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            postNotification()
        } else if (requestCode == REQUEST_NOTIFICATIONS) {
            statusText.text = "Notifications are disabled. You can enable them for SafeBrowse in Android Settings."
        }
    }

    private fun postNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(this)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("SafeBrowse test notification")
            .setContentText("Local notifications are working on this device.")
            .setAutoCancel(true)
            .build()

        manager.notify(NOTIFICATION_ID, notification)
        statusText.text = "A local test notification was sent. Content detection is still not active in this prototype."
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SafeBrowse status",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Local SafeBrowse status and test notifications"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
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
