# Silver Camera — Implementation Plan

## Goal Description

Build **Silver Camera** (`/home/gabriel/Antigravity/silver-camera`, `com.silver.camera`), a modern Android (`minSdk = 33`, `targetSdk = 36`) photographic film camera app built with Kotlin, Jetpack Compose, Camera2, OpenGL ES 3.0, and Android 13+ AGSL `RuntimeShader`.

Core features aligned during design discovery:
- **Three Film Emulations (Real-Time GPU Preview + Matching Full-Res GPU Capture)**
  - **Color 200** *(Kodak Gold 200 inspired)*: Fixed Daylight WB (~5500K), warm golden highlights, nostalgic amber/olive tones, soft shadow toe, fine 200-speed organic grain.
  - **ColorNight 800T** *(CineStill 800T inspired)*: Fixed Tungsten WB (~3200K), cool cyan-teal shadow cast, crisp tungsten rolloff, **multi-pass Gaussian red-orange halation bloom** around bright highlights, 800-speed grain.
  - **Pan 400** *(Kodak Tri-X 400 inspired)*: Fixed Daylight WB reference (~5500K), punchy high-contrast panchromatic B&W curve, gritty monochrome grain, and **optical RGB light filters** (**Off, Yellow #8, Orange #21, Red #25**).
- **Fixed Hardware White Balance per Film Stock**: Camera2 AWB locked to calibrated hardware `DAYLIGHT` (~5500K) or `INCANDESCENT` (~3200K) presets with graceful fallback when a sensor/emulator lacks preset modes.
- **Exposure Controls**:
  - **Auto (`A`)**: Hardware AE with haptic EV compensation slider (`-2.0` to `+2.0` EV in `1/3` EV steps).
  - **Shutter Speed Priority (`S`)**: Classic mechanical shutter stops (`1/4000s`–`1s`, filtered to device range) paired with a closed-loop **live Auto-ISO metering engine** (sampling a raw pre-shader YUV stream so film filters never distort metering) that also honors EV compensation and flags over/under-exposure limits.
- **35mm-Equivalent Haptic Zoom Slider**: Auto-calibrated from the logical multi-camera's physical focal length and sensor diagonal (spanning ultrawide through telephoto/digital), with continuous ruler ticking (`PRIMITIVE_LOW_TICK`), stronger magnetic prime detents (`PRIMITIVE_TICK`) at classic focal lengths (`16, 24, 28, 35, 50, 85, 135mm`), and quick-tap prime stops.
- **Orientation-Aware Aspect Frames (`3:2`, `4:3`, `4:5`, `1:1`, `XPan 65:24`)**: Exact crop shown in the viewfinder and baked into saved JPEGs. All ratios follow physical hold orientation (holding vertically gives portrait `2:3`, `3:4`, `4:5`, `1:1`, `24:65`; holding horizontally gives landscape `3:2`, `4:3`, `5:4`, `1:1`, `65:24`).
- **Ultra-Minimal Floating Liquid Glass UI**: Native Android 13+ AGSL `RuntimeShader` smoked-glass pills, Fresnel rim highlights, and single-active expandable drawers. The Activity stays portrait-locked so the camera stream never flickers on rotation, while every individual icon, pill label, and readout rotates smoothly (`0°/90°/-90°/180°`).
- **Shooting Utilities**: Flash toggle (`Off / Auto / On`), front/rear camera toggle, tap-to-focus + long-press AE/AF lock with glass reticle, rule-of-thirds & crosshair grid toggle, hardware volume-button shutter with mechanical haptic click, last-shot circular gallery thumbnail, and rich JPEG EXIF tagging saved to `DCIM/SilverCamera`.

---

## Architecture Overview

```mermaid
flowchart TD
    UI["Compose Ultra-Minimal Liquid Glass UI\n(AGSL RuntimeShader + Rotating Icons)"]
    VM["CameraViewModel\n(StateFlow + DataStore Preferences)"]
    ORI["DeviceOrientationTracker\n(OrientationEventListener + Hysteresis)"]
    HAP["CameraHaptics\n(VibrationEffect.Composition)"]

    CAM["Camera2Controller\n(Logical Multi-Camera + Fixed WB + AE/S Modes)"]
    METER["AutoIsoMeter\n(160x120 YUV Raw Luma Feedback Loop)"]

    PREV["FilmPreviewRenderer\n(TextureView + EGL14 OpenGL ES 3.0)"]
    EXP["FilmPhotoExporter\n(Offscreen EGL14 Full-Res GPU Render + Crop + Rotate)"]
    SHAD["FilmShaderSources\n(Shared 4-Pass GLSL ES 3.00:\nBright Extract -> H/V Blur Halation -> Film Curve/Filter/Grain)"]
    MEDIA["MediaStoreRepository + ExifInterface\n(DCIM/SilverCamera)"]

    UI <--> VM
    ORI --> VM
    UI --> HAP
    VM --> CAM
    VM --> PREV

    CAM -- "4:3 SurfaceTexture" --> PREV
    CAM -- "160x120 YUV_420_888" --> METER
    METER -- "Computed ISO + LimitState" --> CAM
    CAM -- "Full-Res 4:3 JPEG + CaptureMetadata" --> EXP

    SHAD --> PREV
    SHAD --> EXP
    EXP --> MEDIA
    MEDIA -- "Last Photo URI" --> VM
```

### Key Architectural Decisions
1. **`TextureView` + `EGL14` OpenGL ES 3.0 (not `SurfaceView`)**: Ensures seamless compositing beneath Compose floating liquid-glass pills without hardware hole-punch z-ordering artifacts.
2. **Native 4:3 Camera Stream for Preview & Capture**: Phone sensors are natively 4:3. Running both preview and capture in 4:3 guarantees identical optical field-of-view across `4:3`, `3:2`, `4:5`, `1:1`, and `XPan`, with a single shared `AspectCropMath` routine driving both live viewfinder masking and exported pixel cropping.
3. **Pre-Shader YUV Metering for Shutter Priority**: Metering from a lightweight `160x120` raw YUV stream (mandatory Camera2 stream combo `PRIV + YUV + JPEG`) ensures Auto-ISO responds to actual scene light rather than being fooled by Pan 400 Red filters or CineStill 800T color shifts.
4. **Factory-Calibrated Hardware WB Presets First**: Uses `CONTROL_AWB_MODE_DAYLIGHT` (~5500K) and `CONTROL_AWB_MODE_INCANDESCENT` (~3200K) so each phone's factory spectral calibration produces accurate film WB response without sensor-specific green/magenta tint shifts, with automatic fallback for devices/emulators that omit preset AWB modes.

---

## Build Toolchain & Environment Notes
- Project directory: `/home/gabriel/Antigravity/silver-camera` (`com.silver.camera`), reusing the verified local SDK setup (`compileSdk = 36.1`, `buildToolsVersion = "36.0.0"`, `minSdk = 33`, `targetSdk = 36`, Gradle `8.13`, AGP `8.13.0`, Kotlin `2.1.21`, Compose BOM `2025.05.00`, `exifinterface:1.3.2`).
- Because the host default `java` is OpenJDK 27 (unsupported by Gradle 8.13), all Gradle commands run with `JAVA_HOME=/usr/lib/jvm/java-21-openjdk`.
- Full-resolution GPU export caps the long edge at `4096px` (12MP–16MP class) if a sensor emits >16MP JPEGs, keeping offscreen OpenGL ES textures well within every mobile GPU's `GL_MAX_TEXTURE_SIZE` and ensuring fast sub-second capture-to-save latency.

---

## Proposed Changes

### 1. Gradle Build & Android App Scaffolding

Creates the Gradle Kotlin DSL project configured for Android 13–16+ (`minSdk = 33`, `targetSdk = 36`), Compose, Material Icons Extended, DataStore Preferences, Coroutines, ExifInterface, and JUnit 4.

- `settings.gradle.kts`
- `build.gradle.kts`
- `gradle.properties`
- `local.properties`
- `gradle/libs.versions.toml`
- `gradle/wrapper/gradle-wrapper.properties` & `gradlew` (Gradle 8.13)
- `app/build.gradle.kts`
- `app/proguard-rules.pro`
- `app/src/main/AndroidManifest.xml`: Declares `android.permission.CAMERA`, `android.hardware.camera.any` (`required="false"`), and `android.permission.VIBRATE`. Configures `MainActivity` with `android:screenOrientation="portrait"` and `android:configChanges="orientation|screenSize|screenLayout|keyboardHidden"` so rotating the phone never tears down the Camera2 session.
- `app/src/main/res/values/strings.xml`, `themes.xml`, launcher icons (`ic_launcher*`)

---

### 2. Core Domain Models & Pure Photography Math (`com.silver.camera.model`)

Pure Kotlin classes with zero Android framework dependencies so every photographic calculation is verified via fast JVM unit tests.

- `app/src/main/java/com/silver/camera/model/FilmStock.kt`:
  - `AwbTarget` (`DAYLIGHT_5500K`, `TUNGSTEN_3200K`) and enum `FilmStock`:
    - `COLOR_200`: display `"Color 200"`, shortLabel `"200"`, wbLabel `"5500K"`, `awbTarget = DAYLIGHT_5500K`, `halationStrength = 0.0f`, `grainStrength = 0.042f`, `accentColorArgb = 0xFFE8B84B`, `supportsBwFilters = false`
    - `COLOR_NIGHT_800T`: display `"ColorNight 800T"`, shortLabel `"800T"`, wbLabel `"3200K"`, `awbTarget = TUNGSTEN_3200K`, `halationStrength = 0.72f`, `grainStrength = 0.082f`, `accentColorArgb = 0xFFFF5242`, `supportsBwFilters = false`
    - `PAN_400`: display `"Pan 400"`, shortLabel `"400"`, wbLabel `"B&W"`, `awbTarget = DAYLIGHT_5500K`, `halationStrength = 0.0f`, `grainStrength = 0.095f`, `accentColorArgb = 0xFFECECEC`, `supportsBwFilters = true`
- `app/src/main/java/com/silver/camera/model/BwLightFilter.kt`:
  - Enum `BwLightFilter` with calibrated linear-RGB panchromatic channel weights (summing to `1.0f` for balanced exposure):
    - `NONE`: `"Off"`, chip `"○"`, `(0.30f, 0.58f, 0.12f)`
    - `YELLOW`: `"Yellow"`, chip `"Y"`, `(0.42f, 0.54f, 0.04f)`
    - `ORANGE`: `"Orange"`, chip `"O"`, `(0.62f, 0.36f, 0.02f)`
    - `RED`: `"Red"`, chip `"R"`, `(0.84f, 0.15f, 0.01f)`
- `app/src/main/java/com/silver/camera/model/AspectFrame.kt`:
  - Enum `AspectFrame` (`RATIO_3_2`, `RATIO_4_3`, `RATIO_4_5`, `RATIO_1_1`, `XPAN`) with `longSide` / `shortSide` (`3/2`, `4/3`, `5/4`, `1/1`, `65/24`) and `portraitAspectRatio = shortSide / longSide`.
  - `AspectCropMath`:
    - `NormalizedRect(left, top, right, bottom)` computed inside any source `(width, height)` frame for any `AspectFrame`.
    - `computeExportTransform(sourceWidth, sourceHeight, frame, deviceRotationDegrees)` returning exact normalized UV crop + output pixel dimensions (swapping width/height when `deviceRotationDegrees` is `90` or `270` so horizontal holds produce wide `3:2`, `4:3`, `5:4`, `65:24` JPEGs and vertical holds produce tall `2:3`, `3:4`, `4:5`, `24:65` JPEGs).
- `app/src/main/java/com/silver/camera/model/ExposureModels.kt`:
  - `ExposureMode` (`AUTO`, `SHUTTER_PRIORITY`), `ExposureLimitState` (`OPTIMAL`, `UNDEREXPOSED`, `OVEREXPOSED`).
  - `ShutterSpeedStop(label, exposureTimeNs)` standard table from `1/4000` (`250_000L`) down to `1"` (`1_000_000_000L`), with `supportedStops(minNs, maxNs)` and `nearestStop(ns)`.
  - EV compensation formatting (`+0.0`, `-0.7`, `+1.3`).
- `app/src/main/java/com/silver/camera/model/FocalLengthMath.kt`:
  - Computes `base35mmEquivalent(physicalFocalLengthMm, sensorWidthMm, sensorHeightMm)` using full-frame diagonal `43.2666f`, safely falling back to `24.0f` when sensor metadata is missing/zero.
  - Converts `focalLength35mm <-> zoomRatio` clamped to device `[minZoom, maxZoom]` and ergonomic photographic cap (`min(maxHardwareMm, 200f)`).
  - Filters classic prime detents `[14, 16, 24, 28, 35, 50, 85, 135, 200]` to the active camera's range, provides magnetic detent snapping (`applyPrimeDetent`), and detects integer-mm / prime crossings for haptic impulses.
- `app/src/main/java/com/silver/camera/model/CameraUiState.kt`:
  - Defines `FlashMode`, `GridOverlayMode`, `ActiveDrawer`, `LensFacing`, `FocusIndicatorState`, `CameraCapabilities`, and immutable `CameraUiState`.

---

### 3. OpenGL ES 3.0 Film Emulation Engine (`com.silver.camera.gl`)

Single-source-of-truth 4-pass GLSL ES 3.00 pipeline shared identically between the real-time `TextureView` viewfinder and the offscreen full-resolution photo exporter.

- `app/src/main/java/com/silver/camera/gl/FilmShaderSources.kt`:
  - **Pass 1 (`HALATION_EXTRACT_FRAG`)**: Extracts bright highlights (`smoothstep(0.74, 1.0, maxChannel)`) weighted toward warm/high-energy emitters into a quarter-resolution FBO. Only runs when `filmStock == COLOR_NIGHT_800T`.
  - **Pass 2 & 3 (`GAUSSIAN_BLUR_FRAG`)**: Separable 13-tap horizontal + vertical Gaussian blur with radius scaled as a fraction of frame short-edge so halation spread looks identical at preview (1080p) and capture (12MP+) resolutions.
  - **Pass 4 (`FILM_COMPOSITE_FRAG`)**:
    - Supports both `samplerExternalOES` (live camera preview with `uTexMatrix`) and `sampler2D` (full-res capture).
    - Applies fallback WB temperature shift matrix *only* if `uFallbackWbShift != 0.0` (e.g., emulator lacking Camera2 daylight/tungsten presets).
    - Adds CineStill 800T halation (`vec3(1.0, 0.24, 0.045) * blurSample * uHalationStrength`) with soft highlight rolloff (`x / (1 + k*x)`).
    - Runs per-stock color science:
      - **Color 200**: Warm 3x3 color matrix, golden-amber highlight split-tone, soft lifted black toe, filmic S-curve, midtone warmth vibrance.
      - **ColorNight 800T**: Cool cyan-teal shadow tint, subtle emerald-cyan low-light balance, vibrant neon/tungsten highlight shoulder.
      - **Pan 400**: Linear RGB -> `dot(linearRgb, uBwFilterWeights)` -> punchy Tri-X S-curve with deep blacks and crisp midtone separation.
    - Procedural resolution-normalized film grain (midtone-weighted silver halide distribution, monochrome for Pan 400, subtle dye-cloud chroma variation for color stocks).
    - Gentle optical corner vignette (7%) computed inside the **cropped aspect frame** (so XPan and 1:1 frames have natural symmetric corner vignetting).
    - In preview mode: masks pixels outside the active `uCropRect` (`vec4(left, top, right, bottom)`) to pure darkroom obsidian `#000000`.
- `app/src/main/java/com/silver/camera/gl/GlProgramHelper.kt`: Compiles/links GLSL ES 3.00 shaders, manages full-screen quad VBO/VAO, FBO creation/resizing, and error logging.
- `app/src/main/java/com/silver/camera/gl/FilmPreviewRenderer.kt`: Dedicated `HandlerThread` managing `EGL14` display/context/window surface bound to a `TextureView`'s `SurfaceTexture`.
- `app/src/main/java/com/silver/camera/gl/FilmPhotoExporter.kt`: Offscreen `EGL14` pbuffer renderer running on `Dispatchers.Default` applying the exact same 4-pass shader pipeline, cropping, rotating upright, and encoding 95%-quality JPEG.

---

### 4. Camera2 Engine, Fixed White Balance & Auto-ISO Metering (`com.silver.camera.camera`)

- `app/src/main/java/com/silver/camera/camera/CameraCharacteristicsHelper.kt`: Selects optimal logical rear multi-camera and front camera IDs, reads focal/sensor/AE/ISO/AWB/flash ranges, and picks matched 4:3 preview + 4:3 full-res JPEG + `160x120` YUV metering sizes.
- `app/src/main/java/com/silver/camera/camera/FixedWhiteBalanceController.kt`: Maps `FilmStock.awbTarget` to `CONTROL_AWB_MODE_DAYLIGHT` (~5500K) or `CONTROL_AWB_MODE_INCANDESCENT` (~3200K) if supported, with shader fallback flag otherwise.
- `app/src/main/java/com/silver/camera/camera/AutoIsoMeter.kt`: Pure closed-loop luminance-to-ISO controller + YUV Y-plane sampler. Seeds ISO from the last Auto frame on `A -> S` transition, updates ISO every ~120ms toward `0.18 * 2^evComp` with ±6% deadband, clamps to sensor ISO bounds, and emits `ExposureLimitState`.
- `app/src/main/java/com/silver/camera/camera/Camera2Controller.kt`: Full Camera2 lifecycle on dedicated `HandlerThread`, zoom ratio, fixed WB, Auto AE + EV or Shutter Priority (`CONTROL_AE_MODE_OFF` + `SENSOR_EXPOSURE_TIME` + Auto-ISO), flash handling, and AF/AE metering region mapping through crop/zoom/orientation.

---

### 5. Orientation, Haptics, Storage & EXIF (`com.silver.camera.sensor`, `haptics`, `data`)

- `app/src/main/java/com/silver/camera/sensor/DeviceOrientationTracker.kt`: `OrientationEventListener` with 25° hysteresis deadzone and pure `OrientationRotationMath` shortest-path cumulative degrees (`0°`, `90°`, `-90°`, `180°`).
- `app/src/main/java/com/silver/camera/haptics/CameraHaptics.kt`: `VibratorManager` + `VibrationEffect.Composition` tactile library (`zoomMinorTick`, `zoomPrimeDetent`, `dialTick`, `modeSwitch`, `shutterPress`, `focusLock`).
- `app/src/main/java/com/silver/camera/data/CameraPreferencesRepository.kt`: Jetpack DataStore Preferences saving & restoring `FilmStock`, `BwLightFilter`, `AspectFrame`, `ExposureMode`, `ShutterSpeedStop`, `FlashMode`, and `GridOverlayMode`.
- `app/src/main/java/com/silver/camera/data/MediaStoreRepository.kt`: Atomic `DCIM/SilverCamera` saves via `MediaStore`, full EXIF tagging via `ExifInterface`, and latest-shot thumbnail loader.

---

### 6. Ultra-Minimal Floating Liquid Glass UI (`com.silver.camera.ui`)

- `app/src/main/java/com/silver/camera/ui/theme/Theme.kt`, `Color.kt`, `Type.kt`
- `app/src/main/java/com/silver/camera/ui/glass/LiquidGlass.kt`: Native Android 13+ AGSL `RuntimeShader` (`LIQUID_GLASS_AGSL`) rendering anti-aliased SDF smoked-glass pills, top specular crescent reflection, curved Fresnel rim highlight, and film-coded accents (`LiquidGlassPill`, `LiquidGlassIconButton`, `LiquidGlassPanel`, `LiquidGlassShutterButton`).
- `app/src/main/java/com/silver/camera/ui/components/RotatingUi.kt`: `RotatingIcon` & `RotatingContent` with spring-damped `graphicsLayer { rotationZ }`.
- `app/src/main/java/com/silver/camera/ui/components/ViewfinderOverlay.kt`: Hairline crop frame border, optional 3x3 / crosshair grid inside the cropped frame, tap-to-focus / long-press AF+AE lock glass reticle, pinch-to-zoom, and shutter curtain blink.
- `app/src/main/java/com/silver/camera/ui/components/TopControlBar.kt`: Flash, Grid, Frame ratio pill, Front/Rear camera flip.
- `app/src/main/java/com/silver/camera/ui/components/FloatingControlDrawers.kt`: Single-active expandable drawer for Film (+ conditional B&W filter bar on Pan 400), Exposure (`AUTO | SHUTTER`, EV slider, Shutter ruler), Zoom (35mm-equiv haptic ruler + prime chips), and Frame (`3:2`, `4:3`, `4:5`, `1:1`, `XPAN`).
- `app/src/main/java/com/silver/camera/ui/components/BottomControlDock.kt`: Film / Zoom / Exposure trigger chips, circular Last-Shot Gallery Thumbnail, Liquid Glass Shutter Button, and contextual B&W Filter quick-cycle disc / AF+AE lock chip.
- `app/src/main/java/com/silver/camera/CameraViewModel.kt` & `MainActivity.kt`: State orchestration, volume-button shutter trigger, and minimal glass camera permission screen.

---

## Verification Plan

### Automated JVM Unit Tests & Build Checks
All Gradle verification commands run from `/home/gabriel/Antigravity/silver-camera` with `JAVA_HOME=/usr/lib/jvm/java-21-openjdk`:
1. **Unit Tests**: `./gradlew testDebugUnitTest` (`FocalLengthMathTest`, `AspectCropMathTest`, `AutoIsoMeterTest`, `OrientationRotationMathTest`, `FilmStockConfigTest`).
2. **Debug APK Build**: `./gradlew assembleDebug` -> `app/build/outputs/apk/debug/app-debug.apk`.
3. **Android Lint**: `./gradlew lintDebug`.

### Manual Device Verification (Android 13+)
1. Film emulation & fixed WB across `Color 200`, `ColorNight 800T` (including red halation around point lights), and `Pan 400` (`Off / Yellow / Orange / Red` filters).
2. `AUTO` EV compensation and `SHUTTER` priority live Auto-ISO + limit warnings.
3. 35mm-equiv zoom slider & haptics across lenses and classic prime detents.
4. Orientation-aware `3:2`, `4:3`, `4:5`, `1:1`, and `XPAN` viewfinder + saved JPEG crops with individual icon rotation.
5. Flash, Front camera, Grid overlay, Tap-to-focus + AE/AF lock, Volume-button shutter, Gallery thumbnail, and EXIF metadata.
