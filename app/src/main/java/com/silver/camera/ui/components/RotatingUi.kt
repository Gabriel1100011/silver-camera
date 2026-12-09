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
