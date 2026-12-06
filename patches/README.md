# Analyzer patch

`tf2-demo-analyser-android.patch` is the small patch this app needs on top of
the pinned `tf2-demo-analyser` commit:

- `src/player/view.rs`: additive `mobile_*` methods on `Session` (tick, play,
  speed, camera, look, zoom, free-camera flight), plus `DemoPlayer::poll` /
  `loading` and the plain-JSON `mobile_state_json` / `mobile_markers_json` the
  Kotlin UI reads. The egui desktop UI is untouched.
- `src/player/renderer.rs`:
  - GLSL ES 3.00 shader headers and precision qualifiers for Android;
  - 24-bit depth and RGBA16F lightmap fallbacks for GLES;
  - the lightmap is expanded from RGB to RGBA on Android: the three-float
    buffer cannot be uploaded with format RGBA, and doing so shifted every
    texel (the rainbow textures);
  - Android draws unmultisampled at 0.75x internal resolution and upscales,
    and skips the 3D-skybox backdrop pass, which roughly doubles the frame
    rate on mid-range GPUs.
- `src/player/script.rs`, `tabs.rs`, `view.rs`: use `egui`/`egui_glow`/`glow`
  directly instead of `eframe`, so the player core no longer pulls winit or
  android-activity into the Android JNI library.
- `src/player/audio.rs`: desktop cpal audio stays behind the `audio` feature;
  Android gets a silent stub (the current player is visual only).
- `Cargo.toml`: `player` no longer enables eframe/cpal; `gui` enables audio;
  mimalloc is not built for Android (its C code uses glibc's pthread_atfork).
- `dem_compress/Cargo.toml`: use the same `tf-demo-parser` as the analyzer, so
  the app's `[patch.crates-io]` can unify it.

Apply this on a fork and point `rust/Cargo.toml` at that fork for CI. During
local development the manifest uses a sibling path (`../tf2-demo-analyser`).

Algorithm and analysis code are not modified.

## Toolchain note

`rust/src/lib.rs` used to define a no-op `pthread_atfork` for bionic. NDK r28's
`crtbegin_so.o` already provides that symbol, so the strong definition became a
link error (`duplicate symbol: pthread_atfork`); it was removed. If a build with
an older NDK reports `undefined reference to pthread_atfork`, add the shim back.
