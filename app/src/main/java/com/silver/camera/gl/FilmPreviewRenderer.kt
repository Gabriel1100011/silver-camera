package com.silver.camera.gl

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.TextureView
import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.FilmStock
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import kotlin.math.min

/**
 * Dedicated EGL14 + OpenGL ES 3.0 preview renderer driving a [TextureView]
 * from Camera2's external OES [SurfaceTexture].
 */
class FilmPreviewRenderer(
    private val onCameraSurfaceReady: (SurfaceTexture) -> Unit,
    private val onCameraSurfaceDestroyed: () -> Unit,
) : TextureView.SurfaceTextureListener {

    companion object {
        private const val TAG = "FilmPreviewRenderer"
        private const val EGL_OPENGL_ES3_BIT = 0x0040
    }

    @Volatile
    private var config: FilmRenderConfig = FilmRenderConfig()

    private var renderThread: HandlerThread? = null
    private var renderHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0

    private var oesTextureId: Int = 0
    private var customLutTexId: Int = 0
    private var uploadedLutVersion: Long = -1L
    private var cameraSurfaceTexture: SurfaceTexture? = null
    private val texMatrix = FloatArray(16)
    private var frameCounter: Int = 0

    private var quadBuffer: FloatBuffer? = null
    private var extractProgram: Int = 0
    private var ambientExtractProgram: Int = 0
    private var blurProgram: Int = 0
    private var compositeProgram: Int = 0

    private var halationFboA: FboTarget? = null
    private var halationFboB: FboTarget? = null
    private var ambientFboA: FboTarget? = null
    private var ambientFboB: FboTarget? = null

    fun updateConfig(newConfig: FilmRenderConfig) {
        config = newConfig
        renderHandler?.post {
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                drawFrame(updateTexImage = false)
            }
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        surfaceWidth = width
        surfaceHeight = height
        val thread = HandlerThread("SilverGlPreview").apply { start() }
        renderThread = thread
        val handler = Handler(thread.looper)
        renderHandler = handler

        handler.post {
            initEglAndGl(surface, width, height)
        }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderHandler?.post {
            surfaceWidth = width
            surfaceHeight = height
            resizeHalationFbos(width, height)
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                drawFrame(updateTexImage = false)
            }
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        onCameraSurfaceDestroyed()
        val handler = renderHandler
        val thread = renderThread
        renderHandler = null
        renderThread = null

        if (handler != null && thread != null) {
            handler.post {
                releaseGlAndEgl()
                thread.quitSafely()
            }
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun initEglAndGl(outputSurface: SurfaceTexture, width: Int, height: Int) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            Log.e(TAG, "eglInitialize failed")
            return
        }

        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)
        val eglConfig = configs[0] ?: run {
            Log.e(TAG, "No EGLConfig found")
            return
        }

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, outputSurface, surfaceAttribs, 0)

        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            Log.e(TAG, "eglMakeCurrent failed")
            return
        }

        quadBuffer = GlProgramHelper.createQuadVertexBuffer()
        extractProgram = GlProgramHelper.linkProgram(
            FilmShaderSources.FULLSCREEN_VERT,
            FilmShaderSources.halationExtractFragment(isExternalOes = true),
        )
        ambientExtractProgram = GlProgramHelper.linkProgram(
            FilmShaderSources.FULLSCREEN_VERT,
            FilmShaderSources.ambientExtractFragment(),
        )
        blurProgram = GlProgramHelper.linkProgram(
            FilmShaderSources.FULLSCREEN_VERT,
            FilmShaderSources.GAUSSIAN_BLUR_FRAG,
        )
        compositeProgram = GlProgramHelper.linkProgram(
            FilmShaderSources.FULLSCREEN_VERT,
            FilmShaderSources.filmCompositeFragment(isExternalOes = true, applyCropMask = true),
        )

        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        oesTextureId = texIds[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MIN_FILTER,
            GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_MAG_FILTER,
            GLES30.GL_LINEAR,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_S,
            GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES30.GL_TEXTURE_WRAP_T,
            GLES30.GL_CLAMP_TO_EDGE,
        )
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        val lutIds = IntArray(1)
        GLES30.glGenTextures(1, lutIds, 0)
        customLutTexId = lutIds[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, customLutTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        val neutralPixel = ByteBuffer.allocateDirect(3).apply {
            put(byteArrayOf(0, 0, 0))
            position(0)
        }
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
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
            neutralPixel,
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)

        resizeHalationFbos(width, height)

        val camSt = SurfaceTexture(oesTextureId).apply {
            setOnFrameAvailableListener({
                renderHandler?.post {
                    if (eglSurface != EGL14.EGL_NO_SURFACE) {
                        drawFrame(updateTexImage = true)
                    }
                }
            }, renderHandler)
        }
        cameraSurfaceTexture = camSt
        onCameraSurfaceReady(camSt)
    }

    private fun resizeHalationFbos(width: Int, height: Int) {
        val quarterW = (width / 4).coerceAtLeast(32)
        val quarterH = (height / 4).coerceAtLeast(32)
        if (halationFboA?.width != quarterW || halationFboA?.height != quarterH) {
            GlProgramHelper.deleteFboTarget(halationFboA)
            GlProgramHelper.deleteFboTarget(halationFboB)
            halationFboA = GlProgramHelper.createFboTarget(quarterW, quarterH)
            halationFboB = GlProgramHelper.createFboTarget(quarterW, quarterH)
        }

        val eighthW = (width / 8).coerceAtLeast(24)
        val eighthH = (height / 8).coerceAtLeast(24)
        if (ambientFboA?.width != eighthW || ambientFboA?.height != eighthH) {
            GlProgramHelper.deleteFboTarget(ambientFboA)
            GlProgramHelper.deleteFboTarget(ambientFboB)
            ambientFboA = GlProgramHelper.createFboTarget(eighthW, eighthH)
            ambientFboB = GlProgramHelper.createFboTarget(eighthW, eighthH)
        }
    }

    private fun drawFrame(updateTexImage: Boolean) {
        val camSt = cameraSurfaceTexture ?: return
        val qb = quadBuffer ?: return
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return

        if (updateTexImage) {
            try {
                camSt.updateTexImage()
                camSt.getTransformMatrix(texMatrix)
            } catch (e: Throwable) {
                Log.w(TAG, "updateTexImage skipped", e)
                return
            }
        }

        val currentCfg = config
        val stock = currentCfg.filmStock
        val fboA = halationFboA
        val fboB = halationFboB
        val ambA = ambientFboA
        val ambB = ambientFboB

        // Ambient frosted-glass bleed pass (1/8-res extract + 2x wide separable Gaussian blur)
        if (ambA != null && ambB != null && ambientExtractProgram != 0 && blurProgram != 0) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ambA.fboId)
            GLES30.glViewport(0, 0, ambA.width, ambA.height)
            GLES30.glUseProgram(ambientExtractProgram)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(ambientExtractProgram, "uSourceTex"), 0)
            GLES30.glUniformMatrix4fv(
                GLES30.glGetUniformLocation(ambientExtractProgram, "uTexMatrix"),
                1,
                false,
                texMatrix,
                0,
            )
            GLES30.glUniform1i(
                GLES30.glGetUniformLocation(ambientExtractProgram, "uFilmId"),
                stock.shaderId,
            )
            GLES30.glUniform3f(
                GLES30.glGetUniformLocation(ambientExtractProgram, "uBwFilterWeights"),
                currentCfg.bwFilter.redWeight,
                currentCfg.bwFilter.greenWeight,
                currentCfg.bwFilter.blueWeight,
            )
            GlProgramHelper.drawFullscreenQuad(qb)

            val radii = floatArrayOf(2.6f, 4.2f)
            for (blurStep in radii) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ambB.fboId)
                GLES30.glViewport(0, 0, ambB.width, ambB.height)
                GLES30.glUseProgram(blurProgram)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ambA.texId)
                GLES30.glUniform1i(GLES30.glGetUniformLocation(blurProgram, "uSourceTex"), 0)
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(blurProgram, "uDirection"),
                    blurStep / ambA.width.toFloat(),
                    0f,
                )
                GlProgramHelper.drawFullscreenQuad(qb)

                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ambA.fboId)
                GLES30.glViewport(0, 0, ambA.width, ambA.height)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ambB.texId)
                GLES30.glUniform2f(
                    GLES30.glGetUniformLocation(blurProgram, "uDirection"),
                    0f,
                    blurStep / ambB.height.toFloat(),
                )
                GlProgramHelper.drawFullscreenQuad(qb)
            }
        }

        // Passes 1-3: Multi-pass anti-remjet halation whenever enabled for the active film style
        if (currentCfg.halationStrength > 0.001f && fboA != null && fboB != null &&
            extractProgram != 0 && blurProgram != 0
        ) {
            // Pass 1: Bright highlight extract into fboA
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboA.fboId)
            GLES30.glViewport(0, 0, fboA.width, fboA.height)
            GLES30.glUseProgram(extractProgram)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(extractProgram, "uSourceTex"), 0)
            GLES30.glUniformMatrix4fv(
                GLES30.glGetUniformLocation(extractProgram, "uTexMatrix"),
                1,
                false,
                texMatrix,
                0,
            )
            GlProgramHelper.drawFullscreenQuad(qb)

            val shortEdge = min(fboA.width, fboA.height).toFloat().coerceAtLeast(1f)
            val blurStepPx = (shortEdge * 0.014f).coerceAtLeast(1.2f)

            // Pass 2: Horizontal Gaussian blur fboA -> fboB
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
            GlProgramHelper.drawFullscreenQuad(qb)

            // Pass 3: Vertical Gaussian blur fboB -> fboA
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboA.fboId)
            GLES30.glViewport(0, 0, fboA.width, fboA.height)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboB.texId)
            GLES30.glUniform2f(
                GLES30.glGetUniformLocation(blurProgram, "uDirection"),
                0f,
                blurStepPx / fboB.height.toFloat(),
            )
            GlProgramHelper.drawFullscreenQuad(qb)
        }

        // Pass 4: Film composite to screen
        if (compositeProgram == 0) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
        GLES30.glUseProgram(compositeProgram)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uCameraTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fboA?.texId ?: 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uHalationTex"), 1)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ambA?.texId ?: 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uAmbientTex"), 2)

        val lutBytes = currentCfg.customLutBytes
        if (lutBytes != null && currentCfg.customLutVersion != uploadedLutVersion && customLutTexId != 0) {
            val lutBuf = ByteBuffer.allocateDirect(lutBytes.size).apply {
                put(lutBytes)
                position(0)
            }
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, customLutTexId)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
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
            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
            uploadedLutVersion = currentCfg.customLutVersion
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, customLutTexId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uCustomLutTex"), 3)

        GLES30.glUniformMatrix4fv(
            GLES30.glGetUniformLocation(compositeProgram, "uTexMatrix"),
            1,
            false,
            texMatrix,
            0,
        )
        GLES30.glUniform1i(GLES30.glGetUniformLocation(compositeProgram, "uFilmId"), currentCfg.shaderId)
        GLES30.glUniform1i(
            GLES30.glGetUniformLocation(compositeProgram, "uCustomIsBw"),
            if (currentCfg.customIsBw) 1 else 0,
        )
        GLES30.glUniform1i(
            GLES30.glGetUniformLocation(compositeProgram, "uUseBwFilterOverride"),
            if (currentCfg.useBwFilterOverride) 1 else 0,
        )
        GLES30.glUniform3f(
            GLES30.glGetUniformLocation(compositeProgram, "uBwFilterWeights"),
            currentCfg.bwFilter.redWeight,
            currentCfg.bwFilter.greenWeight,
            currentCfg.bwFilter.blueWeight,
        )
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(compositeProgram, "uHalationStrength"),
            currentCfg.halationStrength,
        )
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(compositeProgram, "uGrainStrength"),
            currentCfg.grainStrength,
        )
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(compositeProgram, "uGrainGridSize"),
            currentCfg.grainGridSize,
        )
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(compositeProgram, "uFallbackWbShift"),
            currentCfg.fallbackWbShift,
        )
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(compositeProgram, "uVignetteStrength"),
            currentCfg.vignetteStrength,
        )
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(compositeProgram, "uVignetteStart"),
            currentCfg.vignetteStart,
        )

        val screenAspect = surfaceWidth.toFloat() / surfaceHeight.toFloat().coerceAtLeast(1f)
        val dispRect = AspectCropMath.computeDisplayFrameRect(
            screenAspectRatio = screenAspect,
            frame = currentCfg.aspectFrame,
        )
        val glBottom = 1f - dispRect.bottom
        val glTop = 1f - dispRect.top
        GLES30.glUniform4f(
            GLES30.glGetUniformLocation(compositeProgram, "uDisplayRect"),
            dispRect.left,
            glBottom,
            dispRect.right,
            glTop,
        )

        val crop = AspectCropMath.computeNormalizedCropRect(
            sourceAspectRatio = currentCfg.sourceAspectRatio,
            frame = currentCfg.aspectFrame,
        )
        GLES30.glUniform4f(
            GLES30.glGetUniformLocation(compositeProgram, "uCropRect"),
            crop.left,
            crop.top,
            crop.right,
            crop.bottom,
        )
        GLES30.glUniform2f(
            GLES30.glGetUniformLocation(compositeProgram, "uFrameSize"),
            surfaceWidth.toFloat() * dispRect.width,
            surfaceHeight.toFloat() * dispRect.height,
        )
        frameCounter = (frameCounter + 1) % 1024
        GLES30.glUniform1f(
            GLES30.glGetUniformLocation(compositeProgram, "uGrainSeed"),
            (frameCounter * 0.137f) + 1.0f,
        )

        GlProgramHelper.drawFullscreenQuad(qb)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun releaseGlAndEgl() {
        cameraSurfaceTexture?.release()
        cameraSurfaceTexture = null
        if (oesTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            oesTextureId = 0
        }
        if (customLutTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(customLutTexId), 0)
            customLutTexId = 0
        }
        uploadedLutVersion = -1L
        GlProgramHelper.deleteFboTarget(halationFboA)
        GlProgramHelper.deleteFboTarget(halationFboB)
        GlProgramHelper.deleteFboTarget(ambientFboA)
        GlProgramHelper.deleteFboTarget(ambientFboB)
        halationFboA = null
        halationFboB = null
        ambientFboA = null
        ambientFboB = null

        if (extractProgram != 0) GLES30.glDeleteProgram(extractProgram)
        if (ambientExtractProgram != 0) GLES30.glDeleteProgram(ambientExtractProgram)
        if (blurProgram != 0) GLES30.glDeleteProgram(blurProgram)
        if (compositeProgram != 0) GLES30.glDeleteProgram(compositeProgram)
        extractProgram = 0
        ambientExtractProgram = 0
        blurProgram = 0
        compositeProgram = 0

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT,
            )
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }
}
