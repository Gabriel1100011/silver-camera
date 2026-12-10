package com.silver.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.silver.camera.ui.CameraPermissionScreen
import com.silver.camera.ui.CameraScreen
import com.silver.camera.ui.theme.SilverCameraTheme

class MainActivity : ComponentActivity() {

    private val viewModel: CameraViewModel by viewModels()
    private var hasCameraPermission by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (granted) {
            viewModel.onStartSession(hasCameraPermission = true)
        }
    }

    private val dngPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importDngFromUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }

        setContent {
            SilverCameraTheme {
                val uiState by viewModel.uiState.collectAsState()
                val lastThumbnail by viewModel.lastThumbnail.collectAsState()

                LaunchedEffect(uiState.statusNotice) {
                    if (uiState.statusNotice != null) {
                        kotlinx.coroutines.delay(2400)
                        viewModel.clearStatusNotice()
                    }
                }

                if (hasCameraPermission) {
                    CameraScreen(
                        uiState = uiState,
                        lastPhotoThumbnail = lastThumbnail,
                        previewRenderer = viewModel.previewRenderer,
                        onCycleFlash = viewModel::cycleFlashMode,
                        onCycleGrid = viewModel::cycleGridMode,
                        onToggleDrawer = viewModel::toggleDrawer,
                        onDismissDrawer = viewModel::dismissDrawer,
                        onSwitchCamera = viewModel::switchCameraLens,
                        onSelectFilmPreset = viewModel::selectFilmPreset,
                        onLongPressFilmPreset = viewModel::openFilterActions,
                        onImportDngClick = { dngPickerLauncher.launch(arrayOf("*/*")) },
                        onRestoreBuiltIns = viewModel::restoreHiddenBuiltInStocks,
                        onToggleHalation = viewModel::toggleHalation,
                        onToggleHdr = viewModel::toggleHdrMode,
                        onCycleCaptureFormat = viewModel::cycleCaptureFormat,
                        onDismissFilterDialog = viewModel::dismissFilterDialog,
                        onSaveNewCustomFilter = viewModel::saveNewCustomFilter,
                        onUpdateCustomFilter = viewModel::updateCustomFilter,
                        onDeleteCustomFilter = viewModel::deleteCustomFilter,
                        onHideBuiltInStock = viewModel::hideBuiltInStock,
                        onSelectBwFilter = viewModel::selectBwFilter,
                        onCycleBwFilter = viewModel::cycleBwFilter,
                        onSelectAspectFrame = viewModel::selectAspectFrame,
                        onSelectExposureMode = viewModel::selectExposureMode,
                        onEvChanged = viewModel::updateEvCompensation,
                        onShutterStopSelected = viewModel::selectShutterStop,
                        onSelectWhiteBalanceMode = viewModel::selectWhiteBalanceMode,
                        onCustomWbKelvinDragged = viewModel::updateCustomWbKelvin,
                        onWbKelvinPresetSelected = viewModel::selectWbKelvinPreset,
                        onGrainAmountChanged = viewModel::updateGrainAmount,
                        onGrainSizeChanged = viewModel::updateGrainSize,
                        onResetGrain = viewModel::resetGrainToFilmDefault,
                        onSelectFocusMode = viewModel::selectFocusMode,
                        onManualFocusChanged = viewModel::updateManualFocusPosition,
                        onManualFocusPresetSelected = viewModel::selectManualFocusPresetDiopters,
                        onAdjustEvDelta = viewModel::adjustEvByDelta,
                        onFocalLengthDragged = viewModel::updateFocalLengthFromRuler,
                        onPrimeSelected = viewModel::selectPrimeStop,
                        onQuickSwipeZoom = viewModel::applyQuickSwipeZoom,
                        onPinchZoom = viewModel::applyPinchZoom,
                        onTapFocus = viewModel::tapToFocus,
                        onUnlockAeAf = viewModel::unlockAeAf,
                        onShutterClick = viewModel::capturePhoto,
                        onGalleryClick = { openLastPhotoInGallery(uiState.lastPhotoUri) },
                    )
                } else {
                    CameraPermissionScreen(
                        onRequestPermission = {
                            permissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onStartSession(hasCameraPermission)
    }

    override fun onStop() {
        super.onStop()
        viewModel.onStopSession()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            hasCameraPermission
        ) {
            if (event?.repeatCount == 0) {
                viewModel.capturePhoto()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun openLastPhotoInGallery(uri: android.net.Uri?) {
        if (uri == null) return
        val mime = contentResolver.getType(uri) ?: "image/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }
    }
}
