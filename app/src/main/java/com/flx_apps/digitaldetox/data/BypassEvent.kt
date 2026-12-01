package com.flx_apps.digitaldetox.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One time the user got past their own rules. Kept on the phone only, and pruned with the rest of
 * the usage history.
 * @see com.flx_apps.digitaldetox.bypass.BypassLog
 */
@Entity(tableName = "bypass_events", indices = [Index(value = ["startedAt"])])
data class BypassEvent(
    @PrimaryKey
    val id: String,
    /** A [com.flx_apps.digitaldetox.bypass.BypassType] by name. */
    val type: String,
    val startedAt: Long,
    /** When it was meant to end, for the types that have such a time. */
    val plannedEndAt: Long? = null,
    /** Null while it is still going on. */
    val endedAt: Long? = null,
    /** A [com.flx_apps.digitaldetox.bypass.BypassEnd] by name. */
    val endReason: String? = null,
    /** The app that was let through or the id of the group; null for a website or for none. */
    val subject: String? = null,
    val lastSeenAt: Long = startedAt,
    /** Milliseconds per app in front meanwhile, as "package=ms" joined by ";". */
    val apps: String = "",
    /**
     * What got looser ([com.flx_apps.digitaldetox.bypass.Loosening]), a deleted group's name, or
     * that the screen stayed gray while DetoxDroid was off.
     */
    val detail: String? = null
) {
    val appTimes: Map<String, Long>
        get() = apps.split(';').mapNotNull { entry ->
            val ms = entry.substringAfterLast('=', "").toLongOrNull() ?: return@mapNotNull null
            entry.substringBeforeLast('=') to ms
        }.toMap()

    companion object {
        fun encodeApps(times: Map<String, Long>): String =
            times.filterValues { it > 0 }.entries.joinToString(";") { "${it.key}=${it.value}" }
    }
}
