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

    @Test
    fun `the box is kept inside the area it may be in`() {
        // a box 100 wide in an area from 20 to 1060
        assertEquals(20, UsageTimerMath.keepInside(-300, 100, 20, 1060))
        assertEquals(500, UsageTimerMath.keepInside(500, 100, 20, 1060))
        assertEquals(960, UsageTimerMath.keepInside(1200, 100, 20, 1060))
    }

    @Test
    fun `a box wider than the area starts at its edge`() {
        assertEquals(20, UsageTimerMath.keepInside(400, 2000, 20, 1060))
    }

    @Test
    fun `every session starts in the middle`() {
        // a box 100 wide in an area from 20 to 1060 starts at 490, so it ends at 590
        assertEquals(490, UsageTimerMath.centered(100, 20, 1060))
        // one wider than the area starts at its edge
        assertEquals(20, UsageTimerMath.centered(2000, 20, 1060))
    }
}
