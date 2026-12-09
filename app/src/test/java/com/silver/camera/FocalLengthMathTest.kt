package com.silver.camera

import com.silver.camera.model.FocalLengthMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocalLengthMathTest {

    @Test
    fun `computeBase35mmEquivalent returns 24mm fallback on invalid metadata`() {
        assertEquals(24.0f, FocalLengthMath.computeBase35mmEquivalent(0f, 6.4f, 4.8f), 0.01f)
        assertEquals(24.0f, FocalLengthMath.computeBase35mmEquivalent(5.5f, 0f, 4.8f), 0.01f)
        assertEquals(24.0f, FocalLengthMath.computeBase35mmEquivalent(5.5f, 6.4f, -1f), 0.01f)
    }

    @Test
    fun `computeBase35mmEquivalent calibrates from physical focal length and sensor diagonal`() {
        // 1/1.7" sensor ~ 7.6mm x 5.7mm (diag ~9.5mm), 5.4mm physical -> ~24.6mm
        val eq = FocalLengthMath.computeBase35mmEquivalent(
            physicalFocalLengthMm = 5.4f,
            sensorWidthMm = 7.6f,
            sensorHeightMm = 5.7f,
        )
        assertTrue(eq in 23.5f..26.0f)
    }

    @Test
    fun `zoomRatio and focalLengthMm round-trip accurately`() {
        val base = 24.0f
        val ratio = FocalLengthMath.focalLengthMmToZoomRatio(
            focalLengthMm = 50.0f,
            base35mm = base,
            minZoomRatio = 0.5f,
            maxZoomRatio = 10.0f,
        )
        val roundTrip = FocalLengthMath.zoomRatioToFocalLengthMm(ratio, base)
        assertEquals(50.0f, roundTrip, 0.01f)
    }

    @Test
    fun `focalLengthRangeMm caps upper bound at 200mm`() {
        val range = FocalLengthMath.focalLengthRangeMm(
            base35mm = 24.0f,
            minZoomRatio = 0.5f,
            maxZoomRatio = 20.0f,
        )
        assertEquals(12.0f, range.start, 0.01f)
        assertEquals(200.0f, range.endInclusive, 0.01f)
    }

    @Test
    fun `availablePrimeStops filters to active hardware range`() {
        val primes = FocalLengthMath.availablePrimeStops(14.0f..85.0f)
        assertEquals(listOf(14, 16, 24, 28, 35, 50, 85), primes)
    }

    @Test
    fun `applyPrimeMagneticDetent snaps within radius and preserves outside`() {
        val primes = listOf(24, 35, 50, 85)
        assertEquals(35.0f, FocalLengthMath.applyPrimeMagneticDetent(35.4f, primes, 0.75f), 0.01f)
        assertEquals(42.0f, FocalLengthMath.applyPrimeMagneticDetent(42.0f, primes, 0.75f), 0.01f)
        assertTrue(FocalLengthMath.isOnPrimeStop(50.2f, primes))
        assertFalse(FocalLengthMath.isOnPrimeStop(44.0f, primes))
    }
}
