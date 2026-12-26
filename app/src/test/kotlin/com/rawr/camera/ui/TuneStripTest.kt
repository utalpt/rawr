package com.rawr.camera.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rawr 17U fork: the scales of the strip a swipe up opens (TuneStrip.kt). */
class TuneStripTest {
    private fun scale(value: Float, default: Float, min: Float, max: Float, step: Float) =
        TuneScale(value, default, min, max, step, { "$it" }) {}

    @Test
    fun aDragLandsOnTheStepsAndStaysInside() {
        val comp = scale(45f, 45f, 0f, 300f, 5f)
        assertEquals(60f, comp.snap(61.8f), 1e-3f)
        assertEquals(300f, comp.snap(900f), 1e-3f)
        assertEquals(0f, comp.snap(-3f), 1e-3f)
        val range = scale(7f, 7f, 3f, 12f, .1f)
        assertEquals(6.7f, range.snap(6.72f), 1e-3f)
    }

    @Test
    fun theRulerLabelsWhatHasRoom() {
        // Shadows, 4 px a step, labels of 30 px: every tenth. ISO's third stops keep to full stops.
        assertEquals(10, rulerEvery(30f, 4f))
        assertEquals(1, rulerEvery(5f, 8f))
        assertEquals(3, rulerEvery(30f, 14f, 3))
        assertEquals(6, rulerEvery(60f, 14f, 3))
        val shadows = scale(0f, 0f, -100f, 100f, 1f)
        assertEquals(201, shadows.count)
        assertEquals(12f, shadows.at(shadows.indexOf(12f)), 1e-4f)
    }

    @Test
    fun onlyAnotherValueCountsAsChanged() {
        assertFalse(scale(7.0000005f, 7f, 3f, 12f, .1f).changed)
        assertTrue(scale(6.9f, 7f, 3f, 12f, .1f).changed)
        assertEquals(.5f, scale(0f, 0f, -100f, 100f, 1f).fraction(0f), 1e-4f)
    }
}
