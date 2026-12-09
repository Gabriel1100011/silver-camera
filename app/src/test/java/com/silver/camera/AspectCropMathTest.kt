package com.silver.camera

import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.AspectFrame
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.roundToInt

class AspectCropMathTest {

    @Test
    fun `4_3 frame inside 3_4 portrait source uses full frame`() {
        val rect = AspectCropMath.computeNormalizedCropRect(0.75f, AspectFrame.RATIO_4_3)
        assertEquals(0f, rect.left, 0.001f)
        assertEquals(0f, rect.top, 0.001f)
        assertEquals(1f, rect.right, 0.001f)
        assertEquals(1f, rect.bottom, 0.001f)
    }

    @Test
    fun `1_1 and 4_5 crop height inside 3_4 portrait source`() {
        val rect11 = AspectCropMath.computePixelCropRect(3000, 4000, AspectFrame.RATIO_1_1)
        assertEquals(3000, rect11.width)
        assertEquals(3000, rect11.height)
        assertEquals(0, rect11.left)
        assertEquals(500, rect11.top)

        val rect45 = AspectCropMath.computePixelCropRect(3000, 4000, AspectFrame.RATIO_4_5)
        assertEquals(3000, rect45.width)
        assertEquals(3750, rect45.height)
    }

    @Test
    fun `3_2 and XPAN crop width inside 3_4 portrait source`() {
        val rect32 = AspectCropMath.computePixelCropRect(3000, 4000, AspectFrame.RATIO_3_2)
        assertEquals(4000, rect32.height)
        assertEquals(2667, rect32.width)

        val rectXpan = AspectCropMath.computePixelCropRect(3000, 4000, AspectFrame.XPAN)
        assertEquals(4000, rectXpan.height)
        val expectedW = (4000f * (24f / 65f)).roundToInt()
        assertEquals(expectedW, rectXpan.width)
    }

    @Test
    fun `export dimensions swap on horizontal 90 and 270 hold`() {
        // Portrait hold: tall 24:65 XPan
        val (pw, ph) = AspectCropMath.computeFinalExportDimensions(1477, 4000, 0)
        assertEquals(1477, pw)
        assertEquals(4000, ph)

        // Landscape hold (90° or 270°): wide 65:24 XPan
        val (lw90, lh90) = AspectCropMath.computeFinalExportDimensions(1477, 4000, 90)
        assertEquals(4000, lw90)
        assertEquals(1477, lh90)

        val (lw270, lh270) = AspectCropMath.computeFinalExportDimensions(1477, 4000, 270)
        assertEquals(4000, lw270)
        assertEquals(1477, lh270)
    }
}
