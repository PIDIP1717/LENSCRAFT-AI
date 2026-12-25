package com.lenscraft.ai.capture

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.ExifInterface
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.util.Size
import android.view.Surface
import com.lenscraft.ai.gallery.GalleryManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Owns the still-capture readers for one camera session and writes finished shots to the gallery.
 * All methods must be called on the camera thread. One shot is in flight at a time.
 */
class CaptureManager(
    private val gallery: GalleryManager,
    private val handler: Handler,
    private val characteristics: CameraCharacteristics,
    jpegSize: Size?,
    rawSize: Size?,
    private val onFinished: (error: String?, jpeg: Uri?) -> Unit,
) {
    private val jpegReader = jpegSize?.let { reader(it, ImageFormat.JPEG) }
    private val rawReader = rawSize?.let { reader(it, ImageFormat.RAW_SENSOR) }
    val surfaces: List<Surface> = listOfNotNull(jpegReader?.surface, rawReader?.surface)

    private class Shot(val name: String, val orientation: Int) {
        var jpeg: Image? = null
        var raw: Image? = null
        var result: TotalCaptureResult? = null
    }

    private var shot: Shot? = null

    private fun reader(size: Size, format: Int) =
        ImageReader.newInstance(size.width, size.height, format, 2).apply {
            setOnImageAvailableListener({ source ->
                val image = source.acquireNextImage() ?: return@setOnImageAvailableListener
                val current = shot
                if (current == null) {
                    image.close()
                } else {
                    if (format == ImageFormat.JPEG) current.jpeg = image else current.raw = image
                    saveIfComplete()
                }
            }, handler)
        }

    fun begin(orientation: Int) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        shot = Shot("LC_$stamp", orientation)
    }

    fun onResult(result: TotalCaptureResult) {
        shot?.result = result
        saveIfComplete()
    }

    fun fail(message: String) {
        if (shot == null) return
        discard()
        onFinished(message, null)
    }

    private fun saveIfComplete() {
        val current = shot ?: return
        val result = current.result ?: return
        if (jpegReader != null && current.jpeg == null) return
        if (rawReader != null && current.raw == null) return

        var jpeg: Uri? = null
        val error = runCatching {
            current.jpeg?.let { image ->
                // The camera's JPEG bytes are stored untouched to preserve original quality.
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                jpeg = gallery.save("${current.name}.jpg", "image/jpeg") { it.write(bytes) }
            }
            current.raw?.let { image ->
                DngCreator(characteristics, result).use { dng ->
                    dng.setOrientation(exifOrientation(current.orientation))
                    gallery.save("${current.name}.dng", "image/x-adobe-dng") { dng.writeImage(it, image) }
                }
            }
        }.exceptionOrNull()

        discard()
        onFinished(error?.let { "Save failed: ${it.message}" }, jpeg)
    }

    private fun exifOrientation(degrees: Int) = when (degrees) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    private fun discard() {
        shot?.jpeg?.close()
        shot?.raw?.close()
        shot = null
    }

    fun close() {
        discard()
        jpegReader?.close()
        rawReader?.close()
    }
}
