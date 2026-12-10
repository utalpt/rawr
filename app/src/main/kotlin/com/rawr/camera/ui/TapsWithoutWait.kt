package com.rawr.camera.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope

/**
 * Rawr 17U fork: tap, double tap and long press on a capture cell without the double-tap wait.
 *
 * detectTapGestures with an onDoubleTap holds every single tap until the system double-tap window (300 ms) has passed
 * with no second tap, so a cell that opens its tape on a tap opened it ~0.3 s after the finger lifted. Here the tap
 * runs at once; a second tap inside the window runs onDoubleTap instead of a second onTap (as [CaptureButton] does).
 * The double-tap actions set a state (auto, 0, the shortest zoom), so they land in the same place after the first
 * tap's effect.
 */
internal suspend fun PointerInputScope.detectTapsNoDoubleTapWait(
    onTap: (() -> Unit)? = null,
    onDoubleTap: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null
) {
    val windowNs = viewConfiguration.doubleTapTimeoutMillis * 1_000_000L
    var lastTapNs = 0L
    detectTapGestures(
        onLongPress = onLongPress?.let { action -> { _: Offset -> lastTapNs = 0L; action() } },
        onTap = {
            val now = System.nanoTime()
            if (onDoubleTap != null && lastTapNs != 0L && now - lastTapNs <= windowNs) {
                lastTapNs = 0L
                onDoubleTap()
            } else {
                lastTapNs = now
                onTap?.invoke()
            }
        }
    )
}
