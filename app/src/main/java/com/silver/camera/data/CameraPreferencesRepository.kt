package com.silver.camera.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.silver.camera.model.AspectFrame
import com.silver.camera.model.BwLightFilter
import com.silver.camera.model.ExposureMode
import com.silver.camera.model.FilmStock
import com.silver.camera.model.FlashMode
import com.silver.camera.model.GridOverlayMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.cameraPrefsDataStore by preferencesDataStore(name = "silver_camera_prefs")

data class PersistedCameraSettings(
    val filmStock: FilmStock = FilmStock.COLOR_200,
    val bwFilter: BwLightFilter = BwLightFilter.NONE,
    val aspectFrame: AspectFrame = AspectFrame.RATIO_3_2,
    val exposureMode: ExposureMode = ExposureMode.AUTO,
    val shutterNs: Long = 8_000_000L,
    val flashMode: FlashMode = FlashMode.OFF,
    val gridMode: GridOverlayMode = GridOverlayMode.OFF,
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
    }

    val settingsFlow: Flow<PersistedCameraSettings> = context.cameraPrefsDataStore.data.map { prefs ->
        PersistedCameraSettings(
            filmStock = prefs[Keys.FILM_STOCK]?.let { runCatching { FilmStock.valueOf(it) }.getOrNull() }
                ?: FilmStock.COLOR_200,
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
}
