package com.safebrowse.android

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDate
import java.time.LocalTime

/**
 * Keeps the prayer reminders aligned with the Fajr/Isha windows even while
 * the SafeBrowse screen and the screen-capture service are not running.
 */
internal object PrayerReminderNotifications {
    private const val PREFS_NAME = "safebrowse_state"
    private const val KEY_PRAYER_DATE = "prayer_date"
    private const val KEY_PRAYER_FAJR = "prayer_fajr"
    private const val KEY_PRAYER_ISHA = "prayer_isha"

    private const val CHANNEL_ID = "safebrowse_prayer_reminders"
    private const val HAJAT_NOTIFICATION_ID = 2201
    private const val NIGHT_NOTIFICATION_ID = 2202
    private const val TAHAJJUD_NOTIFICATION_ID = 2203

    private const val ALARM_ACTION = "com.safebrowse.android.action.REFRESH_PRAYER_REMINDERS"
    private const val ALARM_REQUEST_CODE = 9201
    private const val REFRESH_INTERVAL_MS = 15L * 60L * 1000L

    fun refresh(context: Context, scheduleNext: Boolean = true) {
        createChannel(context)
        updatePrayerNotifications(context)
        if (scheduleNext) scheduleNextRefresh(context)
    }

    /**
     * Keep today's and tomorrow's timings cached so the alarm receiver can
     * continue evaluating prayer windows without requiring the UI to be open.
     */
    fun ensurePrayerTimesCached(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val city = prefs.getString("prayer_city", "Karachi").orEmpty()
        val country = prefs.getString("prayer_country", "Pakistan").orEmpty()
        if (city.isBlank() || country.isBlank()) return

        val today = LocalDate.now()
        if (readPrayerTimes(context, today) == null) {
            val fetchedToday = try {
                PrayerTimesRepository.fetch(city, country, today)
            } catch (_: Exception) {
                return
            }
            storePrayerTimes(prefs, today, fetchedToday, legacyCurrentDate = true)
            // Limit each background broadcast to one network request.
            return
        }

        val tomorrow = today.plusDays(1)
        if (readPrayerTimes(context, tomorrow) == null) {
            try {
                val tomorrowTimes = PrayerTimesRepository.fetch(city, country, tomorrow)
                storePrayerTimes(prefs, tomorrow, tomorrowTimes, legacyCurrentDate = false)
            } catch (_: Exception) {
                // The next alarm or a later app open can try again.
            }
        }
    }

    private fun storePrayerTimes(
        prefs: android.content.SharedPreferences,
        date: LocalDate,
        times: PrayerTimes,
        legacyCurrentDate: Boolean
    ) {
        val editor = prefs.edit()
            .putString("prayer_fajr_${date}", times.fajr.toString())
            .putString("prayer_isha_${date}", times.isha.toString())
        if (legacyCurrentDate) {
            editor.putString(KEY_PRAYER_DATE, date.toString())
                .putString(KEY_PRAYER_FAJR, times.fajr.toString())
                .putString(KEY_PRAYER_ISHA, times.isha.toString())
        }
        editor.apply()
    }

    private fun updatePrayerNotifications(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val today = LocalDate.now()
        val times = readPrayerTimes(context, today)

        if (times == null) {
            manager.cancel(HAJAT_NOTIFICATION_ID)
            manager.cancel(NIGHT_NOTIFICATION_ID)
            manager.cancel(TAHAJJUD_NOTIFICATION_ID)
            return
        }

        val now = LocalTime.now()
        val database = TrackerDatabase.get(context)

        // Hajat's own window is same-day Fajr through same-day Isha.
        // It must not remain active after Isha or before the next Fajr.
        val hajatWindowOpen = !now.isBefore(times.fajr) && now.isBefore(times.isha)
        val hajatDone = database.getCompletionTime(today.toString(), "hajat") != null
        showOrCancel(
            context,
            manager,
            HAJAT_NOTIFICATION_ID,
            enabled = hajatWindowOpen && !hajatDone,
            title = "Salat ul Hajat time is enabled",
            message = "Salat ul Hajat has not been offered yet."
        )

        // The optional Tauba/Shukar window is Isha until midnight, and only one is counted.
        val nightWindowOpen = !now.isBefore(times.isha)
        val nightPrayerDone = database.getNightChoiceKey(today.toString()) != null
        showOrCancel(
            context,
            manager,
            NIGHT_NOTIFICATION_ID,
            enabled = nightWindowOpen && !nightPrayerDone,
            title = "Evening Nafil time is enabled",
            message = "Salat ul Tauba or Salat ul Shukar has not been offered yet. Try to offer one before sleep."
        )

        // Tahajjud remains available through midnight until the next Fajr.
        val tahajjudDay = when {
            !now.isBefore(times.isha) -> today
            now.isBefore(times.fajr) -> today.minusDays(1)
            else -> null
        }
        val tahajjudDone = tahajjudDay?.let {
            database.getCompletionTime(it.toString(), "tahajjud") != null
        } ?: false
        showOrCancel(
            context,
            manager,
            TAHAJJUD_NOTIFICATION_ID,
            enabled = tahajjudDay != null && !tahajjudDone,
            title = "Tahajjud time is enabled",
            message = "Try to offer Salat ul Tahajjud."
        )
    }

    private fun showOrCancel(
        context: Context,
        manager: NotificationManager,
        notificationId: Int,
        enabled: Boolean,
        title: String,
        message: String
    ) {
        if (!enabled) {
            manager.cancel(notificationId)
            return
        }

        val alreadyVisible = manager.activeNotifications.any { it.id == notificationId }
        if (alreadyVisible) return

        val openIntent = PendingIntent.getActivity(
            context,
            notificationId,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        try {
            manager.notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Android 13+ may block reminders when notification permission is not granted.
        }
    }

    private fun readPrayerTimes(context: Context, date: LocalDate): PrayerTimes? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val dateKey = date.toString()

        // Date-specific cache supports reminders after midnight without opening the app.
        val datedFajr = prefs.getString("prayer_fajr_$dateKey", null)
        val datedIsha = prefs.getString("prayer_isha_$dateKey", null)
        if (datedFajr != null && datedIsha != null) {
            return try {
                PrayerTimes(LocalTime.parse(datedFajr), LocalTime.parse(datedIsha))
            } catch (_: Exception) {
                null
            }
        }

        // Backwards-compatible path for the cache written by older releases.
        if (prefs.getString(KEY_PRAYER_DATE, "") != dateKey) return null
        return try {
            val fajr = prefs.getString(KEY_PRAYER_FAJR, null) ?: return null
            val isha = prefs.getString(KEY_PRAYER_ISHA, null) ?: return null
            PrayerTimes(LocalTime.parse(fajr), LocalTime.parse(isha))
        } catch (_: Exception) {
            null
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Nafil prayer reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Reminds you when the selected Nafil prayer windows are open and not completed."
                setShowBadge(false)
            }
        )
    }

    private fun scheduleNextRefresh(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, PrayerReminderReceiver::class.java).apply {
            action = ALARM_ACTION
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + REFRESH_INTERVAL_MS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }

}

/** Inexact alarm receiver: re-checks prayer windows without keeping an app process alive. */
class PrayerReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        Thread {
            try {
                PrayerReminderNotifications.ensurePrayerTimesCached(context)
                // Also correct a stale ON status if Android restarted this receiver
                // after the non-sticky screen-capture service process was killed.
                ScreenCaptureService.syncProtectionStatus(context)
                PrayerReminderNotifications.refresh(context, scheduleNext = true)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/** Restores the periodic reminder check after the phone restarts. */
class PrayerReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            // Android ends MediaProjection sessions at reboot, so protection
            // must be represented as OFF until the user starts it again.
            val prefs = context.getSharedPreferences("safebrowse_state", Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean("capture_active", false)
                .putBoolean("model_ready", false)
                .apply()
            TrackerDatabase.get(context).recordProtectionState(false)
            ScreenCaptureService.showProtectionOffNotification(context)

            val pending = goAsync()
            Thread {
                try {
                    PrayerReminderNotifications.ensurePrayerTimesCached(context)
                    PrayerReminderNotifications.refresh(context, scheduleNext = true)
                } finally {
                    pending.finish()
                }
            }.start()
        }
    }
}
