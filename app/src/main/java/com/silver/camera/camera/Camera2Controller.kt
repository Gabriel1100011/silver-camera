package com.silver.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.silver.camera.model.AwbTarget
import com.silver.camera.model.CameraCapabilities
import com.silver.camera.model.ExposureLimitState
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FlashMode
import com.silver.camera.model.LensFacing
import com.silver.camera.model.WhiteBalanceMath
import com.silver.camera.model.WhiteBalanceMode
import java.util.concurrent.Executor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

data class CameraSettingsSnapshot(
    val filmStock: FilmStock = FilmStock.COLOR_200,
    val exposureMode: ExposureMode = ExposureMode.AUTO,
    val evCompensation: Float = 0f,
    val shutterSpeedNs: Long = 8_000_000L,
    val zoomRatio: Float = 1f,
    val flashMode: FlashMode = FlashMode.OFF,
    val lensFacing: LensFacing = LensFacing.BACK,
    val whiteBalanceMode: WhiteBalanceMode = WhiteBalanceMode.FILM,
    val customWbKelvin: Int = WhiteBalanceMath.DAYLIGHT_ANCHOR_KELVIN,
    val fixedKelvinOverride: Int? = null,
    val awbTargetOverride: AwbTarget? = null,
)

data class CapturedPhotoData(
    val jpegBytes: ByteArray,
    val exposureTimeNs: Long,
    val iso: Int,
    val isFrontFacing: Boolean,
    val deviceRotationDegrees: Int,
)

/**
 * Manages Camera2 lifecycle, fixed hardware white balance, Auto/Shutter Priority exposure,
 * YUV Auto-ISO metering, tap-to-focus/lock, and still JPEG capture.
 */
class Camera2Controller(
    context: Context,
    private val onCapabilitiesUpdated: (CameraCapabilities) -> Unit,
    private val onFallbackWbChanged: (Float) -> Unit,
    private val onLiveExposureUpdated: (iso: Int, shutterNs: Long, limitState: ExposureLimitState) -> Unit,
    private val onError: (String) -> Unit,
) {
    companion object {
        private const val TAG = "Camera2Controller"
        private const val METERING_INTERVAL_MS = 120L
        private const val PRECAPTURE_TIMEOUT_MS = 900L
    }

    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val openCloseLock = Semaphore(1)

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraExecutor: Executor? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var meteringReader: ImageReader? = null
    private var stillReader: ImageReader? = null
    private var selectedInfo: SelectedCameraInfo? = null

    @Volatile
    private var settings = CameraSettingsSnapshot()

    @Volatile
    private var isAeAfLocked = false

    @Volatile
    private var focusNormX = 0.5f

    @Volatile
    private var focusNormY = 0.5f

    @Volatile
    private var lastAutoExposureNs: Long = 8_000_000L

    @Volatile
    private var lastAutoIso: Int = 200

    @Volatile
    private var meteredIso: Int = 200

    @Volatile
    private var lastMeteringTimeMs: Long = 0L

    @Volatile
    private var pendingStillCallback: ((Result<CapturedPhotoData>) -> Unit)? = null

    @Volatile
    private var pendingCaptureRotation: Int = 0

    @Volatile
    private var awaitingPrecapture = false

    private var activeMeteringRegions: Array<MeteringRectangle>? = null
    private var yScratchBuffer: ByteArray = ByteArray(0)

    fun start(surfaceTexture: SurfaceTexture) {
        previewSurfaceTexture = surfaceTexture
        startThreadIfNeeded()
        cameraHandler?.post {
            openCameraInternal()
        }
    }

    fun stop() {
        val handler = cameraHandler
        if (handler != null) {
            handler.post {
                closeCameraInternal()
                stopThread()
            }
        } else {
            closeCameraInternal()
            stopThread()
        }
    }

    fun updateSettings(newSettings: CameraSettingsSnapshot) {
        val prev = settings
        settings = newSettings

        if (prev.lensFacing != newSettings.lensFacing) {
            isAeAfLocked = false
            activeMeteringRegions = null
            cameraHandler?.post {
                closeCameraInternal()
                openCameraInternal()
            }
            return
        }

        if (prev.exposureMode != ExposureMode.SHUTTER_PRIORITY &&
            newSettings.exposureMode == ExposureMode.SHUTTER_PRIORITY
        ) {
            val info = selectedInfo
            val isoRange = (info?.capabilities?.isoMin ?: 50)..(info?.capabilities?.isoMax ?: 3200)
            meteredIso = AutoIsoMeter.seedIsoFromAuto(
                lastAutoExposureNs = lastAutoExposureNs,
                lastAutoIso = lastAutoIso,
                targetShutterNs = newSettings.shutterSpeedNs,
                evCompensation = newSettings.evCompensation,
                isoRange = isoRange,
            )
            onLiveExposureUpdated(meteredIso, newSettings.shutterSpeedNs, ExposureLimitState.OPTIMAL)
        }

        cameraHandler?.post {
            applyRepeatingRequest()
        }
    }

    fun triggerTapToFocus(normX: Float, normY: Float, lockAeAf: Boolean) {
        focusNormX = normX.coerceIn(0.05f, 0.95f)
        focusNormY = normY.coerceIn(0.05f, 0.95f)
        isAeAfLocked = lockAeAf

        cameraHandler?.post {
            val device = cameraDevice ?: return@post
            val session = captureSession ?: return@post
            val info = selectedInfo ?: return@post
            val surface = previewSurface ?: return@post

            val rect = mapNormPointToSensorRect(focusNormX, focusNormY, info, settings.zoomRatio)
            val regions = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX))
            activeMeteringRegions = regions

            try {
                val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                triggerBuilder.addTarget(surface)
                meteringReader?.surface?.let { triggerBuilder.addTarget(it) }
                configureCommonParams(triggerBuilder, info, settings)
                triggerBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, regions)
                triggerBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, regions)
                triggerBuilder.set(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_AUTO,
                )
                triggerBuilder.set(
                    CaptureRequest.CONTROL_AF_TRIGGER,
                    CaptureRequest.CONTROL_AF_TRIGGER_START,
                )
                session.capture(triggerBuilder.build(), captureCallback, cameraHandler)
                applyRepeatingRequest()
            } catch (e: Throwable) {
                Log.w(TAG, "triggerTapToFocus failed", e)
            }
        }
    }

    fun unlockAeAf() {
        isAeAfLocked = false
        activeMeteringRegions = null
        focusNormX = 0.5f
        focusNormY = 0.5f
        cameraHandler?.post {
            val device = cameraDevice ?: return@post
            val session = captureSession ?: return@post
            val surface = previewSurface ?: return@post
            val info = selectedInfo ?: return@post
            try {
                val cancelBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                cancelBuilder.addTarget(surface)
                configureCommonParams(cancelBuilder, info, settings)
                cancelBuilder.set(
                    CaptureRequest.CONTROL_AF_TRIGGER,
                    CaptureRequest.CONTROL_AF_TRIGGER_CANCEL,
                )
                session.capture(cancelBuilder.build(), captureCallback, cameraHandler)
            } catch (e: Throwable) {
                Log.w(TAG, "unlockAeAf cancel failed", e)
            }
            applyRepeatingRequest()
        }
    }

    fun captureStill(
        deviceRotationDegrees: Int,
        onComplete: (Result<CapturedPhotoData>) -> Unit,
    ) {
        if (pendingStillCallback != null) {
            onComplete(Result.failure(IllegalStateException("Capture already in progress")))
            return
        }
        pendingStillCallback = onComplete
        pendingCaptureRotation = deviceRotationDegrees

        cameraHandler?.post {
            val device = cameraDevice
            val session = captureSession
            val info = selectedInfo
            val surface = previewSurface
            if (device == null || session == null || info == null || surface == null) {
                val cb = pendingStillCallback
                pendingStillCallback = null
                cb?.invoke(Result.failure(IllegalStateException("Camera is not ready")))
                return@post
            }

            val needsPrecapture = settings.exposureMode == ExposureMode.AUTO &&
                info.capabilities.hasFlash &&
                settings.flashMode != FlashMode.OFF

            if (needsPrecapture) {
                try {
                    awaitingPrecapture = true
                    val precaptureBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    precaptureBuilder.addTarget(surface)
                    configureCommonParams(precaptureBuilder, info, settings)
                    precaptureBuilder.set(
                        CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                        CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START,
                    )
                    session.capture(precaptureBuilder.build(), captureCallback, cameraHandler)

                    cameraHandler?.postDelayed({
                        if (awaitingPrecapture) {
                            awaitingPrecapture = false
                            fireStillCaptureRequest()
                        }
                    }, PRECAPTURE_TIMEOUT_MS)
                } catch (e: Throwable) {
                    awaitingPrecapture = false
                    fireStillCaptureRequest()
                }
            } else {
                fireStillCaptureRequest()
            }
        }
    }

    private fun startThreadIfNeeded() {
        if (cameraThread != null) return
        val thread = HandlerThread("SilverCamera2").apply { start() }
        cameraThread = thread
        val handler = Handler(thread.looper)
        cameraHandler = handler
        cameraExecutor = Executor { runnable -> handler.post(runnable) }
    }

    private fun stopThread() {
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
        cameraExecutor = null
    }

    @SuppressLint("MissingPermission")
    private fun openCameraInternal() {
        val st = previewSurfaceTexture ?: return
        val info = CameraCharacteristicsHelper.selectCamera(cameraManager, settings.lensFacing)
            ?: run {
                onError("No matching camera found")
                return
            }
        selectedInfo = info
        onCapabilitiesUpdated(info.capabilities)

        if (!openCloseLock.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
            onError("Camera lock timeout")
            return
        }

        try {
            st.setDefaultBufferSize(info.previewSize.width, info.previewSize.height)
            previewSurface?.release()
            previewSurface = Surface(st)

            meteringReader?.close()
            meteringReader = ImageReader.newInstance(
                info.meteringSize.width,
                info.meteringSize.height,
                ImageFormat.YUV_420_888,
                2,
            ).apply {
                setOnImageAvailableListener(meteringListener, cameraHandler)
            }

            stillReader?.close()
            stillReader = ImageReader.newInstance(
                info.captureSize.width,
                info.captureSize.height,
                ImageFormat.JPEG,
                2,
            ).apply {
                setOnImageAvailableListener(stillListener, cameraHandler)
            }

            cameraManager.openCamera(
                info.cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        openCloseLock.release()
                        cameraDevice = camera
                        createSessionInternal(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        openCloseLock.release()
                        camera.close()
                        cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        openCloseLock.release()
                        camera.close()
                        cameraDevice = null
                        this@Camera2Controller.onError("Camera error ($error)")
                    }
                },
                cameraHandler,
            )
        } catch (e: Throwable) {
            openCloseLock.release()
            Log.e(TAG, "Failed to open camera", e)
            onError("Failed to open camera: ${e.message}")
        }
    }

    private fun createSessionInternal(camera: CameraDevice) {
        val prevSurf = previewSurface ?: return
        val meterSurf = meteringReader?.surface ?: return
        val stillSurf = stillReader?.surface ?: return
        val executor = cameraExecutor ?: return

        try {
            val outputs = listOf(
                OutputConfiguration(prevSurf),
                OutputConfiguration(meterSurf),
                OutputConfiguration(stillSurf),
            )
            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (cameraDevice == null) return
                        captureSession = session
                        applyRepeatingRequest()
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onError("Camera session configuration failed")
                    }
                },
            )
            camera.createCaptureSession(sessionConfig)
        } catch (e: Throwable) {
            Log.e(TAG, "createCaptureSession failed", e)
            onError("Session error: ${e.message}")
        }
    }

    private fun closeCameraInternal() {
        try {
            openCloseLock.acquire()
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            previewSurface?.release()
            previewSurface = null
            meteringReader?.close()
            meteringReader = null
            stillReader?.close()
            stillReader = null
        } catch (e: Throwable) {
            Log.w(TAG, "Error closing camera", e)
        } finally {
            openCloseLock.release()
        }
    }

    private fun applyRepeatingRequest() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val info = selectedInfo ?: return
        val prevSurf = previewSurface ?: return
        val meterSurf = meteringReader?.surface ?: return

        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            builder.addTarget(prevSurf)
            builder.addTarget(meterSurf)
            configureCommonParams(builder, info, settings)
            session.setRepeatingRequest(builder.build(), captureCallback, cameraHandler)
        } catch (e: Throwable) {
            Log.w(TAG, "applyRepeatingRequest failed", e)
        }
    }

    private fun configureCommonParams(
        builder: CaptureRequest.Builder,
        info: SelectedCameraInfo,
        cfg: CameraSettingsSnapshot,
    ) {
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)

        // Fixed White Balance per Film Stock, Auto WB, or Custom Kelvin
        val wbResult = FixedWhiteBalanceController.apply(
            builder = builder,
            filmStock = cfg.filmStock,
            wbMode = cfg.whiteBalanceMode,
            customKelvin = cfg.customWbKelvin,
            availableAwbModes = info.availableAwbModes,
            fixedKelvinOverride = cfg.fixedKelvinOverride,
            awbTargetOverride = cfg.awbTargetOverride,
        )
        onFallbackWbChanged(wbResult.fallbackShaderShift)

        // Zoom Ratio
        val clampedZoom = cfg.zoomRatio.coerceIn(
            info.capabilities.minZoomRatio,
            info.capabilities.maxZoomRatio,
        )
        builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)

        // AF Mode & Regions
        val afMode = if (isAeAfLocked) {
            CaptureRequest.CONTROL_AF_MODE_AUTO
        } else {
            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        }
        builder.set(CaptureRequest.CONTROL_AF_MODE, afMode)
        activeMeteringRegions?.let { regions ->
            builder.set(CaptureRequest.CONTROL_AF_REGIONS, regions)
            builder.set(CaptureRequest.CONTROL_AE_REGIONS, regions)
        }

        // Exposure Mode: Auto + EV or Shutter Priority + Live Auto-ISO
        if (cfg.exposureMode == ExposureMode.SHUTTER_PRIORITY && info.capabilities.supportsManualSensor) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            val clampedShutter = cfg.shutterSpeedNs.coerceIn(
                info.capabilities.exposureTimeMinNs,
                info.capabilities.exposureTimeMaxNs,
            )
            val clampedIso = meteredIso.coerceIn(
                info.capabilities.isoMin,
                info.capabilities.isoMax,
            )
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedShutter)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
        } else {
            val aeMode = when {
                !info.capabilities.hasFlash || cfg.flashMode == FlashMode.OFF ->
                    CaptureRequest.CONTROL_AE_MODE_ON
                cfg.flashMode == FlashMode.AUTO ->
                    CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                else ->
                    CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            }
            builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            val evIndex = (cfg.evCompensation / info.capabilities.evStep)
                .roundToInt()
                .coerceIn(info.capabilities.evMinIndex, info.capabilities.evMaxIndex)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evIndex)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, isAeAfLocked)
        }
    }

    private fun fireStillCaptureRequest() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val info = selectedInfo ?: return
        val stillSurf = stillReader?.surface ?: return

        try {
            val captureBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            captureBuilder.addTarget(stillSurf)
            configureCommonParams(captureBuilder, info, settings)

            if (settings.exposureMode == ExposureMode.SHUTTER_PRIORITY &&
                info.capabilities.hasFlash &&
                settings.flashMode == FlashMode.ON
            ) {
                captureBuilder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
            }

            captureBuilder.set(CaptureRequest.JPEG_QUALITY, 96.toByte())
            captureBuilder.set(CaptureRequest.JPEG_ORIENTATION, info.sensorOrientation)

            session.capture(
                captureBuilder.build(),
                object : CameraCaptureSession.CaptureCallback() {},
                cameraHandler,
            )
        } catch (e: Throwable) {
            Log.e(TAG, "fireStillCaptureRequest failed", e)
            val cb = pendingStillCallback
            pendingStillCallback = null
            cb?.invoke(Result.failure(e))
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val expNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            if (settings.exposureMode == ExposureMode.AUTO && expNs != null && iso != null) {
                lastAutoExposureNs = expNs
                lastAutoIso = iso
                onLiveExposureUpdated(iso, expNs, ExposureLimitState.OPTIMAL)
            }

            if (awaitingPrecapture) {
                val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
                if (aeState == CaptureResult.CONTROL_AE_STATE_CONVERGED ||
                    aeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED ||
                    aeState == CaptureResult.CONTROL_AE_STATE_LOCKED
                ) {
                    awaitingPrecapture = false
                    fireStillCaptureRequest()
                }
            }
        }
    }

    private val meteringListener = ImageReader.OnImageAvailableListener { reader ->
        val image = reader.acquireLatestImage() ?: return@OnImageAvailableListener
        try {
            val cfg = settings
            if (cfg.exposureMode != ExposureMode.SHUTTER_PRIORITY || isAeAfLocked) return@OnImageAvailableListener
            val now = System.currentTimeMillis()
            if (now - lastMeteringTimeMs < METERING_INTERVAL_MS) return@OnImageAvailableListener
            lastMeteringTimeMs = now

            val info = selectedInfo ?: return@OnImageAvailableListener
            val yPlane = image.planes[0]
            val buffer = yPlane.buffer
            val needed = buffer.remaining()
            if (yScratchBuffer.size < needed) {
                yScratchBuffer = ByteArray(needed)
            }
            buffer.get(yScratchBuffer, 0, needed)

            val luma = AutoIsoMeter.sampleWeightedLinearLuma(
                yPlane = yScratchBuffer,
                width = image.width,
                height = image.height,
                rowStride = yPlane.rowStride,
                focusX = focusNormX,
                focusY = focusNormY,
            )

            val isoRange = info.capabilities.isoMin..info.capabilities.isoMax
            val meter = AutoIsoMeter.computeNextIso(
                measuredLinearLuma = luma,
                currentIso = meteredIso,
                evCompensation = cfg.evCompensation,
                isoRange = isoRange,
            )

            val isoDeltaRatio = abs(meter.nextIso - meteredIso).toFloat() / meteredIso.coerceAtLeast(1)
            onLiveExposureUpdated(meter.nextIso, cfg.shutterSpeedNs, meter.limitState)
            if (isoDeltaRatio > 0.04f || meter.nextIso != meteredIso) {
                meteredIso = meter.nextIso
                applyRepeatingRequest()
            }
        } finally {
            image.close()
        }
    }

    private val stillListener = ImageReader.OnImageAvailableListener { reader ->
        val image = reader.acquireNextImage() ?: return@OnImageAvailableListener
        val cb = pendingStillCallback
        pendingStillCallback = null
        try {
            val buffer = image.planes[0].buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)

            val info = selectedInfo
            val cfg = settings
            val capturedExposure = if (cfg.exposureMode == ExposureMode.SHUTTER_PRIORITY) {
                cfg.shutterSpeedNs
            } else {
                lastAutoExposureNs
            }
            val capturedIso = if (cfg.exposureMode == ExposureMode.SHUTTER_PRIORITY) {
                meteredIso
            } else {
                lastAutoIso
            }

            cb?.invoke(
                Result.success(
                    CapturedPhotoData(
                        jpegBytes = bytes,
                        exposureTimeNs = capturedExposure,
                        iso = capturedIso,
                        isFrontFacing = info?.isFrontFacing ?: false,
                        deviceRotationDegrees = pendingCaptureRotation,
                    ),
                ),
            )
        } catch (e: Throwable) {
            cb?.invoke(Result.failure(e))
        } finally {
            image.close()
        }
    }

    private fun mapNormPointToSensorRect(
        normX: Float,
        normY: Float,
        info: SelectedCameraInfo,
        zoomRatio: Float,
    ): Rect {
        val active = info.activeArraySize
        val safeZoom = zoomRatio.coerceAtLeast(1f)

        // Transform upright portrait preview (normX, normY) to sensor coordinates
        val sx: Float
        val sy: Float
        val adjustedX = if (info.isFrontFacing) 1f - normX else normX
        when (info.sensorOrientation) {
            90 -> {
                sx = normY
                sy = 1f - adjustedX
            }
            180 -> {
                sx = 1f - adjustedX
                sy = 1f - normY
            }
            270 -> {
                sx = 1f - normY
                sy = adjustedX
            }
            else -> {
                sx = adjustedX
                sy = normY
            }
        }

        val visibleW = active.width() / safeZoom
        val visibleH = active.height() / safeZoom
        val originX = active.left + (active.width() - visibleW) * 0.5f
        val originY = active.top + (active.height() - visibleH) * 0.5f

        val cx = (originX + sx * visibleW).roundToInt()
        val cy = (originY + sy * visibleH).roundToInt()
        val halfBox = (minOf(visibleW, visibleH) * 0.08f).roundToInt().coerceAtLeast(32)

        return Rect(
            (cx - halfBox).coerceIn(active.left, active.right - 2),
            (cy - halfBox).coerceIn(active.top, active.bottom - 2),
            (cx + halfBox).coerceIn(active.left + 2, active.right),
            (cy + halfBox).coerceIn(active.top + 2, active.bottom),
        )
    }
}
