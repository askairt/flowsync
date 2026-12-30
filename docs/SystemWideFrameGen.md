# System-Wide Frame Generation (Vision)

Status: **design only — not implemented.** This document sketches how FlowSync's existing
motion-compensation engine could interpolate frames of *any* app on the device (YouTube app,
games, other players) using Android's `MediaProjection` capture API, reusing the proven
`SvpGlRenderer` flow pipeline instead of writing a second engine.

## Why MediaProjection

Android gives apps no way to read other apps' decoded frames. The only sanctioned capture path
is `MediaProjection` (the same API used for screen recording): the user grants one-tap consent
per session, and the app receives a `VirtualDisplay` surface fed by the system compositor.
DRM-protected content (Netflix etc.) arrives black by design — that is a hard platform limit,
not a bug to work around.

## Proposed architecture

```
┌────────────────────────────┐     ┌───────────────────────────────────────────┐
│ SystemWideCaptureService   │     │ FlowSync (existing)                       │
│ (foreground service,       │     │                                           │
│  type=mediaProjection)     │     │  VirtualDisplay surface                   │
│                            │     │        │                                  │
│  MediaProjectionManager    │──►──│        ▼                                  │
│  .createScreenCapture      │     │  SurfaceTexture (OES) ──► SvpGlRenderer   │
│  Intent (user consent)     │     │  (existing 2-level block match / neural   │
│                            │     │   flow backends, MC-frame interpolation)  │
│                            │     │        │                                  │
│                            │     │        ▼                                  │
│                            │     │  Type "system-wide" MediaSource into the  │
│                            │     │  existing ExoPlayer-free render path      │
└────────────────────────────┘     └───────────────────────────────────────────┘
```

1. **Consent & service** — a `mediaProjection`-typed foreground service requests the capture
   intent once per session (`MediaProjectionManager.createScreenCaptureIntent()`), exactly like
   a screen recorder. Manifest additions: `FOREGROUND_SERVICE_MEDIA_PROJECTION` + the matching
   `<service android:foregroundServiceType="mediaProjection">`.
2. **Ingest** — instead of ExoPlayer, the `VirtualDisplay` draws into a `SurfaceTexture` that
   feeds `SvpGlRenderer` through the same `onFrameAvailable` path the decoder uses today. The
   renderer already handles arbitrary cadence via `SourceCadenceEstimator` + `setNominalSourceFps`.
3. **Output problem (the hard part)** — Android cannot inject frames into *another* app's
   window. Two viable outputs, in order of feasibility:
   - **Overlay window**: draw interpolated frames into a `TYPE_APPLICATION_OVERLAY` window
     (needs `SYSTEM_ALERT_WINDOW`). The overlay shows the *interpolated* picture while the
     original app shows its native cadence underneath — useful only as a side-by-side demo,
     because the user still sees the un-interpolated app window.
   - **FlowSync-as-host (recommended)**: capture the screen, then present the interpolated
     result full-screen inside FlowSync (the capture becomes the "source"), with audio passed
     through via `AudioPlaybackCapture` (API 29+, apps can opt out). This is effectively
     "SVP for any app": the target app runs minimized/ PiP while FlowSync renders its
     interpolated feed. Latency budget: capture (~8 ms) + flow (already measured, ~2-6 ms on
     Adreno) + present (~2 ms) ≈ one extra frame vs. direct view.
4. **Thermal & battery** — system-wide capture runs at the panel rate continuously; reuse
   `ThermalThrottleTier` shedding (coarse-only flow, post-FX off) and auto-stop after N minutes
   of idle. The existing `FlowWorkGate` static-frame skip is even more valuable here (games/menus
   produce long static stretches).
5. **Privacy** — capture is user-consented per session, never recorded to disk, and the service
   notification is permanent while active (platform requirement). No frame ever leaves the device.

## What already exists to reuse

| Piece | Existing code |
| --- | --- |
| Flow estimation (GPU 2-level, CPU multi-core, TFLite neural) | `engine/SvpGlRenderer.kt`, `engine/neural/` |
| Cadence estimation / duplicate-frame handling | `engine/FlowCadencePolicy.kt` |
| Thermal shedding | `engine/ThermalThrottleTier.kt` |
| OES texture ingest path | `SvpGlRenderer.createOesTextureAndSurface()` |
| Audio delay sync (for capture latency compensation) | `engine/AudioDelayProcessor.kt` |

## Milestones (if ever implemented)

1. Spike: `MediaProjection` → `VirtualDisplay` → `SurfaceTexture` → existing renderer, no
   interpolation (verify cadence + latency on a real device).
2. Full-screen host mode with `AudioPlaybackCapture` + latency-aligned audio delay.
3. Overlay demo mode behind a developer flag.
4. Battery/thermal profiling + auto-stop policy.

Explicit non-goals: bypassing DRM, recording, or capturing secure surfaces (they render black —
leave them black).