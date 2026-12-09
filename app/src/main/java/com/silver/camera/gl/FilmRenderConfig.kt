package com.silver.camera.gl

import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.FilmStock

data class FilmRenderConfig(
    val filmStock: FilmStock = FilmStock.COLOR_200,
    val bwFilter: BwLightFilter = BwLightFilter.NONE,
    val aspectFrame: AspectFrame = AspectFrame.RATIO_3_2,
    val fallbackWbShift: Float = 0f,
    val sourceAspectRatio: Float = 0.75f,
)

data class CaptureProcessConfig(
    val filmStock: FilmStock,
    val bwFilter: BwLightFilter,
    val aspectFrame: AspectFrame,
    val fallbackWbShift: Float,
    val isFrontFacing: Boolean,
    val deviceRotationDegrees: Int,
)
