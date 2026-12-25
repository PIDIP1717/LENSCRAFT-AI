package com.lenscraft.ai.portrait.core

enum class BokehStyle(val label: String) {
    CIRCULAR("Circular"),
    BLADES("Blades"),
    CAT_EYE("Cat-eye"),
    SWIRL("Swirly"),
    ANAMORPHIC("Anamorphic"),
}

enum class Quality(val label: String, val outputLongSide: Int, val blurLongSide: Int, val samples: Int) {
    PERFORMANCE("Performance", 2048, 800, 48),
    BALANCED("Balanced", 3072, 1200, 90),
    MAXIMUM("Maximum", 4096, 1600, 150),
}

enum class PortraitMode(val label: String) {
    NATURAL("Natural"),
    DSLR_85("DSLR 85mm"),
    STUDIO("Studio"),
    CINEMATIC("Cinematic"),
    ENVIRONMENTAL("Environmental"),
    CLOSE_UP("Close-up");

    fun settings(quality: Quality = Quality.BALANCED): PortraitSettings {
        val base = PortraitSettings(mode = this, quality = quality)
        return when (this) {
            NATURAL -> base.copy(aperture = 4f, focalMm = 50, intensity = 0.8f)
            DSLR_85 -> base.copy(aperture = 1.8f, focalMm = 85)
            STUDIO -> base.copy(aperture = 2.8f, focalMm = 85, backgroundExposure = 0.8f)
            CINEMATIC -> base.copy(aperture = 2f, focalMm = 50, style = BokehStyle.ANAMORPHIC, grade = true)
            ENVIRONMENTAL -> base.copy(aperture = 4f, focalMm = 35)
            CLOSE_UP -> base.copy(aperture = 2f, focalMm = 85, intensity = 0.9f)
        }
    }
}

data class PortraitSettings(
    val mode: PortraitMode = PortraitMode.DSLR_85,
    val aperture: Float = 1.8f,
    val focalMm: Int = 85,
    val style: BokehStyle = BokehStyle.CIRCULAR,
    val blades: Int = 7,
    val intensity: Float = 1f,
    val quality: Quality = Quality.BALANCED,
    val backgroundExposure: Float = 1f,
    val grade: Boolean = false,
    /** Focus position in normalised image coordinates; null focuses on the face. */
    val focusPoint: Pair<Float, Float>? = null,
) {
    companion object {
        val APERTURES = listOf(1.2f, 1.4f, 1.8f, 2f, 2.8f, 4f, 5.6f, 8f)
        val FOCAL_LENGTHS = listOf(24, 35, 50, 85, 135)
    }
}
