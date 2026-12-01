package com.flx_apps.digitaldetox.bypass

import com.flx_apps.digitaldetox.feature_types.AppExceptionListType
import com.flx_apps.digitaldetox.feature_types.FeatureScheduleRule
import com.flx_apps.digitaldetox.feature_types.isScheduled
import com.flx_apps.digitaldetox.rules.BudgetPeriod
import com.flx_apps.digitaldetox.rules.GroupId
import com.flx_apps.digitaldetox.rules.RuleGroup
import com.flx_apps.digitaldetox.rules.RuleGroups
import com.flx_apps.digitaldetox.websites.Websites
import java.time.LocalDate
import java.time.LocalDateTime

/** What about a group got looser. */
enum class Loosening { BUDGET, WAIT, GRAY, SCROLL_BREAK, LOCK, APPS, WEBSITES, SCHEDULE }

/** A group at one moment. */
data class GroupSnapshot(
    val id: GroupId,
    val name: String,
    val enabled: Boolean,
    val budgetMs: Long,
    val period: BudgetPeriod,
    val waitMs: Long,
    val grayAfterMs: Long,
    val colorAllowanceMs: Long,
    val scrollBreakAfterMs: Long,
    val locks: Boolean,
    val appListType: AppExceptionListType,
    val websiteListType: AppExceptionListType,
    val entries: Set<String>,
    val schedule: Set<FeatureScheduleRule>,
) {
    private val hasBudget get() = budgetMs > 0L

    /** When the lock takes hold, as used-up time; null for never. */
    private val lockAtMs: Long? get() = if (locks) budgetMs.coerceAtLeast(0L) else null
    private val grayAtMs: Long? get() = grayAfterMs.takeIf { it >= 0L }
    private val scrollBreakAtMs: Long? get() = scrollBreakAfterMs.takeIf { it > 0L }

    /** What got looser from this to [after]. Nothing a switched-off group does counts. */
    fun loosenedBy(after: GroupSnapshot): Set<Loosening> {
        if (!enabled) return emptySet()
        // the same time every hour is many times the same time every day
        val moreOften = period == BudgetPeriod.DAY && after.period != BudgetPeriod.DAY
        return buildSet {
            if (locks && !after.locks) add(Loosening.LOCK)
            else if (isLater(lockAtMs, after.lockAtMs)) add(Loosening.BUDGET)
            val moreColor = grayAtMs != null && after.colorAllowanceMs > colorAllowanceMs
            if (isLater(grayAtMs, after.grayAtMs) || moreColor) add(Loosening.GRAY)
            val countsBudget = hasBudget && (locks || (grayAtMs ?: 0L) > 0L)
            if (moreOften && countsBudget && after.hasBudget) add(Loosening.BUDGET)
            if (after.waitMs < waitMs) add(Loosening.WAIT)
            if (isLater(scrollBreakAtMs, after.scrollBreakAtMs)) add(Loosening.SCROLL_BREAK)
            if (coversLess(appListType, after.appListType, after) { !Websites.isWebsite(it) }) {
                add(Loosening.APPS)
            }
            // a group of all apps but a few cannot lock or delay any of them
            if ((locks || waitMs > 0L) && appListType == AppExceptionListType.ONLY_LIST &&
                after.appListType == AppExceptionListType.NOT_LIST &&
                entries.any { !Websites.isWebsite(it) }
            ) add(Loosening.LOCK)
            if (coversLess(websiteListType, after.websiteListType, after, Websites::isWebsite)) {
                add(Loosening.WEBSITES)
            }
            if (schedule != after.schedule && scheduleCoversLess(after.schedule)) {
                add(Loosening.SCHEDULE)
            }
        }
    }

    private fun isLater(before: Long?, after: Long?): Boolean =
        before != null && (after == null || after > before)

    private fun coversLess(
        type: AppExceptionListType, afterType: AppExceptionListType, after: GroupSnapshot,
        which: (String) -> Boolean
    ): Boolean {
        val mine = entries.filterTo(mutableSetOf(), which)
        val others = after.entries.filterTo(mutableSetOf(), which)
        return when {
            type == afterType && type == AppExceptionListType.ONLY_LIST -> (mine - others).isNotEmpty()
            type == afterType -> (others - mine).isNotEmpty()
            type == AppExceptionListType.NOT_LIST -> true
            // from a few to all but a few: looser only for the ones that are now left out
            else -> mine.intersect(others).isNotEmpty()
        }
    }

    /** Whether any minute of a week that this covers is no longer covered by [after]. */
    private fun scheduleCoversLess(after: Set<FeatureScheduleRule>): Boolean {
        val monday: LocalDateTime = LocalDate.of(2024, 1, 1).atStartOfDay()
        return (0L until 7 * 24 * 60).any { minute ->
            val at = monday.plusMinutes(minute)
            schedule.isScheduled(at) && !after.isScheduled(at)
        }
    }

    companion object {
        fun of(group: RuleGroup) = GroupSnapshot(
            group.id, group.name, group.isEnabled, group.budgetMs, group.budgetPeriod,
            group.waitBeforeOpeningMs, group.grayAfterMs, group.colorAllowanceMs,
            group.scrollBreakAfterMs, group.locks,
            group.appExceptionListType, group.websiteListType, group.appExceptions.toSet(),
            group.scheduleRules.toSet()
        )
    }
}

/**
 * Tells the [BypassLog] when a group is loosened, switched off or deleted, from whichever screen.
 * Every edit comes through [RuleGroups.onChanged], a slider's every step among them, so edits in
 * quick succession are one change, and one that is taken back is none.
 */
class GroupChanges(private val report: Report) {
    interface Report {
        fun switched(groupId: GroupId, on: Boolean)
        fun deleted(group: GroupSnapshot, wasEnabled: Boolean)

        /** [what] since the edits began; empty when it was taken back again. */
        fun loosened(groupId: GroupId, editId: String, what: Set<Loosening>)
    }

    private class Edit(val id: String, val before: GroupSnapshot, var lastAt: Long) {
        var reported = false
    }

    private var known: Map<GroupId, GroupSnapshot> = emptyMap()
    private val edits = HashMap<GroupId, Edit>()

    @Synchronized
    fun start(groups: List<GroupSnapshot>) {
        known = groups.associateBy { it.id }
    }

    @Synchronized
    fun onChanged(groups: List<GroupSnapshot>, now: Long) {
        val current = groups.associateBy { it.id }
        known.values.filter { it.id !in current }.forEach {
            edits.remove(it.id)
            report.deleted(it, it.enabled)
        }
        for (after in groups) {
            val before = known[after.id] ?: continue
            if (before == after) continue
            if (before.enabled != after.enabled) report.switched(after.id, after.enabled)
            val edit = edits[after.id]?.takeIf { now - it.lastAt < SAME_EDIT_MS }
                ?: Edit("${after.id}_$now", before, now).also { edits[after.id] = it }
            edit.lastAt = now
            // switching it off is a bypass of its own, so what else changes is compared as if on
            val loosened = edit.before.loosenedBy(after)
            if (loosened.isNotEmpty() || edit.reported) report.loosened(after.id, edit.id, loosened)
            edit.reported = loosened.isNotEmpty()
        }
        known = current
    }

    companion object {
        private const val SAME_EDIT_MS = 60_000L

        private val instance = GroupChanges(BypassLog.GroupReport)

        @Volatile
        private var started = false

        /** To be called once the stored groups are there. */
        fun start() {
            instance.start(RuleGroups.all.map(GroupSnapshot::of))
            started = true
        }

        fun onChanged() {
            if (!started) return
            instance.onChanged(RuleGroups.all.map(GroupSnapshot::of), System.currentTimeMillis())
        }
    }
}
