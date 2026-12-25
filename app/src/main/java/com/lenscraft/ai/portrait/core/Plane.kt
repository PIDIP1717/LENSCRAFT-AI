package com.lenscraft.ai.portrait.core

import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Splits row work across cores. Blocks must only write to their own rows. */
object Parallel {
    private val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
    private val pool = Executors.newFixedThreadPool(threads) { r -> Thread(r, "portrait").apply { isDaemon = true } }

    fun rows(height: Int, block: (from: Int, to: Int) -> Unit) {
        val chunk = max(1, (height + threads * 4 - 1) / (threads * 4))
        (0 until height step chunk)
            .map { from -> pool.submit { block(from, min(height, from + chunk)) } }
            .forEach { it.get() }
    }
}

/** A single-channel float image. */
class Plane(val width: Int, val height: Int, val data: FloatArray = FloatArray(width * height)) {
    init {
        require(data.size == width * height) { "Plane size mismatch" }
    }

    operator fun get(x: Int, y: Int) = data[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]

    /** Bilinear sample at normalised coordinates in 0..1. */
    fun sample(u: Float, v: Float): Float {
        val x = (u * width - 0.5f).coerceIn(0f, width - 1f)
        val y = (v * height - 0.5f).coerceIn(0f, height - 1f)
        val x0 = x.toInt()
        val y0 = y.toInt()
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val fx = x - x0
        val fy = y - y0
        val top = data[y0 * width + x0] * (1 - fx) + data[y0 * width + x1] * fx
        val bottom = data[y1 * width + x0] * (1 - fx) + data[y1 * width + x1] * fx
        return top * (1 - fy) + bottom * fy
    }

    fun resized(w: Int, h: Int): Plane {
        val out = Plane(w, h)
        Parallel.rows(h) { from, to ->
            for (y in from until to) for (x in 0 until w) {
                out.data[y * w + x] = sample((x + 0.5f) / w, (y + 0.5f) / h)
            }
        }
        return out
    }

    inline fun map(f: (Float) -> Float) = Plane(width, height, FloatArray(data.size) { f(data[it]) })

    inline fun zip(other: Plane, f: (Float, Float) -> Float) =
        Plane(width, height, FloatArray(data.size) { f(data[it], other.data[it]) })

    /** Mean over a (2r+1) square window, using running sums so cost does not grow with r. */
    fun boxBlur(r: Int): Plane {
        if (r <= 0) return this
        val temp = FloatArray(data.size)
        val out = FloatArray(data.size)
        Parallel.rows(height) { from, to ->
            for (y in from until to) {
                val row = y * width
                var sum = 0f
                for (i in -r..r) sum += data[row + i.coerceIn(0, width - 1)]
                for (x in 0 until width) {
                    temp[row + x] = sum / (2 * r + 1)
                    sum += data[row + min(x + r + 1, width - 1)] - data[row + max(x - r, 0)]
                }
            }
        }
        Parallel.rows(width) { from, to ->
            for (x in from until to) {
                var sum = 0f
                for (i in -r..r) sum += temp[i.coerceIn(0, height - 1) * width + x]
                for (y in 0 until height) {
                    out[y * width + x] = sum / (2 * r + 1)
                    sum += temp[min(y + r + 1, height - 1) * width + x] - temp[max(y - r, 0) * width + x]
                }
            }
        }
        return Plane(width, height, out)
    }

    fun maxFilter(r: Int) = extreme(r, true)
    fun minFilter(r: Int) = extreme(r, false)

    private fun extreme(r: Int, takeMax: Boolean): Plane {
        fun pass(source: FloatArray, horizontal: Boolean): FloatArray {
            val out = FloatArray(source.size)
            Parallel.rows(height) { from, to ->
                for (y in from until to) for (x in 0 until width) {
                    var best = source[y * width + x]
                    for (i in -r..r) {
                        val index = if (horizontal) y * width + (x + i).coerceIn(0, width - 1)
                        else (y + i).coerceIn(0, height - 1) * width + x
                        best = if (takeMax) max(best, source[index]) else min(best, source[index])
                    }
                    out[y * width + x] = best
                }
            }
            return out
        }
        return Plane(width, height, pass(pass(data, true), false))
    }
}

/** Planar RGB in 0..1. */
class Rgb(val r: Plane, val g: Plane, val b: Plane) {
    val width get() = r.width
    val height get() = r.height

    companion object {
        /** Area-averaged downscale of packed ARGB pixels. */
        fun fromArgb(pixels: IntArray, w: Int, h: Int, outW: Int, outH: Int): Rgb {
            val r = Plane(outW, outH)
            val g = Plane(outW, outH)
            val b = Plane(outW, outH)
            Parallel.rows(outH) { from, to ->
                for (y in from until to) {
                    val y0 = (y.toLong() * h / outH).toInt()
                    val y1 = max(y0 + 1, ((y + 1L) * h / outH).toInt())
                    for (x in 0 until outW) {
                        val x0 = (x.toLong() * w / outW).toInt()
                        val x1 = max(x0 + 1, ((x + 1L) * w / outW).toInt())
                        var sr = 0
                        var sg = 0
                        var sb = 0
                        for (sy in y0 until y1) for (sx in x0 until x1) {
                            val p = pixels[sy * w + sx]
                            sr += p shr 16 and 255
                            sg += p shr 8 and 255
                            sb += p and 255
                        }
                        val n = (x1 - x0) * (y1 - y0) * 255f
                        val i = y * outW + x
                        r.data[i] = sr / n
                        g.data[i] = sg / n
                        b.data[i] = sb / n
                    }
                }
            }
            return Rgb(r, g, b)
        }
    }
}

/** Output dimensions whose longer side is at most [longSide]; never upscales. */
fun fitSize(w: Int, h: Int, longSide: Int): Pair<Int, Int> {
    val scale = min(1f, longSide.toFloat() / max(w, h))
    return max(1, (w * scale).toInt()) to max(1, (h * scale).toInt())
}
