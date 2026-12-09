package com.silver.camera.model

import kotlin.math.abs

enum class CustomWbTarget(val label: String, val shortLabel: String) {
    DAYLIGHT_5500K("Daylight 5500K", "5500K"),
    TUNGSTEN_3200K("Tungsten 3200K", "3200K"),
    DNG_TEMPERATURE("DNG Temperature", "DNG WB"),
}

data class CurvePoint(val x: Float, val y: Float)

data class DngDevelopRecipe(
    val exposureEv: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val vibrance: Float = 0f,
    val saturation: Float = 0f,
    val whiteBalanceTag: String? = null,
    val temperatureKelvin: Int? = null,
    val tint: Float = 0f,
    val convertToGrayscale: Boolean = false,
    val grayMixer: List<Float> = List(8) { 0f },
    val masterCurve: List<CurvePoint> = emptyList(),
    val redCurve: List<CurvePoint> = emptyList(),
    val greenCurve: List<CurvePoint> = emptyList(),
    val blueCurve: List<CurvePoint> = emptyList(),
    val hslHue: List<Float> = List(8) { 0f },
    val hslSat: List<Float> = List(8) { 0f },
    val hslLum: List<Float> = List(8) { 0f },
    val shadowHue: Float = 0f,
    val shadowSat: Float = 0f,
    val midtoneHue: Float = 0f,
    val midtoneSat: Float = 0f,
    val highlightHue: Float = 0f,
    val highlightSat: Float = 0f,
    val balance: Float = 0f,
    val vignetteAmount: Float = 0f,
    val vignetteMidpoint: Float = 50f,
    val grainAmount: Float? = null,
    val grainSize: Float? = null,
) {
    fun detectedEditBadges(): List<String> = buildList {
        if (masterCurve.size >= 2 || redCurve.size >= 2 || greenCurve.size >= 2 || blueCurve.size >= 2) {
            add("Curves")
        }
        if (hslHue.any { abs(it) > 0.5f } || hslSat.any { abs(it) > 0.5f } || hslLum.any { abs(it) > 0.5f }) {
            add("HSL")
        }
        if (convertToGrayscale) {
            add("B&W")
        }
        if (shadowSat > 0.5f || midtoneSat > 0.5f || highlightSat > 0.5f) {
            add("Color Grade")
        }
        if (abs(exposureEv) > 0.01f || abs(contrast) > 0.5f || abs(highlights) > 0.5f ||
            abs(shadows) > 0.5f || abs(whites) > 0.5f || abs(blacks) > 0.5f ||
            abs(vibrance) > 0.5f || abs(saturation) > 0.5f
        ) {
            add("Tone")
        }
        if (abs(vignetteAmount) > 0.5f) {
            add("Vignette")
        }
        if ((grainAmount ?: 0f) > 0.5f) {
            add("Grain")
        }
    }

    fun vignetteUniforms(): Pair<Float, Float> {
        if (vignetteAmount >= -0.5f) return 0f to 0.18f
        val strength = ((-vignetteAmount) / 100f * 0.62f).coerceIn(0.02f, 0.55f)
        val midpointNorm = (vignetteMidpoint / 100f).coerceIn(0f, 1f)
        val startDistSq = (0.04f + midpointNorm * 0.20f).coerceIn(0.04f, 0.28f)
        return strength to startDistSq
    }
}

val CUSTOM_ACCENT_PALETTE: List<Long> = listOf(
    0xFFE8B84BL,
    0xFFFF5242L,
    0xFFECECECL,
    0xFFE98B6BL,
    0xFF52C79AL,
    0xFF5C9EFFL,
    0xFFB388FFL,
)

data class CustomFilmFilter(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val accentColorArgb: Long,
    val wbTarget: CustomWbTarget,
    val fixedKelvin: Int?,
    val defaultHalation: Boolean,
    val defaultGrainAmount: Float,
    val defaultGrainSize: Float,
    val supportsBwFilters: Boolean,
    val recipe: DngDevelopRecipe,
)

data class FilmPresetOption(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val wbLabel: String,
    val accentColorArgb: Long,
    val supportsBwFilters: Boolean,
    val defaultHalation: Boolean,
    val defaultGrainAmount: Float,
    val defaultGrainSize: Float,
    val builtInStock: FilmStock? = null,
    val customFilter: CustomFilmFilter? = null,
) {
    val isCustom: Boolean get() = customFilter != null

    companion object {
        fun builtInId(stock: FilmStock): String = "builtin:${stock.name}"

        fun fromBuiltIn(stock: FilmStock): FilmPresetOption = FilmPresetOption(
            id = builtInId(stock),
            displayName = stock.displayName,
            shortLabel = stock.shortLabel,
            wbLabel = stock.wbLabel,
            accentColorArgb = stock.accentColorArgb,
            supportsBwFilters = stock.supportsBwFilters,
            defaultHalation = stock.halationStrength > 0.01f,
            defaultGrainAmount = GrainMath.defaultAmountFor(stock),
            defaultGrainSize = GrainMath.defaultSizeFor(stock),
            builtInStock = stock,
            customFilter = null,
        )

        fun fromCustom(custom: CustomFilmFilter): FilmPresetOption {
            val wbLabel = when {
                custom.supportsBwFilters -> "B&W"
                custom.wbTarget == CustomWbTarget.TUNGSTEN_3200K -> "3200K"
                custom.wbTarget == CustomWbTarget.DNG_TEMPERATURE && custom.fixedKelvin != null ->
                    "${custom.fixedKelvin}K"
                else -> "5500K"
            }
            return FilmPresetOption(
                id = custom.id,
                displayName = custom.displayName,
                shortLabel = custom.shortLabel,
                wbLabel = wbLabel,
                accentColorArgb = custom.accentColorArgb,
                supportsBwFilters = custom.supportsBwFilters,
                defaultHalation = custom.defaultHalation,
                defaultGrainAmount = custom.defaultGrainAmount,
                defaultGrainSize = custom.defaultGrainSize,
                builtInStock = null,
                customFilter = custom,
            )
        }
    }
}

sealed interface FilterDialogState {
    data class CreateFromDng(
        val sourceFileName: String,
        val recipe: DngDevelopRecipe,
        val suggestedName: String,
        val suggestedShortLabel: String,
    ) : FilterDialogState

    data class EditCustom(
        val filter: CustomFilmFilter,
    ) : FilterDialogState

    data class BuiltInActions(
        val stock: FilmStock,
    ) : FilterDialogState
}
