package com.flx_apps.digitaldetox.bypass

import com.flx_apps.digitaldetox.data.BypassEvent
import java.time.Instant
import java.time.ZoneId

/** How often a way past the rules was taken, and for how long altogether. */
data class BypassTypeTotal(val type: BypassType, val count: Int, val durationMs: Long)

/** What the bypasses of a period amount to. */
data class BypassSummary(
    /** Newest first. */
    val events: List<BypassEvent> = emptyList(),
    val byType: List<BypassTypeTotal> = emptyList(),
    /**
     * Without the groups that are switched off: one that stays off for good would drown out
     * everything else.
     */
    val count: Int = 0,
    val totalMs: Long = 0L,
    /** Of the pauses that are over, how long they were meant to be and how long they were. */
    val averagePlannedPauseMs: Long? = null,
    val averageActualPauseMs: Long? = null,
    /** The time in each app during bypasses, most first. */
    val appTimes: List<Pair<String, Long>> = emptyList(),
    /** The bypasses per hour of day they began in (24 slots). */
    val hourBuckets: IntArray = IntArray(24)
) {
    val averageMs: Long get() = if (count == 0) 0L else totalMs / count

    companion object {
        /** How long [event] let the user through, as of [now]. */
        fun durationMs(event: BypassEvent, now: Long): Long {
            val type = typeOf(event) ?: return 0L
            // one app let through is only a way past the rules while it is in front
            if (type.isForOneApp) return event.appTimes.values.sum()
            val end = event.endedAt ?: minOf(now, event.plannedEndAt ?: now)
            return (end - event.startedAt).coerceAtLeast(0L)
        }

        fun typeOf(event: BypassEvent): BypassType? =
            runCatching { BypassType.valueOf(event.type) }.getOrNull()

        /** @param ignoreApp apps that say nothing, like the home screen */
        fun of(
            events: List<BypassEvent>, now: Long, zone: ZoneId = ZoneId.systemDefault(),
            ignoreApp: (String) -> Boolean = { false }
        ): BypassSummary {
            val known = events.filter { typeOf(it) != null }
            val counted = known.filter { typeOf(it) != BypassType.GROUP_OFF }
            val pauses = known.filter {
                typeOf(it)!!.isPause && it.endedAt != null && it.plannedEndAt != null
            }
            val appTimes = HashMap<String, Long>()
            counted.forEach { event ->
                event.appTimes.forEach { (app, ms) ->
                    if (!ignoreApp(app)) appTimes.merge(app, ms, Long::plus)
                }
            }
            val hours = IntArray(24)
            counted.forEach { hours[Instant.ofEpochMilli(it.startedAt).atZone(zone).hour]++ }
            return BypassSummary(
                events = known.sortedByDescending { it.startedAt },
                byType = known.groupBy { typeOf(it)!! }.map { (type, ofType) ->
                    BypassTypeTotal(type, ofType.size, ofType.sumOf { durationMs(it, now) })
                }.sortedBy { it.type },
                count = counted.size,
                totalMs = counted.sumOf { durationMs(it, now) },
                averagePlannedPauseMs = pauses.takeIf { it.isNotEmpty() }
                    ?.let { p -> p.sumOf { it.plannedEndAt!! - it.startedAt } / p.size },
                averageActualPauseMs = pauses.takeIf { it.isNotEmpty() }
                    ?.let { p -> p.sumOf { durationMs(it, now) } / p.size },
                appTimes = appTimes.entries.sortedByDescending { it.value }.map { it.key to it.value },
                hourBuckets = hours
            )
        }
    }
}
