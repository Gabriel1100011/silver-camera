package com.silver.camera

import com.silver.camera.camera.AutoIsoMeter
import com.silver.camera.model.ExposureLimitState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoIsoMeterTest {

    private val isoRange = 50..3200

    @Test
    fun `seedIsoFromAuto maintains equivalent exposure when switching to shutter priority`() {
        // Auto was 1/60s at ISO 200; switching to 1/240s (4x faster) should seed ~800 ISO
        val seeded = AutoIsoMeter.seedIsoFromAuto(
            lastAutoExposureNs = 16_000_000L,
            lastAutoIso = 200,
            targetShutterNs = 4_000_000L,
            evCompensation = 0f,
            isoRange = isoRange,
        )
        assertEquals(800, seeded)
    }

    @Test
    fun `computeNextIso increases ISO in dark scene and decreases in bright scene`() {
        val dark = AutoIsoMeter.computeNextIso(
            measuredLinearLuma = 0.045f,
            currentIso = 200,
            evCompensation = 0f,
            isoRange = isoRange,
        )
        assertTrue(dark.nextIso > 200)
        assertEquals(ExposureLimitState.OPTIMAL, dark.limitState)

        val bright = AutoIsoMeter.computeNextIso(
            measuredLinearLuma = 0.72f,
            currentIso = 800,
            evCompensation = 0f,
            isoRange = isoRange,
        )
        assertTrue(bright.nextIso < 800)
        assertEquals(ExposureLimitState.OPTIMAL, bright.limitState)
    }

    @Test
    fun `deadband keeps ISO stable near 18 percent gray`() {
        val res = AutoIsoMeter.computeNextIso(
            measuredLinearLuma = 0.175f,
            currentIso = 400,
            evCompensation = 0f,
            isoRange = isoRange,
        )
        assertEquals(400, res.nextIso)
    }

    @Test
    fun `ev compensation shifts target luminance appropriately`() {
        val plusOneEv = AutoIsoMeter.computeNextIso(
            measuredLinearLuma = 0.18f,
            currentIso = 400,
            evCompensation = 1.0f,
            isoRange = isoRange,
        )
        val minusOneEv = AutoIsoMeter.computeNextIso(
            measuredLinearLuma = 0.18f,
            currentIso = 400,
            evCompensation = -1.0f,
            isoRange = isoRange,
        )
        assertTrue(plusOneEv.nextIso > 400)
        assertTrue(minusOneEv.nextIso < 400)
    }

    @Test
    fun `flags underexposed and overexposed at sensor ISO bounds`() {
        val under = AutoIsoMeter.computeNextIso(
            measuredLinearLuma = 0.01f,
            currentIso = 3200,
            evCompensation = 0f,
            isoRange = isoRange,
        )
        assertEquals(3200, under.nextIso)
        assertEquals(ExposureLimitState.UNDEREXPOSED, under.limitState)

        val over = AutoIsoMeter.computeNextIso(
            measuredLinearLuma = 0.90f,
            currentIso = 50,
            evCompensation = 0f,
            isoRange = isoRange,
        )
        assertEquals(50, over.nextIso)
        assertEquals(ExposureLimitState.OVEREXPOSED, over.limitState)
    }

    @Test
    fun `sampleWeightedLinearLuma computes linearized Y plane average`() {
        val w = 32
        val h = 24
        val yMidGray = ByteArray(w * h) { 118.toByte() } // ~18% linear gray
        val luma = AutoIsoMeter.sampleWeightedLinearLuma(yMidGray, w, h, w)
        assertTrue(luma in 0.14f..0.22f)
    }
}
