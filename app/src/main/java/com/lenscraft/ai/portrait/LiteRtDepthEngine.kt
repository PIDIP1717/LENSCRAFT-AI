package com.lenscraft.ai.portrait

import android.content.Context
import android.graphics.Bitmap
import com.lenscraft.ai.portrait.core.DepthEstimationEngine
import com.lenscraft.ai.portrait.core.Plane
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** MiDaS v2.1 small (MIT): 1x256x256x3 float RGB in, 1x256x256x1 relative inverse depth out. */
class LiteRtDepthEngine(context: Context) : DepthEstimationEngine, AutoCloseable {
    private val interpreter: Interpreter

    init {
        val model = context.assets.openFd("midas_v21_small_256.tflite").use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use {
                it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
        interpreter = Interpreter(model, Interpreter.Options().setNumThreads(4))
    }

    override fun estimate(pixels: IntArray, width: Int, height: Int): Plane {
        val source = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val scaled = IntArray(SIZE * SIZE)
        Bitmap.createScaledBitmap(source, SIZE, SIZE, true).getPixels(scaled, 0, SIZE, 0, 0, SIZE, SIZE)

        val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder())
        for (p in scaled) {
            input.putFloat(((p shr 16 and 255) / 255f - 0.485f) / 0.229f)
            input.putFloat(((p shr 8 and 255) / 255f - 0.456f) / 0.224f)
            input.putFloat(((p and 255) / 255f - 0.406f) / 0.225f)
        }
        input.rewind()
        val output = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.nativeOrder())
        interpreter.run(input, output)
        output.rewind()
        val values = FloatArray(SIZE * SIZE)
        output.asFloatBuffer().get(values)
        return Plane(SIZE, SIZE, values)
    }

    override fun close() = interpreter.close()

    private companion object {
        const val SIZE = 256
    }
}
