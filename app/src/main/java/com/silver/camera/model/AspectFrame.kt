package com.silver.camera.model

import kotlin.math.roundToInt

/**
 * Photographic aspect ratios supported by the viewfinder and exported JPEGs.
 */
enum class AspectFrame(
    val label: String,
    val longSide: Float,
    val shortSide: Float,
) {
    RATIO_3_2("3:2", 3f, 2f),
    RATIO_4_3("4:3", 4f, 3f),
    RATIO_4_5("4:5", 5f, 4f),
    RATIO_1_1("1:1", 1f, 1f),
    XPAN("XPAN", 65f, 24f);

    /**
     * Aspect ratio (width / height) when held vertically in portrait orientation.
     */
    val portraitAspectRatio: Float
        get() = shortSide / longSide
}

/**
 * Normalized [0..1] rectangle inside the upright 3:4 camera stream.
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * Integer pixel crop rectangle inside an upright camera frame.
 */
data class PixelCropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

/**
 * Pure aspect-ratio crop math shared between the live GL viewfinder, Compose overlay,
 * and full-resolution photo exporter.
 */
object AspectCropMath {

    /**
     * Computes a centered normalized [0..1] crop rect for [frame] inside an upright
     * portrait source frame whose width/height ratio is [sourceAspectRatio] (typically 0.75f).
     */
    fun computeNormalizedCropRect(
        sourceAspectRatio: Float,
        frame: AspectFrame,
    ): NormalizedRect {
        val safeSourceAspect = sourceAspectRatio.coerceAtLeast(0.01f)
        val targetAspect = frame.portraitAspectRatio

        return if (targetAspect < safeSourceAspect) {
            // Target is narrower/taller than source (e.g., 24:65 XPan or 2:3 inside 3:4):
            // fill full height, crop width symmetrically.
            val normWidth = (targetAspect / safeSourceAspect).coerceIn(0.01f, 1f)
            val marginX = (1f - normWidth) * 0.5f
            NormalizedRect(
                left = marginX,
                top = 0f,
                right = 1f - marginX,
                bottom = 1f,
            )
        } else {
            // Target is wider/squarer than source (e.g., 1:1 or 4:5 inside 3:4):
            // fill full width, crop height symmetrically.
            val normHeight = (safeSourceAspect / targetAspect).coerceIn(0.01f, 1f)
            val marginY = (1f - normHeight) * 0.5f
            NormalizedRect(
                left = 0f,
                top = marginY,
                right = 1f,
                bottom = 1f - marginY,
            )
        }
    }

    /**
     * Computes integer pixel crop bounds inside an upright portrait source bitmap.
     */
    fun computePixelCropRect(
        sourceWidth: Int,
        sourceHeight: Int,
        frame: AspectFrame,
    ): PixelCropRect {
        val safeWidth = sourceWidth.coerceAtLeast(2)
        val safeHeight = sourceHeight.coerceAtLeast(2)
        val norm = computeNormalizedCropRect(
            sourceAspectRatio = safeWidth.toFloat() / safeHeight.toFloat(),
            frame = frame,
        )
        val left = (norm.left * safeWidth).roundToInt().coerceIn(0, safeWidth - 2)
        val top = (norm.top * safeHeight).roundToInt().coerceIn(0, safeHeight - 2)
        val cropW = (norm.width * safeWidth).roundToInt().coerceIn(2, safeWidth - left)
        val cropH = (norm.height * safeHeight).roundToInt().coerceIn(2, safeHeight - top)
        return PixelCropRect(left = left, top = top, width = cropW, height = cropH)
    }

    /**
     * Returns final exported (width, height) after applying physical device hold orientation.
     * Holding horizontally (90° or 270°) swaps width/height so e.g. 24:65 becomes 65:24 wide XPan.
     */
    fun computeFinalExportDimensions(
        croppedWidth: Int,
        croppedHeight: Int,
        deviceRotationDegrees: Int,
    ): Pair<Int, Int> {
        val normalized = ((deviceRotationDegrees % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) {
            croppedHeight to croppedWidth
        } else {
            croppedWidth to croppedHeight
        }
    }

    /**
     * Computes the centered maximal [0..1] display rectangle inside a screen of [screenAspectRatio]
     * so every [AspectFrame] expands to touch either left/right or top/bottom screen edges.
     */
    fun computeDisplayFrameRect(
        screenAspectRatio: Float,
        frame: AspectFrame,
        verticalBias: Float = 0.34f,
    ): NormalizedRect {
        val safeScreen = screenAspectRatio.coerceAtLeast(0.01f)
        val targetAspect = frame.portraitAspectRatio
        return if (targetAspect >= safeScreen) {
            val normHeight = (safeScreen / targetAspect).coerceIn(0.01f, 1f)
            val totalMarginY = 1f - normHeight
            val topMargin = totalMarginY * verticalBias.coerceIn(0f, 1f)
            NormalizedRect(
                left = 0f,
                top = topMargin,
                right = 1f,
                bottom = topMargin + normHeight,
            )
        } else {
            val normWidth = (targetAspect / safeScreen).coerceIn(0.01f, 1f)
            val marginX = (1f - normWidth) * 0.5f
            NormalizedRect(left = marginX, top = 0f, right = 1f - marginX, bottom = 1f)
        }
    }

    /**
     * Maps a normalized [0..1] tap inside the edge-fitted displayed frame back into
     * the [0..1] coordinate space of the upright [sourceAspectRatio] (3:4) camera sensor.
     */
    fun mapDisplayTapToSensorNorm(
        tapX: Float,
        tapY: Float,
        sourceAspectRatio: Float,
        frame: AspectFrame,
    ): Pair<Float, Float> {
        val crop = computeNormalizedCropRect(sourceAspectRatio, frame)
        val sx = (crop.left + tapX.coerceIn(0f, 1f) * crop.width).coerceIn(0f, 1f)
        val sy = (crop.top + tapY.coerceIn(0f, 1f) * crop.height).coerceIn(0f, 1f)
        return sx to sy
    }
}
