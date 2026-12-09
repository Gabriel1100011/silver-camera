package com.silver.camera

import com.silver.camera.gl.FilmShaderSources
import com.silver.camera.model.AwbTarget
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.FilmStock
import com.silver.camera.model.ShutterSpeedTable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmStockConfigTest {

    @Test
    fun `fixed white balance targets match film stocks`() {
        assertEquals(AwbTarget.DAYLIGHT_5500K, FilmStock.COLOR_200.awbTarget)
        assertEquals(AwbTarget.TUNGSTEN_3200K, FilmStock.COLOR_NIGHT_800T.awbTarget)
        assertEquals(AwbTarget.DAYLIGHT_5500K, FilmStock.PAN_400.awbTarget)
    }

    @Test
    fun `halation is exclusive to ColorNight 800T and bw filters exclusive to Pan 400`() {
        assertEquals(0f, FilmStock.COLOR_200.halationStrength, 0.001f)
        assertTrue(FilmStock.COLOR_NIGHT_800T.halationStrength > 0.5f)
        assertEquals(0f, FilmStock.PAN_400.halationStrength, 0.001f)

        assertFalse(FilmStock.COLOR_200.supportsBwFilters)
        assertFalse(FilmStock.COLOR_NIGHT_800T.supportsBwFilters)
        assertTrue(FilmStock.PAN_400.supportsBwFilters)
    }

    @Test
    fun `all bw filter channel weights sum to 1_0 for balanced exposure`() {
        BwLightFilter.entries.forEach { filter ->
            val sum = filter.redWeight + filter.greenWeight + filter.blueWeight
            assertEquals("Filter ${filter.name} sum", 1.0f, sum, 0.001f)
        }
    }

    @Test
    fun `shutter speed table filters to device bounds and formats labels`() {
        val stops = ShutterSpeedTable.supportedStops(1_000_000L, 125_000_000L)
        assertTrue(stops.all { it.exposureTimeNs in 1_000_000L..125_000_000L })
        assertEquals("1/1000", stops.first().label)
        assertEquals("1/8", stops.last().label)
        assertEquals("1/125", ShutterSpeedTable.formatShutterSpeed(8_000_000L))
        assertEquals("1\"", ShutterSpeedTable.formatShutterSpeed(1_000_000_000L))
    }

    @Test
    fun `color 200D shader includes PV2012 curves and HSL mixer in preview and export`() {
        val previewShader = FilmShaderSources.filmCompositeFragment(
            isExternalOes = true,
            applyCropMask = true,
        )
        val exportShader = FilmShaderSources.filmCompositeFragment(
            isExternalOes = false,
            applyCropMask = false,
        )
        listOf(previewShader, exportShader).forEach { src ->
            assertTrue(src.contains("color200MasterCurve"))
            assertTrue(src.contains("color200RedCurve"))
            assertTrue(src.contains("color200GreenCurve"))
            assertTrue(src.contains("color200BlueCurve"))
            assertTrue(src.contains("applyColor200Hsl"))
            assertTrue(src.contains("lumMask"))
            assertTrue(src.contains("splitAmt"))

            val applyFn = src.substringAfter("vec3 applyColor200(vec3 lin)")
            val hslIdx = applyFn.indexOf("applyColor200Hsl")
            val redCurveIdx = applyFn.indexOf("color200RedCurve")
            assertTrue("HSL mixer must run before RGB curves", hslIdx in 0 until redCurveIdx)
        }

        val ambientSrc = FilmShaderSources.ambientExtractFragment()
        assertTrue(ambientSrc.contains("uSourceTex"))
        assertTrue(previewShader.contains("uAmbientTex"))
        assertTrue(previewShader.contains("uDisplayRect"))
        assertFalse(exportShader.contains("uAmbientTex"))
    }
}
