package com.lenscraft.ai.portrait

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imagesegmenter.ImageSegmenter
import com.lenscraft.ai.portrait.core.Plane
import com.lenscraft.ai.portrait.core.Segmentation
import com.lenscraft.ai.portrait.core.SubjectSegmentationEngine
import java.nio.ByteOrder

/**
 * MediaPipe multiclass selfie segmentation (Apache-2.0).
 * Classes: background, hair, body skin, face skin, clothes, accessories such as glasses.
 */
class MediaPipeSegmentationEngine(context: Context) : SubjectSegmentationEngine, AutoCloseable {
    private val segmenter = ImageSegmenter.createFromOptions(
        context,
        ImageSegmenter.ImageSegmenterOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("selfie_multiclass_256x256.tflite").build())
            .setRunningMode(RunningMode.IMAGE)
            .setOutputConfidenceMasks(true)
            .setOutputCategoryMask(false)
            .build(),
    )

    override fun segment(pixels: IntArray, width: Int, height: Int): Segmentation {
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val masks = segmenter.segment(BitmapImageBuilder(bitmap).build()).confidenceMasks().get()
        check(masks.size == 6) { "Unexpected segmentation model: ${masks.size} classes" }
        val background = plane(masks[0])
        return Segmentation(background.map { 1f - it }, plane(masks[1]), plane(masks[3]))
    }

    private fun plane(mask: MPImage): Plane {
        val values = FloatArray(mask.width * mask.height)
        ByteBufferExtractor.extract(mask).order(ByteOrder.nativeOrder()).asFloatBuffer().get(values)
        return Plane(mask.width, mask.height, values)
    }

    override fun close() = segmenter.close()
}
