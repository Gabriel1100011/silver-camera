package com.silver.camera.model

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure math for film grain amount and grain size mapping across UI, preview, and full-res export.
 */
object GrainMath {

    fun amountToShaderStrength(amount: Float): Float {
        return amount.coerceIn(0f, 1f) * 0.18f
    }

    fun sizeToGrainGrid(size: Float): Float {
        val clamped = size.coerceIn(0f, 1f).toDouble()
        return (2100.0 * (520.0 / 2100.0).pow(clamped)).toFloat()
    }

    fun defaultAmountFor(stock: FilmStock): Float = when (stock) {
        FilmStock.COLOR_200 -> 0.25f
        FilmStock.COLOR_NIGHT_800T -> 0.46f
        FilmStock.PAN_400 -> 0.53f
    }

    fun defaultSizeFor(stock: FilmStock): Float = when (stock) {
        FilmStock.COLOR_200 -> 0.10f
        FilmStock.COLOR_NIGHT_800T -> 0.30f
        FilmStock.PAN_400 -> 0.35f
    }

    fun formatPercent(value: Float): String {
        return "${(value.coerceIn(0f, 1f) * 100f).roundToInt()}"
    }
}
