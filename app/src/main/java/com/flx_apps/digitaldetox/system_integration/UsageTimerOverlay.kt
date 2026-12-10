package com.flx_apps.digitaldetox.system_integration

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.datastore.preferences.core.booleanPreferencesKey
import com.flx_apps.digitaldetox.R
import com.flx_apps.digitaldetox.data.DataStoreProperty
import com.flx_apps.digitaldetox.features.PauseButtonFeature
import com.flx_apps.digitaldetox.features.UsageStatsTracker
import com.flx_apps.digitaldetox.rules.BudgetPeriod
import com.flx_apps.digitaldetox.rules.GroupBudgets
import com.flx_apps.digitaldetox.rules.RuleGroup
import com.flx_apps.digitaldetox.rules.Rules
import com.flx_apps.digitaldetox.ui.screens.rule_groups.GroupTexts
import com.flx_apps.digitaldetox.util.UsageAccessUtil
import com.flx_apps.digitaldetox.util.startOfDayMillis
import timber.log.Timber
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A small box that floats over the apps of the groups that show a timer (see
 * [RuleGroup.showsTimer]) and that the user can drag anywhere. Its numbers tick up on every frame,
 * to the millisecond, so the time spent is felt rather than read:
 * - this session, from the moment the app came to the front,
 * - today in this app, the same number the home screen and the widget show: from the system's
 *   event log where usage access is granted, else as DetoxDroid measured it itself (see
 *   [TodaySummary.read]),
 * - the group's budget used so far, where the group has a budget (see [GroupBudgets]).
 *
 * Once a budget is used up, the box turns white with black text, grows, and counts how far over
 * the user is. Not red: the box is mostly seen on a screen that is gray. A group that locks its
 * apps at that point takes the box away with the app.
 *
 * As a [pill], it is one small line instead: this session and today in the app side by side, the
 * session giving way to how far over once a budget is used up.
 *
 * It is an accessibility overlay of the service, so it needs nothing granted beyond what keeps
 * DetoxDroid running.
 * [Rules] tells it about every change of what is in front; everything runs on the main thread.
 */
object UsageTimerOverlay {
    /** How often the totals are read; in between, the time since the last read is added. */
    private const val READ_INTERVAL_MS = 250L

    /** How far the box stays from the status bar, the navigation bar and the screen's sides. */
    private const val EDGE_MARGIN_DP = 8

    /**
     * Whether the timer is a small pill rather than the full box, the same for every group. Read
     * when the timer comes up, which is never while DetoxDroid's own screens are in front.
     */
    var pill: Boolean by DataStoreProperty(booleanPreferencesKey("usageTimer_pill"), false)

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** The event log sits behind a binder call, so it is read off the main thread. */
    private val backgroundExecutor by lazy { Executors.newSingleThreadExecutor() }

    /** The service the box was added for; a restarted service gets a box of its own. */
    private var host: AccessibilityService? = null
    private var windowManager: WindowManager? = null
    private var views: TimerViews? = null

    /** The app the box counts for, or null while it is hidden. */
    private var currentApp: String? = null

    /** The groups with a timer that cover what is in front. */
    private var groups: List<RuleGroup> = emptyList()

    private var sessionStartElapsed = 0L

    /** The last read of today in the app and of the budget shown, and when it was taken. */
    private var appTodayReadMs = 0L
    private var budgetGroup: RuleGroup? = null
    private var budgetUsedReadMs = 0L
    private var lastReadElapsed = 0L

    /** Whether today in the app comes from the system's event log, see the class docs. */
    private var usesEventLog = false

    /**
     * Today in the app from the event log, the running session included, as of [eventLogReadElapsed];
     * null while it is being read.
     */
    private var eventLogAppTodayMs: Long? = null
    private var eventLogReadElapsed = 0L

    /** When today ends; the event log is read again for the new day from then on. */
    private var dayEndsAtMs = 0L

    /** Counts the event log reads, so that one for an app that has been left is dropped. */
    private var eventLogToken = 0

    private var overBudget = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (currentApp == null) return
            render()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /**
     * What is in front changed, or was judged again: shows, keeps or hides the box. Null means
     * nothing is in front (the screen went off, DetoxDroid paused or stopped).
     */
    fun onForeground(foreground: Rules.Foreground?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { onForeground(foreground) }
            return
        }
        runCatching { update(foreground) }.onFailure {
            Timber.w(it, "Could not update the usage timer")
            hide()
        }
    }

    private fun update(foreground: Rules.Foreground?) {
        val service = DetoxDroidAccessibilityService.instance
        val timerGroups = foreground?.groups()?.filter { it.showsTimer }.orEmpty()
        if (service == null || foreground == null || timerGroups.isEmpty() ||
            PauseButtonFeature.isPausing() || isExcluded(service, foreground.app) ||
            // a lock puts a block screen over the app; the time is up, not running
            Rules.lockDecision(foreground.subject) is Rules.LockDecision.Locked
        ) {
            hide()
            return
        }
        groups = timerGroups
        if (foreground.app == currentApp && service === host) {
            // the same app judged again, or another page in the browser: the session goes on
            readTotals()
            return
        }
        hide()
        currentApp = foreground.app
        groups = timerGroups
        sessionStartElapsed = SystemClock.elapsedRealtime()
        overBudget = false
        if (!addView(service)) {
            currentApp = null
            return
        }
        readEventLog(service, foreground.app)
        readTotals()
        render()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    /** Takes the box away and ends the session. */
    fun hide() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        eventLogToken++
        currentApp = null
        groups = emptyList()
        budgetGroup = null
        views?.let { view -> runCatching { windowManager?.removeView(view.root) } }
        views = null
        windowManager = null
        host = null
    }

    /** The home screen, the status bar and lock screen, and DetoxDroid itself never get a box. */
    private fun isExcluded(context: Context, app: String): Boolean {
        if (app == context.packageName || app == "com.android.systemui") return true
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = runCatching {
            context.packageManager.queryIntentActivities(homeIntent, 0)
                .map { it.activityInfo.packageName }
        }.getOrDefault(emptyList())
        return app in launchers
    }

    /**
     * Reads today in the app and the budget closest to running out (or furthest past it). Both
     * include the running session, see [UsageStatsTracker.foregroundTimeRecorder] and
     * [GroupBudgets.usedMs].
     */
    private fun readTotals() {
        val app = currentApp ?: return
        val now = SystemClock.elapsedRealtime()
        appTodayReadMs = if (usesEventLog) {
            // the app has been in front since the read, which counted up to that moment
            eventLogAppTodayMs?.let { it + (now - eventLogReadElapsed) } ?: -1L
        } else {
            UsageStatsTracker.foregroundTimeRecorder.snapshot()[app]?.foregroundMs
                ?: (now - sessionStartElapsed)
        }
        val budgeted = groups.filter { it.hasBudget }
        val used = budgeted.map { GroupBudgets.usedMs(it) }
        val index = UsageTimerMath.mostUrgentBudget(budgeted.map { it.budgetMs }, used)
        budgetGroup = index?.let { budgeted[it] }
        budgetUsedReadMs = index?.let { used[it] } ?: 0L
        lastReadElapsed = SystemClock.elapsedRealtime()
    }

    /**
     * Reads today in [app] from the system's event log, where usage access is granted. The log
     * counts the session that is running up to the moment of the read, as the home screen does.
     */
    private fun readEventLog(context: Context, app: String) {
        val token = ++eventLogToken
        eventLogAppTodayMs = null
        dayEndsAtMs = LocalDate.now().plusDays(1).startOfDayMillis()
        usesEventLog = UsageAccessUtil.hasUsageAccess(context)
        if (!usesEventLog) return
        backgroundExecutor.execute {
            val readElapsed = SystemClock.elapsedRealtime()
            val todayMs = runCatching {
                UsageStatsProvider.queryEventCounts(
                    LocalDate.now().startOfDayMillis(), System.currentTimeMillis()
                ) { it == app }.foregroundTimeByPackage()[app] ?: 0L
            }.onFailure { Timber.w(it, "Could not read today's time for the usage timer") }
                .getOrNull()
            mainHandler.post {
                if (token != eventLogToken) return@post
                if (todayMs == null) {
                    // the log could not be read: count what DetoxDroid measured instead
                    usesEventLog = false
                } else {
                    eventLogAppTodayMs = todayMs
                    eventLogReadElapsed = readElapsed
                }
                readTotals()
            }
        }
    }

    private fun render() {
        val views = views ?: return
        val context = host ?: return
        val app = currentApp ?: return
        // a new day: today in the app starts over, the session goes on
        if (System.currentTimeMillis() >= dayEndsAtMs) readEventLog(context, app)
        val now = SystemClock.elapsedRealtime()
        if (now - lastReadElapsed >= READ_INTERVAL_MS) readTotals()
        // between two reads the app is still in front, so both totals keep running
        val sinceRead = now - lastReadElapsed

        views.session.text = UsageTimerMath.format(now - sessionStartElapsed)
        // while the event log is still being read there is nothing to show yet
        views.setAppTodayVisible(appTodayReadMs >= 0L)
        views.appToday.text = UsageTimerMath.format(appTodayReadMs + sinceRead)

        val group = budgetGroup
        views.setBudgetVisible(group != null)
        if (group == null) {
            setOverBudget(views, context, null)
            return
        }
        val usedMs = budgetUsedReadMs + sinceRead
        views.budget.text = UsageTimerMath.format(usedMs)
        val budgetLabel = context.getString(
            if (group.budgetPeriod == BudgetPeriod.HOUR) R.string.usageTimer_budget_hour
            else R.string.usageTimer_budget_day,
            GroupTexts.name(context, group),
            GroupTexts.duration(context, group.budgetMs)
        )
        // only when it changes: a new text lays the box out again
        if (views.budgetLabel.text.toString() != budgetLabel) views.budgetLabel.text = budgetLabel
        val overMs = usedMs - group.budgetMs
        setOverBudget(views, context, group.takeIf { overMs >= 0L })
        if (overMs >= 0L) {
            val over = "+" + UsageTimerMath.format(overMs)
            // the pill has no line above to say what it counts
            views.over.text = if (views.pill) context.getString(R.string.usageTimer_over_short, over) else over
        }
    }

    /** Switches between the normal look and the one for a budget that is used up. */
    private fun setOverBudget(views: TimerViews, context: Context, group: RuleGroup?) {
        val over = group != null
        if (over == overBudget && (!over || views.overLabelGroupId == group?.id)) return
        overBudget = over
        views.overLabelGroupId = group?.id
        views.overLabel.text = group?.let {
            context.getString(R.string.usageTimer_over, GroupTexts.name(context, it))
        }.orEmpty()
        views.applyStyle(over)
    }

    /**
     * The views of the box, and its two looks. As a [pill], one line without labels: the session
     * (or how far over, once a budget is used up) beside today in the app.
     */
    private class TimerViews(context: Context, val pill: Boolean) {
        private val density = context.resources.displayMetrics.density
        private fun dp(value: Int) = (value * density).toInt()

        private val labels = mutableListOf<TextView>()
        private val values = mutableListOf<Pair<TextView, Float>>()

        private fun label(context: Context, text: String = "", topPaddingDp: Int = 0) =
            TextView(context).apply {
                this.text = text
                isAllCaps = true
                letterSpacing = 0.1f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(topPaddingDp), 0, 0)
                labels.add(this)
            }

        private fun value(context: Context, sizeSp: Float) = TextView(context).apply {
            // fixed-width digits, so the box does not twitch as they change
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            values.add(this to sizeSp)
        }

        private val sessionLabel = label(context, context.getString(R.string.usageTimer_session))
        val session = value(context, if (pill) 12f else 18f)
        private val appTodayLabel =
            label(context, context.getString(R.string.usageTimer_appToday), topPaddingDp = 4)
        val appToday = value(context, if (pill) 12f else 13f)
        val budgetLabel = label(context, topPaddingDp = 4)
        val budget = value(context, 13f)
        val overLabel = label(context, topPaddingDp = 6)
        val over = value(context, if (pill) 12f else 16f)

        /** The group [overLabel] names, so it is only written when that changes. */
        var overLabelGroupId: String? = null

        // a pill is round at both ends, whatever its height
        private val background =
            GradientDrawable().apply { cornerRadius = dp(if (pill) 100 else 10).toFloat() }

        /** Between the two numbers of the pill. */
        private val separator = TextView(context).apply {
            text = " · "
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        val root = LinearLayout(context).apply {
            orientation = if (pill) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            if (pill) setPadding(dp(10), dp(3), dp(10), dp(3))
            else setPadding(dp(10), dp(6), dp(10), dp(6))
            background = this@TimerViews.background
            // the text changes on every frame; a screen reader would never stop talking
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (pill) {
                listOf(session, this@TimerViews.over, separator, appToday).forEach(::addView)
            } else {
                listOf(sessionLabel, session, appTodayLabel, appToday, budgetLabel, budget, overLabel, over)
                    .forEach(::addView)
            }
        }

        init {
            applyStyle(over = false)
        }

        fun setAppTodayVisible(visible: Boolean) {
            val visibility = if (visible) View.VISIBLE else View.GONE
            if (appToday.visibility == visibility) return
            appTodayLabel.visibility = visibility
            separator.visibility = visibility
            appToday.visibility = visibility
        }

        fun setBudgetVisible(visible: Boolean) {
            val visibility = if (visible && !pill) View.VISIBLE else View.GONE
            if (budget.visibility == visibility) return
            budgetLabel.visibility = visibility
            budget.visibility = visibility
        }

        /**
         * Normal: white on a dark box. Over budget: black on a white box with a black edge, a size
         * up, and the line that counts how far over. The pill keeps its size and swaps the session
         * for that line.
         */
        fun applyStyle(over: Boolean) {
            val scale = if (over && !pill) 1.25f else 1f
            background.setColor(if (over) Color.argb(250, 255, 255, 255) else Color.argb(200, 0, 0, 0))
            background.setStroke(if (over) dp(2) else 0, Color.BLACK)
            labels.forEach {
                it.setTextColor(if (over) Color.argb(190, 0, 0, 0) else Color.argb(170, 255, 255, 255))
                it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f * scale)
            }
            values.forEach { (view, sizeSp) ->
                view.setTextColor(if (over) Color.BLACK else Color.WHITE)
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * scale)
            }
            separator.setTextColor(if (over) Color.argb(190, 0, 0, 0) else Color.argb(170, 255, 255, 255))
            separator.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            val overVisibility = if (over) View.VISIBLE else View.GONE
            overLabel.visibility = if (pill) View.GONE else overVisibility
            this.over.visibility = overVisibility
            if (pill) {
                labels.forEach { it.visibility = View.GONE }
                session.visibility = if (over) View.GONE else View.VISIBLE
            }
        }
    }

    /**
     * Where on the screen the box may be: inside the status bar, the navigation bar and any
     * cutout, and [EDGE_MARGIN_DP] further in. In the coordinates of a window laid out in the
     * whole screen.
     */
    private fun visibleArea(context: Context, manager: WindowManager): Rect {
        val area = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = manager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            Rect(metrics.bounds).apply {
                left += insets.left
                top += insets.top
                right -= insets.right
                bottom -= insets.bottom
            }
        } else {
            // the bars' heights are all there is to go by here
            val size = Point()
            @Suppress("DEPRECATION") manager.defaultDisplay.getRealSize(size)
            Rect(
                0, systemDimen(context, "status_bar_height"),
                size.x, size.y - systemDimen(context, "navigation_bar_height")
            )
        }
        val margin = (EDGE_MARGIN_DP * context.resources.displayMetrics.density).toInt()
        area.inset(margin, margin)
        return area
    }

    /** A size the system defines for its own bars, or 0 where it does not. */
    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun systemDimen(context: Context, name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun addView(service: AccessibilityService): Boolean {
        val manager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val timerViews = TimerViews(service, pill)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            // from the screen's top left, so the position means the same in every language
            gravity = Gravity.TOP or Gravity.LEFT
            // the top middle, once the box knows how wide it is (see below); hidden until then
            val visible = visibleArea(service, manager)
            x = visible.left
            y = visible.top
        }
        timerViews.root.alpha = 0f

        // every session starts at the top middle. Dragged with a finger, it goes where it is let
        // go, for this session only, and stops at the edges of what can be seen, see visibleArea
        var dragged = false
        var startX = 0
        var startY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var area = Rect()
        timerViews.root.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    area = visibleArea(service, manager)
                }

                MotionEvent.ACTION_MOVE -> {
                    dragged = true
                    params.x = UsageTimerMath.keepInside(
                        startX + (event.rawX - touchStartX).toInt(), view.width, area.left, area.right
                    )
                    params.y = UsageTimerMath.keepInside(
                        startY + (event.rawY - touchStartY).toInt(), view.height, area.top, area.bottom
                    )
                    runCatching { manager.updateViewLayout(view, params) }
                }
            }
            true
        }

        // once its size is known, and whenever it changes (the box grows once a budget is used
        // up): at the top middle until the user drags it, and inside what can be seen after that
        timerViews.root.addOnLayoutChangeListener { view, left, top, right, bottom,
                                                    oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left == oldRight - oldLeft && bottom - top == oldBottom - oldTop) {
                return@addOnLayoutChangeListener
            }
            // not from inside the layout pass
            view.post {
                if (views?.root !== view) return@post
                val visible = visibleArea(service, manager)
                view.alpha = 1f
                val x = if (dragged) {
                    UsageTimerMath.keepInside(params.x, view.width, visible.left, visible.right)
                } else {
                    UsageTimerMath.centered(view.width, visible.left, visible.right)
                }
                val y = if (dragged) {
                    UsageTimerMath.keepInside(params.y, view.height, visible.top, visible.bottom)
                } else {
                    visible.top
                }
                if (x == params.x && y == params.y) return@post
                params.x = x
                params.y = y
                runCatching { manager.updateViewLayout(view, params) }
            }
        }

        return runCatching { manager.addView(timerViews.root, params) }
            .onFailure { Timber.w(it, "Could not show the usage timer") }
            .onSuccess {
                host = service
                windowManager = manager
                views = timerViews
            }.isSuccess
    }
}

/** The arithmetic behind [UsageTimerOverlay], apart from Android so it can be tested. */
internal object UsageTimerMath {
    /** `MM:SS.mmm`, or `H:MM:SS.mmm` from an hour on. Negative values read as zero. */
    fun format(ms: Long): String {
        val value = ms.coerceAtLeast(0L)
        val hours = value / 3_600_000
        val minutes = (value / 60_000) % 60
        val seconds = (value / 1000) % 60
        val millis = value % 1000
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d.%03d", hours, minutes, seconds, millis)
        } else {
            String.format(Locale.ROOT, "%02d:%02d.%03d", minutes, seconds, millis)
        }
    }

    /**
     * Which of several budgets the box shows: the one with the least left, which once budgets
     * are used up is the one furthest past. Null without any.
     */
    /**
     * Where something [size] long starts so that it is between [start] and [end], as close to
     * [position] as it can be. Something longer than the space starts at [start].
     */
    fun keepInside(position: Int, size: Int, start: Int, end: Int): Int =
        if (size >= end - start) start else position.coerceIn(start, end - size)

    /** Where something [size] long starts to sit in the middle between [start] and [end]. */
    fun centered(size: Int, start: Int, end: Int): Int =
        keepInside(start + (end - start - size) / 2, size, start, end)

    fun mostUrgentBudget(budgetsMs: List<Long>, usedMs: List<Long>): Int? =
        budgetsMs.indices.minByOrNull { budgetsMs[it] - usedMs[it] }
}
