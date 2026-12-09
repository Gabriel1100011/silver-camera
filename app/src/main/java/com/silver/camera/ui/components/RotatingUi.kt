package com.silver.camera.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt

fun isLandscapeOrientation(rotationDegrees: Float): Boolean {
    val normalized = ((rotationDegrees % 180f) + 180f) % 180f
    return normalized in 45f..135f
}

/**
 * Rotates individual icons, badges, and pills smoothly on device orientation changes
 * while keeping the overall viewfinder layout locked and flicker-free.
 */
@Composable
fun RotatingContent(
    rotationDegrees: Float,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val animatedRotation by animateFloatAsState(
        targetValue = rotationDegrees,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "iconOrientationRotation",
    )

    Box(
        modifier = modifier.graphicsLayer {
            rotationZ = animatedRotation
        },
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * Rotates an entire pill or non-square container with true layout dimension swapping
 * in landscape orientations so rotated capsules never clip and report accurate bounds.
 */
@Composable
fun RotatingLayout(
    rotationDegrees: Float,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val animatedRotation by animateFloatAsState(
        targetValue = rotationDegrees,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "layoutOrientationRotation",
    )
    val swapFraction by animateFloatAsState(
        targetValue = if (isLandscapeOrientation(rotationDegrees)) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "layoutOrientationSwap",
    )

    Box(
        modifier = modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            val layoutWidth = (placeable.width + (placeable.height - placeable.width) * swapFraction)
                .roundToInt()
                .coerceAtLeast(1)
            val layoutHeight = (placeable.height + (placeable.width - placeable.height) * swapFraction)
                .roundToInt()
                .coerceAtLeast(1)
            layout(layoutWidth, layoutHeight) {
                placeable.placeWithLayer(
                    x = (layoutWidth - placeable.width) / 2,
                    y = (layoutHeight - placeable.height) / 2,
                ) {
                    rotationZ = animatedRotation
                }
            }
        },
        contentAlignment = Alignment.Center,
        content = content,
    )
}
