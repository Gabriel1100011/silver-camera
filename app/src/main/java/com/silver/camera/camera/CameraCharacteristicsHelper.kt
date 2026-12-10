package com.silver.camera.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.util.Size
import com.silver.camera.model.CameraCapabilities
import com.silver.camera.model.FocalLengthMath
import com.silver.camera.model.LensFacing
import com.silver.camera.model.ShutterSpeedTable
import kotlin.math.abs

data class SelectedCameraInfo(
    val cameraId: String,
    val isFrontFacing: Boolean,
    val sensorOrientation: Int,
    val activeArraySize: Rect,
    val availableAwbModes: IntArray,
    val previewSize: Size,
    val captureSize: Size,
    val meteringSize: Size,
    val rawSize: Size? = null,
    val cameraCharacteristics: CameraCharacteristics,
    val availableAfModes: IntArray = intArrayOf(),
    val maxAfRegions: Int = 0,
    val maxAeRegions: Int = 0,
    val bestFaceDetectMode: Int = CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF,
    val capabilities: CameraCapabilities,
)

/**
 * Queries CameraManager for logical multi-camera rear/front sensors, capabilities,
 * and matched native 4:3 stream sizes.
 */
object CameraCharacteristicsHelper {

    fun selectCamera(
        cameraManager: CameraManager,
        facing: LensFacing,
    ): SelectedCameraInfo? {
        val targetLensFacing = if (facing == LensFacing.FRONT) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }

        val matchingIds = cameraManager.cameraIdList.filter { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.LENS_FACING) == targetLensFacing
        }
        if (matchingIds.isEmpty()) return null

        val chosenId = matchingIds.firstOrNull { id ->
            val caps = cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
            caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
        } ?: matchingIds.first()

        val chars = cameraManager.getCameraCharacteristics(chosenId)
        val hasFront = cameraManager.cameraIdList.any { id ->
            cameraManager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        }

        val physicalFocalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val physicalSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val base35mm = FocalLengthMath.computeBase35mmEquivalent(
            physicalFocalLengthMm = physicalFocalLengths?.firstOrNull() ?: 0f,
            sensorWidthMm = physicalSize?.width ?: 0f,
            sensorHeightMm = physicalSize?.height ?: 0f,
        )

        val zoomRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        val minZoom = zoomRange?.lower ?: 1.0f
        val maxZoom = zoomRange?.upper ?: (
            chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4.0f
        )

        val aeRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val aeStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: (1f / 3f)

        val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val expMin = expRange?.lower ?: 250_000L
        val expMax = expRange?.upper ?: 1_000_000_000L

        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val isoMin = isoRange?.lower ?: 50
        val isoMax = isoRange?.upper ?: 3200

        val reqCaps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val supportsManual = reqCaps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

        val availableAfModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
        val minFocusDistance = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val supportsManualFocus = minFocusDistance > 0.01f &&
            availableAfModes.contains(CaptureRequest.CONTROL_AF_MODE_OFF)
        val maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
        val maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
        val faceModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
            ?: intArrayOf()
        val bestFaceDetectMode = when {
            faceModes.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL) ->
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL
            faceModes.contains(CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE) ->
                CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE
            else -> CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF
        }
        val supportsFaceDetect = bestFaceDetectMode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF

        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
        val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()
        val supportsRaw = reqCaps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW) &&
            rawSizes.isNotEmpty()
        val rawSize = if (supportsRaw) rawSizes.maxByOrNull { it.width * it.height } else null

        val previewSize = pick4By3Size(
            sizes = previewSizes,
            preferredWidth = 1440,
            maxWidth = 1920,
        ) ?: Size(1280, 960)

        val captureSize = pickLargest4By3Size(
            sizes = jpegSizes,
            maxWidth = 4096,
        ) ?: jpegSizes.maxByOrNull { it.width * it.height } ?: Size(4000, 3000)

        val meteringSize = pickSmallest4By3AtLeast(
            sizes = yuvSizes,
            minWidth = 160,
            minHeight = 120,
        ) ?: Size(320, 240)

        val capabilities = CameraCapabilities(
            base35mmFocalLength = base35mm,
            minZoomRatio = minZoom,
            maxZoomRatio = maxZoom,
            evMinIndex = aeRange?.lower ?: -6,
            evMaxIndex = aeRange?.upper ?: 6,
            evStep = aeStep,
            exposureTimeMinNs = expMin,
            exposureTimeMaxNs = expMax,
            isoMin = isoMin,
            isoMax = isoMax,
            supportsManualSensor = supportsManual,
            supportsRaw = supportsRaw,
            supportsManualFocus = supportsManualFocus,
            supportsFaceDetect = supportsFaceDetect,
            minFocusDistanceDiopters = minFocusDistance,
            hasFlash = hasFlash,
            hasFrontCamera = hasFront,
            supportedShutterStops = ShutterSpeedTable.supportedStops(expMin, expMax),
        )

        return SelectedCameraInfo(
            cameraId = chosenId,
            isFrontFacing = facing == LensFacing.FRONT,
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
            activeArraySize = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                ?: Rect(0, 0, 4000, 3000),
            availableAwbModes = chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                ?: intArrayOf(),
            previewSize = previewSize,
            captureSize = captureSize,
            meteringSize = meteringSize,
            rawSize = rawSize,
            cameraCharacteristics = chars,
            availableAfModes = availableAfModes,
            maxAfRegions = maxAfRegions,
            maxAeRegions = maxAeRegions,
            bestFaceDetectMode = bestFaceDetectMode,
            capabilities = capabilities,
        )
    }

    private fun is4By3(size: Size): Boolean {
        if (size.height <= 0) return false
        val ratio = size.width.toFloat() / size.height.toFloat()
        return abs(ratio - (4f / 3f)) < 0.03f
    }

    private fun pick4By3Size(
        sizes: List<Size>,
        preferredWidth: Int,
        maxWidth: Int,
    ): Size? {
        val candidates = sizes.filter { is4By3(it) && it.width <= maxWidth }
        if (candidates.isNotEmpty()) {
            return candidates.minByOrNull { abs(it.width - preferredWidth) }
        }
        return sizes.filter { it.width <= maxWidth }.maxByOrNull { it.width * it.height }
            ?: sizes.firstOrNull()
    }

    private fun pickLargest4By3Size(
        sizes: List<Size>,
        maxWidth: Int,
    ): Size? {
        val fourByThree = sizes.filter { is4By3(it) }
        val bounded = fourByThree.filter { it.width <= maxWidth }
        return bounded.maxByOrNull { it.width * it.height }
            ?: fourByThree.maxByOrNull { it.width * it.height }
    }

    private fun pickSmallest4By3AtLeast(
        sizes: List<Size>,
        minWidth: Int,
        minHeight: Int,
    ): Size? {
        val fourByThree = sizes.filter { is4By3(it) && it.width >= minWidth && it.height >= minHeight }
        if (fourByThree.isNotEmpty()) {
            return fourByThree.minByOrNull { it.width * it.height }
        }
        return sizes.filter { it.width >= minWidth && it.height >= minHeight }
            .minByOrNull { it.width * it.height }
            ?: sizes.minByOrNull { it.width * it.height }
    }
}
