package com.lenscraft.ai.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import com.lenscraft.ai.capture.CaptureManager
import com.lenscraft.ai.gallery.GalleryManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EngineState(
    val cameras: List<CameraCapabilities> = emptyList(),
    val camera: CameraCapabilities? = null,
    val settings: CameraSettings = CameraSettings(),
    val previewSize: Size? = null,
    val metadata: FrameMetadata = FrameMetadata(),
    val ready: Boolean = false,
    val capturing: Boolean = false,
    val message: String? = null,
    /** The newest saved JPEG, so the portrait editor can open it. */
    val lastPhoto: Uri? = null,
)

/** Camera2 controller. Every mutable field is confined to the camera thread. */
class CameraEngine(context: Context, private val gallery: GalleryManager) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private var texture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var captureManager: CaptureManager? = null
    private var resumed = false
    private var generation = 0
    private var precaptureDeadline = 0L
    private var precaptureSeen = false
    private var pendingOrientation = 0

    init {
        handler.post {
            val cameras = runCatching { CameraCapabilities.query(manager) }.getOrDefault(emptyList())
            val first = cameras.firstOrNull { !it.frontFacing } ?: cameras.firstOrNull()
            _state.update {
                it.copy(
                    cameras = cameras,
                    camera = first,
                    message = if (first == null) "No usable camera found" else null,
                )
            }
        }
    }

    fun resume() = post { resumed = true; open() }
    fun pause() = post { resumed = false; close() }
    fun setSurface(surface: SurfaceTexture?) = post {
        texture = surface
        if (surface == null) close() else open()
    }

    /** TextureView resets the buffer size when it is resized, so it has to be applied again. */
    fun onSurfaceResized() = post {
        val size = _state.value.previewSize ?: return@post
        texture?.setDefaultBufferSize(size.width, size.height)
    }

    fun selectCamera(id: String) = post {
        val next = _state.value.cameras.firstOrNull { it.id == id } ?: return@post
        close()
        _state.update {
            it.copy(camera = next, settings = CameraSettings(format = OutputFormat.JPEG), metadata = FrameMetadata())
        }
        open()
    }

    fun switchFacing() {
        val s = _state.value
        val current = s.camera ?: return
        s.cameras.firstOrNull { it.frontFacing != current.frontFacing }?.let { selectCamera(it.id) }
    }

    fun update(transform: (CameraSettings) -> CameraSettings) = post {
        val old = _state.value.settings
        var new = transform(old)
        // Seed manual controls from the values auto mode was using.
        val meta = _state.value.metadata
        val camera = _state.value.camera ?: return@post
        if (new.manualExposure && !old.manualExposure && meta.iso > 0) {
            new = new.copy(
                iso = camera.isoRange?.clamp(meta.iso) ?: meta.iso,
                exposureNanos = camera.exposureRange?.clamp(meta.exposureNanos) ?: meta.exposureNanos,
            )
        }
        if (new.manualFocus && !old.manualFocus) new = new.copy(focusDiopters = meta.focusDiopters, focusLock = false)
        _state.update { it.copy(settings = new) }

        if (new.jpegSize != old.jpegSize || new.format != old.format) {
            close()
            open()
        } else {
            startPreview()
            if (new.focusLock != old.focusLock) {
                triggerFocus(if (new.focusLock) CameraMetadata.CONTROL_AF_TRIGGER_START else CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
            }
        }
    }

    /** [deviceDegrees] is the physical rotation of the phone. */
    fun capture(deviceDegrees: Int) = post {
        val s = _state.value
        val camera = s.camera ?: return@post
        if (!s.ready || s.capturing) return@post
        pendingOrientation = CameraMath.jpegOrientation(camera.sensorOrientation, deviceDegrees, camera.frontFacing)
        _state.update { it.copy(capturing = true, message = null) }
        val needsPrecapture = camera.hasFlash && !s.settings.manualExposure &&
            (s.settings.flash == FlashMode.AUTO || s.settings.flash == FlashMode.ON)
        if (needsPrecapture) runPrecapture() else takeStill()
    }

    fun release() {
        handler.post {
            resumed = false
            close()
            thread.quitSafely()
        }
    }

    private fun post(block: () -> Unit) {
        handler.post {
            try {
                block()
            } catch (e: Exception) {
                fail("Camera error: ${e.message}")
            }
        }
    }

    private fun fail(message: String) {
        _state.update { it.copy(message = message, capturing = false) }
    }

    @SuppressLint("MissingPermission") // The UI only resumes the engine after CAMERA is granted.
    private fun open() {
        val camera = _state.value.camera ?: return
        if (!resumed || texture == null || device != null) return
        val token = ++generation
        manager.openCamera(camera.id, object : CameraDevice.StateCallback() {
            override fun onOpened(opened: CameraDevice) {
                if (token != generation) return opened.close()
                device = opened
                post { createSession(token) }
            }

            override fun onDisconnected(opened: CameraDevice) {
                opened.close()
                if (token == generation) { close(); fail("Camera disconnected") }
            }

            override fun onError(opened: CameraDevice, error: Int) {
                opened.close()
                if (token == generation) { close(); fail("Camera failed to open (code $error)") }
            }
        }, handler)
    }

    private fun createSession(token: Int) {
        val s = _state.value
        val camera = s.camera ?: return
        val opened = device ?: return
        val surfaceTexture = texture ?: return
        val jpegSize = s.settings.jpegSize ?: camera.jpegSizes.first()
        val format = if (camera.rawSize == null) OutputFormat.JPEG else s.settings.format

        val index = CameraMath.choosePreview(
            camera.previewSizes.map { it.width to it.height },
            jpegSize.width.toDouble() / jpegSize.height,
        )
        val preview = camera.previewSizes[index]
        surfaceTexture.setDefaultBufferSize(preview.width, preview.height)
        val surface = Surface(surfaceTexture).also { previewSurface = it }

        val stills = CaptureManager(
            gallery, handler, manager.getCameraCharacteristics(camera.id),
            jpegSize.takeIf { format.jpeg }, camera.rawSize.takeIf { format.raw },
        ) { error, jpeg ->
            _state.update {
                it.copy(
                    capturing = false,
                    message = error ?: "Saved to Pictures/LenscraftAI",
                    lastPhoto = jpeg ?: it.lastPhoto,
                )
            }
        }
        captureManager = stills
        _state.update { it.copy(previewSize = preview, settings = it.settings.copy(jpegSize = jpegSize, format = format)) }

        opened.createCaptureSession(
            SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                (listOf(surface) + stills.surfaces).map { OutputConfiguration(it) },
                { handler.post(it) },
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(configured: CameraCaptureSession) {
                        if (token != generation) return
                        session = configured
                        post {
                            startPreview()
                            if (_state.value.settings.focusLock) triggerFocus(CameraMetadata.CONTROL_AF_TRIGGER_START)
                            _state.update { it.copy(ready = true) }
                        }
                    }

                    override fun onConfigureFailed(failed: CameraCaptureSession) {
                        if (token == generation) fail("This resolution/format combination was rejected by the camera")
                    }
                },
            )
        )
    }

    private fun close() {
        generation++
        session?.close()
        session = null
        device?.close()
        device = null
        captureManager?.close()
        captureManager = null
        previewSurface?.release()
        previewSurface = null
        precaptureDeadline = 0
        _state.update { it.copy(ready = false, capturing = false) }
    }

    private fun builder(template: Int): CaptureRequest.Builder? {
        val opened = device ?: return null
        val surface = previewSurface ?: return null
        return opened.createCaptureRequest(template).apply {
            if (template == CameraDevice.TEMPLATE_PREVIEW) addTarget(surface)
            apply(this, still = template == CameraDevice.TEMPLATE_STILL_CAPTURE)
        }
    }

    private fun apply(request: CaptureRequest.Builder, still: Boolean) {
        val camera = _state.value.camera ?: return
        val s = _state.value.settings
        request.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)

        if (s.manualExposure && camera.manualExposure) {
            // Cap preview exposure so the viewfinder stays responsive; stills use the full value.
            val exposure = if (still) s.exposureNanos else minOf(s.exposureNanos, 100_000_000L)
            request.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            request.set(CaptureRequest.SENSOR_SENSITIVITY, s.iso)
            request.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
            val flash = when {
                s.flash == FlashMode.TORCH -> CameraMetadata.FLASH_MODE_TORCH
                s.flash == FlashMode.ON && still -> CameraMetadata.FLASH_MODE_SINGLE
                else -> CameraMetadata.FLASH_MODE_OFF
            }
            request.set(CaptureRequest.FLASH_MODE, flash)
        } else {
            val aeMode = when {
                camera.hasFlash && s.flash == FlashMode.AUTO -> CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                camera.hasFlash && s.flash == FlashMode.ON -> CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                else -> CameraMetadata.CONTROL_AE_MODE_ON
            }
            request.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            request.set(
                CaptureRequest.FLASH_MODE,
                if (s.flash == FlashMode.TORCH) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF,
            )
            request.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, s.evSteps)
            if (camera.aeLockAvailable) request.set(CaptureRequest.CONTROL_AE_LOCK, s.aeLock)
        }

        val afMode = when {
            s.manualFocus && camera.manualFocus -> CameraMetadata.CONTROL_AF_MODE_OFF
            s.focusLock && camera.focusLock -> CameraMetadata.CONTROL_AF_MODE_AUTO
            CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in camera.afModes ->
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            else -> CameraMetadata.CONTROL_AF_MODE_OFF
        }
        request.set(CaptureRequest.CONTROL_AF_MODE, afMode)
        if (s.manualFocus && camera.manualFocus) request.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focusDiopters)

        if (s.awbMode in camera.awbModes) request.set(CaptureRequest.CONTROL_AWB_MODE, s.awbMode)
        if (camera.awbLockAvailable) request.set(CaptureRequest.CONTROL_AWB_LOCK, s.awbLock)

        if (camera.usesZoomRatio && android.os.Build.VERSION.SDK_INT >= 30) {
            request.set(CaptureRequest.CONTROL_ZOOM_RATIO, s.zoom)
        } else {
            val a = camera.activeArray
            val c = CameraMath.zoomCrop(a.width(), a.height(), s.zoom)
            request.set(CaptureRequest.SCALER_CROP_REGION, Rect(c[0], c[1], c[2], c[3]))
        }
    }

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        private var lastPublish = 0L

        override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (s !== session) return
            checkPrecapture(result)
            val now = SystemClock.elapsedRealtime()
            if (now - lastPublish < 250) return
            lastPublish = now
            val metadata = FrameMetadata(
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0,
                exposureNanos = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0,
                focusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f,
                aperture = result.get(CaptureResult.LENS_APERTURE) ?: 0f,
                focalLengthMm = result.get(CaptureResult.LENS_FOCAL_LENGTH) ?: 0f,
            )
            _state.update { it.copy(metadata = metadata) }
        }
    }

    private fun startPreview() {
        val active = session ?: return
        val request = builder(CameraDevice.TEMPLATE_PREVIEW) ?: return
        active.setRepeatingRequest(request.build(), previewCallback, handler)
    }

    private fun triggerFocus(trigger: Int) {
        val request = builder(CameraDevice.TEMPLATE_PREVIEW) ?: return
        request.set(CaptureRequest.CONTROL_AF_TRIGGER, trigger)
        session?.capture(request.build(), previewCallback, handler)
    }

    private fun runPrecapture() {
        val request = builder(CameraDevice.TEMPLATE_PREVIEW) ?: return fail("Camera not ready")
        request.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START)
        precaptureSeen = false
        precaptureDeadline = SystemClock.elapsedRealtime() + 2500
        session?.capture(request.build(), previewCallback, handler)
        // Shoot anyway if the device never reports a finished metering sequence.
        val token = generation
        handler.postDelayed({
            if (token == generation && precaptureDeadline != 0L) post { precaptureDeadline = 0; takeStill() }
        }, 2600)
    }

    private fun checkPrecapture(result: TotalCaptureResult) {
        if (precaptureDeadline == 0L) return
        val ae = result.get(CaptureResult.CONTROL_AE_STATE)
        if (ae == CameraMetadata.CONTROL_AE_STATE_PRECAPTURE) {
            precaptureSeen = true
        } else if (precaptureSeen) {
            precaptureDeadline = 0
            post { takeStill() }
        }
    }

    private fun takeStill() {
        val active = session
        val stills = captureManager
        val request = builder(CameraDevice.TEMPLATE_STILL_CAPTURE)
        if (active == null || stills == null || request == null) return fail("Camera not ready")
        stills.surfaces.forEach { request.addTarget(it) }
        request.set(CaptureRequest.JPEG_ORIENTATION, pendingOrientation)
        request.set(CaptureRequest.JPEG_QUALITY, 100.toByte())
        stills.begin(pendingOrientation)
        active.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                stills.onResult(result)
                if (_state.value.settings.flash != FlashMode.OFF) post { startPreview() }
            }

            override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, failure: CaptureFailure) {
                stills.fail("Capture failed (reason ${failure.reason})")
            }
        }, handler)
    }
}
