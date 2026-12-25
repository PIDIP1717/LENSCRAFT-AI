package com.lenscraft.ai.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraMathTest {
    @Test fun rearOrientation() {
        assertEquals(90, CameraMath.jpegOrientation(90, 0, false))
        assertEquals(180, CameraMath.jpegOrientation(90, 92, false))
        assertEquals(90, CameraMath.jpegOrientation(90, 350, false))
    }

    @Test fun frontOrientation() {
        assertEquals(270, CameraMath.jpegOrientation(270, 0, true))
        assertEquals(180, CameraMath.jpegOrientation(270, 90, true))
    }

    @Test fun shutterLabels() {
        assertEquals("1/100", CameraMath.formatShutter(10_000_000))
        assertEquals("2.0s", CameraMath.formatShutter(2_000_000_000))
        assertEquals("-", CameraMath.formatShutter(0))
    }

    @Test fun previewMatchesAspectWithinLimit() {
        val sizes = listOf(4000 to 3000, 1920 to 1080, 1440 to 1080, 640 to 480)
        assertEquals(2, CameraMath.choosePreview(sizes, 4.0 / 3.0))
        assertEquals(1, CameraMath.choosePreview(sizes, 16.0 / 9.0))
    }

    @Test fun cropIsCentred() {
        assertArrayEquals(intArrayOf(1000, 750, 3000, 2250), CameraMath.zoomCrop(4000, 3000, 2f))
        assertArrayEquals(intArrayOf(0, 0, 4000, 3000), CameraMath.zoomCrop(4000, 3000, 0.5f))
    }
}
