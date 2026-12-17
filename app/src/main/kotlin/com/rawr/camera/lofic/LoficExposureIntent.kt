package com.rawr.camera.lofic

import kotlin.math.roundToInt

/** Capture-time copy of the camera controls. All ISO limits and requests use the camera's request scale. */
internal class LoficExposureIntent private constructor(private val values: LongArray) {
    val mode = values[0].toInt()
    val lockedShutterNs = values[1]
    val minNs = maxOf(20_000L, values[3])
    val maxNs = maxOf(minNs, values[4])
    val useViewfinder = values[5] != 0L
    val deferredNs = if (mode == SHUTTER && values[7] > 0) values[6] else 0L
    val isoMin = values[9].toInt().coerceIn(50, 797)
    val isoMax = values[10].toInt().coerceIn(isoMin, 797)
    val lockedIso = values[2].toInt().coerceIn(isoMin, isoMax)
    val deferredIso = values[7].toInt().coerceIn(isoMin, isoMax)
    val flickerNs = values[11].coerceAtLeast(0L)
    private val reportedPerRequest = if (values[12] > 0) values[12] / 1_000_000.0 else 1.0

    fun requestIso(reported: Int): Int = (reported / reportedPerRequest).roundToInt()

    fun shutterLimit(motionLimit: Long): Long {
        if (mode == SHUTTER) return maxNs
        val configured = values[8].takeIf { it > 0 } ?: maxNs
        return minOf(configured, motionLimit).coerceIn(minNs, maxNs)
    }

    fun shouldSolve(enabled: Boolean): Boolean =
        mode != MANUAL && (deferredNs > 0 || (enabled && !useViewfinder))

    companion object {
        const val MANUAL = 1
        const val SHUTTER = 2
        const val ISO = 3

        fun decode(values: LongArray?): LoficExposureIntent? =
            values?.takeIf { it.size == 13 && it[0] in 0L..3L }?.let { LoficExposureIntent(it) }

        fun hasMatchedExposure(info: IntArray, times: LongArray): Boolean =
            info.size >= 4 && info[3] == 1 && info[2] > 0 && times.size >= 2 && times[1] > 0L
    }
}
