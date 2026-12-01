package com.flx_apps.digitaldetox.widgets.trends

import androidx.datastore.preferences.core.stringPreferencesKey
import com.flx_apps.digitaldetox.data.DataStoreProperty
import com.flx_apps.digitaldetox.widgets.WidgetSettingsStore

/**
 * Which app has which of the trends widget's colors. There are as many as can be told apart in any
 * order, also by the colorblind; every other app counts as "other". A color stays with its app for
 * as long as the app is among the most used, so that it can be learned.
 */
object TrendsApps {
    const val COLORS = 3

    private var stored: String by DataStoreProperty(
        stringPreferencesKey("${WidgetSettingsStore.KEY_PREFIX}trends_apps"), ""
    )

    /** The apps by color for [ranked], the most used first; null for a color nobody has. */
    @Synchronized
    fun assign(ranked: List<String>): List<String?> {
        val slots = TrendsAppColors.assign(ranked, stored.split(',').map { it.ifEmpty { null } })
        val text = slots.joinToString(",") { it.orEmpty() }
        if (text != stored) stored = text
        return slots
    }
}

/** The rule behind [TrendsApps], apart from where the colors are kept. */
internal object TrendsAppColors {
    private const val COLORS = TrendsApps.COLORS

    /** The color that suits an app best, where it is free: violet, orange, green. */
    private val PREFERRED = mapOf("com.instagram.android" to 0, "com.reddit.frontpage" to 1)

    fun assign(ranked: List<String>, before: List<String?>): List<String?> {
        val apps = ranked.take(COLORS)
        val slots = MutableList(COLORS) { before.getOrNull(it)?.takeIf(apps::contains) }
        val fresh = apps.filterNot(slots::contains)
        val (choosy, others) = fresh.partition { PREFERRED[it]?.let { slot -> slots[slot] == null } == true }
        choosy.forEach { app ->
            val wish = PREFERRED.getValue(app)
            slots[if (slots[wish] == null) wish else slots.indexOf(null)] = app
        }
        others.forEach { slots[slots.indexOf(null)] = it }
        return slots
    }
}

/** The part of one app in the charts of a [TrendsSummary], hour by hour and day by day. */
data class AppPart(
    val packageName: String,
    val dayMs: List<Long>,
    val hourMs: List<Long>? = null,
    val todayHourMs: List<Long>? = null,
)
