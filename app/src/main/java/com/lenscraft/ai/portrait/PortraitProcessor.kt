package com.lenscraft.ai.portrait

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.PowerManager
import com.lenscraft.ai.gallery.GalleryManager
import com.lenscraft.ai.portrait.core.AlphaMattingEngine
import com.lenscraft.ai.portrait.core.Analysis
import com.lenscraft.ai.portrait.core.ImageCompositor
import com.lenscraft.ai.portrait.core.PortraitAnalyzer
import com.lenscraft.ai.portrait.core.PortraitSettings
import com.lenscraft.ai.portrait.core.Quality
import java.io.IOException
import kotlin.math.max

class Photo(val pixels: IntArray, val width: Int, val height: Int) {
    fun toBitmap(data: IntArray = pixels): Bitmap = Bitmap.createBitmap(data, width, height, Bitmap.Config.ARGB_8888)
}

/** Runs the whole portrait pipeline on device. Call from one background thread at a time. */
class PortraitProcessor(context: Context, private val gallery: GalleryManager) : AutoCloseable {
    private val app = context.applicationContext
    private val segmenter = lazy { MediaPipeSegmentationEngine(app) }
    private val depth = lazy { LiteRtDepthEngine(app) }

    fun load(uri: Uri, longSide: Int): Photo {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = max(info.size.width, info.size.height)
            if (long > longSide) {
                decoder.setTargetSize(info.size.width * longSide / long, info.size.height * longSide / long)
            }
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return Photo(pixels, bitmap.width, bitmap.height).also { bitmap.recycle() }
    }

    fun analyze(photo: Photo): Analysis =
        PortraitAnalyzer.analyze(photo.pixels, photo.width, photo.height, segmenter.value, depth.value)

    /** 35mm-equivalent focal length recorded by the camera, or a typical phone main lens. */
    fun nativeFocalMm(uri: Uri): Int = runCatching {
        app.contentResolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        }
    }.getOrNull()?.takeIf { it > 0 } ?: DEFAULT_FOCAL_MM

    /** [cropFactor] above 1 narrows the field of view to match a longer lens, without stretching. */
    fun render(photo: Photo, analysis: Analysis, settings: PortraitSettings, cropFactor: Float = 1f): Bitmap {
        val adjusted = settings.copy(intensity = settings.intensity / cropFactor)
        val full = photo.toBitmap(ImageCompositor.render(photo.pixels, photo.width, photo.height, analysis, adjusted))
        if (cropFactor <= 1f) return full
        val w = (photo.width / cropFactor).toInt()
        val h = (photo.height / cropFactor).toInt()
        return Bitmap.createBitmap(full, (photo.width - w) / 2, (photo.height - h) / 2, w, h)
    }

    /** True when the phone is hot enough that export should use the lightest profile. */
    fun throttled(): Boolean =
        app.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE

    fun export(uri: Uri, analysis: Analysis, settings: PortraitSettings, cropFactor: Float): Uri {
        val quality = if (throttled()) Quality.PERFORMANCE else settings.quality
        val photo = load(uri, quality.outputLongSide)
        val image = render(photo, analysis, settings.copy(quality = quality), cropFactor)
        return gallery.save("LC_portrait_${System.currentTimeMillis()}.jpg", "image/jpeg") {
            if (!image.compress(Bitmap.CompressFormat.JPEG, 97, it)) throw IOException("JPEG encoding failed")
        }
    }

    /** The refined matte, with hair tinted, for the mask preview. */
    fun matteImage(analysis: Analysis): Bitmap {
        val guide = analysis.guide
        val matte = AlphaMattingEngine.refine(guide, analysis.segmentation.person, max(2, max(guide.width, guide.height) / 110))
        val pixels = IntArray(guide.width * guide.height) { i ->
            val u = (i % guide.width + 0.5f) / guide.width
            val v = (i / guide.width + 0.5f) / guide.height
            val a = (matte.alpha(u, v, guide.r.data[i], guide.g.data[i], guide.b.data[i]) * 255).toInt()
            val hair = analysis.segmentation.hair.data[i]
            gray(a, (a * (1f - 0.3f * hair)).toInt(), (a * (1f - 0.8f * hair)).toInt())
        }
        return Bitmap.createBitmap(pixels, guide.width, guide.height, Bitmap.Config.ARGB_8888)
    }

    fun depthImage(analysis: Analysis): Bitmap {
        val d = analysis.depth
        val pixels = IntArray(d.data.size) { i -> (d.data[i] * 255).toInt().let { gray(it, it, it) } }
        return Bitmap.createBitmap(pixels, d.width, d.height, Bitmap.Config.ARGB_8888)
    }

    private fun gray(r: Int, g: Int, b: Int) = -0x1000000 or (r shl 16) or (g shl 8) or b

    override fun close() {
        if (segmenter.isInitialized()) segmenter.value.close()
        if (depth.isInitialized()) depth.value.close()
    }

    companion object {
        const val PREVIEW_LONG_SIDE = 1280
        const val DEFAULT_FOCAL_MM = 24
    }
}
