package com.lenscraft.ai.portrait.core

import kotlin.math.abs
import kotlin.math.max

/** Depth normalisation, clean-up and circle-of-confusion estimation. */
object DepthOfFieldEngine {

    /** Maps inverse depth to 0 (far) .. 1 (near), ignoring the most extreme 2% at each end. */
    fun normalize(depth: Plane): Plane {
        val sorted = depth.data.copyOf().also { it.sort() }
        val low = sorted[(sorted.size * 0.02f).toInt()]
        val high = sorted[((sorted.size - 1) * 0.98f).toInt()]
        val span = max(high - low, 1e-6f)
        return depth.map { ((it - low) / span).coerceIn(0f, 1f) }
    }

    /**
     * Stops the subject's depth bleeding into the background next to it, which would otherwise
     * leave a sharp ring around the person.
     */
    fun separateBackground(depth: Plane, person: Plane, radius: Int): Plane {
        val near = person.maxFilter(max(2, radius / 2))
        val weight = near.map { 1f - it }
        val numerator = depth.zip(weight) { d, w -> d * w }.boxBlur(radius * 3)
        val denominator = weight.boxBlur(radius * 3)
        return Plane(depth.width, depth.height, FloatArray(depth.data.size) { i ->
            val d = depth.data[i]
            if (person.data[i] < 0.5f && near.data[i] > 0.05f && denominator.data[i] > 0.02f) {
                numerator.data[i] / denominator.data[i]
            } else d
        })
    }

    fun median(values: Plane, mask: Plane, threshold: Float = 0.5f): Float? {
        val picked = FloatArray(values.data.size)
        var n = 0
        for (i in values.data.indices) if (mask.data[i] > threshold) picked[n++] = values.data[i]
        if (n < 20) return null
        picked.sort(0, n)
        return picked[n / 2]
    }

    /** 0 = in focus, 1 = maximum blur. Disparity differences are proportional to thin-lens blur. */
    fun defocus(depth: Float, focus: Float, tolerance: Float = 0.07f, range: Float = 0.45f): Float {
        val t = ((abs(depth - focus) - tolerance) / range).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    /**
     * Largest blur radius in pixels. It grows with focal length and shrinks with the f-number, as
     * for a real lens. These are simulated values, not the phone's physical aperture.
     */
    fun maxRadius(longSide: Int, aperture: Float, focalMm: Int, intensity: Float): Float =
        longSide * 0.028f * (1.4f / aperture) * (focalMm / 85f) * intensity
}
