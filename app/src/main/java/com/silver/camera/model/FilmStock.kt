package com.silver.camera.model

/**
 * Calibrated hardware white-balance targets for each film stock.
 */
enum class AwbTarget {
    DAYLIGHT_5500K,
    TUNGSTEN_3200K,
}

/**
 * Photographic film stocks emulated by Silver Camera.
 */
enum class FilmStock(
    val displayName: String,
    val shortLabel: String,
    val subtitle: String,
    val wbLabel: String,
    val awbTarget: AwbTarget,
    val boxIso: Int,
    val halationStrength: Float,
    val grainStrength: Float,
    val accentColorArgb: Long,
    val supportsBwFilters: Boolean,
    val shaderId: Int,
) {
    COLOR_200(
        displayName = "Color 200",
        shortLabel = "200",
        subtitle = "Kodak Gold · 5500K",
        wbLabel = "5500K",
        awbTarget = AwbTarget.DAYLIGHT_5500K,
        boxIso = 200,
        halationStrength = 0.0f,
        grainStrength = 0.042f,
        accentColorArgb = 0xFFE8B84BL,
        supportsBwFilters = false,
        shaderId = 0,
    ),
    COLOR_NIGHT_800T(
        displayName = "ColorNight 800T",
        shortLabel = "800T",
        subtitle = "CineStill · 3200K",
        wbLabel = "3200K",
        awbTarget = AwbTarget.TUNGSTEN_3200K,
        boxIso = 800,
        halationStrength = 0.72f,
        grainStrength = 0.082f,
        accentColorArgb = 0xFFFF5242L,
        supportsBwFilters = false,
        shaderId = 1,
    ),
    PAN_400(
        displayName = "Pan 400",
        shortLabel = "400",
        subtitle = "Tri-X · B&W",
        wbLabel = "B&W",
        awbTarget = AwbTarget.DAYLIGHT_5500K,
        boxIso = 400,
        halationStrength = 0.0f,
        grainStrength = 0.095f,
        accentColorArgb = 0xFFECECECL,
        supportsBwFilters = true,
        shaderId = 2,
    ),
}
