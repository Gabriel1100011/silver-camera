package com.silver.camera

import com.silver.camera.model.WhiteBalanceMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteBalanceMathTest {

    @Test
    fun `snapKelvin rounds to nearest 100K and clamps to range`() {
        assertEquals(2500, WhiteBalanceMath.snapKelvin(1900f))
        assertEquals(3200, WhiteBalanceMath.snapKelvin(3240f))
        assertEquals(5500, WhiteBalanceMath.snapKelvin(5460f))
        assertEquals(8500, WhiteBalanceMath.snapKelvin(9900f))
    }

    @Test
    fun `kelvinToShaderShift is neutral at 5500K, cool below, warm above`() {
        assertEquals(0f, WhiteBalanceMath.kelvinToShaderShift(5500), 0.001f)
        assertEquals(-1.0f, WhiteBalanceMath.kelvinToShaderShift(3200), 0.01f)
        assertEquals(1.0f, WhiteBalanceMath.kelvinToShaderShift(7800), 0.01f)
        assertTrue(WhiteBalanceMath.kelvinToShaderShift(2500) < -1.0f)
        assertTrue(WhiteBalanceMath.kelvinToShaderShift(8500) > 1.0f)
    }

    @Test
    fun `formatKelvin appends K`() {
        assertEquals("4300K", WhiteBalanceMath.formatKelvin(4300))
    }
}
