package com.silver.camera

import android.app.Application
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.silver.camera.camera.Camera2Controller
import com.silver.camera.camera.CameraSettingsSnapshot
import com.silver.camera.data.CameraPreferencesRepository
import com.silver.camera.data.CustomFilterRepository
import com.silver.camera.data.DngParseException
import com.silver.camera.data.DngXmpParser
import com.silver.camera.data.MediaStoreRepository
import com.silver.camera.data.PhotoExifMetadata
import com.silver.camera.gl.CaptureProcessConfig
import com.silver.camera.gl.DngLutGenerator
import com.silver.camera.gl.FilmPhotoExporter
import com.silver.camera.gl.FilmPreviewRenderer
import com.silver.camera.gl.FilmRenderConfig
import com.silver.camera.haptics.CameraHaptics
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AfLockState
import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.AwbTarget
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.CaptureFormat
import com.silver.camera.model.CustomFilmFilter
import com.silver.camera.model.CustomWbTarget
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmPresetOption
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FilterDialogState
import com.silver.camera.model.FlashMode
import com.silver.camera.model.FocusIndicatorState
import com.silver.camera.model.FocusMath
import com.silver.camera.model.FocusMode
import com.silver.camera.model.FocalLengthMath
import com.silver.camera.model.GrainMath
import com.silver.camera.model.HdrBracketMath
import com.silver.camera.model.HdrMode
import com.silver.camera.model.LensFacing
import com.silver.camera.model.OrientationRotationMath
import com.silver.camera.model.ShutterSpeedStop
import com.silver.camera.model.ShutterSpeedTable
import com.silver.camera.model.WhiteBalanceMath
import com.silver.camera.model.WhiteBalanceMode
import com.silver.camera.sensor.DeviceOrientationTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

class CameraViewModel(application: Application) : AndroidViewModel(application) {

    private val prefsRepo = CameraPreferencesRepository(application)
    private val customFilterRepo = CustomFilterRepository(application)
    private val mediaRepo = MediaStoreRepository(application)
    private val haptics = CameraHaptics(application)
    private val orientationTracker = DeviceOrientationTracker(application)

    private val lutCache = mutableMapOf<String, Pair<Long, ByteArray>>()
    private var nextLutVersion = 1L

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
    private var lastHapticFocusTick: Int = -1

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
        onAfStateChanged = { afState ->
            if (afState == AfLockState.FOCUSED) {
                haptics.dialTick()
            }
            _uiState.update { state ->
                state.copy(
                    afLockState = afState,
                    focusIndicator = state.focusIndicator?.copy(afState = afState),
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
            val customList = customFilterRepo.loadFilters()
            _uiState.update { state ->
                val stop = ShutterSpeedTable.nearestStop(
                    saved.shutterNs,
                    state.capabilities.supportedShutterStops,
                )
                lastHapticShutterNs = stop.exposureTimeNs
                val provisional = state.copy(
                    filmStock = saved.filmStock,
                    activeFilterId = saved.activeFilterId,
                    customFilters = customList,
                    hiddenBuiltInStocks = saved.hiddenBuiltInStocks,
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
                val active = provisional.activeFilmPreset
                val resolvedHalation = if (saved.hasStoredHalation) {
                    saved.halationEnabled
                } else {
                    active.defaultHalation
                }
                provisional.copy(
                    activeFilterId = active.id,
                    filmStock = active.builtInStock ?: provisional.filmStock,
                    halationEnabled = resolvedHalation,
                    hdrMode = saved.hdrMode,
                    captureFormat = saved.captureFormat,
                    focusMode = saved.focusMode,
                    manualFocusPosition = saved.manualFocusPosition,
                )
            }
            val activeCustom = _uiState.value.activeFilmPreset.customFilter
            if (activeCustom != null) {
                ensureLutBaked(activeCustom)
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
        selectFilmPreset(FilmPresetOption.fromBuiltIn(stock))
    }

    fun selectFilmPreset(option: FilmPresetOption) {
        if (_uiState.value.activeFilterId == option.id) return
        haptics.modeSwitch()
        val halation = option.defaultHalation
        _uiState.update { state ->
            val updatedStock = option.builtInStock ?: state.filmStock
            if (state.isCustomGrain) {
                state.copy(
                    filmStock = updatedStock,
                    activeFilterId = option.id,
                    halationEnabled = halation,
                )
            } else {
                state.copy(
                    filmStock = updatedStock,
                    activeFilterId = option.id,
                    halationEnabled = halation,
                    grainAmount = option.defaultGrainAmount,
                    grainSize = option.defaultGrainSize,
                )
            }
        }
        val custom = option.customFilter
        if (custom != null && !lutCache.containsKey(custom.id)) {
            viewModelScope.launch {
                ensureLutBaked(custom)
                pushSettingsToCameraAndGl()
            }
        } else {
            pushSettingsToCameraAndGl()
        }
        viewModelScope.launch {
            option.builtInStock?.let { prefsRepo.updateFilmStock(it) }
            prefsRepo.updateActiveFilterId(option.id)
            prefsRepo.updateHalation(halation)
        }
    }

    fun toggleHalation() {
        haptics.modeSwitch()
        val next = !_uiState.value.halationEnabled
        _uiState.update { it.copy(halationEnabled = next) }
        pushGlConfig()
        viewModelScope.launch { prefsRepo.updateHalation(next) }
    }

    fun openFilterActions(option: FilmPresetOption) {
        haptics.modeSwitch()
        val dialog = when {
            option.customFilter != null -> FilterDialogState.EditCustom(option.customFilter)
            option.builtInStock != null -> FilterDialogState.BuiltInActions(option.builtInStock)
            else -> return
        }
        _uiState.update { it.copy(filterDialogState = dialog) }
    }

    fun dismissFilterDialog() {
        _uiState.update { it.copy(filterDialogState = null) }
    }

    fun importDngFromUri(uri: Uri) {
        viewModelScope.launch {
            val fileName = resolveDisplayName(uri)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = getApplication<Application>().contentResolver
                    resolver.openInputStream(uri)?.use { stream ->
                        DngXmpParser.parseFromStream(stream)
                    } ?: throw DngParseException("Unable to open selected file.")
                }
            }
            result.onSuccess { recipe ->
                val (suggestedName, suggestedShort) = DngXmpParser.suggestFilterNames(fileName)
                haptics.modeSwitch()
                _uiState.update {
                    it.copy(
                        filterDialogState = FilterDialogState.CreateFromDng(
                            sourceFileName = fileName ?: "DNG Preset",
                            recipe = recipe,
                            suggestedName = suggestedName,
                            suggestedShortLabel = suggestedShort,
                        ),
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusNotice = err.message ?: "Could not read DNG edits.")
                }
            }
        }
    }

    fun saveNewCustomFilter(
        displayName: String,
        shortLabel: String,
        accentColorArgb: Long,
        wbTarget: CustomWbTarget,
        defaultHalation: Boolean,
    ) {
        val pending = _uiState.value.filterDialogState as? FilterDialogState.CreateFromDng ?: return
        val recipe = pending.recipe
        val cleanName = displayName.trim().ifEmpty { pending.suggestedName }.take(24)
        val cleanShort = shortLabel.trim().ifEmpty { pending.suggestedShortLabel }.take(5).uppercase()
        val grainAmt = recipe.grainAmount?.let { (it / 100f).coerceIn(0f, 1f) } ?: 0.25f
        val grainSz = recipe.grainSize?.let { (it / 100f).coerceIn(0f, 1f) } ?: 0.10f
        val newFilter = CustomFilmFilter(
            id = "custom:${UUID.randomUUID()}",
            displayName = cleanName,
            shortLabel = cleanShort,
            accentColorArgb = accentColorArgb,
            wbTarget = wbTarget,
            fixedKelvin = if (wbTarget == CustomWbTarget.DNG_TEMPERATURE) recipe.temperatureKelvin else null,
            defaultHalation = defaultHalation,
            defaultGrainAmount = grainAmt,
            defaultGrainSize = grainSz,
            supportsBwFilters = recipe.convertToGrayscale,
            recipe = recipe,
        )
        viewModelScope.launch {
            ensureLutBaked(newFilter)
            val updatedList = _uiState.value.customFilters + newFilter
            customFilterRepo.saveFilters(updatedList)
            haptics.modeSwitch()
            _uiState.update { state ->
                state.copy(
                    customFilters = updatedList,
                    activeFilterId = newFilter.id,
                    halationEnabled = newFilter.defaultHalation,
                    isCustomGrain = false,
                    grainAmount = newFilter.defaultGrainAmount,
                    grainSize = newFilter.defaultGrainSize,
                    filterDialogState = null,
                    statusNotice = "Added ${newFilter.displayName}",
                )
            }
            pushSettingsToCameraAndGl()
            prefsRepo.updateActiveFilterId(newFilter.id)
            prefsRepo.updateHalation(newFilter.defaultHalation)
            prefsRepo.updateGrain(false, newFilter.defaultGrainAmount, newFilter.defaultGrainSize)
        }
    }

    fun updateCustomFilter(
        id: String,
        displayName: String,
        shortLabel: String,
        accentColorArgb: Long,
        wbTarget: CustomWbTarget,
        defaultHalation: Boolean,
    ) {
        val existing = _uiState.value.customFilters.firstOrNull { it.id == id } ?: return
        val updated = existing.copy(
            displayName = displayName.trim().ifEmpty { existing.displayName }.take(24),
            shortLabel = shortLabel.trim().ifEmpty { existing.shortLabel }.take(5).uppercase(),
            accentColorArgb = accentColorArgb,
            wbTarget = wbTarget,
            fixedKelvin = if (wbTarget == CustomWbTarget.DNG_TEMPERATURE) existing.recipe.temperatureKelvin else null,
            defaultHalation = defaultHalation,
        )
        val updatedList = _uiState.value.customFilters.map { if (it.id == id) updated else it }
        _uiState.update { state ->
            state.copy(
                customFilters = updatedList,
                filterDialogState = null,
                halationEnabled = if (state.activeFilterId == id) defaultHalation else state.halationEnabled,
            )
        }
        pushSettingsToCameraAndGl()
        viewModelScope.launch {
            customFilterRepo.saveFilters(updatedList)
            if (_uiState.value.activeFilterId == id) {
                prefsRepo.updateHalation(defaultHalation)
            }
        }
    }

    fun deleteCustomFilter(id: String) {
        val state = _uiState.value
        val presets = state.visibleFilmPresets
        if (presets.size <= 1 && presets.firstOrNull()?.id == id) {
            _uiState.update { it.copy(statusNotice = "Keep at least one film style visible.") }
            return
        }
        val updatedList = state.customFilters.filterNot { it.id == id }
        lutCache.remove(id)
        val provisional = state.copy(
            customFilters = updatedList,
            filterDialogState = null,
        )
        val nextActive = provisional.activeFilmPreset
        _uiState.update {
            provisional.copy(
                activeFilterId = nextActive.id,
                filmStock = nextActive.builtInStock ?: provisional.filmStock,
                halationEnabled = if (state.activeFilterId == id) nextActive.defaultHalation else provisional.halationEnabled,
            )
        }
        pushSettingsToCameraAndGl()
        viewModelScope.launch {
            customFilterRepo.saveFilters(updatedList)
            prefsRepo.updateActiveFilterId(nextActive.id)
        }
    }

    fun hideBuiltInStock(stock: FilmStock) {
        val state = _uiState.value
        val presets = state.visibleFilmPresets
        val targetId = FilmPresetOption.builtInId(stock)
        if (presets.size <= 1 && presets.firstOrNull()?.id == targetId) {
            _uiState.update { it.copy(statusNotice = "Keep at least one film style visible.") }
            return
        }
        val newHidden = state.hiddenBuiltInStocks + stock
        val provisional = state.copy(
            hiddenBuiltInStocks = newHidden,
            filterDialogState = null,
        )
        val nextActive = provisional.activeFilmPreset
        _uiState.update {
            provisional.copy(
                activeFilterId = nextActive.id,
                filmStock = nextActive.builtInStock ?: provisional.filmStock,
                halationEnabled = if (state.activeFilterId == targetId) nextActive.defaultHalation else provisional.halationEnabled,
            )
        }
        val custom = nextActive.customFilter
        if (custom != null && !lutCache.containsKey(custom.id)) {
            viewModelScope.launch {
                ensureLutBaked(custom)
                pushSettingsToCameraAndGl()
            }
        } else {
            pushSettingsToCameraAndGl()
        }
        viewModelScope.launch {
            prefsRepo.updateHiddenBuiltInStocks(newHidden)
            prefsRepo.updateActiveFilterId(nextActive.id)
        }
    }

    fun restoreHiddenBuiltInStocks() {
        haptics.modeSwitch()
        _uiState.update { it.copy(hiddenBuiltInStocks = emptySet(), filterDialogState = null) }
        viewModelScope.launch { prefsRepo.updateHiddenBuiltInStocks(emptySet()) }
    }

    private suspend fun ensureLutBaked(filter: CustomFilmFilter): Pair<Long, ByteArray> {
        lutCache[filter.id]?.let { return it }
        val bytes = withContext(Dispatchers.Default) {
            DngLutGenerator.bakeRgb8Lut(filter.recipe)
        }
        val entry = (nextLutVersion++) to bytes
        lutCache[filter.id] = entry
        return entry
    }

    private fun resolveDisplayName(uri: Uri): String? {
        val resolver = getApplication<Application>().contentResolver
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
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
        val active = _uiState.value.activeFilmPreset
        val amount = active.defaultGrainAmount
        val size = active.defaultGrainSize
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
        val state = _uiState.value
        val next = state.flashMode.next()
        val disableHdr = next == FlashMode.ON && state.hdrMode == HdrMode.ON
        _uiState.update {
            it.copy(
                flashMode = next,
                hdrMode = if (disableHdr) HdrMode.OFF else it.hdrMode,
                statusNotice = if (disableHdr) "HDR turned off while Flash is ON" else it.statusNotice,
            )
        }
        pushCameraSettings()
        viewModelScope.launch {
            prefsRepo.updateFlashMode(next)
            if (disableHdr) prefsRepo.updateHdrMode(HdrMode.OFF)
        }
    }

    fun toggleHdrMode() {
        val state = _uiState.value
        val next = if (state.hdrMode == HdrMode.ON) HdrMode.OFF else HdrMode.ON
        if (next == HdrMode.ON) {
            if (!state.capabilities.supportsManualSensor) {
                _uiState.update { it.copy(statusNotice = "HDR requires manual sensor support") }
                return
            }
            if (state.flashMode == FlashMode.ON) {
                _uiState.update { it.copy(statusNotice = "Turn off Flash to enable HDR") }
                return
            }
        }
        haptics.modeSwitch()
        _uiState.update { it.copy(hdrMode = next) }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateHdrMode(next) }
    }

    fun cycleCaptureFormat() {
        val state = _uiState.value
        if (!state.capabilities.supportsRaw) return
        haptics.modeSwitch()
        val next = state.captureFormat.next()
        _uiState.update { it.copy(captureFormat = next) }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateCaptureFormat(next) }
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

    fun selectFocusMode(mode: FocusMode) {
        val state = _uiState.value
        if (mode == FocusMode.MANUAL && !state.capabilities.supportsManualFocus) {
            _uiState.update { it.copy(statusNotice = "Manual focus unavailable on this lens") }
            return
        }
        if (mode == FocusMode.FACE && !state.capabilities.supportsFaceDetect) {
            _uiState.update { it.copy(statusNotice = "Face detection unavailable on this lens") }
            return
        }
        haptics.modeSwitch()
        _uiState.update {
            it.copy(
                focusMode = mode,
                isAeAfLocked = false,
                focusIndicator = null,
                afLockState = AfLockState.IDLE,
            )
        }
        pushCameraSettings()
        viewModelScope.launch { prefsRepo.updateFocusMode(mode) }
    }

    fun updateManualFocusPosition(position: Float) {
        val clamped = position.coerceIn(0f, 1f)
        val tick = (clamped * 25f).roundToInt()
        if (tick != lastHapticFocusTick) {
            lastHapticFocusTick = tick
            haptics.dialTick()
        }
        _uiState.update {
            it.copy(
                focusMode = FocusMode.MANUAL,
                manualFocusPosition = clamped,
            )
        }
        pushCameraSettings()
        viewModelScope.launch {
            prefsRepo.updateFocusMode(FocusMode.MANUAL)
            prefsRepo.updateManualFocusPosition(clamped)
        }
    }

    fun selectManualFocusPresetDiopters(diopters: Float) {
        val maxD = _uiState.value.capabilities.minFocusDistanceDiopters
        val pos = FocusMath.dioptersToSlider(diopters, maxD)
        haptics.modeSwitch()
        _uiState.update {
            it.copy(
                focusMode = FocusMode.MANUAL,
                manualFocusPosition = pos,
            )
        }
        pushCameraSettings()
        viewModelScope.launch {
            prefsRepo.updateFocusMode(FocusMode.MANUAL)
            prefsRepo.updateManualFocusPosition(pos)
        }
    }

    fun adjustEvByDelta(deltaEv: Float) {
        val state = _uiState.value
        val caps = state.capabilities
        val nextEv = (state.evCompensation + deltaEv).coerceIn(caps.minEv, caps.maxEv)
        val tick = (nextEv * 3f).roundToInt()
        if (tick != lastHapticEvTick) {
            lastHapticEvTick = tick
            haptics.dialTick()
        }
        _uiState.update { it.copy(evCompensation = nextEv) }
        pushCameraSettings()
    }

    fun tapToFocus(normX: Float, normY: Float, lockAeAf: Boolean) {
        if (lockAeAf) {
            haptics.focusLock()
        } else {
            haptics.dialTick()
        }
        val state = _uiState.value
        val initialAf = if (state.effectiveFocusMode == FocusMode.MANUAL) {
            AfLockState.FOCUSED
        } else {
            AfLockState.SCANNING
        }
        _uiState.update {
            it.copy(
                isAeAfLocked = lockAeAf,
                afLockState = initialAf,
                focusIndicator = FocusIndicatorState(
                    xFraction = normX,
                    yFraction = normY,
                    isLocked = lockAeAf,
                    id = System.nanoTime(),
                    afState = initialAf,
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
            it.copy(
                isAeAfLocked = false,
                focusIndicator = null,
                afLockState = AfLockState.IDLE,
            )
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
        val activePreset = current.activeFilmPreset
        val captureStock = activePreset.builtInStock ?: current.filmStock
        val captureCustom = activePreset.customFilter
        val captureFilter = current.bwFilter
        val captureFrame = current.aspectFrame
        val captureExposureMode = current.exposureMode
        val captureFocalMm = current.focalLengthMm
        val captureWbShift = fallbackWbShift
        val captureGrainStrength = GrainMath.amountToShaderStrength(current.grainAmount)
        val captureGrainGridSize = GrainMath.sizeToGrainGrid(current.grainSize)
        val captureHalationStrength = if (current.halationEnabled) 0.72f else 0f
        val (vignetteStrength, vignetteStart) = when {
            captureCustom != null -> captureCustom.recipe.vignetteUniforms()
            captureStock == FilmStock.COLOR_200 -> 0.15f to 0.08f
            else -> 0.075f to 0.18f
        }
        val captureLutBytes = if (captureCustom != null) {
            lutCache[captureCustom.id]?.second ?: DngLutGenerator.bakeRgb8Lut(captureCustom.recipe)
        } else {
            null
        }
        val captureWbSummary = when (current.whiteBalanceMode) {
            WhiteBalanceMode.FILM -> "${activePreset.wbLabel} (Film)"
            WhiteBalanceMode.AUTO -> "Auto"
            WhiteBalanceMode.CUSTOM -> WhiteBalanceMath.formatKelvin(current.customWbKelvin)
        }

        cameraController.captureStill(captureRotation) { result ->
            result.onSuccess { raw ->
                viewModelScope.launch {
                    runCatching {
                        val baseTimestamp = mediaRepo.newCaptureTimestamp()
                        var savedDngUri: android.net.Uri? = null
                        val dngBytes = raw.dngBytes
                        if (dngBytes != null) {
                            savedDngUri = mediaRepo.saveDng(dngBytes, baseTimestamp = baseTimestamp)
                        }

                        var savedJpegUri: android.net.Uri? = null
                        val processConfig = CaptureProcessConfig(
                            filmStock = captureStock,
                            bwFilter = captureFilter,
                            aspectFrame = captureFrame,
                            fallbackWbShift = captureWbShift,
                            isFrontFacing = raw.isFrontFacing,
                            deviceRotationDegrees = raw.deviceRotationDegrees,
                            grainStrength = captureGrainStrength,
                            grainGridSize = captureGrainGridSize,
                            shaderId = if (captureCustom != null) 3 else captureStock.shaderId,
                            halationStrength = captureHalationStrength,
                            customIsBw = captureCustom?.supportsBwFilters == true,
                            useBwFilterOverride = captureCustom?.supportsBwFilters == true &&
                                captureFilter != BwLightFilter.NONE,
                            vignetteStrength = vignetteStrength,
                            vignetteStart = vignetteStart,
                            customLutBytes = captureLutBytes,
                        )
                        val hdrFrames = raw.hdrFrames
                        val singleJpeg = raw.jpegBytes
                        val processedBytes = when {
                            raw.isHdrCapture && hdrFrames != null && hdrFrames.size >= 3 ->
                                FilmPhotoExporter.processHdrAndExport(hdrFrames, processConfig)
                            singleJpeg != null ->
                                FilmPhotoExporter.processAndExport(singleJpeg, processConfig)
                            else -> null
                        }
                        if (processedBytes != null) {
                            savedJpegUri = mediaRepo.savePhotoWithExif(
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
                                    filmDisplayName = activePreset.displayName,
                                    supportsBwFilters = activePreset.supportsBwFilters,
                                    halationEnabled = current.halationEnabled,
                                    isHdr = raw.isHdrCapture,
                                ),
                                baseTimestamp = baseTimestamp,
                            )
                        }

                        val displayUri = savedJpegUri ?: savedDngUri
                            ?: error("No output image was produced")
                        val thumb = mediaRepo.loadThumbnail(displayUri, 160)
                        _lastThumbnail.value = thumb
                        _uiState.update { state ->
                            state.copy(
                                isCapturing = false,
                                lastPhotoUri = displayUri,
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
        val active = state.activeFilmPreset
        val custom = active.customFilter
        val awbOverride = when (custom?.wbTarget) {
            CustomWbTarget.TUNGSTEN_3200K -> AwbTarget.TUNGSTEN_3200K
            CustomWbTarget.DAYLIGHT_5500K -> AwbTarget.DAYLIGHT_5500K
            else -> null
        }
        cameraController.updateSettings(
            CameraSettingsSnapshot(
                filmStock = active.builtInStock ?: state.filmStock,
                exposureMode = state.exposureMode,
                evCompensation = state.evCompensation,
                shutterSpeedNs = state.selectedShutterStop.exposureTimeNs,
                zoomRatio = state.zoomRatio,
                flashMode = state.flashMode,
                lensFacing = state.lensFacing,
                whiteBalanceMode = state.whiteBalanceMode,
                customWbKelvin = state.customWbKelvin,
                fixedKelvinOverride = if (custom?.wbTarget == CustomWbTarget.DNG_TEMPERATURE) {
                    custom.fixedKelvin
                } else {
                    null
                },
                awbTargetOverride = awbOverride,
                hdrMode = if (state.isHdrEffective) HdrMode.ON else HdrMode.OFF,
                captureFormat = state.effectiveCaptureFormat,
                focusMode = state.effectiveFocusMode,
                manualFocusPosition = state.manualFocusPosition,
            ),
        )
    }

    private fun pushGlConfig() {
        val state = _uiState.value
        val active = state.activeFilmPreset
        val custom = active.customFilter
        val builtIn = active.builtInStock ?: state.filmStock
        val lutEntry = if (custom != null) lutCache[custom.id] else null
        val (vignetteStrength, vignetteStart) = when {
            custom != null -> custom.recipe.vignetteUniforms()
            builtIn == FilmStock.COLOR_200 -> 0.15f to 0.08f
            else -> 0.075f to 0.18f
        }
        previewRenderer.updateConfig(
            FilmRenderConfig(
                filmStock = builtIn,
                bwFilter = state.bwFilter,
                aspectFrame = state.aspectFrame,
                fallbackWbShift = fallbackWbShift,
                grainStrength = GrainMath.amountToShaderStrength(state.grainAmount),
                grainGridSize = GrainMath.sizeToGrainGrid(state.grainSize),
                shaderId = if (custom != null) 3 else builtIn.shaderId,
                halationStrength = if (state.halationEnabled) 0.72f else 0f,
                customIsBw = custom?.supportsBwFilters == true,
                useBwFilterOverride = custom?.supportsBwFilters == true &&
                    state.bwFilter != BwLightFilter.NONE,
                vignetteStrength = vignetteStrength,
                vignetteStart = vignetteStart,
                customLutBytes = lutEntry?.second,
                customLutVersion = lutEntry?.first ?: 0L,
            ),
        )
    }

    override fun onCleared() {
        super.onCleared()
        onStopSession()
    }
}
