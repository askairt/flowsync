# Changelog

All notable changes to FlowSync are documented in this file.
Starting after `v1.9.2`, releases follow the CineraTV timestamp versioning rule:
`YYMMDD-HHMM` in UTC (`vYYMMDD-HHMM` tag), with `versionCode = (YY - 20) * 100000000 + MMDD * 10000 + HHMM`.

## [261230-1512] - 2026-12-30

### Added

- **TFLite/NNAPI neural backend for optical flow (`engine/neural/`)**: `ComputeBackend.NEURAL_NNAPI` ("Neural (TFLite NNAPI)") selectable in Engine Lab (MODEL READY / NO MODEL badge). `TfliteFlowBackend` contracts FLOAT32 `[1,H,W,2]` luma pair → `[1,gh,gw,2]` UV flow from `assets/models/flow_net.tflite`, enabling the NNAPI delegate when available and writing straight into the existing packed-RG16 flow texture. Absent model, load failure, or inference error falls back to the proven multi-core block matcher (`NeuralBackendPolicy.resolveFlowBackend` → `CPU_MULTICORE`) and never stalls playback; the async flow path and `FlowWorkGate` thermal gating are unchanged.
- **Neural super-resolution toggle (`UpscalerMode.NEURAL_SR`)**: opt-in "Neural SR (TFLite)" upscaler in the Quick Enhance strip backed by `TfliteSuperResolutionBackend` (`assets/models/sr_x2.tflite`, `[1,H,W,3]` → `[1,2H,2W,3]`); degrades to CAS Sharp when no model is installed (`NeuralBackendPolicy.resolveUpscaler`) and is shed first under thermal pressure (`ThermalPostFx.shed`).
- **Skip hint engine (`viewmodel/SkipHintEngine.kt`)**: pure, unit-tested priority resolution of chapter → community OP → custom OP window skip candidates, with a 1.5 s lead-in before window start and a 1 s minimum-remaining guard; extracted from `FlowSyncViewModel` so the priority chain is testable without a player.
- **User-defined OP window**: "Custom OP window" chips in Engine Lab (start Off/15/30/45/60/90 s, end Off/60/90/120/150/180 s) persisted via `PreferencesRepository` (`customSkipStartSeconds`/`customSkipEndSeconds`, sanity-clamped to 0..3600 s), feeding `SkipHintEngine` as the third-priority candidate.
- **Community skip TTL cache (`CommunitySkipService`)**: opening-window responses (including misses) memoized per title+season+episode for 6 hours, max 64 entries with overflow eviction, so re-opening a video never re-queries AniSkip/Jikan.
- **Golden-frame regression tests (`FlowSyncNeuralAndSkipUnitTest`)**: 15 JVM tests pinning `CpuMotionEstimator` golden +4 px shift decoding, `NeuralFlowEncoder` encode/resample/mean-diff golden values, `NeuralBackendPolicy` fallbacks, `FlowWorkGate` matrix, `AnimeCadenceTracker` twos-stretch cadence, `ThermalPostFx` shed order, Neural SR shader-variant sharing, `SkipHintEngine` priority rules, and `CommunitySkipService.cacheKey` normalization.
- **`docs/SystemWideFrameGen.md`**: design sketch for system-wide frame generation via MediaProjection capture into the existing flow pipeline (design only; not implemented).

### Changed

- **Dependencies pruned**: removed unused Room, Firebase (BoM), CameraX, Retrofit/Moshi, Location, and GoogleID entries from `libs.versions.toml` (none were referenced from `app/`).
- **Compose BOM** bumped `2024.09.00` → `2025.06.00` (latest line compatible with `compileSdk 36`; 2026.x BOMs require compileSdk 37).
- **CI**: the Robolectric UI smoke test step is no longer `continue-on-error` — UI regressions now fail the build.
- `AGENTS.md` "Next Areas" refreshed: PiP, resume position, benchmark/auto-tuner and playlist queue are shipped; next areas are ViewModel decomposition, neural model authoring, and the frame-gen spike.

### Notes

- Neural features require model files to be dropped into `app/src/main/assets/models/` (`flow_net.tflite`, `sr_x2.tflite`); without them Engine Lab shows "NO MODEL", the flow backend runs CPU block matching, and the SR toggle degrades to CAS Sharp — playback behavior is otherwise unchanged. `NeuralBackendManager.warmUp` loads whichever models are present at startup.

## [261228-0829] - 2026-12-28

### Added

- **Optical-Flow Static-Frame & High-FPS Gate (`FlowCadencePolicy.kt`)**: Reuses the zero-stall `1×1` `cutMeanFbo` luma probe to skip flow on near-static frames (`meanDiff < 0.008`) and steps down to coarse-only `BM1L` flow on `>= 50 FPS` sources (`FlowWorkGate`).
- **Smart Anime Cadence (`AnimeCadenceTracker`)**: Optional duplicate-frame detector (auto-enabled on the `Anime / Cel` profile, toggleable via `smart_anime_cadence_switch`) that detects duplicate frames on *twos*/*threes* (`meanDiff < 0.004`), holds the true unique frame pair, and stretches `α` cleanly across the unique interval.
- **Zero-Copy HLS/DASH Clip Export (`ClipExporter.kt`)**: Added a headless Media3 `ExoPlayer` decode path for `.m3u8` / `.mpd` manifests feeding `ClipGlPipeline` → `MediaCodec` → `MediaMuxer` → `MediaStore` (`Movies/FlowSync/`), alongside the existing `MediaExtractor` path for local/MP4/YouTube streams.
- **Voice Clarity Preset & Bluetooth Audio Sync Delay (`AudioDelayProcessor.kt`)**: Added `AudioPreset.VOICE_CLARITY` (dialogue-focused EQ + `+350 mB` loudness) and a live Media3 `BaseAudioProcessor` (`±500 ms`, 25 ms steps, persisted in DataStore with backward-compatible 5/6-field decoding) wired into `NextRenderersFactory.buildAudioSink()`.
- **CineraTV Release Rules & Metadata Verification**: Added `scripts/release-version.sh`, `scripts/test-release-version.sh`, `CHANGELOG.md` gate, `SHA256SUMS.txt`, `apksigner` + `aapt2 dump badging` verification in `android-release.yml`, and `YYMMDD-HHMM` comparison support in `AppUpdateChecker.parseVersion()`.

### Fixed

- Fixed missing `import com.example.data.StreamSourceType` in `PlayerScreen.kt` (which caused `v1.8.1` / `v1.8.2` CI failures).
- Includes all fixes from `v1.8.1` / `v1.8.2` (long-press `2×` release fix, YouTube startup stall nudge, Skip Intro disabled on YouTube + 5s auto-hide, `ClipExporter` `selectTrack` order, `EGL_RECORDABLE_ANDROID`, encoder fallback ladder, split-track YouTube audio).

## [1.8.2] - 2026-12-28

> Note: Published with a legacy semver tag before adopting `YYMMDD-HHMM` versioning. `v1.9.2` (2026-12-23) already existed; future releases use strictly monotonic `vYYMMDD-HHMM` tags.

### Fixed

- Fixed `MediaExtractor` `selectTrack()` ordering before `seekTo()` in `ClipExporter`.
- Added `EGL_RECORDABLE_ANDROID` (`0x3142`) for `MediaCodec` input surface binding.
- Added hardware encoder fallback ladder (`1080p@120` → `720p@120` → `1080p@60`).
- Wired split-track YouTube audio (`media.audioUrl` + matching client headers) into clip export.
- Guarded HLS/DASH manifests with a clear error message until Media3 export support lands.

## [1.8.1] - 2026-12-28

### Fixed

- Fixed long-press `2×` speed boost getting stuck after release (`withTimeoutOrNull` + synchronous `Dispatchers.Main.immediate` state updates).
- Added one-shot 4.5s startup-stall watchdog for split-track YouTube buffering freezes.
- Disabled Skip Intro on YouTube videos and auto-hid it after 5 seconds on non-YouTube streams.

## [1.9.2] - 2026-12-23

### Added

- Added `io.github.anilbeesetti:nextlib-media3ext:1.7.1-0.9.0` FFmpeg software video decoder fallback for HEVC 10-bit (Main10) on devices without hardware Main10 decode.
- Upgraded Media3 to `1.7.1` and switched to `NextRenderersFactory` with `EXTENSION_RENDERER_MODE_ON`.

## [1.9.1] - 2026-12-23

### Fixed

- Fixed codec tag parsing when detecting 10-bit VP9/HEVC/AV1 profiles.

## [1.9.0] - 2026-12-23

### Added

- Added 10-bit, HEVC Main10, HDR10/HLG tone-mapping, and optional HDR passthrough (`CodecCapabilities.kt`).

## [1.8.0] - 2026-12-16

### Added

- Live in-app mini-player with portrait drag-down minimize gesture.
- Long-press `2×` speed boost, YouTube/local chapters, Smart Skip Intro, seekbar thumbnail previews, Up Next countdown, YouTube playlist import, and offscreen 60/120 FPS clip exporter.
