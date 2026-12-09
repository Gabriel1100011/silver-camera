package com.silver.camera.sensor

import android.content.Context
import android.view.OrientationEventListener
import com.silver.camera.model.OrientationRotationMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks physical device hold orientation (0, 90, 180, 270) with 25° hysteresis
 * while keeping the Activity itself locked in portrait so the camera stream never flickers.
 */
class DeviceOrientationTracker(context: Context) {
    private val _snappedDegrees = MutableStateFlow(0)
    val snappedDegrees: StateFlow<Int> = _snappedDegrees.asStateFlow()

    private val listener = object : OrientationEventListener(context.applicationContext) {
        override fun onOrientationChanged(orientation: Int) {
            val next = OrientationRotationMath.resolveSnappedOrientation(
                rawSensorDegrees = orientation,
                currentSnapped = _snappedDegrees.value,
            )
            if (next != _snappedDegrees.value) {
                _snappedDegrees.value = next
            }
        }
    }

    fun start() {
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
    }

    fun stop() {
        listener.disable()
    }
}
