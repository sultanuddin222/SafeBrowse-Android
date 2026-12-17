package com.safebrowse.android

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

internal class UsageCoverageCalculator(
    private val context: Context,
    private val database: TrackerDatabase
) {
    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }

    fun calculate(day: LocalDate): CoverageSnapshot? {
        if (!hasUsageAccess()) return null

        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val nextDay = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = min(System.currentTimeMillis(), nextDay)
        if (end <= start) return CoverageSnapshot(0L, 0L, System.currentTimeMillis())

        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        // Android retains usage events for only a limited number of recent days. Looking
        // back before midnight lets us reconstruct the screen/keyguard state at day start.
        val queryStart = max(start - 36L * 60L * 60L * 1000L,
            System.currentTimeMillis() - 3L * 24L * 60L * 60L * 1000L)
        val usageEvents = manager.queryEvents(queryStart, end) ?: return null

        val screenIntervals = ArrayList<LongRange>()
        var interactive = false
        var keyguardLocked = true
        var hasKeyguardEvents = false
        var cursor = start

        fun addScreenInterval(until: Long) {
            val unlocked = !hasKeyguardEvents || !keyguardLocked
            if (interactive && unlocked && until > cursor) {
                screenIntervals.add(cursor until until)
            }
        }

        val event = UsageEvents.Event()
        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val eventTime = event.timeStamp
            val type = event.eventType

            if (Build.VERSION.SDK_INT >= 28 &&
                (type == UsageEvents.Event.KEYGUARD_SHOWN ||
                    type == UsageEvents.Event.KEYGUARD_HIDDEN)
            ) {
                hasKeyguardEvents = true
            }

            if (eventTime < start) {
                when (type) {
                    UsageEvents.Event.SCREEN_INTERACTIVE -> interactive = true
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> interactive = false
                    else -> if (Build.VERSION.SDK_INT >= 28) {
                        when (type) {
                            UsageEvents.Event.KEYGUARD_SHOWN -> keyguardLocked = true
                            UsageEvents.Event.KEYGUARD_HIDDEN -> keyguardLocked = false
                        }
                    }
                }
                continue
            }
            if (eventTime >= end) break

            addScreenInterval(eventTime)
            when (type) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> interactive = true
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> interactive = false
                else -> if (Build.VERSION.SDK_INT >= 28) {
                    when (type) {
                        UsageEvents.Event.KEYGUARD_SHOWN -> keyguardLocked = true
                        UsageEvents.Event.KEYGUARD_HIDDEN -> keyguardLocked = false
                    }
                }
            }
            cursor = eventTime
        }
        addScreenInterval(end)

        val screenMillis = screenIntervals.sumOf { (it.last - it.first).coerceAtLeast(0L) }

        val protectedIntervals = ArrayList<LongRange>()
        var protected = database.protectionStateAt(start)
        var protectionCursor = start
        for (change in database.protectionEvents(start, end)) {
            if (protected && change.atMillis > protectionCursor) {
                protectedIntervals.add(protectionCursor until change.atMillis)
            }
            protected = change.active
            protectionCursor = change.atMillis
        }
        if (protected && end > protectionCursor) {
            protectedIntervals.add(protectionCursor until end)
        }

        var protectedMillis = 0L
        for (screen in screenIntervals) {
            for (protection in protectedIntervals) {
                val overlapStart = max(screen.first, protection.first)
                val overlapEnd = min(screen.last, protection.last)
                if (overlapEnd > overlapStart) protectedMillis += overlapEnd - overlapStart
            }
        }

        return CoverageSnapshot(
            screenMillis,
            protectedMillis.coerceAtMost(screenMillis),
            System.currentTimeMillis()
        )
    }
}
