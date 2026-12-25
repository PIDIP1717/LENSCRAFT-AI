package com.lenscraft.ai.portrait.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Point spread function sample positions inside a unit aperture. */
object BokehKernel {
    /** [nx], [ny] are the pixel's position from the image centre, scaled so a corner has length 1. */
    fun samples(style: BokehStyle, blades: Int, count: Int, nx: Float, ny: Float): Pair<FloatArray, FloatArray> {
        val xs = ArrayList<Float>(count)
        val ys = ArrayList<Float>(count)
        val rho = sqrt(nx * nx + ny * ny).coerceAtMost(1f)
        val ux = if (rho > 1e-4f) nx / rho else 1f
        val uy = if (rho > 1e-4f) ny / rho else 0f
        val golden = PI * (3 - sqrt(5.0))
        for (i in 0 until count) {
            val angle = i * golden
            var radius = sqrt((i + 0.5) / count)
            if (style == BokehStyle.BLADES) {
                val sector = 2 * PI / blades
                radius *= cos(sector / 2) / cos(angle.mod(sector) - sector / 2)
            }
            var x = (radius * cos(angle)).toFloat()
            var y = (radius * sin(angle)).toFloat()
            when (style) {
                BokehStyle.ANAMORPHIC -> x *= 0.6f
                BokehStyle.CAT_EYE -> {
                    // The lens barrel clips the aperture towards the frame edges.
                    val dx = x + ux * rho * 0.9f
                    val dy = y + uy * rho * 0.9f
                    if (dx * dx + dy * dy > 1f) continue
                }
                BokehStyle.SWIRL -> {
                    val radial = (x * ux + y * uy) * (1f - 0.65f * rho)
                    val tangent = (-x * uy + y * ux) * (1f + 0.5f * rho)
                    x = radial * ux - tangent * uy
                    y = radial * uy + tangent * ux
                }
                else -> Unit
            }
            xs.add(x)
            ys.add(y)
        }
        return xs.toFloatArray() to ys.toFloatArray()
    }

    fun angle(x: Float, y: Float) = atan2(y, x)
}

/** A linear-light blurred copy of the image. */
class Layer(val radius: Float, val rgb: Rgb)

/**
 * Gathers blurred layers. Each sample is weighted by how much it belongs to the background, so
 * the subject's colours never smear outwards into a halo.
 */
object OpticalBokehRenderer {
    private const val GRID = 9

    fun toLinear(v: Float) = v.coerceIn(0f, 1f).pow(2.2f)
    fun toSrgb(v: Float) = v.coerceIn(0f, 1f).pow(1f / 2.2f)

    /** Converts to linear light, lifting near-clipped highlights so they form visible discs. */
    fun linearize(source: Rgb, boost: Float): Rgb {
        val w = source.width
        val h = source.height
        val r = Plane(w, h)
        val g = Plane(w, h)
        val b = Plane(w, h)
        for (i in r.data.indices) {
            val luma = 0.3f * source.r.data[i] + 0.6f * source.g.data[i] + 0.1f * source.b.data[i]
            val gain = 1f + boost * ((luma - 0.75f) / 0.25f).coerceIn(0f, 1f)
            r.data[i] = toLinear(source.r.data[i]) * gain
            g.data[i] = toLinear(source.g.data[i]) * gain
            b.data[i] = toLinear(source.b.data[i]) * gain
        }
        return Rgb(r, g, b)
    }

    fun layer(linear: Rgb, weight: Plane?, radius: Float, style: BokehStyle, blades: Int, samples: Int): Layer {
        val w = linear.width
        val h = linear.height
        val count = (samples * (radius / 24f).coerceIn(0.25f, 1f)).toInt().coerceAtLeast(20)
        // Smooth by about the gap between samples so large discs do not turn into dots.
        val soften = (radius / sqrt(count.toFloat()) * 0.8f).toInt()
        val weights = weight ?: Plane(w, h, FloatArray(w * h) { 1f })
        fun premultiplied(p: Plane) = p.zip(weights) { a, k -> a * k }.boxBlur(soften)
        val pr = premultiplied(linear.r)
        val pg = premultiplied(linear.g)
        val pb = premultiplied(linear.b)
        val pw = weights.boxBlur(soften)

        val positional = style == BokehStyle.CAT_EYE || style == BokehStyle.SWIRL
        val grid = if (positional) GRID else 1
        val kernels = Array(grid * grid) { cell ->
            val nx = if (positional) ((cell % grid) / (grid - 1f) * 2 - 1) * 0.707f else 0f
            val ny = if (positional) ((cell / grid) / (grid - 1f) * 2 - 1) * 0.707f else 0f
            BokehKernel.samples(style, blades, count, nx, ny)
        }

        val outR = Plane(w, h)
        val outG = Plane(w, h)
        val outB = Plane(w, h)
        Parallel.rows(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                val cell = if (positional) {
                    (y * grid / h) * grid + (x * grid / w)
                } else 0
                val (dx, dy) = kernels[cell]
                var r = 0f
                var g = 0f
                var b = 0f
                var k = 0f
                for (i in dx.indices) {
                    val sx = min(w - 1, max(0, (x + dx[i] * radius + 0.5f).toInt()))
                    val sy = min(h - 1, max(0, (y + dy[i] * radius + 0.5f).toInt()))
                    val index = sy * w + sx
                    r += pr.data[index]
                    g += pg.data[index]
                    b += pb.data[index]
                    k += pw.data[index]
                }
                val index = y * w + x
                if (k > 0.02f) {
                    outR.data[index] = r / k
                    outG.data[index] = g / k
                    outB.data[index] = b / k
                } else {
                    outR.data[index] = linear.r.data[index]
                    outG.data[index] = linear.g.data[index]
                    outB.data[index] = linear.b.data[index]
                }
            }
        }
        return Layer(radius, Rgb(outR, outG, outB))
    }

    /** Fills pixels hidden behind the subject from progressively larger neighbourhoods. */
    fun backgroundPlate(linear: Rgb, weight: Plane, radius: Int): Rgb {
        fun fill(channel: Plane): Plane {
            val small = channel.zip(weight) { a, k -> a * k }.boxBlur(radius)
            val smallW = weight.boxBlur(radius)
            val large = channel.zip(weight) { a, k -> a * k }.boxBlur(radius * 6)
            val largeW = weight.boxBlur(radius * 6)
            return Plane(channel.width, channel.height, FloatArray(channel.data.size) { i ->
                when {
                    smallW.data[i] > 0.05f -> small.data[i] / smallW.data[i]
                    largeW.data[i] > 0.001f -> large.data[i] / largeW.data[i]
                    else -> channel.data[i]
                }
            })
        }
        return Rgb(fill(linear.r), fill(linear.g), fill(linear.b))
    }
}
