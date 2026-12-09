package com.silver.camera.gl

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.opengl.GLUtils
import androidx.exifinterface.media.ExifInterface
import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.FilmStock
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

        val workBitmap = capLongEdge(cropped, MAX_EXPORT_LONG_EDGE)
        if (workBitmap !== cropped) cropped.recycle()

        val graded = renderWithFilmShader(workBitmap, config)
        if (graded !== workBitmap) workBitmap.recycle()

        val exportRotation = OrientationRotationMath.exportBitmapClockwiseRotation(
            config.deviceRotationDegrees,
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
        out.toByteArray()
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
        val w = inputBitmap.width
        val h = inputBitmap.height

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            return inputBitmap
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
            return inputBitmap
        }

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val pbufferAttribs = intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE)
        val surface = EGL14.eglCreatePbufferSurface(display, eglConfig, pbufferAttribs, 0)

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            return inputBitmap
        }

        var sourceTex = 0
        var customLutTex = 0
        var fboA: FboTarget? = null
        var fboB: FboTarget? = null
        var extractProgram = 0
        var blurProgram = 0
        var compositeProgram = 0

        try {
            val quadBuffer = GlProgramHelper.createQuadVertexBuffer()
            val texIds = IntArray(1)
            GLES30.glGenTextures(1, texIds, 0)
            sourceTex = texIds[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, inputBitmap, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

            if (config.halationStrength > 0.001f) {
                val quarterW = (w / 4).coerceAtLeast(32)
                val quarterH = (h / 4).coerceAtLeast(32)
                fboA = GlProgramHelper.createFboTarget(quarterW, quarterH)
                fboB = GlProgramHelper.createFboTarget(quarterW, quarterH)
                extractProgram = GlProgramHelper.linkProgram(
                    FilmShaderSources.FULLSCREEN_VERT,
                    FilmShaderSources.halationExtractFragment(isExternalOes = false),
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
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTex)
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

            // Pass 4: Final film composite (GLUtils.texImage2D + glReadPixels already preserve upright rows with FULLSCREEN_VERT)
            compositeProgram = GlProgramHelper.linkProgram(
                FilmShaderSources.FULLSCREEN_VERT,
                FilmShaderSources.filmCompositeFragment(isExternalOes = false, applyCropMask = false),
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, w, h)
            GLES30.glUseProgram(compositeProgram)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTex)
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
            if (sourceTex != 0) GLES30.glDeleteTextures(1, intArrayOf(sourceTex), 0)
            if (customLutTex != 0) GLES30.glDeleteTextures(1, intArrayOf(customLutTex), 0)
            GlProgramHelper.deleteFboTarget(fboA)
            GlProgramHelper.deleteFboTarget(fboB)
            if (extractProgram != 0) GLES30.glDeleteProgram(extractProgram)
            if (blurProgram != 0) GLES30.glDeleteProgram(blurProgram)
            if (compositeProgram != 0) GLES30.glDeleteProgram(compositeProgram)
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
}
