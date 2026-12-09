package com.silver.camera.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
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
        onSelectFilm = {},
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
