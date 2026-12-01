package com.flx_apps.digitaldetox.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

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
}
