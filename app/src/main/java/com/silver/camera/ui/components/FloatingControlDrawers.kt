package com.silver.camera.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.silver.camera.model.ActiveDrawer
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CameraUiState
import com.silver.camera.model.ExposureLimitState
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmPresetOption
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FocusMath
import com.silver.camera.model.FocusMode
import com.silver.camera.model.FocalLengthMath
import com.silver.camera.model.GrainMath
import com.silver.camera.model.ShutterSpeedStop
import com.silver.camera.model.ShutterSpeedTable
import com.silver.camera.model.WhiteBalanceMath
import com.silver.camera.model.WhiteBalanceMode
import com.silver.camera.ui.glass.LiquidGlassIconButton
import com.silver.camera.ui.glass.LiquidGlassPanel
import com.silver.camera.ui.glass.LiquidGlassPill
import com.silver.camera.ui.theme.SilverColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Renders the single active floating liquid-glass drawer above the bottom dock.
 */
@Composable
fun FloatingControlDrawers(
    uiState: CameraUiState,
    onSelectFilmPreset: (FilmPresetOption) -> Unit,
    onLongPressFilmPreset: (FilmPresetOption) -> Unit,
    onImportDngClick: () -> Unit,
    onRestoreBuiltIns: () -> Unit,
    onSelectBwFilter: (BwLightFilter) -> Unit,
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
    onFocalLengthDragged: (Float) -> Unit,
    onPrimeSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activePreset = uiState.activeFilmPreset
    val filmAccent = Color(activePreset.accentColorArgb)

    AnimatedContent(
        targetState = uiState.activeDrawer,
        transitionSpec = {
            (fadeIn() + slideInVertically { it / 5 }) togetherWith
                (fadeOut() + slideOutVertically { it / 5 })
        },
        label = "activeDrawer",
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) { drawer ->
        when (drawer) {
            ActiveDrawer.NONE,
            ActiveDrawer.TOP_MENU -> Spacer(modifier = Modifier.height(0.dp))

            ActiveDrawer.FILM -> FilmDrawer(
                presets = uiState.visibleFilmPresets,
                activePreset = activePreset,
                hasHiddenBuiltIns = uiState.hiddenBuiltInStocks.isNotEmpty(),
                selectedFilter = uiState.bwFilter,
                iconRotationDegrees = uiState.iconRotationDegrees,
                onSelectPreset = onSelectFilmPreset,
                onLongPressPreset = onLongPressFilmPreset,
                onImportDngClick = onImportDngClick,
                onRestoreBuiltIns = onRestoreBuiltIns,
                onSelectBwFilter = onSelectBwFilter,
            )

            ActiveDrawer.EXPOSURE -> ExposureDrawer(
                uiState = uiState,
                accentColor = filmAccent,
                onSelectExposureMode = onSelectExposureMode,
                onEvChanged = onEvChanged,
                onShutterStopSelected = onShutterStopSelected,
            )

            ActiveDrawer.WHITE_BALANCE -> WhiteBalanceDrawer(
                uiState = uiState,
                accentColor = filmAccent,
                onSelectWhiteBalanceMode = onSelectWhiteBalanceMode,
                onCustomWbKelvinDragged = onCustomWbKelvinDragged,
                onWbKelvinPresetSelected = onWbKelvinPresetSelected,
            )

            ActiveDrawer.GRAIN -> GrainDrawer(
                grainAmount = uiState.grainAmount,
                grainSize = uiState.grainSize,
                isCustomGrain = uiState.isCustomGrain,
                accentColor = filmAccent,
                onAmountChanged = onGrainAmountChanged,
                onSizeChanged = onGrainSizeChanged,
                onResetGrain = onResetGrain,
            )

            ActiveDrawer.FOCUS -> FocusDrawer(
                uiState = uiState,
                accentColor = filmAccent,
                onSelectFocusMode = onSelectFocusMode,
                onManualFocusChanged = onManualFocusChanged,
                onManualFocusPresetSelected = onManualFocusPresetSelected,
            )

            ActiveDrawer.ZOOM -> ZoomDrawer(
                uiState = uiState,
                accentColor = filmAccent,
                onFocalLengthDragged = onFocalLengthDragged,
                onPrimeSelected = onPrimeSelected,
            )
        }
    }
}

@Composable
private fun FilmDrawer(
    presets: List<FilmPresetOption>,
    activePreset: FilmPresetOption,
    hasHiddenBuiltIns: Boolean,
    selectedFilter: BwLightFilter,
    iconRotationDegrees: Float,
    onSelectPreset: (FilmPresetOption) -> Unit,
    onLongPressPreset: (FilmPresetOption) -> Unit,
    onImportDngClick: () -> Unit,
    onRestoreBuiltIns: () -> Unit,
    onSelectBwFilter: (BwLightFilter) -> Unit,
) {
    val activeAccent = Color(activePreset.accentColorArgb)
    LiquidGlassPanel(
        accentColor = activeAccent,
        accentStrength = 0.22f,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                presets.forEach { option ->
                    val isSelected = option.id == activePreset.id
                    val accent = Color(option.accentColorArgb)
                    LiquidGlassPill(
                        onClick = { onSelectPreset(option) },
                        onLongClick = { onLongPressPreset(option) },
                        accentColor = accent,
                        isActive = isSelected,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(accent),
                                )
                                Text(
                                    text = option.shortLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = SilverColors.GlassTextPrimary,
                                )
                            }
                            Text(
                                text = option.wbLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) accent else SilverColors.GlassTextMuted,
                            )
                        }
                    }
                }

                // Import DNG / XMP filter button
                LiquidGlassPill(
                    onClick = onImportDngClick,
                    accentColor = activeAccent,
                    isActive = false,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Import DNG Filter",
                            tint = SilverColors.GlassTextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "DNG",
                            style = MaterialTheme.typography.labelSmall,
                            color = SilverColors.GlassTextMuted,
                        )
                    }
                }

                if (hasHiddenBuiltIns) {
                    LiquidGlassIconButton(
                        onClick = onRestoreBuiltIns,
                        size = 40.dp,
                        accentColor = activeAccent,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = "Restore Built-in Films",
                            tint = SilverColors.GlassTextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // Conditional optical B&W light filters for Pan 400 or B&W custom DNG filters
            if (activePreset.supportsBwFilters) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BwLightFilter.entries.forEach { filter ->
                        val isSelected = filter == selectedFilter
                        val filterColor = Color(filter.tintColorArgb)
                        LiquidGlassPill(
                            onClick = { onSelectBwFilter(filter) },
                            accentColor = filterColor,
                            isActive = isSelected,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            RotatingContent(rotationDegrees = iconRotationDegrees) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (filter == BwLightFilter.NONE) {
                                                    Color.Transparent
                                                } else {
                                                    filterColor
                                                },
                                            )
                                            .border(1.dp, filterColor, CircleShape),
                                    )
                                    Text(
                                        text = filter.displayName.substringBefore(" "),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isSelected) {
                                            SilverColors.GlassTextPrimary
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
    }
}

@Composable
private fun ExposureDrawer(
    uiState: CameraUiState,
    accentColor: Color,
    onSelectExposureMode: (ExposureMode) -> Unit,
    onEvChanged: (Float) -> Unit,
    onShutterStopSelected: (ShutterSpeedStop) -> Unit,
) {
    LiquidGlassPanel(
        accentColor = accentColor,
        accentStrength = 0.18f,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiquidGlassPill(
                        onClick = { onSelectExposureMode(ExposureMode.AUTO) },
                        accentColor = accentColor,
                        isActive = uiState.exposureMode == ExposureMode.AUTO,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "AUTO",
                            style = MaterialTheme.typography.labelMedium,
                            color = SilverColors.GlassTextPrimary,
                        )
                    }
                    LiquidGlassPill(
                        onClick = { onSelectExposureMode(ExposureMode.SHUTTER_PRIORITY) },
                        accentColor = accentColor,
                        isActive = uiState.exposureMode == ExposureMode.SHUTTER_PRIORITY,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "SHUTTER",
                            style = MaterialTheme.typography.labelMedium,
                            color = SilverColors.GlassTextPrimary,
                        )
                    }
                }

                // Live shutter + ISO telemetry + exposure limit badge
                val limitColor = when (uiState.exposureLimitState) {
                    ExposureLimitState.OPTIMAL -> SilverColors.GlassTextSecondary
                    ExposureLimitState.UNDEREXPOSED -> SilverColors.WarningAmber
                    ExposureLimitState.OVEREXPOSED -> SilverColors.AlertCrimson
                }
                val shutterText = if (uiState.exposureMode == ExposureMode.SHUTTER_PRIORITY) {
                    uiState.selectedShutterStop.label
                } else {
                    ShutterSpeedTable.formatShutterSpeed(uiState.liveShutterNs)
                }
                val limitSuffix = when (uiState.exposureLimitState) {
                    ExposureLimitState.OPTIMAL -> ""
                    ExposureLimitState.UNDEREXPOSED -> " · LOW"
                    ExposureLimitState.OVEREXPOSED -> " · CLIP"
                }
                Text(
                    text = "$shutterText · ISO ${uiState.meteredIso}$limitSuffix",
                    style = MaterialTheme.typography.labelMedium,
                    color = limitColor,
                )
            }

            // EV Compensation Haptic Slider (-2.0 .. +2.0 EV)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "EV COMP",
                        style = MaterialTheme.typography.labelSmall,
                        color = SilverColors.GlassTextMuted,
                    )
                    Text(
                        text = ShutterSpeedTable.formatEv(uiState.evCompensation),
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                    )
                }
                EvCompensationRuler(
                    ev = uiState.evCompensation,
                    minEv = uiState.capabilities.minEv,
                    maxEv = uiState.capabilities.maxEv,
                    accentColor = accentColor,
                    onEvChanged = onEvChanged,
                )
            }

            // Shutter Speed Priority Ruler
            if (uiState.exposureMode == ExposureMode.SHUTTER_PRIORITY) {
                val stops = uiState.capabilities.supportedShutterStops
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "SHUTTER SPEED",
                            style = MaterialTheme.typography.labelSmall,
                            color = SilverColors.GlassTextMuted,
                        )
                        Text(
                            text = uiState.selectedShutterStop.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = accentColor,
                        )
                    }
                    ShutterSpeedRuler(
                        stops = stops,
                        selectedStop = uiState.selectedShutterStop,
                        accentColor = accentColor,
                        onStopSelected = onShutterStopSelected,
                    )
                }
            }
        }
    }
}

@Composable
private fun EvCompensationRuler(
    ev: Float,
    minEv: Float,
    maxEv: Float,
    accentColor: Color,
    onEvChanged: (Float) -> Unit,
) {
    var widthPx by remember { mutableFloatStateOf(1f) }
    val span = (maxEv - minEv).coerceAtLeast(1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(minEv, maxEv) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                    val raw = minEv + frac * span
                    val snapped = (raw * 3f).roundToInt() / 3f
                    onEvChanged(snapped.coerceIn(minEv, maxEv))
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
            val totalTicks = ((span * 3f).roundToInt()).coerceAtLeast(6)
            for (i in 0..totalTicks) {
                val x = (i.toFloat() / totalTicks.toFloat()) * size.width
                val isMajor = i % 3 == 0
                val tickH = if (isMajor) 14.dp.toPx() else 7.dp.toPx()
                drawLine(
                    color = if (isMajor) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.25f),
                    start = Offset(x, size.height - tickH),
                    end = Offset(x, size.height),
                    strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx(),
                )
            }
            val indicatorX = ((ev - minEv) / span).coerceIn(0f, 1f) * size.width
            drawLine(
                color = accentColor,
                start = Offset(indicatorX, 0f),
                end = Offset(indicatorX, size.height),
                strokeWidth = 2.4.dp.toPx(),
            )
        }
    }
}

@Composable
private fun ShutterSpeedRuler(
    stops: List<ShutterSpeedStop>,
    selectedStop: ShutterSpeedStop,
    accentColor: Color,
    onStopSelected: (ShutterSpeedStop) -> Unit,
) {
    var widthPx by remember { mutableFloatStateOf(1f) }
    val selectedIdx = stops.indexOfFirst { it.exposureTimeNs == selectedStop.exposureTimeNs }
        .coerceAtLeast(0)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(stops) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                    val idx = (frac * (stops.size - 1)).roundToInt().coerceIn(0, stops.lastIndex)
                    onStopSelected(stops[idx])
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            stops.forEachIndexed { idx, stop ->
                val isSelected = idx == selectedIdx
                val showLabel = isSelected || idx == 0 || idx == stops.lastIndex || idx % 3 == 0
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onStopSelected(stop) }
                        .padding(horizontal = 3.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (showLabel) {
                        Text(
                            text = stop.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) accentColor else SilverColors.GlassTextMuted,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .width(1.5.dp)
                                .height(8.dp)
                                .background(Color.White.copy(alpha = 0.25f)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomDrawer(
    uiState: CameraUiState,
    accentColor: Color,
    onFocalLengthDragged: (Float) -> Unit,
    onPrimeSelected: (Int) -> Unit,
) {
    val range = uiState.capabilities.focalLengthRangeMm
    val primes = uiState.capabilities.primeStopsMm
    val span = (range.endInclusive - range.start).coerceAtLeast(1f)
    var widthPx by remember { mutableFloatStateOf(1f) }

    LiquidGlassPanel(
        accentColor = accentColor,
        accentStrength = 0.18f,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "35MM EQUIV",
                    style = MaterialTheme.typography.labelSmall,
                    color = SilverColors.GlassTextMuted,
                )
                Text(
                    text = FocalLengthMath.formatFocalLength(uiState.focalLengthMm),
                    style = MaterialTheme.typography.titleMedium,
                    color = accentColor,
                )
            }

            // Continuous haptic focal-length ruler
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                    .pointerInput(range) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                            val rawMm = range.start + frac * span
                            onFocalLengthDragged(rawMm)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
                    val steps = 32
                    for (i in 0..steps) {
                        val x = (i.toFloat() / steps.toFloat()) * size.width
                        val major = i % 4 == 0
                        val h = if (major) 14.dp.toPx() else 7.dp.toPx()
                        drawLine(
                            color = if (major) Color.White.copy(alpha = 0.50f) else Color.White.copy(alpha = 0.22f),
                            start = Offset(x, size.height - h),
                            end = Offset(x, size.height),
                            strokeWidth = if (major) 1.4.dp.toPx() else 1.dp.toPx(),
                        )
                    }
                    // Classic prime markers
                    primes.forEach { prime ->
                        val px = ((prime - range.start) / span).coerceIn(0f, 1f) * size.width
                        drawCircle(
                            color = Color.White.copy(alpha = 0.72f),
                            radius = 2.2.dp.toPx(),
                            center = Offset(px, 3.dp.toPx()),
                        )
                    }
                    // Active needle
                    val needleX = ((uiState.focalLengthMm - range.start) / span).coerceIn(0f, 1f) * size.width
                    drawLine(
                        color = accentColor,
                        start = Offset(needleX, 0f),
                        end = Offset(needleX, size.height),
                        strokeWidth = 2.5.dp.toPx(),
                    )
                }
            }

            // Quick-tap classic prime stops
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                primes.forEach { prime ->
                    val isNearPrime = abs(uiState.focalLengthMm - prime) <= 0.6f
                    LiquidGlassPill(
                        onClick = { onPrimeSelected(prime) },
                        accentColor = accentColor,
                        isActive = isNearPrime,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = "$prime",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isNearPrime) accentColor else SilverColors.GlassTextSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WhiteBalanceDrawer(
    uiState: CameraUiState,
    accentColor: Color,
    onSelectWhiteBalanceMode: (WhiteBalanceMode) -> Unit,
    onCustomWbKelvinDragged: (Float) -> Unit,
    onWbKelvinPresetSelected: (Int) -> Unit,
) {
    LiquidGlassPanel(
        accentColor = accentColor,
        accentStrength = 0.18f,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        WhiteBalanceMode.FILM to "FILM",
                        WhiteBalanceMode.AUTO to "AUTO",
                        WhiteBalanceMode.CUSTOM to "CUSTOM",
                    ).forEach { (mode, label) ->
                        LiquidGlassPill(
                            onClick = { onSelectWhiteBalanceMode(mode) },
                            accentColor = accentColor,
                            isActive = uiState.whiteBalanceMode == mode,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = SilverColors.GlassTextPrimary,
                            )
                        }
                    }
                }

                val statusText = when (uiState.whiteBalanceMode) {
                    WhiteBalanceMode.FILM -> "${uiState.filmStock.wbLabel} · FILM"
                    WhiteBalanceMode.AUTO -> "AUTO"
                    WhiteBalanceMode.CUSTOM -> WhiteBalanceMath.formatKelvin(uiState.customWbKelvin)
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = accentColor,
                )
            }

            if (uiState.whiteBalanceMode == WhiteBalanceMode.CUSTOM) {
                val minK = WhiteBalanceMath.MIN_KELVIN.toFloat()
                val maxK = WhiteBalanceMath.MAX_KELVIN.toFloat()
                val span = (maxK - minK).coerceAtLeast(1f)
                var widthPx by remember { mutableFloatStateOf(1f) }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                                onCustomWbKelvinDragged(minK + frac * span)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
                        drawLine(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xFF6FA8FF),
                                    Color(0xFFFFFFFF),
                                    Color(0xFFFFB85C),
                                ),
                            ),
                            start = Offset(0f, size.height - 16.dp.toPx()),
                            end = Offset(size.width, size.height - 16.dp.toPx()),
                            strokeWidth = 2.dp.toPx(),
                        )
                        val totalTicks = 24
                        for (i in 0..totalTicks) {
                            val x = (i.toFloat() / totalTicks.toFloat()) * size.width
                            val major = i % 4 == 0
                            val tickH = if (major) 12.dp.toPx() else 6.dp.toPx()
                            drawLine(
                                color = if (major) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.25f),
                                start = Offset(x, size.height - tickH),
                                end = Offset(x, size.height),
                                strokeWidth = if (major) 1.4.dp.toPx() else 1.dp.toPx(),
                            )
                        }
                        val needleX = ((uiState.customWbKelvin - minK) / span).coerceIn(0f, 1f) * size.width
                        drawLine(
                            color = accentColor,
                            start = Offset(needleX, 0f),
                            end = Offset(needleX, size.height),
                            strokeWidth = 2.5.dp.toPx(),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    WhiteBalanceMath.PRESET_KELVINS.forEach { preset ->
                        val isNear = uiState.customWbKelvin == preset
                        LiquidGlassPill(
                            onClick = { onWbKelvinPresetSelected(preset) },
                            accentColor = accentColor,
                            isActive = isNear,
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = "${preset}K",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isNear) accentColor else SilverColors.GlassTextSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GrainDrawer(
    grainAmount: Float,
    grainSize: Float,
    isCustomGrain: Boolean,
    accentColor: Color,
    onAmountChanged: (Float) -> Unit,
    onSizeChanged: (Float) -> Unit,
    onResetGrain: () -> Unit,
) {
    LiquidGlassPanel(
        accentColor = accentColor,
        accentStrength = 0.18f,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "GRAIN",
                    style = MaterialTheme.typography.labelMedium,
                    color = SilverColors.GlassTextPrimary,
                )
                LiquidGlassPill(
                    onClick = onResetGrain,
                    accentColor = accentColor,
                    isActive = !isCustomGrain,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "FILM DEFAULT",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!isCustomGrain) accentColor else SilverColors.GlassTextSecondary,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "AMOUNT",
                        style = MaterialTheme.typography.labelSmall,
                        color = SilverColors.GlassTextMuted,
                    )
                    Text(
                        text = GrainMath.formatPercent(grainAmount),
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                    )
                }
                GrainSliderRuler(
                    value = grainAmount,
                    accentColor = accentColor,
                    onValueChanged = onAmountChanged,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "SIZE",
                        style = MaterialTheme.typography.labelSmall,
                        color = SilverColors.GlassTextMuted,
                    )
                    Text(
                        text = GrainMath.formatPercent(grainSize),
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                    )
                }
                GrainSliderRuler(
                    value = grainSize,
                    accentColor = accentColor,
                    onValueChanged = onSizeChanged,
                )
            }
        }
    }
}

@Composable
private fun GrainSliderRuler(
    value: Float,
    accentColor: Color,
    onValueChanged: (Float) -> Unit,
) {
    var widthPx by remember { mutableFloatStateOf(1f) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / widthPx).coerceIn(0f, 1f)
                    onValueChanged(frac)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
            val totalTicks = 20
            for (i in 0..totalTicks) {
                val x = (i.toFloat() / totalTicks.toFloat()) * size.width
                val isMajor = i % 5 == 0
                val tickH = if (isMajor) 14.dp.toPx() else 7.dp.toPx()
                drawLine(
                    color = if (isMajor) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.25f),
                    start = Offset(x, size.height - tickH),
                    end = Offset(x, size.height),
                    strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx(),
                )
            }
            val needleX = value.coerceIn(0f, 1f) * size.width
            drawLine(
                color = accentColor,
                start = Offset(needleX, 0f),
                end = Offset(needleX, size.height),
                strokeWidth = 2.4.dp.toPx(),
            )
        }
    }
}

@Composable
private fun FocusDrawer(
    uiState: CameraUiState,
    accentColor: Color,
    onSelectFocusMode: (FocusMode) -> Unit,
    onManualFocusChanged: (Float) -> Unit,
    onManualFocusPresetSelected: (Float) -> Unit,
) {
    val effectiveMode = uiState.effectiveFocusMode
    val diopters = FocusMath.sliderToDiopters(
        sliderPos = uiState.manualFocusPosition,
        minFocusDistanceDiopters = uiState.capabilities.minFocusDistanceDiopters,
    )
    val readout = when (effectiveMode) {
        FocusMode.AF_C -> "CONTINUOUS"
        FocusMode.AF_S -> "SINGLE TAP"
        FocusMode.FACE -> "FACE AF"
        FocusMode.MANUAL -> "MANUAL · ${FocusMath.formatFocusDistance(diopters)}"
    }

    LiquidGlassPanel(
        accentColor = accentColor,
        accentStrength = 0.20f,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "FOCUS",
                    style = MaterialTheme.typography.labelMedium,
                    color = SilverColors.GlassTextSecondary,
                )
                Text(
                    text = readout,
                    style = MaterialTheme.typography.labelLarge,
                    color = accentColor,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val modes = buildList {
                    add(FocusMode.AF_C)
                    add(FocusMode.AF_S)
                    if (uiState.capabilities.supportsFaceDetect) add(FocusMode.FACE)
                    if (uiState.capabilities.supportsManualFocus) add(FocusMode.MANUAL)
                }
                modes.forEach { mode ->
                    val isSel = effectiveMode == mode
                    LiquidGlassPill(
                        onClick = { onSelectFocusMode(mode) },
                        accentColor = accentColor,
                        isActive = isSel,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = mode.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSel) accentColor else SilverColors.GlassTextSecondary,
                        )
                    }
                }
            }

            if (effectiveMode == FocusMode.MANUAL) {
                var widthPx by remember { mutableFloatStateOf(1f) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "NEAR",
                        style = MaterialTheme.typography.labelSmall,
                        color = SilverColors.GlassTextMuted,
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures { change, _ ->
                                    change.consume()
                                    onManualFocusChanged((change.position.x / widthPx).coerceIn(0f, 1f))
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxWidth().height(24.dp)) {
                            val totalTicks = 20
                            for (i in 0..totalTicks) {
                                val x = (i.toFloat() / totalTicks.toFloat()) * size.width
                                val major = i % 5 == 0
                                val tickH = if (major) 12.dp.toPx() else 6.dp.toPx()
                                drawLine(
                                    color = if (major) {
                                        Color.White.copy(alpha = 0.50f)
                                    } else {
                                        Color.White.copy(alpha = 0.22f)
                                    },
                                    start = Offset(x, size.height - tickH),
                                    end = Offset(x, size.height),
                                    strokeWidth = if (major) 1.4.dp.toPx() else 1.dp.toPx(),
                                )
                            }
                            val needleX = uiState.manualFocusPosition.coerceIn(0f, 1f) * size.width
                            drawLine(
                                color = accentColor,
                                start = Offset(needleX, 0f),
                                end = Offset(needleX, size.height),
                                strokeWidth = 2.5.dp.toPx(),
                            )
                        }
                    }
                    Text(
                        text = "∞",
                        style = MaterialTheme.typography.labelLarge,
                        color = SilverColors.GlassTextMuted,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    val presets = listOf(
                        "MACRO" to uiState.capabilities.minFocusDistanceDiopters,
                        "1m" to 1.0f,
                        "2m" to 0.5f,
                        "∞" to 0.0f,
                    )
                    presets.forEach { (label, presetDiopters) ->
                        val isNear = kotlin.math.abs(diopters - presetDiopters) < 0.25f
                        LiquidGlassPill(
                            onClick = { onManualFocusPresetSelected(presetDiopters) },
                            accentColor = accentColor,
                            isActive = isNear,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isNear) accentColor else SilverColors.GlassTextSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}
