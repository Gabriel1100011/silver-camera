package com.silver.camera

import com.silver.camera.data.DngParseException
import com.silver.camera.data.DngXmpParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class DngXmpParserTest {

    @Test
    fun `parses XMP packet embedded inside binary DNG stream`() {
        val xmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
             <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                xmlns:crs="http://ns.adobe.com/camera-raw-settings/1.0/"
                crs:Exposure2012="+0.35"
                crs:Contrast2012="-100"
                crs:SaturationAdjustmentBlue="+46"
                crs:PostCropVignetteAmount="-16"
                crs:Temperature="5500"
                crs:GrainAmount="25">
               <crs:ToneCurvePV2012>
                <rdf:Seq>
                 <rdf:li>0, 0</rdf:li>
                 <rdf:li>100, 127</rdf:li>
                 <rdf:li>255, 249</rdf:li>
                </rdf:Seq>
               </crs:ToneCurvePV2012>
              </rdf:Description>
             </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()

        // Simulate 140KB of binary TIFF/RAW bytes surrounding the XMP packet
        val header = ByteArray(90_000) { 0x42 }
        val trailer = ByteArray(50_000) { 0x11 }
        val bytes = header + xmp.toByteArray(Charsets.UTF_8) + trailer

        val recipe = DngXmpParser.parseFromStream(ByteArrayInputStream(bytes))
        assertEquals(0.35f, recipe.exposureEv, 0.001f)
        assertEquals(-100f, recipe.contrast, 0.001f)
        assertEquals(46f, recipe.hslSat[5], 0.001f) // Blue index = 5
        assertEquals(-16f, recipe.vignetteAmount, 0.001f)
        assertEquals(5500, recipe.temperatureKelvin)
        assertEquals(25f, recipe.grainAmount!!, 0.001f)
        assertEquals(3, recipe.masterCurve.size)
        assertFalse(recipe.convertToGrayscale)
        assertTrue(recipe.detectedEditBadges().containsAll(listOf("Curves", "HSL", "Tone", "Vignette", "Grain")))
    }

    @Test
    fun `parses grayscale and gray mixer recipe`() {
        val xmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
             <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
              <rdf:Description rdf:about=""
                xmlns:crs="http://ns.adobe.com/camera-raw-settings/1.0/"
                crs:ConvertToGrayscale="True"
                crs:GrayMixerRed="+35"
                crs:GrayMixerBlue="-40" />
             </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()

        val recipe = DngXmpParser.parseRecipeFromXmp(xmp)
        assertTrue(recipe.convertToGrayscale)
        assertEquals(35f, recipe.grayMixer[0], 0.001f)
        assertEquals(-40f, recipe.grayMixer[5], 0.001f)
        assertTrue(recipe.detectedEditBadges().contains("B&W"))
    }

    @Test(expected = DngParseException::class)
    fun `throws clear error when no XMP packet exists`() {
        val raw = ByteArray(8192) { 0x00 }
        DngXmpParser.parseFromStream(ByteArrayInputStream(raw))
    }

    @Test
    fun `suggests concise filter name and pill label from filename`() {
        val (name, shortLabel) = DngXmpParser.suggestFilterNames("Color_200D_Vintage.dng")
        assertEquals("Color 200D Vintage", name)
        assertEquals("C2V", shortLabel)
    }
}
