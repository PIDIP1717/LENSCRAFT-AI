package com.lenscraft.ai

import android.Manifest
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.lenscraft.ai.camera.CameraEngine
import com.lenscraft.ai.gallery.GalleryManager
import com.lenscraft.ai.portrait.PortraitProcessor
import com.lenscraft.ai.portrait.core.PortraitMode
import com.lenscraft.ai.ui.CameraViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class DeviceTest {
    @get:Rule val permission: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext

    /** Real models on a real portrait photograph. */
    @Test fun portraitPipeline() {
        val file = File(app.cacheDir, "portrait.jpg")
        instrumentation.context.assets.open("portrait.jpg").use { input -> file.outputStream().use { input.copyTo(it) } }
        PortraitProcessor(app, GalleryManager(app)).use { processor ->
            val photo = processor.load(Uri.fromFile(file), 1024)
            var start = SystemClock.elapsedRealtime()
            val analysis = processor.analyze(photo)
            log("analysis ${SystemClock.elapsedRealtime() - start} ms, ${photo.width}x${photo.height}, " +
                "subject ${analysis.subjectCoverage}, hair ${analysis.hairCoverage}")
            assertTrue("no subject", analysis.subjectCoverage > 0.05f)
            assertTrue("no hair", analysis.hairCoverage > 0.005f)

            start = SystemClock.elapsedRealtime()
            val result = processor.render(photo, analysis, PortraitMode.DSLR_85.settings())
            log("render ${SystemClock.elapsedRealtime() - start} ms")
            emit("original", photo.toBitmap())
            emit("result", result)
            emit("matte", processor.matteImage(analysis))
            emit("depth", processor.depthImage(analysis))

            val exported = processor.export(Uri.fromFile(file), analysis, PortraitMode.STUDIO.settings(), 1f)
            assertTrue(app.contentResolver.openInputStream(exported)!!.use { it.read() } >= 0)
        }
    }

    /** Preview, rear and front capture, and saving, on the emulator's virtual cameras. */
    @Test fun cameraCaptureAndGallery() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var engine: CameraEngine
            scenario.onActivity { engine = ViewModelProvider(it)[CameraViewModel::class.java].engine }
            val cameras = waitFor("cameras") { engine.state.value.cameras.takeIf { it.isNotEmpty() } }
            log(cameras.joinToString("") { it.report() })
            repeat(minOf(2, cameras.size)) { shot ->
                if (shot == 1) {
                    engine.switchFacing()
                    SystemClock.sleep(1000)
                }
                waitFor("preview $shot") { engine.state.value.takeIf { it.ready } }
                val before = engine.state.value.lastPhoto
                engine.capture(0)
                waitFor("photo $shot: ${engine.state.value.message}") { engine.state.value.lastPhoto?.takeIf { it != before } }
                log("captured with camera ${engine.state.value.camera?.id}")
            }
            assertTrue(GalleryManager(app).list().isNotEmpty())
        }
    }

    private fun <T : Any> waitFor(what: String, read: () -> T?): T {
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (SystemClock.elapsedRealtime() < deadline) {
            read()?.let { return it }
            SystemClock.sleep(100)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private fun log(text: String) = text.lines().forEach { Log.i("LCTEST", it) }

    /** Writes a small copy of an image to the log so it can be inspected from CI. */
    private fun emit(name: String, image: Bitmap) {
        val small = Bitmap.createScaledBitmap(image, image.width * 480 / maxOf(image.width, image.height),
            image.height * 480 / maxOf(image.width, image.height), true)
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        Base64.encodeToString(bytes, Base64.NO_WRAP).chunked(2000).forEach {
            Log.i("LCIMG", "$name $it")
            SystemClock.sleep(20)
        }
    }
}
