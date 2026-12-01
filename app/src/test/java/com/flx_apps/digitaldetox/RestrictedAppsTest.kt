package com.flx_apps.digitaldetox

import com.flx_apps.digitaldetox.feature_types.AppExceptionListType.NOT_LIST
import com.flx_apps.digitaldetox.feature_types.AppExceptionListType.ONLY_LIST
import com.flx_apps.digitaldetox.rules.RestrictedApps
import com.flx_apps.digitaldetox.rules.RestrictedApps.Scope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which apps the numbers are about when they are about the restricted ones. */
class RestrictedAppsTest {
    @Test
    fun theNamedAppsOfEveryGroupCount() {
        val apps = RestrictedApps.of(
            listOf(Scope(ONLY_LIST, setOf("insta", "web:x.com")), Scope(ONLY_LIST, setOf("youtube")))
        )
        assertEquals(setOf("insta", "youtube"), apps.named)
        assertTrue("insta" in apps)
        assertFalse("maps" in apps)
    }

    @Test
    fun allAppsButAFewDoNotDrownTheNamedOnes() {
        val apps = RestrictedApps.of(
            listOf(Scope(NOT_LIST, setOf("maps")), Scope(ONLY_LIST, setOf("insta")))
        )
        assertTrue("insta" in apps)
        assertFalse("mail" in apps)
    }

    @Test
    fun aloneTheyCountExceptWhatEveryGroupLeavesAlone() {
        val apps = RestrictedApps.of(
            listOf(Scope(NOT_LIST, setOf("maps", "mail")), Scope(NOT_LIST, setOf("maps")))
        ) { setOf("launcher") }
        assertFalse(apps.isEmpty)
        assertFalse("maps" in apps)
        assertFalse("launcher" in apps)
        assertTrue("mail" in apps)
        assertTrue("insta" in apps)
    }

    @Test
    fun withoutAppsThereIsNothingToFocusOn() {
        assertTrue(RestrictedApps.of(emptyList()).isEmpty)
        assertTrue(RestrictedApps.of(listOf(Scope(ONLY_LIST, setOf("web:x.com")))).isEmpty)
    }
}
