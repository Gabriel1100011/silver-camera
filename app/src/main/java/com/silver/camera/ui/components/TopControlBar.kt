package com.silver.camera.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.FlashMode
import com.silver.camera.model.GridOverlayMode
import com.silver.camera.ui.glass.LiquidGlassIconButton
import com.silver.camera.ui.glass.LiquidGlassPill
import com.silver.camera.ui.theme.SilverColors

@Composable
fun TopControlBar(
    flashMode: FlashMode,
    hasFlash: Boolean,
    gridMode: GridOverlayMode,
    aspectFrame: AspectFrame,
    activeDrawer: ActiveDrawer,
    hasFrontCamera: Boolean,
    accentColor: Color,
    iconRotationDegrees: Float,
    onCycleFlash: () -> Unit,
    onCycleGrid: () -> Unit,
    onToggleFrameDrawer: () -> Unit,
    onSwitchCamera: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                    size = 40.dp,
                    accentColor = SilverColors.FlashActiveAmber,
                    isActive = flashMode == FlashMode.ON,
                ) {
                    RotatingContent(rotationDegrees = iconRotationDegrees) {
                        Icon(
                            imageVector = flashIcon,
                            contentDescription = "Flash ${flashMode.name}",
                            tint = flashTint,
                            modifier = Modifier.size(19.dp),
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
                size = 40.dp,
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
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }

        // Center Frame Ratio Pill
        LiquidGlassPill(
            onClick = onToggleFrameDrawer,
            accentColor = accentColor,
            isActive = activeDrawer == ActiveDrawer.FRAME,
        ) {
            RotatingContent(rotationDegrees = iconRotationDegrees) {
                Text(
                    text = aspectFrame.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = SilverColors.GlassTextPrimary,
                )
            }
        }

        // Right Front/Rear Camera Switch
        if (hasFrontCamera) {
            LiquidGlassIconButton(
                onClick = onSwitchCamera,
                size = 40.dp,
            ) {
                RotatingContent(rotationDegrees = iconRotationDegrees) {
                    Icon(
                        imageVector = Icons.Rounded.Cameraswitch,
                        contentDescription = "Switch Camera",
                        tint = SilverColors.GlassTextPrimary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}
