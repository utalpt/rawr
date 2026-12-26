package com.rawr.camera.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rawr 17U fork: PEAKING and SCOPE are in the VIEW sheet until EDIT's "+" shows them as keys. */
class DockOptInTest {
    @Test
    fun peakingAndScopeStartInTheViewSheet() {
        for (mode in listOf("photo", "video", "night")) for (id in listOf("peaking", "scope")) assertTrue("$mode $id", DockLayout.isHidden(mode, id))
        assertFalse(DockLayout.isHidden("photo", "view"))
        assertFalse(DockLayout.hasKey("peaking", video = false, night = false))
        assertFalse(DockLayout.hasKey("scope", video = true, night = false))
    }
}
