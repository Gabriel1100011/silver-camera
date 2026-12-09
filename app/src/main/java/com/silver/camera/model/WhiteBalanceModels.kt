package com.silver.camera.model

import kotlin.math.roundToInt

/**
 * White balance modes:
 * - FILM: hardware-locked to the active film stock's calibrated color temperature (5500K / 3200K)
 * - AUTO: Android hardware auto white balance
 * - CUSTOM: Daylight hardware anchor + continuous Kelvin temperature shift (2500K..8500K)
 */
enum class WhiteBalanceMode {
    FILM,
    AUTO,
    CUSTOM,
}

object WhiteBalanceMath {
    const val MIN_KELVIN = 2500
    const val MAX_KELVIN = 8500
    const val STEP_KELVIN = 100
    const val DAYLIGHT_ANCHOR_KELVIN = 5500

    val PRESET_KELVINS = listOf(3200, 4300, 5500, 6500, 7500)

    fun snapKelvin(rawKelvin: Float): Int {
        val snapped = (rawKelvin / STEP_KELVIN).roundToInt() * STEP_KELVIN
        return snapped.coerceIn(MIN_KELVIN, MAX_KELVIN)
    }

    fun kelvinToShaderShift(
        kelvin: Int,
        anchorKelvin: Int = DAYLIGHT_ANCHOR_KELVIN,
    ): Float {
        return ((kelvin - anchorKelvin) / 2300f).coerceIn(-1.35f, 1.35f)
    }

    fun formatKelvin(kelvin: Int): String = "${kelvin}K"
}
