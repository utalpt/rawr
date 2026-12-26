package com.rawr.camera.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rawr 17U fork: MONITOR's five keys show whole on the phone held upright; elsewhere the keys keep their 72 dp. */
class SheetKeyWidthTest {
    @Test
    fun fiveKeysFitTheUprightSheet() {
        val room = 372.dp
        val width = sheetKeyWidth(room, 6.dp)
        assertTrue(width < 72.dp && width * 5 + 6.dp * 4 <= room + 0.01.dp)
    }

    @Test
    fun otherRoomsKeepTheWidth() {
        for (room in listOf(0.dp, 300.dp, 600.dp)) assertEquals(72.dp, sheetKeyWidth(room, 6.dp))
    }
}
