package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.bypass.BypassEnd
import com.flx_apps.digitaldetox.features.PauseButtonFeature
import com.flx_apps.digitaldetox.rules.BudgetPeriod
import com.flx_apps.digitaldetox.rules.ColorAllowance
import com.flx_apps.digitaldetox.rules.RuleGroup
import com.flx_apps.digitaldetox.rules.RuleGroups
import com.flx_apps.digitaldetox.rules.Rules
import com.flx_apps.digitaldetox.system_integration.DetoxDroidAccessibilityService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Gray from the first second, and color only where it was asked for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ColorAllowanceTest {
    private val insta = "com.instagram.android"
    private val minute = 60_000L
    private lateinit var group: RuleGroup
    private var clock = 1_000_000L

    @Before
    fun setUp() {
        DetoxDroidApplication.appContext = RuntimeEnvironment.getApplication()
        DetoxDroidAccessibilityService.instance =
            Robolectric.buildService(DetoxDroidAccessibilityService::class.java).get()
        ColorAllowance.elapsedMs = { clock }
        group = RuleGroups.create {
            appExceptions = setOf(insta)
            grayAfterMs = 0L
            colorAllowanceMs = 12 * minute
        }
        Rules.onForeground(insta, null)
    }

    @After
    fun tearDown() {
        ColorAllowance.end(BypassEnd.LEFT)
        ColorAllowance.elapsedMs = android.os.SystemClock::elapsedRealtime
        Rules.onNothingInFront()
        RuleGroups.delete(group.id)
        DetoxDroidAccessibilityService.instance = null
    }

    private fun ask(ms: Long): Boolean = ColorAllowance.start(ColorAllowance.target()!!, ms)
    private fun open(app: String, isFullScreen: Boolean = true) {
        val subject = Rules.onForeground(app, null).subject
        ColorAllowance.onForeground(app, subject, isFullScreen)
    }

    @Test
    fun itIsGrayHoweverMuchIsLeft() {
        assertEquals(Rules.GrayDecision.Gray, Rules.grayDecision(insta))
    }

    @Test
    fun askingGivesColorOnceTheAppIsBackAndLeavingTakesIt() {
        assertTrue(ask(5 * minute))
        assertEquals(Rules.GrayDecision.Gray, Rules.grayDecision(insta))
        open(BuildConfig.APPLICATION_ID)
        open(insta)
        assertTrue(Rules.grayDecision(insta) is Rules.GrayDecision.Color)

        clock += 2 * minute
        open("com.other")
        assertFalse(ColorAllowance.isOn)
        assertEquals(10 * minute, ColorAllowance.leftMs(group))
        open(insta)
        assertEquals(Rules.GrayDecision.Gray, Rules.grayDecision(insta))
    }

    @Test
    fun aPopupIsNotLeaving() {
        ask(5 * minute)
        open(insta)
        open("com.other", isFullScreen = false)
        assertTrue(ColorAllowance.isOn)
    }

    @Test
    fun moreThanIsLeftIsNotGranted() {
        ColorAllowance.charge(listOf(group.id), 9 * minute)
        assertTrue(ask(10 * minute))
        open(insta)
        clock += 60 * minute
        open("com.other")
        assertEquals(0L, ColorAllowance.leftMs(group))
        Rules.onForeground(insta, null)
        assertFalse(ask(2 * minute))
    }

    @Test
    fun theDayStartsWithAllOfIt() {
        ColorAllowance.charge(listOf(group.id), 9 * minute)
        group.colorUsedDay = "2000-01-01"
        assertEquals(12 * minute, ColorAllowance.leftMs(group))
    }

    @Test
    fun everyGroupThatGraysTheAppHasToHaveSome() {
        val strict = RuleGroups.create { appExceptions = setOf(insta); grayAfterMs = 0L }
        try {
            Rules.onForeground(insta, null)
            assertFalse(ask(2 * minute))
        } finally {
            RuleGroups.delete(strict.id)
        }
    }

    @Test
    fun thereIsNothingToAskForElsewhere() {
        Rules.onForeground("com.other", null)
        assertNull(ColorAllowance.target())
    }

    @Test
    fun aPauseEndsIt() {
        ask(5 * minute)
        open(insta)
        PauseButtonFeature.pauseFor(RuntimeEnvironment.getApplication(), minute)
        assertFalse(ColorAllowance.isOn)
        assertFalse(ColorAllowance.canAsk())
        PauseButtonFeature.resume()
    }

    @Test
    fun anAllowanceFromBeforeBecomesOneToAskFor() {
        group.budgetMs = 20 * minute
        group.grayAfterMs = 20 * minute
        group.normalize()
        assertEquals(20 * minute, group.colorAllowanceMs)
        assertEquals(0L, group.grayAfterMs)
        assertFalse(group.hasBudget)

        // a lock still needs its budget
        group.budgetMs = 30 * minute
        group.budgetPeriod = BudgetPeriod.DAY
        group.grayAfterMs = 10 * minute
        group.locks = true
        group.normalize()
        assertEquals(10 * minute, group.colorAllowanceMs)
        assertEquals(30 * minute, group.budgetMs)
    }
}
