package com.lenscraft.ai.camera

import android.hardware.camera2.CameraMetadata
import android.util.Size

enum class FlashMode { OFF, AUTO, ON, TORCH }

enum class OutputFormat(val label: String, val jpeg: Boolean, val raw: Boolean) {
    JPEG("JPEG", true, false),
    RAW("RAW", false, true),
    RAW_JPEG("RAW+JPEG", true, true),
}

data class CameraSettings(
    val jpegSize: Size? = null,
    val format: OutputFormat = OutputFormat.JPEG,
    val manualExposure: Boolean = false,
    val iso: Int = 100,
    val exposureNanos: Long = 10_000_000,
    val evSteps: Int = 0,
    val manualFocus: Boolean = false,
    val focusDiopters: Float = 0f,
    val focusLock: Boolean = false,
    val awbMode: Int = CameraMetadata.CONTROL_AWB_MODE_AUTO,
    val aeLock: Boolean = false,
    val awbLock: Boolean = false,
    val zoom: Float = 1f,
    val flash: FlashMode = FlashMode.OFF,
)

/** Values the sensor reports for the latest preview frame. */
data class FrameMetadata(
    val iso: Int = 0,
    val exposureNanos: Long = 0,
    val focusDiopters: Float = 0f,
    val aperture: Float = 0f,
    val focalLengthMm: Float = 0f,
)
