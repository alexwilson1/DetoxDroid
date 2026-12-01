package com.flx_apps.digitaldetox.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DailyAppUsage::class,
        DailyGrayscaleStats::class,
        DailyDeviceStats::class,
        SelfMeasuredAppUsage::class,
        DailyWebsiteUsage::class,
        BypassEvent::class,
        ColorTime::class
    ],
    version = 6,
    exportSchema = false
)
@TypeConverters(LocalDbTypeConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dailyAppUsageDao(): DailyAppUsageDao
    abstract fun dailyGrayscaleStatsDao(): DailyGrayscaleStatsDao
    abstract fun dailyDeviceStatsDao(): DailyDeviceStatsDao
    abstract fun selfMeasuredAppUsageDao(): SelfMeasuredAppUsageDao
    abstract fun dailyWebsiteUsageDao(): DailyWebsiteUsageDao
    abstract fun bypassEventDao(): BypassEventDao

    companion object {
        /** v6 adds the [BypassEvent] table (when and for how long the rules were got past) and the
         * [ColorTime] table (why apps were gray or in color). */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bypass_events` (" +
                        "`id` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`startedAt` INTEGER NOT NULL, " +
                        "`plannedEndAt` INTEGER, " +
                        "`endedAt` INTEGER, " +
                        "`endReason` TEXT, " +
                        "`subject` TEXT, " +
                        "`lastSeenAt` INTEGER NOT NULL, " +
                        "`apps` TEXT NOT NULL, " +
                        "`detail` TEXT, " +
                        "PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bypass_events_startedAt` " +
                        "ON `bypass_events` (`startedAt`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `color_time` (" +
                        "`row_id` TEXT NOT NULL, " +
                        "`date` TEXT NOT NULL, " +
                        "`packageName` TEXT NOT NULL, " +
                        "`reason` TEXT NOT NULL, " +
                        "`timeMs` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`row_id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_color_time_date` ON `color_time` (`date`)"
                )
            }
        }

        /** v2 adds the [DailyDeviceStats] table (persisted unlock counts and hour histograms). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_device_stats` (" +
                        "`date` TEXT NOT NULL, " +
                        "`unlockCount` INTEGER NOT NULL, " +
                        "`unlockHourBuckets` TEXT NOT NULL, " +
                        "`launchHourBuckets` TEXT NOT NULL, " +
                        "PRIMARY KEY(`date`))"
                )
            }
        }

        /** v3 adds the scroll-odometer column ([DailyAppUsage.scrollDistancePx]). */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `daily_app_usage` " +
                        "ADD COLUMN `scrollDistancePx` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        /** v4 adds the [SelfMeasuredAppUsage] table (foreground time we measured ourselves). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `self_measured_app_usage` (" +
                        "`row_id` TEXT NOT NULL, " +
                        "`date` TEXT NOT NULL, " +
                        "`packageName` TEXT NOT NULL, " +
                        "`foregroundTimeMs` INTEGER NOT NULL, " +
                        "`launchCount` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`row_id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_self_measured_app_usage_date` " +
                        "ON `self_measured_app_usage` (`date`)"
                )
            }
        }

        /** v5 adds the [DailyWebsiteUsage] table (time on websites, while it is counted). */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `daily_website_usage` (" +
                        "`row_id` TEXT NOT NULL, " +
                        "`date` TEXT NOT NULL, " +
                        "`site` TEXT NOT NULL, " +
                        "`timeMs` INTEGER NOT NULL, " +
                        "`visitCount` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`row_id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_daily_website_usage_date` " +
                        "ON `daily_website_usage` (`date`)"
                )
            }
        }
    }
}
