package com.silver.camera

import com.silver.camera.gl.FilmShaderSources
import com.silver.camera.model.FilmStock
import com.silver.camera.model.GrainMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrainMathTest {

    @Test
    fun `amountToShaderStrength maps 0 to 0 and scales monotonically`() {
        assertEquals(0f, GrainMath.amountToShaderStrength(0f), 0.0001f)
        assertEquals(0f, GrainMath.amountToShaderStrength(-0.5f), 0.0001f)
        val mid = GrainMath.amountToShaderStrength(0.5f)
        val high = GrainMath.amountToShaderStrength(1.0f)
        assertTrue(mid > 0f && high > mid)
        assertEquals(0.18f, GrainMath.amountToShaderStrength(2.0f), 0.0001f)
    }

    @Test
    fun `sizeToGrainGrid decreases grid frequency monotonically as grain size increases`() {
        val fine = GrainMath.sizeToGrainGrid(0f)
        val medium = GrainMath.sizeToGrainGrid(0.5f)
        val coarse = GrainMath.sizeToGrainGrid(1f)
        assertTrue(fine > medium && medium > coarse)
        assertEquals(2100f, fine, 1f)
        assertEquals(520f, coarse, 1f)
    }

    @Test
    fun `defaults exist for all film stocks and formatPercent rounds cleanly`() {
        FilmStock.entries.forEach { stock ->
            assertTrue(GrainMath.defaultAmountFor(stock) in 0f..1f)
            assertTrue(GrainMath.defaultSizeFor(stock) in 0f..1f)
        }
        assertEquals("65", GrainMath.formatPercent(0.65f))
    }

    @Test
    fun `composite shader includes uGrainGridSize in both preview and export`() {
        val preview = FilmShaderSources.filmCompositeFragment(isExternalOes = true, applyCropMask = true)
        val export = FilmShaderSources.filmCompositeFragment(isExternalOes = false, applyCropMask = false)
        assertTrue(preview.contains("uGrainGridSize"))
        assertTrue(export.contains("uGrainGridSize"))
    }
}
