package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.rules.BudgetPeriod
import com.flx_apps.digitaldetox.widgets.trends.TrendsSummary
import com.flx_apps.digitaldetox.widgets.trends.TrendsSummary.Companion.HOUR_MS
import com.flx_apps.digitaldetox.widgets.trends.TrendsWidgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrendsSummaryTest {
    private fun summary(days: List<Long?>) = TrendsSummary(null, days, 0)

    @Test
    fun aSessionIsSpreadOverTheHoursItTouches() {
        val now = 100 * HOUR_MS
        val hours = TrendsSummary.hourly(
            listOf(
                // half an hour before and after an hour's edge
                now - HOUR_MS - 1_800_000L to now - 1_800_000L,
                // reaches back before the 24 hours
                now - 25 * HOUR_MS to now - 24 * HOUR_MS + 60_000L
            ), now
        )
        assertEquals(1_800_000L, hours[22])
        assertEquals(1_800_000L, hours[23])
        assertEquals(60_000L, hours[0])
        assertEquals(3_660_000L, hours.sum())
    }

    @Test
    fun todaysHoursBeginAtMidnightAndEndNow() {
        val midnight = 1_000 * HOUR_MS
        val hours = TrendsSummary.hoursOfDay(
            listOf(
                // over midnight, and over an hour's edge
                midnight - 600_000L to midnight + 60_000L,
                midnight + HOUR_MS - 120_000L to midnight + HOUR_MS + 180_000L
            ), midnight, now = midnight + 2 * HOUR_MS + 1L
        )
        assertEquals(listOf(180_000L, 180_000L, 0L), hours.take(3))
        assertEquals(List(21) { null }, hours.drop(3))
    }

    @Test
    fun aWeekIsComparedToTheOneBeforeWithoutToday() {
        val trend = summary(List(7) { 200L } + List(7) { 150L } + listOf(9_999L))
        assertEquals(150L, trend.weekAverageMs)
        assertEquals(-25, trend.weekChangePercent)
    }

    @Test
    fun unknownDaysAreNotZeros() {
        val trend = summary(List(7) { null } + listOf(null, null, null, null, 100L, 200L, 300L) + 5L)
        assertEquals(200L, trend.weekAverageMs)
        assertNull(trend.weekChangePercent)
        assertNull(summary(List(13) { null } + listOf(100L, 5L)).weekAverageMs)
    }

    @Test
    fun anAxisEndsAtTheNextRoundNumber() {
        fun axis(vararg minutes: Long?) =
            TrendsSummary.axisMax(minutes.map { it?.times(60_000L) }) / 60_000L
        assertEquals(10L, axis())
        assertEquals(10L, axis(null, 0L))
        assertEquals(30L, axis(5L, 21L, null))
        assertEquals(60L, axis(60L))
        assertEquals(180L, axis(121L))
        assertEquals(1440L, axis(1300L))
    }

    @Test
    fun daysFromBeforeAnythingWasKnownAreNotShown() {
        assertEquals(15, summary(List(15) { 1L }).shownDays)
        assertEquals(11, summary(List(4) { null } + List(11) { 0L }).shownDays)
        // a gap in between stays
        assertEquals(12, summary(List(3) { null } + 5L + List(8) { null } + List(3) { 1L }).shownDays)
        assertEquals(8, summary(List(14) { null } + 1L).shownDays)
        assertEquals(8, summary(List(15) { null }).shownDays)
    }

    @Test
    fun theLargestLayoutThatFitsIsPicked() {
        assertEquals(TrendsWidgetTier.Numbers, TrendsWidgetTier.pick(120f, 60f))
        // one row, up to the tallest rows launchers have
        assertEquals(TrendsWidgetTier.Row, TrendsWidgetTier.pick(300f, 50f))
        assertEquals(TrendsWidgetTier.LabeledRow, TrendsWidgetTier.pick(300f, 120f))
        assertEquals(TrendsWidgetTier.Day, TrendsWidgetTier.pick(300f, 160f))
        assertEquals(TrendsWidgetTier.Both, TrendsWidgetTier.pick(300f, 260f))
    }

    @Test
    fun theDailyGoalAddsUpTheBudgetsPerDayAndLeavesOutThosePerHour() {
        val goal = TrendsSummary.dailyGoalOf(
            listOf(
                BudgetPeriod.DAY to 30 * 60_000L,
                BudgetPeriod.HOUR to 10 * 60_000L,
                BudgetPeriod.DAY to 60 * 60_000L,
            )
        )
        assertEquals(90 * 60_000L, goal)
    }

    @Test
    fun withoutABudgetPerDayThereIsNoGoal() {
        assertEquals(null, TrendsSummary.dailyGoalOf(listOf(BudgetPeriod.HOUR to 10 * 60_000L)))
        assertEquals(null, TrendsSummary.dailyGoalOf(emptyList()))
    }

    @Test
    fun theDayAxisReachesUpToAGoalAboveEveryDay() {
        val days = listOf<Long?>(20 * 60_000L, null, 25 * 60_000L)
        // the days alone fit under half an hour; the goal of an hour needs the axis to reach it
        assertEquals(30 * 60_000L, summary(days).dayAxisMs)
        assertEquals(60 * 60_000L, TrendsSummary(null, days, 0, dailyGoalMs = 60 * 60_000L).dayAxisMs)
    }

    @Test
    fun todayIsOverTheGoalOnlyOncePastIt() {
        val goal = 30 * 60_000L
        fun today(ms: Long?) = TrendsSummary(null, listOf(50 * 60_000L, ms), 0, dailyGoalMs = goal)
        // an earlier day past the goal does not count, nor today right at it
        assertEquals(false, today(20 * 60_000L).todayOverGoal)
        assertEquals(false, today(goal).todayOverGoal)
        assertEquals(true, today(goal + 1).todayOverGoal)
        assertEquals(false, today(null).todayOverGoal)
        assertEquals(false, summary(listOf(90 * 60_000L)).todayOverGoal)
    }
}
