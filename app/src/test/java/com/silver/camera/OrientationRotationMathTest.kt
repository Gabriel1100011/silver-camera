package com.silver.camera

import com.silver.camera.model.OrientationRotationMath
import org.junit.Assert.assertEquals
import org.junit.Test

class OrientationRotationMathTest {

    @Test
    fun `hysteresis prevents chatter near 45 degree diagonal`() {
        // Starting at 0°, moving to 52° stays at 0° because 52 < 45 + 25 = 70
        assertEquals(0, OrientationRotationMath.resolveSnappedOrientation(52, 0))
        // Moving past 70° (e.g. 75°) snaps to 90°
        assertEquals(90, OrientationRotationMath.resolveSnappedOrientation(75, 0))
        // Unknown (-1) preserves current snapped angle
        assertEquals(90, OrientationRotationMath.resolveSnappedOrientation(-1, 90))
    }

    @Test
    fun `uiIconTargetRotation counter-rotates device clockwise turn`() {
        assertEquals(0, OrientationRotationMath.uiIconTargetRotation(0))
        assertEquals(-90, OrientationRotationMath.uiIconTargetRotation(90))
        assertEquals(180, OrientationRotationMath.uiIconTargetRotation(180))
        assertEquals(90, OrientationRotationMath.uiIconTargetRotation(270))
    }

    @Test
    fun `exportBitmapClockwiseRotation aligns portrait frame with physical hold`() {
        assertEquals(0, OrientationRotationMath.exportBitmapClockwiseRotation(0))
        assertEquals(90, OrientationRotationMath.exportBitmapClockwiseRotation(90))
        assertEquals(180, OrientationRotationMath.exportBitmapClockwiseRotation(180))
        assertEquals(270, OrientationRotationMath.exportBitmapClockwiseRotation(270))
    }

    @Test
    fun `shortestContinuousAngle avoids 270 degree spin across boundary`() {
        val next = OrientationRotationMath.shortestContinuousAngle(
            currentAngle = 270f,
            targetNormalizedDegrees = 0,
        )
        assertEquals(360f, next, 0.01f)

        val back = OrientationRotationMath.shortestContinuousAngle(
            currentAngle = 0f,
            targetNormalizedDegrees = 270,
        )
        assertEquals(-90f, back, 0.01f)
    }
}
