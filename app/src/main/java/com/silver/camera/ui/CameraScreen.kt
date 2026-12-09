package com.silver.camera.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.silver.camera.gl.FilmPreviewRenderer
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
import com.silver.camera.model.ShutterSpeedStop
import com.silver.camera.ui.components.BottomControlDock
import com.silver.camera.ui.components.FloatingControlDrawers
import com.silver.camera.ui.components.TopControlBar
import com.silver.camera.ui.components.ViewfinderOverlay
import com.silver.camera.ui.glass.LiquidGlassPanel
import com.silver.camera.ui.glass.LiquidGlassPill
import com.silver.camera.ui.theme.SilverColors

@Composable
fun CameraScreen(
    uiState: CameraUiState,
    lastPhotoThumbnail: Bitmap?,
    previewRenderer: FilmPreviewRenderer?,
    onCycleFlash: () -> Unit,
    onCycleGrid: () -> Unit,
    onToggleDrawer: (ActiveDrawer) -> Unit,
    onDismissDrawer: () -> Unit,
    onSwitchCamera: () -> Unit,
    onSelectFilm: (FilmStock) -> Unit,
    onSelectBwFilter: (BwLightFilter) -> Unit,
    onCycleBwFilter: () -> Unit,
    onSelectAspectFrame: (AspectFrame) -> Unit,
    onSelectExposureMode: (ExposureMode) -> Unit,
    onEvChanged: (Float) -> Unit,
    onShutterStopSelected: (ShutterSpeedStop) -> Unit,
    onFocalLengthDragged: (Float) -> Unit,
    onPrimeSelected: (Int) -> Unit,
    onQuickSwipeZoom: (Float) -> Unit,
    onPinchZoom: (Float) -> Unit,
    onTapFocus: (normX: Float, normY: Float, lockAeAf: Boolean) -> Unit,
    onUnlockAeAf: () -> Unit,
    onShutterClick: () -> Unit,
    onGalleryClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val filmAccent = Color(uiState.filmStock.accentColorArgb)
    val isPreview = LocalInspectionMode.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SilverColors.Obsidian),
    ) {
        // Centered native 3:4 upright camera viewfinder
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .aspectRatio(3f / 4f),
        ) {
            if (!isPreview && previewRenderer != null) {
                AndroidView(
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            isOpaque = true
                            surfaceTextureListener = previewRenderer
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // Darkroom backdrop for Compose IDE previews
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF14171D)),
                )
            }

            ViewfinderOverlay(
                aspectFrame = uiState.aspectFrame,
                gridMode = uiState.gridOverlayMode,
                focusIndicator = uiState.focusIndicator,
                accentColor = filmAccent,
                iconRotationDegrees = uiState.iconRotationDegrees,
                shutterFlashTick = uiState.shutterFlashTick,
                onTapFocus = onTapFocus,
                onPinchZoom = onPinchZoom,
                onDismissDrawer = onDismissDrawer,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Top floating minimal liquid-glass controls
        TopControlBar(
            flashMode = uiState.flashMode,
            hasFlash = uiState.capabilities.hasFlash,
            gridMode = uiState.gridOverlayMode,
            aspectFrame = uiState.aspectFrame,
            activeDrawer = uiState.activeDrawer,
            hasFrontCamera = uiState.capabilities.hasFrontCamera,
            accentColor = filmAccent,
            iconRotationDegrees = uiState.iconRotationDegrees,
            onCycleFlash = onCycleFlash,
            onCycleGrid = onCycleGrid,
            onToggleFrameDrawer = { onToggleDrawer(ActiveDrawer.FRAME) },
            onSwitchCamera = onSwitchCamera,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // Bottom floating drawers + dock
        Column(
            modifier = Modifier.align(Alignment.BottomCenter),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FloatingControlDrawers(
                uiState = uiState,
                onSelectFilm = onSelectFilm,
                onSelectBwFilter = onSelectBwFilter,
                onSelectAspectFrame = onSelectAspectFrame,
                onSelectExposureMode = onSelectExposureMode,
                onEvChanged = onEvChanged,
                onShutterStopSelected = onShutterStopSelected,
                onFocalLengthDragged = onFocalLengthDragged,
                onPrimeSelected = onPrimeSelected,
            )

            BottomControlDock(
                uiState = uiState,
                lastPhotoThumbnail = lastPhotoThumbnail,
                onToggleDrawer = onToggleDrawer,
                onQuickSwipeZoom = onQuickSwipeZoom,
                onCycleBwFilter = onCycleBwFilter,
                onUnlockAeAf = onUnlockAeAf,
                onShutterClick = onShutterClick,
                onGalleryClick = onGalleryClick,
            )
        }
    }
}

@Composable
fun CameraPermissionScreen(
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SilverColors.Obsidian)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassPanel(
            accentColor = SilverColors.Color200Accent,
            accentStrength = 0.2f,
            contentPadding = PaddingValues(24.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "SILVER CAMERA",
                    style = MaterialTheme.typography.titleMedium,
                    color = SilverColors.GlassTextPrimary,
                )
                Text(
                    text = "Camera access is required to preview film stocks and capture photographs.",
                    style = MaterialTheme.typography.labelMedium,
                    color = SilverColors.GlassTextSecondary,
                )
                LiquidGlassPill(
                    onClick = onRequestPermission,
                    accentColor = SilverColors.Color200Accent,
                    isActive = true,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "ENABLE CAMERA",
                        style = MaterialTheme.typography.labelLarge,
                        color = SilverColors.GlassTextPrimary,
                    )
                }
            }
        }
    }
}
