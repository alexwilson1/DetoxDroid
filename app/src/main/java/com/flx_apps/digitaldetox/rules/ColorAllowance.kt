package com.flx_apps.digitaldetox.rules

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.flx_apps.digitaldetox.R
import com.flx_apps.digitaldetox.bypass.BypassEnd
import com.flx_apps.digitaldetox.bypass.BypassLog
import com.flx_apps.digitaldetox.features.EmergencyBrakeFeature
import com.flx_apps.digitaldetox.features.PauseButtonFeature
import com.flx_apps.digitaldetox.system_integration.DetoxDroidAccessibilityService
import com.flx_apps.digitaldetox.util.formatDurationMsCompact
import timber.log.Timber
import java.time.LocalDate

/**
 * Color on request. What a group turns gray is gray from the first second; color is something the
 * user asks for, for a few minutes out of the group's [RuleGroup.colorAllowanceMs] for the day. It
 * ends when the minutes are over, when they leave the app, and when the screen goes off.
 *
 * Only time in color counts, a pause's included: pausing would otherwise be color without end.
 * Main thread only, like the service and the features.
 */
object ColorAllowance {
    /** What can be asked for at once, as far as there is that much left. */
    val CHUNKS_MS = listOf(2L, 5L, 10L).map { it * 60_000L }

    /** How long the request takes: an impulse rarely survives ten seconds. */
    const val WAIT_MS = 10_000L

    /** An app that is asked for has to come back to the front within this. */
    private const val RETURN_MS = 15_000L
    private const val RETURN_CHECK_MS = 300L

    /** How often the time is booked, so that a crash gives next to none of it back. */
    private const val BOOK_MS = 10_000L

    /**
     * Something gray that color can be asked for.
     * @param subject what the groups take it for: the app, or a website's entry
     * @param groups the groups that turn it gray, which all have to have some left
     */
    data class Target(val app: String, val subject: String, val groups: List<GroupId>)

    private class Session(val target: Target, val grantedMs: Long) {
        /** Since when it is in color and not booked yet, or 0 before the app is back in front. */
        var bookedUntil = 0L
        var usedMs = 0L
        val startedAt = elapsedMs()
    }

    private var session: Session? = null
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val tick = Runnable { onTick() }
    private val awaitReturn = Runnable { onAwaitReturn() }

    // the clock it counts with, swapped out in tests
    internal var elapsedMs: () -> Long = SystemClock::elapsedRealtime

    val isOn: Boolean get() = (session?.bookedUntil ?: 0L) > 0L

    /** Whether [subject] is in color because it was asked for, as far as [groups] go. */
    fun isOnFor(subject: String, groups: Collection<RuleGroup>): Boolean {
        val session = session ?: return false
        return session.bookedUntil > 0L && session.target.subject == subject &&
                groups.all { it.id in session.target.groups }
    }

    /** What is in front, if a group turns it gray right now. */
    fun target(): Target? {
        val foreground = Rules.foreground ?: return null
        val groups = foreground.groups().filter { it.grays }
        if (groups.isEmpty() || foreground.app == ownPackage()) return null
        return Target(foreground.app, foreground.subject, groups.map { it.id })
    }

    /** What is left for [target] today: the least of what its groups have. */
    fun leftMs(target: Target): Long = target.groups
        .minOfOrNull { id -> RuleGroups.get(id)?.let(::leftMs) ?: 0L } ?: 0L

    fun leftMs(group: RuleGroup): Long =
        (group.colorAllowanceMs - usedMs(group)).coerceAtLeast(0L)

    fun usedMs(group: RuleGroup): Long =
        if (group.colorUsedDay == LocalDate.now().toString()) group.colorUsedMs else 0L

    /** Whether color can be asked for at all right now. */
    fun canAsk(): Boolean = DetoxDroidAccessibilityService.instance != null &&
            !EmergencyBrakeFeature.isBraking() && !PauseButtonFeature.isPausing() && !isOn

    /**
     * Grants [target] color for [durationMs], or for what is left, from when it is back in front.
     * @return whether there was any to grant
     */
    fun start(target: Target, durationMs: Long): Boolean {
        val grantedMs = minOf(durationMs, leftMs(target))
        if (!canAsk() || grantedMs <= 0L) return false
        session = Session(target, grantedMs)
        handler.removeCallbacks(awaitReturn)
        handler.postDelayed(awaitReturn, RETURN_CHECK_MS)
        return true
    }

    /**
     * The app can be back without a window event that says so: where the screen the color was
     * asked for on was not announced, the app never stopped being the one in front.
     */
    private fun onAwaitReturn() {
        val session = session ?: return
        when {
            session.bookedUntil > 0L -> {}
            DetoxDroidAccessibilityService.instance?.activeWindowPackage() == session.target.app -> {
                goLive(session)
                Rules.reevaluateForeground()
            }

            elapsedMs() - session.startedAt > RETURN_MS -> end(BypassEnd.LEFT)
            else -> handler.postDelayed(awaitReturn, RETURN_CHECK_MS)
        }
    }

    /**
     * [app] came to the front, which the groups take for [subject]. A window that does not fill the
     * screen is a popup over the app rather than another app.
     */
    fun onForeground(app: String, subject: String, isFullScreen: Boolean) {
        val session = session ?: return
        val live = session.bookedUntil > 0L
        when {
            subject == session.target.subject -> if (!live) goLive(session)
            !isFullScreen -> {}
            // the screen the color was asked for on is still on its way out
            !live && app == ownPackage() -> {}
            else -> end(BypassEnd.LEFT)
        }
    }

    private fun goLive(session: Session) {
        handler.removeCallbacks(awaitReturn)
        session.bookedUntil = elapsedMs()
        BypassLog.onColorAsked(
            session.target.app, session.target.subject,
            plannedEndAt = System.currentTimeMillis() + session.grantedMs
        )
        scheduleTick(session)
    }

    private fun scheduleTick(session: Session) {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, minOf(BOOK_MS, session.grantedMs - session.usedMs).coerceAtLeast(1L))
    }

    private fun onTick() {
        val session = session ?: return
        book(session)
        if (session.usedMs >= session.grantedMs) {
            end(BypassEnd.EXPIRED)
            // no window event is coming while the user stays in the app
            Rules.reevaluateForeground()
        } else {
            scheduleTick(session)
        }
    }

    private fun book(session: Session) {
        if (session.bookedUntil == 0L) return
        val now = elapsedMs()
        val ms = (now - session.bookedUntil).coerceIn(0L, session.grantedMs - session.usedMs)
        session.bookedUntil = now
        session.usedMs += ms
        charge(session.target.groups, ms)
    }

    /** Takes [ms] off what [groups] have for today. */
    fun charge(groups: Collection<GroupId>, ms: Long) {
        if (ms <= 0L) return
        val today = LocalDate.now().toString()
        groups.mapNotNull(RuleGroups::get).filter { it.colorAllowanceMs > 0L }.forEach {
            val used = usedMs(it)
            it.colorUsedDay = today
            it.colorUsedMs = used + ms
        }
    }

    /** Back to gray, for [reason]. Nothing happens without color on. */
    fun end(reason: BypassEnd) {
        val session = session ?: return
        handler.removeCallbacks(tick)
        handler.removeCallbacks(awaitReturn)
        book(session)
        this.session = null
        if (session.bookedUntil > 0L) BypassLog.onColorEnded(session.target.app, reason)
        Timber.i("Color for %s ended: %s", session.target.app, reason)
        DetoxDroidAccessibilityService.instance?.updateForegroundNotification()
    }

    /** The user had enough of it. */
    fun endByUser() {
        if (!isOn) return
        end(BypassEnd.RESUMED)
        Rules.reevaluateForeground()
    }

    /** "Use color · 12 min left", or null where there is nothing to ask for. */
    fun askLabel(context: Context): String? {
        if (!canAsk()) return null
        val left = target()?.let { leftMs(it) } ?: return null
        if (left <= 0L) return null
        return context.getString(R.string.colorAllowance_ask, leftText(context, left))
    }

    /** Rounded up to the minute, so that the last seconds do not read as none. */
    fun leftText(context: Context, ms: Long): String =
        formatDurationMsCompact(context, (ms + 59_999L) / 60_000L * 60_000L)

    /** Whether any group has color to ask for, which is when the notification offers it. */
    fun isUsed(): Boolean = RuleGroups.enabled().any { it.grays && it.colorAllowanceMs > 0L }

    private fun ownPackage() = com.flx_apps.digitaldetox.BuildConfig.APPLICATION_ID
}
