package com.lenscraft.ai.portrait.core

/** Per-pixel class probabilities for a photograph, all the same size. */
class Segmentation(val person: Plane, val hair: Plane, val face: Plane)

/** Replaceable model interfaces. Input is packed ARGB pixels. */
interface SubjectSegmentationEngine {
    fun segment(pixels: IntArray, width: Int, height: Int): Segmentation
}

interface DepthEstimationEngine {
    /** Relative inverse depth (larger is nearer) at the model's own resolution. */
    fun estimate(pixels: IntArray, width: Int, height: Int): Plane
}
