package com.rawr.camera.lofic

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LoficExposureIntentTest {
    private fun intent(mode: Long, metered: Boolean = false, deferred: Long = 0L) =
        requireNotNull(LoficExposureIntent.decode(longArrayOf(
            mode, 90_000_000L, 640L, 50_000L, 100_000_000L, if (metered) 1L else 0L,
            deferred, 200L, 33_000_000L, 80L, 500L, 10_000_000L, 2_000_000L
        )))

    @Test fun manualAndViewfinderMeteringDoNotGetAnAutomaticOverride() {
        assertFalse(intent(1).shouldSolve(true))
        assertFalse(intent(0, metered = true).shouldSolve(true))
        assertFalse(intent(3).shouldSolve(false))
        assertTrue(intent(0).shouldSolve(true))
        assertTrue(intent(2, metered = true, deferred = 90_000_000L).shouldSolve(true))
        assertNull(LoficExposureIntent.decode(LongArray(9)))
        assertNull(LoficExposureIntent.decode(LongArray(13) { -1 }))
    }

    @Test fun captureRespectsShutterAndIsoCoordinates() {
        val auto = intent(0)
        assertEquals(33_000_000L, auto.shutterLimit(125_000_000L))
        assertEquals(10_000_000L, auto.shutterLimit(10_000_000L))
        assertEquals(50_000L, auto.shutterLimit(1L))
        assertEquals(100_000_000L, intent(2).shutterLimit(1_000_000L))
        assertEquals(500, intent(3).lockedIso)
        assertEquals(80, auto.isoMin)
        assertEquals(10_000_000L, auto.flickerNs)
        assertEquals(320, auto.requestIso(640))
    }

    @Test fun staleOrIncompleteResultsCannotSettleAnExposure() {
        fun accepts(matched: Int, iso: Int = 100, exposure: Long = 10_000_000L) =
            LoficExposureIntent.hasMatchedExposure(intArrayOf(4096, 3072, iso, matched), longArrayOf(1L, exposure))
        assertTrue(accepts(1))
        assertFalse(accepts(0))
        assertFalse(accepts(1, iso = 0))
        assertFalse(accepts(1, exposure = 0L))
    }
}
