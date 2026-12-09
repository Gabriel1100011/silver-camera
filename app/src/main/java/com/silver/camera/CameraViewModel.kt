package com.silver.camera

import android.app.Application
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.silver.camera.camera.Camera2Controller
import com.silver.camera.camera.CameraSettingsSnapshot
import com.silver.camera.data.CameraPreferencesRepository
import com.silver.camera.data.MediaStoreRepository
import com.silver.camera.data.PhotoExifMetadata
import com.silver.camera.gl.CaptureProcessConfig
import com.silver.camera.gl.FilmPhotoExporter
import com.silver.camera.gl.FilmPreviewRenderer
import com.silver.camera.gl.FilmRenderConfig
import com.silver.camera.haptics.CameraHaptics
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FocusIndicatorState
import com.silver.camera.model.FocalLengthMath
import com.silver.camera.model.GrainMath
import com.silver.camera.model.LensFacing
import com.silver.camera.model.OrientationRotationMath
import com.silver.camera.model.ShutterSpeedStop
import com.silver.camera.model.ShutterSpeedTable
import com.silver.camera.model.WhiteBalanceMath
import com.silver.camera.model.WhiteBalanceMode
import com.silver.camera.sensor.DeviceOrientationTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsRepo = CameraPreferencesRepository(application)
    private val mediaRepo = MediaStoreRepository(application)
    private val haptics = CameraHaptics(application)
    private val orientationTracker = DeviceOrientationTracker(application)

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _lastThumbnail = MutableStateFlow<Bitmap?>(null)
    val lastThumbnail: StateFlow<Bitmap?> = _lastThumbnail.asStateFlow()

    @Volatile
    private var fallbackWbShift: Float = 0f

    private var lastHapticMmInt: Int = 24
    private var lastHapticPrime: Int? = null
    private var lastHapticEvTick: Int = 0
    private var lastHapticShutterNs: Long = 8_000_000L
    private var lastHapticWbKelvin: Int = WhiteBalanceMath.DAYLIGHT_ANCHOR_KELVIN
    private var lastHapticGrainAmountTick: Int = -1
    private var lastHapticGrainSizeTick: Int = -1

    private val cameraController = Camera2Controller(
        context = application,
        onCapabilitiesUpdated = { caps ->
            _uiState.update { state ->
                val clampedShutter = ShutterSpeedTable.nearestStop(
                    exposureTimeNs = state.selectedShutterStop.exposureTimeNs,
                    stops = caps.supportedShutterStops,
                )
                val range = caps.focalLengthRangeMm
                val clampedMm = state.focalLengthMm.coerceIn(range.start, range.endInclusive)
                val zoomRatio = FocalLengthMath.focalLengthMmToZoomRatio(
                    focalLengthMm = clampedMm,
                    base35mm = caps.base35mmFocalLength,
                    minZoomRatio = caps.minZoomRatio,
                    maxZoomRatio = caps.maxZoomRatio,
                )
                state.copy(
                    capabilities = caps,
                    selectedShutterStop = clampedShutter,
                    focalLengthMm = clampedMm,
                    zoomRatio = zoomRatio,
                )
            }
            pushSettingsToCameraAndGl()
        },
        onFallbackWbChanged = { shift ->
            if (abs(shift - fallbackWbShift) > 0.01f) {
                fallbackWbShift = shift
                pushGlConfig()
            }
        },
        onLiveExposureUpdated = { iso, shutterNs, limitState ->
            _uiState.update { state ->
                state.copy(
                    meteredIso = iso,
                    liveShutterNs = shutterNs,
                    exposureLimitState = limitState,
                )
            }
        },
        onError = { msg ->
            _uiState.update { it.copy(statusNotice = msg) }
        },
    )

    val previewRenderer = FilmPreviewRenderer(
        onCameraSurfaceReady = { surfaceTexture ->
            onPreviewSurfaceReady(surfaceTexture)
        },
        onCameraSurfaceDestroyed = {
            cameraController.stop()
        },
    )

    private var activeSurfaceTexture: SurfaceTexture? = null
    private var cameraPermissionGranted: Boolean = false

    init {
        viewModelScope.launch {
            val saved = prefsRepo.settingsFlow.first()
            _uiState.update { state ->
                val stop = ShutterSpeedTable.nearestStop(
                    saved.shutterNs,
                    state.capabilities.supportedShutterStops,
                )
                lastHapticShutterNs = stop.exposureTimeNs
                state.copy(
                    filmStock = saved.filmStock,
                    bwFilter = saved.bwFilter,
                    aspectFrame = saved.aspectFrame,
                    exposureMode = saved.exposureMode,
                    selectedShutterStop = stop,
                    flashMode = saved.flashMode,
                    gridOverlayMode = saved.gridMode,
                    whiteBalanceMode = saved.whiteBalanceMode,
                    customWbKelvin = saved.customWbKelvin,
                    isCustomGrain = saved.isCustomGrain,
                    grainAmount = saved.grainAmount,
                    grainSize = saved.grainSize,
                )
            }
            pushSettingsToCameraAndGl()
            refreshLatestGalleryThumbnail()
        }

        viewModelScope.launch {
            orientationTracker.snappedDegrees.collect { snapped ->
                _uiState.update { state ->
                    val targetIcon = OrientationRotationMath.uiIconTargetRotation(snapped)
                    val continuous = OrientationRotationMath.shortestContinuousAngle(
                        currentAngle = state.iconRotationDegrees,
                        targetNormalizedDegrees = targetIcon,
                    )
                    state.copy(
                        snappedDeviceRotation = snapped,
                        iconRotationDegrees = continuous,
                    )
                }
            }
        }
    }

    fun onStartSession(hasCameraPermission: Boolean) {
        cameraPermissionGranted = hasCameraPermission
        orientationTracker.start()
        val st = activeSurfaceTexture
        if (hasCameraPermission && st != null) {
            cameraController.start(st)
            pushSettingsToCameraAndGl()
        }
    }

    fun onStopSession() {
        orientationTracker.stop()
        cameraController.stop()
    }

    private fun onPreviewSurfaceReady(surfaceTexture: SurfaceTexture) {
        activeSurfaceTexture = surfaceTexture
        if (cameraPermissionGranted) {
            cameraController.start(surfaceTexture)
            pushSettingsToCameraAndGl()
        }
    }

    fun toggleDrawer(drawer: ActiveDrawer) {
        haptics.modeSwitch()
        _uiState.update { state ->
            state.copy(
                activeDrawer = if (state.activeDrawer == drawer) ActiveDrawer.NONE else drawer,
            )
        }
    }

    fun dismissDrawer() {
        if (_uiState.value.activeDrawer != ActiveDrawer.NONE) {
            _uiState.update { it.copy(activeDrawer = ActiveDrawer.NONE) }
        }
    }

    fun selectFilmStock(stock: FilmStock) {
        if (_uiState.value.filmStock == stock) return
        haptics.modeSwitch()
        _uiState.update { state ->
            if (state.isCustomGrain) {
                state.copy(filmStock = stock)
            } else {
                state.copy(
                    filmStock = stock,
                    grainAmount = GrainMath.defaultAmountFor(stock),
                    grainSize = GrainMath.defaultSizeFor(stock),
                )
            }
        }
        pushSettingsToCameraAndGl()
        viewModelScope.launch { prefsRepo.updateFilmStock(stock) }
    }

    fun updateGrainAmount(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        val tick = (clamped * 20f).roundToInt()
        if (tick != lastHapticGrainAmountTick) {
            lastHapticGrainAmountTick = tick
            haptics.dialTick()
        }
        _uiState.update { it.copy(isCustomGrain = true, grainAmount = clamped) }
        pushGlConfig()
        val state = _uiState.value
        viewModelScope.launch { prefsRepo.updateGrain(true, state.grainAmount, state.grainSize) }
    }

    fun updateGrainSize(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        val tick = (clamped * 20f).roundToInt()
        if (tick != lastHapticGrainSizeTick) {
            lastHapticGrainSizeTick = tick
            haptics.dialTick()
        }
        _uiState.update { it.copy(isCustomGrain = true, grainSize = clamped) }
        pushGlConfig()
        val state = _uiState.value
        viewModelScope.launch { prefsRepo.updateGrain(true, state.grainAmount, state.grainSize) }
    }

    fun resetGrainToFilmDefault() {
        haptics.modeSwitch()
        val stock = _uiState.value.filmStock
        val amount = GrainMath.defaultAmountFor(stock)
        val size = GrainMath.defaultSizeFor(stock)
        _uiState.update {
            it.copy(isCustomGrain = false, grainAmount = amount, grainSize = size)
        }
        pushGlConfig()
        viewModelScope.launch { prefsRepo.updateGrain(false, amount, size) }
    }

    fun selectBwFilter(filter: BwLightFilter) {
        if (_uiState.value.bwFilter == filter) return
        haptics.dialTick()
        _uiState.update { it.copy(bwFilter = filter) }
        pushGlConfig()
        viewModelScope.launch { prefsRepo.updateBwFilter(filter) }
    }

    fun cycleBwFilter() {
        selectBwFilter(_uiState.value.bwFilter.next())
    }

    fun selectAspectFrame(frame: AspectFrame) {
        if (_uiState.value.aspectFrame == frame) return
        haptics.modeSwitch()
        _uiState.update { it.copy(aspectFrame = frame) }
        pushGlConfig()
        viewModelScope.launch { prefsRepo.updateAspectFrame(frame) }
    }

    fun selectExposureMode(mode: ExposureMode) {
        if (_uiState.value.exposureMode == mode) return
        haptics.modeSwitch()
        _uiState.update { it.copy(exposureMode = mode) }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateExposureMode(mode) }
    }

    fun updateEvCompensation(ev: Float) {
        val caps = _uiState.value.capabilities
        val clamped = ev.coerceIn(caps.minEv, caps.maxEv)
        val tick = (clamped * 3f).roundToInt()
        if (tick != lastHapticEvTick) {
            lastHapticEvTick = tick
            haptics.dialTick()
        }
        _uiState.update { it.copy(evCompensation = clamped) }
        pushCameraSettings()
    }

    fun selectShutterStop(stop: ShutterSpeedStop) {
        if (stop.exposureTimeNs != lastHapticShutterNs) {
            lastHapticShutterNs = stop.exposureTimeNs
            haptics.dialTick()
        }
        _uiState.update { it.copy(selectedShutterStop = stop) }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateShutterNs(stop.exposureTimeNs) }
    }

    fun selectWhiteBalanceMode(mode: WhiteBalanceMode) {
        if (_uiState.value.whiteBalanceMode == mode) return
        haptics.modeSwitch()
        _uiState.update { it.copy(whiteBalanceMode = mode) }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateWhiteBalanceMode(mode) }
    }

    fun updateCustomWbKelvin(rawKelvin: Float) {
        val snapped = WhiteBalanceMath.snapKelvin(rawKelvin)
        if (snapped != lastHapticWbKelvin) {
            lastHapticWbKelvin = snapped
            haptics.dialTick()
        }
        _uiState.update {
            it.copy(
                whiteBalanceMode = WhiteBalanceMode.CUSTOM,
                customWbKelvin = snapped,
            )
        }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateCustomWbKelvin(snapped) }
    }

    fun selectWbKelvinPreset(kelvin: Int) {
        val snapped = WhiteBalanceMath.snapKelvin(kelvin.toFloat())
        lastHapticWbKelvin = snapped
        haptics.zoomPrimeDetent()
        _uiState.update {
            it.copy(
                whiteBalanceMode = WhiteBalanceMode.CUSTOM,
                customWbKelvin = snapped,
            )
        }
        pushCameraSettings()
        viewModelScope.launch {
            prefsRepo.updateWhiteBalanceMode(WhiteBalanceMode.CUSTOM)
            prefsRepo.updateCustomWbKelvin(snapped)
        }
    }

    fun updateFocalLengthFromRuler(rawMm: Float) {
        val caps = _uiState.value.capabilities
        val range = caps.focalLengthRangeMm
        val clampedRaw = rawMm.coerceIn(range.start, range.endInclusive)
        val snappedMm = FocalLengthMath.applyPrimeMagneticDetent(
            rawMm = clampedRaw,
            primes = caps.primeStopsMm,
        )
        applyFocalLengthMm(snappedMm)
    }

    fun selectPrimeStop(primeMm: Int) {
        haptics.zoomPrimeDetent()
        lastHapticPrime = primeMm
        lastHapticMmInt = primeMm
        applyFocalLengthMm(primeMm.toFloat())
    }

    fun applyPinchZoom(multiplier: Float) {
        val current = _uiState.value
        val range = current.capabilities.focalLengthRangeMm
        val targetMm = (current.focalLengthMm * multiplier).coerceIn(range.start, range.endInclusive)
        applyFocalLengthMm(targetMm)
    }

    fun applyQuickSwipeZoom(deltaPx: Float) {
        val current = _uiState.value
        val range = current.capabilities.focalLengthRangeMm
        val span = (range.endInclusive - range.start).coerceAtLeast(1f)
        val deltaMm = (deltaPx / 260f) * span
        val targetMm = FocalLengthMath.applyPrimeMagneticDetent(
            rawMm = (current.focalLengthMm + deltaMm).coerceIn(range.start, range.endInclusive),
            primes = current.capabilities.primeStopsMm,
            snapRadiusMm = 0.55f,
        )
        applyFocalLengthMm(targetMm)
    }

    private fun applyFocalLengthMm(targetMm: Float) {
        val caps = _uiState.value.capabilities
        val range = caps.focalLengthRangeMm
        val clampedMm = targetMm.coerceIn(range.start, range.endInclusive)
        val zoomRatio = FocalLengthMath.focalLengthMmToZoomRatio(
            focalLengthMm = clampedMm,
            base35mm = caps.base35mmFocalLength,
            minZoomRatio = caps.minZoomRatio,
            maxZoomRatio = caps.maxZoomRatio,
        )

        val primes = caps.primeStopsMm
        val activePrime = primes.firstOrNull { abs(it - clampedMm) <= 0.45f }
        if (activePrime != null && activePrime != lastHapticPrime) {
            lastHapticPrime = activePrime
            lastHapticMmInt = activePrime
            haptics.zoomPrimeDetent()
        } else {
            if (activePrime == null) lastHapticPrime = null
            val mmInt = clampedMm.roundToInt()
            if (mmInt != lastHapticMmInt) {
                lastHapticMmInt = mmInt
                haptics.zoomMinorTick()
            }
        }

        _uiState.update { state ->
            state.copy(focalLengthMm = clampedMm, zoomRatio = zoomRatio)
        }
        pushCameraSettings()
    }

    fun cycleFlashMode() {
        haptics.modeSwitch()
        val next = _uiState.value.flashMode.next()
        _uiState.update { it.copy(flashMode = next) }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateFlashMode(next) }
    }

    fun cycleGridMode() {
        haptics.modeSwitch()
        val next = _uiState.value.gridOverlayMode.next()
        _uiState.update { it.copy(gridOverlayMode = next) }
        viewModelScope.launch { prefsRepo.updateGridMode(next) }
    }

    fun switchCameraLens() {
        haptics.modeSwitch()
        val next = if (_uiState.value.lensFacing == LensFacing.BACK) {
            LensFacing.FRONT
        } else {
            LensFacing.BACK
        }
        _uiState.update {
            it.copy(
                lensFacing = next,
                isAeAfLocked = false,
                focusIndicator = null,
            )
        }
        pushCameraSettings()
    }

    fun tapToFocus(normX: Float, normY: Float, lockAeAf: Boolean) {
        if (lockAeAf) {
            haptics.focusLock()
        } else {
            haptics.dialTick()
        }
        _uiState.update {
            it.copy(
                isAeAfLocked = lockAeAf,
                focusIndicator = FocusIndicatorState(
                    xFraction = normX,
                    yFraction = normY,
                    isLocked = lockAeAf,
                    id = System.nanoTime(),
                ),
            )
        }
        val (sensorX, sensorY) = AspectCropMath.mapDisplayTapToSensorNorm(
            tapX = normX,
            tapY = normY,
            sourceAspectRatio = 0.75f,
            frame = _uiState.value.aspectFrame,
        )
        cameraController.triggerTapToFocus(sensorX, sensorY, lockAeAf)
    }

    fun unlockAeAf() {
        haptics.modeSwitch()
        _uiState.update {
            it.copy(isAeAfLocked = false, focusIndicator = null)
        }
        cameraController.unlockAeAf()
    }

    fun capturePhoto() {
        val current = _uiState.value
        if (current.isCapturing) return

        haptics.shutterPress()
        _uiState.update {
            it.copy(
                isCapturing = true,
                shutterFlashTick = it.shutterFlashTick + 1L,
                activeDrawer = ActiveDrawer.NONE,
            )
        }

        val captureRotation = current.snappedDeviceRotation
        val captureStock = current.filmStock
        val captureFilter = current.bwFilter
        val captureFrame = current.aspectFrame
        val captureExposureMode = current.exposureMode
        val captureFocalMm = current.focalLengthMm
        val captureWbShift = fallbackWbShift
        val captureGrainStrength = GrainMath.amountToShaderStrength(current.grainAmount)
        val captureGrainGridSize = GrainMath.sizeToGrainGrid(current.grainSize)
        val captureWbSummary = when (current.whiteBalanceMode) {
            WhiteBalanceMode.FILM -> "${captureStock.wbLabel} (Film)"
            WhiteBalanceMode.AUTO -> "Auto"
            WhiteBalanceMode.CUSTOM -> WhiteBalanceMath.formatKelvin(current.customWbKelvin)
        }

        cameraController.captureStill(captureRotation) { result ->
            result.onSuccess { raw ->
                viewModelScope.launch {
                    runCatching {
                        val processedBytes = FilmPhotoExporter.processAndExport(
                            jpegBytes = raw.jpegBytes,
                            config = CaptureProcessConfig(
                                filmStock = captureStock,
                                bwFilter = captureFilter,
                                aspectFrame = captureFrame,
                                fallbackWbShift = captureWbShift,
                                isFrontFacing = raw.isFrontFacing,
                                deviceRotationDegrees = raw.deviceRotationDegrees,
                                grainStrength = captureGrainStrength,
                                grainGridSize = captureGrainGridSize,
                            ),
                        )
                        val savedUri = mediaRepo.savePhotoWithExif(
                            jpegBytes = processedBytes,
                            metadata = PhotoExifMetadata(
                                filmStock = captureStock,
                                bwFilter = captureFilter,
                                aspectFrame = captureFrame,
                                exposureMode = captureExposureMode,
                                exposureTimeNs = raw.exposureTimeNs,
                                iso = raw.iso,
                                focalLength35mm = captureFocalMm,
                                whiteBalanceSummary = captureWbSummary,
                            ),
                        )
                        val thumb = mediaRepo.loadThumbnail(savedUri, 160)
                        _lastThumbnail.value = thumb
                        _uiState.update { state ->
                            state.copy(
                                isCapturing = false,
                                lastPhotoUri = savedUri,
                                lastPhotoThumbnailVersion = state.lastPhotoThumbnailVersion + 1L,
                            )
                        }
                    }.onFailure { err ->
                        _uiState.update {
                            it.copy(
                                isCapturing = false,
                                statusNotice = err.message ?: "Failed to save photo",
                            )
                        }
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        statusNotice = err.message ?: "Capture failed",
                    )
                }
            }
        }
    }

    fun clearStatusNotice() {
        _uiState.update { it.copy(statusNotice = null) }
    }

    private fun refreshLatestGalleryThumbnail() {
        viewModelScope.launch {
            val uri = mediaRepo.loadLatestPhotoUri() ?: return@launch
            val thumb = mediaRepo.loadThumbnail(uri, 160)
            _lastThumbnail.value = thumb
            _uiState.update { it.copy(lastPhotoUri = uri) }
        }
    }

    private fun pushSettingsToCameraAndGl() {
        pushCameraSettings()
        pushGlConfig()
    }

    private fun pushCameraSettings() {
        val state = _uiState.value
        cameraController.updateSettings(
            CameraSettingsSnapshot(
                filmStock = state.filmStock,
                exposureMode = state.exposureMode,
                evCompensation = state.evCompensation,
                shutterSpeedNs = state.selectedShutterStop.exposureTimeNs,
                zoomRatio = state.zoomRatio,
                flashMode = state.flashMode,
                lensFacing = state.lensFacing,
                whiteBalanceMode = state.whiteBalanceMode,
                customWbKelvin = state.customWbKelvin,
            ),
        )
    }

    private fun pushGlConfig() {
        val state = _uiState.value
        previewRenderer.updateConfig(
            FilmRenderConfig(
                filmStock = state.filmStock,
                bwFilter = state.bwFilter,
                aspectFrame = state.aspectFrame,
                fallbackWbShift = fallbackWbShift,
                grainStrength = GrainMath.amountToShaderStrength(state.grainAmount),
                grainGridSize = GrainMath.sizeToGrainGrid(state.grainSize),
            ),
        )
    }

    override fun onCleared() {
        super.onCleared()
        onStopSession()
    }
}
