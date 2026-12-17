package com.safebrowse.android

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.content.res.ColorStateList
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

class MainActivity : Activity() {

    companion object {
        private const val REQUEST_SCREEN_CAPTURE = 4101
        private const val REQUEST_NOTIFICATIONS = 4102
        private const val PREFS_NAME = "safebrowse_state"
        private const val KEY_CAPTURE_ACTIVE = "capture_active"
        private const val KEY_MODEL_READY = "model_ready"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_ALERT_MODE = "alert_mode"
        private const val KEY_DETECTION_THRESHOLD = "detection_threshold"
        private const val KEY_CUSTOM_WARNING_MESSAGE = "custom_warning_message"
        private const val KEY_PRAYER_CITY = "prayer_city"
        private const val KEY_PRAYER_COUNTRY = "prayer_country"
        private const val KEY_PRAYER_DATE = "prayer_date"
        private const val KEY_PRAYER_FAJR = "prayer_fajr"
        private const val KEY_PRAYER_ISHA = "prayer_isha"
        private const val MODE_NOTIFICATION = "notification"
        private const val MODE_POPUP = "popup"
        private const val DEFAULT_THRESHOLD = 90
        private const val DEFAULT_WARNING =
            "Pause for a moment. Protect your eyes, your attention, and your values."
        private const val POLL_INTERVAL_MS = 700L
        private const val PURPLE = 0xFF3420AD.toInt()
        private const val GREEN = 0xFF19764B.toInt()
        private const val TEXT_DARK = 0xFF211D32.toInt()
        private const val TEXT_MUTED = 0xFF6F6A7C.toInt()
        private const val SURFACE = 0xFFFFFFFF.toInt()
        private const val BACKGROUND = 0xFFF5F4F9.toInt()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var stateDot: TextView
    private lateinit var stateTitle: TextView
    private lateinit var stateDescription: TextView
    private lateinit var toggleButton: Button
    private lateinit var modeGroup: RadioGroup
    private lateinit var thresholdText: TextView
    private lateinit var thresholdSeekBar: SeekBar
    private lateinit var warningEditText: EditText
    private lateinit var permissionText: TextView
    private var pulseAnimator: ObjectAnimator? = null
    private var isRequestingCapture = false

    private lateinit var trackerDayText: TextView
    private lateinit var dayEndText: TextView
    private lateinit var prayerTimesText: TextView
    private lateinit var prayerLocationStatus: TextView
    private lateinit var cityEditText: EditText
    private lateinit var countryEditText: EditText
    private lateinit var usageAccessText: TextView
    private lateinit var warningCountText: TextView
    private lateinit var coverageText: TextView
    private lateinit var historyContainer: LinearLayout
    private lateinit var hajatCheckBox: CheckBox
    private lateinit var shukarCheckBox: CheckBox
    private lateinit var tawbahCheckBox: CheckBox

    private val trackerExecutor = Executors.newSingleThreadExecutor()
    private val prayerExecutor = Executors.newSingleThreadExecutor()
    private var coverageRefreshInFlight = false
    private var lastTrackerRefreshAt = 0L

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && ::toggleButton.isInitialized) {
                refreshProtectionUi()
                val now = SystemClock.elapsedRealtime()
                if (now - lastTrackerRefreshAt >= 30_000L) {
                    lastTrackerRefreshAt = now
                    refreshTrackerUi()
                }
                mainHandler.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BACKGROUND
        window.navigationBarColor = BACKGROUND
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val protectionIsAlreadyActive = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_CAPTURE_ACTIVE, false)
        if (protectionIsAlreadyActive) {
            // Start measuring coverage from this upgrade onward if the previous version
            // was already protecting the phone before the local tracker database existed.
            TrackerDatabase.get(this).recordProtectionState(true)
        }
        buildScreen()
        refreshProtectionUi()
        loadPrayerTimesIfNeeded()
        refreshTrackerUi()
    }

    override fun onResume() {
        super.onResume()
        if (::toggleButton.isInitialized) {
            refreshProtectionUi()
            refreshSettingsUi()
            loadPrayerTimesIfNeeded()
            refreshTrackerUi()
            mainHandler.removeCallbacks(refreshRunnable)
            mainHandler.post(refreshRunnable)
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        pulseAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        trackerExecutor.shutdownNow()
        prayerExecutor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Back exits SafeBrowse and stops its protection service.")
    override fun onBackPressed() {
        requestStopProtection()
        finish()
        super.onBackPressed()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND)
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(28))
        }

        val brand = TextView(this).apply {
            text = "SafeBrowse"
            textSize = 30f
            setTextColor(PURPLE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        page.addView(brand, matchWrap())

        page.addView(label(
            "Private, on-device protection for the content on your screen.",
            14f, TEXT_MUTED
        ).apply { setPadding(0, dp(4), 0, dp(20)) }, matchWrap())

        val statusCard = card().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
        }

        stateDot = TextView(this).apply {
            text = "●"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(TEXT_MUTED)
        }
        statusCard.addView(stateDot, LinearLayout.LayoutParams(dp(68), dp(58)))

        stateTitle = TextView(this).apply {
            text = "Protection is OFF"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(TEXT_DARK)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10), 0, dp(5))
        }
        statusCard.addView(stateTitle, matchWrap())

        stateDescription = label(
            "Your screen is not being checked.",
            14f, TEXT_MUTED
        ).apply { gravity = Gravity.CENTER }
        statusCard.addView(stateDescription, matchWrap())

        toggleButton = Button(this).apply {
            text = "TURN PROTECTION ON"
            isAllCaps = false
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            minimumHeight = dp(64)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { onProtectionButtonPressed() }
        }
        statusCard.addView(toggleButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(66)
        ).apply { topMargin = dp(22) })

        page.addView(statusCard, cardParams())

        page.addView(sectionTitle("How should SafeBrowse alert you?"))
        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }

        val notificationOption = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Notification only"
            textSize = 15f
            setTextColor(TEXT_DARK)
            setPadding(0, dp(8), 0, dp(8))
            tag = MODE_NOTIFICATION
        }
        val popupOption = RadioButton(this).apply {
            id = View.generateViewId()
            text = "5-second warning popup"
            textSize = 15f
            setTextColor(TEXT_DARK)
            setPadding(0, dp(8), 0, dp(8))
            tag = MODE_POPUP
        }
        modeGroup.addView(notificationOption)
        modeGroup.addView(popupOption)
        modeGroup.setOnCheckedChangeListener { group, checkedId ->
            val chosen = group.findViewById<RadioButton>(checkedId)?.tag as? String
            if (chosen != null) {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_ALERT_MODE, chosen).apply()
                if (chosen == MODE_POPUP && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                    !Settings.canDrawOverlays(this)
                ) {
                    openOverlaySettings()
                }
                refreshSettingsUi()
            }
        }

        val alertCard = card()
        alertCard.addView(modeGroup, matchWrap())
        permissionText = label("", 12f, TEXT_MUTED).apply {
            setPadding(dp(2), dp(8), dp(2), 0)
        }
        alertCard.addView(permissionText, matchWrap())
        alertCard.addView(makeTextButton("Allow popup warnings") { openOverlaySettings() },
            matchWrap())
        page.addView(alertCard, cardParams())

        page.addView(sectionTitle("Detection sensitivity"))
        val sensitivityCard = card()
        thresholdText = label("Classifier threshold: 90%", 15f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
        }
        sensitivityCard.addView(thresholdText, matchWrap())

        thresholdSeekBar = SeekBar(this).apply {
            max = 49
            progress = DEFAULT_THRESHOLD - 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progress + 50
                    thresholdText.text = "Classifier threshold: " + value + "%"
                    if (fromUser) {
                        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit().putInt(KEY_DETECTION_THRESHOLD, value).apply()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        sensitivityCard.addView(thresholdSeekBar, matchWrap())
        sensitivityCard.addView(label(
            "SafeBrowse first locates possible explicit regions, then checks each crop with a second on-device image classifier. Usually, matching results in 2 of 3 sampled frames are needed; one very strong match can alert immediately. Scanning speeds up when the screen changes and slows down when it stays still.",
            12f, TEXT_MUTED
        ).apply { setPadding(0, dp(4), 0, 0) }, matchWrap())
        page.addView(sensitivityCard, cardParams())

        page.addView(sectionTitle("Your warning message"))
        val messageCard = card()
        warningEditText = EditText(this).apply {
            minLines = 2
            maxLines = 4
            textSize = 15f
            setTextColor(TEXT_DARK)
            hint = DEFAULT_WARNING
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(0xFFF8F7FB.toInt())
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), 0xFFE0DDE9.toInt())
            }
        }
        messageCard.addView(warningEditText, matchWrap())
        messageCard.addView(makeTextButton("Save warning message") {
            val value = warningEditText.text.toString().trim()
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CUSTOM_WARNING_MESSAGE, value.take(240))
                .apply()
            warningEditText.clearFocus()
            stateDescription.text = "Your warning message has been saved."
        }, matchWrap())
        page.addView(messageCard, cardParams())

        buildTrackerCard(page)

        page.addView(label(
            "Privacy: screen frames are processed on this device and discarded. SafeBrowse does not save screenshots, app names, URLs, or browsing history. The daily tracker stores prayer check-offs, warning counts, and protection-coverage summaries locally on this phone. Prayer-time lookups send only the selected city and country to the prayer-time service.",
            12f, TEXT_MUTED
        ).apply { setPadding(dp(2), dp(14), dp(2), 0) }, matchWrap())

        scroll.addView(page)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)
        refreshSettingsUi()
    }


    private fun buildTrackerCard(page: LinearLayout) {
        page.addView(sectionTitle("Nawafil & Daily Progress"))
        val trackerCard = card()

        trackerDayText = label("Prayer day", 14f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(5))
        }
        trackerCard.addView(trackerDayText, matchWrap())

        dayEndText = label("Day ends at midnight", 13f, PURPLE).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(12))
        }
        trackerCard.addView(dayEndText, matchWrap())

        hajatCheckBox = createNawafilCheckBox("Salat ul Hajat  •  نمازِ حاجت", "hajat")
        shukarCheckBox = createNawafilCheckBox("Salat ul Shukar  •  نمازِ شکر", "shukar")
        tawbahCheckBox = createNawafilCheckBox("Salat ul Tawbah  •  نمازِ توبہ", "tawbah")

        trackerCard.addView(hajatCheckBox, matchWrap())
        trackerCard.addView(label("Available from Fajr until Isha.", 12f, TEXT_MUTED)
            .apply { setPadding(dp(34), 0, 0, dp(5)) }, matchWrap())
        trackerCard.addView(shukarCheckBox, matchWrap())
        trackerCard.addView(label("Available after Isha until 2:00 AM.", 12f, TEXT_MUTED)
            .apply { setPadding(dp(34), 0, 0, dp(5)) }, matchWrap())
        trackerCard.addView(tawbahCheckBox, matchWrap())
        trackerCard.addView(label("Available after Isha until 2:00 AM.", 12f, TEXT_MUTED)
            .apply { setPadding(dp(34), 0, 0, dp(10)) }, matchWrap())

        prayerTimesText = label("Fajr and Isha times have not been loaded yet.", 13f, TEXT_DARK)
        trackerCard.addView(prayerTimesText, matchWrap())

        val locationHeading = label("Prayer-time location", 13f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(4))
        }
        trackerCard.addView(locationHeading, matchWrap())

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        countryEditText = EditText(this).apply {
            textSize = 14f
            setSingleLine(true)
            hint = "Country"
            setText(prefs.getString(KEY_PRAYER_COUNTRY, "Pakistan"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        trackerCard.addView(countryEditText, matchWrap())

        cityEditText = EditText(this).apply {
            textSize = 14f
            setSingleLine(true)
            hint = "City"
            setText(prefs.getString(KEY_PRAYER_CITY, "Karachi"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        trackerCard.addView(cityEditText, matchWrap())

        trackerCard.addView(makeTextButton("Save location & refresh prayer times") {
            savePrayerLocationAndRefresh()
        }, matchWrap())

        prayerLocationStatus = label(
            "Prayer times use the selected city. Local mosque timetables may differ slightly.",
            11f, TEXT_MUTED
        ).apply { setPadding(0, dp(4), 0, 0) }
        trackerCard.addView(prayerLocationStatus, matchWrap())

        val statsHeading = label("Today's SafeBrowse activity", 13f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(16), 0, dp(5))
        }
        trackerCard.addView(statsHeading, matchWrap())

        warningCountText = label("Content warnings today: 0", 14f, TEXT_DARK)
        trackerCard.addView(warningCountText, matchWrap())

        coverageText = label(
            "SafeBrowse ON during phone use: not calculated.\nSafeBrowse ON percentage: not calculated.",
            14f, TEXT_DARK
        ).apply { setPadding(0, dp(5), 0, 0) }
        trackerCard.addView(coverageText, matchWrap())

        usageAccessText = label("", 12f, TEXT_MUTED).apply {
            setPadding(0, dp(4), 0, 0)
        }
        trackerCard.addView(usageAccessText, matchWrap())
        trackerCard.addView(makeTextButton("Allow Usage Access") {
            openUsageAccessSettings()
        }, matchWrap())

        val historyHeading = label("Recent daily history", 13f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(6))
        }
        trackerCard.addView(historyHeading, matchWrap())

        historyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        trackerCard.addView(historyContainer, matchWrap())

        page.addView(trackerCard, cardParams())
    }

    private fun createNawafilCheckBox(title: String, key: String): CheckBox =
        CheckBox(this).apply {
            text = title
            textSize = 15f
            setTextColor(TEXT_DARK)
            setPadding(0, dp(5), 0, dp(5))
            buttonTintList = ColorStateList.valueOf(PURPLE)
            setOnClickListener {
                val day = activeNawafilDate()
                if (!isNawafilAvailable(key, day)) {
                    refreshTrackerUi()
                    return@setOnClickListener
                }
                TrackerDatabase.get(this@MainActivity)
                    .setCompleted(day.toString(), key, isChecked)
                refreshTrackerUi()
                requestProtectionNotificationRefresh()
            }
        }

    private fun activeNawafilDate(): LocalDate {
        val today = LocalDate.now()
        return if (LocalTime.now().isBefore(LocalTime.of(2, 0))) today.minusDays(1) else today
    }

    private fun isNawafilAvailable(key: String, trackerDay: LocalDate): Boolean {
        val today = LocalDate.now()
        val now = LocalTime.now()
        if (key == "hajat") {
            if (trackerDay != today) return false
            val times = getCachedPrayerTimes(today) ?: return false
            return !now.isBefore(times.fajr) && now.isBefore(times.isha)
        }
        return if (trackerDay == today.minusDays(1) && now.isBefore(LocalTime.of(2, 0))) {
            true
        } else if (trackerDay == today) {
            val times = getCachedPrayerTimes(today)
            times != null && !now.isBefore(times.isha)
        } else {
            false
        }
    }

    private fun loadPrayerTimesIfNeeded() {
        if (!::prayerTimesText.isInitialized) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val city = prefs.getString(KEY_PRAYER_CITY, "Karachi").orEmpty()
        val country = prefs.getString(KEY_PRAYER_COUNTRY, "Pakistan").orEmpty()
        val date = LocalDate.now().toString()
        val cachedDate = prefs.getString(KEY_PRAYER_DATE, "")
        val cachedCity = prefs.getString(KEY_PRAYER_CITY, "")
        val cachedCountry = prefs.getString(KEY_PRAYER_COUNTRY, "")
        val times = getCachedPrayerTimes(LocalDate.now())

        if (times != null && cachedDate == date && cachedCity == city && cachedCountry == country) {
            renderPrayerTimes(times)
            return
        }
        fetchPrayerTimes(city, country)
    }

    private fun savePrayerLocationAndRefresh() {
        val city = cityEditText.text.toString().trim()
        val country = countryEditText.text.toString().trim()
        if (city.isBlank() || country.isBlank()) {
            prayerLocationStatus.text = "Please enter both a city and a country."
            return
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRAYER_CITY, city)
            .putString(KEY_PRAYER_COUNTRY, country)
            .apply()
        fetchPrayerTimes(city, country)
    }

    private fun fetchPrayerTimes(city: String, country: String) {
        if (city.isBlank() || country.isBlank()) return
        prayerTimesText.text = "Loading today's Fajr and Isha times…"
        prayerLocationStatus.text = "Retrieving prayer times for $city, $country."
        prayerExecutor.execute {
            try {
                val date = LocalDate.now()
                val times = PrayerTimesRepository.fetch(city, country, date)
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_PRAYER_DATE, date.toString())
                    .putString(KEY_PRAYER_CITY, city)
                    .putString(KEY_PRAYER_COUNTRY, country)
                    .putString(KEY_PRAYER_FAJR, times.fajr.toString())
                    .putString(KEY_PRAYER_ISHA, times.isha.toString())
                    .apply()
                mainHandler.post {
                    if (isFinishing || !::prayerTimesText.isInitialized) return@post
                    renderPrayerTimes(times)
                    prayerLocationStatus.text =
                        "Times loaded for $city, $country. Check against your local mosque timetable."
                    refreshTrackerUi()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (isFinishing || !::prayerTimesText.isInitialized) return@post
                    val cached = getCachedPrayerTimes(LocalDate.now())
                    if (cached != null) renderPrayerTimes(cached)
                    prayerLocationStatus.text =
                        "Could not update prayer times. " +
                            (e.message ?: "Check your internet connection.") +
                            if (cached != null) " Showing today's saved times." else ""
                    refreshTrackerUi()
                }
            }
        }
    }

    private fun getCachedPrayerTimes(date: LocalDate): PrayerTimes? {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_PRAYER_DATE, "") != date.toString()) return null
        return try {
            val fajr = prefs.getString(KEY_PRAYER_FAJR, null) ?: return null
            val isha = prefs.getString(KEY_PRAYER_ISHA, null) ?: return null
            PrayerTimes(LocalTime.parse(fajr), LocalTime.parse(isha))
        } catch (_: Exception) {
            null
        }
    }

    private fun renderPrayerTimes(times: PrayerTimes) {
        val formatter = DateTimeFormatter.ofPattern("h:mm a")
        prayerTimesText.text =
            "Today's times  •  Fajr: ${times.fajr.format(formatter)}  •  Isha: ${times.isha.format(formatter)}"
    }

    private fun refreshTrackerUi() {
        if (!::trackerDayText.isInitialized) return

        val nowDate = LocalDate.now()
        val nowTime = LocalTime.now()
        val trackerDay = activeNawafilDate()
        val database = TrackerDatabase.get(this)
        val dateLabel = trackerDay.format(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy"))

        trackerDayText.text = if (trackerDay == nowDate) {
            "Nawafil tracker • $dateLabel"
        } else {
            "Nawafil tracker • $dateLabel (late-night window)"
        }

        val midnight = nowDate.plusDays(1).atStartOfDay(ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        val remaining = (midnight - System.currentTimeMillis()).coerceAtLeast(0L)
        val hours = remaining / 3_600_000L
        val minutes = (remaining % 3_600_000L) / 60_000L
        dayEndText.text = "Keep your eyes protected • $hours h $minutes m until midnight"

        val times = getCachedPrayerTimes(nowDate)
        if (times == null) {
            prayerTimesText.text = "Fajr and Isha timings are loading. Check your city and country below."
        } else {
            renderPrayerTimes(times)
        }

        val dayKey = trackerDay.toString()
        val hajatDone = database.getCompletionTime(dayKey, "hajat") != null
        val shukarDone = database.getCompletionTime(dayKey, "shukar") != null
        val tawbahDone = database.getCompletionTime(dayKey, "tawbah") != null

        val hajatAvailable = isNawafilAvailable("hajat", trackerDay)
        val shukarAvailable = isNawafilAvailable("shukar", trackerDay)
        val tawbahAvailable = isNawafilAvailable("tawbah", trackerDay)

        bindNawafilCheckBox(hajatCheckBox, hajatDone, hajatAvailable,
            trackerDay.isBefore(nowDate) ||
                (trackerDay == nowDate && times != null && !nowTime.isBefore(times.isha)))
        bindNawafilCheckBox(shukarCheckBox, shukarDone, shukarAvailable,
            trackerDay == nowDate.minusDays(1) && !nowTime.isBefore(LocalTime.of(2, 0)))
        bindNawafilCheckBox(tawbahCheckBox, tawbahDone, tawbahAvailable,
            trackerDay == nowDate.minusDays(1) && !nowTime.isBefore(LocalTime.of(2, 0)))

        warningCountText.text = "Content warnings today: ${database.warningCount(nowDate)}"

        val calculator = UsageCoverageCalculator(this, database)
        if (calculator.hasUsageAccess()) {
            usageAccessText.text = "Duration counts only while your screen is on and unlocked. The percentage compares this time with your total active phone-use time."
            val saved = database.getCoverage(nowDate)
            coverageText.text = if (saved != null && saved.screenActiveMillis > 0L) {
                safeBrowseUsageSummary(saved)
            } else {
                "SafeBrowse ON during phone use: calculating…\nSafeBrowse ON percentage: calculating…"
            }
            refreshCoverageSnapshot(nowDate)
        } else {
            coverageText.text =
                "SafeBrowse ON during phone use: unavailable.\nSafeBrowse ON percentage: unavailable."
            usageAccessText.text =
                "Allow Usage Access to calculate SafeBrowse ON time while your screen is on and unlocked. The percentage is based on your total active phone-use time. App names and browsing history are not read for this calculation."
        }

        refreshHistoryList(database, nowDate)
    }

    private fun bindNawafilCheckBox(
        box: CheckBox,
        completed: Boolean,
        available: Boolean,
        windowClosed: Boolean
    ) {
        if (box.isChecked != completed) box.isChecked = completed
        box.isEnabled = available
        val color = when {
            completed -> GREEN
            windowClosed -> 0xFFB3261E.toInt()
            available -> TEXT_DARK
            else -> TEXT_MUTED
        }
        box.setTextColor(color)
        box.buttonTintList = ColorStateList.valueOf(
            if (completed) GREEN else if (windowClosed) 0xFFB3261E.toInt() else PURPLE
        )
    }

    private fun refreshCoverageSnapshot(day: LocalDate) {
        if (coverageRefreshInFlight) return
        coverageRefreshInFlight = true
        trackerExecutor.execute {
            val database = TrackerDatabase.get(this)
            val result = try {
                UsageCoverageCalculator(this, database).calculate(day)
            } catch (_: Exception) {
                null
            }
            if (result != null) {
                database.saveCoverage(day, result.screenActiveMillis, result.protectedMillis)
            }
            mainHandler.post {
                coverageRefreshInFlight = false
                if (isFinishing || !::coverageText.isInitialized) return@post
                coverageText.text = when {
                    result == null ->
                        "SafeBrowse ON during phone use: unavailable.\nSafeBrowse ON percentage: unavailable."
                    result.screenActiveMillis <= 0L ->
                        "SafeBrowse ON during phone use: waiting for phone use.\nSafeBrowse ON percentage: —"
                    else -> safeBrowseUsageSummary(result)
                }
                refreshHistoryList(database, LocalDate.now())
                requestProtectionNotificationRefresh()
            }
        }
    }

    private fun refreshHistoryList(database: TrackerDatabase, today: LocalDate) {
        if (!::historyContainer.isInitialized) return
        historyContainer.removeAllViews()
        val formatter = DateTimeFormatter.ofPattern("EEE, dd MMM")
        for (offset in 6 downTo 0) {
            val day = today.minusDays(offset.toLong())
            val completed = database.getCompletionCount(day.toString())
            val warnings = database.warningCount(day)
            val coverage = database.getCoverage(day)
            val dayStillOpen = day == today ||
                (day == today.minusDays(1) && LocalTime.now().isBefore(LocalTime.of(2, 0)))
            val rowColor = when {
                completed > 0 -> 0xFFE5F4EB.toInt()
                dayStillOpen -> 0xFFF0EEF5.toInt()
                else -> 0xFFFCE9E8.toInt()
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    setColor(rowColor)
                    cornerRadius = dp(10).toFloat()
                }
            }
            val status = when {
                completed > 0 -> "GREEN • $completed/3 Nawafil"
                dayStillOpen -> "PENDING • $completed/3 Nawafil"
                else -> "RED • No Nawafil recorded"
            }
            val title = label("${day.format(formatter)}   $status", 13f, TEXT_DARK).apply {
                typeface = Typeface.DEFAULT_BOLD
            }
            row.addView(title, matchWrap())
            val details = label(
                "Warnings: $warnings  •  SafeBrowse ON during use: ${coverage?.let { if (it.screenActiveMillis > 0L) "${formatDuration(it.protectedMillis)} (${it.percent}%)" else "—" } ?: "—"}",
                11f, TEXT_MUTED
            ).apply { setPadding(0, dp(3), 0, 0) }
            row.addView(details, matchWrap())
            historyContainer.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) })
        }
    }

    private fun safeBrowseUsageSummary(snapshot: CoverageSnapshot): String =
        "SafeBrowse ON during phone use: ${formatDuration(snapshot.protectedMillis)}\n" +
            "SafeBrowse ON percentage: ${snapshot.percent}%"

    private fun formatDuration(milliseconds: Long): String {
        val totalMinutes = milliseconds.coerceAtLeast(0L) / 60_000L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0L) "${hours}h ${minutes}m" else "${minutes}m"
    }

    private fun openUsageAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (_: Exception) {
            usageAccessText.text = "Open Android Settings and enable Usage Access for SafeBrowse."
        }
    }

    private fun requestProtectionNotificationRefresh() {
        if (!getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CAPTURE_ACTIVE, false)
        ) return
        try {
            startService(Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_REFRESH_NOTIFICATION
            })
        } catch (_: Exception) {
            // The app dashboard still refreshes even if Android defers the notification update.
        }
    }

    private fun onProtectionButtonPressed() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_CAPTURE_ACTIVE, false)) {
            requestStopProtection()
        } else {
            beginCaptureFlow()
        }
    }

    private fun beginCaptureFlow() {
        if (isRequestingCapture) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        requestScreenCaptureConsent()
    }

    private fun requestScreenCaptureConsent() {
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            isRequestingCapture = true
            toggleButton.isEnabled = false
            stateTitle.text = "Waiting for permission"
            stateDescription.text = "Approve Android screen sharing to start local scanning."
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
        } catch (e: Exception) {
            isRequestingCapture = false
            toggleButton.isEnabled = true
            stateDescription.text = "Could not request screen permission: " + (e.message ?: "unknown error")
        }
    }

    @Deprecated("Used to support the Android 15 target on this prototype.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SCREEN_CAPTURE) return

        isRequestingCapture = false
        toggleButton.isEnabled = true

        if (resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                else startService(serviceIntent)
                stateTitle.text = "Turning protection ON"
                stateDescription.text = "Loading the on-device detector…"
            } catch (e: Exception) {
                stateTitle.text = "Protection is OFF"
                stateDescription.text = "Could not start protection: " + (e.message ?: "unknown error")
            }
        } else {
            stateTitle.text = "Protection is OFF"
            stateDescription.text = "Screen permission was not granted."
        }
        refreshProtectionUi()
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
                stateDescription.text = "Notifications are required for SafeBrowse's protection status."
            }
        }
    }

    private fun requestStopProtection() {
        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_STOP
        }
        try {
            startService(stopIntent)
        } catch (_: Exception) {
            stopService(Intent(this, ScreenCaptureService::class.java))
        }
        stateTitle.text = "Turning protection OFF"
        stateDescription.text = "Closing the local scanning session safely…"
        mainHandler.postDelayed({ refreshProtectionUi() }, 400L)
    }

    private fun refreshProtectionUi() {
        if (!::toggleButton.isInitialized) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val active = prefs.getBoolean(KEY_CAPTURE_ACTIVE, false)
        val ready = prefs.getBoolean(KEY_MODEL_READY, false)
        val error = prefs.getString(KEY_LAST_ERROR, "").orEmpty()

        if (active) {
            stateDot.setTextColor(GREEN)
            stateTitle.text = if (ready) "Protection is ON" else "Protection is starting"
            stateDescription.text = if (ready) {
                "Your screen is being checked locally."
            } else {
                "Loading the on-device detector…"
            }
            toggleButton.text = "PROTECTION ON  •  TAP TO TURN OFF"
            setButtonBackground(toggleButton, GREEN)
            startPulse()
        } else {
            stopPulse()
            stateDot.setTextColor(TEXT_MUTED)
            stateTitle.text = "Protection is OFF"
            stateDescription.text = if (error.isNotBlank()) {
                "Last issue: " + error
            } else {
                "Your screen is not being checked."
            }
            toggleButton.text = "TURN PROTECTION ON"
            setButtonBackground(toggleButton, PURPLE)
        }
        toggleButton.isEnabled = !isRequestingCapture
    }

    private fun refreshSettingsUi() {
        if (!::modeGroup.isInitialized) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = prefs.getString(KEY_ALERT_MODE, MODE_NOTIFICATION) ?: MODE_NOTIFICATION
        for (index in 0 until modeGroup.childCount) {
            val radio = modeGroup.getChildAt(index) as? RadioButton ?: continue
            if (radio.tag == mode && !radio.isChecked) {
                radio.isChecked = true
            }
        }

        val threshold = prefs.getInt(KEY_DETECTION_THRESHOLD, DEFAULT_THRESHOLD).coerceIn(50, 99)
        if (thresholdSeekBar.progress != threshold - 50) thresholdSeekBar.progress = threshold - 50
        thresholdText.text = "Classifier threshold: " + threshold + "%"

        val message = prefs.getString(KEY_CUSTOM_WARNING_MESSAGE, null)
        if (message != null && warningEditText.text.toString() != message) {
            warningEditText.setText(message)
        }

        val overlayGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            Settings.canDrawOverlays(this)
        permissionText.text = if (mode == MODE_POPUP) {
            if (overlayGranted) "Popup permission: enabled" else "Popup permission: not enabled. Alerts will fall back to notifications."
        } else {
            "Notification-only mode does not need overlay or Accessibility permissions."
        }
    }

    private fun openOverlaySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                startActivity(Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + packageName)
                ))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            }
        }
    }

    private fun startPulse() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ObjectAnimator.ofFloat(stateDot, View.ALPHA, 0.45f, 1f).apply {
            duration = 1_100L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        if (::stateDot.isInitialized) stateDot.alpha = 1f
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = GradientDrawable().apply {
            setColor(SURFACE)
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), 0xFFE9E6F0.toInt())
        }
    }

    private fun sectionTitle(value: String) = TextView(this).apply {
        text = value
        textSize = 17f
        setTextColor(TEXT_DARK)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(22), 0, dp(8))
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        setLineSpacing(dp(3).toFloat(), 1f)
    }

    private fun makeTextButton(value: String, action: () -> Unit) =
        makeTextButton(value, action, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

    private fun makeTextButton(
        value: String,
        action: () -> Unit,
        params: LinearLayout.LayoutParams
    ) = Button(this).apply {
        text = value
        isAllCaps = false
        textSize = 14f
        setOnClickListener { action() }
        layoutParams = params.apply { topMargin = dp(8) }
    }

    private fun setButtonBackground(button: Button, color: Int) {
        button.background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(16).toFloat()
        }
    }

    private fun cardParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(10) }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
