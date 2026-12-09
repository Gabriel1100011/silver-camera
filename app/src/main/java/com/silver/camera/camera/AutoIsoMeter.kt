package com.silver.camera.camera

import com.silver.camera.model.ExposureLimitState
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure closed-loop Auto-ISO metering controller for Shutter Speed Priority mode.
 * Samples pre-shader raw YUV luminance so film color/B&W filters never skew exposure.
 */
object AutoIsoMeter {

    data class MeteringResult(
        val nextIso: Int,
        val limitState: ExposureLimitState,
        val measuredLuma: Float,
    )

    /**
     * Computes a flicker-free initial ISO when switching from Auto to Shutter Priority.
     */
    fun seedIsoFromAuto(
        lastAutoExposureNs: Long,
        lastAutoIso: Int,
        targetShutterNs: Long,
        evCompensation: Float,
        isoRange: IntRange,
    ): Int {
        if (lastAutoExposureNs <= 0L || lastAutoIso <= 0 || targetShutterNs <= 0L) {
            return 200.coerceIn(isoRange.first, isoRange.last)
        }
        val evScale = 2.0.pow(evCompensation.toDouble())
        val estimated = (lastAutoIso.toDouble() * lastAutoExposureNs.toDouble() / targetShutterNs.toDouble()) * evScale
        return estimated.roundToInt().coerceIn(isoRange.first, isoRange.last)
    }

    /**
     * Updates ISO with damped proportional feedback toward 18% middle-gray * 2^evCompensation.
     */
    fun computeNextIso(
        measuredLinearLuma: Float,
        currentIso: Int,
        evCompensation: Float,
        isoRange: IntRange,
    ): MeteringResult {
        val targetLuma = (0.18f * 2f.pow(evCompensation)).coerceIn(0.02f, 0.80f)
        val safeLuma = measuredLinearLuma.coerceAtLeast(0.002f)
        val ratio = targetLuma / safeLuma

        if (abs(ratio - 1f) < 0.06f) {
            val clamped = currentIso.coerceIn(isoRange.first, isoRange.last)
            return MeteringResult(
                nextIso = clamped,
                limitState = ExposureLimitState.OPTIMAL,
                measuredLuma = safeLuma,
            )
        }

        val dampedIso = (currentIso * ratio.pow(0.45f))
            .roundToInt()
            .coerceIn(isoRange.first, isoRange.last)

        val limitState = when {
            dampedIso >= isoRange.last && safeLuma < targetLuma * 0.72f ->
                ExposureLimitState.UNDEREXPOSED
            dampedIso <= isoRange.first && safeLuma > targetLuma * 1.38f ->
                ExposureLimitState.OVEREXPOSED
            else -> ExposureLimitState.OPTIMAL
        }

        return MeteringResult(
            nextIso = dampedIso,
            limitState = limitState,
            measuredLuma = safeLuma,
        )
    }

    /**
     * Computes center/focus-weighted linear luminance from a YUV_420_888 Y-plane buffer.
     */
    fun sampleWeightedLinearLuma(
        yPlane: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        focusX: Float = 0.5f,
        focusY: Float = 0.5f,
    ): Float {
        if (width <= 0 || height <= 0 || yPlane.isEmpty()) return 0.18f
        val cols = 16
        val rows = 12
        var weightedSum = 0.0
        var weightTotal = 0.0

        for (r in 0 until rows) {
            val ny = (r + 0.5f) / rows
            val py = (ny * (height - 1)).roundToInt().coerceIn(0, height - 1)
            val dy = ny - focusY
            for (c in 0 until cols) {
                val nx = (c + 0.5f) / cols
                val px = (nx * (width - 1)).roundToInt().coerceIn(0, width - 1)
                val idx = py * rowStride + px
                if (idx !in yPlane.indices) continue

                val yByte = yPlane[idx].toInt() and 0xFF
                val srgb = yByte / 255.0
                val linear = srgb.pow(2.2)

                val dx = nx - focusX
                val distSq = dx * dx + dy * dy
                val weight = exp(-distSq / 0.18)

                weightedSum += linear * weight
                weightTotal += weight
            }
        }

        return if (weightTotal > 0.0) (weightedSum / weightTotal).toFloat() else 0.18f
    }
}
