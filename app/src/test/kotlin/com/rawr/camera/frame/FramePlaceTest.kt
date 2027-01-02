package com.rawr.camera.frame

import org.junit.Assert.assertEquals
import org.junit.Test

class FramePlaceTest {
    private fun of(l: FrameRenderer.Layout) = listOf(l.width, l.height, l.left, l.top)

    @Test
    fun marginsWidenToTheGridAndNoMarginStaysNone() {
        // Upright 3072 x 4096 with 154 at the sides and top, 461 below.
        assertEquals(listOf(3072 + 320, 4096 + 160 + 464, 160, 160), of(FramePlace.onGrid(FrameRenderer.Layout(3380, 4711, 154, 154), 3072, 4096)))
        assertEquals(listOf(3072, 4096, 0, 0), of(FramePlace.onGrid(FrameRenderer.Layout(3072, 4096, 0, 0), 3072, 4096)))
        // A 24 MP photo is not a whole number of blocks wide; only where it starts has to be on the grid.
        assertEquals(listOf(4252, 5670 + 400, 0, 0), of(FramePlace.onGrid(FrameRenderer.Layout(4252, 5670 + 391, 0, 0), 4252, 5670)))
    }

    @Test
    fun theStoredPhotoStartsWhereItsTurnPutsIt() {
        // Upright: 3072 x 4096 photo, 32 left, 48 top, 64 right, 80 below.
        val lay = FrameRenderer.Layout(32 + 3072 + 64, 48 + 4096 + 80, 32, 48)
        assertEquals(of(lay), of(FramePlace.stored(lay, 3072, 4096, 0)))
        // Stored lying down, seen after a quarter turn to the right: its left is the picture's top, its top the right side.
        assertEquals(listOf(4224, 3168, 48, 64), of(FramePlace.stored(lay, 3072, 4096, 90)))
        assertEquals(listOf(3168, 4224, 64, 80), of(FramePlace.stored(lay, 3072, 4096, 180)))
        assertEquals(listOf(4224, 3168, 80, 32), of(FramePlace.stored(lay, 3072, 4096, 270)))
    }
}
