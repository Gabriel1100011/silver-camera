package com.silver.camera.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.ExposureLimitState
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FocalLengthMath
import com.silver.camera.model.ShutterSpeedTable
import com.silver.camera.ui.glass.LiquidGlassIconButton
import com.silver.camera.ui.glass.LiquidGlassPill
import com.silver.camera.ui.glass.LiquidGlassShutterButton
import com.silver.camera.ui.theme.SilverColors

/**
 * Ultra-minimal floating bottom dock:
 * - Compact Film / Zoom (swipeable) / Exposure trigger chips
 * - Gallery thumbnail | Liquid-glass shutter | Contextual B&W filter disc or AE/AF unlock
 */
@Composable
fun BottomControlDock(
    uiState: CameraUiState,
    lastPhotoThumbnail: Bitmap?,
    onToggleDrawer: (ActiveDrawer) -> Unit,
    onQuickSwipeZoom: (deltaPx: Float) -> Unit,
    onCycleBwFilter: () -> Unit,
    onUnlockAeAf: () -> Unit,
    onShutterClick: () -> Unit,
    onGalleryClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val filmAccent = Color(uiState.filmStock.accentColorArgb)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Row 1: Minimal floating trigger pills
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Film Stock Chip
            LiquidGlassPill(
                onClick = { onToggleDrawer(ActiveDrawer.FILM) },
                accentColor = filmAccent,
                isActive = uiState.activeDrawer == ActiveDrawer.FILM,
            ) {
                RotatingContent(rotationDegrees = uiState.iconRotationDegrees) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(filmAccent),
                        )
                        Text(
                            text = uiState.filmStock.shortLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = SilverColors.GlassTextPrimary,
                        )
                        if (uiState.filmStock.supportsBwFilters && uiState.bwFilter != BwLightFilter.NONE) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(uiState.bwFilter.tintColorArgb)),
                            )
                        }
                    }
                }
            }

            // 35mm-equiv Zoom Chip (tap to expand drawer OR swipe directly to zoom)
            LiquidGlassPill(
                onClick = { onToggleDrawer(ActiveDrawer.ZOOM) },
                accentColor = filmAccent,
                isActive = uiState.activeDrawer == ActiveDrawer.ZOOM,
                modifier = Modifier.pointerInput(Unit) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        onQuickSwipeZoom(dragAmount)
                    }
                },
            ) {
                RotatingContent(rotationDegrees = uiState.iconRotationDegrees) {
                    Text(
                        text = FocalLengthMath.formatFocalLength(uiState.focalLengthMm),
                        style = MaterialTheme.typography.labelLarge,
                        color = SilverColors.GlassTextPrimary,
                    )
                }
            }

            // Exposure Chip (A +0.0 or S 1/125)
            val exposureLabel = if (uiState.exposureMode == ExposureMode.AUTO) {
                "A ${ShutterSpeedTable.formatEv(uiState.evCompensation)}"
            } else {
                "S ${uiState.selectedShutterStop.label}"
            }
            val exposureAccent = when (uiState.exposureLimitState) {
                ExposureLimitState.OPTIMAL -> filmAccent
                ExposureLimitState.UNDEREXPOSED -> SilverColors.WarningAmber
                ExposureLimitState.OVEREXPOSED -> SilverColors.AlertCrimson
            }
            val exposureTextColor = when (uiState.exposureLimitState) {
                ExposureLimitState.OPTIMAL -> SilverColors.GlassTextPrimary
                ExposureLimitState.UNDEREXPOSED -> SilverColors.WarningAmber
                ExposureLimitState.OVEREXPOSED -> SilverColors.AlertCrimson
            }
            LiquidGlassPill(
                onClick = { onToggleDrawer(ActiveDrawer.EXPOSURE) },
                accentColor = exposureAccent,
                isActive = uiState.activeDrawer == ActiveDrawer.EXPOSURE ||
                    uiState.exposureLimitState != ExposureLimitState.OPTIMAL,
            ) {
                RotatingContent(rotationDegrees = uiState.iconRotationDegrees) {
                    Text(
                        text = exposureLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = exposureTextColor,
                    )
                }
            }
        }

        // Row 2: Gallery | Shutter | Contextual B&W Filter or AE/AF Unlock
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Latest photo circular glass thumbnail
            LiquidGlassIconButton(
                onClick = onGalleryClick,
                size = 46.dp,
            ) {
                RotatingContent(rotationDegrees = uiState.iconRotationDegrees) {
                    if (lastPhotoThumbnail != null) {
                        Image(
                            bitmap = lastPhotoThumbnail.asImageBitmap(),
                            contentDescription = "Open Last Photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(3.dp)
                                .clip(CircleShape),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = "Gallery",
                            tint = SilverColors.GlassTextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Center: Liquid-glass shutter dome
            LiquidGlassShutterButton(
                onClick = onShutterClick,
                accentColor = filmAccent,
                isCapturing = uiState.isCapturing,
            )

            // Right: Contextual B&W filter quick-cycle disc (Pan 400) or AE/AF Unlock
            when {
                uiState.filmStock.supportsBwFilters -> {
                    val filterColor = Color(uiState.bwFilter.tintColorArgb)
                    LiquidGlassIconButton(
                        onClick = onCycleBwFilter,
                        size = 46.dp,
                        accentColor = filterColor,
                        isActive = uiState.bwFilter != BwLightFilter.NONE,
                    ) {
                        RotatingContent(rotationDegrees = uiState.iconRotationDegrees) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (uiState.bwFilter == BwLightFilter.NONE) {
                                            Color.Transparent
                                        } else {
                                            filterColor.copy(alpha = 0.28f)
                                        },
                                    )
                                    .border(1.3.dp, filterColor, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = uiState.bwFilter.shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = filterColor,
                                )
                            }
                        }
                    }
                }

                uiState.isAeAfLocked -> {
                    LiquidGlassIconButton(
                        onClick = onUnlockAeAf,
                        size = 46.dp,
                        accentColor = filmAccent,
                        isActive = true,
                    ) {
                        RotatingContent(rotationDegrees = uiState.iconRotationDegrees) {
                            Icon(
                                imageVector = Icons.Rounded.LockOpen,
                                contentDescription = "Unlock AE/AF",
                                tint = filmAccent,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                else -> {
                    Spacer(modifier = Modifier.size(46.dp))
                }
            }
        }
    }
}
