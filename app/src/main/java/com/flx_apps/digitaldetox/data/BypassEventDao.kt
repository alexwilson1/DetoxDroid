package com.flx_apps.digitaldetox.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import java.time.LocalDate

@Dao
interface BypassEventDao {
    /** The bypasses that began in [startMs] (inclusive) to [endMs] (exclusive), newest first. */
    @Query("SELECT * FROM bypass_events WHERE startedAt >= :startMs AND startedAt < :endMs ORDER BY startedAt DESC")
    suspend fun getStartedBetween(startMs: Long, endMs: Long): List<BypassEvent>

    @Query("SELECT * FROM bypass_events WHERE endedAt IS NULL")
    suspend fun getOpen(): List<BypassEvent>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(event: BypassEvent)

    /** Keeps what is still going on, however long ago it began. */
    @Query("DELETE FROM bypass_events WHERE startedAt < :cutoffMs AND endedAt IS NOT NULL")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM bypass_events WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM color_time WHERE date BETWEEN :start AND :end")
    suspend fun getColorTimes(start: LocalDate, end: LocalDate): List<ColorTime>

    @Query("SELECT * FROM color_time WHERE row_id = :rowId")
    suspend fun getColorTime(rowId: String): ColorTime?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertColorTime(time: ColorTime)

    /** Adds to what is there, from one writer at a time. */
    @Transaction
    suspend fun addColorTime(time: ColorTime) {
        val before = getColorTime(time.rowId)?.timeMs ?: 0L
        upsertColorTime(time.copy(timeMs = before + time.timeMs))
    }

    @Query("DELETE FROM color_time WHERE date < :cutoff")
    suspend fun deleteColorTimesBefore(cutoff: LocalDate): Int
}
