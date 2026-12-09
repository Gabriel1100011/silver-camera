package com.silver.camera

import com.silver.camera.gl.DngLutGenerator
import com.silver.camera.model.CurvePoint
import com.silver.camera.model.DngDevelopRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DngLutGeneratorTest {

    @Test
    fun `neutral recipe produces 33x33x33 identity LUT`() {
        val lut = DngLutGenerator.bakeRgb8Lut(DngDevelopRecipe())
        assertEquals(DngLutGenerator.LUT_BYTE_COUNT, lut.size)
        assertEquals(107_811, lut.size)

        // Black corner (0,0,0)
        assertEquals(0, lut[0].toInt() and 0xFF)
        assertEquals(0, lut[1].toInt() and 0xFF)
        assertEquals(0, lut[2].toInt() and 0xFF)

        // White corner (32,32,32)
        val last = lut.size - 3
        assertEquals(255, lut[last].toInt() and 0xFF)
        assertEquals(255, lut[last + 1].toInt() and 0xFF)
        assertEquals(255, lut[last + 2].toInt() and 0xFF)
    }

    @Test
    fun `black neutrality holds even with lifted blue toe and strong HSL`() {
        val recipe = DngDevelopRecipe(
            exposureEv = 0.35f,
            contrast = -100f,
            hslSat = listOf(0f, 0f, -20f, -10f, 17f, 46f, 0f, 0f),
            hslLum = listOf(0f, 0f, 20f, 0f, 0f, 45f, 0f, 0f),
            redCurve = listOf(CurvePoint(0f, 0f), CurvePoint(20f / 255f, 0f), CurvePoint(1f, 1f)),
            blueCurve = listOf(CurvePoint(0f, 0f), CurvePoint(44f / 255f, 36f / 255f), CurvePoint(1f, 1f)),
        )
        val black = DngLutGenerator.evalColor(0f, 0f, 0f, recipe)
        assertEquals(0f, black[0], 0.001f)
        assertEquals(0f, black[1], 0.001f)
        assertEquals(0f, black[2], 0.001f)

        val deepShadow = DngLutGenerator.evalColor(0.02f, 0.02f, 0.02f, recipe)
        assertTrue(
            "Deep blacks must stay neutral without blue spike",
            kotlin.math.abs(deepShadow[2] - deepShadow[0]) < 0.02f,
        )
    }

    @Test
    fun `grayscale recipe outputs equal RGB channels`() {
        val recipe = DngDevelopRecipe(
            convertToGrayscale = true,
            grayMixer = listOf(30f, 10f, 0f, -10f, -20f, -35f, 0f, 0f),
        )
        val out = DngLutGenerator.evalColor(0.8f, 0.4f, 0.2f, recipe)
        assertEquals(out[0], out[1], 0.001f)
        assertEquals(out[1], out[2], 0.001f)
    }
}
