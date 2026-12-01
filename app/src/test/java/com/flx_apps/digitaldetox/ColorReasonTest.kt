package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.bypass.ColorReason
import com.flx_apps.digitaldetox.feature_types.FeatureScheduleRule
import com.flx_apps.digitaldetox.rules.RuleGroup
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ColorReasonTest {
    private val noon = LocalDateTime.of(2026, 12, 1, 12, 0)
    private lateinit var group: RuleGroup

    @Before
    fun setUp() {
        DetoxDroidApplication.appContext = RuntimeEnvironment.getApplication()
        group = RuleGroup("group_colortest").apply { isEnabled = true; scheduleRules = emptySet() }
    }

    private fun reason(
        isGray: Boolean = false, isPaused: Boolean = false, hasFilter: Boolean = true,
        isGrayDue: Boolean = true,
        isLeftAlone: Boolean = false, isAsked: Boolean = false, covering: List<RuleGroup> = listOf(group)
    ) = ColorReason.of(isGray, isPaused, hasFilter, isGrayDue, isLeftAlone, isAsked, covering, noon)

    @Test
    fun everyReasonIsToldApart() {
        assertEquals(null, reason(covering = emptyList(), isGrayDue = false))
        assertEquals(ColorReason.GRAY, reason(isGray = true))
        assertEquals(ColorReason.ASKED, reason(isAsked = true))
        assertEquals(ColorReason.PAUSED, reason(isPaused = true))
        assertEquals(ColorReason.FILTER_OFF, reason(hasFilter = false))
        assertEquals(ColorReason.NOT_FULL_SCREEN, reason(isLeftAlone = true))
        assertEquals(ColorReason.UNEXPLAINED, reason())
        assertEquals(ColorReason.ALLOWANCE, reason(isGrayDue = false))
        // in color either way, so the pause changed nothing
        assertEquals(ColorReason.ALLOWANCE, reason(isGrayDue = false, isPaused = true))
        group.scheduleRules =
            setOf(FeatureScheduleRule(emptyList(), LocalTime.of(20, 0), LocalTime.of(22, 0)))
        assertEquals(ColorReason.OUT_OF_SCHEDULE, reason(isGrayDue = false))
        group.isEnabled = false
        assertEquals(ColorReason.GROUP_OFF, reason(isGrayDue = false))
    }
}
