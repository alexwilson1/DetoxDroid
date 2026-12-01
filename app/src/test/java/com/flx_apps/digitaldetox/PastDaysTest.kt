package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.system_integration.UsageStatsProvider
import com.flx_apps.digitaldetox.system_integration.UsageStatsProvider.Bucket
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** The days the system still has from before DetoxDroid wrote them down. */
class PastDaysTest {
    private val today = LocalDate.of(2026, 12, 1)

    /** A bucket of a day that began at [hour] of [date]. */
    private fun bucket(date: LocalDate, hour: Int, timeMs: Long, app: String = "insta"): Bucket {
        val start = date.atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        return Bucket(app, start, start + 24 * 3_600_000L, timeMs)
    }

    @Test
    fun aBucketCountsForOneDayOnly() {
        val day = today.minusDays(5)
        val days = UsageStatsProvider.bucketsByDate(
            listOf(
                bucket(day, 10, 100L),
                // the same one again, as a query can hand it back
                bucket(day, 10, 100L),
                bucket(day.plusDays(1), 10, 50L),
                bucket(day, 10, 7L, app = "reddit"),
                bucket(day, 10, 0L, app = "unused"),
            ), ZoneOffset.UTC
        )
        assertEquals(
            mapOf(
                day to mapOf("insta" to 100L, "reddit" to 7L),
                day.plusDays(1) to mapOf("insta" to 50L)
            ), days
        )
        // mostly the day after
        assertEquals(
            setOf(day.plusDays(1)),
            UsageStatsProvider.bucketsByDate(listOf(bucket(day, 20, 1L)), ZoneOffset.UTC).keys
        )
    }

    @Test
    fun theLogIsUsedWhereItHasTheWholeDay() {
        val events = listOf(mapOf("a" to 1L), mapOf("a" to 2L), mapOf("a" to 3L), null, null, null)
        val buckets = (0L..4L).associate { today.minusDays(it) to mapOf("a" to 10L + it) }
        assertEquals(
            listOf(1L, 2L, 12L, 13L, 14L),
            UsageStatsProvider.mergeDays(today, 5, events, buckets).map { it.second["a"] }
        )
    }

    @Test
    fun theOldestDayOfTheLogIsNotTakenFromIt() {
        val events = listOf(mapOf("a" to 1L), null, mapOf("a" to 530L), null)
        val days = UsageStatsProvider.mergeDays(today, 3, events, emptyMap())
        assertEquals(listOf(mapOf("a" to 1L), emptyMap(), emptyMap()), days.map { it.second })
        // a day the phone was off does not make the one after it the oldest
        val gap = listOf(mapOf("a" to 1L), mapOf("a" to 2L), null, mapOf("a" to 3L))
        assertEquals(
            mapOf("a" to 2L), UsageStatsProvider.mergeDays(today, 3, gap, emptyMap())[1].second
        )
    }

    @Test
    fun aDayNobodyHasIsEmpty() {
        val events = listOf(mapOf("a" to 1L), null, mapOf("a" to 2L), null)
        val days = UsageStatsProvider.mergeDays(today, 3, events, emptyMap())
        assertEquals(listOf(mapOf("a" to 1L), emptyMap(), emptyMap()), days.map { it.second })
        assertEquals(today.minusDays(2), days.last().first)
    }
}
