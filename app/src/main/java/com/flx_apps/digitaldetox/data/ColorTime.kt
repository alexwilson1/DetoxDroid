package com.flx_apps.digitaldetox.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate

/**
 * How long an app that a group turns gray was in front on one day, by why it was gray or in color.
 * @see com.flx_apps.digitaldetox.bypass.ColorTimeTracker
 */
@Entity(tableName = "color_time", indices = [Index(value = ["date"])])
data class ColorTime(
    @PrimaryKey
    @ColumnInfo(name = "row_id")
    val rowId: String,
    val date: LocalDate,
    val packageName: String,
    /** A [com.flx_apps.digitaldetox.bypass.ColorReason] by name. */
    val reason: String,
    val timeMs: Long
) {
    companion object {
        fun of(date: LocalDate, packageName: String, reason: String, timeMs: Long) =
            ColorTime("${date}_${packageName}_$reason", date, packageName, reason, timeMs)
    }
}
