package com.silver.camera.ui.glass

import android.graphics.RuntimeShader
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val LIQUID_GLASS_AGSL = """
uniform float2 iResolution;
uniform float uCornerRadius;
uniform float4 uAccentColor;
uniform float uAccentStrength;
uniform float uBaseAlpha;
uniform float uPressed;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - b + float2(r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 fragCoord) {
    float2 halfSize = iResolution * 0.5;
    float2 p = fragCoord - halfSize;
    float r = min(uCornerRadius, min(halfSize.x, halfSize.y));
    float d = sdRoundBox(p, halfSize - float2(0.5), r);

    float aa = 1.0 - smoothstep(-0.75, 0.75, d);
    if (aa <= 0.001) {
        return half4(0.0);
    }

    float2 uv = fragCoord / max(iResolution, float2(1.0));

    // Smoked obsidian glass body with vertical refraction gradient
    float3 body = mix(float3(0.08, 0.09, 0.11), float3(0.03, 0.035, 0.045), uv.y);

    // Top curved specular crescent
    float topHighlight = exp(-pow(uv.y * 5.2, 2.0)) * (1.0 - abs(uv.x - 0.5) * 0.65);
    body += float3(0.24, 0.26, 0.30) * topHighlight * (0.85 + uPressed * 0.25);

    // Subtle bottom bounce sheen
    float bottomSheen = exp(-pow((1.0 - uv.y) * 7.0, 2.0)) * 0.07;
    body += float3(0.18, 0.20, 0.24) * bottomSheen;

    // Fresnel perimeter rim + faint prismatic dispersion
    float rim = smoothstep(-3.2, -0.35, d);
    float topRimBoost = smoothstep(0.65, 0.0, uv.y) * 0.26 + 0.14;
    float3 rimColor = float3(0.92, 0.95, 1.0) * topRimBoost;
    rimColor += uAccentColor.rgb * (uAccentStrength * 0.68);

    body += rimColor * rim;
    body = mix(body, body + uAccentColor.rgb * 0.14, uAccentStrength * 0.45);

    float alpha = clamp(uBaseAlpha + rim * 0.28 + topHighlight * 0.14 + uAccentStrength * 0.10, 0.0, 0.96);
    float3 premul = body * alpha * aa;
    return half4(premul, alpha * aa);
}
"""

/**
 * Draws an Android 13+ AGSL [RuntimeShader] liquid-glass background behind any composable.
 * Falls back to a clean translucent surface in Compose IDE previews.
 */
fun Modifier.liquidGlassSurface(
    cornerRadius: Dp,
    accentColor: Color = Color.White,
    accentStrength: Float = 0f,
    baseAlpha: Float = 0.54f,
    isPressed: Boolean = false,
): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) {
        return@drawWithCache onDrawBehind { }
    }

    val radiusPx = cornerRadius.toPx()
    val shader = runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull()
    if (shader == null) {
        return@drawWithCache onDrawBehind {
            drawRect(Color(0x88121418))
        }
    }

    shader.setFloatUniform("iResolution", w, h)
    shader.setFloatUniform("uCornerRadius", radiusPx)
    shader.setFloatUniform(
        "uAccentColor",
        accentColor.red,
        accentColor.green,
        accentColor.blue,
        accentColor.alpha,
    )
    shader.setFloatUniform("uAccentStrength", accentStrength.coerceIn(0f, 1f))
    shader.setFloatUniform("uBaseAlpha", baseAlpha.coerceIn(0.1f, 0.95f))
    shader.setFloatUniform("uPressed", if (isPressed) 1f else 0f)

    val brush = ShaderBrush(shader)
    onDrawBehind {
        drawRect(brush)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiquidGlassPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    accentColor: Color = Color.White,
    isActive: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 13.dp, vertical = 7.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 550f),
        label = "pillScale",
    )

    val isPreview = LocalInspectionMode.current
    val glassModifier = if (isPreview) {
        previewGlassModifier(
            shape = RoundedCornerShape(999.dp),
            accentColor = accentColor,
            isActive = isActive,
            baseAlpha = if (isActive) 0.64f else 0.50f,
        )
    } else {
        Modifier.liquidGlassSurface(
            cornerRadius = 999.dp,
            accentColor = accentColor,
            accentStrength = if (isActive) 0.85f else 0f,
            baseAlpha = if (isActive) 0.64f else 0.50f,
            isPressed = pressed,
        )
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(999.dp))
            .then(glassModifier)
            .then(
                if (onClick != null && onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
fun LiquidGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    accentColor: Color = Color.White,
    isActive: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 600f),
        label = "iconScale",
    )

    val isPreview = LocalInspectionMode.current
    val glassModifier = if (isPreview) {
        previewGlassModifier(
            shape = CircleShape,
            accentColor = accentColor,
            isActive = isActive,
            baseAlpha = if (isActive) 0.62f else 0.48f,
        )
    } else {
        Modifier.liquidGlassSurface(
            cornerRadius = size / 2,
            accentColor = accentColor,
            accentStrength = if (isActive) 0.9f else 0f,
            baseAlpha = if (isActive) 0.62f else 0.48f,
            isPressed = pressed,
        )
    }

    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .then(glassModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
fun LiquidGlassPanel(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    shape: Shape = RoundedCornerShape(cornerRadius),
    accentColor: Color = Color.White,
    accentStrength: Float = 0.12f,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val isPreview = LocalInspectionMode.current
    val glassModifier = if (isPreview) {
        previewGlassModifier(
            shape = shape,
            accentColor = accentColor,
            isActive = accentStrength > 0.15f,
            baseAlpha = 0.72f,
        )
    } else {
        Modifier.liquidGlassSurface(
            cornerRadius = cornerRadius,
            accentColor = accentColor,
            accentStrength = accentStrength,
            baseAlpha = 0.68f,
            isPressed = false,
        )
    }

    Box(
        modifier = modifier
            .clip(shape)
            .then(glassModifier)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun LiquidGlassShutterButton(
    onClick: () -> Unit,
    accentColor: Color,
    isCapturing: Boolean,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val innerScale by animateFloatAsState(
        targetValue = when {
            isCapturing -> 0.84f
            pressed -> 0.90f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 620f),
        label = "shutterInnerScale",
    )

    val isPreview = LocalInspectionMode.current

    Box(
        modifier = modifier
            .size(76.dp)
            .clip(CircleShape)
            .then(
                if (isPreview) {
                    previewGlassModifier(
                        shape = CircleShape,
                        accentColor = accentColor,
                        isActive = true,
                        baseAlpha = 0.45f,
                    )
                } else {
                    Modifier.liquidGlassSurface(
                        cornerRadius = 38.dp,
                        accentColor = accentColor,
                        accentStrength = 0.35f,
                        baseAlpha = 0.42f,
                        isPressed = pressed,
                    )
                },
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = !isCapturing,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Inner high-gloss acrylic shutter dome
        Box(
            modifier = Modifier
                .size(58.dp)
                .graphicsLayer {
                    scaleX = innerScale
                    scaleY = innerScale
                }
                .clip(CircleShape)
                .then(
                    if (isPreview) {
                        Modifier
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.95f),
                                        Color(0xFFDADEE6).copy(alpha = 0.88f),
                                    ),
                                ),
                            )
                            .border(1.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                    } else {
                        Modifier.liquidGlassSurface(
                            cornerRadius = 29.dp,
                            accentColor = Color.White,
                            accentStrength = 0.45f,
                            baseAlpha = 0.90f,
                            isPressed = pressed,
                        )
                    },
                ),
        )
    }
}

private fun previewGlassModifier(
    shape: Shape,
    accentColor: Color,
    isActive: Boolean,
    baseAlpha: Float,
): Modifier {
    val borderColor = if (isActive) {
        accentColor.copy(alpha = 0.68f)
    } else {
        Color.White.copy(alpha = 0.24f)
    }
    return Modifier
        .background(
            brush = Brush.verticalGradient(
                listOf(
                    Color(0xFF1F232A).copy(alpha = baseAlpha),
                    Color(0xFF0E1014).copy(alpha = (baseAlpha + 0.14f).coerceAtMost(0.95f)),
                ),
            ),
            shape = shape,
        )
        .border(width = 0.85.dp, color = borderColor, shape = shape)
}
