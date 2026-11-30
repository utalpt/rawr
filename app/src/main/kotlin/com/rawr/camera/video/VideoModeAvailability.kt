package com.rawr.camera.video

import com.rawr.camera.architecture.VIDEO_FPS_CHOICES
import com.rawr.camera.model.CaptureUiState
import com.rawr.camera.model.effectiveVideoFps
import com.rawr.camera.model.videoFpsChoices

/**
 * Rawr 17U fork: the resolution a recording on this stream uses. RAW video records Open Gate whatever the resolution
 * button saves (RawVideoRecorder takes the whole image area), so availability is asked about what is recorded.
 */
fun CaptureUiState.effectiveVideoResolution(
    raw: Boolean = VideoCodecSettings.codec == VideoCodecSettings.Codec.Raw
): VideoResolutionMode = if (raw) VideoResolutionMode.OPEN_GATE else videoResolution

/**
 * The rates the fps button walks: the ones this lens runs ([videoFpsChoices]) and this stream records, from the one
 * shown. The button and [com.rawr.camera.architecture.CaptureReducer]'s CycleVideoFps ask this same question, so the
 * button is only enabled when a tap can move it. A missing snapshot (videoModeAvailability null) leaves the lens rates.
 */
fun CaptureUiState.videoFpsCycleChoices(
    raw: Boolean = VideoCodecSettings.codec == VideoCodecSettings.Codec.Raw
): List<Int> {
    val available = videoModeAvailability?.rates(effectiveVideoResolution(raw), videoAspect)
    return if (available == null) videoFpsChoices() else videoFpsChoices().filter { it in available }
}

/**
 * The modes the resolution button walks at the rate a recording gets, so the button matches CycleVideoResolution. A
 * missing snapshot leaves the full cycle, which is what the button did before availability was known.
 */
fun CaptureUiState.videoResolutionCycleChoices(): List<VideoResolutionMode> =
    videoModeAvailability?.resolutions(effectiveVideoFps(), videoAspect).orEmpty()
        .ifEmpty { if (videoModeAvailability == null) VideoResolutionMode.entries else emptyList() }

/** Capabilities of the current RAW stream, not of the encoder in isolation. */
data class VideoModeAvailability(val geometry: VideoGeometry, val fixedRates: Set<Int>) {
    fun supports(resolution: VideoResolutionMode, fps: Int, aspect: VideoAspect): Boolean =
        fps in fixedRates && runCatching { resolution.resolve(geometry, aspect, fps > 30) }.isSuccess

    fun rates(resolution: VideoResolutionMode, aspect: VideoAspect): List<Int> =
        VIDEO_FPS_CHOICES.filter { supports(resolution, it, aspect) }

    fun resolutions(fps: Int, aspect: VideoAspect): List<VideoResolutionMode> =
        VideoResolutionMode.entries.filter { supports(it, fps, aspect) }

    /**
     * Keeps a saved selection the stream can record: the rate first, then the mode. With RAW the mode is Open Gate
     * (the resolution button does nothing there), so only the rate is reconciled.
     */
    fun reconcile(
        state: CaptureUiState,
        raw: Boolean = VideoCodecSettings.codec == VideoCodecSettings.Codec.Raw
    ): CaptureUiState {
        val resolution = state.effectiveVideoResolution(raw)
        val fps = state.effectiveVideoFps()
        if (supports(resolution, fps, state.videoAspect)) return state
        val sameResolution = listOf(30, 24, 60).firstOrNull {
            supports(resolution, it, state.videoAspect)
        }
        if (sameResolution != null) return state.copy(videoFps = sameResolution)
        if (raw) return state
        val preferredRates = listOf(fps, 30, 24, 60).distinct()
        for (mode in VideoResolutionMode.entries) {
            val modeFps = preferredRates.firstOrNull { supports(mode, it, state.videoAspect) } ?: continue
            return state.copy(videoResolution = mode, videoFps = modeFps)
        }
        return state
    }
}
