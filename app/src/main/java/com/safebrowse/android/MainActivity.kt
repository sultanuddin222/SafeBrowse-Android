package com.safebrowse.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.RadioButton
import android.widget.RadioGroup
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
        private const val KEY_LAST_SCORE = "last_score"
        private const val KEY_FRAMES_SCANNED = "frames_scanned"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_LAST_SCAN_TIME = "last_scan_time"
        private const val KEY_LAST_INFERENCE_MS = "last_inference_ms"
        private const val KEY_LAST_FRAME_WIDTH = "last_frame_width"
        private const val KEY_LAST_FRAME_HEIGHT = "last_frame_height"
        private const val KEY_PROTECTION_SEVERITY = "protection_severity"
        private const val KEY_AUTO_ESCALATE = "auto_escalate"
        private const val KEY_LOCK_AFTER_EXTREME = "lock_after_extreme"
        private const val KEY_TODAY_DETECTIONS = "today_detections"
    }

    private lateinit var statusText: TextView
    private lateinit var severityGroup: RadioGroup
    private lateinit var autoEscalateCheck: CheckBox
    private lateinit var lockAfterExtremeCheck: CheckBox
    private lateinit var permissionStatusText: TextView
    private val severityRadioIds = mutableMapOf<ProtectionSeverity, Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) refreshStatus()
        if (::permissionStatusText.isInitialized) refreshLevelSettings()
    }

    private fun refreshStatus() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val active = prefs.getBoolean(KEY_CAPTURE_ACTIVE, false)
        val modelReady = prefs.getBoolean(KEY_MODEL_READY, false)
        val scans = prefs.getInt(KEY_FRAMES_SCANNED, 0)
        val score = (prefs.getFloat(KEY_LAST_SCORE, 0f) * 100).toInt()
        val error = prefs.getString(KEY_LAST_ERROR, "").orEmpty()
        val lastScan = prefs.getLong(KEY_LAST_SCAN_TIME, 0L)
        val inferenceMs = prefs.getLong(KEY_LAST_INFERENCE_MS, 0L)
        val width = prefs.getInt(KEY_LAST_FRAME_WIDTH, 0)
        val height = prefs.getInt(KEY_LAST_FRAME_HEIGHT, 0)

        val todayCount = prefs.getInt(KEY_TODAY_DETECTIONS, 0)
        val severity = ProtectionSeverity.fromPreference(
            prefs.getString(KEY_PROTECTION_SEVERITY, ProtectionSeverity.LOW.name)
        )

        statusText.text = when {
            active && modelReady -> buildString {
                append("Protection is active. The on-device model scans 8 overlapping screen regions about every 1.8 seconds.\n\n")
                append("Selected response: ${severity.title}\n")
                append("Detections today: $todayCount\n\n")
                append("Diagnostic details\n")
                append("Scanned frames: $scans\n")
                append("Latest NSFW score: $score%\n")
                append("Last inference: ${inferenceMs} ms\n")
                append("Capture size: ${width} × $height\n")
                if (lastScan > 0L) append("Last scan: ${java.text.DateFormat.getTimeInstance().format(java.util.Date(lastScan))}\n")
                if (error.isNotBlank()) append("\nLast issue: $error\n")
                append("\nA score below the alert threshold does not prove content is safe. This model can still miss content.")
            }
            active -> "Screen capture is active, but the on-device AI model is not ready. Detection is currently unavailable.\n\n$error"
            error.isNotBlank() -> "Protection is off. Last reported issue:\n$error"
            else -> "Protection is off. Start protection to grant Android screen-capture permission and begin local AI scanning."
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
            text = "Protection status and diagnostics"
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


        page.addView(TextView(this).apply {
            text = "Protection level"
            textSize = 18f
            setTextColor(0xFF21166F.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, dp(20), 0, dp(6))
        })

        page.addView(TextView(this).apply {
            text = "Choose how SafeBrowse responds when the on-device model flags potentially explicit content. Higher levels are more disruptive and may still be triggered by false positives."
            textSize = 14f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(4), 0, dp(8))
        })

        severityGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        ProtectionSeverity.values().forEach { severity ->
            val option = RadioButton(this).apply {
                id = ViewGroup.generateViewId()
                text = "${severity.title} — ${severity.summary}"
                textSize = 14f
                setTextColor(0xFF292637.toInt())
            }
            severityRadioIds[severity] = option.id
            severityGroup.addView(option)
        }
        severityGroup.setOnCheckedChangeListener { _, checkedId ->
            val selected = severityRadioIds.entries.firstOrNull { it.value == checkedId }?.key
            if (selected != null) {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_PROTECTION_SEVERITY, selected.name).apply()
                refreshStatus()
            }
        }
        page.addView(severityGroup)

        autoEscalateCheck = CheckBox(this).apply {
            text = "Automatically escalate after repeated detections within 15 minutes"
            textSize = 14f
            setTextColor(0xFF292637.toInt())
            setOnCheckedChangeListener { _, checked ->
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_AUTO_ESCALATE, checked).apply()
            }
        }
        page.addView(autoEscalateCheck)

        lockAfterExtremeCheck = CheckBox(this).apply {
            text = "Lock this device after an Extreme warning is acknowledged"
            textSize = 14f
            setTextColor(0xFF292637.toInt())
            setOnCheckedChangeListener { _, checked ->
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_LOCK_AFTER_EXTREME, checked).apply()
            }
        }
        page.addView(lockAfterExtremeCheck)

        page.addView(TextView(this).apply {
            text = "Popup warnings need Display over other apps permission. High, Very High, and Extreme can send the phone to Home only when the SafeBrowse Accessibility Helper is enabled. The helper does not read other apps' text or screens."
            textSize = 13f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(8), 0, dp(8))
        })

        page.addView(makeButton("Enable Display over other apps").apply {
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    startActivity(Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    ))
                }
            }
        }, buttonParams())

        page.addView(makeButton("Enable SafeBrowse Accessibility Helper").apply {
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }, buttonParams())

        permissionStatusText = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(4), 0, dp(12))
        }
        page.addView(permissionStatusText)

        val limits = TextView(this).apply {
            text = "How scanning works\n\nSafeBrowse captures the screen only after Android permission is granted. It now checks 8 overlapping regions of each sampled frame instead of shrinking the entire phone screen into one thumbnail. The highest region score is used. Processing happens on-device; frames are not saved or uploaded.\n\nKnown limitations\n\nThe model is designed mainly for pornographic imagery and can still miss explicit content or flag safe content by mistake. Video is sampled, not analysed at every frame. Small images, fast changes, secure app surfaces, and apps that restrict screen capture may be missed. Selective blurring of another app is not implemented."
            textSize = 14f
            setTextColor(0xFF514B68.toInt())
            setPadding(0, dp(20), 0, dp(12))
        }
        page.addView(limits)

        setContentView(ScrollView(this).apply { addView(page) })
        refreshLevelSettings()
    }


    private fun refreshLevelSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val selected = ProtectionSeverity.fromPreference(
            prefs.getString(KEY_PROTECTION_SEVERITY, ProtectionSeverity.LOW.name)
        )
        severityRadioIds[selected]?.let { id ->
            if (severityGroup.checkedRadioButtonId != id) severityGroup.check(id)
        }

        autoEscalateCheck.setOnCheckedChangeListener(null)
        autoEscalateCheck.isChecked = prefs.getBoolean(KEY_AUTO_ESCALATE, false)
        autoEscalateCheck.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_AUTO_ESCALATE, checked).apply()
        }

        lockAfterExtremeCheck.setOnCheckedChangeListener(null)
        lockAfterExtremeCheck.isChecked = prefs.getBoolean(KEY_LOCK_AFTER_EXTREME, false)
        lockAfterExtremeCheck.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(KEY_LOCK_AFTER_EXTREME, checked).apply()
        }

        val overlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        val accessibility = SafeBrowseAccessibilityService.isEnabled(this)
        permissionStatusText.text =
            "Display over other apps: ${if (overlay) "Enabled" else "Not enabled"}\\n" +
            "Accessibility Helper: ${if (accessibility) "Enabled" else "Not enabled"}"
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
                    statusText.text = "Starting protection. The AI model is loading; the status notification will change when scanning is ready."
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
