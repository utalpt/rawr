package com.rawr.camera.frame

import android.graphics.Bitmap

// Rawr 17U fork: a framed photo keeps the photo's own JPEG data (Adam Muhammad on Telegram: framed photos lost a little
// quality, as they were saved a second time, always with 4:2:0 colour). The photo's blocks are copied as they are and
// only the frame's are encoded (encoding/jpeg/FramedJpeg.cpp), so the photo has to sit on the JPEG's block grid.

internal object FramedJpegNative {
    init { System.loadLibrary("rawrcam_native") }

    /**
     * Writes the framed JPEG to [path]. [framed] is the whole picture and [drawn] what the frame drew (ALPHA_8), both as
     * the photo is stored; the photo starts at [left], [top]. [exif]: the APP1 block to write. [hdr]: a small Ultra HDR
     * JPEG with the framed gain map. Answers "ok ..." or "no: why".
     */
    external fun write(source: ByteArray, framed: Bitmap, drawn: Bitmap, left: Int, top: Int, exif: ByteArray?, hdr: ByteArray?, path: String): String
}

/** Where a frame's parts go. The frame is laid out on the upright photo; the file keeps the photo as it was stored. */
internal object FramePlace {
    const val GRID = 16

    private fun up(margin: Int) = (margin + GRID - 1) / GRID * GRID

    /** [lay] with each margin round a [w] x [h] photo widened to the next step of the grid (at most 15 pixels). */
    fun onGrid(lay: FrameRenderer.Layout, w: Int, h: Int): FrameRenderer.Layout {
        val left = up(lay.left)
        val top = up(lay.top)
        return FrameRenderer.Layout(left + w + up(lay.width - lay.left - w), top + h + up(lay.height - lay.top - h), left, top)
    }

    /** The same picture as the file stores it: [turn] is how far the stored photo is turned to be seen upright. */
    fun stored(lay: FrameRenderer.Layout, w: Int, h: Int, turn: Int): FrameRenderer.Layout {
        val right = lay.width - lay.left - w
        val bottom = lay.height - lay.top - h
        return when (turn) {
            90 -> FrameRenderer.Layout(lay.height, lay.width, lay.top, right)
            180 -> FrameRenderer.Layout(lay.width, lay.height, right, bottom)
            270 -> FrameRenderer.Layout(lay.height, lay.width, bottom, lay.left)
            else -> lay
        }
    }

    /** Roughly the memory it takes, in bytes: the pictures, and libjpeg's coefficients once, or twice with margins. */
    fun memory(photo: Long, framed: Long): Long = framed * 5 + photo * 6 + if (framed > photo) framed * 6 else 0
}
