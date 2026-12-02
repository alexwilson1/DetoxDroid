package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.system_integration.screenTimeOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** What counts as on screen out of the two times Android keeps. */
class ScreenTimeTest {
    @Test
    fun theSmallerTimeCounts() {
        // Reddit on the 22nd: visible through the night, used for half an hour
        assertEquals(1_730_444L, screenTimeOf(visibleMs = 27_086_475L, foregroundMs = 1_730_444L))
        // in front behind the share sheet
        assertEquals(60_000L, screenTimeOf(visibleMs = 60_000L, foregroundMs = 90_000L))
    }

    @Test
    fun aMissingTimeIsNotZero() {
        assertEquals(5L, screenTimeOf(visibleMs = 0L, foregroundMs = 5L))
        assertEquals(5L, screenTimeOf(visibleMs = 5L, foregroundMs = 0L))
    }
}
