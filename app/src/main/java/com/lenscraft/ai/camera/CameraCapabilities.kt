package com.lenscraft.ai.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Range
import android.util.Size

/** What one camera actually reports. The UI only offers controls that appear here. */
data class CameraCapabilities(
    val id: String,
    val frontFacing: Boolean,
    val hardwareLevel: String,
    val sensorOrientation: Int,
    val activeArray: Rect,
    val jpegSizes: List<Size>,
    val previewSizes: List<Size>,
    val rawSize: Size?,
    val isoRange: Range<Int>?,
    val exposureRange: Range<Long>?,
    val evRange: Range<Int>,
    val evStep: Float,
    val minFocusDiopters: Float,
    val afModes: Set<Int>,
    val awbModes: List<Int>,
    val aeLockAvailable: Boolean,
    val awbLockAvailable: Boolean,
    val hasFlash: Boolean,
    val zoomRange: Range<Float>,
    val usesZoomRatio: Boolean,
    val focalLengths: List<Float>,
    val apertures: List<Float>,
    val sensorSizeMm: String,
    val depthOutput: Boolean,
) {
    val manualExposure get() = isoRange != null && exposureRange != null
    val manualFocus get() = minFocusDiopters > 0f && CameraMetadata.CONTROL_AF_MODE_OFF in afModes
    val focusLock get() = minFocusDiopters > 0f && CameraMetadata.CONTROL_AF_MODE_AUTO in afModes

    fun report(): String = buildString {
        appendLine("Camera $id (${if (frontFacing) "front" else "rear/external"}) level=$hardwareLevel")
        appendLine("  JPEG: ${jpegSizes.joinToString()}")
        appendLine("  RAW: ${rawSize ?: "not supported"}")
        appendLine("  Manual ISO: ${isoRange ?: "no"}")
        appendLine("  Manual shutter (ns): ${exposureRange ?: "no"}")
        appendLine("  EV: $evRange step $evStep")
        appendLine("  Min focus (diopters): $minFocusDiopters")
        appendLine("  AF modes: $afModes  AWB modes: $awbModes")
        appendLine("  AE lock: $aeLockAvailable  AWB lock: $awbLockAvailable  Flash: $hasFlash")
        appendLine("  Zoom: $zoomRange")
        appendLine("  Focal lengths mm: $focalLengths  Apertures: $apertures")
        appendLine("  Sensor mm: $sensorSizeMm  Depth output: $depthOutput")
    }

    companion object {
        /** Cameras this app can drive. Some phones hide physical lenses from third-party apps. */
        fun query(manager: CameraManager): List<CameraCapabilities> =
            manager.cameraIdList.mapNotNull { id -> runCatching { read(manager, id) }.getOrNull() }

        private fun read(manager: CameraManager, id: String): CameraCapabilities? {
            val c = manager.getCameraCharacteristics(id)
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet().orEmpty()
            if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in caps) return null
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return null

            val byArea = compareByDescending<Size> { it.width.toLong() * it.height }
            val jpeg = (map.getOutputSizes(ImageFormat.JPEG).orEmpty().toList() +
                map.getHighResolutionOutputSizes(ImageFormat.JPEG).orEmpty().toList())
                .distinct().sortedWith(byArea)
            val preview = map.getOutputSizes(SurfaceTexture::class.java).orEmpty().toList()
            if (jpeg.isEmpty() || preview.isEmpty()) return null

            val manual = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
            val raw = if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps) {
                map.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height }
            } else null

            val ratioRange = if (Build.VERSION.SDK_INT >= 30) {
                c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            } else null
            val maxDigital = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            val physical = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)

            return CameraCapabilities(
                id = id,
                frontFacing = c.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT,
                hardwareLevel = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                    CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                },
                sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                activeArray = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null,
                jpegSizes = jpeg,
                previewSizes = preview,
                rawSize = raw,
                isoRange = if (manual) c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) else null,
                exposureRange = if (manual) c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) else null,
                evRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0),
                evStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f,
                minFocusDiopters = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
                afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toSet().orEmpty(),
                awbModes = c.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toList().orEmpty(),
                aeLockAvailable = c.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
                awbLockAvailable = c.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true,
                hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                zoomRange = ratioRange ?: Range(1f, maxDigital),
                usesZoomRatio = ratioRange != null,
                focalLengths = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty(),
                apertures = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList().orEmpty(),
                sensorSizeMm = physical?.let { "%.2f x %.2f".format(it.width, it.height) } ?: "unknown",
                depthOutput = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT in caps,
            )
        }
    }
}
