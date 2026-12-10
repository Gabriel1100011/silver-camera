package com.silver.camera.model

import kotlin.math.abs

/**
 * Pure orientation snapping with hysteresis and shortest-path UI rotation math.
 */
object OrientationRotationMath {

    /**
     * Snaps raw [0..359] accelerometer orientation into {0, 90, 180, 270}
     * with a hysteresis band around diagonals so icons never chatter.
     */
    fun resolveSnappedOrientation(
        rawSensorDegrees: Int,
        currentSnapped: Int,
        hysteresisDegrees: Int = 25,
    ): Int {
        if (rawSensorDegrees < 0) return currentSnapped
        val deg = ((rawSensorDegrees % 360) + 360) % 360
        val distToCurrent = circularDistanceDegrees(deg, currentSnapped)
        if (distToCurrent < 45 + hysteresisDegrees) {
            return currentSnapped
        }
        return when {
            deg >= 315 || deg < 45 -> 0
            deg < 135 -> 90
            deg < 225 -> 180
            else -> 270
        }
    }

    /**
     * Target rotation for individual UI icons to remain upright to the viewer.
     * When the device rotates +90° clockwise, icons rotate -90° counter-clockwise.
     */
    fun uiIconTargetRotation(snappedDeviceDegrees: Int): Int {
        return when (((snappedDeviceDegrees % 360) + 360) % 360) {
            90 -> -90
            180 -> 180
            270 -> 90
            else -> 0
        }
    }

    /**
     * Clockwise rotation in degrees needed to turn an upright portrait-frame bitmap
     * so its real-world top matches the physical hold orientation.
     */
    fun exportBitmapClockwiseRotation(snappedDeviceDegrees: Int): Int {
        return when (((snappedDeviceDegrees % 360) + 360) % 360) {
            90 -> 90
            180 -> 180
            270 -> 270
            else -> 0
        }
    }

    /**
     * Standard EXIF orientation tag (1=0°, 6=90°, 3=180°, 8=270°) for DngCreator.
     */
    fun computeDngExifOrientation(
        sensorOrientation: Int,
        deviceRotationDegrees: Int,
        isFrontFacing: Boolean,
    ): Int {
        val sign = if (isFrontFacing) -1 else 1
        val total = ((sensorOrientation + deviceRotationDegrees * sign) % 360 + 360) % 360
        return when (total) {
            90 -> 6
            180 -> 3
            270 -> 8
            else -> 1
        }
    }

    /**
     * Computes the shortest continuous rotation angle from [currentAngle] to [targetNormalizedDegrees],
     * avoiding full 270° spins across the 0° / 360° boundary.
     */
    fun shortestContinuousAngle(
        currentAngle: Float,
        targetNormalizedDegrees: Int,
    ): Float {
        var delta = (targetNormalizedDegrees - currentAngle) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return currentAngle + delta
    }

    private fun circularDistanceDegrees(a: Int, b: Int): Int {
        val diff = abs(a - b) % 360
        return if (diff > 180) 360 - diff else diff
    }
}
