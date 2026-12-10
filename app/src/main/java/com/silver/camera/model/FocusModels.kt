package com.silver.camera.model

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class FocusMode(val shortLabel: String, val displayName: String) {
    AF_C("AF-C", "Continuous AF"),
    AF_S("AF-S", "Single Tap AF"),
    FACE("FACE", "Face Detection AF"),
    MANUAL("MF", "Manual Focus"),
}

enum class AfLockState {
    IDLE,
    SCANNING,
    FOCUSED,
    NOT_FOCUSED,
}

object FocusMath {

    fun sliderToDiopters(sliderPos: Float, minFocusDistanceDiopters: Float): Float {
        val maxD = minFocusDistanceDiopters.coerceAtLeast(0f)
        val inv = 1f - sliderPos.coerceIn(0f, 1f)
        return maxD * inv * inv
    }

    fun dioptersToSlider(diopters: Float, minFocusDistanceDiopters: Float): Float {
        val maxD = minFocusDistanceDiopters.coerceAtLeast(0f)
        if (maxD <= 0.001f) return 1f
        val ratio = (diopters / maxD).coerceIn(0f, 1f)
        return (1f - sqrt(ratio)).coerceIn(0f, 1f)
    }

    fun formatFocusDistance(diopters: Float): String {
        if (diopters < 0.08f) return "∞"
        val meters = 1f / diopters
        return when {
            meters < 1.0f -> "${(meters * 100f).roundToInt()}cm"
            meters < 10.0f -> String.format(Locale.US, "%.1fm", meters)
            else -> "∞"
        }
    }

    fun resolveEffectiveFocusMode(
        requested: FocusMode,
        supportsManualFocus: Boolean,
        supportsFaceDetect: Boolean,
    ): FocusMode = when (requested) {
        FocusMode.MANUAL -> if (supportsManualFocus) FocusMode.MANUAL else FocusMode.AF_C
        FocusMode.FACE -> if (supportsFaceDetect) FocusMode.FACE else FocusMode.AF_C
        FocusMode.AF_C, FocusMode.AF_S -> requested
    }
}
