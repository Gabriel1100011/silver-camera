package com.silver.camera.model

import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class HdrMode {
    OFF,
    ON,
}

enum class CaptureFormat(val shortLabel: String) {
    JPEG("JPG"),
    DNG("DNG"),
    DNG_PLUS_JPEG("RAW+JPG");

    fun next(): CaptureFormat = when (this) {
        JPEG -> DNG
        DNG -> DNG_PLUS_JPEG
        DNG_PLUS_JPEG -> JPEG
    }
}

data class BracketExposure(
    val targetEvOffset: Float,
    val exposureTimeNs: Long,
    val iso: Int,
)

object HdrBracketMath {

    val BRACKET_EV_OFFSETS = floatArrayOf(-2.0f, 0.0f, 1.5f)

    fun computeBrackets(
        baseExposureNs: Long,
        baseIso: Int,
        exposureMinNs: Long,
        exposureMaxNs: Long,
        isoMin: Int,
        isoMax: Int,
    ): List<BracketExposure> {
        val safeMinExp = exposureMinNs.coerceAtLeast(1_000L)
        val safeMaxExp = exposureMaxNs.coerceAtLeast(safeMinExp)
        val safeMinIso = isoMin.coerceAtLeast(1)
        val safeMaxIso = isoMax.coerceAtLeast(safeMinIso)

        val clampedBaseExp = baseExposureNs.coerceIn(safeMinExp, safeMaxExp)
        val clampedBaseIso = baseIso.coerceIn(safeMinIso, safeMaxIso)

        return BRACKET_EV_OFFSETS.map { evOffset ->
            val targetFactor = 2.0.pow(evOffset.toDouble())
            val idealExp = clampedBaseExp.toDouble() * targetFactor
            val chosenExp = idealExp.roundToLong().coerceIn(safeMinExp, safeMaxExp)

            // If exposure time hit a sensor clamp, absorb remaining EV into ISO
            val remainingFactor = idealExp / chosenExp.toDouble().coerceAtLeast(1.0)
            val chosenIso = (clampedBaseIso.toDouble() * remainingFactor)
                .roundToInt()
                .coerceIn(safeMinIso, safeMaxIso)

            BracketExposure(
                targetEvOffset = evOffset,
                exposureTimeNs = chosenExp,
                iso = chosenIso,
            )
        }
    }

    fun computeActualExposureRatio(
        frameExpNs: Long,
        frameIso: Int,
        anchorExpNs: Long,
        anchorIso: Int,
    ): Float {
        val anchorProduct = (anchorExpNs.toDouble() * anchorIso.toDouble()).coerceAtLeast(1.0)
        val frameProduct = (frameExpNs.toDouble() * frameIso.toDouble()).coerceAtLeast(1.0)
        return (frameProduct / anchorProduct).toFloat().coerceIn(0.05f, 20.0f)
    }

    fun resolveEffectiveCaptureFormat(
        requested: CaptureFormat,
        supportsRaw: Boolean,
    ): CaptureFormat = if (supportsRaw) requested else CaptureFormat.JPEG

    fun canEnableHdr(
        flashMode: FlashMode,
        supportsManualSensor: Boolean,
    ): Boolean = supportsManualSensor && flashMode != FlashMode.ON

    fun isHdrCaptureActive(
        hdrMode: HdrMode,
        flashMode: FlashMode,
        supportsManualSensor: Boolean,
        effectiveFormat: CaptureFormat,
    ): Boolean = hdrMode == HdrMode.ON &&
        canEnableHdr(flashMode, supportsManualSensor) &&
        effectiveFormat != CaptureFormat.DNG
}
