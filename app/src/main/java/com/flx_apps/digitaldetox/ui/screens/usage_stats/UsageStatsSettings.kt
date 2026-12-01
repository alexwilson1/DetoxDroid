package com.flx_apps.digitaldetox.ui.screens.usage_stats

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.flx_apps.digitaldetox.data.DataStoreProperty
import com.flx_apps.digitaldetox.data.DataStorePropertyTransformer
import com.flx_apps.digitaldetox.rules.RestrictedApps
import com.flx_apps.digitaldetox.util.appCategory

/** User preferences of the usage stats screen (not tied to any detox feature). */
object UsageStatsSettings {
    /**
     * The user's self-declared value of one hour of their time, in whole units of the device's
     * local currency. 0 = not set — the life-cost reframing is strictly opt-in and stays
     * invisible until the user chooses a rate.
     */
    var hourlyRate: Int by DataStoreProperty(
        intPreferencesKey("UsageStatsScreen_hourlyRate"), 0
    )

    /**
     * Packages that are left out of every number on the usage screen. Screen time is a poor proxy
     * for attention: a sleep tracker that runs all night and a feed the user scrolled all night
     * look the same to the OS, and one of them is not what the screen is about.
     */
    var excludedApps: Set<String> by DataStoreProperty(
        stringSetPreferencesKey("UsageStatsScreen_excludedApps"), emptySet()
    )

    /**
     * Whole [ApplicationInfo.category] values left out, for the case where naming the apps one by
     * one is the wrong unit of work (every audio app, say).
     */
    var excludedCategories: Set<Int> by DataStoreProperty(
        stringSetPreferencesKey("UsageStatsScreen_excludedCategories"),
        emptySet(),
        DataStorePropertyTransformer.SetStorePropertyTransformer(
            { it.toString() }, { it.toIntOrNull() })
    )

    /**
     * Whether the numbers are about the apps the groups restrict rather than about every app. The
     * phone being on is not a problem in itself, the time in the apps one wants out of is.
     */
    var restrictedOnly: Boolean by DataStoreProperty(
        booleanPreferencesKey("UsageStatsScreen_restrictedOnly"), true
    )

    /**
     * Whether DetoxDroid counts the time on each website in the browsers it can read. Off until
     * the user switches it on: it means reading the address bar of every browser all the time,
     * which nothing else asks for, and a list of sites is closer to a browsing history than
     * anything else DetoxDroid keeps.
     */
    var countWebsites: Boolean by DataStoreProperty(
        booleanPreferencesKey("UsageStatsScreen_countWebsites"), false
    )
}

/**
 * What [UsageStatsSettings] leaves out, read once, so that everything built from one reading
 * counts the same apps. The usage screen, the screen time widget and the notification all go
 * through this, which is what keeps their totals in agreement.
 */
class UsageExclusions(private val context: Context) {
    val apps: Set<String> = UsageStatsSettings.excludedApps
    val categories: Set<Int> = UsageStatsSettings.excludedCategories

    /** The only apps that count, or null where all of them do: so chosen, or none restricted. */
    val restricted: RestrictedApps? =
        if (UsageStatsSettings.restrictedOnly) RestrictedApps.current(context).takeUnless { it.isEmpty }
        else null

    val restrictedOnly: Boolean get() = restricted != null

    /** Whether everything counts. */
    val isEmpty: Boolean get() = apps.isEmpty() && categories.isEmpty() && restricted == null

    /** Whether [packageName] is left out of the numbers, for either reason. */
    fun excludes(packageName: String): Boolean = !isInScope(packageName) || leavesOut(packageName)

    /** Whether the numbers are about [packageName], before what the user left out of them. */
    fun isInScope(packageName: String): Boolean = restricted == null || packageName in restricted

    /** Whether the user left [packageName] out, by name or by its category. */
    fun leavesOut(packageName: String): Boolean = packageName in apps ||
            (categories.isNotEmpty() && context.appCategory(packageName) in categories)
}
