package com.silver.camera

import com.silver.camera.gl.FilmShaderSources
import com.silver.camera.gl.HdrFrameAligner
import com.silver.camera.model.CaptureFormat
import com.silver.camera.model.FlashMode
import com.silver.camera.model.HdrBracketMath
import com.silver.camera.model.HdrMode
import com.silver.camera.model.OrientationRotationMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrAndFormatTest {

    @Test
    fun `bracket math computes -2 EV, 0 EV, +1_5 EV and clamps into sensor bounds`() {
        val brackets = HdrBracketMath.computeBrackets(
            baseExposureNs = 10_000_000L, // 1/100s
            baseIso = 200,
            exposureMinNs = 100_000L,
            exposureMaxNs = 1_000_000_000L,
            isoMin = 50,
            isoMax = 3200,
        )
        assertEquals(3, brackets.size)
        assertEquals(-2.0f, brackets[0].targetEvOffset, 0.001f)
        assertEquals(2_500_000L, brackets[0].exposureTimeNs)
        assertEquals(200, brackets[0].iso)

        assertEquals(0.0f, brackets[1].targetEvOffset, 0.001f)
        assertEquals(10_000_000L, brackets[1].exposureTimeNs)
        assertEquals(200, brackets[1].iso)

        assertEquals(1.5f, brackets[2].targetEvOffset, 0.001f)
        assertEquals(28_284_271L, brackets[2].exposureTimeNs)
        assertEquals(200, brackets[2].iso)
    }

    @Test
    fun `bracket math absorbs remaining EV into ISO when shutter hits sensor limit`() {
        val brackets = HdrBracketMath.computeBrackets(
            baseExposureNs = 500_000_000L, // 0.5s
            baseIso = 200,
            exposureMinNs = 250_000L,
            exposureMaxNs = 1_000_000_000L, // max 1.0s
            isoMin = 50,
            isoMax = 3200,
        )
        // +1.5 EV of 0.5s is ~1.414s, clamped to 1.0s -> ISO absorbs ~1.414x -> ~283
        val over = brackets[2]
        assertEquals(1_000_000_000L, over.exposureTimeNs)
        assertTrue("ISO should absorb remaining EV (>270), was ${over.iso}", over.iso in 275..290)
    }

    @Test
    fun `actual exposure ratio reflects combined shutter and ISO product`() {
        val ratio = HdrBracketMath.computeActualExposureRatio(
            frameExpNs = 2_500_000L,
            frameIso = 200,
            anchorExpNs = 10_000_000L,
            anchorIso = 200,
        )
        assertEquals(0.25f, ratio, 0.001f)
    }

    @Test
    fun `capture format cycles cleanly and falls back to JPEG when RAW unsupported`() {
        assertEquals(CaptureFormat.DNG, CaptureFormat.JPEG.next())
        assertEquals(CaptureFormat.DNG_PLUS_JPEG, CaptureFormat.DNG.next())
        assertEquals(CaptureFormat.JPEG, CaptureFormat.DNG_PLUS_JPEG.next())

        assertEquals(
            CaptureFormat.DNG_PLUS_JPEG,
            HdrBracketMath.resolveEffectiveCaptureFormat(CaptureFormat.DNG_PLUS_JPEG, supportsRaw = true),
        )
        assertEquals(
            CaptureFormat.JPEG,
            HdrBracketMath.resolveEffectiveCaptureFormat(CaptureFormat.DNG_PLUS_JPEG, supportsRaw = false),
        )
    }

    @Test
    fun `hdr is mutually exclusive with Flash ON and bypassed for DNG-only`() {
        assertTrue(HdrBracketMath.canEnableHdr(FlashMode.OFF, supportsManualSensor = true))
        assertTrue(HdrBracketMath.canEnableHdr(FlashMode.AUTO, supportsManualSensor = true))
        assertFalse(HdrBracketMath.canEnableHdr(FlashMode.ON, supportsManualSensor = true))
        assertFalse(HdrBracketMath.canEnableHdr(FlashMode.OFF, supportsManualSensor = false))

        assertTrue(
            HdrBracketMath.isHdrCaptureActive(
                hdrMode = HdrMode.ON,
                flashMode = FlashMode.OFF,
                supportsManualSensor = true,
                effectiveFormat = CaptureFormat.DNG_PLUS_JPEG,
            ),
        )
        assertFalse(
            HdrBracketMath.isHdrCaptureActive(
                hdrMode = HdrMode.ON,
                flashMode = FlashMode.OFF,
                supportsManualSensor = true,
                effectiveFormat = CaptureFormat.DNG,
            ),
        )
    }

    @Test
    fun `hdr frame aligner recovers synthetic translation despite brightness scaling`() {
        val w = 48
        val h = 48
        val anchor = FloatArray(w * h)
        val target = FloatArray(w * h)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val pattern = if ((x in 16..28 && y in 14..30) || x > 32) 0.7f else 0.15f
                anchor[y * w + x] = pattern
            }
        }
        // Shift target by (dx = +3, dy = -2) and scale brightness by 0.35x (simulating -1.5 EV)
        val trueDx = 3
        val trueDy = -2
        for (y in 0 until h) {
            for (x in 0 until w) {
                val sx = (x - trueDx).coerceIn(0, w - 1)
                val sy = (y - trueDy).coerceIn(0, h - 1)
                target[y * w + x] = anchor[sy * w + sx] * 0.35f
            }
        }

        val (estDx, estDy) = HdrFrameAligner.estimateShift(
            anchorLuma = anchor,
            targetLuma = target,
            width = w,
            height = h,
            maxShiftPx = 5,
        )
        assertEquals(trueDx, estDx)
        assertEquals(trueDy, estDy)
    }

    @Test
    fun `dng exif orientation maps sensor and device rotation cleanly`() {
        assertEquals(6, OrientationRotationMath.computeDngExifOrientation(90, 0, isFrontFacing = false))
        assertEquals(3, OrientationRotationMath.computeDngExifOrientation(90, 90, isFrontFacing = false))
        assertEquals(1, OrientationRotationMath.computeDngExifOrientation(90, 270, isFrontFacing = false))
    }

    @Test
    fun `hdr fusion and linear-input shaders compile cleanly with expected uniforms`() {
        val fusion = FilmShaderSources.hdrFusionFragment(outputLinearFloat = true)
        assertTrue(fusion.contains("uAnchorTex"))
        assertTrue(fusion.contains("uUnderTex"))
        assertTrue(fusion.contains("uOverTex"))
        assertTrue(fusion.contains("uUnderRatio"))
        assertTrue(fusion.contains("uOverRatio"))

        val halationLin = FilmShaderSources.halationExtractFragment(isExternalOes = false, isLinearInput = true)
        assertTrue(halationLin.contains("vec3 lin = max(c, 0.0);"))

        val compositeLin = FilmShaderSources.filmCompositeFragment(
            isExternalOes = false,
            applyCropMask = false,
            isLinearInput = true,
        )
        assertTrue(compositeLin.contains("hdrHighlightShoulder(lin.r)"))
        assertFalse(compositeLin.contains("lin > vec3("))
        assertTrue(compositeLin.contains("color200MasterCurve"))

        val alignCopy = FilmShaderSources.HDR_ALIGN_COPY_FRAG
        assertTrue(alignCopy.contains("uShiftUv"))

        val weightMap = FilmShaderSources.hdrWeightMapFragment()
        assertTrue(weightMap.contains("uUnderTex"))
        assertTrue(weightMap.contains("uAnchorTex"))
        assertTrue(weightMap.contains("uOverTex"))
        assertTrue(weightMap.contains("mertensScore"))

        val downsample = FilmShaderSources.PYRAMID_DOWNSAMPLE_FRAG
        assertTrue(downsample.contains("uTexelSize"))

        val collapse = FilmShaderSources.HDR_PYRAMID_COLLAPSE_FRAG
        assertTrue(collapse.contains("uIsCoarsest"))
        assertTrue(collapse.contains("uPrevReconTex"))
        assertTrue(collapse.contains("uWeightTex"))
    }
}
