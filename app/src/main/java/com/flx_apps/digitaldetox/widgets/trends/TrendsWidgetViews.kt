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
import com.flx_apps.digitaldetox.util.toHrMinString
import com.flx_apps.digitaldetox.widgets.WidgetStyle
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/** The layouts of the trends widget, each with the size it needs in dp. */
enum class TrendsWidgetTier(val minWidthDp: Float, val minHeightDp: Float) {
    /** The total of the last 24 hours with the trend below it. */
    Numbers(40f, 40f),

    /** The last 24 hours with their chart. */
    Day(180f, 100f),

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
    private val days = bars(summary.dayMs, emphasizeLast = true)

    /** Every tier at once, for the host to choose from by the size it gives the widget. */
    @RequiresApi(Build.VERSION_CODES.S)
    fun responsive() = RemoteViews(
        TrendsWidgetTier.entries.associate { SizeF(it.minWidthDp, it.minHeightDp) to build(it) }
    )

    fun build(tier: TrendsWidgetTier): RemoteViews {
        val content = RemoteViews(context.packageName, R.layout.widget_trends).apply {
            // without usage access the hours are unknown, and the day so far stands in
            val total = summary.last24hMs ?: summary.dayMs.last()
            setTextViewText(
                R.id.widget_trends_total, total?.milliseconds?.toHrMinString(context) ?: "–"
            )
            setTextViewText(
                R.id.widget_trends_caption,
                context.getString(
                    if (summary.hourMs != null) R.string.widget_trends_last24h
                    else R.string.home_screenTime_today
                )
            )
            val showHours = tier != TrendsWidgetTier.Numbers && hours != null
            show(R.id.widget_trends_hours_group, showHours)
            if (showHours) {
                setImageViewBitmap(R.id.widget_trends_hours, hours)
                setContentDescription(
                    R.id.widget_trends_hours,
                    context.getString(R.string.widget_trends_hours_description)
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
                    context.getString(R.string.widget_trends_days_description)
                )
            }
            val trend = trendText()
            show(R.id.widget_trends_trend, trend != null)
            if (trend != null) setTextViewText(R.id.widget_trends_trend, trend)
        }
        return style.frame(context, content).apply {
            setOnClickPendingIntent(
                android.R.id.background, MainActivity.openUsageStatsIntent(context)
            )
        }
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

    private companion object {
        const val WIDTH_PX = 600
        const val HEIGHT_PX = 150
        const val SLIVER_PX = 4f
    }
}
