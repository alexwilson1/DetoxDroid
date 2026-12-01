package com.flx_apps.digitaldetox

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.flx_apps.digitaldetox.data.AppDatabase
import com.flx_apps.digitaldetox.data.BypassEvent
import com.flx_apps.digitaldetox.data.ColorTime
import com.flx_apps.digitaldetox.data.DailyWebsiteUsage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The table of bypasses arrives in an existing database without touching what is in it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BypassMigrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun open() = Room.databaseBuilder(context, AppDatabase::class.java, "migration-test")
        .addMigrations(AppDatabase.MIGRATION_5_6).allowMainThreadQueries().build()

    @Test
    fun version5BecomesVersion6() = runBlocking {
        val today = LocalDate.now()
        open().apply {
            dailyWebsiteUsageDao().upsertAll(
                listOf(DailyWebsiteUsage("${today}_x.com", today, "x.com", 5L, 1))
            )
            close()
        }
        // back to what version 5 looked like
        SQLiteDatabase.openDatabase(
            context.getDatabasePath("migration-test").path, null, SQLiteDatabase.OPEN_READWRITE
        ).use {
            it.execSQL("DROP TABLE bypass_events")
            it.execSQL("DROP TABLE color_time")
            it.version = 5
        }

        val migrated = open()
        // Room checks the table against the entity here and throws if they differ
        val event = BypassEvent("a", "STOP", 1L)
        migrated.bypassEventDao().upsert(event)
        assertEquals(listOf(event), migrated.bypassEventDao().getOpen())
        val time = ColorTime.of(today, "insta", "PAUSED", 5L)
        migrated.bypassEventDao().addColorTime(time)
        migrated.bypassEventDao().addColorTime(time)
        assertEquals(
            listOf(time.copy(timeMs = 10L)), migrated.bypassEventDao().getColorTimes(today, today)
        )
        assertEquals(1, migrated.dailyWebsiteUsageDao().getForDate(today).size)
        migrated.close()
    }
}
