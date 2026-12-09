package com.silver.camera.gl

import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.FilmStock
import com.silver.camera.model.GrainMath

data class FilmRenderConfig(
    val filmStock: FilmStock = FilmStock.COLOR_200,
    val bwFilter: BwLightFilter = BwLightFilter.NONE,
    val aspectFrame: AspectFrame = AspectFrame.RATIO_3_2,
    val fallbackWbShift: Float = 0f,
    val sourceAspectRatio: Float = 0.75f,
    val grainStrength: Float = GrainMath.amountToShaderStrength(0.25f),
    val grainGridSize: Float = GrainMath.sizeToGrainGrid(0.10f),
    val shaderId: Int = filmStock.shaderId,
    val halationStrength: Float = filmStock.halationStrength,
    val customIsBw: Boolean = false,
    val useBwFilterOverride: Boolean = false,
    val vignetteStrength: Float = if (filmStock == FilmStock.COLOR_200) 0.15f else 0.075f,
    val vignetteStart: Float = if (filmStock == FilmStock.COLOR_200) 0.08f else 0.18f,
    val customLutBytes: ByteArray? = null,
    val customLutVersion: Long = 0L,
)

data class CaptureProcessConfig(
    val filmStock: FilmStock,
    val bwFilter: BwLightFilter,
    val aspectFrame: AspectFrame,
    val fallbackWbShift: Float,
    val isFrontFacing: Boolean,
    val deviceRotationDegrees: Int,
    val grainStrength: Float = GrainMath.amountToShaderStrength(0.25f),
    val grainGridSize: Float = GrainMath.sizeToGrainGrid(0.10f),
    val shaderId: Int = filmStock.shaderId,
    val halationStrength: Float = filmStock.halationStrength,
    val customIsBw: Boolean = false,
    val useBwFilterOverride: Boolean = false,
    val vignetteStrength: Float = if (filmStock == FilmStock.COLOR_200) 0.15f else 0.075f,
    val vignetteStart: Float = if (filmStock == FilmStock.COLOR_200) 0.08f else 0.18f,
    val customLutBytes: ByteArray? = null,
)
