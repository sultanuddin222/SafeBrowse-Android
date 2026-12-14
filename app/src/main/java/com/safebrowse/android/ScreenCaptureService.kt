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

        private const val SAMPLE_INTERVAL_MS = 1500L
        private const val NSFW_THRESHOLD = 0.75f
        private const val RESET_THRESHOLD = 0.55f
    }

    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null

    @Volatile private var classifier: NsfwClassifier? = null
    @Volatile private var modelError: String? = null

    private var lastSampleAt = 0L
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

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, ActivityResult.RESULT_CANCELED)
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != ActivityResult.RESULT_OK || resultData == null) {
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

            // Load the model on the inference thread so service startup stays responsive.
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
                            .apply()
                        updateCaptureNotification(
                            "On-device AI scanning active. Frames sampled about every 1.5 seconds."
                        )
                    }
                } catch (e: Exception) {
                    modelError = e.message ?: e.javaClass.simpleName
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(KEY_MODEL_READY, false)
                        .apply()
                    updateCaptureNotification("AI model unavailable. Capture is active, detection is off.")
                } catch (e: UnsatisfiedLinkError) {
                    modelError = e.message ?: "TensorFlow Lite runtime unavailable"
                    updateCaptureNotification("AI runtime unavailable. Capture is active, detection is off.")
                }
            }

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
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

            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CAPTURE_ACTIVE, true)
                .apply()
        } catch (e: Exception) {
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
            val nsfwScore = activeClassifier.classify(image)

            if (nsfwScore >= NSFW_THRESHOLD && !inAlertState) {
                inAlertState = true
                showDetectionAlert(nsfwScore)
            } else if (nsfwScore < RESET_THRESHOLD) {
                // Re-arm only after the display has returned to a lower-risk frame.
                inAlertState = false
            }
        } catch (_: Exception) {
            // Drop a bad frame and continue scanning subsequent frames.
        } finally {
            image?.close()
        }
    }

    private fun showDetectionAlert(score: Float) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val percent = (score * 100).toInt()

        val openIntent = PendingIntent.getActivity(
            this,
            nextAlertNotificationId,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("SafeBrowse detected potentially explicit content")
            .setContentText("On-device classifier confidence: $percent%. Review the current screen.")
            .setStyle(
                Notification.BigTextStyle().bigText(
                    "SafeBrowse detected a screen frame that the on-device model classified as potentially explicit ($percent%). This is an automated estimate and can be wrong."
                )
            )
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
            .setContentTitle("SafeBrowse protection test")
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
