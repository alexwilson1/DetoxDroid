package com.flx_apps.digitaldetox.widgets.trends

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.util.SizeF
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
    private val hours = summary.hourMs?.let { bars(it, emphasizeLast = false) }
    /** "Instagram 48m · YouTube 20m" */
    private val topApps = summary.topApps.joinToString(" · ") { (packageName, timeMs) ->
        "${context.appLabel(packageName)} ${formatDurationMsCompact(context, timeMs)}"
    }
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
    private val days = bars(summary.dayMs, emphasizeLast = true)
    private val combined = combinedBars()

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
                // without the line that names the apps, this one has to say it
                if (summary.restrictedOnly && !labeled) R.string.widget_trends_row_restricted
                else R.string.home_screenTime_today
            )
        )
        show(R.id.widget_trends_apps, labeled)
        setTextViewText(R.id.widget_trends_apps, inApps)
        show(R.id.widget_trends_labels, labeled)
        setImageViewBitmap(R.id.widget_trends_combined, combined)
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
            show(R.id.widget_trends_apps, tier != TrendsWidgetTier.Numbers && topApps.isNotEmpty())
            setTextViewText(R.id.widget_trends_apps, topApps)
            val showHours = tier != TrendsWidgetTier.Numbers && hours != null
            show(R.id.widget_trends_hours_group, showHours)
            if (showHours) {
                setImageViewBitmap(R.id.widget_trends_hours, hours)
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
                setImageViewBitmap(R.id.widget_trends_days, days)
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

    /**
     * A bar per value, in white: the layout tints it with the color of the widget's theme, which
     * only the host knows. Every bar has a sliver at the bottom, except the unknown ones.
     */
    private fun bars(values: List<Long?>, emphasizeLast: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH_PX, HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val max = values.filterNotNull().maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val slot = WIDTH_PX / values.size.toFloat()
        values.forEachIndexed { index, value ->
            if (value == null) return@forEachIndexed
            paint.alpha = if (emphasizeLast && index != values.lastIndex) 130 else 255
            val height = (HEIGHT_PX * value / max.toFloat()).coerceAtLeast(SLIVER_PX)
            canvas.drawRoundRect(
                index * slot + slot * 0.12f, HEIGHT_PX - height,
                (index + 1) * slot - slot * 0.12f, HEIGHT_PX.toFloat(), 4f, 4f, paint
            )
        }
        return bitmap
    }

    /**
     * The days of [bars] with today at the end, as wide as several of them: its bar stands behind a
     * small bar for each of today's hours, on a faint ground that shows how much of the day is left.
     */
    private fun combinedBars(): Bitmap {
        val bitmap = Bitmap.createBitmap(ROW_WIDTH_PX, HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        fun bar(left: Float, right: Float, height: Float, alpha: Int, radius: Float = 4f) {
            paint.alpha = alpha
            canvas.drawRoundRect(
                left, HEIGHT_PX - height.coerceAtLeast(SLIVER_PX), right, HEIGHT_PX.toFloat(),
                radius, radius, paint
            )
        }

        val max = summary.dayMs.filterNotNull().maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val todayLeft = ROW_WIDTH_PX * (1 - TODAY_SHARE)
        val before = summary.dayMs.dropLast(1)
        val slot = todayLeft / before.size
        before.forEachIndexed { index, value ->
            if (value == null) return@forEachIndexed
            bar(
                index * slot + slot * 0.14f, (index + 1) * slot - slot * 0.14f,
                HEIGHT_PX * value / max.toFloat(), alpha = 130
            )
        }

        val left = todayLeft + slot * 0.14f
        val right = ROW_WIDTH_PX.toFloat()
        bar(left, right, HEIGHT_PX.toFloat(), alpha = 26, radius = 8f)
        summary.dayMs.last()?.let { bar(left, right, HEIGHT_PX * it / max.toFloat(), alpha = 90) }
        val hours = summary.todayHourMs ?: return bitmap
        // a few minutes in the only hour used so far are not to look like a whole hour
        val maxHour = maxOf(hours.filterNotNull().maxOrNull() ?: 0L, MIN_HOUR_SCALE_MS).toFloat()
        val inset = (right - left) * 0.03f
        val hourSlot = (right - left - 2 * inset) / hours.size
        hours.forEachIndexed { hour, value ->
            if (value == null || value == 0L) return@forEachIndexed
            val from = left + inset + hour * hourSlot
            bar(
                from + hourSlot * 0.06f, from + hourSlot * 0.94f,
                HOURS_HEIGHT * HEIGHT_PX * value / maxHour, alpha = 255, radius = 2f
            )
        }
        return bitmap
    }

    private companion object {
        const val MAX_NAMES = 2
        const val ROW_WIDTH_PX = 800

        /** How much of the row's chart today takes. */
        const val TODAY_SHARE = 0.4f

        /** The most of the chart's height an hour's bar takes. */
        const val HOURS_HEIGHT = 0.9f

        /** The least the highest bar of an hour stands for. */
        const val MIN_HOUR_SCALE_MS = 20 * 60_000L
        const val WIDTH_PX = 600
        const val HEIGHT_PX = 150
        const val SLIVER_PX = 4f
    }
}
