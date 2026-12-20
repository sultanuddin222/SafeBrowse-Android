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
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings

class ScreenCaptureService : Service() {

    companion object {
        const val ACTION_START = "com.safebrowse.android.action.START_CAPTURE"
        const val ACTION_STOP = "com.safebrowse.android.action.STOP_CAPTURE"
        const val ACTION_REFRESH_NOTIFICATION = "com.safebrowse.android.action.REFRESH_NOTIFICATION"
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"

        private const val CHANNEL_ID = "safebrowse_capture"
        private const val NOTIFICATION_ID = 2001
        private const val PREFS_NAME = "safebrowse_state"
        private const val KEY_CAPTURE_ACTIVE = "capture_active"
        private const val KEY_MODEL_READY = "model_ready"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_ALERT_MODE = "alert_mode"
        private const val KEY_CUSTOM_WARNING_MESSAGE = "custom_warning_message"
        private const val KEY_DETECTION_THRESHOLD = "detection_threshold"
        private const val DEFAULT_THRESHOLD = 90
        private const val MODE_POPUP = "popup"
        private const val ACTIVE_SAMPLE_INTERVAL_MS = 850L
        private const val STATIC_SAMPLE_INTERVAL_MS = 2200L
        private const val CHANGE_CHECK_INTERVAL_MS = 500L
        private const val FAST_SAMPLING_HOLD_MS = 4_000L
        private const val CONFIRMATION_WINDOW_FRAMES = 3
        private const val CONFIRMATION_REQUIRED_FRAMES = 2
        private const val SINGLE_FRAME_SCORE = 0.98f
        private const val SINGLE_FRAME_DETECTOR_CONFIDENCE = 0.80f

        private const val NOTIFICATION_COLOR = 0xFF3420AD.toInt()
        private const val LEGACY_ALERT_NOTIFICATION_ID = 2100

        @Volatile
        private var protectionRunningInProcess = false

        @Volatile
        private var lastNotifiedProtectionState: Boolean? = null

        fun isProtectionRunningInProcess(): Boolean = protectionRunningInProcess

        /**
         * A persisted "on" flag is not enough: Android may have killed the
         * non-sticky MediaProjection service with the app process. Reconcile
         * that stale flag when the app is opened in a fresh process.
         */
        fun syncProtectionStatus(context: Context) {
            if (protectionRunningInProcess) return
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getBoolean(KEY_CAPTURE_ACTIVE, false)) {
                TrackerDatabase.get(context).recordProtectionState(false)
                prefs.edit()
                    .putBoolean(KEY_CAPTURE_ACTIVE, false)
                    .putBoolean(KEY_MODEL_READY, false)
                    .putString(
                        KEY_LAST_ERROR,
                        "Android stopped the protection service. Turn protection on again to resume."
                    )
                    .apply()
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val statusNotificationVisible = manager.activeNotifications.any {
                it.id == NOTIFICATION_ID
            }
            if (lastNotifiedProtectionState != false || !statusNotificationVisible) {
                showProtectionOffNotification(context)
            }
        }

        /** Keep an OFF state visible after the foreground capture service stops. */
        fun showProtectionOffNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(LEGACY_ALERT_NOTIFICATION_ID)
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "SafeBrowse protection",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Shows whether SafeBrowse protection is on or off."
                        setShowBadge(false)
                    }
                )
            }
            val openIntent = PendingIntent.getActivity(
                context,
                2003,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setColor(NOTIFICATION_COLOR)
                .setContentTitle("Protection is OFF")
                .setContentIntent(openIntent)
                .setAutoCancel(false)
                .setOngoing(false)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build()
            lastNotifiedProtectionState = false
            try {
                manager.notify(NOTIFICATION_ID, notification)
            } catch (_: SecurityException) {
                // The user may have disabled notifications for SafeBrowse.
            }
        }
    }

    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var warningOverlayController: WarningOverlayController

    @Volatile private var classifier: NsfwClassifier? = null
    @Volatile private var detector: NsfwDetector? = null
    @Volatile private var isStopping = false
    private val frameChangeDetector = FrameChangeDetector()
    private val recentFrameMatches = java.util.ArrayDeque<Boolean>()
    private var lastSampleAt = 0L
    private var lastChangeCheckAt = 0L
    private var fastSamplingUntil = 0L
    private var alertLatched = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureSession(
                stopProjection = false,
                stopReason = "Android stopped screen capture. Turn protection on again to resume."
            )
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
            ACTION_START -> startCaptureSession(intent)
            ACTION_REFRESH_NOTIFICATION -> updateProtectionNotification()
            ACTION_STOP -> {
                if (projection == null && classifier == null) {
                    markProtectionOff("")
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    showProtectionOffNotification(this)
                    stopSelf()
                } else {
                    stopCaptureSession(stopProjection = true)
                }
            }
            else -> {
                stopCaptureSession(stopProjection = true)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCaptureSession(intent: Intent) {
        if (projection != null || isStopping) return

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != -1 || resultData == null) {
            markProtectionOff("Screen-capture permission was missing or cancelled.")
            showProtectionOffNotification(this)
            stopSelf()
            return
        }

        try {
            startForeground(
                NOTIFICATION_ID,
                buildProtectionNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )

            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val currentProjection = manager.getMediaProjection(resultCode, resultData)
            projection = currentProjection
            protectionRunningInProcess = true
            currentProjection.registerCallback(projectionCallback, workerHandler)

            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_CAPTURE_ACTIVE, true)
                .putBoolean(KEY_MODEL_READY, false)
                .putString(KEY_LAST_ERROR, "")
                .apply()
            TrackerDatabase.get(this).recordProtectionState(true)
            lastSampleAt = 0L
            lastChangeCheckAt = 0L
            fastSamplingUntil = 0L
            recentFrameMatches.clear()
            alertLatched = false
            frameChangeDetector.reset()
            updateProtectionNotification()

            val metrics = resources.displayMetrics
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val density = metrics.densityDpi

            workerHandler?.post {
                if (isStopping) return@post

                // The original TensorFlow Lite screen classifier is required.
                // YOLO is optional: its load failure must not disable the
                // classifier that users had working in v0.7.x.
                try {
                    val loadedClassifier = NsfwClassifier(applicationContext)
                    if (isStopping) {
                        loadedClassifier.close()
                        return@post
                    }
                    classifier = loadedClassifier
                } catch (e: Exception) {
                    recordError("The screen image classifier could not be loaded: " +
                        (e.message ?: e.javaClass.simpleName))
                    return@post
                } catch (e: UnsatisfiedLinkError) {
                    recordError("The TensorFlow Lite runtime is unavailable.")
                    return@post
                }

                var detectorWarning = ""
                try {
                    val loadedDetector = NsfwDetector(applicationContext)
                    if (isStopping) {
                        loadedDetector.close()
                        return@post
                    }
                    detector = loadedDetector
                } catch (e: Exception) {
                    detectorWarning = "Localized detector unavailable; using the screen classifier."
                } catch (e: UnsatisfiedLinkError) {
                    detectorWarning = "Localized detector runtime unavailable; using the screen classifier."
                }

                if (!isStopping) {
                    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(KEY_MODEL_READY, true)
                        .putString(KEY_LAST_ERROR, detectorWarning)
                        .apply()
                    updateProtectionNotification()
                }
            }

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            imageReader = reader
            reader.setOnImageAvailableListener({ source -> consumeFrame(source) }, workerHandler)

            virtualDisplay = currentProjection.createVirtualDisplay(
                "SafeBrowseDisplay",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                workerHandler
            )
        } catch (e: Exception) {
            recordError("Could not start screen scanning: " +
                (e.message ?: e.javaClass.simpleName))
            stopCaptureSession(stopProjection = true)
        }
    }

    private fun consumeFrame(source: ImageReader) {
        var image: Image? = null
        var frameBitmap: android.graphics.Bitmap? = null
        try {
            image = source.acquireLatestImage() ?: return
            if (isStopping) return

            val activeClassifier = classifier ?: return
            val activeDetector = detector
            val now = SystemClock.elapsedRealtime()

            if (now - lastChangeCheckAt >= CHANGE_CHECK_INTERVAL_MS) {
                if (frameChangeDetector.hasChanged(image)) {
                    fastSamplingUntil = now + FAST_SAMPLING_HOLD_MS
                }
                lastChangeCheckAt = now
            }

            val sampleInterval = if (now < fastSamplingUntil) {
                ACTIVE_SAMPLE_INTERVAL_MS
            } else {
                STATIC_SAMPLE_INTERVAL_MS
            }
            if (now - lastSampleAt < sampleInterval) return
            lastSampleAt = now

            frameBitmap = CapturedFrame.toBitmap(image)

            val thresholdPercent = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_DETECTION_THRESHOLD, DEFAULT_THRESHOLD)
                .coerceIn(50, 99)
            val threshold = thresholdPercent / 100f

            // Run the previously tested eight-region classifier first. A match
            // from this path is enough on its own; it is not gated by YOLO.
            val screenClassifierScore = activeClassifier.classifyScreen(frameBitmap)
            if (isStopping) return
            val screenClassifierMatch = screenClassifierScore >= threshold

            // Use YOLO as a supplemental path only when the original screen
            // classifier does not already see a match.
            val detections = if (screenClassifierMatch || activeDetector == null) {
                emptyList()
            } else {
                activeDetector.detect(frameBitmap)
            }
            val localizedAssessment = if (detections.isNotEmpty()) {
                activeClassifier.classifyCandidates(frameBitmap, detections)
            } else {
                null
            }

            if (isStopping) return

            val localizedMatch = localizedAssessment?.let {
                it.classifierScore >= threshold && it.detectorConfidence >= 0.20f
            } ?: false
            val matched = screenClassifierMatch || localizedMatch

            recentFrameMatches.addLast(matched)
            while (recentFrameMatches.size > CONFIRMATION_WINDOW_FRAMES) {
                recentFrameMatches.removeFirst()
            }

            val strongScreenMatch = screenClassifierMatch &&
                screenClassifierScore >= maxOf(threshold, SINGLE_FRAME_SCORE)
            val strongLocalizedMatch = localizedMatch &&
                (localizedAssessment?.classifierScore ?: 0f) >= maxOf(threshold, SINGLE_FRAME_SCORE) &&
                (localizedAssessment?.detectorConfidence ?: 0f) >= SINGLE_FRAME_DETECTOR_CONFIDENCE
            val matchingFrames = recentFrameMatches.count { it }

            if (!alertLatched &&
                (strongScreenMatch || strongLocalizedMatch ||
                    matchingFrames >= CONFIRMATION_REQUIRED_FRAMES)
            ) {
                alertLatched = true
                recentFrameMatches.clear()
                showDetectionAlert()
            } else if (recentFrameMatches.size >= CONFIRMATION_WINDOW_FRAMES &&
                matchingFrames == 0
            ) {
                alertLatched = false
            }
        } catch (e: Exception) {
            if (!isStopping) recordError("Frame scan failed: " +
                (e.message ?: e.javaClass.simpleName))
        } finally {
            frameBitmap?.recycle()
            image?.close()
        }
    }

    private fun showDetectionAlert() {
        // Keep the detection record locally, but never place content warnings
        // in the Android notification tray. The popup option remains available.
        TrackerDatabase.get(this).logWarning()
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = prefs.getString(KEY_ALERT_MODE, "notification") ?: "notification"
        if (mode == MODE_POPUP && Settings.canDrawOverlays(this)) {
            val custom = prefs.getString(KEY_CUSTOM_WARNING_MESSAGE, null)?.trim().orEmpty()
            val message = if (custom.isBlank()) {
                "Pause for a moment. Protect your eyes, your attention, and your values."
            } else custom
            warningOverlayController.show(message)
        }
    }

    /**
     * Shutdown is serialized on the inference worker. The classifier is closed
     * only after any in-flight classify() call and ImageReader callback finish.
     */
    private fun stopCaptureSession(
        stopProjection: Boolean,
        stopReason: String = ""
    ) {
        if (isStopping) return
        isStopping = true

        virtualDisplay?.release()
        virtualDisplay = null

        val reader = imageReader
        imageReader = null
        try { reader?.setOnImageAvailableListener(null, null) } catch (_: Exception) {}

        val projectionToStop = projection
        projection = null

        if (::warningOverlayController.isInitialized) warningOverlayController.dismiss()

        val worker = workerHandler
        val cleanup = Runnable {
            try { reader?.close() } catch (_: Exception) {}
            try { classifier?.close() } catch (_: Exception) {}
            try { detector?.close() } catch (_: Exception) {}
            classifier = null
            detector = null
            recentFrameMatches.clear()
            frameChangeDetector.reset()

            if (stopProjection) {
                projectionToStop?.let { current ->
                    try { current.unregisterCallback(projectionCallback) } catch (_: Exception) {}
                    try { current.stop() } catch (_: Exception) {}
                }
            }

            markProtectionOff(stopReason)
            workerThread?.quitSafely()
            workerThread = null
            workerHandler = null

            mainHandler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                showProtectionOffNotification(this@ScreenCaptureService)
                stopSelf()
            }
        }

        if (worker != null && workerThread?.isAlive == true) {
            worker.post(cleanup)
        } else {
            cleanup.run()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Removing the app's UI task from Recents is not an explicit request to
        // stop protection. This service is foreground and should keep scanning
        // until the user turns protection off or Android stops screen capture.
        super.onTaskRemoved(rootIntent)
    }

    private fun markProtectionOff(error: String) {
        protectionRunningInProcess = false
        TrackerDatabase.get(this).recordProtectionState(false)
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CAPTURE_ACTIVE, false)
            .putBoolean(KEY_MODEL_READY, false)
            .putString(KEY_LAST_ERROR, error.take(220))
            .apply()
    }

    private fun recordError(message: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST_ERROR, message.take(220)).apply()
        updateProtectionNotification()
    }

    private fun buildProtectionNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            2003,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setColor(NOTIFICATION_COLOR)
            .setContentTitle("Protection is ON")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun updateProtectionNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        lastNotifiedProtectionState = true
        manager.notify(NOTIFICATION_ID, buildProtectionNotification())
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(LEGACY_ALERT_NOTIFICATION_ID)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "SafeBrowse protection",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows whether SafeBrowse protection is on or off."
                    setShowBadge(false)
                }
            )
        }
    }

    override fun onDestroy() {
        if (!isStopping) stopCaptureSession(stopProjection = true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
