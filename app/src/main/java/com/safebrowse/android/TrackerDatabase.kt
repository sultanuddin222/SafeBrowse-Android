package com.safebrowse.android

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate
import java.time.ZoneId

internal data class ProtectionEvent(val atMillis: Long, val active: Boolean)
internal data class CoverageSnapshot(
    val screenActiveMillis: Long,
    val protectedMillis: Long,
    val updatedAt: Long
) {
    val percent: Int
        get() = if (screenActiveMillis <= 0L) 0
        else ((protectedMillis.toDouble() / screenActiveMillis.toDouble()) * 100.0)
            .toInt().coerceIn(0, 100)
}

internal class TrackerDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "safebrowse_tracker.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE nawafil (" +
                "day TEXT NOT NULL, salat_key TEXT NOT NULL, completed_at INTEGER NOT NULL, " +
                "PRIMARY KEY(day, salat_key))"
        )
        db.execSQL(
            "CREATE TABLE warnings (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, occurred_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE protection_events (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, occurred_at INTEGER NOT NULL, active INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE INDEX idx_warnings_time ON warnings(occurred_at)"
        )
        db.execSQL(
            "CREATE INDEX idx_protection_time ON protection_events(occurred_at)"
        )
        db.execSQL(
            "CREATE TABLE coverage_snapshots (" +
                "day TEXT PRIMARY KEY, screen_ms INTEGER NOT NULL, protected_ms INTEGER NOT NULL, " +
                "updated_at INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun getCompletionTime(day: String, key: String): Long? {
        readableDatabase.rawQuery(
            "SELECT completed_at FROM nawafil WHERE day=? AND salat_key=?",
            arrayOf(day, key)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getLong(0) else null
        }
    }

    /** Returns the latest selected Salat ul Hajat/Shukar completion for this day. */
    fun getDailyChoiceKey(day: String): String? {
        readableDatabase.rawQuery(
            "SELECT salat_key FROM nawafil WHERE day=? AND salat_key IN ('hajat','shukar') " +
                "ORDER BY completed_at DESC LIMIT 1",
            arrayOf(day)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    /** Returns the selected optional night prayer, including legacy Tawbah records. */
    fun getNightChoiceKey(day: String): String? {
        readableDatabase.rawQuery(
            "SELECT salat_key FROM nawafil WHERE day=? AND salat_key IN ('tauba','tawbah','shukar') " +
                "ORDER BY completed_at DESC LIMIT 1",
            arrayOf(day)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    /** Hajat is tracked separately; Tauba/Shukar are mutually exclusive; Tahajjud is separate. */
    fun getCompletionCount(day: String): Int {
        val hasHajat = getCompletionTime(day, "hajat") != null
        val hasNightChoice = getNightChoiceKey(day) != null
        val hasTahajjud = getCompletionTime(day, "tahajjud") != null
        return (if (hasHajat) 1 else 0) +
            (if (hasNightChoice) 1 else 0) +
            (if (hasTahajjud) 1 else 0)
    }

    /**
     * Enforces the mutually-exclusive daily choice while retaining the same
     * underlying table so existing local tracker history is not lost.
     */
    fun setDailyChoiceCompleted(
        day: String,
        key: String,
        completed: Boolean,
        atMillis: Long = System.currentTimeMillis()
    ) {
        require(key == "hajat" || key == "shukar") { "Unsupported daily Nafil choice." }
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (completed) {
                db.delete(
                    "nawafil",
                    "day=? AND salat_key IN ('hajat','shukar')",
                    arrayOf(day)
                )
                val values = ContentValues().apply {
                    put("day", day)
                    put("salat_key", key)
                    put("completed_at", atMillis)
                }
                db.insertOrThrow("nawafil", null, values)
            } else {
                db.delete("nawafil", "day=? AND salat_key=?", arrayOf(day, key))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Keeps Salat ul Tauba and Salat ul Shukar as a single optional night choice. */
    fun setNightChoiceCompleted(
        day: String,
        key: String,
        completed: Boolean,
        atMillis: Long = System.currentTimeMillis()
    ) {
        require(key == "tauba" || key == "shukar") { "Unsupported night Nafil choice." }
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Remove both modern and legacy Tawbah keys so only one option can count.
            db.delete(
                "nawafil",
                "day=? AND salat_key IN ('tauba','tawbah','shukar')",
                arrayOf(day)
            )
            if (completed) {
                val values = ContentValues().apply {
                    put("day", day)
                    put("salat_key", key)
                    put("completed_at", atMillis)
                }
                db.insertOrThrow("nawafil", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setCompleted(day: String, key: String, completed: Boolean, atMillis: Long = System.currentTimeMillis()) {
        if (completed) {
            val values = ContentValues().apply {
                put("day", day)
                put("salat_key", key)
                put("completed_at", atMillis)
            }
            writableDatabase.insertWithOnConflict(
                "nawafil", null, values, SQLiteDatabase.CONFLICT_REPLACE
            )
        } else {
            writableDatabase.delete(
                "nawafil", "day=? AND salat_key=?", arrayOf(day, key)
            )
        }
    }

    fun logWarning(atMillis: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply { put("occurred_at", atMillis) }
        writableDatabase.insert("warnings", null, values)
    }

    fun warningCount(day: LocalDate): Int {
        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM warnings WHERE occurred_at>=? AND occurred_at<?",
            arrayOf(start.toString(), end.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun recordProtectionState(active: Boolean, atMillis: Long = System.currentTimeMillis()) {
        val lastState = readableDatabase.rawQuery(
            "SELECT active FROM protection_events ORDER BY occurred_at DESC, id DESC LIMIT 1",
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) == 1 else false
        }
        val hasAny = readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM protection_events",
            null
        ).use { cursor -> cursor.moveToFirst() && cursor.getInt(0) > 0 }

        if (hasAny && lastState == active) return

        val values = ContentValues().apply {
            put("occurred_at", atMillis)
            put("active", if (active) 1 else 0)
        }
        writableDatabase.insert("protection_events", null, values)
    }

    fun protectionStateAt(atMillis: Long): Boolean {
        readableDatabase.rawQuery(
            "SELECT active FROM protection_events WHERE occurred_at<=? " +
                "ORDER BY occurred_at DESC, id DESC LIMIT 1",
            arrayOf(atMillis.toString())
        ).use { cursor ->
            return cursor.moveToFirst() && cursor.getInt(0) == 1
        }
    }

    fun protectionEvents(fromExclusive: Long, toExclusive: Long): List<ProtectionEvent> {
        val result = ArrayList<ProtectionEvent>()
        readableDatabase.rawQuery(
            "SELECT occurred_at, active FROM protection_events " +
                "WHERE occurred_at>? AND occurred_at<? ORDER BY occurred_at ASC, id ASC",
            arrayOf(fromExclusive.toString(), toExclusive.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(ProtectionEvent(cursor.getLong(0), cursor.getInt(1) == 1))
            }
        }
        return result
    }

    fun saveCoverage(day: LocalDate, screenMillis: Long, protectedMillis: Long) {
        val values = ContentValues().apply {
            put("day", day.toString())
            put("screen_ms", screenMillis)
            put("protected_ms", protectedMillis)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "coverage_snapshots", null, values, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun getCoverage(day: LocalDate): CoverageSnapshot? {
        readableDatabase.rawQuery(
            "SELECT screen_ms, protected_ms, updated_at FROM coverage_snapshots WHERE day=?",
            arrayOf(day.toString())
        ).use { cursor ->
            return if (cursor.moveToFirst()) {
                CoverageSnapshot(cursor.getLong(0), cursor.getLong(1), cursor.getLong(2))
            } else null
        }
    }

    companion object {
        @Volatile private var instance: TrackerDatabase? = null

        fun get(context: Context): TrackerDatabase =
            instance ?: synchronized(this) {
                instance ?: TrackerDatabase(context).also { instance = it }
            }
    }
}
