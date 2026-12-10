package com.silver.camera.gl

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.opengl.GLUtils
import androidx.exifinterface.media.ExifInterface
import com.silver.camera.camera.CapturedBracketFrame
import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.FilmStock
import com.silver.camera.model.HdrBracketMath
import com.silver.camera.model.OrientationRotationMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Headless offscreen EGL14 + OpenGL ES 3.0 photo processor.
 * Runs the exact same 4-pass [FilmShaderSources] pipeline as the live viewfinder,
 * crops to the active [AspectFrame], and rotates to match the physical hold orientation.
 */
object FilmPhotoExporter {
    private const val EGL_OPENGL_ES3_BIT = 0x0040
    private const val MAX_EXPORT_LONG_EDGE = 4096

    suspend fun processAndExport(
        jpegBytes: ByteArray,
        config: CaptureProcessConfig,
    ): ByteArray = withContext(Dispatchers.Default) {
        val workBitmap = decodeCropCapBitmap(jpegBytes, config)
        val graded = renderWithFilmShader(workBitmap, config)
        if (graded !== workBitmap) workBitmap.recycle()
        finishExportBitmap(graded, config.deviceRotationDegrees)
    }

    suspend fun processHdrAndExport(
        frames: List<CapturedBracketFrame>,
        config: CaptureProcessConfig,
    ): ByteArray = withContext(Dispatchers.Default) {
        if (frames.size < 3) {
            return@withContext processAndExport(frames.first().jpegBytes, config)
        }
        val underFrame = frames[0]
        val anchorFrame = frames[1]
        val overFrame = frames[2]

        val anchorBmp = decodeCropCapBitmap(anchorFrame.jpegBytes, config)
        val underBmp = decodeCropCapBitmap(underFrame.jpegBytes, config, targetW = anchorBmp.width, targetH = anchorBmp.height)
        val overBmp = decodeCropCapBitmap(overFrame.jpegBytes, config, targetW = anchorBmp.width, targetH = anchorBmp.height)

        val underShift = HdrFrameAligner.computeNormalizedShift(anchorBmp, underBmp)
        val overShift = HdrFrameAligner.computeNormalizedShift(anchorBmp, overBmp)
        val underRatio = HdrBracketMath.computeActualExposureRatio(
            frameExpNs = underFrame.exposureTimeNs,
            frameIso = underFrame.iso,
            anchorExpNs = anchorFrame.exposureTimeNs,
            anchorIso = anchorFrame.iso,
        )
        val overRatio = HdrBracketMath.computeActualExposureRatio(
            frameExpNs = overFrame.exposureTimeNs,
            frameIso = overFrame.iso,
            anchorExpNs = anchorFrame.exposureTimeNs,
            anchorIso = anchorFrame.iso,
        )

        val graded = renderHdrWithFilmShader(
            anchorBmp = anchorBmp,
            underBmp = underBmp,
            overBmp = overBmp,
            underShift = underShift,
            overShift = overShift,
            underRatio = underRatio,
            overRatio = overRatio,
            config = config,
        )
        anchorBmp.recycle()
        underBmp.recycle()
        overBmp.recycle()

        finishExportBitmap(graded, config.deviceRotationDegrees)
    }

    private fun decodeCropCapBitmap(
        jpegBytes: ByteArray,
        config: CaptureProcessConfig,
        targetW: Int? = null,
        targetH: Int? = null,
    ): Bitmap {
        val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
        val exifOrientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )

        val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            ?: error("Unable to decode captured JPEG bytes")

        val upright = normalizeToPortraitScreen(decoded, exifOrientation, config.isFrontFacing)
        if (upright !== decoded) decoded.recycle()

        val cropRect = AspectCropMath.computePixelCropRect(
            sourceWidth = upright.width,
            sourceHeight = upright.height,
            frame = config.aspectFrame,
        )
        val cropped = Bitmap.createBitmap(
            upright,
            cropRect.left,
            cropRect.top,
            cropRect.width,
            cropRect.height,
        )
        if (cropped !== upright) upright.recycle()

        if (targetW != null && targetH != null && (cropped.width != targetW || cropped.height != targetH)) {
            val scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
            if (scaled !== cropped) cropped.recycle()
            return scaled
        }

        val workBitmap = capLongEdge(cropped, MAX_EXPORT_LONG_EDGE)
        if (workBitmap !== cropped) cropped.recycle()
        return workBitmap
    }

    private fun finishExportBitmap(
        graded: Bitmap,
        deviceRotationDegrees: Int,
    ): ByteArray {
        val exportRotation = OrientationRotationMath.exportBitmapClockwiseRotation(
            deviceRotationDegrees,
        )
        val finalBitmap = if (exportRotation != 0) {
            val mat = Matrix().apply { postRotate(exportRotation.toFloat()) }
            val rotated = Bitmap.createBitmap(
                graded,
                0,
                0,
                graded.width,
                graded.height,
                mat,
                true,
            )
            if (rotated !== graded) graded.recycle()
            rotated
        } else {
            graded
        }

        val out = ByteArrayOutputStream(finalBitmap.width * finalBitmap.height / 4)
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        finalBitmap.recycle()
        return out.toByteArray()
    }

    private fun normalizeToPortraitScreen(
        bitmap: Bitmap,
        exifOrientation: Int,
        isFrontFacing: Boolean,
    ): Bitmap {
        val matrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }
        if (isFrontFacing) {
            matrix.postScale(-1f, 1f)
        }
        return if (!matrix.isIdentity) {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } else {
            bitmap
        }
    }

    private fun capLongEdge(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = max(bitmap.width, bitmap.height)
        if (longEdge <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / longEdge.toFloat()
        val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(2)
        val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(2)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun renderWithFilmShader(
        inputBitmap: Bitmap,
        config: CaptureProcessConfig,
    ): Bitmap {
        return runWithOffscreenEgl(inputBitmap.width, inputBitmap.height, fallback = inputBitmap) {
            var sourceTex = 0
            try {
                sourceTex = uploadBitmapTexture(inputBitmap)
                runHalationAndCompositePasses(
                    inputTex = sourceTex,
                    w = inputBitmap.width,
                    h = inputBitmap.height,
                    isLinearInput = false,
                    config = config,
                    fallback = inputBitmap,
                )
            } finally {
                if (sourceTex != 0) GLES30.glDeleteTextures(1, intArrayOf(sourceTex), 0)
            }
        }
    }

    private fun renderHdrWithFilmShader(
        anchorBmp: Bitmap,
        underBmp: Bitmap,
        overBmp: Bitmap,
        underShift: AlignmentShift,
        overShift: AlignmentShift,
        underRatio: Float,
        overRatio: Float,
        config: CaptureProcessConfig,
    ): Bitmap {
        val w = anchorBmp.width
        val h = anchorBmp.height
        return runWithOffscreenEgl(w, h, fallback = anchorBmp) {
            var anchorTex = 0
            var underTex = 0
            var overTex = 0
            var fusionProgram = 0
            var hdrFbo: FboTarget? = null
            try {
                anchorTex = uploadBitmapTexture(anchorBmp)
                underTex = uploadBitmapTexture(underBmp)
                overTex = uploadBitmapTexture(overBmp)

                val (createdFbo, isFloatFbo) = GlProgramHelper.createHdrFboTarget(w, h)
                hdrFbo = createdFbo
                fusionProgram = GlProgramHelper.linkProgram(
                    FilmShaderSources.FULLSCREEN_VERT,
                    FilmShaderSources.hdrFusionFragment(outputLinearFloat = isFloatFbo),
                )
                if (fusionProgram == 0) {
                    return@runWithOffscreenEgl runHalationAndCompositePasses(
                        inputTex = anchorTex,
                        w = w,
                        h = h,
                        isLinearInput = false,
                        config = config,
                        fallback = anchorBmp,
                    )
                }

                val quadBuffer = GlProgramHelper.createQuadVertexBuffer()
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, createdFbo.fboId)
                GLES30.glViewport(0, 0, w, h)
                GLES30.glUseProgram(fusionProgram)

                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, anchorTex)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(fusionProgram, "uAnchorTex"), 0)

                GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, underTex)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(fusionProgram, "uUnderTex"), 1)

                GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, overTex)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(fusionProgram, "uOverTex"), 2)

                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(fusionProgram, "uUnderShiftUv"),
                    underShift.dxNorm,
                    underShift.dyNorm,
                )
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(fusionProgram, "uOverShiftUv"),
                    overShift.dxNorm,
                    overShift.dyNorm,
                )
                GLES30.glUniform1f(GLES30.glGetUniformLocation(fusionProgram, "uUnderRatio"), underRatio)
                GLES30.glUniform1f(GLES30.glGetUniformLocation(fusionProgram, "uOverRatio"), overRatio)

                GlProgramHelper.drawFullscreenQuad(quadBuffer)

                runHalationAndCompositePasses(
                    inputTex = createdFbo.texId,
                    w = w,
                    h = h,
                    isLinearInput = isFloatFbo,
                    config = config,
                    fallback = anchorBmp,
                )
            } finally {
                if (anchorTex != 0) GLES30.glDeleteTextures(1, intArrayOf(anchorTex), 0)
                if (underTex != 0) GLES30.glDeleteTextures(1, intArrayOf(underTex), 0)
                if (overTex != 0) GLES30.glDeleteTextures(1, intArrayOf(overTex), 0)
                if (fusionProgram != 0) GLES30.glDeleteProgram(fusionProgram)
                GlProgramHelper.deleteFboTarget(hdrFbo)
            }
        }
    }

    private inline fun runWithOffscreenEgl(
        w: Int,
        h: Int,
        fallback: Bitmap,
        block: () -> Bitmap,
    ): Bitmap {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            return fallback
        }

        val configAttribs = intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)
        val eglConfig = configs[0] ?: run {
            EGL14.eglTerminate(display)
            return fallback
        }

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE)
        val surface = EGL14.eglCreatePbufferSurface(display, eglConfig, pbufferAttribs, 0)

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            return fallback
        }

        return try {
            block()
        } finally {
            EGL14.eglMakeCurrent(
                display,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }

    private fun uploadBitmapTexture(bitmap: Bitmap): Int {
        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun runHalationAndCompositePasses(
        inputTex: Int,
        w: Int,
        h: Int,
        isLinearInput: Boolean,
        config: CaptureProcessConfig,
        fallback: Bitmap,
    ): Bitmap {
        var customLutTex = 0
        var fboA: FboTarget? = null
        var fboB: FboTarget? = null
        var extractProgram = 0
        var blurProgram = 0
        var compositeProgram = 0

        try {
            val quadBuffer = GlProgramHelper.createQuadVertexBuffer()

            if (config.halationStrength > 0.001f) {
                val quarterW = (w / 4).coerceAtLeast(32)
                val quarterH = (h / 4).coerceAtLeast(32)
                fboA = GlProgramHelper.createFboTarget(quarterW, quarterH)
                fboB = GlProgramHelper.createFboTarget(quarterW, quarterH)
                extractProgram = GlProgramHelper.linkProgram(
                    FilmShaderSources.FULLSCREEN_VERT,
                    FilmShaderSources.halationExtractFragment(
                        isExternalOes = false,
                        isLinearInput = isLinearInput,
                    ),
                )
                blurProgram = GlProgramHelper.linkProgram(
                    FilmShaderSources.FULLSCREEN_VERT,
                    FilmShaderSources.GAUSSIAN_BLUR_FRAG,
                )

                // Pass 1: Highlight extract
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboA.fboId)
                GLES30.glViewport(0, 0, fboA.width, fboA.height)
                GLES30.glUseProgram(extractProgram)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTex)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(extractProgram, "uSourceTex"), 0)
                GlProgramHelper.drawFullscreenQuad(quadBuffer)

                val shortEdge = min(fboA.width, fboA.height).toFloat().coerceAtLeast(1f)
                val blurStepPx = (shortEdge * 0.014f).coerceAtLeast(1.2f)

                // Pass 2: Horizontal blur
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboB.fboId)
                GLES30.glViewport(0, 0, fboB.width, fboB.height)
                GLES30.glUseProgram(blurProgram)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboA.texId)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(blurProgram, "uSourceTex"), 0)
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(blurProgram, "uDirection"),
                    blurStepPx / fboA.width.toFloat(),
                    0f,
                )
                GlProgramHelper.drawFullscreenQuad(quadBuffer)

                // Pass 3: Vertical blur
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboA.fboId)
                GLES30.glViewport(0, 0, fboA.width, fboA.height)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboB.texId)
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(blurProgram, "uDirection"),
                    0f,
                    blurStepPx / fboB.height.toFloat(),
                )
                GlProgramHelper.drawFullscreenQuad(quadBuffer)
            }

            // Pass 4: Final film composite
            compositeProgram = GlProgramHelper.linkProgram(
                FilmShaderSources.FULLSCREEN_VERT,
                FilmShaderSources.filmCompositeFragment(
                    isExternalOes = false,
                    applyCropMask = false,
                    isLinearInput = isLinearInput,
                ),
            )
            if (compositeProgram == 0) {
                android.util.Log.e("FilmPhotoExporter", "Composite shader program failed to link; returning fallback bitmap")
                return fallback
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, w, h)
            GLES30.glUseProgram(compositeProgram)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uCameraTex"), 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboA?.texId ?: 0)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uHalationTex"), 1)

            val lutIds = IntArray(1)
            GLES30.glGenTextures(1, lutIds, 0)
            customLutTex = lutIds[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, customLutTex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            val lutBytes = config.customLutBytes
            if (lutBytes != null) {
                val lutBuf = ByteBuffer.allocateDirect(lutBytes.size).apply {
                    put(lutBytes)
                    position(0)
                }
                GLES30.glTexImage3D(
                    GLES30.GL_TEXTURE_3D,
                    0,
                    GLES30.GL_RGB8,
                    DngLutGenerator.LUT_SIZE,
                    DngLutGenerator.LUT_SIZE,
                    DngLutGenerator.LUT_SIZE,
                    0,
                    GLES30.GL_RGB,
                    GLES30.GL_UNSIGNED_BYTE,
                    lutBuf,
                )
            } else {
                val neutralBuf = ByteBuffer.allocateDirect(3).apply {
                    put(byteArrayOf(0, 0, 0))
                    position(0)
                }
                GLES30.glTexImage3D(
                    GLES30.GL_TEXTURE_3D,
                    0,
                    GLES30.GL_RGB8,
                    1,
                    1,
                    1,
                    0,
                    GLES30.GL_RGB,
                    GLES30.GL_UNSIGNED_BYTE,
                    neutralBuf,
                )
            }
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, customLutTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uCustomLutTex"), 3)

            GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uFilmId"), config.shaderId)
            GLES30.glUniform1i(
                GLES30.glGetUniformLocation(compositeProgram, "uCustomIsBw"),
                if (config.customIsBw) 1 else 0,
            )
            GLES30.glUniform1i(
                GLES30.glGetUniformLocation(compositeProgram, "uUseBwFilterOverride"),
                if (config.useBwFilterOverride) 1 else 0,
            )
            GLES30.glUniform3f(
                GLES30.glGetUniformLocation(compositeProgram, "uBwFilterWeights"),
                config.bwFilter.redWeight,
                config.bwFilter.greenWeight,
                config.bwFilter.blueWeight,
            )
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(compositeProgram, "uHalationStrength"),
                config.halationStrength,
            )
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(compositeProgram, "uGrainStrength"),
                config.grainStrength,
            )
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(compositeProgram, "uGrainGridSize"),
                config.grainGridSize,
            )
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(compositeProgram, "uFallbackWbShift"),
                config.fallbackWbShift,
            )
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(compositeProgram, "uVignetteStrength"),
                config.vignetteStrength,
            )
            GLES30.glUniform1f(
                GLES30.glGetUniformLocation(compositeProgram, "uVignetteStart"),
                config.vignetteStart,
            )
            GLES30.glUniform4f(
                GLES30.glGetUniformLocation(compositeProgram, "uCropRect"),
                0f,
                0f,
                1f,
                1f,
            )
            GLES30.glUniform2f(
                GLES30.glGetUniformLocation(compositeProgram, "uFrameSize"),
                w.toFloat(),
                h.toFloat(),
            )
            val seed = (System.nanoTime() % 10_000L) / 100f + 1.0f
            GLES30.glUniform1f(GLES30.glGetUniformLocation(compositeProgram, "uGrainSeed"), seed)

            GlProgramHelper.drawFullscreenQuad(quadBuffer)
            GLES30.glFinish()

            val pixelBuf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuf)
            pixelBuf.rewind()

            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                copyPixelsFromBuffer(pixelBuf)
            }
        } finally {
            if (customLutTex != 0) GLES30.glDeleteTextures(1, intArrayOf(customLutTex), 0)
            GlProgramHelper.deleteFboTarget(fboA)
            GlProgramHelper.deleteFboTarget(fboB)
            if (extractProgram != 0) GLES30.glDeleteProgram(extractProgram)
            if (blurProgram != 0) GLES30.glDeleteProgram(blurProgram)
            if (compositeProgram != 0) GLES30.glDeleteProgram(compositeProgram)
        }
    }
}
