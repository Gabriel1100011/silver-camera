package com.silver.camera.camera

import android.hardware.camera2.CaptureRequest
import com.silver.camera.model.AwbTarget
import com.silver.camera.model.FilmStock

/**
 * Applies hardware-locked White Balance per film stock when supported by the Camera2 HAL,
 * falling back to calibrated shader temperature shift on limited devices/emulators.
 */
object FixedWhiteBalanceController {

    data class WbApplyResult(
        val hardwareFixedApplied: Boolean,
        val fallbackShaderShift: Float,
    )

    fun applyForFilm(
        builder: CaptureRequest.Builder,
        filmStock: FilmStock,
        availableAwbModes: IntArray,
    ): WbApplyResult {
        return when (filmStock.awbTarget) {
            AwbTarget.DAYLIGHT_5500K -> {
                if (availableAwbModes.contains(CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT)) {
                    builder.set(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
                    )
                    WbApplyResult(hardwareFixedApplied = true, fallbackShaderShift = 0f)
                } else {
                    builder.set(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_AUTO,
                    )
                    val shift = if (filmStock == FilmStock.COLOR_200) 0.2f else 0f
                    WbApplyResult(hardwareFixedApplied = false, fallbackShaderShift = shift)
                }
            }

            AwbTarget.TUNGSTEN_3200K -> {
                if (availableAwbModes.contains(CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT)) {
                    builder.set(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
                    )
                    WbApplyResult(hardwareFixedApplied = true, fallbackShaderShift = 0f)
                } else {
                    builder.set(
                        CaptureRequest.CONTROL_AWB_MODE,
                        CaptureRequest.CONTROL_AWB_MODE_AUTO,
                    )
                    WbApplyResult(hardwareFixedApplied = false, fallbackShaderShift = -1.0f)
                }
            }
        }
    }
}
