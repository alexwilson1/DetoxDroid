package com.flx_apps.digitaldetox

import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.room.Room
import com.flx_apps.digitaldetox.data.AppDatabase
import com.flx_apps.digitaldetox.data.DailyAppUsage
import com.flx_apps.digitaldetox.data.DataStore
import com.flx_apps.digitaldetox.data.editLocked
import com.flx_apps.digitaldetox.data.repository.UsageStatsRepository
import com.flx_apps.digitaldetox.system_integration.UsageStatsProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** The past days out of the system's event log, which begins somewhere inside its oldest day. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeepPastDaysTest {
    private val context = RuntimeEnvironment.getApplication()
    private val today: LocalDate = LocalDate.now()
    private val oldest = today.minusDays(9)
    private lateinit var database: AppDatabase
    private lateinit var repository: UsageStatsRepository

    @Before
    fun setUp() {
        DetoxDroidApplication.appContext = context
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = UsageStatsRepository(
            database.dailyAppUsageDao(), database.dailyGrayscaleStatsDao(),
            database.dailyDeviceStatsDao(), database.selfMeasuredAppUsageDao(),
            database.dailyWebsiteUsageDao()
        )
        runBlocking {
            DataStore.editLocked {
                it.remove(booleanPreferencesKey("UsageStatsRepository_oldestDayChecked"))
                it.remove(booleanPreferencesKey("UsageStatsRepository_pastDaysRebuilt"))
            }
        }
    }

    @After
    fun tearDown() = database.close()

    private fun event(app: String, day: LocalDate, hour: Int, minute: Int, type: Int) =
        shadowOf(context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).addEvent(
            app, day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), type
        )

    private fun use(app: String, day: LocalDate, hour: Int, from: Int, until: Int) {
        event(app, day, hour, from, Event.ACTIVITY_RESUMED)
        event(app, day, hour, until, Event.ACTIVITY_PAUSED)
    }

    /** A log that begins with Reddit being closed in the morning of [oldest]. */
    private fun beginLog() {
        event("reddit", oldest, 8, 50, Event.ACTIVITY_PAUSED)
        use("insta", oldest, 9, 0, 10)
        (1L..8L).forEach { use("insta", today.minusDays(it), 12, 0, 20) }
    }

    private fun saved(day: LocalDate) = runBlocking {
        database.dailyAppUsageDao().getForDate(day).associate { it.packageName to it.totalTimeMs / 60_000 }
    }

    private fun save(day: LocalDate, app: String, minutes: Long, launches: Int) = runBlocking {
        database.dailyAppUsageDao().upsertAll(
            listOf(
                DailyAppUsage(
                    DailyAppUsage.createRowId(day, app), day, app, minutes * 60_000, launches, launches,
                    0, 0, 0, 0
                )
            )
        )
    }

    @Test
    fun anAppClosedWhereTheLogBeginsWasNotOpenSinceMidnight() {
        beginLog()
        val days = UsageStatsProvider.queryDailyUsage(11).toMap()
        assertEquals(emptyMap<String, Long>(), days[oldest])
        assertEquals(mapOf("insta" to 1_200_000L), days[today.minusDays(8)])
    }

    @Test
    fun anAppOpenOverMidnightCountsFromMidnight() {
        beginLog()
        event("reddit", today.minusDays(4), 23, 50, Event.ACTIVITY_RESUMED)
        event("reddit", today.minusDays(3), 0, 15, Event.ACTIVITY_PAUSED)
        val days = UsageStatsProvider.queryDailyUsage(11).toMap()
        assertEquals(600_000L, days.getValue(today.minusDays(4))["reddit"])
        assertEquals(900_000L, days.getValue(today.minusDays(3))["reddit"])
    }

    @Test
    fun theDayThatWasSavedWrongGoesAndTheOthersStay() = runBlocking {
        beginLog()
        save(oldest, "reddit", 530, launches = 0)
        save(today.minusDays(8), "insta", 20, launches = 0)
        save(today.minusDays(1), "insta", 33, launches = 4)
        repository.keepPastDays()
        assertEquals(emptyMap<String, Long>(), saved(oldest))
        assertEquals(mapOf("insta" to 20L), saved(today.minusDays(8)))
        assertEquals(mapOf("insta" to 20L), saved(today.minusDays(5)))
        assertEquals(mapOf("insta" to 33L), saved(today.minusDays(1)))
        // once only: the day that is the oldest now stays
        UsageStatsRepository(
            database.dailyAppUsageDao(), database.dailyGrayscaleStatsDao(),
            database.dailyDeviceStatsDao(), database.selfMeasuredAppUsageDao(),
            database.dailyWebsiteUsageDao()
        ).keepPastDays()
        assertEquals(mapOf("insta" to 20L), saved(today.minusDays(8)))
    }

    @Test
    fun theDaysTakenFromTheSystemAreWrittenAnewOnce() = runBlocking {
        beginLog()
        val day = today.minusDays(6)
        save(day, "reddit", 450, launches = 0)
        save(today.minusDays(2), "insta", 33, launches = 4)
        repository.keepPastDays()
        assertEquals(mapOf("insta" to 20L), saved(day))
        assertEquals(mapOf("insta" to 33L), saved(today.minusDays(2)))
        // once only
        save(day, "reddit", 450, launches = 0)
        UsageStatsRepository(
            database.dailyAppUsageDao(), database.dailyGrayscaleStatsDao(),
            database.dailyDeviceStatsDao(), database.selfMeasuredAppUsageDao(),
            database.dailyWebsiteUsageDao()
        ).keepPastDays()
        assertEquals(mapOf("insta" to 20L, "reddit" to 450L), saved(day))
    }

    @Test
    fun aDayDetoxDroidSawItselfStays() = runBlocking {
        beginLog()
        save(today.minusDays(20), "insta", 45, launches = 3)
        repository.keepPastDays()
        assertEquals(mapOf("insta" to 45L), saved(today.minusDays(20)))
    }
}
