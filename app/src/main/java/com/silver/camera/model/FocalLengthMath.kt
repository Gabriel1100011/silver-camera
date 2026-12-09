package com.silver.camera.model

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure 35mm-equivalent focal length calibration, zoom mapping, and magnetic prime detent math.
 */
object FocalLengthMath {
    const val FULL_FRAME_DIAGONAL_MM = 43.266615f
    const val DEFAULT_BASE_35MM = 24.0f
    const val MAX_ERGONOMIC_MM = 200.0f

    val CLASSIC_PRIMES_MM = listOf(14, 16, 24, 28, 35, 50, 85, 135, 200)

    /**
     * Derives the 1.0x 35mm-equivalent focal length from physical lens & sensor metadata.
     * Falls back to 24mm when metadata is missing or invalid.
     */
    fun computeBase35mmEquivalent(
        physicalFocalLengthMm: Float,
        sensorWidthMm: Float,
        sensorHeightMm: Float,
    ): Float {
        if (physicalFocalLengthMm <= 0.1f || sensorWidthMm <= 0.1f || sensorHeightMm <= 0.1f) {
            return DEFAULT_BASE_35MM
        }
        val sensorDiag = hypot(sensorWidthMm, sensorHeightMm)
        if (sensorDiag <= 0.1f) return DEFAULT_BASE_35MM
        val equiv = physicalFocalLengthMm * (FULL_FRAME_DIAGONAL_MM / sensorDiag)
        return equiv.coerceIn(16.0f, 40.0f)
    }

    fun focalLengthRangeMm(
        base35mm: Float,
        minZoomRatio: Float,
        maxZoomRatio: Float,
    ): ClosedFloatingPointRange<Float> {
        val safeBase = base35mm.coerceAtLeast(10f)
        val safeMin = minZoomRatio.coerceAtLeast(0.1f)
        val safeMax = maxZoomRatio.coerceAtLeast(safeMin)
        val minMm = (safeBase * safeMin).coerceAtLeast(12f)
        val maxMm = min(safeBase * safeMax, MAX_ERGONOMIC_MM).coerceAtLeast(minMm + 1f)
        return minMm..maxMm
    }

    fun zoomRatioToFocalLengthMm(
        zoomRatio: Float,
        base35mm: Float,
    ): Float = (zoomRatio * base35mm).coerceAtLeast(10f)

    fun focalLengthMmToZoomRatio(
        focalLengthMm: Float,
        base35mm: Float,
        minZoomRatio: Float,
        maxZoomRatio: Float,
    ): Float {
        val safeBase = base35mm.coerceAtLeast(10f)
        return (focalLengthMm / safeBase).coerceIn(minZoomRatio, maxZoomRatio)
    }

    fun availablePrimeStops(rangeMm: ClosedFloatingPointRange<Float>): List<Int> {
        return CLASSIC_PRIMES_MM.filter { prime ->
            prime.toFloat() in (rangeMm.start - 0.5f)..(rangeMm.endInclusive + 0.5f)
        }
    }

    /**
     * Pulls raw focal length subtly toward the nearest classic prime stop within [snapRadiusMm].
     */
    fun applyPrimeMagneticDetent(
        rawMm: Float,
        primes: List<Int>,
        snapRadiusMm: Float = 0.75f,
    ): Float {
        val nearest = primes.minByOrNull { abs(it - rawMm) } ?: return rawMm
        return if (abs(nearest - rawMm) <= snapRadiusMm) nearest.toFloat() else rawMm
    }

    fun isOnPrimeStop(
        mm: Float,
        primes: List<Int>,
        toleranceMm: Float = 0.45f,
    ): Boolean = primes.any { abs(it - mm) <= toleranceMm }

    fun formatFocalLength(mm: Float): String = "${mm.roundToInt()}mm"
}
