package com.lenscraft.ai.portrait.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Model results for one photograph, reused while the user adjusts settings. */
class Analysis(
    val guide: Rgb,
    val segmentation: Segmentation,
    /** Normalised inverse depth at the guide's resolution. */
    val depth: Plane,
) {
    val subjectCoverage = segmentation.person.data.count { it > 0.5f }.toFloat() / segmentation.person.data.size
    val hairCoverage = segmentation.hair.data.count { it > 0.5f }.toFloat() / segmentation.hair.data.size
}

object PortraitAnalyzer {
    const val LONG_SIDE = 1024

    fun analyze(
        pixels: IntArray,
        width: Int,
        height: Int,
        segmenter: SubjectSegmentationEngine,
        depthEngine: DepthEstimationEngine,
    ): Analysis {
        val (w, h) = fitSize(width, height, LONG_SIDE)
        val guide = Rgb.fromArgb(pixels, width, height, w, h)
        val small = IntArray(w * h) { i ->
            -0x1000000 or ((guide.r.data[i] * 255).toInt() shl 16) or
                ((guide.g.data[i] * 255).toInt() shl 8) or (guide.b.data[i] * 255).toInt()
        }
        val raw = segmenter.segment(small, w, h)
        fun fit(p: Plane) = if (p.width == w && p.height == h) p else p.resized(w, h)
        val segmentation = Segmentation(fit(raw.person), fit(raw.hair), fit(raw.face))
        val depth = fit(DepthOfFieldEngine.normalize(depthEngine.estimate(small, w, h)))
        return Analysis(guide, segmentation, depth)
    }
}

/** Edge-aware compositing of the original pixels over the rendered background. */
object ImageCompositor {

    fun render(
        pixels: IntArray,
        width: Int,
        height: Int,
        analysis: Analysis,
        settings: PortraitSettings,
    ): IntArray {
        val guide = analysis.guide
        val w = guide.width
        val h = guide.height
        val person = analysis.segmentation.person
        val long = max(w, h)

        val refineRadius = max(2, long / if (settings.mode == PortraitMode.CLOSE_UP) 160 else 110)
        val matte = AlphaMattingEngine.refine(guide, person, refineRadius)

        val depth = DepthOfFieldEngine.separateBackground(analysis.depth, person, refineRadius * 2)
        val point = settings.focusPoint
        val focusOnSubject: Boolean
        val focus: Float
        if (point == null) {
            val face = DepthOfFieldEngine.median(analysis.depth, analysis.segmentation.face)
            val body = face ?: DepthOfFieldEngine.median(analysis.depth, person)
            focusOnSubject = body != null
            focus = body ?: analysis.depth.sample(0.5f, 0.5f)
        } else {
            focusOnSubject = person.sample(point.first, point.second) > 0.5f
            focus = analysis.depth.sample(point.first, point.second)
        }

        // Blur layers. Radii are relative to the frame, so previews match exports.
        val (bw, bh) = fitSize(width, height, settings.quality.blurLongSide)
        val source = Rgb.fromArgb(pixels, width, height, bw, bh)
        val linear = OpticalBokehRenderer.linearize(source, boost = 1.6f)
        val maxRadius = DepthOfFieldEngine.maxRadius(
            max(bw, bh), settings.aperture, settings.focalMm, settings.intensity,
        ).coerceAtLeast(0.5f)

        // With the focus off the subject, the person is just another thing at some depth.
        val weight = if (focusOnSubject) {
            person.resized(bw, bh).maxFilter(max(1, max(bw, bh) / 400)).map { (1f - it * 1.25f).coerceAtLeast(0f) }
        } else null

        val layers = listOf(0.25f, 0.5f, 0.75f, 1f).map {
            OpticalBokehRenderer.layer(
                linear, weight, maxRadius * it, settings.style, settings.blades, settings.quality.samples,
            )
        }
        val plate = weight?.let { OpticalBokehRenderer.backgroundPlate(linear, it, max(2, max(bw, bh) / 300)) }
        // A mild full-image blur for parts of the person well outside the focal plane, such as a far hand.
        val soft = if (focusOnSubject) {
            OpticalBokehRenderer.layer(
                linear, null, maxRadius * 0.2f, settings.style, settings.blades, settings.quality.samples,
            )
        } else null

        val toLinear = FloatArray(256) { OpticalBokehRenderer.toLinear(it / 255f) }
        val encode = FloatArray(4097) { (it / 4096f).pow(1f / 2.2f) * 255f }
        fun encoded(v: Float) = (encode[(v.coerceIn(0f, 1f) * 4096).toInt()] + 0.5f).toInt()

        val out = IntArray(width * height)
        Parallel.rows(height) { from, to ->
            val blurred = FloatArray(3)
            for (y in from until to) {
                val v = (y + 0.5f) / height
                for (x in 0 until width) {
                    val u = (x + 0.5f) / width
                    val i = y * width + x
                    val p = pixels[i]
                    val ir = p shr 16 and 255
                    val ig = p shr 8 and 255
                    val ib = p and 255
                    val cr = toLinear[ir]
                    val cg = toLinear[ig]
                    val cb = toLinear[ib]

                    val alpha = if (focusOnSubject) matte.alpha(u, v, ir / 255f, ig / 255f, ib / 255f) else 0f
                    val d = depth.sample(u, v)
                    var r = cr
                    var g = cg
                    var b = cb

                    if (alpha < 0.999f) {
                        val level = DepthOfFieldEngine.defocus(d, focus) * layers.size
                        val index = min(level.toInt(), layers.size - 1)
                        val t = (level - index).coerceIn(0f, 1f)
                        val upper = layers[index].rgb
                        // Level 0 is the unblurred background (subject removed when known).
                        val baseR = plate?.r?.sample(u, v) ?: cr
                        val baseG = plate?.g?.sample(u, v) ?: cg
                        val baseB = plate?.b?.sample(u, v) ?: cb
                        val lower = if (index == 0) null else layers[index - 1].rgb
                        val lr = lower?.r?.sample(u, v) ?: if (alpha < 0.02f) cr else baseR
                        val lg = lower?.g?.sample(u, v) ?: if (alpha < 0.02f) cg else baseG
                        val lb = lower?.b?.sample(u, v) ?: if (alpha < 0.02f) cb else baseB
                        blurred[0] = lr + (upper.r.sample(u, v) - lr) * t
                        blurred[1] = lg + (upper.g.sample(u, v) - lg) * t
                        blurred[2] = lb + (upper.b.sample(u, v) - lb) * t

                        // Replace the old background share of an edge pixel with the new one. This
                        // keeps fine strands and removes the old background's colour with them.
                        var k = (alpha / 0.3f).coerceIn(0f, 1f)
                        k = k * k * (3 - 2 * k)
                        val keep = 1f - alpha
                        val er = cr + keep * (blurred[0] - baseR)
                        val eg = cg + keep * (blurred[1] - baseG)
                        val eb = cb + keep * (blurred[2] - baseB)
                        r = blurred[0] + (er.coerceIn(0f, 1f) - blurred[0]) * k
                        g = blurred[1] + (eg.coerceIn(0f, 1f) - blurred[1]) * k
                        b = blurred[2] + (eb.coerceIn(0f, 1f) - blurred[2]) * k
                    }

                    if (soft != null && alpha > 0.5f) {
                        val far = DepthOfFieldEngine.defocus(d, focus, tolerance = 0.22f, range = 0.4f)
                        if (far > 0f) {
                            r += (soft.rgb.r.sample(u, v) - r) * far
                            g += (soft.rgb.g.sample(u, v) - g) * far
                            b += (soft.rgb.b.sample(u, v) - b) * far
                        }
                    }

                    // Look adjustments touch the background only, leaving skin as captured.
                    val backgroundShare = 1f - alpha
                    val exposure = 1f - (1f - settings.backgroundExposure) * backgroundShare
                    r *= exposure
                    g *= exposure
                    b *= exposure
                    if (settings.grade) {
                        val luma = 0.3f * r + 0.6f * g + 0.1f * b
                        val shadow = (1f - luma * 3f).coerceIn(0f, 1f) * backgroundShare
                        r *= 1f - 0.12f * shadow
                        b *= 1f + 0.12f * shadow
                    }

                    out[i] = if (alpha >= 0.999f && r == cr && g == cg && b == cb) {
                        p
                    } else {
                        -0x1000000 or (encoded(r) shl 16) or (encoded(g) shl 8) or encoded(b)
                    }
                }
            }
        }
        return out
    }
}
