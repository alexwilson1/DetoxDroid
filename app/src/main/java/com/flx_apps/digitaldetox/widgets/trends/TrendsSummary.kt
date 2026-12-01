package com.flx_apps.digitaldetox.widgets.trends

import android.content.Context
import com.flx_apps.digitaldetox.bypass.BypassLog
import com.flx_apps.digitaldetox.bypass.BypassSummary
import com.flx_apps.digitaldetox.bypass.BypassType
import com.flx_apps.digitaldetox.data.repository.UsageSource
import com.flx_apps.digitaldetox.system_integration.UsageStatsProvider
import com.flx_apps.digitaldetox.system_integration.UsageStatsSnapshotEntryPoint
import com.flx_apps.digitaldetox.ui.screens.usage_stats.UsageExclusions
import com.flx_apps.digitaldetox.util.UsageAccessUtil
import com.flx_apps.digitaldetox.util.startOfDayMillis
import dagger.hilt.android.EntryPointAccessors
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * What the trends widget shows. The numbers follow the usage screen: what the user left out there
 * is left out here too.
 * @param hourMs the screen time in each of the last 24 hours, oldest first; null where the system's
 * event log, the only source for it, is out of reach
 * @param dayMs the screen time of each of the last [DAYS] days, oldest first and today last; null
 * for a day nothing is known about
 * @param bypasses how often the rules were got past in the last 24 hours
 */
data class TrendsSummary(
    val hourMs: List<Long>?,
    val dayMs: List<Long?>,
    val bypasses: Int,
) {
    val last24hMs: Long? get() = hourMs?.sum()

    /** The average of the last full week, today not included. */
    val weekAverageMs: Long? get() = average(dayMs.dropLast(1).takeLast(WEEK))

    /** How that week compares to the one before, in percent, or null with too little to go by. */
    val weekChangePercent: Int?
        get() {
            val current = weekAverageMs ?: return null
            val before = average(dayMs.dropLast(1 + WEEK).takeLast(WEEK)) ?: return null
            if (before == 0L) return null
            return ((current - before) * 100.0 / before).roundToInt()
        }

    companion object {
        const val HOURS = 24
        const val HOUR_MS = 3_600_000L

        /** A bar for each: today, the full week before it, and the week that one is compared to. */
        const val DAYS = 15
        private const val WEEK = 7

        /** With fewer days than this, a week's average says little. */
        private const val MIN_DAYS = 3

        private fun average(days: List<Long?>): Long? =
            days.filterNotNull().takeIf { it.size >= MIN_DAYS }?.let { it.sum() / it.size }

        /** Spreads [sessions] (from, until) over the [HOURS] hours that end at [now]. */
        fun hourly(sessions: List<Pair<Long, Long>>, now: Long): List<Long> {
            val start = now - HOURS * HOUR_MS
            val hours = LongArray(HOURS)
            for ((from, until) in sessions) {
                for (hour in 0 until HOURS) {
                    val hourStart = start + hour * HOUR_MS
                    hours[hour] += (minOf(until, hourStart + HOUR_MS) - maxOf(from, hourStart))
                        .coerceAtLeast(0L)
                }
            }
            return hours.toList()
        }

        /** Reads the system's event log and the database: not on main. */
        suspend fun read(context: Context): TrendsSummary {
            val exclusions = UsageExclusions(context)
            val now = System.currentTimeMillis()
            val today = LocalDate.now()
            val first = today.minusDays(DAYS - 1L)
            val readsOs = UsageAccessUtil.hasUsageAccess(context)

            val sessions = if (readsOs) {
                UsageStatsProvider.queryEventCounts(now - HOURS * HOUR_MS, now) {
                    !exclusions.excludes(it)
                }.sessions.map { it.startTimeMs to it.endTimeMs }
            } else null

            val repository = EntryPointAccessors.fromApplication(
                context.applicationContext, UsageStatsSnapshotEntryPoint::class.java
            ).repository()
            val days = repository
                .getHistorical(
                    first, today, if (readsOs) UsageSource.OS else UsageSource.SELF_MEASURED
                )
                // a row with counters only says nothing about the day's screen time
                .filter { it.totalTimeMs > 0L }
                .groupBy { it.date }
                .mapValues { (_, rows) ->
                    rows.filterNot { exclusions.excludes(it.packageName) }.sumOf { it.totalTimeMs }
                }
                .toMutableMap()
            if (readsOs) {
                // the system keeps about a week of days from before DetoxDroid wrote them down
                UsageStatsProvider.queryDailyUsage(BACKFILL_DAYS).forEach { (date, timeByApp) ->
                    if (date !in days) {
                        days[date] = timeByApp.filterKeys { !exclusions.excludes(it) }.values.sum()
                    }
                }
                days[today] = UsageStatsProvider
                    .foregroundTimeByPackage(today.startOfDayMillis(), now)
                    .filterKeys { !exclusions.excludes(it) }.values.sum()
            }

            return TrendsSummary(
                hourMs = sessions?.let { hourly(it, now) },
                dayMs = (0 until DAYS).map { days[first.plusDays(it.toLong())] },
                bypasses = BypassLog.dao(context).getStartedBetween(now - HOURS * HOUR_MS, now + 1)
                    .count { event ->
                        BypassSummary.typeOf(event).let { it != null && it != BypassType.GROUP_OFF }
                    }
            )
        }

        private const val BACKFILL_DAYS = 7
    }
}
