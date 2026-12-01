package com.flx_apps.digitaldetox.widgets.trends

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.flx_apps.digitaldetox.system_integration.ScreenTimeSurfaces
import com.flx_apps.digitaldetox.widgets.launchAsync
import com.flx_apps.digitaldetox.widgets.sizeDpOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The screen time of the last 24 hours by the hour, and of the last two weeks by the day.
 * [ScreenTimeSurfaces] keeps it current while DetoxDroid runs, the host's own periodic update the
 * rest of the time.
 */
class TrendsWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray
    ) = launchAsync { refresh(context.applicationContext, force = true) }

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle
    ) {
        // from Android 12 the host picks the layout for the new size by itself
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        launchAsync { refresh(context.applicationContext, force = true) }
    }

    companion object {
        /** Reading two weeks and a day of events for bars an hour wide is not worth more often. */
        private const val MIN_INTERVAL_MS = 5 * 60_000L

        private val lock = Mutex()
        private var lastRefreshElapsedMs = -MIN_INTERVAL_MS

        /** Draws the placed widgets anew, if there are any and it is time, or right away if [force]. */
        suspend fun refresh(context: Context, force: Boolean = false): Unit = lock.withLock {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, TrendsWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return@withLock
            val now = SystemClock.elapsedRealtime()
            if (!force && now - lastRefreshElapsedMs < MIN_INTERVAL_MS) return@withLock
            lastRefreshElapsedMs = now
            runCatching {
                val summary = withContext(Dispatchers.IO) { TrendsSummary.read(context) }
                val views = TrendsWidgetViews(context, summary)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    manager.updateAppWidget(ids, views.responsive())
                } else {
                    ids.forEach { id ->
                        val tier = manager.sizeDpOf(id)
                            ?.let { TrendsWidgetTier.pick(it.width, it.height) }
                            ?: TrendsWidgetTier.Both
                        manager.updateAppWidget(id, views.build(tier))
                    }
                }
            }.onFailure { Timber.w(it, "Could not update the trends widget") }
        }
    }
}
