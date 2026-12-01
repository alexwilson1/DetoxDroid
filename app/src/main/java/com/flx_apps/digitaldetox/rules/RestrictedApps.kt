package com.flx_apps.digitaldetox.rules

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.flx_apps.digitaldetox.feature_types.AppExceptionListType
import com.flx_apps.digitaldetox.ui.screens.rule_groups.GroupTexts
import com.flx_apps.digitaldetox.websites.Websites

/**
 * The apps the user's groups hold back, which is where less time is wanted.
 *
 * A group that is switched off or outside its schedule still counts: the time in its apps is what
 * the user set out to cut, and loosening a group must not make the trend look better. "Every app
 * except a few" counts only where no group names its apps. Next to one that does, it would turn
 * the restricted apps into nearly all of them.
 * @param named the apps listed by name
 * @param allExcept the apps left alone, where every other one counts; null where the named ones do
 */
data class RestrictedApps(val named: Set<String>, val allExcept: Set<String>? = null) {
    val isEmpty: Boolean get() = named.isEmpty() && allExcept == null

    operator fun contains(packageName: String): Boolean =
        if (allExcept != null) packageName !in allExcept else packageName in named

    /** The part of a group that decides which apps it restricts. */
    internal class Scope(val listType: AppExceptionListType, val entries: Set<String>)

    companion object {
        /** [neverRestricted] are the apps that no "every app except" group can mean. */
        internal fun of(
            groups: List<Scope>, neverRestricted: () -> Set<String> = { emptySet() }
        ): RestrictedApps {
            val (naming, others) = groups.partition { it.listType == AppExceptionListType.ONLY_LIST }
            val named = naming.flatMapTo(mutableSetOf()) { Websites.appsOf(it.entries) }
            if (named.isNotEmpty() || others.isEmpty()) return RestrictedApps(named)
            // an app is left alone only where every one of the groups leaves it alone
            val exceptions = others.map { Websites.appsOf(it.entries) }.reduce { a, b -> a intersect b }
            return RestrictedApps(emptySet(), exceptions + neverRestricted())
        }

        /** What the groups say now. Groups without a step that reaches apps restrict nothing. */
        fun current(context: Context): RestrictedApps = of(
            RuleGroups.all.filter { GroupTexts.strongestStep(it, isWebsite = false) != null }
                .map { Scope(it.appExceptionListType, it.appExceptions) }
        ) { setOfNotNull(context.packageName, launcherOf(context)) }

        private fun launcherOf(context: Context): String? = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
    }
}
