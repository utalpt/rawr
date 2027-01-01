package com.rawr.camera.burst

import org.junit.Assert.assertEquals
import org.junit.Test

class BurstJpegTest {
    private val started = 1_798_776_278_753L // 2027-01-01 04:04:38.753 UTC

    @Test fun theDateIsInTheTimeTheBurstWasMadeIn() {
        assertEquals(-240, BurstJpeg.offsetMinutes("RAWR_20270101_000438_753_BURST.rraw", started))
        assertEquals(0, BurstJpeg.offsetMinutes("RAWR_20270101_040439_001_BURST.rraw", started))
        assertEquals(330, BurstJpeg.offsetMinutes("RAWR_20270101_093438_753.rraw", started))
    }

    @Test fun theFocalLengthIsFullFrames() {
        assertEquals(23, BurstJpeg.focal35(8.68, 16.38, false))
        assertEquals(46, BurstJpeg.focal35(8.68, 16.38, true))
        assertEquals(0, BurstJpeg.focal35(0.0, 16.38, false))
        assertEquals(0, BurstJpeg.focal35(8.68, 0.0, false))
    }

    @Test fun theTeleSaysWhereItStood() {
        for (mm in com.rawr.camera.model.TeleOpticalZoom.steps)
            assertEquals(mm.toDouble(), BurstJpeg.teleMm("Tele Normal", com.rawr.camera.model.TeleOpticalZoom.code(mm)), .15)
        assertEquals(0.0, BurstJpeg.teleMm("Tele Normal", 0.0), 0.0)
        assertEquals(100.0, BurstJpeg.teleMm("Tele ISZ", 0.0), 0.0)
        assertEquals(75.0, BurstJpeg.teleMm("Tele ISZ Zoom", 3.2), 1e-6)
    }
}
