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
import android.view.WindowInsets
import android.content.res.ColorStateList
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ScrollView
import android.widget.TextView
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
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
        private const val KEY_SELECTED_CHOICE_DATE = "nafil_choice_date"
        private const val KEY_SELECTED_CHOICE = "nafil_choice"
        private const val KEY_SELECTED_NIGHT_CHOICE_DATE = "nafil_night_choice_date"
        private const val KEY_SELECTED_NIGHT_CHOICE = "nafil_night_choice"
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
        private const val PAGE_HOME = 0
        private const val PAGE_NAFIL = 1
        private const val PAGE_SETTINGS = 2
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
    private lateinit var hajatTimingText: TextView
    private lateinit var nightChoiceTimingText: TextView
    private lateinit var tahajjudTimingText: TextView
    private lateinit var prayerLocationStatus: TextView
    private lateinit var cityEditText: EditText
    private lateinit var countryEditText: EditText
    private lateinit var usageAccessText: TextView
    private lateinit var warningCountText: TextView
    private lateinit var coverageText: TextView
    private lateinit var historyContainer: LinearLayout
    private lateinit var hajatCheckBox: CheckBox
    private lateinit var nightChoiceSpinner: Spinner
    private lateinit var nightChoiceCheckBox: CheckBox
    private lateinit var calendarMonthLabel: TextView
    private lateinit var calendarGrid: LinearLayout
    private lateinit var historyDetail: TextView
    private var calendarMonth: YearMonth? = null
    private var selectedHistoryDate: LocalDate? = null
    private lateinit var tahajjudCheckBox: CheckBox
    private lateinit var pageHost: FrameLayout
    private lateinit var homePageView: View
    private lateinit var nafilPageView: View
    private lateinit var settingsPageView: View
    private lateinit var homeNavButton: TextView
    private lateinit var nafilNavButton: TextView
    private lateinit var settingsNavButton: TextView
    private var currentPage = PAGE_HOME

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
        if (!getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CAPTURE_ACTIVE, false)
        ) {
            ScreenCaptureService.showProtectionOffNotification(this)
        }
        PrayerReminderNotifications.refresh(this, scheduleNext = true)
        loadPrayerTimesIfNeeded()
        refreshTrackerUi()
    }

    override fun onResume() {
        super.onResume()
        if (::toggleButton.isInitialized) {
            refreshProtectionUi()
            refreshSettingsUi()
            if (!getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_CAPTURE_ACTIVE, false)
            ) {
                ScreenCaptureService.showProtectionOffNotification(this)
            }
            PrayerReminderNotifications.refresh(this, scheduleNext = false)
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

    @Deprecated("Back navigation returns to Home; Back from Home stops protection.")
    override fun onBackPressed() {
        if (currentPage != PAGE_HOME) {
            showPage(PAGE_HOME)
            return
        }
        requestStopProtection()
        finish()
        super.onBackPressed()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND)
        }

        pageHost = FrameLayout(this)
        homePageView = buildHomePage()
        nafilPageView = buildNafilPage()
        settingsPageView = buildSettingsPage()

        pageHost.addView(homePageView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        pageHost.addView(nafilPageView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        pageHost.addView(settingsPageView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        root.addView(pageHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(SURFACE)
            elevation = dp(8).toFloat()
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        homeNavButton = createNavButton("⌂\nHome", PAGE_HOME)
        nafilNavButton = createNavButton("☾\nNafil Tracker", PAGE_NAFIL)
        settingsNavButton = createNavButton("⚙\nSettings", PAGE_SETTINGS)
        bottomNav.addView(homeNavButton, LinearLayout.LayoutParams(0, dp(54), 1f))
        bottomNav.addView(nafilNavButton, LinearLayout.LayoutParams(0, dp(54), 1f))
        bottomNav.addView(settingsNavButton, LinearLayout.LayoutParams(0, dp(54), 1f))
        root.addView(bottomNav, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(68)
        ))

        root.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            val bottomInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                insets.systemWindowInsetBottom
            }
            if (view.paddingBottom != bottomInset) {
                view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, bottomInset)
            }
            insets
        }

        setContentView(root)
        root.requestApplyInsets()
        showPage(PAGE_HOME)
        refreshSettingsUi()
    }

    private fun buildHomePage(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(34), dp(24), dp(32))
        }

        val brand = TextView(this).apply {
            text = "SafeBrowse"
            textSize = 30f
            setTextColor(PURPLE)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        page.addView(brand, matchWrap())
        page.addView(label(
            "Private, on-device protection",
            14f, TEXT_MUTED
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, dp(26))
        }, matchWrap())

        val statusCard = card().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(30), dp(22), dp(26))
        }

        stateDot = TextView(this).apply {
            text = "●"
            textSize = 42f
            gravity = Gravity.CENTER
            setTextColor(TEXT_MUTED)
        }
        statusCard.addView(stateDot, LinearLayout.LayoutParams(dp(72), dp(64)))

        stateTitle = TextView(this).apply {
            text = "Protection is OFF"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(TEXT_DARK)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(12), 0, dp(7))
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
            minimumHeight = dp(66)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { onProtectionButtonPressed() }
        }
        statusCard.addView(toggleButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(68)
        ).apply { topMargin = dp(24) })

        page.addView(statusCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        scroll.addView(page)
        return scroll
    }

    private fun buildNafilPage(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(30))
        }

        page.addView(label("Nafil Tracker", 27f, PURPLE).apply {
            typeface = Typeface.DEFAULT_BOLD
        }, matchWrap())
        page.addView(label(
            "Track your required daily Salat ul Hajat, choose either Salat ul Tauba or Salat ul Shukar, and record Tahajjud.",
            13f, TEXT_MUTED
        ).apply { setPadding(0, dp(5), 0, dp(18)) }, matchWrap())

        val trackerCard = card()
        trackerDayText = label("Nafil tracker", 16f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(5))
        }
        trackerCard.addView(trackerDayText, matchWrap())

        dayEndText = label("Each tracker day runs from Fajr to the next Fajr.", 13f, PURPLE).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(12))
        }
        trackerCard.addView(dayEndText, matchWrap())

        prayerTimesText = label("Today's Fajr and Isha timings are loading.", 13f, TEXT_DARK)
        trackerCard.addView(prayerTimesText, matchWrap())

        val hajatHeading = label("1. Salat ul Hajat — Required daily", 16f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(20), 0, dp(3))
        }
        trackerCard.addView(hajatHeading, matchWrap())
        hajatTimingText = label("Available after Fajr and before Isha.", 12f, TEXT_MUTED)
            .apply { setPadding(0, 0, 0, dp(3)) }
        trackerCard.addView(hajatTimingText, matchWrap())

        hajatCheckBox = CheckBox(this).apply {
            text = "I completed Salat ul Hajat  •  نمازِ حاجت"
            textSize = 15f
            setTextColor(TEXT_DARK)
            setPadding(0, dp(5), 0, dp(5))
            buttonTintList = ColorStateList.valueOf(PURPLE)
            setOnClickListener {
                val day = activeNawafilDate()
                val completed = isChecked
                if (!isHajatAvailable(day) && completed) {
                    refreshTrackerUi()
                    return@setOnClickListener
                }
                TrackerDatabase.get(this@MainActivity)
                    .setCompleted(day.toString(), "hajat", completed)
                refreshTrackerUi()
            }
        }
        trackerCard.addView(hajatCheckBox, matchWrap())

        val nightHeading = label("2. Choose one: Salat ul Tauba or Salat ul Shukar", 16f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(3))
        }
        trackerCard.addView(nightHeading, matchWrap())
        nightChoiceTimingText = label(
            "Available after Isha until 12:00 AM (midnight). Only one of these can be counted each day.",
            12f, TEXT_MUTED
        ).apply { setPadding(0, 0, 0, dp(7)) }
        trackerCard.addView(nightChoiceTimingText, matchWrap())

        nightChoiceSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                listOf("Salat ul Tauba  •  نمازِ توبہ", "Salat ul Shukar  •  نمازِ شکر")
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        nightChoiceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                val key = if (position == 1) "shukar" else "tauba"
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_SELECTED_NIGHT_CHOICE_DATE, activeNawafilDate().toString())
                    .putString(KEY_SELECTED_NIGHT_CHOICE, key)
                    .apply()
                refreshNightChoiceControl()
            }
        }
        trackerCard.addView(nightChoiceSpinner, matchWrap())

        nightChoiceCheckBox = CheckBox(this).apply {
            text = "I completed the selected prayer"
            textSize = 15f
            setTextColor(TEXT_DARK)
            setPadding(0, dp(7), 0, dp(5))
            buttonTintList = ColorStateList.valueOf(PURPLE)
            setOnClickListener {
                val day = activeNawafilDate()
                val key = selectedNightChoiceKey()
                val completed = isChecked
                if (!isNightChoiceAvailable(day) && completed) {
                    refreshTrackerUi()
                    return@setOnClickListener
                }
                TrackerDatabase.get(this@MainActivity)
                    .setNightChoiceCompleted(day.toString(), key, completed)
                refreshTrackerUi()
            }
        }
        trackerCard.addView(nightChoiceCheckBox, matchWrap())

        val tahajjudHeading = label("3. Tahajjud", 16f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(3))
        }
        trackerCard.addView(tahajjudHeading, matchWrap())
        tahajjudTimingText = label(
            "Available after Isha until the start of Fajr.",
            12f, TEXT_MUTED
        ).apply { setPadding(0, 0, 0, dp(3)) }
        trackerCard.addView(tahajjudTimingText, matchWrap())

        tahajjudCheckBox = CheckBox(this).apply {
            text = "I prayed Tahajjud  •  تہجد"
            textSize = 15f
            setTextColor(TEXT_DARK)
            setPadding(0, dp(5), 0, dp(8))
            buttonTintList = ColorStateList.valueOf(PURPLE)
            setOnClickListener {
                val day = activeNawafilDate()
                val completed = isChecked
                if (!isTahajjudAvailable(day) && completed) {
                    refreshTrackerUi()
                    return@setOnClickListener
                }
                TrackerDatabase.get(this@MainActivity)
                    .setCompleted(day.toString(), "tahajjud", completed)
                refreshTrackerUi()
            }
        }
        trackerCard.addView(tahajjudCheckBox, matchWrap())

        val statsHeading = label("Today's SafeBrowse activity", 13f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(5))
        }
        trackerCard.addView(statsHeading, matchWrap())
        warningCountText = label("Content warnings today: 0", 14f, TEXT_DARK)
        trackerCard.addView(warningCountText, matchWrap())
        coverageText = label(
            "SafeBrowse ON during phone use: not calculated.\nSafeBrowse ON percentage: not calculated.",
            14f, TEXT_DARK
        ).apply { setPadding(0, dp(5), 0, 0) }
        trackerCard.addView(coverageText, matchWrap())
        trackerCard.addView(label(
            "Usage Access can be enabled from Settings to calculate SafeBrowse ON time and percentage.",
            12f, TEXT_MUTED
        ).apply { setPadding(0, dp(4), 0, 0) }, matchWrap())

        val historyHeading = label("Completion calendar", 16f, TEXT_DARK).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(22), 0, dp(3))
        }
        trackerCard.addView(historyHeading, matchWrap())
        trackerCard.addView(label(
            "Select a date to see what you completed. Each date represents a Fajr-to-Fajr tracker day.",
            12f, TEXT_MUTED
        ).apply { setPadding(0, 0, 0, dp(8)) }, matchWrap())

        historyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        trackerCard.addView(historyContainer, matchWrap())

        page.addView(trackerCard, cardParams())
        scroll.addView(page)
        return scroll
    }

    private fun buildSettingsPage(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }
        page.addView(label("Settings", 27f, PURPLE).apply {
            typeface = Typeface.DEFAULT_BOLD
        }, matchWrap())
        page.addView(label(
            "Configure SafeBrowse alerts, sensitivity, and tracker preferences.",
            13f, TEXT_MUTED
        ).apply { setPadding(0, dp(5), 0, dp(18)) }, matchWrap())

        page.addView(sectionTitle("Alert method"))
        modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        val notificationOption = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Status and prayer reminders only"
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
                ) openOverlaySettings()
                refreshSettingsUi()
            }
        }

        val alertCard = card()
        alertCard.addView(modeGroup, matchWrap())
        alertCard.addView(label(
            "The notification tray shows only Protection ON/OFF and prayer reminders. Content-detection warnings are not posted there; the popup option still shows an on-screen warning.",
            12f, TEXT_MUTED
        ).apply { setPadding(dp(2), dp(4), dp(2), dp(10)) }, matchWrap())
        permissionText = label("", 12f, TEXT_MUTED).apply {
            setPadding(dp(2), dp(8), dp(2), 0)
        }
        alertCard.addView(permissionText, matchWrap())
        alertCard.addView(makeTextButton("Allow popup warnings") {
            openOverlaySettings()
        }, matchWrap())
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
            "Lower values make the detector more sensitive and may increase false alerts. SafeBrowse checks the full screen first, then uses localized detection as an extra check. Matching results in 2 of 3 sampled frames usually trigger a warning.",
            12f, TEXT_MUTED
        ).apply { setPadding(0, dp(4), 0, 0) }, matchWrap())
        page.addView(sensitivityCard, cardParams())

        page.addView(sectionTitle("Warning message"))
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
            permissionText.text = "Your warning message has been saved."
        }, matchWrap())
        page.addView(messageCard, cardParams())

        page.addView(sectionTitle("Prayer-time location"))
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val locationCard = card()
        countryEditText = EditText(this).apply {
            textSize = 14f
            setSingleLine(true)
            hint = "Country"
            setText(prefs.getString(KEY_PRAYER_COUNTRY, "Pakistan"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        locationCard.addView(countryEditText, matchWrap())
        cityEditText = EditText(this).apply {
            textSize = 14f
            setSingleLine(true)
            hint = "City"
            setText(prefs.getString(KEY_PRAYER_CITY, "Karachi"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        locationCard.addView(cityEditText, matchWrap())
        locationCard.addView(makeTextButton("Save location & refresh prayer times") {
            savePrayerLocationAndRefresh()
        }, matchWrap())
        prayerLocationStatus = label(
            "Prayer times use the selected city. Local mosque timetables may differ slightly.",
            11f, TEXT_MUTED
        ).apply { setPadding(0, dp(4), 0, 0) }
        locationCard.addView(prayerLocationStatus, matchWrap())
        page.addView(locationCard, cardParams())

        page.addView(sectionTitle("Usage Access"))
        val usageCard = card()
        usageAccessText = label("", 12f, TEXT_MUTED)
        usageCard.addView(usageAccessText, matchWrap())
        usageCard.addView(makeTextButton("Open Usage Access settings") {
            openUsageAccessSettings()
        }, matchWrap())
        page.addView(usageCard, cardParams())

        page.addView(label(
            "Privacy: screen frames are processed on this device and discarded. SafeBrowse does not save screenshots, app names, URLs, or browsing history. Nafil check-offs and daily progress are stored locally. Prayer-time lookups send only the selected city and country to the prayer-time service.",
            12f, TEXT_MUTED
        ).apply { setPadding(dp(2), dp(10), dp(2), 0) }, matchWrap())

        scroll.addView(page)
        return scroll
    }

    private fun createNavButton(title: String, page: Int): TextView =
        TextView(this).apply {
            text = title
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(3), dp(3), dp(3), dp(3))
            isClickable = true
            isFocusable = true
            setOnClickListener { showPage(page) }
        }

    private fun showPage(page: Int) {
        currentPage = page
        homePageView.visibility = if (page == PAGE_HOME) View.VISIBLE else View.GONE
        nafilPageView.visibility = if (page == PAGE_NAFIL) View.VISIBLE else View.GONE
        settingsPageView.visibility = if (page == PAGE_SETTINGS) View.VISIBLE else View.GONE

        val navItems = listOf(
            homeNavButton to PAGE_HOME,
            nafilNavButton to PAGE_NAFIL,
            settingsNavButton to PAGE_SETTINGS
        )
        for ((button, target) in navItems) {
            val selected = target == page
            button.setTextColor(if (selected) PURPLE else TEXT_MUTED)
            button.background = GradientDrawable().apply {
                setColor(if (selected) 0xFFF0EDFF.toInt() else Color.TRANSPARENT)
                cornerRadius = dp(14).toFloat()
            }
            button.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (page == PAGE_NAFIL) refreshTrackerUi()
        if (page == PAGE_SETTINGS) refreshSettingsUi()
    }

    private fun selectedNightChoiceKey(): String =
        if (::nightChoiceSpinner.isInitialized && nightChoiceSpinner.selectedItemPosition == 1) "shukar" else "tauba"

    private fun activeNawafilDate(): LocalDate {
        val today = LocalDate.now()
        val fajr = getCachedPrayerTimes(today)?.fajr ?: LocalTime.of(5, 0)
        return if (LocalTime.now().isBefore(fajr)) today.minusDays(1) else today
    }

    private fun isHajatAvailable(trackerDay: LocalDate): Boolean {
        val today = LocalDate.now()
        val times = getCachedPrayerTimes(today) ?: return false
        val now = LocalTime.now()
        // Hajat opens at Fajr and stays available until the next Fajr boundary.
        return when (trackerDay) {
            today -> !now.isBefore(times.fajr)
            today.minusDays(1) -> now.isBefore(times.fajr)
            else -> false
        }
    }

    private fun isNightChoiceAvailable(trackerDay: LocalDate): Boolean {
        val today = LocalDate.now()
        val times = getCachedPrayerTimes(today) ?: return false
        val now = LocalTime.now()
        // LocalDate changes at midnight, so trackerDay == today naturally closes this window at 12:00 AM.
        return trackerDay == today && !now.isBefore(times.isha)
    }

    private fun isTahajjudAvailable(trackerDay: LocalDate): Boolean {
        val today = LocalDate.now()
        val now = LocalTime.now()
        val times = getCachedPrayerTimes(today) ?: return false
        return when (trackerDay) {
            today -> !now.isBefore(times.isha)
            today.minusDays(1) -> now.isBefore(times.fajr)
            else -> false
        }
    }

    private fun refreshHajatControl(database: TrackerDatabase, day: LocalDate) {
        if (!::hajatCheckBox.isInitialized) return
        val completed = database.getCompletionTime(day.toString(), "hajat") != null
        if (hajatCheckBox.isChecked != completed) hajatCheckBox.isChecked = completed
        val available = isHajatAvailable(day)
        hajatCheckBox.isEnabled = available || completed
        hajatCheckBox.setTextColor(if (completed) GREEN else if (available) TEXT_DARK else TEXT_MUTED)
        hajatCheckBox.buttonTintList = ColorStateList.valueOf(if (completed) GREEN else PURPLE)
    }

    private fun refreshNightChoiceControl() {
        if (!::nightChoiceCheckBox.isInitialized || !::nightChoiceSpinner.isInitialized) return
        val day = activeNawafilDate()
        val key = selectedNightChoiceKey()
        val database = TrackerDatabase.get(this)
        val storedKey = database.getNightChoiceKey(day.toString())
        val completed = storedKey == key || (key == "tauba" && storedKey == "tawbah")
        if (nightChoiceCheckBox.isChecked != completed) nightChoiceCheckBox.isChecked = completed
        val available = isNightChoiceAvailable(day)
        nightChoiceCheckBox.isEnabled = available || completed
        nightChoiceCheckBox.setTextColor(if (completed) GREEN else if (available) TEXT_DARK else TEXT_MUTED)
        nightChoiceCheckBox.buttonTintList = ColorStateList.valueOf(if (completed) GREEN else PURPLE)
        // Lock the dropdown after one option is recorded; uncheck first to switch choices.
        nightChoiceSpinner.isEnabled = available && storedKey == null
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

        val tomorrowTimes = getCachedPrayerTimes(LocalDate.now().plusDays(1))
        if (times != null && tomorrowTimes != null &&
            cachedDate == date && cachedCity == city && cachedCountry == country
        ) {
            renderPrayerTimes(times)
            PrayerReminderNotifications.refresh(this, scheduleNext = false)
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
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putString(KEY_PRAYER_CITY, city)
            .putString(KEY_PRAYER_COUNTRY, country)
        for (key in prefs.all.keys) {
            if (key.startsWith("prayer_fajr_") || key.startsWith("prayer_isha_")) {
                editor.remove(key)
            }
        }
        editor.apply()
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
                val tomorrow = try {
                    PrayerTimesRepository.fetch(city, country, date.plusDays(1))
                } catch (_: Exception) {
                    null
                }
                val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val editor = prefs.edit()
                    .putString(KEY_PRAYER_DATE, date.toString())
                    .putString(KEY_PRAYER_CITY, city)
                    .putString(KEY_PRAYER_COUNTRY, country)
                    .putString(KEY_PRAYER_FAJR, times.fajr.toString())
                    .putString(KEY_PRAYER_ISHA, times.isha.toString())
                    .putString("prayer_fajr_${date}", times.fajr.toString())
                    .putString("prayer_isha_${date}", times.isha.toString())
                if (tomorrow != null) {
                    editor.putString("prayer_fajr_${date.plusDays(1)}", tomorrow.fajr.toString())
                    editor.putString("prayer_isha_${date.plusDays(1)}", tomorrow.isha.toString())
                }
                editor.apply()
                mainHandler.post {
                    if (isFinishing || !::prayerTimesText.isInitialized) return@post
                    renderPrayerTimes(times)
                    prayerLocationStatus.text =
                        "Times loaded for $city, $country. Check against your local mosque timetable."
                    PrayerReminderNotifications.refresh(this, scheduleNext = false)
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
        val dateKey = date.toString()
        val datedFajr = prefs.getString("prayer_fajr_$dateKey", null)
        val datedIsha = prefs.getString("prayer_isha_$dateKey", null)
        if (datedFajr != null && datedIsha != null) {
            return try {
                PrayerTimes(LocalTime.parse(datedFajr), LocalTime.parse(datedIsha))
            } catch (_: Exception) {
                null
            }
        }
        if (prefs.getString(KEY_PRAYER_DATE, "") != dateKey) return null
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
        val trackerDay = activeNawafilDate()
        val database = TrackerDatabase.get(this)
        val dateLabel = trackerDay.format(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy"))

        trackerDayText.text = "Nafil tracker • $dateLabel"
        dayEndText.text = "Tracker day: Fajr to next Fajr"

        val times = getCachedPrayerTimes(nowDate)
        if (times == null) {
            prayerTimesText.text = "Fajr and Isha timings are loading. Check your city and country in Settings."
        } else {
            val formatter = DateTimeFormatter.ofPattern("h:mm a")
            prayerTimesText.text =
                "Today's prayer times  •  Fajr: ${times.fajr.format(formatter)}  •  Isha: ${times.isha.format(formatter)}"
        }

        val formatter = DateTimeFormatter.ofPattern("h:mm a")
        if (times != null) {
            val fajrLabel = times.fajr.format(formatter)
            val ishaLabel = times.isha.format(formatter)
            if (trackerDay == nowDate) {
                hajatTimingText.text = if (!LocalTime.now().isBefore(times.fajr)) {
                    "Available after Fajr ($fajrLabel) until the next Fajr."
                } else {
                    "The Hajat window opens after Fajr ($fajrLabel)."
                }
                nightChoiceTimingText.text =
                    "Available after Isha ($ishaLabel) until 12:00 AM (midnight). Choose only one."
                tahajjudTimingText.text =
                    "Available after Isha ($ishaLabel) until the next Fajr."
            } else {
                hajatTimingText.text = "Available for the previous tracker day until Fajr ($fajrLabel) this morning."
                nightChoiceTimingText.text = "The Tauba/Shukar window for this tracker day ended at 12:00 AM."
                tahajjudTimingText.text =
                    "Available after last night's Isha until Fajr ($fajrLabel) this morning."
            }
        } else {
            hajatTimingText.text = "Available after Fajr and before Isha. Prayer timings are loading."
            nightChoiceTimingText.text = "Available after Isha until 12:00 AM (midnight). Choose only one."
            tahajjudTimingText.text = "Available after Isha until the start of Fajr."
        }

        refreshHajatControl(database, trackerDay)

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingNightChoice = database.getNightChoiceKey(trackerDay.toString())
        val storedNightChoice = if (
            prefs.getString(KEY_SELECTED_NIGHT_CHOICE_DATE, "") == trackerDay.toString()
        ) prefs.getString(KEY_SELECTED_NIGHT_CHOICE, null) else null
        val selectedKey = when {
            storedNightChoice == "tauba" || storedNightChoice == "shukar" -> storedNightChoice
            existingNightChoice == "shukar" -> "shukar"
            else -> "tauba"
        }
        val selectionIndex = if (selectedKey == "shukar") 1 else 0
        if (nightChoiceSpinner.selectedItemPosition != selectionIndex) {
            nightChoiceSpinner.setSelection(selectionIndex, false)
        }
        prefs.edit()
            .putString(KEY_SELECTED_NIGHT_CHOICE_DATE, trackerDay.toString())
            .putString(KEY_SELECTED_NIGHT_CHOICE, selectedKey)
            .apply()
        refreshNightChoiceControl()

        val tahajjudDone = database.getCompletionTime(trackerDay.toString(), "tahajjud") != null
        val tahajjudAvailable = isTahajjudAvailable(trackerDay)
        if (tahajjudCheckBox.isChecked != tahajjudDone) {
            tahajjudCheckBox.isChecked = tahajjudDone
        }
        tahajjudCheckBox.isEnabled = tahajjudAvailable || tahajjudDone
        tahajjudCheckBox.setTextColor(
            if (tahajjudDone) GREEN else if (tahajjudAvailable) TEXT_DARK else TEXT_MUTED
        )
        tahajjudCheckBox.buttonTintList = ColorStateList.valueOf(
            if (tahajjudDone) GREEN else PURPLE
        )

        warningCountText.text = "Content warnings today: ${database.warningCount(nowDate)}"

        val calculator = UsageCoverageCalculator(this, database)
        if (calculator.hasUsageAccess()) {
            usageAccessText.text = "Usage Access is enabled. Only screen-on, unlocked time is used for the activity percentage."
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
                "Enable Usage Access in Settings to calculate SafeBrowse ON duration and percentage."
        }

        if (calendarMonth == null) calendarMonth = YearMonth.from(trackerDay)
        if (selectedHistoryDate == null) selectedHistoryDate = trackerDay
        refreshHistoryCalendar(database, trackerDay)
        PrayerReminderNotifications.refresh(this, scheduleNext = false)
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
                refreshHistoryCalendar(database, activeNawafilDate())
                requestProtectionNotificationRefresh()
            }
        }
    }

    private fun refreshHistoryCalendar(database: TrackerDatabase, activeDay: LocalDate) {
        if (!::historyContainer.isInitialized) return
        if (calendarMonth == null) calendarMonth = YearMonth.from(activeDay)
        if (selectedHistoryDate == null) selectedHistoryDate = activeDay

        val month = calendarMonth ?: YearMonth.from(activeDay)
        historyContainer.removeAllViews()

        val monthHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val previous = label("‹", 28f, PURPLE).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                calendarMonth = (calendarMonth ?: month).minusMonths(1)
                selectedHistoryDate = calendarMonth!!.atEndOfMonth()
                refreshHistoryCalendar(database, activeDay)
            }
        }
        monthHeader.addView(previous, LinearLayout.LayoutParams(dp(48), dp(42)))
        calendarMonthLabel = label(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), 15f, TEXT_DARK).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        monthHeader.addView(calendarMonthLabel, LinearLayout.LayoutParams(0, dp(42), 1f))
        val next = label("›", 28f, PURPLE).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            isClickable = true
            isFocusable = true
            isEnabled = month < YearMonth.from(activeDay)
            alpha = if (isEnabled) 1f else 0.3f
            setOnClickListener {
                if (calendarMonth!! < YearMonth.from(activeDay)) {
                    calendarMonth = calendarMonth!!.plusMonths(1)
                    selectedHistoryDate = if (calendarMonth == YearMonth.from(activeDay)) {
                        activeDay
                    } else {
                        calendarMonth!!.atEndOfMonth()
                    }
                    refreshHistoryCalendar(database, activeDay)
                }
            }
        }
        monthHeader.addView(next, LinearLayout.LayoutParams(dp(48), dp(42)))
        historyContainer.addView(monthHeader, matchWrap())

        calendarGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val weekdays = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        val weekdayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        weekdays.forEach { dayName ->
            weekdayRow.addView(label(dayName, 10f, TEXT_MUTED).apply {
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, dp(30), 1f))
        }
        calendarGrid.addView(weekdayRow, matchWrap())

        val firstOffset = month.atDay(1).dayOfWeek.value - 1
        var slot = 0
        while (slot < 42) {
            val weekRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            repeat(7) {
                val dayNumber = slot - firstOffset + 1
                val cell = if (dayNumber in 1..month.lengthOfMonth()) {
                    val date = month.atDay(dayNumber)
                    val dayKey = date.toString()
                    val hajatDone = database.getCompletionTime(dayKey, "hajat") != null
                    val nightChoice = database.getNightChoiceKey(dayKey)
                    val tahajjudDone = database.getCompletionTime(dayKey, "tahajjud") != null
                    val count = (if (hajatDone) 1 else 0) +
                        (if (nightChoice != null) 1 else 0) +
                        (if (tahajjudDone) 1 else 0)
                    val selected = date == selectedHistoryDate
                    val future = date.isAfter(activeDay)
                    val cellColor = when {
                        selected -> PURPLE
                        count == 3 -> 0xFFD9F0E3.toInt()
                        count > 0 -> 0xFFE9F5ED.toInt()
                        future -> 0xFFF7F6F9.toInt()
                        date == activeDay -> 0xFFF0EDFF.toInt()
                        else -> 0xFFFCECEA.toInt()
                    }
                    TextView(this).apply {
                        text = "$dayNumber\n${if (future) "" else "$count/3"}"
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setTextColor(if (selected) Color.WHITE else if (future) 0xFFB7B2C0.toInt() else TEXT_DARK)
                        background = GradientDrawable().apply {
                            setColor(cellColor)
                            cornerRadius = dp(9).toFloat()
                        }
                        isEnabled = !future
                        isClickable = !future
                        isFocusable = !future
                        setOnClickListener {
                            selectedHistoryDate = date
                            refreshHistoryCalendar(database, activeDay)
                        }
                    }
                } else {
                    TextView(this)
                }
                val params = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                }
                weekRow.addView(cell, params)
                slot++
            }
            calendarGrid.addView(weekRow, matchWrap())
        }
        historyContainer.addView(calendarGrid, matchWrap())

        historyContainer.addView(label(
            "Green = at least one completed • Purple = selected • 0/3 to 3/3 = daily progress",
            10f, TEXT_MUTED
        ).apply { setPadding(0, dp(6), 0, dp(8)) }, matchWrap())

        val selectedDate = selectedHistoryDate ?: activeDay
        val detailDateText = selectedDate.format(DateTimeFormatter.ofPattern("EEEE, dd MMMM yyyy"))
        val hajatDone = database.getCompletionTime(selectedDate.toString(), "hajat") != null
        val nightChoice = database.getNightChoiceKey(selectedDate.toString())
        val tahajjudDone = database.getCompletionTime(selectedDate.toString(), "tahajjud") != null
        val count = (if (hajatDone) 1 else 0) +
            (if (nightChoice != null) 1 else 0) +
            (if (tahajjudDone) 1 else 0)
        val nightLabel = when (nightChoice) {
            "tauba", "tawbah" -> "Salat ul Tauba"
            "shukar" -> "Salat ul Shukar"
            else -> "Not recorded"
        }
        val warnings = database.warningCount(selectedDate)
        val coverage = database.getCoverage(selectedDate)
        val details = "$detailDateText\n" +
            "Salat ul Hajat: ${if (hajatDone) "Completed" else "Not recorded"}\n" +
            "Salat ul Tauba / Shukar: $nightLabel\n" +
            "Tahajjud: ${if (tahajjudDone) "Completed" else "Not recorded"}\n" +
            "Nafil progress: $count/3  •  Warnings: $warnings\n" +
            "SafeBrowse ON: ${coverage?.let { if (it.screenActiveMillis > 0L) "${formatDuration(it.protectedMillis)} (${it.percent}%)" else "—" } ?: "—"}"
        historyDetail = label(details, 12f, TEXT_DARK).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(0xFFF7F5FB.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), 0xFFE9E6F0.toInt())
            }
        }
        historyContainer.addView(historyDetail, matchWrap())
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

        if (::usageAccessText.isInitialized) {
            val usageAllowed = UsageCoverageCalculator(this, TrackerDatabase.get(this)).hasUsageAccess()
            usageAccessText.text = if (usageAllowed) {
                "Usage Access is enabled. SafeBrowse can calculate its ON duration during unlocked phone use."
            } else {
                "Usage Access is not enabled. Allow it to calculate SafeBrowse ON duration and percentage."
            }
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
