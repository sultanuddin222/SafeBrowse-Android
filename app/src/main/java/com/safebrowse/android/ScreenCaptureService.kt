package com.safebrowse.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.safebrowse.android.action.START_CAPTURE"
        const val ACTION_STOP = "com.safebrowse.android.action.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"

        private const val CHANNEL_ID = "safebrowse_capture"
        private const val ALERT_CHANNEL_ID = "safebrowse_detection_alerts"
        private const val NOTIFICATION_ID = 2001
        private const val FIRST_ALERT_NOTIFICATION_ID = 2100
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
        private const val KEY_TODAY_DATE = "today_date"
        private const val KEY_TODAY_DETECTIONS = "today_detections"
        private const val KEY_ESCALATION_WINDOW_START = "escalation_window_start"
        private const val KEY_ESCALATION_EVENT_COUNT = "escalation_event_count"

        private const val SAMPLE_INTERVAL_MS = 1800L
        private const val STATUS_UPDATE_INTERVAL_MS = 10000L
        private const val NSFW_THRESHOLD = 0.65f
        private const val RESET_THRESHOLD = 0.45f
        private const val ESCALATION_WINDOW_MS = 15 * 60 * 1000L
    }

    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private lateinit var warningOverlayController: WarningOverlayController

    @Volatile private var classifier: NsfwClassifier? = null
    @Volatile private var modelError: String? = null

    private var lastSampleAt = 0L
    private var lastStatusNotificationAt = 0L
    private var frameCount = 0
    private var inAlertState = false
    private var nextAlertNotificationId = FIRST_ALERT_NOTIFICATION_ID
    private var isStopping = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureSession(stopProjection = false)
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        warningOverlayController = WarningOverlayController(this)
        workerThread = HandlerThread("SafeBrowseInference").also { it.start() }
        workerHandler = Handler(workerThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCaptureSession(stopProjection = true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> startCaptureSession(intent)
            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startCaptureSession(intent: Intent) {
        if (projection != null) return

        isStopping = false
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, ActivityResult.RESULT_CANCELED)
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != ActivityResult.RESULT_OK || resultData == null) {
            recordError("Screen-capture permission result was missing or cancelled.")
            stopSelf()
            return
        }

        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification("Starting local AI model…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )

            val mediaProjectionManager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mediaProjection = mediaProjectionManager.getMediaProjection(resultCode, resultData)
            projection = mediaProjection
            mediaProjection.registerCallback(projectionCallback, workerHandler)

            val metrics = resources.displayMetrics
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val densityDpi = metrics.densityDpi

            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CAPTURE_ACTIVE, true)
                .putBoolean(KEY_MODEL_READY, false)
                .putInt(KEY_FRAMES_SCANNED, 0)
                .putFloat(KEY_LAST_SCORE, 0f)
                .putString(KEY_LAST_ERROR, "")
                .putInt(KEY_LAST_FRAME_WIDTH, width)
                .putInt(KEY_LAST_FRAME_HEIGHT, height)
                .apply()

            workerHandler?.post {
                try {
                    val loaded = NsfwClassifier(applicationContext)
                    if (isStopping) {
                        loaded.close()
                    } else {
                        classifier = loaded
                        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean(KEY_MODEL_READY, true)
                            .putString(KEY_LAST_ERROR, "")
                            .apply()
                        updateCaptureNotification(
                            "AI ready. Scanning 8 screen regions locally every ~1.8 seconds."
                        )
                    }
                } catch (e: Exception) {
                    modelError = e.message ?: e.javaClass.simpleName
                    recordError("AI model failed to load: ${modelError}")
                    updateCaptureNotification("AI model unavailable. Detection is off; open SafeBrowse for details.")
                } catch (e: UnsatisfiedLinkError) {
                    modelError = e.message ?: "TensorFlow Lite runtime unavailable"
                    recordError("AI runtime failed: ${modelError}")
                    updateCaptureNotification("AI runtime unavailable. Detection is off; open SafeBrowse for details.")
                }
            }

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            imageReader = reader
            reader.setOnImageAvailableListener({ source ->
                consumeFrame(source)
            }, workerHandler)

            virtualDisplay = mediaProjection.createVirtualDisplay(
                "SafeBrowseDisplay",
                width,
                height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                workerHandler
            )
        } catch (e: Exception) {
            recordError("Could not start screen capture: ${e.message ?: e.javaClass.simpleName}")
            stopCaptureSession(stopProjection = true)
            stopSelf()
        }
    }

    private fun consumeFrame(source: ImageReader) {
        var image: Image? = null
        try {
            image = source.acquireLatestImage() ?: return

            val activeClassifier = classifier ?: return
            val now = SystemClock.elapsedRealtime()
            if (now - lastSampleAt < SAMPLE_INTERVAL_MS) return
            lastSampleAt = now

            val inferenceStartedAt = SystemClock.elapsedRealtime()
            val nsfwScore = activeClassifier.classify(image)
            val inferenceTime = SystemClock.elapsedRealtime() - inferenceStartedAt

            frameCount += 1
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_FRAMES_SCANNED, frameCount)
                .putFloat(KEY_LAST_SCORE, nsfwScore)
                .putLong(KEY_LAST_SCAN_TIME, System.currentTimeMillis())
                .putLong(KEY_LAST_INFERENCE_MS, inferenceTime)
                .putString(KEY_LAST_ERROR, "")
                .apply()

            if (nsfwScore >= NSFW_THRESHOLD && !inAlertState) {
                inAlertState = true
                showDetectionAlert(nsfwScore)
            } else if (nsfwScore < RESET_THRESHOLD) {
                inAlertState = false
            }

            val elapsedSinceStatus = SystemClock.elapsedRealtime() - lastStatusNotificationAt
            if (elapsedSinceStatus >= STATUS_UPDATE_INTERVAL_MS) {
                lastStatusNotificationAt = SystemClock.elapsedRealtime()
                updateCaptureNotification(
                    "AI scanning active • $frameCount scans • latest score ${(nsfwScore * 100).toInt()}%"
                )
            }
        } catch (e: Exception) {
            recordError("Frame scan failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            image?.close()
        }
    }

    private fun recordError(message: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_ERROR, message.take(240))
            .apply()
        updateCaptureNotification("Scanning issue: ${message.take(100)}")
    }

    /**
     * Stores only timestamps/counts for optional escalation and daily accountability.
     * No app names, URLs, screenshots, or page content are recorded.
     */
    private fun recordDetectionAndResolveSeverity(): ProtectionSeverity {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val previousDate = prefs.getString(KEY_TODAY_DATE, "")
        val todayCount = if (previousDate == today) {
            prefs.getInt(KEY_TODAY_DETECTIONS, 0) + 1
        } else 1

        var windowStart = prefs.getLong(KEY_ESCALATION_WINDOW_START, 0L)
        var eventCount = prefs.getInt(KEY_ESCALATION_EVENT_COUNT, 0)
        if (windowStart == 0L || now < windowStart || now - windowStart > ESCALATION_WINDOW_MS) {
            windowStart = now
            eventCount = 0
        }
        eventCount += 1

        val base = ProtectionSeverity.fromPreference(
            prefs.getString(KEY_PROTECTION_SEVERITY, ProtectionSeverity.LOW.name)
        )
        val extraLevels = if (prefs.getBoolean(KEY_AUTO_ESCALATE, false)) {
            (eventCount - 1).coerceAtMost(4)
        } else 0
        val resolved = ProtectionSeverity.values()[
            (base.ordinal + extraLevels).coerceAtMost(ProtectionSeverity.EXTREME.ordinal)
        ]

        prefs.edit()
            .putString(KEY_TODAY_DATE, today)
            .putInt(KEY_TODAY_DETECTIONS, todayCount)
            .putLong(KEY_ESCALATION_WINDOW_START, windowStart)
            .putInt(KEY_ESCALATION_EVENT_COUNT, eventCount)
            .apply()
        return resolved
    }

    private fun showDetectionAlert(score: Float) {
        val severity = recordDetectionAndResolveSeverity()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lockAfterExtreme = severity == ProtectionSeverity.EXTREME &&
            prefs.getBoolean(KEY_LOCK_AFTER_EXTREME, false)

        if (severity == ProtectionSeverity.LOW) {
            showDetectionNotification(score, severity, null)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            showDetectionNotification(
                score,
                severity,
                "Enable Display over other apps in SafeBrowse settings to show the popup."
            )
            return
        }

        if (severity.movesToHome) {
            // Android allows an Accessibility Service to send Home, not force-stop another app.
            SafeBrowseAccessibilityService.goHome()
        }

        warningOverlayController.show(severity) {
            if (lockAfterExtreme) SafeBrowseAccessibilityService.lockDevice()
        }
    }

    private fun showDetectionNotification(
        score: Float,
        severity: ProtectionSeverity,
        extraMessage: String?
    ) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val percent = (score * 100).toInt()
        val openIntent = PendingIntent.getActivity(
            this,
            nextAlertNotificationId,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val detail = buildString {
            append(severity.warningMessage)
            append(" Classifier score: $percent%. This is an automated estimate and can be wrong.")
            if (!extraMessage.isNullOrBlank()) append(" $extraMessage")
        }

        val notification = Notification.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("SafeBrowse • " + severity.title + " warning")
            .setContentText(detail.take(160))
            .setStyle(Notification.BigTextStyle().bigText(detail))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .build()

        manager.notify(nextAlertNotificationId, notification)
        nextAlertNotificationId =
            if (nextAlertNotificationId >= FIRST_ALERT_NOTIFICATION_ID + 50) {
                FIRST_ALERT_NOTIFICATION_ID
            } else {
                nextAlertNotificationId + 1
            }
    }

    private fun stopCaptureSession(stopProjection: Boolean) {
        if (isStopping) return
        isStopping = true
        if (::warningOverlayController.isInitialized) {
            warningOverlayController.dismissImmediately()
        }

        try {
            virtualDisplay?.release()
            virtualDisplay = null

            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
            imageReader = null

            projection?.let { current ->
                if (stopProjection) {
                    try {
                        current.unregisterCallback(projectionCallback)
                    } catch (_: Exception) {
                    }
                    current.stop()
                }
            }
            projection = null
        } finally {
            classifier?.close()
            classifier = null

            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CAPTURE_ACTIVE, false)
                .putBoolean(KEY_MODEL_READY, false)
                .apply()

            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFICATION_ID)
            stopForeground(STOP_FOREGROUND_REMOVE)

            workerThread?.quitSafely()
            workerThread = null
            workerHandler = null
        }
    }

    private fun buildNotification(message: String): Notification {
        val stopPendingIntent = createStopPendingIntent()
        val openPendingIntent = PendingIntent.getActivity(
            this,
            2003,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("SafeBrowse protection")
            .setContentText(message)
            .setContentIntent(openPendingIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_pause,
                    "Stop",
                    stopPendingIntent
                ).build()
            )
            .build()
    }

    private fun updateCaptureNotification(message: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun createStopPendingIntent(): PendingIntent {
        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        return PendingIntent.getService(
            this,
            2002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "SafeBrowse protection status",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows when local screen scanning is active"
                }
            )

            manager.createNotificationChannel(
                NotificationChannel(
                    ALERT_CHANNEL_ID,
                    "SafeBrowse detection alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts when the on-device model flags potentially explicit screen content"
                    enableVibration(true)
                }
            )
        }
    }

    override fun onDestroy() {
        if (!isStopping) {
            stopCaptureSession(stopProjection = true)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private object ActivityResult {
        const val RESULT_CANCELED = 0
        const val RESULT_OK = -1
    }
}
