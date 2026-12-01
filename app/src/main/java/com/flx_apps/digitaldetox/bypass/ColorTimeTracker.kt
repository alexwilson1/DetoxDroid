package com.flx_apps.digitaldetox.bypass

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.flx_apps.digitaldetox.BuildConfig
import com.flx_apps.digitaldetox.features.GrayscaleAppsFeature
import com.flx_apps.digitaldetox.features.PauseButtonFeature
import com.flx_apps.digitaldetox.rules.GroupBudgets
import com.flx_apps.digitaldetox.rules.RuleGroup
import com.flx_apps.digitaldetox.rules.RuleGroups
import com.flx_apps.digitaldetox.rules.Rules
import com.flx_apps.digitaldetox.system_integration.DetoxDroidAccessibilityService
import com.flx_apps.digitaldetox.websites.WebPage
import com.flx_apps.digitaldetox.websites.Websites
import java.time.LocalDate
import java.time.LocalDateTime
import timber.log.Timber

/** Why an app that a group turns gray was gray, or was not. */
enum class ColorReason {
    GRAY,

    /** Paused, and it would have been gray otherwise. */
    PAUSED,

    /** The group lets it be in color until some of the budget is used. */
    ALLOWANCE,

    /** No group that turns it gray is inside its schedule. */
    OUT_OF_SCHEDULE,

    /** Every group that turns it gray is switched off. */
    GROUP_OFF,

    /** No filter is switched on or allowed. */
    FILTER_OFF,

    /** In a window that does not fill the screen, which is left alone by default. */
    NOT_FULL_SCREEN,

    /** DetoxDroid was off. */
    STOPPED,

    /** It should have been gray and was not. */
    UNEXPLAINED;

    companion object {
        /**
         * @param isGray whether the screen is gray
         * @param covering the groups that turn the app gray, whether they count right now or not
         * @param isGrayDue whether one that counts right now says gray at this point
         * @param isLeftAlone whether the app's window was skipped for not filling the screen
         * @return null for an app that no group turns gray
         */
        fun of(
            isGray: Boolean,
            isPaused: Boolean,
            hasFilter: Boolean,
            isGrayDue: Boolean,
            isLeftAlone: Boolean,
            covering: List<RuleGroup>,
            now: LocalDateTime = LocalDateTime.now()
        ): ColorReason? = when {
            covering.isEmpty() -> null
            isGray -> GRAY
            isGrayDue -> when {
                isPaused -> PAUSED
                !hasFilter -> FILTER_OFF
                isLeftAlone -> NOT_FULL_SCREEN
                else -> UNEXPLAINED
            }

            covering.any { it.isActiveAt(now) } -> ALLOWANCE
            covering.any { it.isEnabled } -> OUT_OF_SCHEDULE
            else -> GROUP_OFF
        }
    }
}

/**
 * Adds up how long each app that a group turns gray was gray or in color, and why. It looks at
 * every app switch and every [SAMPLE_MS] in between, since a budget, a pause or a schedule can end
 * with the app staying in front. Main thread only.
 */
object ColorTimeTracker {
    private const val SAMPLE_MS = 10_000L

    /** More than this between two looks is the phone having slept. */
    private const val MAX_STRETCH_MS = 3 * SAMPLE_MS

    private val NOT_APPS = setOf("com.android.systemui", BuildConfig.APPLICATION_ID)

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val sample = Runnable { look() }

    private var app: String? = null
    private var page: WebPage? = null
    /** The app the time since the last look goes to. */
    private var counted: String? = null
    private var reason: ColorReason? = null
    private var since = 0L

    /** [app] is in front, showing [page] if it is a browser; null when nothing is. */
    fun onForeground(app: String?, page: WebPage? = null) {
        settle()
        this.app = app
        this.page = page
        look()
    }

    /** Something that decides about the color may have changed. */
    fun look() {
        handler.removeCallbacks(sample)
        settle()
        counted = null
        val reported = app ?: return
        // what the window events say can lag behind: a popup of the app before comes late, or an
        // app's opening was missed, which is just the case to find
        val inFront = DetoxDroidAccessibilityService.instance?.activeWindowPackage() ?: reported
        if (inFront !in NOT_APPS) {
            counted = inFront
            reason = runCatching { reasonFor(inFront, page.takeIf { inFront == reported }) }
                .onFailure { Timber.w(it, "Could not tell why %s is in color", inFront) }.getOrNull()
        }
        handler.postDelayed(sample, SAMPLE_MS)
    }

    private fun settle() {
        val now = SystemClock.elapsedRealtime()
        val stretch = now - since
        since = now
        val app = counted ?: return
        val reason = reason ?: return
        if (stretch in 1..MAX_STRETCH_MS) BypassLog.onColorTime(app, reason, stretch)
    }

    private fun reasonFor(app: String, page: WebPage?): ColorReason? {
        val covering = RuleGroups.all.filter { group ->
            group.grays && group.appliesTo(page?.let { Websites.foregroundEntry(group, it) } ?: app)
        }
        // worked out afresh: while paused, Rules keeps no app in front
        val due = Rules.resolve(app, page).groups().filter { it.grays }
            .any { GroupBudgets.isGrayReached(it) }
        return ColorReason.of(
            isGray = GrayscaleAppsFeature.isScreenGray(),
            isPaused = PauseButtonFeature.isFeaturePaused(GrayscaleAppsFeature),
            hasFilter = GrayscaleAppsFeature.hasEffects(),
            isGrayDue = due,
            isLeftAlone = GrayscaleAppsFeature.skippedForNotFullScreen,
            covering = covering
        )
    }
}
