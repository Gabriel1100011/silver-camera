package com.silver.camera.camera

import android.hardware.camera2.CaptureRequest
import com.silver.camera.model.AwbTarget
import com.silver.camera.model.FilmStock
import com.silver.camera.model.WhiteBalanceMath
import com.silver.camera.model.WhiteBalanceMode

/**
 * Applies hardware-locked White Balance per film stock, Auto WB, or Custom Kelvin WB
 * when supported by the Camera2 HAL, falling back to calibrated shader temperature shift
 * on limited devices/emulators.
 */
object FixedWhiteBalanceController {

    data class WbApplyResult(
        val hardwareFixedApplied: Boolean,
        val fallbackShaderShift: Float,
    )

    fun apply(
        builder: CaptureRequest.Builder,
        filmStock: FilmStock,
        wbMode: WhiteBalanceMode,
        customKelvin: Int,
        availableAwbModes: IntArray,
        fixedKelvinOverride: Int? = null,
        awbTargetOverride: AwbTarget? = null,
    ): WbApplyResult {
        return when (wbMode) {
            WhiteBalanceMode.AUTO -> {
                builder.set(
                    CaptureRequest.CONTROL_AWB_MODE,
                    CaptureRequest.CONTROL_AWB_MODE_AUTO,
                )
                WbApplyResult(hardwareFixedApplied = false, fallbackShaderShift = 0f)
            }

            WhiteBalanceMode.CUSTOM -> {
                val hasDaylight = availableAwbModes.contains(CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT)
                builder.set(
                    CaptureRequest.CONTROL_AWB_MODE,
                    if (hasDaylight) {
                        CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
                    } else {
                        CaptureRequest.CONTROL_AWB_MODE_AUTO
                    },
                )
                WbApplyResult(
                    hardwareFixedApplied = hasDaylight,
                    fallbackShaderShift = WhiteBalanceMath.kelvinToShaderShift(customKelvin),
                )
            }

            WhiteBalanceMode.FILM -> applyForFilm(
                builder = builder,
                filmStock = filmStock,
                availableAwbModes = availableAwbModes,
                fixedKelvinOverride = fixedKelvinOverride,
                awbTargetOverride = awbTargetOverride,
            )
        }
    }

    fun applyForFilm(
        builder: CaptureRequest.Builder,
        filmStock: FilmStock,
        availableAwbModes: IntArray,
        fixedKelvinOverride: Int? = null,
        awbTargetOverride: AwbTarget? = null,
    ): WbApplyResult {
        if (fixedKelvinOverride != null) {
            val hasDaylight = availableAwbModes.contains(CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT)
            builder.set(
                CaptureRequest.CONTROL_AWB_MODE,
                if (hasDaylight) CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT else CaptureRequest.CONTROL_AWB_MODE_AUTO,
            )
            return WbApplyResult(
                hardwareFixedApplied = hasDaylight,
                fallbackShaderShift = WhiteBalanceMath.kelvinToShaderShift(fixedKelvinOverride),
            )
        }
        val target = awbTargetOverride ?: filmStock.awbTarget
        return when (target) {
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
                    val shift = if (awbTargetOverride == null && filmStock == FilmStock.COLOR_200) 0.2f else 0f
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
