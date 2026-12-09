package com.silver.camera.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.silver.camera.model.AspectCropMath
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.FocusIndicatorState
import com.silver.camera.model.GridOverlayMode
import com.silver.camera.ui.theme.SilverColors
import kotlin.math.roundToInt

/**
 * Overlay aligned 1:1 with the 3:4 camera viewfinder:
 * renders the active aspect frame hairline, optional 3x3 / crosshair grid,
 * tap-to-focus / long-press AE+AF lock reticle, pinch-to-zoom, and shutter curtain blink.
 */
@Composable
fun ViewfinderOverlay(
    aspectFrame: AspectFrame,
    gridMode: GridOverlayMode,
    focusIndicator: FocusIndicatorState?,
    accentColor: Color,
    iconRotationDegrees: Float,
    shutterFlashTick: Long,
    onTapFocus: (normX: Float, normY: Float, lockAeAf: Boolean) -> Unit,
    onPinchZoom: (zoomMultiplier: Float) -> Unit,
    onDismissDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var boxW by remember { mutableIntStateOf(1) }
    var boxH by remember { mutableIntStateOf(1) }
    val density = LocalDensity.current

    val shutterAlpha = remember { Animatable(0f) }
    LaunchedEffect(shutterFlashTick) {
        if (shutterFlashTick > 0L) {
            shutterAlpha.snapTo(0.85f)
            shutterAlpha.animateTo(0f, animationSpec = tween(durationMillis = 120))
        }
    }

    val focusScale = remember { Animatable(1.35f) }
    val focusAlpha = remember { Animatable(0f) }
    LaunchedEffect(focusIndicator?.id) {
        if (focusIndicator != null) {
            focusScale.snapTo(1.35f)
            focusAlpha.snapTo(1f)
            focusScale.animateTo(1f, animationSpec = tween(durationMillis = 180))
            if (!focusIndicator.isLocked) {
                kotlinx.coroutines.delay(1400)
                focusAlpha.animateTo(0f, animationSpec = tween(durationMillis = 250))
            }
        } else {
            focusAlpha.snapTo(0f)
        }
    }

    Box(
        modifier = modifier
            .onSizeChanged {
                boxW = it.width.coerceAtLeast(1)
                boxH = it.height.coerceAtLeast(1)
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) {
                        onPinchZoom(zoom)
                    }
                }
            }
            .pointerInput(aspectFrame) {
                detectTapGestures(
                    onTap = { offset ->
                        onDismissDrawer()
                        val nx = (offset.x / boxW.toFloat()).coerceIn(0f, 1f)
                        val ny = (offset.y / boxH.toFloat()).coerceIn(0f, 1f)
                        onTapFocus(nx, ny, false)
                    },
                    onLongPress = { offset ->
                        onDismissDrawer()
                        val nx = (offset.x / boxW.toFloat()).coerceIn(0f, 1f)
                        val ny = (offset.y / boxH.toFloat()).coerceIn(0f, 1f)
                        onTapFocus(nx, ny, true)
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val crop = AspectCropMath.computeNormalizedCropRect(
                sourceAspectRatio = size.width / size.height.coerceAtLeast(1f),
                frame = aspectFrame,
            )
            val left = crop.left * size.width
            val top = crop.top * size.height
            val width = crop.width * size.width
            val height = crop.height * size.height

            // Subtle glass hairline around active aspect crop
            drawRect(
                color = Color.White.copy(alpha = 0.24f),
                topLeft = Offset(left, top),
                size = Size(width, height),
                style = Stroke(width = 0.75.dp.toPx()),
            )

            // Composition Grid strictly inside the cropped frame
            when (gridMode) {
                GridOverlayMode.OFF -> Unit
                GridOverlayMode.RULE_OF_THIRDS -> {
                    val gridColor = Color.White.copy(alpha = 0.22f)
                    val strokePx = 0.65.dp.toPx()
                    for (i in 1..2) {
                        val x = left + width * (i / 3f)
                        drawLine(gridColor, Offset(x, top), Offset(x, top + height), strokePx)
                        val y = top + height * (i / 3f)
                        drawLine(gridColor, Offset(left, y), Offset(left + width, y), strokePx)
                    }
                }
                GridOverlayMode.CROSSHAIR -> {
                    val gridColor = Color.White.copy(alpha = 0.30f)
                    val strokePx = 0.75.dp.toPx()
                    val cx = left + width * 0.5f
                    val cy = top + height * 0.5f
                    val arm = 12.dp.toPx()
                    drawLine(gridColor, Offset(cx - arm, cy), Offset(cx + arm, cy), strokePx)
                    drawLine(gridColor, Offset(cx, cy - arm), Offset(cx, cy + arm), strokePx)
                }
            }
        }

        // Animated tap-to-focus / AE+AF lock reticle
        if (focusIndicator != null && focusAlpha.value > 0.01f) {
            val reticleSize = 54.dp
            val halfPx = with(density) { (reticleSize / 2).toPx() }
            val px = (focusIndicator.xFraction * boxW - halfPx).roundToInt()
            val py = (focusIndicator.yFraction * boxH - halfPx).roundToInt()
            val ringColor = if (focusIndicator.isLocked) accentColor else Color.White

            Box(
                modifier = Modifier
                    .offset { IntOffset(px, py) }
                    .size(reticleSize),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = (size.minDimension * 0.44f) * focusScale.value
                    drawCircle(
                        color = ringColor.copy(alpha = 0.90f * focusAlpha.value),
                        radius = r,
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                    drawCircle(
                        color = ringColor.copy(alpha = 0.30f * focusAlpha.value),
                        radius = (r - 3.dp.toPx()).coerceAtLeast(2f),
                        style = Stroke(width = 0.6.dp.toPx()),
                    )
                }
                if (focusIndicator.isLocked) {
                    RotatingContent(rotationDegrees = iconRotationDegrees) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "AE/AF Locked",
                            tint = accentColor.copy(alpha = focusAlpha.value),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        // Brief darkroom shutter blink
        if (shutterAlpha.value > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SilverColors.Obsidian.copy(alpha = shutterAlpha.value)),
            )
        }
    }
}
