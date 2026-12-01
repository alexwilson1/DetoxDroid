package com.flx_apps.digitaldetox.bypass

import com.flx_apps.digitaldetox.data.BypassEvent
import java.util.UUID

/** The ways past the rules that are recorded. */
enum class BypassType {
    /** A pause started on the home screen. */
    PAUSE_HOME,

    /** A pause started by the tile, the hardware key, the assistant or the notification. */
    PAUSE_QUICK,

    /** An app or website opened after its wait, until the screen goes off. */
    WAIT_OPENED,

    /** "I'll finish this one" on a scroll break. */
    SCROLL_GRACE,

    /** Color asked for, which is allowed: no way past the rules, but worth a record. */
    COLOR_ASKED,

    /** DetoxDroid switched off. */
    STOP,

    /** DetoxDroid force-stopped, or stopped by the phone, which looks the same. */
    FORCE_STOP,

    /** A group switched off. */
    GROUP_OFF,

    /** A group's settings made looser. */
    GROUP_LOOSENED,

    /** A group deleted. */
    GROUP_DELETED;

    val isPause: Boolean get() = this == PAUSE_HOME || this == PAUSE_QUICK

    val isBypass: Boolean get() = this != COLOR_ASKED

    /** Whether DetoxDroid was off, so that only the system knows the apps in front. */
    val isOff: Boolean get() = this == STOP || this == FORCE_STOP

    /** Whether it changed the rules, which has no length that could be added to the others. */
    val isGroupChange: Boolean
        get() = this == GROUP_OFF || this == GROUP_LOOSENED || this == GROUP_DELETED

    /** Whether it lets one app through, so that only the time in that app counts. */
    val isForOneApp: Boolean get() = this == WAIT_OPENED || this == SCROLL_GRACE || this == COLOR_ASKED

    /** Whether it goes on across restarts of DetoxDroid. */
    val survivesRestart: Boolean get() = isOff || isGroupChange
}

/** How a bypass ended. */
enum class BypassEnd {
    /** It ran for as long as it was meant to. */
    EXPIRED,

    /** The user ended it before that. */
    RESUMED,

    /** The emergency brake ended it. */
    BRAKE,

    /** The screen went off. */
    SCREEN_OFF,

    /** The user left the app, or a break led them out of it. */
    LEFT,

    /** DetoxDroid or the group was switched on again. */
    SWITCHED_ON,

    /** DetoxDroid was paused or stopped meanwhile, or the group was deleted. */
    SUPERSEDED,

    /** DetoxDroid was killed or the phone restarted meanwhile. */
    INTERRUPTED
}

/**
 * Keeps track of the bypasses that are going on and of the apps in front meanwhile. [save] is
 * handed every state that should survive. Not thread-safe, see [BypassLog].
 */
class BypassRecorder(private val save: suspend (BypassEvent) -> Unit) {
    private class Open(var event: BypassEvent, val type: BypassType, val key: String?) {
        val appTimes = event.appTimes.toMutableMap()
    }

    private val open = mutableListOf<Open>()

    /** The app in front, and what the groups take it for: the app itself or a website's entry. */
    private var frontApp: String? = null
    private var frontSubject: String? = null
    private var countedUntil = 0L

    /** Takes over what was still going on when the process ended the last time. */
    suspend fun restore(events: List<BypassEvent>, now: Long) {
        events.forEach { event ->
            val type = runCatching { BypassType.valueOf(event.type) }.getOrNull()
            if (type != null && type.survivesRestart) {
                open += Open(event, type, event.subject)
                return@forEach
            }
            // a pause holds until DetoxDroid is back, the others were over with the last sign of life
            val endedAt = if (type?.isPause == true) {
                minOf(now, event.plannedEndAt ?: now)
            } else {
                event.lastSeenAt
            }
            save(event.copy(endedAt = endedAt, endReason = BypassEnd.INTERRUPTED.name))
        }
    }

    /**
     * @param key what tells this bypass from others of its type: the app, website or group
     * @param subject what is stored as its name, which can be less than [key] says
     */
    suspend fun start(
        type: BypassType, now: Long, key: String? = null, subject: String? = null,
        plannedEndAt: Long? = null, detail: String? = null
    ) {
        settle(now)
        if (type.isPause) end(BypassEnd.EXPIRED, now) { t, _ -> t.isPause }
        if (open.any { it.type == type && it.key == key }) return
        val event = BypassEvent(
            id = UUID.randomUUID().toString(), type = type.name, startedAt = now,
            plannedEndAt = plannedEndAt, subject = subject, detail = detail
        )
        open += Open(event, type, key)
        save(event)
    }

    /** Ends the bypasses that [which] picks by type and key, and returns them. */
    suspend fun end(
        reason: BypassEnd, now: Long, which: (BypassType, String?) -> Boolean
    ): List<BypassEvent> {
        settle(now)
        val ending = open.filter { which(it.type, it.key) }
        open.removeAll(ending)
        return ending.map {
            val planned = it.event.plannedEndAt
            val ranOut = planned != null && now >= planned
            val ended = it.event.copy(
                endedAt = if (ranOut) planned else maxOf(now, it.event.startedAt),
                endReason = (if (ranOut) BypassEnd.EXPIRED else reason).name,
                lastSeenAt = now,
                apps = BypassEvent.encodeApps(it.appTimes)
            )
            save(ended)
            ended
        }
    }

    /** [app] came to the front, or nothing is (null). */
    suspend fun onForeground(app: String?, subject: String?, now: Long) {
        if (app == frontApp && subject == frontSubject) return
        settle(now)
        frontApp = app
        frontSubject = subject
        open.filterNot { it.type.survivesRestart }.forEach {
            it.event = it.event.copy(
                lastSeenAt = now, apps = BypassEvent.encodeApps(it.appTimes)
            )
            save(it.event)
        }
    }

    /** Books the time since the last call on what was in front. */
    private fun settle(now: Long) {
        val app = frontApp
        val from = countedUntil
        countedUntil = now
        if (app == null) return
        open.forEach {
            if (it.type.survivesRestart) return@forEach
            if (it.type.isForOneApp && it.key != app && it.key != frontSubject) return@forEach
            val until = minOf(now, it.event.plannedEndAt ?: now)
            val ms = until - maxOf(from, it.event.startedAt)
            if (ms > 0) it.appTimes.merge(app, ms, Long::plus)
        }
    }
}
