<p align="center">
  <img src="app/src/main/res/drawable/ic_flowsync_fg_1797040282630.webp" alt="FlowSync App Icon" width="128" />
</p>

<h1 align="center">FlowSync</h1>

<p align="center">
  <strong>Real-Time SVP Optical Flow Video Player for Android</strong>
</p>

**FlowSync** (`com.aistudio.flowsync.xvmkqr`) is an Android Kotlin + Jetpack Compose video player featuring real-time, SmoothVideo Project (SVP)-inspired **Motion-Compensated Frame Interpolation (MCFI)** from native 24/30 FPS up to 60–144 FPS using OpenGL ES 3.0 shaders and a multi-core CPU fallback engine.

---

## Key Features

### 1. SVP-Style Optical Flow Frame Interpolation Engine
- **GPU Multi-Level Pyramid Flow (`SvpGlRenderer` + `OpticalFlowShaders`)**:
  - Captures hardware-decoded ExoPlayer frames zero-copy via `SurfaceTexture` (OES) into a two-frame RGBA ring buffer.
  - Constructs a **3-level coarse-to-fine Luma + Spatial Gradient pyramid** (`80×45 → 160×90 → 320×180`).
  - Computes **bidirectional optical flow** (`prev → curr` and `curr → prev`) in `RGBA16F` half-float precision on GLES 3.0 hardware (with `RGBA8` precision fallback on emulators/older GPUs).
  - Performs **forward-backward consistency checks** and SVP-style **Single-Sided Occlusion Fill** to minimize haloing around foreground motion and fast panning.
  - Zero-stall GPU **scene-cut detection** falls back cleanly to crisp cross-fade/nearest frame on hard cuts.
- **CPU Multi-Core Hybrid Fallback (`CpuMotionEstimator`)**:
  - Parallel **Diamond-Search block matching** (`Fine 8px`, `Balanced 12px`, `Coarse 16px`) across configurable CPU threads (`1..cores`) with GPU motion-vector frame warping.
- **Exact Refresh-Rate Pacing (`SvpPlayerSurface` + `MainActivity`)**:
  - `GLSurfaceView` runs in `RENDERMODE_WHEN_DIRTY` driven by a VSync-aligned `Choreographer` frame pacer plus `Surface.setFrameRate` (`API 30+/31+`) and `WindowManager.LayoutParams.preferredDisplayModeId` so choosing `60 FPS` on a `120 Hz` panel drops cleanly to `60 Hz` instead of spinning at `120 Hz`.
- **SVP Tuning Profiles (`SvpModels.kt`)**:
  - **Uniform (`1m`)**: Maximum continuous fluidity across every frame.
  - **Adaptive (`2m`)**: Balanced fluidity with fast-action recovery & occlusion fill (default).
  - **Anime / Cel**: Strong artifact masking + coarser blocks to protect sharp linework in 12–24 FPS animation.
  - **Cinema Judder Fix**: Subtle 24 FPS telecine judder smoothing.
  - **Split-Screen A/B Compare** (draggable divider comparing `NATIVE FPS` vs `FLOWSYNC FPS`) and **Motion Vector Overlay** visualizer.

### 2. Multi-Source Playback & YouTube Anti-403 Extraction
- **Supported Sources**: Direct MP4/WebM URLs, Adaptive **HLS** (`.m3u8`), **MPEG-DASH** (`.mpd`), **RTSP**, local device videos (`ACTION_OPEN_DOCUMENT` SAF zero-permission picker), and shared/pasted **YouTube** URLs (`watch?v=`, `youtu.be/`, `shorts/`, `live/`).
- **YouTube Extraction Pipeline (`NewPipeYouTubeExtractor` + `YouTubeStreamResolver` + `YouTubeSignInDialog`)**:
  - **Primary**: TeamNewPipe `NewPipeExtractor` (`v0.27.1`) with embedded Rhino JS `n`-parameter & `signatureCipher` solving.
  - **Header Alignment**: Matches every `googlevideo.com` URL's `c=` query tag (`ANDROID_VR`, `IOS`, `ANDROID`, `WEB`, etc.) to its exact `User-Agent` (applied independently to video and audio `MediaSource`s).
  - **Active Pre-Playback Probe**: Tiny `Range: bytes=0-63` check (plus deep `.m3u8` master → variant → first segment verification) before ExoPlayer starts playback.
  - **Interactive YouTube Verification Fallback**: In-app `WebView` (`YouTubeSignInDialog`) lets users sign in if YouTube triggers network bot checks, captures cookies + `SAPISIDHASH`, and intercepts clean full-file `ytInitialPlayerResponse` / progressive/adaptive streams while ignoring chunked UMP/MSE URLs.
- **Curated Showcase Streams (`YouTubeStreamResolver.CURATED_TEST_STREAMS`)**:
  - *Tears of Steel* (24 FPS adaptive HLS), *Big Buck Bunny* (adaptive HLS), *Sintel* (24 FPS DASH with 10 subtitle languages), *Adaptive HLS Showcase*, plus curated YouTube K-pop performance MVs (*NewJeans - OMG*, *ILLIT - It's Me*, *BABYMONSTER - SHEESH*).

### 3. Cinema Player UX, Adaptive Layouts & Gestures
- **Fullscreen Gestures**:
  - **Right Edge Vertical Swipe**: Adjusts `STREAM_MUSIC` media volume with HUD indicator.
  - **Left Edge Vertical Swipe**: Adjusts per-window brightness (automatically restores `BRIGHTNESS_OVERRIDE_NONE` on exit).
  - **Double-Tap Left / Right**: Seeks `-5s` / `+5s` (accumulating on rapid taps); center double-tap toggles play/pause.
  - **Pinch-to-Zoom (`1.0×–4.0×`) & Pan** with clamped bounds and 1-tap `Reset` pill.
- **Display & Track Controls**:
  - **Scale Modes**: `Fit to Screen`, `Crop / Zoom`, and `Stretch` (persisted default).
  - **Automatic Vertical Video Detection**: Automatically keeps fullscreen in portrait orientation for 9:16 vertical videos.
  - **Audio Track Switcher** (when source has multiple audio streams).
  - **Subtitles**: Embedded DASH/HLS/container tracks plus external `.srt`, `.vtt`, `.ass`, `.ssa`, `.ttml` loader via Android Storage Access Framework (`OpenDocument`).
- **Adaptive Portrait & Landscape Layouts**:
  - Portrait displays video stage + scrollable SVP Studio Console below; non-fullscreen Landscape switches automatically to a 62% / 38% side-by-side split layout with `NavigationRail` while keeping the `GLSurfaceView` & `MediaCodec` surface in a single persistent composition slot.

---

## Screen Overview

| Screen | File | Purpose |
| :--- | :--- | :--- |
| **Home** | `app/src/main/java/com/example/ui/HomeScreen.kt` | Stream URL/YouTube launcher, clipboard paste, local SAF video picker, curated showcase cards, persistent Recent Streams list |
| **Player** | `app/src/main/java/com/example/ui/PlayerScreen.kt` | OpenGL SVP video stage, telemetry HUD, fullscreen/landscape adaptive UI, swipe volume/brightness HUD, double-tap seek pills, quick SVP bottom sheet |
| **Engine Lab** | `app/src/main/java/com/example/ui/EngineLabScreen.kt` | Hardware GPU/CPU profiling card, Target FPS selector, Backend mode (`Auto`, `GPU`, `CPU`), SVP profile/grid/masking/scene-cut controls |
| **YouTube Sign-In** | `app/src/main/java/com/example/ui/YouTubeSignInDialog.kt` | Optional WebView authentication & stream capture modal on bot-check/403 networks |

---

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Edge-to-edge activity, SAF video/subtitle pickers, refresh-rate mode switching, intent handling
├── data/
│   ├── SvpModels.kt                 # Config, telemetry, scale modes, track & stream models, TargetFpsMode math
│   └── PreferencesRepository.kt     # DataStore persistence for SVP settings & Recent Streams history
├── engine/
│   ├── OpticalFlowShaders.kt        # GLSL ES 2.0/3.0 shaders for pyramid, bidirectional flow, consistency, warp & split-screen
│   ├── SvpGlRenderer.kt             # GLSurfaceView.Renderer managing SurfaceTexture, FBO ring buffer, GLES3 FP16 / CPU hybrid flow
│   ├── CpuMotionEstimator.kt        # Multi-threaded Diamond-Search block matching & luma scene-cut detector
│   └── SvpPlayerSurface.kt          # Compose wrapper hosting GLSurfaceView, Choreographer pacer, and gesture detector
├── stream/
│   ├── NewPipeYouTubeExtractor.kt   # NewPipeExtractor v0.27.1 downloader, c= UA matching, WebView auth forwarding
│   ├── YouTubeCookieStore.kt        # YouTube cookie & SAPISIDHASH builder
│   └── YouTubeStreamResolver.kt     # Curated streams, YouTube resolution pipeline, InnerTube fallback, deep Range/HLS prober
├── viewmodel/
│   └── FlowSyncViewModel.kt         # Single source of truth state holder, ExoPlayer lifecycle, track/subtitle/seek/fallback handling
└── ui/
    ├── FlowSyncApp.kt               # Single persistent Scaffold + NavigationBar/NavigationRail shell
    ├── HomeScreen.kt                # Home feed & stream launcher
    ├── PlayerScreen.kt              # Video player stage, HUDs, overlays & quick tune sheet
    ├── EngineLabScreen.kt           # Optical flow settings & hardware diagnostics
    ├── YouTubeSignInDialog.kt       # WebView sign-in & stream fallback dialog
    └── theme/Theme.kt               # Material 3 dark cinema theme (ElectricCyan, CinemaAmber, EmeraldLive, CrimsonAlert)
```

---

## Build, Permissions & Testing

### Permissions (`AndroidManifest.xml`)
- `android.permission.INTERNET`
- `android.permission.ACCESS_NETWORK_STATE`
- Media and subtitle selection use Android Storage Access Framework (`ActivityResultContracts.OpenDocument`) — **no** `READ_EXTERNAL_STORAGE` or `READ_MEDIA_VIDEO` permissions are requested.

### Gradle Commands
- **Build Debug APK** (outputs `app/build/outputs/apk/debug/app-debug.apk`):
  ```bash
  ./gradlew assembleDebug
  ```
- **Run Core Unit Tests** (`FlowSyncCoreUnitTest`):
  ```bash
  ./gradlew :app:testDebugUnitTest --tests "com.example.FlowSyncCoreUnitTest"
  ```
