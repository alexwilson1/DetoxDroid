package com.flx_apps.digitaldetox.widgets.trends

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.flx_apps.digitaldetox.MainActivity
import com.flx_apps.digitaldetox.R
import com.flx_apps.digitaldetox.ui.theme.AppearanceSettings.ThemeMode
import com.flx_apps.digitaldetox.util.appLabel
import com.flx_apps.digitaldetox.util.formatDurationMsCompact
import com.flx_apps.digitaldetox.util.toHrMinString
import com.flx_apps.digitaldetox.widgets.WidgetStyle
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/** The layouts of the trends widget, each with the size it needs in dp. */
enum class TrendsWidgetTier(val minWidthDp: Float, val minHeightDp: Float) {
    /** The total of the last 24 hours with the trend below it. */
    Numbers(40f, 40f),

    /** Today with the two weeks before it in one chart, for a single row of the home screen. */
    Row(180f, 40f),

    /** [Row] with the apps it is about, and a label under each part of the chart. */
    LabeledRow(180f, 78f),

    /** The last 24 hours with their chart. */
    Day(180f, 140f),

    /** The last 24 hours and the last two weeks. */
    Both(180f, 200f);

    companion object {
        /** The largest tier that fits [widthDp]×[heightDp], or the smallest if none does. */
        fun pick(widthDp: Float, heightDp: Float): TrendsWidgetTier =
            entries.lastOrNull { it.minWidthDp <= widthDp && it.minHeightDp <= heightDp } ?: Numbers
    }
}

/** Builds the trends widget's layouts from one [TrendsSummary]. */
internal class TrendsWidgetViews(
    private val context: Context, private val summary: TrendsSummary
) {
    private val style = WidgetStyle(ThemeMode.SYSTEM, backgroundOpacity = 100)
    private val hasApps = summary.apps.any { it != null }
    private val hours = summary.hourMs?.let { bars(it, AppPart::hourMs, emphasizeLast = false) }
    /** "in Instagram, YouTube +2", "in all apps" */
    private val inApps: String = run {
        val named = summary.restrictedApps
        val names = named.take(MAX_NAMES).joinToString(", ") { context.appLabel(it) }
        when {
            !summary.restrictedOnly -> context.getString(R.string.widget_trends_in_all)
            named.isEmpty() -> context.getString(R.string.widget_trends_in_restricted)
            named.size <= MAX_NAMES -> context.getString(R.string.widget_trends_in, names)
            else -> context.getString(R.string.widget_trends_in_more, names, named.size - MAX_NAMES)
        }
    }
    /** The days from before anything was known are left out, rather than shown as empty. */
    private val firstDay = summary.dayMs.size - summary.shownDays
    private val shownDayMs = summary.dayMs.drop(firstDay)
    private val days = bars(
        shownDayMs, AppPart::dayMs, emphasizeLast = true, offset = firstDay,
        goalMs = summary.dailyGoalMs, axisMs = summary.dayAxisMs,
        overIndex = if (summary.todayOverGoal) shownDayMs.lastIndex else null
    )
    private val combined = combinedBars(split = true)

    /** Without a legend colors say nothing. */
    private val combinedPlain = combinedBars(split = false)

    /** Every tier at once, for the host to choose from by the size it gives the widget. */
    @RequiresApi(Build.VERSION_CODES.S)
    fun responsive() = RemoteViews(
        TrendsWidgetTier.entries.associate { SizeF(it.minWidthDp, it.minHeightDp) to build(it) }
    )

    fun build(tier: TrendsWidgetTier): RemoteViews {
        val content = when (tier) {
            TrendsWidgetTier.Row -> row(labeled = false)
            TrendsWidgetTier.LabeledRow -> row(labeled = true)
            else -> stacked(tier)
        }
        return style.frame(context, content).apply {
            setOnClickPendingIntent(
                android.R.id.background, MainActivity.openUsageStatsIntent(context)
            )
        }
    }

    /** Today's total beside the chart of [combinedBars]. */
    private fun row(labeled: Boolean) = RemoteViews(context.packageName, R.layout.widget_trends_row).apply {
        setTextViewText(
            R.id.widget_trends_total,
            summary.dayMs.last()?.milliseconds?.toHrMinString(context) ?: "–"
        )
        setTextViewText(
            R.id.widget_trends_caption,
            context.getString(
                when {
                    // the legend names the apps
                    labeled && summary.restrictedOnly -> R.string.home_screenTime_today
                    summary.restrictedOnly -> R.string.widget_trends_row_restricted
                    labeled -> R.string.widget_trends_row_all
                    else -> R.string.home_screenTime_today
                }
            )
        )
        setLegend(labeled, withTimes = false)
        show(R.id.widget_trends_labels, labeled)
        val before = summary.shownDays - 1
        setTextViewText(
            R.id.widget_trends_row_days,
            if (before == 2 * TrendsSummary.WEEK) context.getString(R.string.widget_trends_row_days)
            else context.resources.getQuantityString(R.plurals.widget_trends_row_days_count, before, before)
        )
        setAxis(R.id.widget_trends_axis_days, summary.dayMs, max = summary.dayAxisMs)
        setAxis(R.id.widget_trends_axis_hours, summary.todayHourMs, atEnd = true)
        setChart(R.id.widget_trends_combined, if (labeled) combined else combinedPlain)
        setContentDescription(
            R.id.widget_trends_combined,
            context.getString(
                if (summary.restrictedOnly) R.string.widget_trends_combined_description_restricted
                else R.string.widget_trends_combined_description
            )
        )
    }

    private fun stacked(tier: TrendsWidgetTier): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_trends).apply {
            // without usage access the hours are unknown, and the day so far stands in
            val total = summary.last24hMs ?: summary.dayMs.last()
            setTextViewText(
                R.id.widget_trends_total, total?.milliseconds?.toHrMinString(context) ?: "–"
            )
            setTextViewText(
                R.id.widget_trends_caption,
                context.getString(
                    if (summary.hourMs != null) R.string.widget_trends_caption_last24h
                    else R.string.widget_trends_caption_today,
                    inApps
                )
            )
            setLegend(tier != TrendsWidgetTier.Numbers, withTimes = true)
            val showHours = tier != TrendsWidgetTier.Numbers && hours != null
            show(R.id.widget_trends_hours_group, showHours)
            if (showHours) {
                setAxis(R.id.widget_trends_axis_hours, summary.hourMs)
                setChart(R.id.widget_trends_hours, hours!!)
                setContentDescription(
                    R.id.widget_trends_hours,
                    context.getString(
                        if (summary.restrictedOnly) R.string.widget_trends_hours_description_restricted
                        else R.string.widget_trends_hours_description
                    )
                )
            }
            show(R.id.widget_trends_bypasses, tier != TrendsWidgetTier.Numbers && summary.bypasses > 0)
            setTextViewText(
                R.id.widget_trends_bypasses,
                context.resources.getQuantityString(
                    R.plurals.widget_trends_bypasses, summary.bypasses, summary.bypasses
                )
            )
            val showDays = tier == TrendsWidgetTier.Both ||
                    (tier == TrendsWidgetTier.Day && hours == null)
            show(R.id.widget_trends_days_group, showDays)
            if (showDays) {
                setAxis(R.id.widget_trends_axis_days, summary.dayMs, max = summary.dayAxisMs)
                val before = summary.shownDays - 1
                setTextViewText(
                    R.id.widget_trends_days_start,
                    if (before == 2 * TrendsSummary.WEEK) {
                        context.getString(R.string.widget_trends_days_start)
                    } else {
                        context.resources.getQuantityString(
                            R.plurals.widget_trends_days_start_count, before, before
                        )
                    }
                )
                setChart(R.id.widget_trends_days, days)
                setContentDescription(
                    R.id.widget_trends_days,
                    context.getString(
                        if (summary.restrictedOnly) R.string.widget_trends_days_description_restricted
                        else R.string.widget_trends_days_description
                    )
                )
            }
            val trend = trendText()
            show(R.id.widget_trends_trend, trend != null)
            if (trend != null) setTextViewText(R.id.widget_trends_trend, trend)
        }

    /** "2 h 5 min a day this week, 12% less than the week before", as far as it is known. */
    private fun trendText(): String? {
        val average = summary.weekAverageMs ?: return null
        val perDay = average.milliseconds.toHrMinString(context)
        val change = summary.weekChangePercent
        return when {
            change == null -> context.getString(R.string.widget_trends_average, perDay)
            change == 0 -> context.getString(R.string.widget_trends_average_same, perDay)
            change < 0 -> context.getString(R.string.widget_trends_average_less, perDay, abs(change))
            else -> context.getString(R.string.widget_trends_average_more, perDay, change)
        }
    }

    private fun RemoteViews.show(viewId: Int, visible: Boolean) =
        setViewVisibility(viewId, if (visible) View.VISIBLE else View.GONE)

    /** A chart in layers: the ground and the grid, and the bars by color. */
    private inner class Chart(val width: Int, val split: Boolean) {
        val base = Layer(R.id.widget_trends_layer_base)

        /** Today past the daily goal, in red. */
        val over = Layer(R.id.widget_trends_layer_over)
        private val plain = Layer(R.id.widget_trends_layer_plain)
        private val apps = listOf(
            R.id.widget_trends_layer_1, R.id.widget_trends_layer_2, R.id.widget_trends_layer_3
        ).map { Layer(it) }
        private val other = Layer(R.id.widget_trends_layer_other)
        private val goal = Layer(R.id.widget_trends_layer_goal)
        val layers = listOf(base, over, plain) + apps + other + goal

        init {
            // a line for each number of the axis beside it, see setAxis
            listOf(0f, HEIGHT_PX / 2f, HEIGHT_PX - GRID_PX).forEach { y ->
                base.rect(0f, y, width.toFloat(), y + GRID_PX, alpha = 60)
            }
        }

        /**
         * A bar for [value] on an axis up to [max], with the share of each app stacked from the
         * bottom in the order of the colors, and that of all others on top. Nothing is a sliver.
         */
        fun bar(
            left: Float, right: Float, value: Long, max: Float, shares: List<Long>, plainAlpha: Int
        ) {
            val height = (HEIGHT_PX * value / max).coerceAtLeast(SLIVER_PX)
            if (!split || value == 0L) {
                (if (split) other else plain).rect(
                    left, HEIGHT_PX - height, right, HEIGHT_PX.toFloat(),
                    if (split) OTHER_ALPHA else plainAlpha, RADIUS_PX
                )
                return
            }
            val parts = apps.zip(shares) { layer, ms -> layer to ms } +
                    (other to (value - shares.sum()).coerceAtLeast(0L))
            var bottom = HEIGHT_PX.toFloat()
            val visible = parts.filter { (_, ms) -> ms * height / value >= 1f }
            visible.forEachIndexed { index, (layer, ms) ->
                val top = bottom - ms * height / value
                // what is stacked stays apart by a gap
                val gap = if (index < visible.lastIndex && bottom - top > 2 * GAP_PX) GAP_PX else 0f
                layer.rect(
                    left, top + gap, right, bottom, if (layer === other) OTHER_ALPHA else 255,
                    if (index == visible.lastIndex) RADIUS_PX else 0f
                )
                bottom = top
            }
        }

        /** The daily goal: a dashed line from [left] to [right], [value] high on an axis up to [max]. */
        fun goalLine(left: Float, right: Float, value: Long, max: Float) {
            val y = (HEIGHT_PX - HEIGHT_PX * value / max).coerceIn(0f, HEIGHT_PX - GOAL_PX)
            var x = left
            while (x < right) {
                goal.rect(x, y, minOf(x + DASH_PX, right), y + GOAL_PX, alpha = 230)
                x += DASH_PX + DASH_GAP_PX
            }
        }

        inner class Layer(val viewId: Int) {
            /** Only the alpha, as the layout's tint says the color. */
            private val lazyBitmap = lazy {
                Bitmap.createBitmap(width, HEIGHT_PX, Bitmap.Config.ALPHA_8)
            }
            private val canvas by lazy { Canvas(lazyBitmap.value) }
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val bitmap: Bitmap? get() = if (lazyBitmap.isInitialized()) lazyBitmap.value else null

            fun rect(
                left: Float, top: Float, right: Float, bottom: Float, alpha: Int, radius: Float = 0f
            ) {
                paint.alpha = alpha
                // rounded at the top only
                val round = radius.coerceAtMost((bottom - top) / 2)
                canvas.save()
                canvas.clipRect(left, top, right, bottom)
                canvas.drawRoundRect(left, top, right, bottom + round, round, round, paint)
                canvas.restore()
            }
        }
    }

    /** A bar per value, except for the unknown ones. */
    private fun bars(
        values: List<Long?>, partsOf: (AppPart) -> List<Long>?, emphasizeLast: Boolean,
        offset: Int = 0, goalMs: Long? = null, axisMs: Long = TrendsSummary.axisMax(values),
        overIndex: Int? = null,
    ): Chart {
        val chart = Chart(WIDTH_PX, hasApps)
        val max = axisMs.toFloat()
        val slot = WIDTH_PX / values.size.toFloat()
        values.forEachIndexed { index, value ->
            if (value == null) return@forEachIndexed
            if (index == overIndex) {
                // past the goal: one red bar, the share of each app gives way to that
                val height = (HEIGHT_PX * value / max).coerceAtLeast(SLIVER_PX)
                chart.over.rect(
                    index * slot + slot * 0.12f, HEIGHT_PX - height, (index + 1) * slot - slot * 0.12f,
                    HEIGHT_PX.toFloat(), 255, RADIUS_PX
                )
                return@forEachIndexed
            }
            chart.bar(
                index * slot + slot * 0.12f, (index + 1) * slot - slot * 0.12f, value, max,
                sharesAt(offset + index, partsOf),
                plainAlpha = if (emphasizeLast && index != values.lastIndex) 130 else 255
            )
        }
        goalMs?.let { chart.goalLine(0f, WIDTH_PX.toFloat(), it, max) }
        return chart
    }

    private fun sharesAt(index: Int, partsOf: (AppPart) -> List<Long>?): List<Long> =
        summary.apps.map { app -> app?.let(partsOf)?.getOrNull(index) ?: 0L }

    /**
     * The days of [bars] with today at the end, as wide as several of them: its bar, on the days'
     * scale, stands behind a small bar for each of today's hours.
     */
    private fun combinedBars(split: Boolean): Chart {
        val chart = Chart(ROW_WIDTH_PX, split && hasApps)
        val max = summary.dayAxisMs.toFloat()
        val todayLeft = ROW_WIDTH_PX * (1 - TODAY_SHARE)
        val before = shownDayMs.dropLast(1)
        val slot = todayLeft / before.size
        before.forEachIndexed { index, value ->
            if (value == null) return@forEachIndexed
            chart.bar(
                index * slot + slot * 0.14f, (index + 1) * slot - slot * 0.14f, value, max,
                sharesAt(firstDay + index, AppPart::dayMs), plainAlpha = 130
            )
        }

        val left = todayLeft + slot * 0.14f
        val right = ROW_WIDTH_PX.toFloat()
        summary.dayMs.last()?.let {
            val height = (HEIGHT_PX * it / max).coerceAtLeast(SLIVER_PX)
            // red behind today's hours once the day is past the goal
            if (summary.todayOverGoal) {
                chart.over.rect(left, HEIGHT_PX - height, right, HEIGHT_PX.toFloat(), 110, RADIUS_PX)
            } else {
                chart.base.rect(left, HEIGHT_PX - height, right, HEIGHT_PX.toFloat(), 56, RADIUS_PX)
            }
        }
        // over the days and today's bar behind the hours, which share the days' scale
        summary.dailyGoalMs?.let { chart.goalLine(0f, right, it, max) }
        val hours = summary.todayHourMs ?: return chart
        val maxHour = TrendsSummary.axisMax(hours).toFloat()
        val inset = (right - left) * 0.03f
        val hourSlot = (right - left - 2 * inset) / hours.size
        hours.forEachIndexed { hour, value ->
            if (value == null || value == 0L) return@forEachIndexed
            val from = left + inset + hour * hourSlot
            chart.bar(
                from + hourSlot * 0.06f, from + hourSlot * 0.94f, value, maxHour,
                sharesAt(hour, AppPart::todayHourMs), plainAlpha = 255
            )
        }
        return chart
    }

    private fun RemoteViews.setChart(viewId: Int, chart: Chart) {
        removeAllViews(viewId)
        addView(viewId, RemoteViews(context.packageName, R.layout.widget_trends_layers).apply {
            chart.layers.forEach { layer ->
                val bitmap = layer.bitmap
                show(layer.viewId, bitmap != null)
                if (bitmap != null) setImageViewBitmap(layer.viewId, bitmap)
            }
        })
    }

    /** Says which color is which app, and [withTimes] how long it was used in the last 24 hours. */
    private fun RemoteViews.setLegend(visible: Boolean, withTimes: Boolean) {
        show(R.id.widget_trends_legend, visible && hasApps)
        removeAllViews(R.id.widget_trends_legend)
        if (!visible || !hasApps) return
        val total = summary.last24hMs ?: summary.dayMs.last() ?: 0L
        val times = summary.apps.map { app -> app?.let { it.hourMs?.sum() ?: it.dayMs.last() } }
        fun text(name: String, ms: Long) =
            if (withTimes) "$name ${formatDurationMsCompact(context, ms)}" else name

        val apps = List(TrendsApps.COLORS) { slot ->
            summary.apps.getOrNull(slot)?.let { text(context.appLabel(it.packageName), times[slot] ?: 0L) }
        }
        val named = summary.apps.filterNotNull()
        val hasOther = summary.dayMs.withIndex().sumOf { (day, ms) ->
            (ms ?: 0L) - named.sumOf { it.dayMs.getOrNull(day) ?: 0L }
        } > 0L
        val other = if (hasOther) {
            text(
                context.getString(R.string.appCategories_other),
                (total - times.sumOf { it ?: 0L }).coerceAtLeast(0L)
            )
        } else null
        addView(
            R.id.widget_trends_legend,
            RemoteViews(context.packageName, R.layout.widget_trends_legend).apply {
                listOf(
                    Triple(R.id.widget_trends_legend_1, R.id.widget_trends_legend_1_text, apps[0]),
                    Triple(R.id.widget_trends_legend_2, R.id.widget_trends_legend_2_text, apps[1]),
                    Triple(R.id.widget_trends_legend_3, R.id.widget_trends_legend_3_text, apps[2]),
                    Triple(
                        R.id.widget_trends_legend_other, R.id.widget_trends_legend_other_text, other
                    ),
                ).forEach { (itemId, textId, text) ->
                    show(itemId, text != null)
                    if (text != null) setTextViewText(textId, text)
                }
                show(R.id.widget_trends_legend_top, apps[0] != null || apps[1] != null)
                show(R.id.widget_trends_legend_bottom, apps[2] != null || other != null)
            }
        )
    }

    /** Puts the numbers for [values] beside their chart, or none without any. */
    private fun RemoteViews.setAxis(
        viewId: Int, values: List<Long?>?, atEnd: Boolean = false, max: Long? = null
    ) {
        show(viewId, values != null)
        removeAllViews(viewId)
        if (values == null) return
        val max = max ?: TrendsSummary.axisMax(values)
        addView(viewId, RemoteViews(context.packageName, R.layout.widget_trends_axis).apply {
            listOf(
                R.id.widget_trends_axis_top to axisText(max),
                R.id.widget_trends_axis_middle to axisText(max / 2),
                R.id.widget_trends_axis_bottom to "0"
            ).forEach { (id, text) ->
                setTextViewText(id, text)
                setInt(id, "setGravity", (if (atEnd) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL)
            }
        })
    }

    /** "2h", "30m" */
    private fun axisText(ms: Long): String {
        val minutes = (ms / 60_000L).toInt()
        return if (minutes >= 60 && minutes % 60 == 0) {
            context.getString(R.string.widget_trends_axis_hours, minutes / 60)
        } else {
            context.getString(R.string.widget_trends_axis_minutes, minutes)
        }
    }

    private companion object {
        const val MAX_NAMES = 2
        const val ROW_WIDTH_PX = 800

        /** How much of the row's chart today takes. */
        const val TODAY_SHARE = 0.4f

        const val WIDTH_PX = 600
        const val HEIGHT_PX = 150
        const val SLIVER_PX = 4f
        const val GRID_PX = 2f
        const val GAP_PX = 2f
        const val RADIUS_PX = 4f
        const val OTHER_ALPHA = 130

        /** The goal line's thickness, dashes and the gaps between them. */
        const val GOAL_PX = 3f
        const val DASH_PX = 12f
        const val DASH_GAP_PX = 8f
    }
}
