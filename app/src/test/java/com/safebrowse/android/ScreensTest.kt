package com.safebrowse.android

import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class ScreensTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = ctx.getSharedPreferences("safebrowse_state", Context.MODE_PRIVATE)
    private val today = LocalDate.now()

    private fun clearToday() {
        val db = TrackerDatabase.get(ctx).writableDatabase
        val names = mutableListOf<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'android_%'", null).use { while (it.moveToNext()) names += it.getString(0) }
        names.forEach { db.delete(it, null, null) }
    }

    private fun seed(fajr: String = "05:05", isha: String = "23:12") {
        val e = prefs.edit().putString("prayer_city", "Karachi").putString("prayer_country", "Pakistan")
            .putString("prayer_date", today.toString())
        for (d in listOf(today, today.plusDays(1))) {
            e.putString("prayer_fajr_$d", fajr); e.putString("prayer_isha_$d", isha)
        }
        e.commit()
        clearToday()
        val db = TrackerDatabase.get(ctx)
        for (i in 1L..40L) {
            val d = today.minusDays(i).toString()
            if (i % 5 != 0L) db.setCompleted(d, "hajat", true)
            if (i % 3 != 0L) db.setNightChoiceCompleted(d, if (i % 2 == 0L) "shukar" else "tauba", true)
            if (i % 4 == 0L) db.setCompleted(d, "tahajjud", true)
        }
    }

    private fun start(): MainActivity {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = (a.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0)
        val dp = a.resources.displayMetrics.density
        root.dispatchApplyWindowInsets(WindowInsets.Builder()
            .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, (28 * dp).toInt(), 0, 0))
            .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, (24 * dp).toInt())).build())
        idle()
        return a
    }
    private fun idle() = Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun content(a: MainActivity) = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    private fun text(a: MainActivity, t: String) =
        all(content(a)).filterIsInstance<TextView>().first { it.text.toString() == t }
    private fun tab(a: MainActivity, t: String) {
        (all(content(a)).filterIsInstance<TextView>().last { it.text.toString() == t }.parent as View).performClick()
        idle()
    }
    private fun save(v: View, name: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        all(v).forEach { it.jumpDrawablesToCurrentState() }; val c = Canvas(b); c.drawColor(Palette.BACKGROUND); v.draw(c)
        File("build/shots").mkdirs()
        File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun relayout(a: MainActivity) {
        val r = a.window.decorView
        r.measure(View.MeasureSpec.makeMeasureSpec(r.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(r.height, View.MeasureSpec.EXACTLY))
        r.layout(0, 0, r.width, r.height)
    }
    private fun shot(a: MainActivity, name: String) { relayout(a); save(content(a), name) }
    private fun long(a: MainActivity, name: String) {
        relayout(a)
        save(all(content(a)).filterIsInstance<ScrollView>().first { it.isShown }.getChildAt(0), name)
    }

    @Test fun home() {
        seed(); val a = start(); shot(a, "home-off")
        prefs.edit().putBoolean("capture_active", true).putBoolean("model_ready", true).commit()
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        text(a, "Protection is ON"); shot(a, "home-on")
    }

    @Test fun dialAsksForPermission() {
        seed(); val a = start()
        Shadows.shadowOf(ctx).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        all(content(a)).first { it is ProtectionDialView }.performClick()
        text(a, "Waiting for permission")
        assertNotNull(Shadows.shadowOf(a).nextStartedActivityForResult)
    }

    @Test fun nafilDay() {
        seed(); val a = start(); tab(a, "Nafil Tracker"); shot(a, "nafil-day"); long(a, "nafil-day-long")
        val db = TrackerDatabase.get(ctx)
        text(a, "Salat ul Hajat").performClick()
        assertNotNull(db.getCompletionTime(today.toString(), "hajat"))
        text(a, "1 of 3 done")
        assertFalse(text(a, "Tahajjud").isEnabled)
        assertFalse(text(a, "Shukar").isEnabled)
    }

    @Test fun nafilNight() {
        seed("00:00", "00:01"); val a = start(); tab(a, "Nafil Tracker")
        val db = TrackerDatabase.get(ctx)
        text(a, "Shukar").performClick()
        text(a, "Salat ul Shukar").performClick()
        assertEquals("shukar", db.getNightChoiceKey(today.toString()))
        assertFalse(text(a, "Tauba").isEnabled)
        text(a, "Tahajjud").performClick()
        text(a, "2 of 3 done")
        assertFalse(text(a, "Salat ul Hajat").isEnabled)
        all(content(a)).first { it.contentDescription == "Previous month" }.performClick()
        long(a, "nafil-night-long")
        text(a, "Salat ul Shukar").performClick()
        assertNull(db.getNightChoiceKey(today.toString()))
    }

    @Test fun settings() {
        seed(); ShadowSettings.setCanDrawOverlays(false)
        prefs.edit().putString("alert_mode", "popup").commit()
        val a = start()
        assertNull("opening the app must not jump to Android settings", Shadows.shadowOf(a).nextStartedActivity)
        tab(a, "Settings"); shot(a, "settings"); long(a, "settings-long")
    }

    @Test fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f); seed(); val a = start(); shot(a, "big-home")
        tab(a, "Nafil Tracker"); long(a, "big-nafil"); tab(a, "Settings"); long(a, "big-settings")
    }

    @Test fun popup() {
        ShadowSettings.setCanDrawOverlays(true)
        val c = WarningOverlayController(ctx)
        c.show("Pause for a moment. Protect your eyes, your attention, and your values."); idle()
        val f = WarningOverlayController::class.java.getDeclaredField("rootView").apply { isAccessible = true }
        val v = f.get(c) as View
        fun draw(n: String) {
            v.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, 720, 900); save(v, n)
        }
        draw("popup-wait")
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(6)); draw("popup-ok")
    }
}
