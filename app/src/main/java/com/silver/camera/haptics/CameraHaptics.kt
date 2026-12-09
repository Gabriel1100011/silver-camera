package com.silver.camera.haptics

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Tactile mechanical haptic feedback using Android VibrationEffect.Composition.
 */
class CameraHaptics(context: Context) {
    private val vibrator: Vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

    fun zoomMinorTick() {
        playPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.35f)
    }

    fun zoomPrimeDetent() {
        playPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.85f)
    }

    fun dialTick() {
        playPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.45f)
    }

    fun modeSwitch() {
        playPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.65f)
    }

    fun focusLock() {
        if (!vibrator.hasVibrator()) return
        if (vibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.7f, 0)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.9f, 45)
                .compose()
            vibrator.vibrate(effect)
        } else {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
        }
    }

    fun shutterPress() {
        if (!vibrator.hasVibrator()) return
        val supportsShutter = vibrator.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_CLICK,
            VibrationEffect.Composition.PRIMITIVE_THUD,
        )
        if (supportsShutter) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.95f, 0)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.65f, 18)
                .compose()
            vibrator.vibrate(effect)
        } else {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK))
        }
    }

    private fun playPrimitive(primitiveId: Int, scale: Float) {
        if (!vibrator.hasVibrator()) return
        if (vibrator.areAllPrimitivesSupported(primitiveId)) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(primitiveId, scale, 0)
                .compose()
            vibrator.vibrate(effect)
        } else {
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
    }
}
