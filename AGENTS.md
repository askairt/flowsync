# AGENTS.md — AI Developer Continuation Guide for FlowSync

This document gives AI coding agents everything needed to safely understand, modify, build, and test **FlowSync** (`app/`).

---

## 1. Project Identity & Environment Constraints

- **App Name**: `FlowSync` (`app/src/main/res/values/strings.xml`, `settings.gradle.kts`, `metadata.json` — keep all three synced; never remove `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` from `metadata.json`).
- **Package / Namespace**:
  - Kotlin package & AGP `namespace`: `com.example` (do **not** rename directory structure).
  - `applicationId`: `com.aistudio.flowsync.xvmkqr` (do **not** alter).
- **SDK & Tooling** (`app/build.gradle.kts`, `gradle/libs.versions.toml`):
  - `compileSdk = 36` (`minorApiLevel = 1`), `minSdk = 24`, `targetSdk = 36`, Java/Kotlin toolchain 17.
  - Jetpack Compose + Material 3 + Media3 (`1.5.1`: `exoplayer`, `exoplayer-hls`, `exoplayer-dash`, `exoplayer-rtsp`, `datasource-okhttp`) + NewPipeExtractor (`v0.27.1`) + DataStore Preferences + OkHttp + Coil.
- **Strict Rules**:
  - **Never** modify `debug.keystore`, `debug.keystore.base64`, `signingConfigs`, or `local.properties` (do not create `local.properties`; `ANDROID_SDK_ROOT` is env-provided).
  - **Never** change AGP or Kotlin plugin versions unless fixing an explicit version mismatch.
  - There is **no ADB or live emulator access** inside agent tool execution — do not write instrumented `androidTest` / Espresso tests or call `adb`.

---

## 2. Build & Verification Commands

- **Routine Compile Check (Preferred)**: use `compile_applet` tool or:
  ```bash
  ./gradlew assembleDebug
  ```
- **Unit Tests (JVM, fast & offline-safe)**:
  ```bash
  ./gradlew :app:testDebugUnitTest --tests "com.example.FlowSyncCoreUnitTest"
  ```
  > **Important**: Running unfiltered `./gradlew :app:testDebugUnitTest` executes `ExampleRobolectricTest`, which may fail in offline/sandboxed containers if the Robolectric SDK 36 android-all JAR is not cached locally. Always run `com.example.FlowSyncCoreUnitTest` for fast pure-JVM regression checks (or test Robolectric against a cached SDK level if needed).

---

## 3. Architectural Invariants (Do Not Break)

### A. Single Persistent Composition Slot for `GLSurfaceView` & `MediaCodec`
- `FlowSyncApp.kt` keeps `ActiveTabContent` inside `key("flowsync_primary_content_slot")` in a single `Scaffold` regardless of `uiState.isFullscreen` or screen width.
- `PlayerScreen.kt` keeps `VideoStage` (and `SvpPlayerSurface`) as **Child 0 of a single root `Box`** inside `BoxWithConstraints` across **Fullscreen**, **Portrait**, and **Non-Fullscreen Landscape Split (62% / 38%)**.
- **Never** branch `SvpPlayerSurface` between separate `if/else` (`Row` vs `Column`) containers. Moving `SvpPlayerSurface` in the Compose tree destroys and recreates `GLSurfaceView` / `SurfaceTexture`, tearing down ExoPlayer's `DecoderSurface` mid-playback and triggering `MediaCodecVideoRenderer` `ERROR_CODE_DECODING_FAILED` on orientation changes or fullscreen toggles.

### B. Non-Fullscreen Landscape Viewport Sizing
- `FlowSyncApp` passes `WindowInsets(0, 0, 0, 0)` when `activeTab == AppTab.PLAYER`.
- Never give `VideoStage` an uncapped `fillMaxWidth().aspectRatio(...)` inside a non-scrollable parent in landscape: on phones (`~760×390dp`), `fillMaxWidth().aspectRatio(16/9)` exceeds screen height and clips the bottom controls (seek bar + `toggle_fullscreen_button`) off-screen.
- Keep `computePlayerStageBounds(...)` (`PlayerScreen.kt`) as the single layout calculation for Portrait (`stageHeight <= 56% usable height`), Landscape Split (`62%` video / `38%` `PortraitStudioConsole`), and Fullscreen (`fillMaxSize()`), and keep `Modifier.weight(1f, fill = false)` on the bottom timestamp text in `PlayerControlsOverlay`.

### C. Refresh-Rate Pacing (`60 FPS` vs `120 Hz`)
- `SvpPlayerSurface` uses `GLSurfaceView.RENDERMODE_WHEN_DIRTY` driven by `Choreographer.FrameCallback`. Do **not** switch back to `RENDERMODE_CONTINUOUSLY`, or selecting `60 FPS` / `2× Source` will still burn GPU frames at the panel's max `120 Hz`.
- Target Hz selection uses `TargetFpsMode.selectBestDisplayHz` (within `±2.5 Hz`) paired across both `Surface.setFrameRate` (in `SvpPlayerSurface`) and `window.attributes.preferredDisplayModeId` (in `MainActivity`).

### D. OpenGL ES / Emulator EGL Stability & Flow Pipeline
- `SvpGlRenderer.kt` + `OpticalFlowShaders.kt` run a 2-level coarse-to-fine GPU block matcher (`80×45` coarse → `160×90` `BLOCK_MATCH_REFINE_FS` with wrong-basin escape and `CUT_MEAN_FS` cut probe) in `RGBA16F` half-float precision (with verified `RGBA8` fallback via `createVerifiedFlowFbo`), per-axis `vec2` `uMaxFlowUv`, and a warped RGB occlusion-boundary gate. **Never** reintroduce bidirectional fusion.
- If any GPU flow shader fails to link, `SvpGlRenderer` automatically falls back to `CpuMotionEstimator`.
- `SvpPlayerSurface.kt` parks `Choreographer` ticks while paused and wakes on play/seek/config/zoom/thermal/resize; `ThermalThrottleTier.kt` maps API 29+ `PowerManager` thermal status to `NONE` / `MODERATE` (`BM1L`) / `SEVERE` (native passthrough).
- `FlowSyncBenchmark.kt` benchmarks `CpuMotionEstimator` directly rather than a separate offscreen EGL path.

### E. Anti-403 YouTube & Sample Stream Pipeline
- Every YouTube `googlevideo.com` URL includes a `c=` client param (`ANDROID_VR`, `IOS`, `ANDROID`, `WEB`, etc.). `NewPipeYouTubeExtractor.buildHeadersForStreamUrl` matches the exact `User-Agent` per stream URL, and `FlowSyncViewModel.startExoPlayerWithMedia` builds **separate** `OkHttpDataSource` factories when video and audio URLs originate from different `c=` clients. Preserve this per-track header split.
- `YouTubeStreamResolver.verifyPlayableMedia` probes candidate qualities (`Range: bytes=0-63`, plus deep `.m3u8` → variant → first media segment checks) **before** ExoPlayer prepares them, filtering `availableQualities` down to confirmed HTTP 200/206 streams.
- `YouTubeSignInDialog.kt` must keep ignoring UMP/range-chunked MSE URLs (`/videoplayback?...ump=1...` / `range=`); capturing those causes immediate 403/parser errors in ExoPlayer.
- Legacy `gtv-videos-bucket/sample/*.mp4` Google Cloud Storage URLs return HTTP 403 (`AccessDenied`). All curated open movies use verified HTTP 200/206 public mirrors (`Unified Streaming`, `Mux`, `Shaka Demo Assets`), and `YouTubeStreamResolver.migrateLegacySampleUrl` rewrites legacy URLs in both `resolve()` and `PreferencesRepository.parseRecentStreams()`.

### F. Fullscreen Player Gesture Hierarchy
- Inside `SvpPlayerSurface`:
  - Outer `Box`: `detectTapGestures(onTap, onDoubleTap)` handles control HUD toggle (`onSingleTap`) and left/center/right double-tap actions (`onDoubleTapSide`: `<45% = -1`, `45–55% = 0`, `>55% = +1`).
  - Inner `Box`: `awaitEachGesture` handles `PINCH_ZOOM` (`>=2` pointers), `ZOOM_PAN` (`manualZoom > 1.02`), `VOLUME_SWIPE` / `BRIGHTNESS_SWIPE` (fullscreen vertical edge swipe exceeding `touchSlop` with `|dy| > |dx| * 1.25`), and `SPLIT_DRAG` (`splitScreenCompare`).
- **Never** attach `.clickable` on `VideoStage` (the parent of `SvpPlayerSurface`) or it will consume taps and break double-tap / edge swipe gestures.
- Keep `onVerticalEdgeSwipeStart` / `Delta` / `End` restoring `WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE` inside `DisposableEffect` on dispose.

---

## 4. Coding & UI Conventions

- **State & Architecture**: Unidirectional data flow (`FlowSyncViewModel` -> `StateFlow<FlowSyncUiState>` -> `collectAsStateWithLifecycle()`).
- **UI Testability**: Add `Modifier.testTag("snake_case_name")` to interactive controls and HUD badges; place user-facing strings in `app/src/main/res/values/strings.xml` and icons via Material Icons (`Icons.AutoMirrored` for directional arrows/volume).
- **Storage & Permissions**: Never request storage/media permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_*`). Always use `ActivityResultContracts.OpenDocument()` for local videos and subtitles.
- **Release Versioning (CineraTV Rules)**: Never use semver tags for new releases. All releases use UTC timestamp versions `YYMMDD-HHMM` (tag `vYYMMDD-HHMM`), with `versionCode = (YY - 20) * 100000000 + MMDD * 10000 + HHMM` resolved by `scripts/release-version.sh`. Before pushing a `vYYMMDD-HHMM` tag, add a matching `## [YYMMDD-HHMM]` section to `CHANGELOG.md`. Default local values live in `gradle.properties` (`flowsync.versionName` / `flowsync.versionCode`).

---

## 5. Recommended Next Areas for Improvement

When extending FlowSync, natural high-value additions include:
1. **Background / PiP Playback**: Add `PictureInPictureParams` + `MediaSessionService` support when leaving `PlayerScreen` during active playback.
2. **Per-Video Resume Position**: Persist `(url -> lastPositionMs)` in DataStore so reopened movies/videos resume where left off.
3. **Shader Benchmarking Overlay**: Add an on-device GPU pyramid benchmark button in `EngineLabScreen` measuring live `ms/frame` across `FINE_8PX`, `BALANCED_12PX`, and `COARSE_16PX`.
4. **Playlist / Queue Support**: Extend `FlowSyncViewModel` with `upNextQueue` to auto-advance across curated showcase streams or multi-part videos.
