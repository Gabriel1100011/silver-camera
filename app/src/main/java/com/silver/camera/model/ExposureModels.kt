package com.silver.camera.model

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class ExposureMode {
    AUTO,
    SHUTTER_PRIORITY,
}

enum class ExposureLimitState {
    OPTIMAL,
    UNDEREXPOSED,
    OVEREXPOSED,
}

data class ShutterSpeedStop(
    val label: String,
    val exposureTimeNs: Long,
)

/**
 * Mechanical shutter speed stops and exposure formatting helpers.
 */
object ShutterSpeedTable {
    val ALL_STOPS: List<ShutterSpeedStop> = listOf(
        ShutterSpeedStop("1/4000", 250_000L),
        ShutterSpeedStop("1/2000", 500_000L),
        ShutterSpeedStop("1/1000", 1_000_000L),
        ShutterSpeedStop("1/500", 2_000_000L),
        ShutterSpeedStop("1/250", 4_000_000L),
        ShutterSpeedStop("1/125", 8_000_000L),
        ShutterSpeedStop("1/60", 16_666_667L),
        ShutterSpeedStop("1/30", 33_333_333L),
        ShutterSpeedStop("1/15", 66_666_667L),
        ShutterSpeedStop("1/8", 125_000_000L),
        ShutterSpeedStop("1/4", 250_000_000L),
        ShutterSpeedStop("1/2", 500_000_000L),
        ShutterSpeedStop("1\"", 1_000_000_000L),
    )

    fun supportedStops(minNs: Long, maxNs: Long): List<ShutterSpeedStop> {
        val filtered = ALL_STOPS.filter { it.exposureTimeNs in minNs..maxNs }
        return filtered.ifEmpty { listOf(ShutterSpeedStop("1/125", 8_000_000L)) }
    }

    fun nearestStop(
        exposureTimeNs: Long,
        stops: List<ShutterSpeedStop> = ALL_STOPS,
    ): ShutterSpeedStop {
        return stops.minByOrNull { abs(it.exposureTimeNs - exposureTimeNs) }
            ?: ShutterSpeedStop("1/125", 8_000_000L)
    }

    fun formatShutterSpeed(exposureTimeNs: Long): String {
        if (exposureTimeNs <= 0L) return "—"
        if (exposureTimeNs >= 750_000_000L) {
            val sec = exposureTimeNs / 1_000_000_000.0
            return if (abs(sec - sec.roundToLong()) < 0.15) {
                "${sec.roundToLong()}\""
            } else {
                String.format(Locale.US, "%.1f\"", sec)
            }
        }
        val denom = (1_000_000_000.0 / exposureTimeNs).roundToLong().coerceAtLeast(2L)
        return "1/$denom"
    }

    fun formatEv(ev: Float): String {
        val rounded = (ev * 10f).toInt() / 10f
        return when {
            abs(rounded) < 0.05f -> "+0.0"
            rounded > 0f -> String.format(Locale.US, "+%.1f", rounded)
            else -> String.format(Locale.US, "%.1f", rounded)
        }
    }
}
