package com.safebrowse.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.safebrowse.android.Palette.AMBER_TEXT
import com.safebrowse.android.Palette.AMBER_TINT
import com.safebrowse.android.Palette.BACKGROUND
import com.safebrowse.android.Palette.GREEN
import com.safebrowse.android.Palette.GREEN_TINT
import com.safebrowse.android.Palette.INDIGO
import com.safebrowse.android.Palette.OUTLINE
import com.safebrowse.android.Palette.PURPLE
import com.safebrowse.android.Palette.PURPLE_TINT
import com.safebrowse.android.Palette.SURFACE
import com.safebrowse.android.Palette.TEXT_DARK
import com.safebrowse.android.Palette.TEXT_DISABLED
import com.safebrowse.android.Palette.TEXT_MUTED
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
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
        private const val TRANSITION_MS = 4_000L
        private const val STATE_PAGE = "current_page"
        private const val PAGE_HOME = 0
        private const val PAGE_NAFIL = 1
        private const val PAGE_SETTINGS = 2
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    // Home
    private lateinit var protectionDial: ProtectionDialView
    private lateinit var stateTitle: TextView
    private lateinit var stateDescription: TextView
    private var isRequestingCapture = false
    private var homeNotice: String? = null
    private var transitionToActive = false
    private var transitionUntil = 0L

    // Nafil Tracker
    private lateinit var trackerDayText: TextView
    private lateinit var progressText: TextView
    private lateinit var progressSegments: List<View>
    private lateinit var fajrTimeText: TextView
    private lateinit var ishaTimeText: TextView
    private lateinit var prayerTimesText: TextView
    private lateinit var hajatCheckBox: CheckBox
    private lateinit var hajatTimingText: TextView
    private lateinit var nightChoiceCheckBox: CheckBox
    private lateinit var nightChoiceUrduText: TextView
    private lateinit var nightChoiceTimingText: TextView
    private lateinit var taubaOption: TextView
    private lateinit var shukarOption: TextView
    private lateinit var tahajjudCheckBox: CheckBox
    private lateinit var tahajjudTimingText: TextView
    private lateinit var warningCountText: TextView
    private lateinit var onTimeText: TextView
    private lateinit var onPercentText: TextView
    private lateinit var usagePrompt: View
    private lateinit var historyContainer: LinearLayout
    private var nightChoice = "tauba"
    private var calendarMonth: YearMonth? = null
    private var selectedHistoryDate: LocalDate? = null

    // Settings
    private lateinit var modeGroup: RadioGroup
    private lateinit var popupPermissionBox: View
    private lateinit var thresholdText: TextView
    private lateinit var thresholdSeekBar: SeekBar
    private lateinit var warningEditText: EditText
    private lateinit var prayerLocationStatus: TextView
    private lateinit var cityEditText: EditText
    private lateinit var countryEditText: EditText
    private lateinit var usageAccessText: TextView
    private var syncingModeGroup = false

    // Navigation
    private lateinit var homePageView: View
    private lateinit var nafilPageView: View
    private lateinit var settingsPageView: View
    private lateinit var navItems: List<NavItem>
    private var currentPage = PAGE_HOME

    private class NavItem(val page: Int, val view: View, val icon: ImageView, val text: TextView)

    private val trackerExecutor = Executors.newSingleThreadExecutor()
    private val prayerExecutor = Executors.newSingleThreadExecutor()
    private var coverageRefreshInFlight = false
    private var lastTrackerRefreshAt = 0L

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing && ::protectionDial.isInitialized) {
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
        buildScreen(savedInstanceState?.getInt(STATE_PAGE) ?: PAGE_HOME)
        ScreenCaptureService.syncProtectionStatus(this)
        refreshProtectionUi()
        PrayerReminderNotifications.refresh(this, scheduleNext = true)
        loadPrayerTimesIfNeeded()
        refreshTrackerUi()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_PAGE, currentPage)
    }

    override fun onResume() {
        super.onResume()
        if (::protectionDial.isInitialized) {
            ScreenCaptureService.syncProtectionStatus(this)
            refreshProtectionUi()
            refreshSettingsUi()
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

    private fun buildScreen(startPage: Int) {
        val root = column().apply { setBackgroundColor(BACKGROUND) }

        val pageHost = FrameLayout(this)
        homePageView = buildHomePage()
        nafilPageView = buildNafilPage()
        settingsPageView = buildSettingsPage()
        for (page in listOf(homePageView, nafilPageView, settingsPageView)) {
            pageHost.addView(page, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        root.addView(pageHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val bottomNav = column().apply { setBackgroundColor(SURFACE) }
        bottomNav.addView(divider(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
        ))
        navItems = listOf(
            createNavItem("Home", R.drawable.ic_nav_home, PAGE_HOME),
            createNavItem("Nafil Tracker", R.drawable.ic_nav_nafil, PAGE_NAFIL),
            createNavItem("Settings", R.drawable.ic_nav_settings, PAGE_SETTINGS)
        )
        val navRow = row().apply { setPadding(dp(8), dp(6), dp(8), dp(6)) }
        navItems.forEach { navRow.addView(it.view, weighted()) }
        bottomNav.addView(navRow, matchWrap())
        root.addView(bottomNav, matchWrap())

        // Keep content clear of the status bar, the system navigation and the keyboard.
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
                val typing = keyboard > bars.bottom
                pageHost.setPadding(bars.left, bars.top, bars.right, if (typing) keyboard else 0)
                navRow.setPadding(dp(8) + bars.left, dp(6), dp(8) + bars.right, dp(6) + bars.bottom)
                bottomNav.visibility = if (typing) View.GONE else View.VISIBLE
            } else {
                @Suppress("DEPRECATION")
                root.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                )
            }
            insets
        }

        setContentView(root)
        root.requestApplyInsets()
        showPage(startPage)
        refreshSettingsUi()
    }

    /** A scrolling page with the same margins everywhere. */
    private fun scrollPage(content: LinearLayout) = ScrollView(this).apply {
        isFillViewport = true
        content.setPadding(dp(20), dp(20), dp(20), dp(28))
        addView(content)
    }

    private fun pageTitle(value: String) = label(value, 26f, TEXT_DARK, bold = true).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }

    private fun sectionTitle(value: String) = label(value, 17f, TEXT_DARK, bold = true).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }

    private fun buildHomePage(): View {
        val page = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        page.addView(pageTitle("SafeBrowse"), matchWrap())
        page.addView(label("Private, on-device protection", 14f, TEXT_MUTED), matchWrap(dp(2)))

        page.addView(View(this), LinearLayout.LayoutParams(1, dp(24), 1f))

        protectionDial = ProtectionDialView(this).apply {
            setOnClickListener { onProtectionButtonPressed() }
        }
        page.addView(protectionDial, LinearLayout.LayoutParams(dp(264), dp(264)))

        stateTitle = label("Protection is OFF", 26f, TEXT_DARK, bold = true).apply {
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        page.addView(stateTitle, matchWrap(dp(28)))

        stateDescription = label("Your screen is not being checked.", 16f, TEXT_MUTED).apply {
            gravity = Gravity.CENTER
            minLines = 2
        }
        page.addView(stateDescription, matchWrap(dp(6)))

        page.addView(View(this), LinearLayout.LayoutParams(1, 0, 1.4f))
        return scrollPage(page)
    }

    private fun buildNafilPage(): View {
        val page = column()
        page.addView(pageTitle("Nafil Tracker"), matchWrap())
        page.addView(buildProgressCard(), matchWrap(dp(16)))

        val prayers = card().apply { setPadding(dp(16), dp(6), dp(16), dp(6)) }

        hajatCheckBox = prayerCheckBox("Salat ul Hajat") { completed ->
            val day = activeNawafilDate()
            if (!completed || isHajatAvailable(day)) {
                TrackerDatabase.get(this).setCompleted(day.toString(), "hajat", completed)
            }
        }
        hajatTimingText = label("", 14f, TEXT_MUTED)
        prayers.addView(prayerRow(
            hajatCheckBox, label("نمازِ حاجت", 16f, TEXT_MUTED), hajatTimingText
        ), matchWrap())
        prayers.addView(divider(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        nightChoiceCheckBox = prayerCheckBox("Salat ul Tauba") { completed ->
            val day = activeNawafilDate()
            if (!completed || isNightChoiceAvailable(day)) {
                TrackerDatabase.get(this)
                    .setNightChoiceCompleted(day.toString(), nightChoice, completed)
            }
        }
        nightChoiceUrduText = label("نمازِ توبہ", 16f, TEXT_MUTED)
        nightChoiceTimingText = label("", 14f, TEXT_MUTED)
        val nightRow = prayerRow(nightChoiceCheckBox, nightChoiceUrduText, nightChoiceTimingText)
        taubaOption = choiceOption("Tauba", "tauba")
        shukarOption = choiceOption("Shukar", "shukar")
        val choices = row().apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(BACKGROUND, 14, OUTLINE)
            addView(taubaOption, weighted())
            addView(shukarOption, weighted())
        }
        nightRow.addView(label("Choose one for tonight", 13f, TEXT_MUTED), matchWrap(dp(10)))
        nightRow.addView(choices, matchWrap(dp(6)))
        prayers.addView(nightRow, matchWrap())
        prayers.addView(divider(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        tahajjudCheckBox = prayerCheckBox("Tahajjud") { completed ->
            val day = activeNawafilDate()
            if (!completed || isTahajjudAvailable(day)) {
                TrackerDatabase.get(this).setCompleted(day.toString(), "tahajjud", completed)
            }
        }
        tahajjudTimingText = label("", 14f, TEXT_MUTED)
        prayers.addView(prayerRow(
            tahajjudCheckBox, label("تہجد", 16f, TEXT_MUTED), tahajjudTimingText
        ), matchWrap())
        page.addView(prayers, matchWrap(dp(12)))

        page.addView(sectionTitle("Calendar"), matchWrap(dp(24)))
        historyContainer = card()
        page.addView(historyContainer, matchWrap(dp(10)))

        page.addView(sectionTitle("SafeBrowse today"), matchWrap(dp(24)))
        page.addView(buildActivityCard(), matchWrap(dp(10)))
        return scrollPage(page)
    }

    private fun buildProgressCard(): View {
        val onDark = 0xFFCFC7F2.toInt()
        val card = column().apply {
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = rounded(INDIGO, 20)
        }
        trackerDayText = label("", 14f, onDark)
        card.addView(trackerDayText, matchWrap())
        progressText = label("0 of 3 done", 24f, Color.WHITE, bold = true)
        card.addView(progressText, matchWrap(dp(2)))

        val bar = row()
        progressSegments = List(3) { index ->
            View(this).also {
                bar.addView(it, LinearLayout.LayoutParams(0, dp(8), 1f).apply {
                    if (index > 0) marginStart = dp(6)
                })
            }
        }
        card.addView(bar, matchWrap(dp(12)))

        val times = row()
        fun timeColumn(name: String): TextView {
            val value = label("--:--", 18f, Color.WHITE, bold = true)
            times.addView(column().apply {
                addView(label(name, 13f, onDark), matchWrap())
                addView(value, matchWrap())
            }, weighted())
            return value
        }
        fajrTimeText = timeColumn("Fajr")
        ishaTimeText = timeColumn("Isha")
        card.addView(times, matchWrap(dp(16)))

        prayerTimesText = label("", 13f, onDark)
        card.addView(prayerTimesText, matchWrap(dp(8)))
        return card
    }

    private fun buildActivityCard(): View {
        val card = card()
        val stats = row().apply { gravity = Gravity.TOP }
        fun stat(name: String): TextView {
            val value = label("–", 20f, TEXT_DARK, bold = true)
            stats.addView(column().apply {
                addView(value, matchWrap())
                addView(label(name, 13f, TEXT_MUTED), matchWrap())
            }, weighted())
            return value
        }
        warningCountText = stat("Warnings")
        onTimeText = stat("Time ON")
        onPercentText = stat("Of phone use")
        card.addView(stats, matchWrap())

        usagePrompt = column().apply {
            addView(label(
                "Allow Usage Access to see how long SafeBrowse was ON while you used your phone.",
                14f, TEXT_MUTED
            ), matchWrap())
            addView(actionButton("Allow Usage Access") { openUsageAccessSettings() }, matchWrap(dp(10)))
        }
        card.addView(usagePrompt, matchWrap(dp(14)))
        return card
    }

    private fun prayerCheckBox(name: String, onToggle: (Boolean) -> Unit) = CheckBox(this).apply {
        text = name
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        minHeight = dp(44)
        setPadding(dp(8), 0, 0, 0)
        setOnClickListener {
            onToggle(isChecked)
            refreshTrackerUi()
        }
    }

    /** Checkbox and Urdu name on one line, with the time window underneath. */
    private fun prayerRow(checkBox: CheckBox, urdu: TextView, timing: TextView): LinearLayout {
        val top = row()
        top.addView(checkBox, weighted())
        top.addView(urdu)
        timing.setPaddingRelative(dp(40), 0, 0, 0)
        return column().apply {
            setPadding(0, dp(10), 0, dp(14))
            addView(top, matchWrap())
            addView(timing, matchWrap())
            setOnClickListener { if (checkBox.isEnabled) checkBox.performClick() }
            // The checkbox already speaks for the row in screen readers.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun choiceOption(name: String, key: String) = label(name, 15f, TEXT_MUTED).apply {
        gravity = Gravity.CENTER
        minHeight = dp(44)
        setOnClickListener {
            nightChoice = key
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SELECTED_NIGHT_CHOICE_DATE, activeNawafilDate().toString())
                .putString(KEY_SELECTED_NIGHT_CHOICE, key)
                .apply()
            refreshNightChoiceControl()
        }
    }

    private fun buildSettingsPage(): View {
        val page = column()
        page.addView(pageTitle("Settings"), matchWrap())

        page.addView(sectionTitle("When something is detected"), matchWrap(dp(20)))
        page.addView(buildAlertCard(), matchWrap(dp(10)))

        page.addView(sectionTitle("Warning message"), matchWrap(dp(24)))
        page.addView(buildMessageCard(), matchWrap(dp(10)))

        page.addView(sectionTitle("Detection sensitivity"), matchWrap(dp(24)))
        page.addView(buildSensitivityCard(), matchWrap(dp(10)))

        page.addView(sectionTitle("Prayer-time location"), matchWrap(dp(24)))
        page.addView(buildLocationCard(), matchWrap(dp(10)))

        page.addView(sectionTitle("Usage Access"), matchWrap(dp(24)))
        val usageCard = card()
        usageAccessText = label("", 14f, TEXT_MUTED)
        usageCard.addView(usageAccessText, matchWrap())
        usageCard.addView(actionButton("Open Usage Access settings") {
            openUsageAccessSettings()
        }, matchWrap(dp(12)))
        page.addView(usageCard, matchWrap(dp(10)))

        page.addView(sectionTitle("Privacy"), matchWrap(dp(24)))
        page.addView(label(
            "Screen frames are checked on this phone and then discarded. SafeBrowse does not save screenshots, app names, web addresses or browsing history. Your nafil record stays on this phone. Only your city and country are sent, to look up prayer times.",
            14f, TEXT_MUTED
        ), matchWrap(dp(8)))
        return scrollPage(page)
    }

    private fun buildAlertCard(): View {
        val card = card().apply { setPadding(dp(12), dp(8), dp(16), dp(12)) }
        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            addView(modeOption(
                MODE_NOTIFICATION, "Status and prayer reminders only",
                "No warning is shown. Warnings are still counted."
            ), matchWrap())
            addView(modeOption(
                MODE_POPUP, "5-second warning popup",
                "Covers the screen with your warning message."
            ), matchWrap())
            setOnCheckedChangeListener { group, checkedId ->
                if (syncingModeGroup) return@setOnCheckedChangeListener
                val chosen = group.findViewById<RadioButton>(checkedId)?.tag as? String
                    ?: return@setOnCheckedChangeListener
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_ALERT_MODE, chosen).apply()
                if (chosen == MODE_POPUP && !Settings.canDrawOverlays(this@MainActivity)) {
                    openOverlaySettings()
                }
                refreshSettingsUi()
            }
        }
        card.addView(modeGroup, matchWrap())

        popupPermissionBox = column().apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(AMBER_TINT, 14)
            addView(label(
                "The popup cannot appear yet. Allow SafeBrowse to display over other apps.",
                14f, AMBER_TEXT
            ), matchWrap())
            addView(actionButton("Allow popup", filled = true) { openOverlaySettings() }, matchWrap(dp(10)))
        }
        card.addView(popupPermissionBox, matchWrap(dp(8)).apply { marginStart = dp(4) })
        return card
    }

    private fun modeOption(mode: String, title: String, description: String) =
        RadioButton(this).apply {
            id = View.generateViewId()
            tag = mode
            textSize = 16f
            setTextColor(TEXT_DARK)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(8), dp(10), 0, dp(10))
            buttonTintList = ColorStateList.valueOf(PURPLE)
            val full = "$title\n$description"
            text = SpannableString(full).apply {
                val flag = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                @Suppress("DEPRECATION")
                val small = (14 * resources.displayMetrics.scaledDensity).toInt()
                setSpan(StyleSpan(Typeface.BOLD), 0, title.length, flag)
                setSpan(AbsoluteSizeSpan(small), title.length + 1, full.length, flag)
                setSpan(ForegroundColorSpan(TEXT_MUTED), title.length + 1, full.length, flag)
            }
        }

    private fun buildMessageCard(): View {
        val card = card()
        warningEditText = inputField(DEFAULT_WARNING).apply {
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
        }
        card.addView(warningEditText, matchWrap())
        card.addView(actionButton("Save message") {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(
                    KEY_CUSTOM_WARNING_MESSAGE,
                    warningEditText.text.toString().trim().take(240)
                )
                .apply()
            closeKeyboard(warningEditText)
            Toast.makeText(this, "Warning message saved", Toast.LENGTH_SHORT).show()
        }, matchWrap(dp(12)))
        return card
    }

    private fun buildSensitivityCard(): View {
        val card = card()
        thresholdText = label("", 22f, TEXT_DARK, bold = true)
        card.addView(thresholdText, matchWrap())
        thresholdSeekBar = SeekBar(this).apply {
            max = 49
            progress = DEFAULT_THRESHOLD - 50
            contentDescription = "Detection threshold"
            progressTintList = ColorStateList.valueOf(PURPLE)
            thumbTintList = ColorStateList.valueOf(PURPLE)
            minimumHeight = dp(48)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progress + 50
                    thresholdText.text = "$value%"
                    if (fromUser) {
                        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit().putInt(KEY_DETECTION_THRESHOLD, value).apply()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        card.addView(thresholdSeekBar, matchWrap())
        val ends = row()
        ends.addView(label("More warnings", 13f, TEXT_MUTED), weighted())
        ends.addView(label("Fewer warnings", 13f, TEXT_MUTED).apply { gravity = Gravity.END }, weighted())
        card.addView(ends, matchWrap())
        card.addView(label(
            "How sure SafeBrowse must be before it warns you. A lower number catches more, but may also give more false warnings.",
            14f, TEXT_MUTED
        ), matchWrap(dp(12)))
        return card
    }

    private fun buildLocationCard(): View {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val card = card()
        val fields = row().apply { gravity = Gravity.TOP }
        fun field(name: String, saved: String?): EditText {
            val input = inputField(name).apply {
                id = View.generateViewId()
                setSingleLine(true)
                setText(saved)
            }
            fields.addView(column().apply {
                addView(label(name, 14f, TEXT_DARK).apply { labelFor = input.id }, matchWrap())
                addView(input, matchWrap(dp(4)))
            }, weighted().apply { if (fields.childCount > 0) marginStart = dp(10) })
            return input
        }
        cityEditText = field("City", prefs.getString(KEY_PRAYER_CITY, "Karachi"))
        countryEditText = field("Country", prefs.getString(KEY_PRAYER_COUNTRY, "Pakistan"))
        card.addView(fields, matchWrap())
        card.addView(actionButton("Save and update prayer times") {
            closeKeyboard(cityEditText)
            savePrayerLocationAndRefresh()
        }, matchWrap(dp(12)))
        prayerLocationStatus = label(
            "Your local mosque's timetable may differ slightly.", 14f, TEXT_MUTED
        )
        card.addView(prayerLocationStatus, matchWrap(dp(10)))
        return card
    }

    private fun closeKeyboard(view: View) {
        currentFocus?.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun createNavItem(title: String, iconRes: Int, page: Int): NavItem {
        val icon = ImageView(this).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.CENTER
        }
        val text = label(title, 12f, TEXT_MUTED).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val item = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
            background = ripple(null, 14)
            addView(icon, LinearLayout.LayoutParams(dp(60), dp(30)))
            addView(text, matchWrap(dp(3)))
            setOnClickListener { showPage(page) }
        }
        return NavItem(page, item, icon, text)
    }

    private fun showPage(page: Int) {
        currentPage = page
        homePageView.visibility = if (page == PAGE_HOME) View.VISIBLE else View.GONE
        nafilPageView.visibility = if (page == PAGE_NAFIL) View.VISIBLE else View.GONE
        settingsPageView.visibility = if (page == PAGE_SETTINGS) View.VISIBLE else View.GONE

        for (item in navItems) {
            val selected = item.page == page
            val color = if (selected) PURPLE else TEXT_MUTED
            item.view.isSelected = selected
            item.icon.imageTintList = ColorStateList.valueOf(color)
            item.icon.background = if (selected) rounded(PURPLE_TINT, 15) else null
            item.text.setTextColor(color)
            item.text.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (page == PAGE_NAFIL) refreshTrackerUi()
        if (page == PAGE_SETTINGS) refreshSettingsUi()
    }

    private fun activeNawafilDate(): LocalDate {
        val today = LocalDate.now()
        val fajr = getCachedPrayerTimes(today)?.fajr ?: LocalTime.of(5, 0)
        return if (LocalTime.now().isBefore(fajr)) today.minusDays(1) else today
    }

    private fun isHajatAvailable(trackerDay: LocalDate): Boolean {
        val today = LocalDate.now()
        val times = getCachedPrayerTimes(today) ?: return false
        val now = LocalTime.now()
        // Hajat is available only on the same calendar day: Fajr until Isha.
        return trackerDay == today &&
            !now.isBefore(times.fajr) &&
            now.isBefore(times.isha)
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

    private fun renderPrayerCheckBox(checkBox: CheckBox, completed: Boolean, available: Boolean) {
        if (checkBox.isChecked != completed) checkBox.isChecked = completed
        checkBox.isEnabled = available || completed
        checkBox.setTextColor(if (available || completed) TEXT_DARK else TEXT_MUTED)
        checkBox.buttonTintList = ColorStateList.valueOf(
            if (completed) GREEN else if (available) PURPLE else TEXT_DISABLED
        )
    }

    private fun renderPrayerTiming(view: TextView, completed: Boolean, available: Boolean, window: String) {
        view.text = if (completed) "Completed" else window
        view.setTextColor(if (completed) GREEN else if (available) PURPLE else TEXT_MUTED)
    }

    private fun refreshNightChoiceControl() {
        if (!::nightChoiceCheckBox.isInitialized) return
        val day = activeNawafilDate()
        val storedKey = TrackerDatabase.get(this).getNightChoiceKey(day.toString())
        val completed = storedKey == nightChoice || (nightChoice == "tauba" && storedKey == "tawbah")
        val available = isNightChoiceAvailable(day)

        nightChoiceCheckBox.text = if (nightChoice == "shukar") "Salat ul Shukar" else "Salat ul Tauba"
        nightChoiceUrduText.text = if (nightChoice == "shukar") "نمازِ شکر" else "نمازِ توبہ"
        renderPrayerCheckBox(nightChoiceCheckBox, completed, available)
        val isha = getCachedPrayerTimes(LocalDate.now())?.isha?.let(::formatTime)
        renderPrayerTiming(nightChoiceTimingText, completed, available, when {
            available -> "Open now, until midnight"
            day != LocalDate.now() -> "Closed at midnight"
            isha != null -> "Opens at Isha, $isha"
            else -> "From Isha until midnight"
        })

        // Lock the choice after one option is recorded; uncheck first to switch.
        val canChoose = available && storedKey == null
        for ((option, key) in listOf(taubaOption to "tauba", shukarOption to "shukar")) {
            val selected = key == nightChoice
            option.isEnabled = canChoose
            option.isSelected = selected
            option.background = if (selected) {
                rounded(SURFACE, 10, if (canChoose) PURPLE else OUTLINE)
            } else null
            option.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            option.setTextColor(if (selected && canChoose) PURPLE else TEXT_MUTED)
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
            .remove(KEY_PRAYER_DATE)
            .remove(KEY_PRAYER_FAJR)
            .remove(KEY_PRAYER_ISHA)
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
        prayerTimesText.text = "Loading today's prayer times…"
        prayerLocationStatus.text = "Getting prayer times for $city, $country…"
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
                        "Updated for $city, $country. Your local mosque's timetable may differ slightly."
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

    private fun formatTime(time: LocalTime): String =
        time.format(DateTimeFormatter.ofPattern("h:mm a"))

    private fun renderPrayerTimes(times: PrayerTimes) {
        fajrTimeText.text = formatTime(times.fajr)
        ishaTimeText.text = formatTime(times.isha)
        val city = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PRAYER_CITY, "Karachi").orEmpty()
        prayerTimesText.text = "$city. Each day runs from Fajr to the next Fajr."
    }

    private fun refreshTrackerUi() {
        if (!::trackerDayText.isInitialized) return

        val nowDate = LocalDate.now()
        val trackerDay = activeNawafilDate()
        val dayKey = trackerDay.toString()
        val database = TrackerDatabase.get(this)
        trackerDayText.text = trackerDay.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy"))

        val times = getCachedPrayerTimes(nowDate)
        if (times == null) {
            fajrTimeText.text = "--:--"
            ishaTimeText.text = "--:--"
            prayerTimesText.text =
                "Prayer times are not loaded yet. Check your internet, and your city in Settings."
        } else {
            renderPrayerTimes(times)
        }

        val hajatDone = database.getCompletionTime(dayKey, "hajat") != null
        val hajatAvailable = isHajatAvailable(trackerDay)
        renderPrayerCheckBox(hajatCheckBox, hajatDone, hajatAvailable)
        renderPrayerTiming(hajatTimingText, hajatDone, hajatAvailable, when {
            times == null -> "Required daily, from Fajr until Isha"
            hajatAvailable -> "Required daily. Open until ${formatTime(times.isha)}"
            else -> "Required daily. Closed at Isha"
        })

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingNightChoice = database.getNightChoiceKey(dayKey)
        val storedNightChoice = if (
            prefs.getString(KEY_SELECTED_NIGHT_CHOICE_DATE, "") == dayKey
        ) prefs.getString(KEY_SELECTED_NIGHT_CHOICE, null) else null
        nightChoice = when {
            storedNightChoice == "tauba" || storedNightChoice == "shukar" -> storedNightChoice
            existingNightChoice == "shukar" -> "shukar"
            else -> "tauba"
        }
        prefs.edit()
            .putString(KEY_SELECTED_NIGHT_CHOICE_DATE, dayKey)
            .putString(KEY_SELECTED_NIGHT_CHOICE, nightChoice)
            .apply()
        refreshNightChoiceControl()

        val tahajjudDone = database.getCompletionTime(dayKey, "tahajjud") != null
        val tahajjudAvailable = isTahajjudAvailable(trackerDay)
        renderPrayerCheckBox(tahajjudCheckBox, tahajjudDone, tahajjudAvailable)
        renderPrayerTiming(tahajjudTimingText, tahajjudDone, tahajjudAvailable, when {
            times == null -> "From Isha until Fajr"
            tahajjudAvailable && trackerDay == nowDate -> "Open now, until Fajr tomorrow"
            tahajjudAvailable -> "Open now, until Fajr at ${formatTime(times.fajr)}"
            else -> "Opens at Isha, ${formatTime(times.isha)}"
        })

        val doneCount = listOf(hajatDone, existingNightChoice != null, tahajjudDone).count { it }
        progressText.text = if (doneCount == 3) "All 3 done" else "$doneCount of 3 done"
        progressSegments.forEachIndexed { index, segment ->
            segment.background = rounded(if (index < doneCount) 0xFF7BE0AE.toInt() else 0x33FFFFFF, 4)
        }

        warningCountText.text = database.warningCount(nowDate).toString()
        val hasUsageAccess = UsageCoverageCalculator(this, database).hasUsageAccess()
        usagePrompt.visibility = if (hasUsageAccess) View.GONE else View.VISIBLE
        renderCoverage(if (hasUsageAccess) database.getCoverage(nowDate) else null)
        if (hasUsageAccess) refreshCoverageSnapshot(nowDate)

        refreshHistoryCalendar(database, trackerDay)
        PrayerReminderNotifications.refresh(this, scheduleNext = false)
    }

    private fun renderCoverage(snapshot: CoverageSnapshot?) {
        val known = snapshot != null && snapshot.screenActiveMillis > 0L
        onTimeText.text = if (known) formatDuration(snapshot!!.protectedMillis) else "–"
        onPercentText.text = if (known) "${snapshot!!.percent}%" else "–"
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
                if (isFinishing || !::onTimeText.isInitialized) return@post
                renderCoverage(result)
                refreshHistoryCalendar(database, activeNawafilDate())
                requestProtectionNotificationRefresh()
            }
        }
    }

    private fun refreshHistoryCalendar(database: TrackerDatabase, activeDay: LocalDate) {
        if (!::historyContainer.isInitialized) return
        val month = calendarMonth ?: YearMonth.from(activeDay).also { calendarMonth = it }
        val selectedDate = selectedHistoryDate ?: activeDay.also { selectedHistoryDate = it }
        val activeMonth = YearMonth.from(activeDay)

        fun openMonth(target: YearMonth) {
            calendarMonth = target
            selectedHistoryDate = if (target == activeMonth) activeDay else target.atEndOfMonth()
            refreshHistoryCalendar(database, activeDay)
        }

        historyContainer.removeAllViews()
        val header = row()
        header.addView(monthButton(R.drawable.ic_chevron_left, "Previous month", true) {
            openMonth(month.minusMonths(1))
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(label(
            month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), 17f, TEXT_DARK, bold = true
        ).apply { gravity = Gravity.CENTER }, weighted())
        header.addView(monthButton(R.drawable.ic_chevron_right, "Next month", month < activeMonth) {
            openMonth(month.plusMonths(1))
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        historyContainer.addView(header, matchWrap())

        val weekdays = row()
        for (name in listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")) {
            weekdays.addView(label(name, 12f, TEXT_MUTED).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            }, weighted())
        }
        historyContainer.addView(weekdays, matchWrap(dp(4)))

        val firstOffset = month.atDay(1).dayOfWeek.value - 1
        val weeks = (firstOffset + month.lengthOfMonth() + 6) / 7
        for (week in 0 until weeks) {
            val weekRow = row()
            for (column in 0 until 7) {
                val dayNumber = week * 7 + column - firstOffset + 1
                val cell = if (dayNumber in 1..month.lengthOfMonth()) {
                    calendarCell(database, month.atDay(dayNumber), activeDay, selectedDate)
                } else {
                    View(this)
                }
                weekRow.addView(cell, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                })
            }
            historyContainer.addView(weekRow, matchWrap())
        }

        historyContainer.addView(divider(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
        ).apply { topMargin = dp(12) })
        addDayDetails(database, selectedDate)
    }

    private fun monthButton(iconRes: Int, description: String, enabled: Boolean, action: () -> Unit) =
        ImageView(this).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = description
            imageTintList = ColorStateList.valueOf(if (enabled) PURPLE else TEXT_DISABLED)
            background = ripple(null, 24)
            setOnClickListener { action() }
            isEnabled = enabled
        }

    private fun calendarCell(
        database: TrackerDatabase,
        date: LocalDate,
        activeDay: LocalDate,
        selectedDate: LocalDate
    ): View {
        val key = date.toString()
        val future = date.isAfter(activeDay)
        val count = if (future) 0 else listOf(
            database.getCompletionTime(key, "hajat") != null,
            database.getNightChoiceKey(key) != null,
            database.getCompletionTime(key, "tahajjud") != null
        ).count { it }
        val fillColor = when {
            future -> Color.TRANSPARENT
            count == 3 -> GREEN
            count > 0 -> GREEN_TINT
            else -> BACKGROUND
        }
        val text = if (future) "${date.dayOfMonth}" else "${date.dayOfMonth}\n$count/3"
        return label(text, 12f, when {
            future -> TEXT_DISABLED
            count == 3 -> Color.WHITE
            else -> TEXT_DARK
        }, bold = date == activeDay).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1f)
            background = if (date == selectedDate) {
                rounded(fillColor, 12, PURPLE, 2)
            } else {
                rounded(fillColor, 12)
            }
            if (!future) {
                val spoken = date.format(DateTimeFormatter.ofPattern("d MMMM"))
                contentDescription = "$spoken, $count of 3 done"
                isSelected = date == selectedDate
                setOnClickListener {
                    selectedHistoryDate = date
                    refreshHistoryCalendar(database, activeDay)
                }
            }
        }
    }

    private fun addDayDetails(database: TrackerDatabase, date: LocalDate) {
        val key = date.toString()
        historyContainer.addView(label(
            date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy")), 15f, TEXT_DARK, bold = true
        ), matchWrap(dp(12)))

        fun detail(name: String, value: String, done: Boolean = false) {
            val line = row()
            line.addView(label(name, 14f, TEXT_MUTED), weighted())
            line.addView(label(value, 14f, if (done) GREEN else TEXT_DARK, bold = done).apply {
                setPaddingRelative(dp(12), 0, 0, 0)
            })
            historyContainer.addView(line, matchWrap(dp(8)))
        }
        fun prayer(name: String, done: Boolean) =
            detail(name, if (done) "Completed" else "Not recorded", done)

        prayer("Salat ul Hajat", database.getCompletionTime(key, "hajat") != null)
        when (database.getNightChoiceKey(key)) {
            "tauba", "tawbah" -> prayer("Salat ul Tauba", true)
            "shukar" -> prayer("Salat ul Shukar", true)
            else -> prayer("Tauba or Shukar", false)
        }
        prayer("Tahajjud", database.getCompletionTime(key, "tahajjud") != null)
        detail("Warnings", database.warningCount(date).toString())
        val coverage = database.getCoverage(date)?.takeIf { it.screenActiveMillis > 0L }
        detail(
            "SafeBrowse ON",
            coverage?.let { "${formatDuration(it.protectedMillis)} (${it.percent}%)" } ?: "–"
        )
    }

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
            homeNotice = null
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
            refreshProtectionUi()
            startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
        } catch (e: Exception) {
            isRequestingCapture = false
            homeNotice = "Could not request screen permission: " + (e.message ?: "unknown error")
            refreshProtectionUi()
        }
    }

    @Deprecated("Used to support the Android 15 target on this prototype.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SCREEN_CAPTURE) return

        isRequestingCapture = false

        if (resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                else startService(serviceIntent)
                beginTransition(toActive = true)
            } catch (e: Exception) {
                homeNotice = "Could not start protection: " + (e.message ?: "unknown error")
            }
        } else {
            homeNotice = "Screen permission was not granted, so protection did not start."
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
                homeNotice = "Allow notifications for SafeBrowse in Android settings, then try again."
                refreshProtectionUi()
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
        beginTransition(toActive = false)
        refreshProtectionUi()
    }

    /** Shows a short "turning ON/OFF" state until the service reports the new state. */
    private fun beginTransition(toActive: Boolean) {
        transitionToActive = toActive
        transitionUntil = SystemClock.elapsedRealtime() + TRANSITION_MS
    }

    private fun refreshProtectionUi() {
        if (!::protectionDial.isInitialized) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val active = prefs.getBoolean(KEY_CAPTURE_ACTIVE, false)
        val ready = prefs.getBoolean(KEY_MODEL_READY, false)
        val problem = homeNotice ?: prefs.getString(KEY_LAST_ERROR, "").orEmpty()
            .takeIf { it.isNotBlank() }?.let { "Last issue: $it" }
        val changing = active != transitionToActive &&
            SystemClock.elapsedRealtime() < transitionUntil

        when {
            isRequestingCapture -> renderHome(
                ProtectionDialView.State.BUSY, "Please wait", "Waiting for permission",
                "Approve Android screen sharing to start."
            )
            changing && transitionToActive -> renderHome(
                ProtectionDialView.State.BUSY, "Please wait", "Turning ON",
                "Starting the on-device detector…"
            )
            changing -> renderHome(
                ProtectionDialView.State.BUSY, "Please wait", "Turning OFF",
                "Closing the scanning session safely…"
            )
            active && ready -> renderHome(
                ProtectionDialView.State.ON, "Turn OFF", "Protection is ON",
                "Your screen is being checked on this phone."
            )
            active -> renderHome(
                ProtectionDialView.State.BUSY, "Turn OFF", "Protection is starting",
                "Loading the on-device detector…"
            )
            else -> renderHome(
                ProtectionDialView.State.OFF, "Turn ON", "Protection is OFF",
                problem ?: "Your screen is not being checked."
            )
        }
        protectionDial.isEnabled = !isRequestingCapture && !changing
    }

    private fun renderHome(
        state: ProtectionDialView.State,
        action: String,
        title: String,
        description: String
    ) {
        protectionDial.state = state
        protectionDial.actionText = action
        // Only write changed text, so screen readers do not repeat the status on every poll.
        if (stateTitle.text.toString() != title) stateTitle.text = title
        if (stateDescription.text.toString() != description) stateDescription.text = description
        stateTitle.setTextColor(if (state == ProtectionDialView.State.ON) GREEN else TEXT_DARK)
    }

    private fun refreshSettingsUi() {
        if (!::modeGroup.isInitialized) return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val mode = prefs.getString(KEY_ALERT_MODE, MODE_NOTIFICATION) ?: MODE_NOTIFICATION
        // Reflecting the saved choice must not count as the user picking it again.
        syncingModeGroup = true
        for (index in 0 until modeGroup.childCount) {
            val radio = modeGroup.getChildAt(index) as? RadioButton ?: continue
            if (radio.tag == mode && !radio.isChecked) {
                radio.isChecked = true
            }
        }
        syncingModeGroup = false

        val threshold = prefs.getInt(KEY_DETECTION_THRESHOLD, DEFAULT_THRESHOLD).coerceIn(50, 99)
        if (thresholdSeekBar.progress != threshold - 50) thresholdSeekBar.progress = threshold - 50
        thresholdText.text = "$threshold%"

        val message = prefs.getString(KEY_CUSTOM_WARNING_MESSAGE, null)
        if (message != null && warningEditText.text.toString() != message) {
            warningEditText.setText(message)
        }

        popupPermissionBox.visibility =
            if (mode == MODE_POPUP && !Settings.canDrawOverlays(this)) View.VISIBLE else View.GONE

        if (::usageAccessText.isInitialized) {
            val usageAllowed = UsageCoverageCalculator(this, TrackerDatabase.get(this)).hasUsageAccess()
            usageAccessText.text = if (usageAllowed) {
                "Allowed. SafeBrowse can work out how long it was ON while you used your phone."
            } else {
                "Not allowed yet. It lets SafeBrowse work out how long it was ON while you used your phone."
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
}
