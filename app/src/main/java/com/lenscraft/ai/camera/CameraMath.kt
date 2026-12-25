package com.lenscraft.ai.camera

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure camera arithmetic with no Android dependencies, so it can be unit tested on the JVM. */
object CameraMath {

    /** JPEG_ORIENTATION for a device rotation in degrees as reported by OrientationEventListener. */
    fun jpegOrientation(sensorOrientation: Int, deviceDegrees: Int, frontFacing: Boolean): Int {
        var device = ((deviceDegrees + 45) / 90 * 90) % 360
        if (frontFacing) device = -device
        return (sensorOrientation + device + 360) % 360
    }

    fun formatShutter(nanos: Long): String {
        if (nanos <= 0) return "-"
        val seconds = nanos / 1_000_000_000.0
        return if (seconds >= 0.3) "${(seconds * 10).roundToInt() / 10.0}s" else "1/${(1 / seconds).roundToInt()}"
    }

    /** Index of the (width, height) pair best matching [aspect], preferring the largest within the limits. */
    fun choosePreview(sizes: List<Pair<Int, Int>>, aspect: Double, maxWidth: Int = 1920, maxHeight: Int = 1440): Int {
        require(sizes.isNotEmpty()) { "No preview sizes" }
        val fitting = sizes.indices.filter { sizes[it].first <= maxWidth && sizes[it].second <= maxHeight }
            .ifEmpty { sizes.indices.toList() }
        val error = { i: Int -> abs(sizes[i].first.toDouble() / sizes[i].second - aspect) }
        val best = fitting.minOf(error)
        return fitting.filter { error(it) - best < 0.01 }
            .maxBy { sizes[it].first.toLong() * sizes[it].second }
    }

    /** Centred crop rectangle (left, top, right, bottom) for digital zoom on API 29. */
    fun zoomCrop(width: Int, height: Int, zoom: Float): IntArray {
        val z = zoom.coerceAtLeast(1f)
        val w = (width / z).roundToInt()
        val h = (height / z).roundToInt()
        val left = (width - w) / 2
        val top = (height - h) / 2
        return intArrayOf(left, top, left + w, top + h)
    }
}
