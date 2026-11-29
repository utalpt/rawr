package com.rawr.camera.video

import com.rawr.camera.fixtures.CaptureFixtures
import com.rawr.camera.model.CaptureUiState
import com.rawr.camera.model.effectiveVideoFps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoModeAvailabilityTest {
    private fun state() =
        CaptureUiState(CaptureFixtures.baseline()).copy(videoResolution = VideoResolutionMode.UHD4K, videoFps = 60)

    /** A 4:3 sensor: 4K does not fit a 1920x1440 image area, Open Gate always does. */
    private fun small(): VideoModeAvailability = VideoModeAvailability(
        VideoGeometry(
            rawWidth = 1920, rawHeight = 1440,
            keptWidth = 1920, keptHeight = 1440,
            keptWidthHighFps = 1920, keptHeightHighFps = 1440
        ),
        fixedRates = setOf(24, 30, 60)
    )

    @Test
    fun rawRecordsOpenGateWhateverTheResolutionButtonSaves() {
        assertEquals(VideoResolutionMode.OPEN_GATE, state().effectiveVideoResolution(raw = true))
        assertEquals(VideoResolutionMode.UHD4K, state().effectiveVideoResolution(raw = false))
    }

    @Test
    fun availabilityIsAskedAboutTheStreamThatRecords() {
        val state = state()
        val availability = small()
        // The saved mode does not fit this image area; the Open Gate stream RAW records does.
        assertFalse(availability.supports(state.videoResolution, state.effectiveVideoFps(), state.videoAspect))
        assertTrue(
            availability.supports(
                state.effectiveVideoResolution(raw = true), state.effectiveVideoFps(), state.videoAspect
            )
        )
    }

    @Test
    fun rawReconcilesTheRateOnly() {
        // A stream that records 24 and 30 fps but not 60, with RAW: the saved 4K stays, the rate drops to 30.
        val availability = VideoModeAvailability(small().geometry, fixedRates = setOf(24, 30))
        val reconciled = availability.reconcile(state(), raw = true)
        assertEquals(VideoResolutionMode.UHD4K, reconciled.videoResolution)
        assertEquals(30, reconciled.videoFps)
        assertEquals(30, reconciled.effectiveVideoFps())
    }

    @Test
    fun withoutRawTheModeFollowsTheRate() {
        // Same stream without RAW: the saved 4K cannot record at all, so the mode moves to one that can.
        val availability = small()
        val reconciled = availability.reconcile(state(), raw = false)
        assertEquals(VideoResolutionMode.HD1080, reconciled.videoResolution)
        assertEquals(60, reconciled.videoFps)
    }
}
