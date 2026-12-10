package com.silver.camera.gl

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt

data class AlignmentShift(
    val dxNorm: Float,
    val dyNorm: Float,
)

/**
 * Exposure-invariant coarse-to-fine translation aligner using Median Threshold Bitmaps (MTB)
 * so handheld bracketed frames align cleanly without being fooled by brightness differences.
 */
object HdrFrameAligner {

    fun computeNormalizedShift(anchor: Bitmap, target: Bitmap): AlignmentShift {
        val w = anchor.width.coerceAtLeast(1)
        val h = anchor.height.coerceAtLeast(1)

        // Level 1: Coarse (~96px wide)
        val coarseW = 96.coerceAtMost(w).coerceAtLeast(16)
        val coarseH = ((coarseW.toFloat() / w.toFloat()) * h).roundToInt().coerceAtLeast(16)
        val (aCoarse, tCoarse) = sampleLumaPair(anchor, target, coarseW, coarseH)
        val (dxCoarse, dyCoarse) = estimateShift(
            anchorLuma = aCoarse,
            targetLuma = tCoarse,
            width = coarseW,
            height = coarseH,
            maxShiftPx = 6,
        )

        // Level 2: Fine (~256px wide)
        val fineW = 256.coerceAtMost(w).coerceAtLeast(32)
        val fineH = ((fineW.toFloat() / w.toFloat()) * h).roundToInt().coerceAtLeast(32)
        val scale = fineW.toFloat() / coarseW.toFloat()
        val initDx = (dxCoarse * scale).roundToInt()
        val initDy = (dyCoarse * scale).roundToInt()

        val (aFine, tFine) = sampleLumaPair(anchor, target, fineW, fineH)
        val (dxFine, dyFine) = estimateShiftAround(
            anchorLuma = aFine,
            targetLuma = tFine,
            width = fineW,
            height = fineH,
            centerDx = initDx,
            centerDy = initDy,
            radiusPx = 3,
        )

        val dxNorm = (dxFine.toFloat() / fineW.toFloat()).coerceIn(-0.04f, 0.04f)
        val dyNorm = (dyFine.toFloat() / fineH.toFloat()).coerceIn(-0.04f, 0.04f)
        return AlignmentShift(dxNorm = dxNorm, dyNorm = dyNorm)
    }

    fun estimateShift(
        anchorLuma: FloatArray,
        targetLuma: FloatArray,
        width: Int,
        height: Int,
        maxShiftPx: Int,
    ): Pair<Int, Int> = estimateShiftAround(
        anchorLuma = anchorLuma,
        targetLuma = targetLuma,
        width = width,
        height = height,
        centerDx = 0,
        centerDy = 0,
        radiusPx = maxShiftPx,
    )

    private fun estimateShiftAround(
        anchorLuma: FloatArray,
        targetLuma: FloatArray,
        width: Int,
        height: Int,
        centerDx: Int,
        centerDy: Int,
        radiusPx: Int,
    ): Pair<Int, Int> {
        val anchorMtb = toMedianBitmap(anchorLuma)
        val targetMtb = toMedianBitmap(targetLuma)

        var bestDx = centerDx
        var bestDy = centerDy
        var bestMismatch = Int.MAX_VALUE

        for (dy in (centerDy - radiusPx)..(centerDy + radiusPx)) {
            for (dx in (centerDx - radiusPx)..(centerDx + radiusPx)) {
                var mismatch = 0
                var count = 0
                val yStart = maxOf(2, -dy + 2)
                val yEnd = minOf(height - 2, height - 2 - dy)
                val xStart = maxOf(2, -dx + 2)
                val xEnd = minOf(width - 2, width - 2 - dx)
                if (xStart >= xEnd || yStart >= yEnd) continue

                for (y in yStart until yEnd) {
                    val aRow = y * width
                    val tRow = (y + dy) * width
                    for (x in xStart until xEnd) {
                        val aBit = anchorMtb[aRow + x]
                        if (aBit >= 0) {
                            val tBit = targetMtb[tRow + x + dx]
                            if (tBit >= 0 && aBit != tBit) {
                                mismatch++
                            }
                            count++
                        }
                    }
                }
                if (count > 0) {
                    val normalizedScore = (mismatch * 10000) / count
                    if (normalizedScore < bestMismatch) {
                        bestMismatch = normalizedScore
                        bestDx = dx
                        bestDy = dy
                    }
                }
            }
        }
        return bestDx to bestDy
    }

    /**
     * Converts luma into {0, 1} around the median, marking pixels within an exclusion band (-1)
     * so flat noise doesn't flip MTB bits.
     */
    private fun toMedianBitmap(luma: FloatArray): IntArray {
        if (luma.isEmpty()) return IntArray(0)
        val sorted = luma.copyOf().apply { sort() }
        val median = sorted[sorted.size / 2]
        val minVal = sorted.first()
        val maxVal = sorted.last()
        val band = (median * 0.06f).coerceAtLeast(0.006f)
        val excludedCount = luma.count { abs(it - median) < band }
        val threshold = if (excludedCount > luma.size * 0.55f) {
            0.5f * (minVal + maxVal)
        } else {
            median
        }
        val activeBand = if (threshold == median) band else ((maxVal - minVal) * 0.04f).coerceAtLeast(0.004f)
        return IntArray(luma.size) { i ->
            val v = luma[i]
            when {
                abs(v - threshold) < activeBand -> -1
                v >= threshold -> 1
                else -> 0
            }
        }
    }

    private fun sampleLumaPair(
        anchor: Bitmap,
        target: Bitmap,
        w: Int,
        h: Int,
    ): Pair<FloatArray, FloatArray> {
        val aScaled = Bitmap.createScaledBitmap(anchor, w, h, true)
        val tScaled = Bitmap.createScaledBitmap(target, w, h, true)
        val aPx = IntArray(w * h)
        val tPx = IntArray(w * h)
        aScaled.getPixels(aPx, 0, w, 0, 0, w, h)
        tScaled.getPixels(tPx, 0, w, 0, 0, w, h)
        if (aScaled !== anchor) aScaled.recycle()
        if (tScaled !== target) tScaled.recycle()

        val aLuma = FloatArray(w * h) { i -> argbToLuma(aPx[i]) }
        val tLuma = FloatArray(w * h) { i -> argbToLuma(tPx[i]) }
        return aLuma to tLuma
    }

    private fun argbToLuma(c: Int): Float {
        val r = ((c ushr 16) and 0xFF) / 255f
        val g = ((c ushr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }
}
