package com.silver.camera.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AfLockState
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraCapabilities
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.CaptureFormat
import com.silver.camera.model.CurvePoint
import com.silver.camera.model.CustomFilmFilter
import com.silver.camera.model.CustomWbTarget
import com.silver.camera.model.DngDevelopRecipe
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FilterDialogState
import com.silver.camera.model.FocusIndicatorState
import com.silver.camera.model.FocusMode
import com.silver.camera.model.HdrMode
import com.silver.camera.model.WhiteBalanceMode
import com.silver.camera.ui.theme.SilverCameraTheme

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewColor200Minimal() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.COLOR_200,
                aspectFrame = AspectFrame.RATIO_3_2,
                focalLengthMm = 35f,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewPan400RedFilterDrawer() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.PAN_400,
                bwFilter = BwLightFilter.RED,
                aspectFrame = AspectFrame.XPAN,
                activeDrawer = ActiveDrawer.FILM,
                focalLengthMm = 28f,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewExposureShutterDrawer() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.COLOR_NIGHT_800T,
                exposureMode = ExposureMode.SHUTTER_PRIORITY,
                activeDrawer = ActiveDrawer.EXPOSURE,
                meteredIso = 800,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewZoomRulerDrawer() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.COLOR_200,
                activeDrawer = ActiveDrawer.ZOOM,
                focalLengthMm = 50f,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewWhiteBalanceDrawer() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.COLOR_200,
                whiteBalanceMode = WhiteBalanceMode.CUSTOM,
                customWbKelvin = 4300,
                activeDrawer = ActiveDrawer.WHITE_BALANCE,
                focalLengthMm = 35f,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewGrainDrawer() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.PAN_400,
                activeDrawer = ActiveDrawer.GRAIN,
                isCustomGrain = true,
                grainAmount = 0.65f,
                grainSize = 0.40f,
                focalLengthMm = 35f,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewTopMenuOpen() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.PAN_400,
                bwFilter = BwLightFilter.ORANGE,
                activeDrawer = ActiveDrawer.TOP_MENU,
                isAeAfLocked = true,
                isCustomGrain = true,
                halationEnabled = true,
                hdrMode = HdrMode.ON,
                captureFormat = CaptureFormat.DNG_PLUS_JPEG,
                capabilities = CameraCapabilities(supportsRaw = true),
                focalLengthMm = 35f,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewLandscapeButtons() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.COLOR_200,
                whiteBalanceMode = WhiteBalanceMode.CUSTOM,
                customWbKelvin = 4300,
                focalLengthMm = 35f,
                iconRotationDegrees = 90f,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewCustomFilterDialog() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                activeDrawer = ActiveDrawer.FILM,
                filterDialogState = FilterDialogState.CreateFromDng(
                    sourceFileName = "Portra_400_Warm.dng",
                    recipe = DngDevelopRecipe(
                        exposureEv = 0.25f,
                        contrast = -20f,
                        temperatureKelvin = 5600,
                        hslSat = listOf(0f, 10f, -15f, 0f, 0f, 20f, 0f, 0f),
                        masterCurve = listOf(CurvePoint(0f, 0.03f), CurvePoint(1f, 0.96f)),
                        vignetteAmount = -18f,
                        grainAmount = 35f,
                    ),
                    suggestedName = "Portra 400 Warm",
                    suggestedShortLabel = "400",
                ),
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewFilmDrawerWithCustomFilters() {
    val custom = CustomFilmFilter(
        id = "custom:demo",
        displayName = "Portra 400 Warm",
        shortLabel = "P400",
        accentColorArgb = 0xFFE98B6BL,
        wbTarget = CustomWbTarget.DNG_TEMPERATURE,
        fixedKelvin = 5600,
        defaultHalation = true,
        defaultGrainAmount = 0.35f,
        defaultGrainSize = 0.22f,
        supportsBwFilters = false,
        recipe = DngDevelopRecipe(exposureEv = 0.2f),
    )
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                activeDrawer = ActiveDrawer.FILM,
                activeFilterId = custom.id,
                customFilters = listOf(custom),
                halationEnabled = true,
            ),
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF000000, widthDp = 412, heightDp = 915)
@Composable
fun PreviewFocusDrawerManual() {
    SilverCameraTheme {
        PreviewCameraHost(
            CameraUiState(
                filmStock = FilmStock.COLOR_200,
                activeDrawer = ActiveDrawer.FOCUS,
                focusMode = FocusMode.MANUAL,
                manualFocusPosition = 0.68f,
                evCompensation = 0.67f,
                focusIndicator = FocusIndicatorState(
                    xFraction = 0.48f,
                    yFraction = 0.44f,
                    isLocked = false,
                    id = 1L,
                    afState = AfLockState.FOCUSED,
                ),
            ),
        )
    }
}

@Composable
private fun PreviewCameraHost(state: CameraUiState) {
    CameraScreen(
        uiState = state,
        lastPhotoThumbnail = null,
        previewRenderer = null,
        onCycleFlash = {},
        onCycleGrid = {},
        onToggleDrawer = {},
        onDismissDrawer = {},
        onSwitchCamera = {},
        onSelectFilmPreset = {},
        onLongPressFilmPreset = {},
        onImportDngClick = {},
        onRestoreBuiltIns = {},
        onToggleHalation = {},
        onToggleHdr = {},
        onCycleCaptureFormat = {},
        onDismissFilterDialog = {},
        onSaveNewCustomFilter = { _, _, _, _, _ -> },
        onUpdateCustomFilter = { _, _, _, _, _, _ -> },
        onDeleteCustomFilter = {},
        onHideBuiltInStock = {},
        onSelectBwFilter = {},
        onCycleBwFilter = {},
        onSelectAspectFrame = {},
        onSelectExposureMode = {},
        onEvChanged = {},
        onShutterStopSelected = {},
        onSelectWhiteBalanceMode = {},
        onCustomWbKelvinDragged = {},
        onWbKelvinPresetSelected = {},
        onGrainAmountChanged = {},
        onGrainSizeChanged = {},
        onResetGrain = {},
        onSelectFocusMode = {},
        onManualFocusChanged = {},
        onManualFocusPresetSelected = {},
        onAdjustEvDelta = {},
        onFocalLengthDragged = {},
        onPrimeSelected = {},
        onQuickSwipeZoom = {},
        onPinchZoom = {},
        onTapFocus = { _, _, _ -> },
        onUnlockAeAf = {},
        onShutterClick = {},
        onGalleryClick = {},
    )
}
