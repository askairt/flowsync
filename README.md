<p align="center">
  <img src="assets/logo.svg" alt="FlowSync logo" width="128" />
</p>

<h1 align="center">FlowSync</h1>

<p align="center">
  <strong>Real-time SVP-style optical flow video player for Android.</strong><br>
  Interpolates native 24/30 FPS video up to 60–144 FPS using OpenGL ES 3.0 dense block matching and a multi-core CPU fallback.<br>
  <sub>Android 7.0+ (API 24). Built with Kotlin, Jetpack Compose, Media3 (ExoPlayer) &amp; OpenGL ES.</sub>
</p>

<p align="center">
  <img alt="Platform" src="https://img.shields.io/badge/platform-Android-22D3EE" />
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-5B8CFF" />
  <img alt="OpenGL ES" src="https://img.shields.io/badge/OpenGL%20ES-3.0%20FP16-34D399" />
  <a href="https://github.com/askairt/flowsync/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/askairt/flowsync?label=download" /></a>
</p>

## Download

Grab the latest APK from **[Releases](https://github.com/askairt/flowsync/releases/latest)**, then allow installation from unknown sources when Android asks.

- **Android 7.0+** (API 24). `RGBA16F` half-float GPU flow is enabled automatically on capable GLES 3.0+ GPUs (Adreno/Mali), with seamless 8-bit `RGBA8` and multi-core CPU fallbacks on older devices or emulators.
- **Zero storage permissions**: local videos and subtitle files are opened via Android's Storage Access Framework (`OpenDocument`).

## Highlights

**Optical Flow Engine (`BM2L FP16` / `BM2L 8B`)**
- **2-Level Coarse-to-Fine GPU Block Matching (`SvpGlRenderer` + `OpticalFlowShaders`)**: captures hardware-decoded ExoPlayer frames zero-copy via `SurfaceTexture` (OES) into a two-frame ring buffer, runs `80×45` coarse diamond search + `3×3` median, then `160×90` `BLOCK_MATCH_REFINE_FS` (4-iteration refinement with wrong-basin escape) + `3×3` median/divergence and a 1×1 GPU scene-cut probe (`CUT_MEAN_FS`).
- **Per-Axis `RGBA16F` Flow & Occlusion Gate**: `vec2` flow normalization (`0.100` horizontal / `0.1778` vertical), warped color-disagreement occlusion gate (`occlusionBoundary`), and fast-motion nearest-frame fallback so rapid limb crossings and whip-pans stay sharp without block-tearing.
- **Fused GPU Video Enhance & Ambilight (`PresentShaderVariants.kt`)**: single-pass FidelityFX `CAS Sharp` / `Anime4K-lite` upscaler, 4-tap 8-bit Debanding, Cinema Color Looks (`OLED Punch`, `Anime Vibrant`, `Warm 35mm`, `Night Eye-Care`), automatic ACES HDR10/HLG tone-mapping, and an ultra-cheap `16×9` ping-pong **Ambient Glow (Ambilight)** behind letterboxed video — compiled via lazy `#define` shader variants (`mediump` ALU) with native-frame warp bypass (`α ≈ 0 / 1`) and thermal post-FX shedding.
- **Pause & Thermal Power Saving**: `Choreographer` pacer parks completely while paused (0% GPU idle) and steps down post-FX / flow under API 29+ `PowerManager` thermal throttling (`ThermalThrottleTier`: `NONE` → `MODERATE` → `SEVERE`).
- **Multi-Core CPU Fallback (`CpuMotionEstimator`)**: parallel Diamond-Search block matching (`Fine 8px`, `Balanced 12px`, `Coarse 16px`) with early-exit SAD, hoisted column clamps, and in-place median sorting. Automatically activates if any GPU flow shader fails to link.
- **Exact Refresh-Rate Pacing & Stable Telemetry**: `GLSurfaceView` runs in `RENDERMODE_WHEN_DIRTY` driven by VSync-aligned `Choreographer` + `Surface.setFrameRate` / `preferredDisplayModeId`, with stabilized 500 ms FPS windowing and cadence hysteresis (`TelemetryStats.kt`).

**Player, Gestures & Audio**
- **Direct Essential HUD, Live In-App Mini-Player & Landscape Sidebar**: direct access to Subtitles, Audio, Quality, SVP Settings, and Fullscreen on the bottom bar + PiP in the top-right; drag the portrait video downward to shrink into a flush `168×94 dp` live in-app mini-player with marquee ticker (draggable left/right to dock, tap to expand, stop `×`); in landscape fullscreen, settings open in a translucent (`0.75` alpha) 320 dp right-hand sidebar (`Motion · Display · Audio · Captions · Online · Queue`).
- **Everyday Power Features**: long-press `2×` speed boost (pausing optical flow while held), YouTube & MKV/MP4 chapters with 3-tier **Smart Skip Intro** (exact chapter match + AniSkip + configurable fallback), seekbar thumbnail previews (YouTube storyboards & local `MediaMetadataRetriever`), Netflix-style **Up Next** 5s countdown, **YouTube Playlist** import (`playlist?list=...`), and an offscreen **60/120 FPS Interpolated A–B Clip Exporter** (`ClipExporter.kt` → `MediaCodec` + `MediaMuxer` → `Movies/FlowSync/`).
- **Action-First Home, Local Folders & YouTube Discovery**: slim header with hardware readout, unified URL/Local/Queue launcher, compact Recent Playback list with resume timestamps, zero-permission **Local Folder Browser** (`OpenDocumentTree` with natural episode sorting & Play All), collapsible NewPipe YouTube Discovery (5 categories + paginated YouTube search), swipe-to-stop Now Playing mini-bar, and a 1-tap In-App APK Updater (`AppUpdateChecker` + `FileProvider`).
- **Subtitle Styling & Sync**: embedded DASH/HLS tracks, external `.srt`/`.vtt`/`.ass`/`.ssa`/`.ttml` loader, online subtitle search (`OnlineSubtitleService`), live timing offset (`SubtitleTimeShifter`), and live subtitle appearance controls (size, color, background opacity, outline, vertical lift).
- **Screen Lock Mode**: disables accidental touch/swipe/double-tap/pinch gestures in fullscreen with an auto-hiding tap-to-reveal Unlock pill.
- **Loop Mode**: cycle `Off` → `Loop One` (`REPEAT_MODE_ONE`) or set custom **A–B Loop** points with live timestamp badge and automatic wrap-around.
- **Equalizer & Audio Enhancement**: built-in `Equalizer`, `BassBoost`, and `LoudnessEnhancer` (`AudioEnhancementController`) with 6 presets (`Flat`, `Cinema`, `Vocal Boost`, `Bass Boost`, `Night Mode`, `Custom`), 5-band sliders, and persistent settings.
- **Cinema Gestures & Display**: right-edge volume swipe, left-edge brightness swipe, double-tap left/right ±5s seek, center double-tap play/pause, pinch-to-zoom (`1.0×–4.0×`) & pan, `Fit / Crop / Stretch` scale modes, auto-portrait for 9:16 vertical videos, Picture-in-Picture, and foreground `FlowSyncPlaybackService`.

**Multi-Source Playback & Subtitles**
- **Supported Sources**: direct MP4/WebM URLs, Adaptive **HLS** (`.m3u8`), **MPEG-DASH** (`.mpd`), **RTSP**, local device videos, and shared/pasted **YouTube** links (`watch?v=`, `youtu.be/`, `shorts/`, `live/`).
- **YouTube Anti-403 Pipeline**: `NewPipeExtractor` (`v0.27.1`) with per-track `c=` client `User-Agent` matching, pre-playback `Range: bytes=0-63` & HLS segment probing, and an optional in-app `WebView` sign-in fallback (`YouTubeSignInDialog`) for bot-checked networks.
- **Subtitles & Audio Tracks**: embedded DASH/HLS tracks, external `.srt`/`.vtt`/`.ass`/`.ssa`/`.ttml` loader, online subtitle search/download (`OnlineSubtitleService`), and live subtitle timing offset (`SubtitleTimeShifter`).

## Screens

| Screen | File | Purpose |
| :--- | :--- | :--- |
| **Home** | `ui/HomeScreen.kt` | Stream URL/YouTube launcher, clipboard paste, local SAF picker, curated showcase cards, persistent Recent Streams |
| **Player** | `ui/PlayerScreen.kt` | OpenGL SVP video stage, telemetry HUD, landscape fullscreen sidebar, lock/loop/EQ controls, gestures |
| **Engine Lab** | `ui/EngineLabScreen.kt` | GPU/CPU profiling card, Target FPS, Backend mode (`Auto`, `GPU`, `CPU`), SVP profile/grid/masking controls & benchmark |
| **YouTube Sign-In** | `ui/YouTubeSignInDialog.kt` | Optional WebView authentication & stream capture modal on bot-check/403 networks |

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                    # Edge-to-edge activity, PiP, SAF pickers, refresh-rate mode switching, intent handling
├── data/
│   ├── SvpModels.kt                   # Config, telemetry, loop/EQ/scale/track models, TargetFpsMode math
│   └── PreferencesRepository.kt       # DataStore persistence for SVP, audio enhancement & Recent Streams
├── engine/
│   ├── OpticalFlowShaders.kt          # GLSL ES shaders for packed luma, per-axis GPU block matching, 3x3 median, cut probe & MCFI warp
│   ├── SvpGlRenderer.kt               # GLSurfaceView.Renderer managing SurfaceTexture, ring buffer, RGBA16F/RGBA8 flow & CPU fallback
│   ├── CpuMotionEstimator.kt          # Multi-threaded Diamond-Search block matching (early-exit SAD, in-place median)
│   ├── AudioEnhancementController.kt  # Equalizer, BassBoost & LoudnessEnhancer bound to ExoPlayer audioSessionId
│   ├── FlowSyncBenchmark.kt           # On-device motion estimator benchmark & preset recommender
│   └── SvpPlayerSurface.kt            # Compose wrapper hosting GLSurfaceView, Choreographer pacer & gesture detector
├── service/
│   └── FlowSyncPlaybackService.kt     # Foreground mediaPlayback service for background playback controls
├── stream/
│   ├── ExternalIntentParser.kt        # Parses ACTION_SEND / ACTION_VIEW intents & Movie (Year) / Series SxxExx titles
│   ├── LocalLibraryScanner.kt         # Zero-permission SAF OpenDocumentTree folder scanner & natural episode sorter
│   ├── NewPipeYouTubeExtractor.kt     # NewPipeExtractor v0.27.1 downloader, Discovery/Search pagination & c= UA matching
│   ├── OnlineSubtitleService.kt       # Online subtitle search and download client
│   ├── SubtitleTimeShifter.kt         # Subtitle timestamp offset shifter
│   ├── YouTubeCookieStore.kt          # YouTube cookie & SAPISIDHASH builder
│   └── YouTubeStreamResolver.kt       # Curated streams, YouTube resolution pipeline, InnerTube fallback & deep prober
├── viewmodel/
│   ├── DiscoveryController.kt         # YouTube Discovery rails, paginated search & page cache controller
│   └── FlowSyncViewModel.kt           # Single source of truth state holder, ExoPlayer lifecycle, tracks, loop, lock & EQ
└── ui/
    ├── FlowSyncApp.kt                 # Single persistent Scaffold + NavigationBar/NavigationRail + swipe-to-stop mini-bar
    ├── HomeScreen.kt                  # Action-first Home, Recent Playback, Local Folders & YouTube Discovery/Search
    ├── PlayerScreen.kt                # Video player stage, gestures & landscape fullscreen sidebar
    ├── PlayerHudOverlay.kt            # Direct-access player HUD, telemetry badge, A–B loop & gesture overlays
    ├── PlayerStudioConsole.kt         # Portrait/landscape-split SVP studio controls
    ├── PlayerExtrasSheets.kt          # Track, subtitle style/sync, picture tuning & playback bottom sheets
    ├── AudioEqualizerPanel.kt         # Equalizer preset chips, 5-band sliders, bass & loudness controls
    ├── AppUpdateDialog.kt             # 1-tap in-app GitHub Release APK downloader & installer dialog
    ├── OnlineSubtitleSheet.kt         # Online subtitle search & apply sheet
    ├── EngineLabScreen.kt             # Optical flow settings, benchmark, updates & hardware diagnostics
    ├── YouTubeSignInDialog.kt         # WebView sign-in & stream fallback dialog
    └── theme/Theme.kt                 # Material 3 dark cinema theme (ElectricCyan)
```

## Build & Test

- **Build Debug APK** (outputs `app/build/outputs/apk/debug/app-debug.apk`):
  ```bash
  ./gradlew assembleDebug
  ```
- **Run Core Unit Tests** (`FlowSyncCoreUnitTest`):
  ```bash
  ./gradlew :app:testDebugUnitTest --tests "com.example.FlowSyncCoreUnitTest"
  ```

## Permissions

- `android.permission.INTERNET` & `android.permission.ACCESS_NETWORK_STATE`
- `android.permission.FOREGROUND_SERVICE` & `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK` (for `FlowSyncPlaybackService`)
- `android.permission.POST_NOTIFICATIONS` (for media playback notification controls)

## Also Check Out

- **[Bitstream](https://github.com/itswill00/bitstream)** — Looking for a full-featured, zero-setup Android media center? Check out my friend's open-source CloudStream alternative with a sleek liquid-glass UI, `.cs3` extension support, and built-in play-in-another-app hand-off that pairs great with FlowSync.

## Credits

- **[AndroidX Media3](https://github.com/androidx/media)** — ExoPlayer, HLS/DASH/RTSP, and OkHttp DataSource.
- **[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)** — YouTube stream extraction.
- **[itswill00](https://github.com/itswill00)** — Single-level GPU block-matching engine & CPU estimator optimizations ([#1](https://github.com/askairt/flowsync/pull/1)).
