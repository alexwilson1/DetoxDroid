package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.system_integration.UsageTimerMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The timer over a group's apps counts to the millisecond, and of several budgets it shows the one
 * closest to running out, or once they are used up, the one furthest past.
 */
class UsageTimerMathTest {
    @Test
    fun `under an hour reads as minutes, seconds and milliseconds`() {
        assertEquals("00:00.000", UsageTimerMath.format(0L))
        assertEquals("00:07.042", UsageTimerMath.format(7_042L))
        assertEquals("59:59.999", UsageTimerMath.format(3_599_999L))
    }

    @Test
    fun `from an hour on the hours come first`() {
        assertEquals("1:00:00.000", UsageTimerMath.format(3_600_000L))
        assertEquals("12:03:04.005", UsageTimerMath.format(12 * 3_600_000L + 3 * 60_000L + 4_005L))
    }

    @Test
    fun `a negative time reads as zero`() {
        assertEquals("00:00.000", UsageTimerMath.format(-5L))
    }

    @Test
    fun `the budget with the least left is shown`() {
        // 60 min with 50 used (10 left) beats 30 min with 10 used (20 left)
        assertEquals(0, UsageTimerMath.mostUrgentBudget(listOf(60L, 30L), listOf(50L, 10L)))
    }

    @Test
    fun `once budgets are used up, the one furthest past is shown`() {
        assertEquals(1, UsageTimerMath.mostUrgentBudget(listOf(60L, 30L), listOf(65L, 45L)))
    }

    @Test
    fun `without a budget there is nothing to show`() {
        assertNull(UsageTimerMath.mostUrgentBudget(emptyList(), emptyList()))
    }
}
