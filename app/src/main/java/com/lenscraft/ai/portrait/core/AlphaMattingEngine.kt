package com.lenscraft.ai.portrait.core

import kotlin.math.max

/**
 * A continuous alpha matte stored as colour guided-filter coefficients, so it can be evaluated
 * against full-resolution pixels and follow strands finer than the segmentation model sees.
 */
class Matte(
    private val ar: Plane,
    private val ag: Plane,
    private val ab: Plane,
    private val b: Plane,
    private val sureForeground: Plane,
    private val possibleForeground: Plane,
) {
    fun alpha(u: Float, v: Float, red: Float, green: Float, blue: Float): Float {
        if (sureForeground.sample(u, v) > 0.99f) return 1f
        if (possibleForeground.sample(u, v) < 0.01f) return 0f
        val raw = ar.sample(u, v) * red + ag.sample(u, v) * green + ab.sample(u, v) * blue + b.sample(u, v)
        // Removes the faint haze a linear filter leaves at both ends.
        return ((raw - 0.06f) / 0.88f).coerceIn(0f, 1f)
    }
}

/** Fast colour guided filter (He and Sun) with a trimap-style constraint from the coarse mask. */
object AlphaMattingEngine {
    fun refine(guide: Rgb, coarse: Plane, radius: Int, epsilon: Float = 1e-4f): Matte {
        val w = guide.width
        val h = guide.height
        fun mean(p: Plane) = p.boxBlur(radius)
        fun product(x: Plane, y: Plane) = mean(x.zip(y) { i, j -> i * j })

        val mr = mean(guide.r)
        val mg = mean(guide.g)
        val mb = mean(guide.b)
        val mp = mean(coarse)
        val rp = product(guide.r, coarse)
        val gp = product(guide.g, coarse)
        val bp = product(guide.b, coarse)
        val rr = product(guide.r, guide.r)
        val rg = product(guide.r, guide.g)
        val rb = product(guide.r, guide.b)
        val gg = product(guide.g, guide.g)
        val gb = product(guide.g, guide.b)
        val bb = product(guide.b, guide.b)

        val ar = Plane(w, h)
        val ag = Plane(w, h)
        val ab = Plane(w, h)
        val offset = Plane(w, h)
        Parallel.rows(h) { from, to ->
            for (i in from * w until to * w) {
                val r = mr.data[i]
                val g = mg.data[i]
                val b = mb.data[i]
                // Covariance of the guide colour, inverted through its adjugate.
                val a11 = (rr.data[i] - r * r + epsilon).toDouble()
                val a12 = (rg.data[i] - r * g).toDouble()
                val a13 = (rb.data[i] - r * b).toDouble()
                val a22 = (gg.data[i] - g * g + epsilon).toDouble()
                val a23 = (gb.data[i] - g * b).toDouble()
                val a33 = (bb.data[i] - b * b + epsilon).toDouble()
                val c11 = a22 * a33 - a23 * a23
                val c12 = a13 * a23 - a12 * a33
                val c13 = a12 * a23 - a13 * a22
                val det = a11 * c11 + a12 * c12 + a13 * c13
                val x = (rp.data[i] - r * mp.data[i]).toDouble()
                val y = (gp.data[i] - g * mp.data[i]).toDouble()
                val z = (bp.data[i] - b * mp.data[i]).toDouble()
                if (det > 1e-18) {
                    ar.data[i] = ((c11 * x + c12 * y + c13 * z) / det).toFloat()
                    ag.data[i] = ((c12 * x + (a11 * a33 - a13 * a13) * y + (a12 * a13 - a11 * a23) * z) / det).toFloat()
                    ab.data[i] = ((c13 * x + (a12 * a13 - a11 * a23) * y + (a11 * a22 - a12 * a12) * z) / det).toFloat()
                }
                offset.data[i] = mp.data[i] - ar.data[i] * r - ag.data[i] * g - ab.data[i] * b
            }
        }

        val band = max(2, radius)
        val sure = coarse.map { if (it > 0.95f) 1f else 0f }.minFilter(band)
        val possible = coarse.map { if (it > 0.05f) 1f else 0f }.maxFilter(band * 2)
        return Matte(mean(ar), mean(ag), mean(ab), mean(offset), sure, possible)
    }
}
