package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.bypass.GroupChanges
import com.flx_apps.digitaldetox.bypass.GroupSnapshot
import com.flx_apps.digitaldetox.bypass.Loosening
import com.flx_apps.digitaldetox.feature_types.AppExceptionListType.NOT_LIST
import com.flx_apps.digitaldetox.feature_types.AppExceptionListType.ONLY_LIST
import com.flx_apps.digitaldetox.feature_types.FeatureScheduleRule
import com.flx_apps.digitaldetox.rules.BudgetPeriod
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

/** What counts as loosening a group, and how edits become one report. */
class GroupChangesTest {
    private val group = GroupSnapshot(
        "group_1", "Feeds", true, 30L, BudgetPeriod.DAY, 10L, 20L, 0L, 5L, true, ONLY_LIST, ONLY_LIST,
        setOf("insta", "web:x.com"), setOf(rule(9, 17))
    )

    private fun rule(from: Int, until: Int) =
        FeatureScheduleRule(emptyList(), LocalTime.of(from, 0), LocalTime.of(until, 0))

    private fun loosened(after: GroupSnapshot, before: GroupSnapshot = group) = before.loosenedBy(after)

    @Test
    fun everySettingCanBeLoosened() {
        assertEquals(setOf(Loosening.BUDGET), loosened(group.copy(budgetMs = 60L)))
        assertEquals(setOf(Loosening.BUDGET), loosened(group.copy(period = BudgetPeriod.HOUR)))
        assertEquals(setOf(Loosening.WAIT), loosened(group.copy(waitMs = 5L)))
        assertEquals(setOf(Loosening.GRAY), loosened(group.copy(grayAfterMs = -1L)))
        assertEquals(setOf(Loosening.GRAY), loosened(group.copy(grayAfterMs = 25L)))
        assertEquals(setOf(Loosening.GRAY), loosened(group.copy(colorAllowanceMs = 5L)))
        assertEquals(setOf(Loosening.SCROLL_BREAK), loosened(group.copy(scrollBreakAfterMs = -1L)))
        assertEquals(setOf(Loosening.LOCK), loosened(group.copy(locks = false)))
        assertEquals(setOf(Loosening.APPS), loosened(group.copy(entries = setOf("web:x.com"))))
        assertEquals(setOf(Loosening.WEBSITES), loosened(group.copy(entries = setOf("insta"))))
        assertEquals(setOf(Loosening.SCHEDULE), loosened(group.copy(schedule = setOf(rule(10, 17)))))
    }

    @Test
    fun tighteningIsNotLoosening() {
        // without a budget the lock holds from the first minute
        assertEquals(emptySet<Loosening>(), loosened(group.copy(budgetMs = -1L)))
        assertEquals(emptySet<Loosening>(), loosened(group.copy(grayAfterMs = 0L, waitMs = 60L)))
        assertEquals(emptySet<Loosening>(), loosened(group.copy(entries = group.entries + "reddit")))
        // no schedule means always
        assertEquals(emptySet<Loosening>(), loosened(group.copy(schedule = emptySet())))
        assertEquals(emptySet<Loosening>(), loosened(group.copy(name = "Other")))
    }

    @Test
    fun anExceptionMoreIsLooserWhereAllAppsButAFewCount() {
        val all = group.copy(appListType = NOT_LIST, entries = setOf("maps"))
        assertEquals(setOf(Loosening.APPS), loosened(all.copy(entries = setOf("maps", "insta")), all))
        assertEquals(emptySet<Loosening>(), loosened(all.copy(entries = emptySet()), all))
        assertEquals(setOf(Loosening.APPS), loosened(all.copy(appListType = ONLY_LIST), all))
    }

    @Test
    fun aSwitchedOffGroupCannotBeLoosened() {
        val off = group.copy(enabled = false)
        assertEquals(emptySet<Loosening>(), loosened(off.copy(locks = false), off))
    }

    private val reports = mutableListOf<String>()
    private val changes = GroupChanges(object : GroupChanges.Report {
        override fun switched(groupId: String, on: Boolean) { reports += "switched $on" }
        override fun deleted(group: GroupSnapshot, wasEnabled: Boolean) { reports += "deleted ${group.name}" }
        override fun loosened(groupId: String, editId: String, what: Set<Loosening>) {
            reports += "$editId $what"
        }
    }).apply { start(listOf(group)) }

    @Test
    fun aSliderBeingDraggedIsOneChange() {
        changes.onChanged(listOf(group.copy(budgetMs = 40L)), 1_000)
        changes.onChanged(listOf(group.copy(budgetMs = 50L)), 2_000)
        assertEquals(1, reports.distinct().size)
        // and back again takes the report back
        changes.onChanged(listOf(group), 3_000)
        assertEquals("group_1_1000 []", reports.last())
    }

    @Test
    fun aLaterChangeIsOneOfItsOwn() {
        changes.onChanged(listOf(group.copy(budgetMs = 40L)), 1_000)
        changes.onChanged(listOf(group.copy(budgetMs = 50L)), 100_000)
        assertEquals(listOf("group_1_1000 [BUDGET]", "group_1_100000 [BUDGET]"), reports)
    }

    @Test
    fun switchingOffAndDeletingAreReported() {
        changes.onChanged(listOf(group.copy(enabled = false)), 1_000)
        changes.onChanged(emptyList(), 2_000)
        assertEquals(listOf("switched false", "deleted Feeds"), reports)
    }
}
