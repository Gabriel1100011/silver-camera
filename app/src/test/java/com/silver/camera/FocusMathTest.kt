package com.silver.camera

import com.silver.camera.model.FocusMath
import com.silver.camera.model.FocusMode
import org.junit.Assert.assertEquals
import org.junit.Test

class FocusMathTest {

    @Test
    fun `slider and diopters round-trip accurately from macro to infinity`() {
        val maxDiopters = 10.0f // 10cm macro
        assertEquals(maxDiopters, FocusMath.sliderToDiopters(0f, maxDiopters), 0.001f)
        assertEquals(0f, FocusMath.sliderToDiopters(1f, maxDiopters), 0.001f)

        val midPos = 0.5f
        val d = FocusMath.sliderToDiopters(midPos, maxDiopters)
        assertEquals(midPos, FocusMath.dioptersToSlider(d, maxDiopters), 0.001f)
    }

    @Test
    fun `focus distance formats infinity, meters, and centimeters`() {
        assertEquals("∞", FocusMath.formatFocusDistance(0.0f))
        assertEquals("∞", FocusMath.formatFocusDistance(0.05f))
        assertEquals("1.0m", FocusMath.formatFocusDistance(1.0f))
        assertEquals("2.0m", FocusMath.formatFocusDistance(0.5f))
        assertEquals("25cm", FocusMath.formatFocusDistance(4.0f))
    }

    @Test
    fun `effective focus mode falls back cleanly when lens lacks capability`() {
        assertEquals(
            FocusMode.AF_C,
            FocusMath.resolveEffectiveFocusMode(
                requested = FocusMode.MANUAL,
                supportsManualFocus = false,
                supportsFaceDetect = true,
            ),
        )
        assertEquals(
            FocusMode.AF_C,
            FocusMath.resolveEffectiveFocusMode(
                requested = FocusMode.FACE,
                supportsManualFocus = true,
                supportsFaceDetect = false,
            ),
        )
        assertEquals(
            FocusMode.MANUAL,
            FocusMath.resolveEffectiveFocusMode(
                requested = FocusMode.MANUAL,
                supportsManualFocus = true,
                supportsFaceDetect = false,
            ),
        )
    }
}
