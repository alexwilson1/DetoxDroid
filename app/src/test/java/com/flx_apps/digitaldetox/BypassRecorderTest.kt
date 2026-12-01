package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.bypass.BypassEnd
import com.flx_apps.digitaldetox.bypass.BypassRecorder
import com.flx_apps.digitaldetox.bypass.BypassSummary
import com.flx_apps.digitaldetox.bypass.BypassType
import com.flx_apps.digitaldetox.data.BypassEvent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

/** What [BypassRecorder] stores of the ways past the rules, and what [BypassSummary] makes of it. */
class BypassRecorderTest {
    private val saved = linkedMapOf<String, BypassEvent>()
    private val recorder = BypassRecorder { saved[it.id] = it }
    private val only get() = saved.values.single()

    @Test
    fun aPauseEndedEarlyKeepsBothLengthsAndTheAppsMeanwhile() = runTest {
        recorder.onForeground("launcher", "launcher", 0)
        recorder.start(BypassType.PAUSE_HOME, 1_000, plannedEndAt = 301_000)
        recorder.onForeground("insta", "insta", 11_000)
        recorder.onForeground(null, null, 51_000)
        recorder.end(BypassEnd.RESUMED, 61_000) { type, _ -> type.isPause }

        assertEquals(BypassEnd.RESUMED.name, only.endReason)
        assertEquals(61_000L, only.endedAt)
        assertEquals(301_000L, only.plannedEndAt)
        assertEquals(mapOf("launcher" to 10_000L, "insta" to 40_000L), only.appTimes)
        assertEquals(60_000L, BypassSummary.durationMs(only, 999_000))
    }

    @Test
    fun aPauseNoticedLateEndsWhenItWasMeantTo() = runTest {
        recorder.start(BypassType.PAUSE_QUICK, 0, plannedEndAt = 10_000)
        recorder.onForeground("insta", "insta", 4_000)
        recorder.end(BypassEnd.RESUMED, 90_000) { type, _ -> type.isPause }

        assertEquals(10_000L, only.endedAt)
        assertEquals(BypassEnd.EXPIRED.name, only.endReason)
        assertEquals(mapOf("insta" to 6_000L), only.appTimes)
    }

    @Test
    fun anAppLetThroughCountsOnlyWhileInFront() = runTest {
        recorder.start(BypassType.WAIT_OPENED, 0, key = "insta", subject = "insta")
        recorder.onForeground("insta", "insta", 1_000)
        recorder.onForeground("mail", "mail", 6_000)
        recorder.onForeground("insta", "insta", 20_000)
        recorder.end(BypassEnd.SCREEN_OFF, 22_000) { type, _ -> type == BypassType.WAIT_OPENED }

        assertEquals(mapOf("insta" to 7_000L), only.appTimes)
        assertEquals(7_000L, BypassSummary.durationMs(only, 99_000))
    }

    @Test
    fun aWebsiteLetThroughIsTimedWithoutBeingStored() = runTest {
        recorder.start(BypassType.WAIT_OPENED, 0, key = "web:x.com", subject = null)
        recorder.onForeground("browser", "web:x.com", 1_000)
        recorder.onForeground("browser", "browser", 4_000)
        recorder.end(BypassEnd.SCREEN_OFF, 9_000) { _, _ -> true }

        assertNull(only.subject)
        assertEquals(mapOf("browser" to 3_000L), only.appTimes)
    }

    @Test
    fun aRestartEndsAPauseButNotDetoxDroidBeingOff() = runTest {
        val pause = BypassEvent("p", BypassType.PAUSE_HOME.name, 0, plannedEndAt = 50_000)
        val wait = BypassEvent("w", BypassType.WAIT_OPENED.name, 0, lastSeenAt = 5_000)
        val stop = BypassEvent("s", BypassType.STOP.name, 0)
        recorder.restore(listOf(pause, wait, stop), 20_000)

        assertEquals(20_000L, saved["p"]!!.endedAt)
        assertEquals(5_000L, saved["w"]!!.endedAt)
        assertEquals(BypassEnd.INTERRUPTED.name, saved["p"]!!.endReason)
        assertNull(saved["s"])

        recorder.end(BypassEnd.SWITCHED_ON, 30_000) { type, _ -> type == BypassType.STOP }
        assertEquals(30_000L, saved["s"]!!.endedAt)
    }

    @Test
    fun theSummaryLeavesSwitchedOffGroupsOutOfTheTotals() {
        val events = listOf(
            BypassEvent("a", BypassType.PAUSE_HOME.name, 0, plannedEndAt = 600_000, endedAt = 300_000,
                apps = "insta=200000;launcher=1000"),
            BypassEvent("b", BypassType.PAUSE_QUICK.name, 3_600_000, plannedEndAt = 3_800_000,
                endedAt = 3_700_000, apps = "insta=50000"),
            BypassEvent("c", BypassType.GROUP_OFF.name, 0)
        )
        val summary = BypassSummary.of(events, 10_000_000, ZoneOffset.UTC) { it == "launcher" }

        assertEquals(2, summary.count)
        assertEquals(400_000L, summary.totalMs)
        assertEquals(200_000L, summary.averageMs)
        assertEquals(400_000L, summary.averagePlannedPauseMs)
        assertEquals(200_000L, summary.averageActualPauseMs)
        assertEquals(listOf("insta" to 250_000L), summary.appTimes)
        assertEquals(1, summary.hourBuckets[0])
        assertEquals(1, summary.hourBuckets[1])
        assertEquals(3, summary.byType.size)
    }
}
