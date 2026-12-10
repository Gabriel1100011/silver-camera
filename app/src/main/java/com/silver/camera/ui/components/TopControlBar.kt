package com.silver.camera.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.FilterCenterFocus
import androidx.compose.material.icons.rounded.Flare
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Grain
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.HdrOff
import androidx.compose.material.icons.rounded.HdrOn
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CaptureFormat
import com.silver.camera.model.FlashMode
import com.silver.camera.model.FocusMode
import com.silver.camera.model.GridOverlayMode
import com.silver.camera.model.HdrMode
import com.silver.camera.ui.glass.LiquidGlassIconButton
import com.silver.camera.ui.glass.LiquidGlassPanel
import com.silver.camera.ui.glass.LiquidGlassPill
import com.silver.camera.ui.theme.SilverColors

@Composable
fun TopControlBar(
    flashMode: FlashMode,
    hasFlash: Boolean,
    gridMode: GridOverlayMode,
    aspectFrame: AspectFrame,
    activeDrawer: ActiveDrawer,
    supportsBwFilters: Boolean,
    bwFilter: BwLightFilter,
    isAeAfLocked: Boolean,
    isCustomGrain: Boolean,
    halationEnabled: Boolean,
    hdrMode: HdrMode,
    isHdrAvailable: Boolean,
    captureFormat: CaptureFormat,
    supportsRaw: Boolean,
    focusMode: FocusMode,
    accentColor: Color,
    iconRotationDegrees: Float,
    onCycleFlash: () -> Unit,
    onCycleGrid: () -> Unit,
    onToggleTopMenu: () -> Unit,
    onSelectAspectFrame: (AspectFrame) -> Unit,
    onToggleGrainDrawer: () -> Unit,
    onToggleHalation: () -> Unit,
    onToggleHdr: () -> Unit,
    onToggleFocusDrawer: () -> Unit,
    onCycleCaptureFormat: () -> Unit,
    onCycleBwFilter: () -> Unit,
    onUnlockAeAf: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isOpen = activeDrawer == ActiveDrawer.TOP_MENU
    val chevronFlip by animateFloatAsState(
        targetValue = if (isOpen) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "topMenuChevronFlip",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Single centered icon-only menu trigger
        RotatingLayout(rotationDegrees = iconRotationDegrees) {
            LiquidGlassPill(
                onClick = onToggleTopMenu,
                accentColor = accentColor,
                isActive = isOpen,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (isOpen) "Close Camera Menu" else "Open Camera Menu",
                    tint = if (isOpen) accentColor else SilverColors.GlassTextPrimary,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevronFlip },
                )
            }
        }

        // Grouped frosted-glass dropdown panel
        AnimatedVisibility(
            visible = isOpen,
            enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
            exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
        ) {
            LiquidGlassPanel(
                accentColor = accentColor,
                accentStrength = 0.22f,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Row 1: Quick icon toggles
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasFlash) {
                            val flashIcon = when (flashMode) {
                                FlashMode.OFF -> Icons.Rounded.FlashOff
                                FlashMode.AUTO -> Icons.Rounded.FlashAuto
                                FlashMode.ON -> Icons.Rounded.FlashOn
                            }
                            val flashTint = when (flashMode) {
                                FlashMode.OFF -> SilverColors.GlassTextSecondary
                                FlashMode.AUTO -> SilverColors.GlassTextPrimary
                                FlashMode.ON -> SilverColors.FlashActiveAmber
                            }
                            LiquidGlassIconButton(
                                onClick = onCycleFlash,
                                size = 36.dp,
                                accentColor = SilverColors.FlashActiveAmber,
                                isActive = flashMode == FlashMode.ON,
                            ) {
                                RotatingContent(rotationDegrees = iconRotationDegrees) {
                                    Icon(
                                        imageVector = flashIcon,
                                        contentDescription = "Flash ${flashMode.name}",
                                        tint = flashTint,
                                        modifier = Modifier.size(17.dp),
                                    )
                                }
                            }
                        }

                        val gridIcon = when (gridMode) {
                            GridOverlayMode.OFF -> Icons.Rounded.GridOff
                            GridOverlayMode.RULE_OF_THIRDS -> Icons.Rounded.GridOn
                            GridOverlayMode.CROSSHAIR -> Icons.Rounded.CenterFocusWeak
                        }
                        LiquidGlassIconButton(
                            onClick = onCycleGrid,
                            size = 36.dp,
                            accentColor = accentColor,
                            isActive = gridMode != GridOverlayMode.OFF,
                        ) {
                            RotatingContent(rotationDegrees = iconRotationDegrees) {
                                Icon(
                                    imageVector = gridIcon,
                                    contentDescription = "Grid ${gridMode.name}",
                                    tint = if (gridMode != GridOverlayMode.OFF) {
                                        SilverColors.GlassTextPrimary
                                    } else {
                                        SilverColors.GlassTextSecondary
                                    },
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }

                        LiquidGlassIconButton(
                            onClick = onToggleGrainDrawer,
                            size = 36.dp,
                            accentColor = accentColor,
                            isActive = isCustomGrain,
                        ) {
                            RotatingContent(rotationDegrees = iconRotationDegrees) {
                                Icon(
                                    imageVector = Icons.Rounded.Grain,
                                    contentDescription = "Film Grain",
                                    tint = if (isCustomGrain) accentColor else SilverColors.GlassTextSecondary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }

                        LiquidGlassIconButton(
                            onClick = onToggleHalation,
                            size = 36.dp,
                            accentColor = SilverColors.ColorNight800TAccent,
                            isActive = halationEnabled,
                        ) {
                            RotatingContent(rotationDegrees = iconRotationDegrees) {
                                Icon(
                                    imageVector = Icons.Rounded.Flare,
                                    contentDescription = "Toggle Halation",
                                    tint = if (halationEnabled) {
                                        SilverColors.ColorNight800TAccent
                                    } else {
                                        SilverColors.GlassTextSecondary
                                    },
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }

                        val hdrActive = hdrMode == HdrMode.ON && isHdrAvailable
                        LiquidGlassIconButton(
                            onClick = onToggleHdr,
                            size = 36.dp,
                            accentColor = accentColor,
                            isActive = hdrActive,
                        ) {
                            RotatingContent(rotationDegrees = iconRotationDegrees) {
                                Icon(
                                    imageVector = if (hdrActive) Icons.Rounded.HdrOn else Icons.Rounded.HdrOff,
                                    contentDescription = if (hdrActive) "HDR On" else "HDR Off",
                                    tint = if (hdrActive) accentColor else SilverColors.GlassTextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        val focusActive = focusMode != FocusMode.AF_C
                        LiquidGlassIconButton(
                            onClick = onToggleFocusDrawer,
                            size = 36.dp,
                            accentColor = accentColor,
                            isActive = focusActive,
                        ) {
                            RotatingContent(rotationDegrees = iconRotationDegrees) {
                                Icon(
                                    imageVector = Icons.Rounded.FilterCenterFocus,
                                    contentDescription = "Focus Mode",
                                    tint = if (focusActive) accentColor else SilverColors.GlassTextSecondary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }

                        if (supportsBwFilters) {
                            val filterColor = Color(bwFilter.tintColorArgb)
                            LiquidGlassIconButton(
                                onClick = onCycleBwFilter,
                                size = 36.dp,
                                accentColor = filterColor,
                                isActive = bwFilter != BwLightFilter.NONE,
                            ) {
                                RotatingContent(rotationDegrees = iconRotationDegrees) {
                                    Box(
                                        modifier = Modifier
                                            .size(21.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (bwFilter == BwLightFilter.NONE) {
                                                    Color.Transparent
                                                } else {
                                                    filterColor.copy(alpha = 0.28f)
                                                },
                                            )
                                            .border(1.3.dp, filterColor, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = bwFilter.shortLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = filterColor,
                                        )
                                    }
                                }
                            }
                        }

                        if (isAeAfLocked) {
                            LiquidGlassIconButton(
                                onClick = onUnlockAeAf,
                                size = 36.dp,
                                accentColor = accentColor,
                                isActive = true,
                            ) {
                                RotatingContent(rotationDegrees = iconRotationDegrees) {
                                    Icon(
                                        imageVector = Icons.Rounded.LockOpen,
                                        contentDescription = "Unlock AE/AF",
                                        tint = accentColor,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Row 2: Inline Aspect Frame strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AspectFrame.entries.forEach { frame ->
                            val isSelected = frame == aspectFrame
                            LiquidGlassPill(
                                onClick = { onSelectAspectFrame(frame) },
                                accentColor = accentColor,
                                isActive = isSelected,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = frame.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isSelected) accentColor else SilverColors.GlassTextPrimary,
                                )
                            }
                        }
                    }

                    // Row 3: Capture Output Format pill (JPG / DNG / RAW+JPG) when RAW_SENSOR is supported
                    if (supportsRaw) {
                        LiquidGlassPill(
                            onClick = onCycleCaptureFormat,
                            accentColor = accentColor,
                            isActive = captureFormat != CaptureFormat.JPEG,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "FORMAT · ${captureFormat.shortLabel}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (captureFormat != CaptureFormat.JPEG) {
                                    accentColor
                                } else {
                                    SilverColors.GlassTextSecondary
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
