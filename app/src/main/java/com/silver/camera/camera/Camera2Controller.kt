package com.silver.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.silver.camera.model.AfLockState
import com.silver.camera.model.AwbTarget
import com.silver.camera.model.CameraCapabilities
import com.silver.camera.model.CaptureFormat
import com.silver.camera.model.ExposureLimitState
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FlashMode
import com.silver.camera.model.FocusMath
import com.silver.camera.model.FocusMode
import com.silver.camera.model.HdrBracketMath
import com.silver.camera.model.HdrMode
import com.silver.camera.model.LensFacing
import com.silver.camera.model.OrientationRotationMath
import com.silver.camera.model.WhiteBalanceMath
import com.silver.camera.model.WhiteBalanceMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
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
    val hdrMode: HdrMode = HdrMode.OFF,
    val captureFormat: CaptureFormat = CaptureFormat.JPEG,
    val focusMode: FocusMode = FocusMode.AF_C,
    val manualFocusPosition: Float = 0.72f,
)

data class CapturedBracketFrame(
    val jpegBytes: ByteArray,
    val exposureTimeNs: Long,
    val iso: Int,
    val targetEvOffset: Float,
)

data class CapturedPhotoData(
    val jpegBytes: ByteArray? = null,
    val hdrFrames: List<CapturedBracketFrame>? = null,
    val dngBytes: ByteArray? = null,
    val exposureTimeNs: Long,
    val iso: Int,
    val isFrontFacing: Boolean,
    val deviceRotationDegrees: Int,
    val isHdrCapture: Boolean = false,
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
    private val onAfStateChanged: (AfLockState) -> Unit,
    private val onError: (String) -> Unit,
) {
    companion object {
        private const val TAG = "Camera2Controller"
        private const val METERING_INTERVAL_MS = 120L
        private const val PRECAPTURE_TIMEOUT_MS = 900L
        private const val BURST_TIMEOUT_MS = 3500L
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
    private var rawReader: ImageReader? = null
    private var sessionHasRawOutput: Boolean = false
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
    private var tapAfActive = false

    private var tapAfResetRunnable: Runnable? = null
    private var faceMeteringRegions: Array<MeteringRectangle>? = null
    private var lastFaceUpdateMs: Long = 0L
    private var lastFaceSeenMs: Long = 0L
    private var lastFaceCenterX: Int = 0
    private var lastFaceCenterY: Int = 0

    @Volatile
    private var lastAutoExposureNs: Long = 8_000_000L

    @Volatile
    private var lastAutoIso: Int = 200

    @Volatile
    private var lastAutoPostRawBoost: Int = 100

    @Volatile
    private var meteredIso: Int = 200

    @Volatile
    private var lastMeteringTimeMs: Long = 0L

    private data class ReceivedJpeg(
        val timestampNs: Long,
        val bytes: ByteArray,
    )

    private inner class ActiveStillCapture(
        val expectedJpegCount: Int,
        val expectedRaw: Boolean,
        val isHdrBurst: Boolean,
        val deviceRotationDegrees: Int,
        val targetEvOffsets: FloatArray,
        val fallbackExposureNs: Long,
        val fallbackIso: Int,
        val info: SelectedCameraInfo,
        val callback: (Result<CapturedPhotoData>) -> Unit,
    ) {
        val anchorTag: Int = if (isHdrBurst) 1 else 0
        val receivedJpegs = mutableListOf<ReceivedJpeg>()
        val resultsByTag = mutableMapOf<Int, TotalCaptureResult>()
        var pendingRawImage: Image? = null
        var dngBytes: ByteArray? = null
        var completed = false

        val timeoutRunnable = Runnable {
            if (!completed) {
                finishOnTimeout()
            }
        }

        fun tryEncodeDng() {
            if (completed || !expectedRaw || dngBytes != null) return
            val rawImg = pendingRawImage ?: return
            val anchorResult = resultsByTag[anchorTag] ?: return
            pendingRawImage = null
            try {
                val out = ByteArrayOutputStream()
                DngCreator(info.cameraCharacteristics, anchorResult).use { creator ->
                    creator.setOrientation(
                        OrientationRotationMath.computeDngExifOrientation(
                            sensorOrientation = info.sensorOrientation,
                            deviceRotationDegrees = deviceRotationDegrees,
                            isFrontFacing = info.isFrontFacing,
                        ),
                    )
                    creator.writeImage(out, rawImg)
                }
                dngBytes = out.toByteArray()
            } catch (e: Throwable) {
                Log.e(TAG, "DngCreator writeImage failed", e)
                if (expectedJpegCount == 0) {
                    fail(e)
                    return
                }
            } finally {
                rawImg.close()
            }
        }

        fun tryComplete() {
            if (completed) return
            tryEncodeDng()

            val jpegsReady = receivedJpegs.size >= expectedJpegCount
            val resultsReady = if (isHdrBurst) {
                resultsByTag.size >= expectedJpegCount
            } else {
                !expectedRaw || resultsByTag.containsKey(anchorTag)
            }
            val rawReady = !expectedRaw || dngBytes != null

            if (!jpegsReady || !resultsReady || !rawReady) return

            completed = true
            cameraHandler?.removeCallbacks(timeoutRunnable)
            activeCapture = null

            if (isHdrBurst) {
                val orderedFrames = buildOrderedHdrFrames()
                val anchorFrame = orderedFrames.getOrNull(1) ?: orderedFrames.first()
                callback(
                    Result.success(
                        CapturedPhotoData(
                            jpegBytes = anchorFrame.jpegBytes,
                            hdrFrames = orderedFrames,
                            dngBytes = dngBytes,
                            exposureTimeNs = anchorFrame.exposureTimeNs,
                            iso = anchorFrame.iso,
                            isFrontFacing = info.isFrontFacing,
                            deviceRotationDegrees = deviceRotationDegrees,
                            isHdrCapture = true,
                        ),
                    ),
                )
            } else {
                val anchorResult = resultsByTag[anchorTag]
                val expNs = anchorResult?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: fallbackExposureNs
                val iso = anchorResult?.get(CaptureResult.SENSOR_SENSITIVITY) ?: fallbackIso
                callback(
                    Result.success(
                        CapturedPhotoData(
                            jpegBytes = receivedJpegs.firstOrNull()?.bytes,
                            hdrFrames = null,
                            dngBytes = dngBytes,
                            exposureTimeNs = expNs,
                            iso = iso,
                            isFrontFacing = info.isFrontFacing,
                            deviceRotationDegrees = deviceRotationDegrees,
                            isHdrCapture = false,
                        ),
                    ),
                )
            }
        }

        private fun buildOrderedHdrFrames(): List<CapturedBracketFrame> {
            val remainingJpegs = receivedJpegs.toMutableList()
            return (0 until expectedJpegCount).map { tagIdx ->
                val result = resultsByTag[tagIdx]
                val ts = result?.get(CaptureResult.SENSOR_TIMESTAMP)
                val matchIdx = if (ts != null) {
                    remainingJpegs.indexOfFirst { it.timestampNs == ts }
                } else {
                    -1
                }
                val jpeg = if (matchIdx >= 0) {
                    remainingJpegs.removeAt(matchIdx)
                } else {
                    remainingJpegs.removeAt(0)
                }
                CapturedBracketFrame(
                    jpegBytes = jpeg.bytes,
                    exposureTimeNs = result?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: fallbackExposureNs,
                    iso = result?.get(CaptureResult.SENSOR_SENSITIVITY) ?: fallbackIso,
                    targetEvOffset = targetEvOffsets.getOrElse(tagIdx) { 0f },
                )
            }
        }

        fun finishOnTimeout() {
            if (completed) return
            completed = true
            pendingRawImage?.close()
            pendingRawImage = null
            activeCapture = null

            if (isHdrBurst && receivedJpegs.isNotEmpty()) {
                val anchorTs = resultsByTag[1]?.get(CaptureResult.SENSOR_TIMESTAMP)
                val fallbackJpeg = receivedJpegs.firstOrNull { it.timestampNs == anchorTs }
                    ?: receivedJpegs.first()
                callback(
                    Result.success(
                        CapturedPhotoData(
                            jpegBytes = fallbackJpeg.bytes,
                            hdrFrames = null,
                            dngBytes = dngBytes,
                            exposureTimeNs = fallbackExposureNs,
                            iso = fallbackIso,
                            isFrontFacing = info.isFrontFacing,
                            deviceRotationDegrees = deviceRotationDegrees,
                            isHdrCapture = false,
                        ),
                    ),
                )
            } else {
                callback(Result.failure(TimeoutException("Capture timed out")))
            }
        }

        fun fail(err: Throwable) {
            if (completed) return
            completed = true
            cameraHandler?.removeCallbacks(timeoutRunnable)
            pendingRawImage?.close()
            pendingRawImage = null
            activeCapture = null
            callback(Result.failure(err))
        }

        fun cancel() {
            if (completed) return
            completed = true
            cameraHandler?.removeCallbacks(timeoutRunnable)
            pendingRawImage?.close()
            pendingRawImage = null
            activeCapture = null
            callback(Result.failure(IllegalStateException("Capture canceled")))
        }
    }

    @Volatile
    private var activeCapture: ActiveStillCapture? = null

    @Volatile
    private var pendingCaptureRotation: Int = 0

    @Volatile
    private var pendingCaptureCallback: ((Result<CapturedPhotoData>) -> Unit)? = null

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
            tapAfActive = false
            activeMeteringRegions = null
            faceMeteringRegions = null
            cameraHandler?.post {
                tapAfResetRunnable?.let { cameraHandler?.removeCallbacks(it) }
                tapAfResetRunnable = null
                closeCameraInternal()
                openCameraInternal()
            }
            return
        }

        if (prev.focusMode != newSettings.focusMode) {
            tapAfActive = false
            activeMeteringRegions = null
            faceMeteringRegions = null
            cameraHandler?.post {
                tapAfResetRunnable?.let { cameraHandler?.removeCallbacks(it) }
                tapAfResetRunnable = null
                val device = cameraDevice
                val session = captureSession
                val surface = previewSurface
                val info = selectedInfo
                if (device != null && session != null && surface != null && info != null) {
                    try {
                        val cancelBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                        cancelBuilder.addTarget(surface)
                        configureCommonParams(cancelBuilder, info, newSettings)
                        cancelBuilder.set(
                            CaptureRequest.CONTROL_AF_TRIGGER,
                            CaptureRequest.CONTROL_AF_TRIGGER_CANCEL,
                        )
                        session.capture(cancelBuilder.build(), captureCallback, cameraHandler)
                    } catch (e: Throwable) {
                        Log.w(TAG, "focusMode cancel failed", e)
                    }
                }
                onAfStateChanged(AfLockState.IDLE)
                applyRepeatingRequest()
            }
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
            val info = selectedInfo
            val device = cameraDevice
            if (info != null && device != null && needsRawSurface(info, newSettings) != sessionHasRawOutput) {
                reconfigureSessionForRaw(device, info, newSettings)
            } else {
                applyRepeatingRequest()
            }
        }
    }

    private fun needsRawSurface(info: SelectedCameraInfo, cfg: CameraSettingsSnapshot): Boolean {
        return info.capabilities.supportsRaw && info.rawSize != null && cfg.captureFormat != CaptureFormat.JPEG
    }

    private fun reconfigureSessionForRaw(
        device: CameraDevice,
        info: SelectedCameraInfo,
        cfg: CameraSettingsSnapshot,
    ) {
        try {
            captureSession?.close()
            captureSession = null
            rawReader?.close()
            rawReader = null

            if (needsRawSurface(info, cfg)) {
                val rSize = info.rawSize ?: return
                rawReader = ImageReader.newInstance(
                    rSize.width,
                    rSize.height,
                    ImageFormat.RAW_SENSOR,
                    3,
                ).apply {
                    setOnImageAvailableListener(rawListener, cameraHandler)
                }
            }
            createSessionInternal(device)
        } catch (e: Throwable) {
            Log.e(TAG, "reconfigureSessionForRaw failed", e)
            onError("RAW stream error: ${e.message}")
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

            tapAfResetRunnable?.let { cameraHandler?.removeCallbacks(it) }
            tapAfResetRunnable = null

            val rect = mapNormPointToSensorRect(focusNormX, focusNormY, info, settings.zoomRatio)
            val regions = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX))
            activeMeteringRegions = regions

            val effectiveFocus = FocusMath.resolveEffectiveFocusMode(
                requested = settings.focusMode,
                supportsManualFocus = info.capabilities.supportsManualFocus,
                supportsFaceDetect = info.capabilities.supportsFaceDetect,
            )

            if (effectiveFocus == FocusMode.MANUAL) {
                tapAfActive = false
                applyRepeatingRequest()
                onAfStateChanged(AfLockState.FOCUSED)
                return@post
            }

            tapAfActive = true
            onAfStateChanged(AfLockState.SCANNING)

            try {
                // Step 1: Cancel any prior AF lock in AUTO mode
                val cancelBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                cancelBuilder.addTarget(surface)
                configureCommonParams(cancelBuilder, info, settings)
                cancelBuilder.set(
                    CaptureRequest.CONTROL_AF_TRIGGER,
                    CaptureRequest.CONTROL_AF_TRIGGER_CANCEL,
                )
                session.capture(cancelBuilder.build(), captureCallback, cameraHandler)

                // Step 2: Update repeating request in CONTROL_AF_MODE_AUTO with regions so scan isn't aborted
                applyRepeatingRequest()

                // Step 3: Trigger one-shot AF scan
                val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                triggerBuilder.addTarget(surface)
                meteringReader?.surface?.let { triggerBuilder.addTarget(it) }
                configureCommonParams(triggerBuilder, info, settings)
                triggerBuilder.set(
                    CaptureRequest.CONTROL_AF_TRIGGER,
                    CaptureRequest.CONTROL_AF_TRIGGER_START,
                )
                session.capture(triggerBuilder.build(), captureCallback, cameraHandler)

                if (!lockAeAf && (effectiveFocus == FocusMode.AF_C || effectiveFocus == FocusMode.FACE)) {
                    val safetyReset = Runnable {
                        resumeContinuousAfFromTap()
                    }
                    tapAfResetRunnable = safetyReset
                    cameraHandler?.postDelayed(safetyReset, 4500L)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "triggerTapToFocus failed", e)
            }
        }
    }

    private fun resumeContinuousAfFromTap() {
        if (!tapAfActive || isAeAfLocked) return
        tapAfActive = false
        tapAfResetRunnable = null
        activeMeteringRegions = null
        onAfStateChanged(AfLockState.IDLE)

        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val surface = previewSurface ?: return
        val info = selectedInfo ?: return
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
            Log.w(TAG, "resumeContinuousAfFromTap cancel failed", e)
        }
        applyRepeatingRequest()
    }

    fun unlockAeAf() {
        isAeAfLocked = false
        tapAfActive = false
        activeMeteringRegions = null
        focusNormX = 0.5f
        focusNormY = 0.5f
        cameraHandler?.post {
            tapAfResetRunnable?.let { cameraHandler?.removeCallbacks(it) }
            tapAfResetRunnable = null
            onAfStateChanged(AfLockState.IDLE)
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
        if (pendingCaptureCallback != null || activeCapture != null) {
            onComplete(Result.failure(IllegalStateException("Capture already in progress")))
            return
        }
        pendingCaptureCallback = onComplete
        pendingCaptureRotation = deviceRotationDegrees

        cameraHandler?.post {
            val device = cameraDevice
            val session = captureSession
            val info = selectedInfo
            val surface = previewSurface
            if (device == null || session == null || info == null || surface == null) {
                val cb = pendingCaptureCallback
                pendingCaptureCallback = null
                cb?.invoke(Result.failure(IllegalStateException("Camera is not ready")))
                return@post
            }

            val effectiveFormat = HdrBracketMath.resolveEffectiveCaptureFormat(
                requested = settings.captureFormat,
                supportsRaw = info.capabilities.supportsRaw,
            )
            val hdrActive = HdrBracketMath.isHdrCaptureActive(
                hdrMode = settings.hdrMode,
                flashMode = settings.flashMode,
                supportsManualSensor = info.capabilities.supportsManualSensor,
                effectiveFormat = effectiveFormat,
            )
            val needsPrecapture = !hdrActive &&
                settings.exposureMode == ExposureMode.AUTO &&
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
                6,
            ).apply {
                setOnImageAvailableListener(stillListener, cameraHandler)
            }

            rawReader?.close()
            rawReader = null
            if (needsRawSurface(info, settings)) {
                val rSize = info.rawSize
                if (rSize != null) {
                    rawReader = ImageReader.newInstance(
                        rSize.width,
                        rSize.height,
                        ImageFormat.RAW_SENSOR,
                        3,
                    ).apply {
                        setOnImageAvailableListener(rawListener, cameraHandler)
                    }
                }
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
        val rawSurf = rawReader?.surface
        val executor = cameraExecutor ?: return
        sessionHasRawOutput = rawSurf != null

        try {
            val outputs = buildList {
                add(OutputConfiguration(prevSurf))
                add(OutputConfiguration(meterSurf))
                add(OutputConfiguration(stillSurf))
                if (rawSurf != null) {
                    add(OutputConfiguration(rawSurf))
                }
            }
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
            activeCapture?.cancel()
            activeCapture = null
            pendingCaptureCallback = null
            sessionHasRawOutput = false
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
            rawReader?.close()
            rawReader = null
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

        // AF Mode, Regions, & Face Detection Statistics
        val effectiveFocus = FocusMath.resolveEffectiveFocusMode(
            requested = cfg.focusMode,
            supportsManualFocus = info.capabilities.supportsManualFocus,
            supportsFaceDetect = info.capabilities.supportsFaceDetect,
        )
        if (effectiveFocus == FocusMode.MANUAL) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            val diopters = FocusMath.sliderToDiopters(
                sliderPos = cfg.manualFocusPosition,
                minFocusDistanceDiopters = info.capabilities.minFocusDistanceDiopters,
            )
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        } else {
            val afMode = when {
                isAeAfLocked || tapAfActive || effectiveFocus == FocusMode.AF_S ->
                    CaptureRequest.CONTROL_AF_MODE_AUTO
                else ->
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            }
            builder.set(CaptureRequest.CONTROL_AF_MODE, afMode)
        }

        val regions = activeMeteringRegions ?: if (effectiveFocus == FocusMode.FACE) faceMeteringRegions else null
        if (regions != null) {
            if (info.maxAfRegions > 0 && effectiveFocus != FocusMode.MANUAL) {
                builder.set(CaptureRequest.CONTROL_AF_REGIONS, regions)
            }
            if (info.maxAeRegions > 0) {
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, regions)
            }
        }

        val faceMode = if (effectiveFocus == FocusMode.FACE) {
            info.bestFaceDetectMode
        } else {
            CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
        }
        builder.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, faceMode)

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
        val stillSurf = stillReader?.surface
        val rawSurf = rawReader?.surface
        val cb = pendingCaptureCallback ?: return
        pendingCaptureCallback = null

        val effectiveFormat = HdrBracketMath.resolveEffectiveCaptureFormat(
            requested = settings.captureFormat,
            supportsRaw = info.capabilities.supportsRaw,
        )
        val expectRaw = effectiveFormat != CaptureFormat.JPEG && rawSurf != null
        val hdrActive = HdrBracketMath.isHdrCaptureActive(
            hdrMode = settings.hdrMode,
            flashMode = settings.flashMode,
            supportsManualSensor = info.capabilities.supportsManualSensor,
            effectiveFormat = effectiveFormat,
        )
        val expectJpegCount = when {
            effectiveFormat == CaptureFormat.DNG -> 0
            hdrActive -> 3
            else -> 1
        }
        if (expectJpegCount > 0 && stillSurf == null) {
            cb(Result.failure(IllegalStateException("JPEG surface unavailable")))
            return
        }
        if (expectJpegCount == 0 && !expectRaw) {
            cb(Result.failure(IllegalStateException("RAW surface unavailable")))
            return
        }

        val baseExpNs = if (settings.exposureMode == ExposureMode.SHUTTER_PRIORITY) {
            settings.shutterSpeedNs
        } else {
            lastAutoExposureNs
        }
        val baseIso = if (settings.exposureMode == ExposureMode.SHUTTER_PRIORITY) {
            meteredIso
        } else {
            lastAutoIso
        }

        val captureState = ActiveStillCapture(
            expectedJpegCount = expectJpegCount,
            expectedRaw = expectRaw,
            isHdrBurst = hdrActive,
            deviceRotationDegrees = pendingCaptureRotation,
            targetEvOffsets = if (hdrActive) HdrBracketMath.BRACKET_EV_OFFSETS else floatArrayOf(0f),
            fallbackExposureNs = baseExpNs,
            fallbackIso = baseIso,
            info = info,
            callback = cb,
        )
        activeCapture = captureState
        cameraHandler?.postDelayed(captureState.timeoutRunnable, BURST_TIMEOUT_MS)

        try {
            if (hdrActive) {
                val brackets = HdrBracketMath.computeBrackets(
                    baseExposureNs = baseExpNs,
                    baseIso = baseIso,
                    exposureMinNs = info.capabilities.exposureTimeMinNs,
                    exposureMaxNs = info.capabilities.exposureTimeMaxNs,
                    isoMin = info.capabilities.isoMin,
                    isoMax = info.capabilities.isoMax,
                )
                val boostRange = info.cameraCharacteristics.get(
                    CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE,
                )
                val requests = brackets.mapIndexed { idx, bracket ->
                    device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        stillSurf?.let { addTarget(it) }
                        if (expectRaw && idx == 1) {
                            rawSurf?.let { addTarget(it) }
                        }
                        configureCommonParams(this, info, settings)
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        set(CaptureRequest.SENSOR_EXPOSURE_TIME, bracket.exposureTimeNs)
                        set(CaptureRequest.SENSOR_SENSITIVITY, bracket.iso)
                        if (boostRange != null) {
                            set(
                                CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST,
                                lastAutoPostRawBoost.coerceIn(boostRange.lower, boostRange.upper),
                            )
                        }
                        set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                        set(CaptureRequest.JPEG_ORIENTATION, info.sensorOrientation)
                        setTag(idx)
                    }.build()
                }
                session.captureBurst(requests, stillCaptureCallback, cameraHandler)
            } else {
                val captureBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                if (expectJpegCount > 0 && stillSurf != null) {
                    captureBuilder.addTarget(stillSurf)
                }
                if (expectRaw) {
                    rawSurf?.let { captureBuilder.addTarget(it) }
                }
                configureCommonParams(captureBuilder, info, settings)

                if (settings.exposureMode == ExposureMode.SHUTTER_PRIORITY &&
                    info.capabilities.hasFlash &&
                    settings.flashMode == FlashMode.ON
                ) {
                    captureBuilder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
                }

                captureBuilder.set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                captureBuilder.set(CaptureRequest.JPEG_ORIENTATION, info.sensorOrientation)
                captureBuilder.setTag(0)

                session.capture(
                    captureBuilder.build(),
                    stillCaptureCallback,
                    cameraHandler,
                )
            }
        } catch (e: Throwable) {
            Log.e(TAG, "fireStillCaptureRequest failed", e)
            captureState.fail(e)
        }
    }

    private val stillCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val active = activeCapture ?: return
            val tagIdx = (request.tag as? Int) ?: 0
            active.resultsByTag[tagIdx] = result
            active.tryComplete()
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: android.hardware.camera2.CaptureFailure,
        ) {
            val active = activeCapture ?: return
            if (!active.isHdrBurst) {
                active.fail(IllegalStateException("Capture failed (${failure.reason})"))
            }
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
                result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST)?.let {
                    lastAutoPostRawBoost = it
                }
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

            val info = selectedInfo
            if (info != null) {
                val effectiveFocus = FocusMath.resolveEffectiveFocusMode(
                    requested = settings.focusMode,
                    supportsManualFocus = info.capabilities.supportsManualFocus,
                    supportsFaceDetect = info.capabilities.supportsFaceDetect,
                )
                if (tapAfActive) {
                    val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                    if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                        afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED
                    ) {
                        val mapped = if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED) {
                            AfLockState.FOCUSED
                        } else {
                            AfLockState.NOT_FOCUSED
                        }
                        onAfStateChanged(mapped)
                        if (!isAeAfLocked &&
                            (effectiveFocus == FocusMode.AF_C || effectiveFocus == FocusMode.FACE) &&
                            tapAfResetRunnable == null
                        ) {
                            val resume = Runnable { resumeContinuousAfFromTap() }
                            tapAfResetRunnable = resume
                            cameraHandler?.postDelayed(resume, 3500L)
                        }
                    }
                } else if (effectiveFocus == FocusMode.FACE && !isAeAfLocked) {
                    val now = System.currentTimeMillis()
                    val faces = result.get(CaptureResult.STATISTICS_FACES)
                    if (!faces.isNullOrEmpty()) {
                        lastFaceSeenMs = now
                        val bestFace = faces.maxByOrNull { f ->
                            f.bounds.width().toLong() * f.bounds.height().toLong()
                        }
                        if (bestFace != null) {
                            val active = info.activeArraySize
                            val b = bestFace.bounds
                            val clamped = Rect(
                                b.left.coerceIn(active.left, active.right - 2),
                                b.top.coerceIn(active.top, active.bottom - 2),
                                b.right.coerceIn(active.left + 2, active.right),
                                b.bottom.coerceIn(active.top + 2, active.bottom),
                            )
                            val cx = clamped.centerX()
                            val cy = clamped.centerY()
                            val moveThreshold = (minOf(active.width(), active.height()) * 0.04f).roundToInt()
                            val movedEnough = abs(cx - lastFaceCenterX) > moveThreshold ||
                                abs(cy - lastFaceCenterY) > moveThreshold
                            if ((now - lastFaceUpdateMs) > 250L && (faceMeteringRegions == null || movedEnough)) {
                                lastFaceUpdateMs = now
                                lastFaceCenterX = cx
                                lastFaceCenterY = cy
                                faceMeteringRegions = arrayOf(
                                    MeteringRectangle(clamped, MeteringRectangle.METERING_WEIGHT_MAX),
                                )
                                applyRepeatingRequest()
                            }
                        }
                    } else if (faceMeteringRegions != null && (now - lastFaceSeenMs) > 1500L) {
                        faceMeteringRegions = null
                        applyRepeatingRequest()
                    }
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
        val active = activeCapture
        try {
            val buffer = image.planes[0].buffer
            val bytes = ByteArray(buffer.remaining())
            buffer.get(bytes)
            val timestamp = image.timestamp
            if (active != null && !active.completed) {
                active.receivedJpegs.add(ReceivedJpeg(timestampNs = timestamp, bytes = bytes))
                active.tryComplete()
            }
        } catch (e: Throwable) {
            active?.fail(e)
        } finally {
            image.close()
        }
    }

    private val rawListener = ImageReader.OnImageAvailableListener { reader ->
        val image = reader.acquireNextImage() ?: return@OnImageAvailableListener
        val active = activeCapture
        if (active == null || active.completed || !active.expectedRaw) {
            image.close()
            return@OnImageAvailableListener
        }
        active.pendingRawImage?.close()
        active.pendingRawImage = image
        active.tryComplete()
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
        val halfBox = (minOf(visibleW, visibleH) * 0.10f).roundToInt().coerceAtLeast(32)

        return Rect(
            (cx - halfBox).coerceIn(active.left, active.right - 2),
            (cy - halfBox).coerceIn(active.top, active.bottom - 2),
            (cx + halfBox).coerceIn(active.left + 2, active.right),
            (cy + halfBox).coerceIn(active.top + 2, active.bottom),
        )
    }
}
