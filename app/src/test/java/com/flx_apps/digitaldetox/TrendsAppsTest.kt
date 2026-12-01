package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.widgets.trends.TrendsAppColors
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which app has which color in the trends widget. */
class TrendsAppsTest {
    private val none = listOf<String?>(null, null, null)

    @Test
    fun theMostUsedAppsGetAColor() {
        assertEquals(listOf("a", "b", "c"), TrendsAppColors.assign(listOf("a", "b", "c", "d"), none))
        assertEquals(listOf("a", null, null), TrendsAppColors.assign(listOf("a"), emptyList()))
        assertEquals(none, TrendsAppColors.assign(emptyList(), listOf("a", "b", "c")))
    }

    @Test
    fun anAppKeepsItsColorWhateverItsRank() {
        val before = listOf("a", "b", "c")
        assertEquals(before, TrendsAppColors.assign(listOf("c", "a", "b"), before))
        assertEquals(listOf("a", "d", "c"), TrendsAppColors.assign(listOf("d", "c", "a", "b"), before))
    }

    @Test
    fun knownAppsGetTheColorTheyAreKnownForWhereItIsFree() {
        val reddit = "com.reddit.frontpage"
        val instagram = "com.instagram.android"
        assertEquals(
            listOf(instagram, reddit, "a"), TrendsAppColors.assign(listOf("a", reddit, instagram), none)
        )
        assertEquals(
            listOf(instagram, "b", reddit),
            TrendsAppColors.assign(listOf(instagram, reddit, "b"), listOf(null, "b", null))
        )
    }
}
