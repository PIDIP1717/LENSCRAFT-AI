package com.lenscraft.ai.portrait.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** A synthetic scene: a red "person" disc in front of a finely checked background. */
class PortraitPipelineTest {
    private val w = 320
    private val h = 240
    private fun inside(x: Int, y: Int) = hypot(x - 160.0, y - 120.0) < 60

    private val pixels = IntArray(w * h) { i ->
        val x = i % w
        val y = i / w
        when {
            inside(x, y) -> 0xFFC83028.toInt()
            (x / 4 + y / 4) % 2 == 0 -> 0xFF20A040.toInt()
            else -> 0xFF106020.toInt()
        }
    }

    private val segmenter = object : SubjectSegmentationEngine {
        override fun segment(pixels: IntArray, width: Int, height: Int): Segmentation {
            val mask = Plane(width, height, FloatArray(width * height) { if (inside(it % width, it / width)) 1f else 0f })
            return Segmentation(mask, Plane(width, height), mask)
        }
    }
    private val depth = object : DepthEstimationEngine {
        override fun estimate(pixels: IntArray, width: Int, height: Int) =
            Plane(width, height, FloatArray(width * height) { if (inside(it % width, it / width)) 10f else 1f })
    }

    private val analysis = PortraitAnalyzer.analyze(pixels, w, h, segmenter, depth)

    private fun render(settings: PortraitSettings) = ImageCompositor.render(pixels, w, h, analysis, settings)
    private fun red(p: Int) = p shr 16 and 255
    private fun green(p: Int) = p shr 8 and 255

    private fun contrast(image: IntArray) = (0 until 40).sumOf { x -> abs(green(image[20 * w + x]) - green(image[20 * w + x + 4])) }

    @Test fun subjectPixelsAreUntouched() {
        val out = render(PortraitMode.DSLR_85.settings())
        assertEquals(pixels[120 * w + 160], out[120 * w + 160])
        assertEquals(pixels[100 * w + 140], out[100 * w + 140])
    }

    @Test fun backgroundIsBlurred() {
        assertTrue(contrast(render(PortraitMode.DSLR_85.settings())) < contrast(pixels) / 3)
    }

    @Test fun noSubjectColourHalo() {
        val out = render(PortraitMode.DSLR_85.settings())
        // Just outside the disc the background must stay green.
        for (x in intArrayOf(226, 230, 90, 94)) assertTrue("red halo at $x", red(out[120 * w + x]) < 60)
    }

    @Test fun narrowApertureBlursLess() {
        val wide = render(PortraitMode.DSLR_85.settings().copy(aperture = 1.2f))
        val narrow = render(PortraitMode.DSLR_85.settings().copy(aperture = 8f))
        assertTrue(contrast(narrow) > contrast(wide))
    }

    @Test fun focusingOnBackgroundKeepsItSharp() {
        val out = render(PortraitMode.DSLR_85.settings().copy(focusPoint = 0.05f to 0.05f))
        assertTrue(contrast(out) > contrast(pixels) * 3 / 4)
    }

    @Test fun everyBokehStyleRenders() {
        for (style in BokehStyle.entries) {
            val out = render(PortraitMode.DSLR_85.settings(Quality.PERFORMANCE).copy(style = style))
            assertTrue(style.name, contrast(out) < contrast(pixels) / 2)
        }
    }

    @Test fun matteIsContinuousAtASoftEdge() {
        val size = 64
        val ramp = Plane(size, size, FloatArray(size * size) { ((it % size - 24) / 16f).coerceIn(0f, 1f) })
        val matte = AlphaMattingEngine.refine(Rgb(ramp, ramp, ramp), ramp, 4)
        val middle = matte.alpha(0.5f, 0.5f, 0.5f, 0.5f, 0.5f)
        assertTrue("alpha was $middle", middle > 0.2f && middle < 0.8f)
        assertEquals(0f, matte.alpha(0.05f, 0.5f, 0f, 0f, 0f), 0.001f)
        assertEquals(1f, matte.alpha(0.95f, 0.5f, 1f, 1f, 1f), 0.001f)
    }
}
