package com.silver.camera.model

import android.net.Uri

enum class FlashMode {
    OFF,
    AUTO,
    ON;

    fun next(): FlashMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

enum class GridOverlayMode {
    OFF,
    RULE_OF_THIRDS,
    CROSSHAIR;

    fun next(): GridOverlayMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

enum class ActiveDrawer {
    NONE,
    FILM,
    EXPOSURE,
    WHITE_BALANCE,
    GRAIN,
    FOCUS,
    ZOOM,
    TOP_MENU,
}

enum class LensFacing {
    BACK,
    FRONT,
}

data class FocusIndicatorState(
    val xFraction: Float,
    val yFraction: Float,
    val isLocked: Boolean,
    val id: Long,
    val afState: AfLockState = AfLockState.IDLE,
)

data class CameraCapabilities(
    val base35mmFocalLength: Float = FocalLengthMath.DEFAULT_BASE_35MM,
    val minZoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 5.0f,
    val evMinIndex: Int = -6,
    val evMaxIndex: Int = 6,
    val evStep: Float = 1f / 3f,
    val exposureTimeMinNs: Long = 250_000L,
    val exposureTimeMaxNs: Long = 1_000_000_000L,
    val isoMin: Int = 50,
    val isoMax: Int = 3200,
    val supportsManualSensor: Boolean = true,
    val supportsRaw: Boolean = false,
    val supportsManualFocus: Boolean = true,
    val supportsFaceDetect: Boolean = true,
    val minFocusDistanceDiopters: Float = 10.0f,
    val hasFlash: Boolean = true,
    val hasFrontCamera: Boolean = true,
    val supportedShutterStops: List<ShutterSpeedStop> = ShutterSpeedTable.ALL_STOPS,
) {
    val focalLengthRangeMm: ClosedFloatingPointRange<Float>
        get() = FocalLengthMath.focalLengthRangeMm(
            base35mm = base35mmFocalLength,
            minZoomRatio = minZoomRatio,
            maxZoomRatio = maxZoomRatio,
        )

    val primeStopsMm: List<Int>
        get() = FocalLengthMath.availablePrimeStops(focalLengthRangeMm)

    val minEv: Float get() = (evMinIndex * evStep).coerceAtLeast(-2.0f)
    val maxEv: Float get() = (evMaxIndex * evStep).coerceAtMost(2.0f)
}

data class CameraUiState(
    val filmStock: FilmStock = FilmStock.COLOR_200,
    val activeFilterId: String = FilmPresetOption.builtInId(FilmStock.COLOR_200),
    val customFilters: List<CustomFilmFilter> = emptyList(),
    val hiddenBuiltInStocks: Set<FilmStock> = emptySet(),
    val halationEnabled: Boolean = false,
    val hdrMode: HdrMode = HdrMode.OFF,
    val captureFormat: CaptureFormat = CaptureFormat.JPEG,
    val filterDialogState: FilterDialogState? = null,
    val bwFilter: BwLightFilter = BwLightFilter.NONE,
    val aspectFrame: AspectFrame = AspectFrame.RATIO_3_2,
    val exposureMode: ExposureMode = ExposureMode.AUTO,
    val evCompensation: Float = 0.0f,
    val selectedShutterStop: ShutterSpeedStop = ShutterSpeedTable.nearestStop(8_000_000L),
    val meteredIso: Int = 200,
    val liveShutterNs: Long = 8_000_000L,
    val exposureLimitState: ExposureLimitState = ExposureLimitState.OPTIMAL,
    val whiteBalanceMode: WhiteBalanceMode = WhiteBalanceMode.FILM,
    val customWbKelvin: Int = WhiteBalanceMath.DAYLIGHT_ANCHOR_KELVIN,
    val grainAmount: Float = GrainMath.defaultAmountFor(FilmStock.COLOR_200),
    val grainSize: Float = GrainMath.defaultSizeFor(FilmStock.COLOR_200),
    val isCustomGrain: Boolean = false,
    val focalLengthMm: Float = 24.0f,
    val zoomRatio: Float = 1.0f,
    val flashMode: FlashMode = FlashMode.OFF,
    val gridOverlayMode: GridOverlayMode = GridOverlayMode.OFF,
    val lensFacing: LensFacing = LensFacing.BACK,
    val activeDrawer: ActiveDrawer = ActiveDrawer.NONE,
    val capabilities: CameraCapabilities = CameraCapabilities(),
    val snappedDeviceRotation: Int = 0,
    val iconRotationDegrees: Float = 0f,
    val lastPhotoUri: Uri? = null,
    val lastPhotoThumbnailVersion: Long = 0L,
    val isCapturing: Boolean = false,
    val shutterFlashTick: Long = 0L,
    val focusIndicator: FocusIndicatorState? = null,
    val isAeAfLocked: Boolean = false,
    val focusMode: FocusMode = FocusMode.AF_C,
    val manualFocusPosition: Float = 0.72f,
    val afLockState: AfLockState = AfLockState.IDLE,
    val statusNotice: String? = null,
) {
    val visibleFilmPresets: List<FilmPresetOption>
        get() {
            val builtIns = FilmStock.entries
                .filter { it !in hiddenBuiltInStocks }
                .map { FilmPresetOption.fromBuiltIn(it) }
            val customs = customFilters.map { FilmPresetOption.fromCustom(it) }
            val combined = builtIns + customs
            return combined.ifEmpty { listOf(FilmPresetOption.fromBuiltIn(FilmStock.COLOR_200)) }
        }

    val activeFilmPreset: FilmPresetOption
        get() = visibleFilmPresets.firstOrNull { it.id == activeFilterId }
            ?: visibleFilmPresets.first()

    val effectiveCaptureFormat: CaptureFormat
        get() = HdrBracketMath.resolveEffectiveCaptureFormat(captureFormat, capabilities.supportsRaw)

    val isHdrEffective: Boolean
        get() = HdrBracketMath.isHdrCaptureActive(
            hdrMode = hdrMode,
            flashMode = flashMode,
            supportsManualSensor = capabilities.supportsManualSensor,
            effectiveFormat = effectiveCaptureFormat,
        )

    val effectiveFocusMode: FocusMode
        get() = FocusMath.resolveEffectiveFocusMode(
            requested = focusMode,
            supportsManualFocus = capabilities.supportsManualFocus,
            supportsFaceDetect = capabilities.supportsFaceDetect,
        )
}
