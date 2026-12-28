# Changelog

All notable changes to FlowSync are documented in this file.
Starting after `v1.9.2`, releases follow the CineraTV timestamp versioning rule:
`YYMMDD-HHMM` in UTC (`vYYMMDD-HHMM` tag), with `versionCode = (YY - 20) * 100000000 + MMDD * 10000 + HHMM`.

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
