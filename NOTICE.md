# Third-party notices

FlowSync bundles the third-party software listed below. Each entry names the
component, where it lives, where it came from, and its license. Full license
texts are under `licenses/`.

## Kyant0/backdrop (liquid-glass engine)

- Location: `app/src/main/java/com/example/ui/glass/`
- Origin: https://github.com/Kyant0/backdrop (v2.0.0), Copyright 2025 Kyant0
- License: Apache License 2.0 (see `licenses/Apache-2.0.txt`)

Vendored as source and adapted for this app. The Kotlin Multiplatform
`expect`/`actual` declarations were merged into a single Android source set,
the package was renamed to `com.example.ui.glass`, and a backdrop resolution
scale was added so the effect chain processes a fraction of the surface
resolution. Individual files keep their original Apache-2.0 header comment.
