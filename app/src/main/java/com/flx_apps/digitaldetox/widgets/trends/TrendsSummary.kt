package com.flx_apps.digitaldetox.widgets.trends

import android.content.Context
import com.flx_apps.digitaldetox.bypass.BypassLog
import com.flx_apps.digitaldetox.bypass.BypassSummary
import com.flx_apps.digitaldetox.data.repository.UsageSource
import com.flx_apps.digitaldetox.features.UsageStatsTracker
import com.flx_apps.digitaldetox.rules.BudgetPeriod
import com.flx_apps.digitaldetox.rules.RuleGroups
import com.flx_apps.digitaldetox.system_integration.UsageStatsProvider
import com.flx_apps.digitaldetox.system_integration.UsageStatsSnapshotEntryPoint
import com.flx_apps.digitaldetox.ui.screens.usage_stats.UsageExclusions
import com.flx_apps.digitaldetox.util.UsageAccessUtil
import com.flx_apps.digitaldetox.util.isInstalled
import com.flx_apps.digitaldetox.util.startOfDayMillis
import dagger.hilt.android.EntryPointAccessors
import timber.log.Timber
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
    /** The apps the charts tell apart, each at the place of its color, see [TrendsApps]. */
    val apps: List<AppPart?> = emptyList(),
    /**
     * The screen time in each hour of today, midnight first; null for an hour that has not begun,
     * and no hours at all without the event log.
     */
    val todayHourMs: List<Long?>? = null,
    /** Whether all of it is about the restricted apps only, see [UsageExclusions.restricted]. */
    val restrictedOnly: Boolean = false,
    /** The restricted apps, most used first, where the groups name them. */
    val restrictedApps: List<String> = emptyList(),
    /**
     * The daily goal the day bars are measured against: the budgets per day of the switched-on
     * groups, added up. Null without any; a budget per hour says nothing about a day.
     */
    val dailyGoalMs: Long? = null,
) {
    /** Whether today is past the daily goal, which turns its bar red. */
    val todayOverGoal: Boolean
        get() {
            val goal = dailyGoalMs ?: return false
            return (dayMs.lastOrNull() ?: 0L) > goal
        }

    /** What the day bars' axis goes up to: the days, and the goal so its line is on the chart. */
    val dayAxisMs: Long get() = axisMax(dayMs + dailyGoalMs)

    /** How many days there are to show, with today: from the first known one, a week at least. */
    val shownDays: Int
        get() = dayMs.dropWhile { it == null }.size
            .coerceAtLeast(minOf(WEEK + 1, dayMs.size))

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
        const val WEEK = 7

        /** With fewer days than this, a week's average says little. */
        private const val MIN_DAYS = 3

        private fun average(days: List<Long?>): Long? =
            days.filterNotNull().takeIf { it.size >= MIN_DAYS }?.let { it.sum() / it.size }

        /** Round numbers for the top of an axis, with a round number halfway up as well. */
        private val AXIS_MINUTES =
            listOf(10, 20, 30, 40, 60, 90, 120, 180, 240, 360, 480, 600, 720, 960, 1200, 1440)

        /** What the top of an axis for [values] stands for: the next round number, in ms. */
        fun axisMax(values: List<Long?>): Long {
            val max = values.filterNotNull().maxOrNull() ?: 0L
            return AXIS_MINUTES.map { it * 60_000L }.firstOrNull { it >= max } ?: max
        }

        /** Spreads [sessions] (from, until) over the [HOURS] hours that end at [now]. */
        fun hourly(sessions: List<Pair<Long, Long>>, now: Long): List<Long> {
            val start = now - HOURS * HOUR_MS
            return (0 until HOURS).map { timeIn(sessions, start + it * HOUR_MS) }
        }

        /** Spreads [sessions] over the hours of the day that began at [dayStart]. */
        fun hoursOfDay(sessions: List<Pair<Long, Long>>, dayStart: Long, now: Long): List<Long?> =
            (0 until HOURS).map { hour ->
                (dayStart + hour * HOUR_MS).takeIf { it <= now }?.let { timeIn(sessions, it) }
            }

        /** The time of [sessions] in the hour from [hourStart] on. */
        private fun timeIn(sessions: List<Pair<Long, Long>>, hourStart: Long): Long =
            sessions.sumOf { (from, until) ->
                (minOf(until, hourStart + HOUR_MS) - maxOf(from, hourStart)).coerceAtLeast(0L)
            }

        /** Reads the system's event log and the database: not on main. */
        suspend fun read(context: Context): TrendsSummary {
            val exclusions = UsageExclusions(context)
            val now = System.currentTimeMillis()
            val today = LocalDate.now()
            val first = today.minusDays(DAYS - 1L)
            val readsOs = UsageAccessUtil.hasUsageAccess(context)

            val events = if (readsOs) {
                UsageStatsProvider.queryEventCounts(now - HOURS * HOUR_MS, now) {
                    !exclusions.excludes(it)
                }
            } else null

            val sessions = events?.sessions?.map { it.startTimeMs to it.endTimeMs }
            val sessionsByApp = events?.sessions
                ?.groupBy({ it.packageName }) { it.startTimeMs to it.endTimeMs }

            val timeByApp = events?.foregroundTimeByPackage() ?: selfMeasured(exclusions)

            val repository = EntryPointAccessors.fromApplication(
                context.applicationContext, UsageStatsSnapshotEntryPoint::class.java
            ).repository()
            // what the system still has of the days from before DetoxDroid wrote them down
            if (readsOs) runCatching { repository.keepPastDays() }
                .onFailure { Timber.w(it, "Could not keep the past days") }
            val days = repository
                .getHistorical(
                    first, today, if (readsOs) UsageSource.OS else UsageSource.SELF_MEASURED
                )
                // a row with counters only says nothing about the day's screen time
                .filter { it.totalTimeMs > 0L }
                .groupBy { it.date }
                .mapValues { (_, rows) ->
                    rows.filterNot { exclusions.excludes(it.packageName) }
                        .groupingBy { it.packageName }.fold(0L) { ms, row -> ms + row.totalTimeMs }
                }
                .toMutableMap()
            if (readsOs) {
                days[today] = UsageStatsProvider
                    .foregroundTimeByPackage(today.startOfDayMillis(), now)
                    .filterKeys { !exclusions.excludes(it) }
            }
            val dayApps = (0 until DAYS).map { days[first.plusDays(it.toLong())] }
            val startOfDay = today.startOfDayMillis()

            return TrendsSummary(
                hourMs = sessions?.let { hourly(it, now) },
                todayHourMs = sessions?.let { hoursOfDay(it, startOfDay, now) },
                dayMs = dayApps.map { it?.values?.sum() },
                bypasses = BypassLog.dao(context).getStartedBetween(now - HOURS * HOUR_MS, now + 1)
                    .count { event ->
                        BypassSummary.typeOf(event).let { it != null && it.isBypass && !it.isGroupChange }
                    },
                apps = TrendsApps.assign(ranked(dayApps)).map { app ->
                    if (app == null) return@map null
                    val ofApp = sessionsByApp?.get(app).orEmpty()
                    AppPart(
                        packageName = app,
                        dayMs = dayApps.map { it?.get(app) ?: 0L },
                        hourMs = sessions?.let { hourly(ofApp, now) },
                        todayHourMs = sessions?.let {
                            hoursOfDay(ofApp, startOfDay, now).map { it ?: 0L }
                        },
                    )
                },
                restrictedOnly = exclusions.restrictedOnly,
                restrictedApps = exclusions.restricted?.named.orEmpty()
                    .filter { context.isInstalled(it) && !exclusions.leavesOut(it) }
                    .sortedWith(compareByDescending<String> { timeByApp[it] ?: 0L }.thenBy { it }),
                dailyGoalMs = dailyGoalOf(
                    RuleGroups.enabled().filter { it.hasBudget }.map { it.budgetPeriod to it.budgetMs }
                ),
            )
        }

        /**
         * The daily goal for [budgets] (period and length of each group's budget): the ones per
         * day added up, or null without any.
         */
        fun dailyGoalOf(budgets: List<Pair<BudgetPeriod, Long>>): Long? =
            budgets.filter { (period, ms) -> period == BudgetPeriod.DAY && ms > 0L }
                .takeIf { it.isNotEmpty() }?.sumOf { it.second }

        /** Today's time per app as DetoxDroid saw it itself. */
        private fun selfMeasured(exclusions: UsageExclusions): Map<String, Long> =
            UsageStatsTracker.foregroundTimeRecorder.snapshot()
                .filterKeys { !exclusions.excludes(it) }.mapValues { it.value.foregroundMs }

        /** The apps by their time over all [days], the most used first. */
        private fun ranked(days: List<Map<String, Long>?>): List<String> {
            val totals = mutableMapOf<String, Long>()
            days.filterNotNull().forEach { day ->
                day.forEach { (app, ms) -> totals.merge(app, ms, Long::plus) }
            }
            return totals.filterValues { it >= MIN_APP_MS }.entries
                .sortedByDescending { it.value }.map { it.key }
        }

        /** Shorter than this reads as no time at all. */
        private const val MIN_APP_MS = 60_000L
    }
}
