package com.silver.camera.model

/**
 * Optical contrast filters for black-and-white panchromatic film (Pan 400).
 * Linear RGB channel weights sum to 1.0f to preserve overall exposure balance.
 */
enum class BwLightFilter(
    val displayName: String,
    val shortLabel: String,
    val redWeight: Float,
    val greenWeight: Float,
    val blueWeight: Float,
    val tintColorArgb: Long,
) {
    NONE(
        displayName = "Off",
        shortLabel = "○",
        redWeight = 0.30f,
        greenWeight = 0.58f,
        blueWeight = 0.12f,
        tintColorArgb = 0xFFE8E8E8L,
    ),
    YELLOW(
        displayName = "Yellow #8",
        shortLabel = "Y",
        redWeight = 0.42f,
        greenWeight = 0.54f,
        blueWeight = 0.04f,
        tintColorArgb = 0xFFF2C94CL,
    ),
    ORANGE(
        displayName = "Orange #21",
        shortLabel = "O",
        redWeight = 0.62f,
        greenWeight = 0.36f,
        blueWeight = 0.02f,
        tintColorArgb = 0xFFF28C38L,
    ),
    RED(
        displayName = "Red #25",
        shortLabel = "R",
        redWeight = 0.84f,
        greenWeight = 0.15f,
        blueWeight = 0.01f,
        tintColorArgb = 0xFFE5484DL,
    );

    /**
     * Cycles through optical B&W filters in order.
     */
    fun next(): BwLightFilter {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}
