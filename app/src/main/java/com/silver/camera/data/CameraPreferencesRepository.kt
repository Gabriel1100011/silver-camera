package com.silver.camera.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.CaptureFormat
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmPresetOption
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FlashMode
import com.silver.camera.model.FocusMode
import com.silver.camera.model.GrainMath
import com.silver.camera.model.GridOverlayMode
import com.silver.camera.model.HdrMode
import com.silver.camera.model.WhiteBalanceMath
import com.silver.camera.model.WhiteBalanceMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.cameraPrefsDataStore by preferencesDataStore(name = "silver_camera_prefs")

data class PersistedCameraSettings(
    val filmStock: FilmStock = FilmStock.COLOR_200,
    val activeFilterId: String = FilmPresetOption.builtInId(FilmStock.COLOR_200),
    val hiddenBuiltInStocks: Set<FilmStock> = emptySet(),
    val halationEnabled: Boolean = false,
    val hasStoredHalation: Boolean = false,
    val hdrMode: HdrMode = HdrMode.OFF,
    val captureFormat: CaptureFormat = CaptureFormat.JPEG,
    val focusMode: FocusMode = FocusMode.AF_C,
    val manualFocusPosition: Float = 0.72f,
    val bwFilter: BwLightFilter = BwLightFilter.NONE,
    val aspectFrame: AspectFrame = AspectFrame.RATIO_3_2,
    val exposureMode: ExposureMode = ExposureMode.AUTO,
    val shutterNs: Long = 8_000_000L,
    val flashMode: FlashMode = FlashMode.OFF,
    val gridMode: GridOverlayMode = GridOverlayMode.OFF,
    val whiteBalanceMode: WhiteBalanceMode = WhiteBalanceMode.FILM,
    val customWbKelvin: Int = WhiteBalanceMath.DAYLIGHT_ANCHOR_KELVIN,
    val isCustomGrain: Boolean = false,
    val grainAmount: Float = GrainMath.defaultAmountFor(FilmStock.COLOR_200),
    val grainSize: Float = GrainMath.defaultSizeFor(FilmStock.COLOR_200),
)

class CameraPreferencesRepository(private val context: Context) {

    private object Keys {
        val FILM_STOCK = stringPreferencesKey("film_stock")
        val BW_FILTER = stringPreferencesKey("bw_filter")
        val ASPECT_FRAME = stringPreferencesKey("aspect_frame")
        val EXPOSURE_MODE = stringPreferencesKey("exposure_mode")
        val SHUTTER_NS = longPreferencesKey("shutter_ns")
        val FLASH_MODE = stringPreferencesKey("flash_mode")
        val GRID_MODE = stringPreferencesKey("grid_mode")
        val WB_MODE = stringPreferencesKey("wb_mode")
        val WB_KELVIN = intPreferencesKey("wb_kelvin")
        val GRAIN_CUSTOM = booleanPreferencesKey("grain_custom")
        val GRAIN_AMOUNT = floatPreferencesKey("grain_amount")
        val GRAIN_SIZE = floatPreferencesKey("grain_size")
        val ACTIVE_FILTER_ID = stringPreferencesKey("active_filter_id")
        val HIDDEN_BUILTINS = stringSetPreferencesKey("hidden_builtin_stocks")
        val HALATION_ENABLED = booleanPreferencesKey("halation_enabled")
        val HDR_MODE = stringPreferencesKey("hdr_mode")
        val CAPTURE_FORMAT = stringPreferencesKey("capture_format")
        val FOCUS_MODE = stringPreferencesKey("focus_mode")
        val MANUAL_FOCUS_POS = floatPreferencesKey("manual_focus_pos")
    }

    val settingsFlow: Flow<PersistedCameraSettings> = context.cameraPrefsDataStore.data.map { prefs ->
        val stock = prefs[Keys.FILM_STOCK]?.let { runCatching { FilmStock.valueOf(it) }.getOrNull() }
            ?: FilmStock.COLOR_200
        val activeFilterId = prefs[Keys.ACTIVE_FILTER_ID] ?: FilmPresetOption.builtInId(stock)
        val hiddenBuiltIns = prefs[Keys.HIDDEN_BUILTINS]
            ?.mapNotNull { runCatching { FilmStock.valueOf(it) }.getOrNull() }
            ?.toSet()
            ?: emptySet()
        val hasStoredHalation = prefs.contains(Keys.HALATION_ENABLED)
        val halationEnabled = prefs[Keys.HALATION_ENABLED] ?: (stock.halationStrength > 0.01f)
        val hdrMode = prefs[Keys.HDR_MODE]?.let { runCatching { HdrMode.valueOf(it) }.getOrNull() }
            ?: HdrMode.OFF
        val captureFormat = prefs[Keys.CAPTURE_FORMAT]
            ?.let { runCatching { CaptureFormat.valueOf(it) }.getOrNull() }
            ?: CaptureFormat.JPEG
        val focusMode = prefs[Keys.FOCUS_MODE]
            ?.let { runCatching { FocusMode.valueOf(it) }.getOrNull() }
            ?: FocusMode.AF_C
        val manualFocusPos = (prefs[Keys.MANUAL_FOCUS_POS] ?: 0.72f).coerceIn(0f, 1f)
        val customGrain = prefs[Keys.GRAIN_CUSTOM] ?: false
        PersistedCameraSettings(
            filmStock = stock,
            activeFilterId = activeFilterId,
            hiddenBuiltInStocks = hiddenBuiltIns,
            halationEnabled = halationEnabled,
            hasStoredHalation = hasStoredHalation,
            hdrMode = hdrMode,
            captureFormat = captureFormat,
            focusMode = focusMode,
            manualFocusPosition = manualFocusPos,
            bwFilter = prefs[Keys.BW_FILTER]?.let { runCatching { BwLightFilter.valueOf(it) }.getOrNull() }
                ?: BwLightFilter.NONE,
            aspectFrame = prefs[Keys.ASPECT_FRAME]?.let { runCatching { AspectFrame.valueOf(it) }.getOrNull() }
                ?: AspectFrame.RATIO_3_2,
            exposureMode = prefs[Keys.EXPOSURE_MODE]?.let { runCatching { ExposureMode.valueOf(it) }.getOrNull() }
                ?: ExposureMode.AUTO,
            shutterNs = prefs[Keys.SHUTTER_NS] ?: 8_000_000L,
            flashMode = prefs[Keys.FLASH_MODE]?.let { runCatching { FlashMode.valueOf(it) }.getOrNull() }
                ?: FlashMode.OFF,
            gridMode = prefs[Keys.GRID_MODE]?.let { runCatching { GridOverlayMode.valueOf(it) }.getOrNull() }
                ?: GridOverlayMode.OFF,
            whiteBalanceMode = prefs[Keys.WB_MODE]?.let { runCatching { WhiteBalanceMode.valueOf(it) }.getOrNull() }
                ?: WhiteBalanceMode.FILM,
            customWbKelvin = (prefs[Keys.WB_KELVIN] ?: WhiteBalanceMath.DAYLIGHT_ANCHOR_KELVIN)
                .coerceIn(WhiteBalanceMath.MIN_KELVIN, WhiteBalanceMath.MAX_KELVIN),
            isCustomGrain = customGrain,
            grainAmount = if (customGrain) {
                (prefs[Keys.GRAIN_AMOUNT] ?: GrainMath.defaultAmountFor(stock)).coerceIn(0f, 1f)
            } else {
                GrainMath.defaultAmountFor(stock)
            },
            grainSize = if (customGrain) {
                (prefs[Keys.GRAIN_SIZE] ?: GrainMath.defaultSizeFor(stock)).coerceIn(0f, 1f)
            } else {
                GrainMath.defaultSizeFor(stock)
            },
        )
    }

    suspend fun updateFilmStock(stock: FilmStock) {
        context.cameraPrefsDataStore.edit { it[Keys.FILM_STOCK] = stock.name }
    }

    suspend fun updateBwFilter(filter: BwLightFilter) {
        context.cameraPrefsDataStore.edit { it[Keys.BW_FILTER] = filter.name }
    }

    suspend fun updateAspectFrame(frame: AspectFrame) {
        context.cameraPrefsDataStore.edit { it[Keys.ASPECT_FRAME] = frame.name }
    }

    suspend fun updateExposureMode(mode: ExposureMode) {
        context.cameraPrefsDataStore.edit { it[Keys.EXPOSURE_MODE] = mode.name }
    }

    suspend fun updateShutterNs(ns: Long) {
        context.cameraPrefsDataStore.edit { it[Keys.SHUTTER_NS] = ns }
    }

    suspend fun updateFlashMode(mode: FlashMode) {
        context.cameraPrefsDataStore.edit { it[Keys.FLASH_MODE] = mode.name }
    }

    suspend fun updateGridMode(mode: GridOverlayMode) {
        context.cameraPrefsDataStore.edit { it[Keys.GRID_MODE] = mode.name }
    }

    suspend fun updateWhiteBalanceMode(mode: WhiteBalanceMode) {
        context.cameraPrefsDataStore.edit { it[Keys.WB_MODE] = mode.name }
    }

    suspend fun updateCustomWbKelvin(kelvin: Int) {
        context.cameraPrefsDataStore.edit { it[Keys.WB_KELVIN] = kelvin }
    }

    suspend fun updateGrain(isCustom: Boolean, amount: Float, size: Float) {
        context.cameraPrefsDataStore.edit {
            it[Keys.GRAIN_CUSTOM] = isCustom
            it[Keys.GRAIN_AMOUNT] = amount.coerceIn(0f, 1f)
            it[Keys.GRAIN_SIZE] = size.coerceIn(0f, 1f)
        }
    }

    suspend fun updateActiveFilterId(filterId: String) {
        context.cameraPrefsDataStore.edit { it[Keys.ACTIVE_FILTER_ID] = filterId }
    }

    suspend fun updateHiddenBuiltInStocks(hidden: Set<FilmStock>) {
        context.cameraPrefsDataStore.edit {
            it[Keys.HIDDEN_BUILTINS] = hidden.map { stock -> stock.name }.toSet()
        }
    }

    suspend fun updateHalation(enabled: Boolean) {
        context.cameraPrefsDataStore.edit { it[Keys.HALATION_ENABLED] = enabled }
    }

    suspend fun updateHdrMode(mode: HdrMode) {
        context.cameraPrefsDataStore.edit { it[Keys.HDR_MODE] = mode.name }
    }

    suspend fun updateCaptureFormat(format: CaptureFormat) {
        context.cameraPrefsDataStore.edit { it[Keys.CAPTURE_FORMAT] = format.name }
    }

    suspend fun updateFocusMode(mode: FocusMode) {
        context.cameraPrefsDataStore.edit { it[Keys.FOCUS_MODE] = mode.name }
    }

    suspend fun updateManualFocusPosition(pos: Float) {
        context.cameraPrefsDataStore.edit { it[Keys.MANUAL_FOCUS_POS] = pos.coerceIn(0f, 1f) }
    }
}
