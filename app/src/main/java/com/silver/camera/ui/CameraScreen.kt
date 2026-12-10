package com.silver.camera.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.silver.camera.gl.FilmPreviewRenderer
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.CustomWbTarget
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmPresetOption
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FocusMode
import com.silver.camera.model.HdrBracketMath
import com.silver.camera.model.ShutterSpeedStop
import com.silver.camera.model.WhiteBalanceMode
import com.silver.camera.ui.components.BottomControlDock
import com.silver.camera.ui.components.CustomFilterDialog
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
    onSelectFilmPreset: (FilmPresetOption) -> Unit,
    onLongPressFilmPreset: (FilmPresetOption) -> Unit,
    onImportDngClick: () -> Unit,
    onRestoreBuiltIns: () -> Unit,
    onToggleHalation: () -> Unit,
    onToggleHdr: () -> Unit,
    onCycleCaptureFormat: () -> Unit,
    onDismissFilterDialog: () -> Unit,
    onSaveNewCustomFilter: (String, String, Long, CustomWbTarget, Boolean) -> Unit,
    onUpdateCustomFilter: (String, String, String, Long, CustomWbTarget, Boolean) -> Unit,
    onDeleteCustomFilter: (String) -> Unit,
    onHideBuiltInStock: (FilmStock) -> Unit,
    onSelectBwFilter: (BwLightFilter) -> Unit,
    onCycleBwFilter: () -> Unit,
    onSelectAspectFrame: (AspectFrame) -> Unit,
    onSelectExposureMode: (ExposureMode) -> Unit,
    onEvChanged: (Float) -> Unit,
    onShutterStopSelected: (ShutterSpeedStop) -> Unit,
    onSelectWhiteBalanceMode: (WhiteBalanceMode) -> Unit,
    onCustomWbKelvinDragged: (Float) -> Unit,
    onWbKelvinPresetSelected: (Int) -> Unit,
    onGrainAmountChanged: (Float) -> Unit,
    onGrainSizeChanged: (Float) -> Unit,
    onResetGrain: () -> Unit,
    onSelectFocusMode: (FocusMode) -> Unit,
    onManualFocusChanged: (Float) -> Unit,
    onManualFocusPresetSelected: (Float) -> Unit,
    onAdjustEvDelta: (Float) -> Unit,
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
    val activePreset = uiState.activeFilmPreset
    val filmAccent = Color(activePreset.accentColorArgb)
    val isPreview = LocalInspectionMode.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SilverColors.Obsidian),
    ) {
        // Full-screen GL surface: sharp cropped frame in center + frosted-glass ambient light bleed outside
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
            // Preview-mode frosted-glass light bleed + simulated film frame
            PreviewFrostedBleedBackdrop(
                aspectFrame = uiState.aspectFrame,
                filmAccent = filmAccent,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Centered edge-fitted aspect frame interaction & hairline overlay
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val screenAspect = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
            val disp = AspectCropMath.computeDisplayFrameRect(
                screenAspectRatio = screenAspect,
                frame = uiState.aspectFrame,
            )
            val frameWidth = maxWidth * disp.width
            val frameHeight = maxHeight * disp.height

            ViewfinderOverlay(
                aspectFrame = uiState.aspectFrame,
                gridMode = uiState.gridOverlayMode,
                focusIndicator = uiState.focusIndicator,
                evCompensation = uiState.evCompensation,
                minEv = uiState.capabilities.minEv,
                maxEv = uiState.capabilities.maxEv,
                canAdjustEvInline = uiState.exposureMode == ExposureMode.AUTO ||
                    uiState.capabilities.supportsManualSensor,
                accentColor = filmAccent,
                iconRotationDegrees = uiState.iconRotationDegrees,
                shutterFlashTick = uiState.shutterFlashTick,
                onTapFocus = onTapFocus,
                onAdjustEvDelta = onAdjustEvDelta,
                onPinchZoom = onPinchZoom,
                onDismissDrawer = onDismissDrawer,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = maxWidth * disp.left, y = maxHeight * disp.top)
                    .size(width = frameWidth, height = frameHeight),
            )
        }

        // Top floating minimal liquid-glass controls
        TopControlBar(
            flashMode = uiState.flashMode,
            hasFlash = uiState.capabilities.hasFlash,
            gridMode = uiState.gridOverlayMode,
            aspectFrame = uiState.aspectFrame,
            activeDrawer = uiState.activeDrawer,
            supportsBwFilters = activePreset.supportsBwFilters,
            bwFilter = uiState.bwFilter,
            isAeAfLocked = uiState.isAeAfLocked,
            isCustomGrain = uiState.isCustomGrain,
            halationEnabled = uiState.halationEnabled,
            hdrMode = uiState.hdrMode,
            isHdrAvailable = HdrBracketMath.canEnableHdr(
                flashMode = uiState.flashMode,
                supportsManualSensor = uiState.capabilities.supportsManualSensor,
            ),
            captureFormat = uiState.effectiveCaptureFormat,
            supportsRaw = uiState.capabilities.supportsRaw,
            focusMode = uiState.effectiveFocusMode,
            accentColor = filmAccent,
            iconRotationDegrees = uiState.iconRotationDegrees,
            onCycleFlash = onCycleFlash,
            onCycleGrid = onCycleGrid,
            onToggleTopMenu = { onToggleDrawer(ActiveDrawer.TOP_MENU) },
            onSelectAspectFrame = onSelectAspectFrame,
            onToggleGrainDrawer = { onToggleDrawer(ActiveDrawer.GRAIN) },
            onToggleHalation = onToggleHalation,
            onToggleHdr = onToggleHdr,
            onToggleFocusDrawer = { onToggleDrawer(ActiveDrawer.FOCUS) },
            onCycleCaptureFormat = onCycleCaptureFormat,
            onCycleBwFilter = onCycleBwFilter,
            onUnlockAeAf = onUnlockAeAf,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // Status notice toast (e.g., DNG import errors / confirmations)
        val notice = uiState.statusNotice
        if (notice != null) {
            LiquidGlassPill(
                accentColor = filmAccent,
                isActive = true,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp, start = 20.dp, end = 20.dp),
            ) {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelMedium,
                    color = SilverColors.GlassTextPrimary,
                )
            }
        }

        // Bottom floating drawers + dock
        Column(
            modifier = Modifier.align(Alignment.BottomCenter),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FloatingControlDrawers(
                uiState = uiState,
                onSelectFilmPreset = onSelectFilmPreset,
                onLongPressFilmPreset = onLongPressFilmPreset,
                onImportDngClick = onImportDngClick,
                onRestoreBuiltIns = onRestoreBuiltIns,
                onSelectBwFilter = onSelectBwFilter,
                onSelectExposureMode = onSelectExposureMode,
                onEvChanged = onEvChanged,
                onShutterStopSelected = onShutterStopSelected,
                onSelectWhiteBalanceMode = onSelectWhiteBalanceMode,
                onCustomWbKelvinDragged = onCustomWbKelvinDragged,
                onWbKelvinPresetSelected = onWbKelvinPresetSelected,
                onGrainAmountChanged = onGrainAmountChanged,
                onGrainSizeChanged = onGrainSizeChanged,
                onResetGrain = onResetGrain,
                onSelectFocusMode = onSelectFocusMode,
                onManualFocusChanged = onManualFocusChanged,
                onManualFocusPresetSelected = onManualFocusPresetSelected,
                onFocalLengthDragged = onFocalLengthDragged,
                onPrimeSelected = onPrimeSelected,
            )

            BottomControlDock(
                uiState = uiState,
                lastPhotoThumbnail = lastPhotoThumbnail,
                onToggleDrawer = onToggleDrawer,
                onQuickSwipeZoom = onQuickSwipeZoom,
                onSwitchCamera = onSwitchCamera,
                onShutterClick = onShutterClick,
                onGalleryClick = onGalleryClick,
            )
        }

        val dialogState = uiState.filterDialogState
        if (dialogState != null) {
            CustomFilterDialog(
                dialogState = dialogState,
                canHideOrDelete = uiState.visibleFilmPresets.size > 1,
                hasHiddenBuiltIns = uiState.hiddenBuiltInStocks.isNotEmpty(),
                onDismiss = onDismissFilterDialog,
                onSaveNew = onSaveNewCustomFilter,
                onUpdateCustom = onUpdateCustomFilter,
                onDeleteCustom = onDeleteCustomFilter,
                onHideBuiltIn = onHideBuiltInStock,
                onRestoreBuiltIns = onRestoreBuiltIns,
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

@Composable
private fun PreviewFrostedBleedBackdrop(
    aspectFrame: AspectFrame,
    filmAccent: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val screenAspect = size.width / size.height.coerceAtLeast(1f)
        val disp = AspectCropMath.computeDisplayFrameRect(
            screenAspectRatio = screenAspect,
            frame = aspectFrame,
        )
        val cropLeft = disp.left * size.width
        val cropTop = disp.top * size.height
        val cropW = disp.width * size.width
        val cropH = disp.height * size.height

        // Smoked darkroom base
        drawRect(color = Color(0xFF06070A))

        // Frosted-glass ambient light bleed radiating outward from the active frame
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    filmAccent.copy(alpha = 0.24f),
                    Color(0xFF3E4B5E).copy(alpha = 0.22f),
                    Color(0xFF101319).copy(alpha = 0.45f),
                    Color(0xFF06070A),
                ),
                center = Offset(size.width * 0.5f, size.height * 0.46f),
                radius = size.maxDimension * 0.68f,
            ),
        )
        // Secondary top-sky & bottom-warmth frosted spill
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF2B3D52).copy(alpha = 0.28f),
                    Color.Transparent,
                    filmAccent.copy(alpha = 0.14f),
                    Color(0xFF07080B).copy(alpha = 0.70f),
                ),
            ),
        )

        // Sharp simulated viewfinder scene inside the exact active AspectFrame
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color(0xFF283444),
                    Color(0xFF1B212A),
                    Color(0xFF27211A),
                ),
                start = Offset(cropLeft, cropTop),
                end = Offset(cropLeft + cropW, cropTop + cropH),
            ),
            topLeft = Offset(cropLeft, cropTop),
            size = Size(cropW, cropH),
        )
    }
}
