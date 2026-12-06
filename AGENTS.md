# AGENTS.md

GoDetect: Android front end for `tf2-demo-analyser` (analysis + 3D player).
Root is the Gradle project root.

## Architecture

```
Kotlin Material UI (MainActivity / Settings / Assets / Player)
  ├─ JNI → libdemo_analysis_android.so
  │        ├─ DemoAnalysis: analysis (new analyzer library)
  │        └─ PlayerBridge: GLSurfaceView 3D renderer
  └─ SAF → copied TF2 VPKs/maps in app external files
```

- The player is **not** egui on screen. The desktop UI is not ported. Kotlin owns
  all visible UI; Rust renders the 3D scene into a `GLSurfaceView`.
- The analyzer is an external checkout (`tf2-demo-analyser/` in the repo root, gitignored) during local
  development. Only `patches/tf2-demo-analyser-android.patch` is ours; algorithms
  are untouched. For CI, fork it, apply the patch, and switch the path dependency
  in `rust/Cargo.toml` to the fork's git URL/rev.
- `rust/vendor/tf-demo-parser` and `rust/vendor/vmdl` are copied because Cargo
  `[patch]` in a dependency does not propagate. Keep them in sync with the
  patched analyzer.
- Audio: desktop uses cpal; Android keeps the same Rust mixer and a Kotlin
  `AudioTrack` pulls it through `PlayerBridge.nativeAudioRead`, so no cpal/oboe
  enters the APK. Sound VPKs must be imported for anything to be heard.

## Layout

```
android/                 Kotlin app; PlayerActivity + GLSurfaceView + Material controls
rust/
  src/lib.rs             analysis JNI bridge
  src/player.rs          player JNI bridge (all calls on GL thread except snapshot)
  vendor/                patched parser + vmdl
patches/                 analyzer patch + explanation
```

## JNI contracts

- `DemoAnalysis.analyse(fd, algorithms, config, threads)` is blocking. Kotlin
  transfers the fd with `detachFd()`; Rust adopts it with `File::from_raw_fd` as
  its first action and closes it on every path.
- `PlayerBridge.nativeInitGl/open/poll/render/set*/look/zoom/destroy` must run on
  the GLSurfaceView GL thread (renderer callbacks or `queueEvent`). A Rust
  `thread_local!` owns the player and glow context.
- `PlayerBridge.nativeSnapshot()` is the only UI-thread-safe player call; the GL
  thread publishes a plain JSON snapshot after each frame.
- `PlayerBridge.nativeMarkers()` is called once after the player is ready.
- R8 must keep both native classes; see `android/proguard-rules.pro`.

## Build

- All four Android ABIs are built (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) via cargo-ndk; `rust/vendor/unrar-rs` is patched for 32-bit `mode_t`.
- NDK r28 (`28.2.13676358`) for both host architectures; it provides the
  `pthread_atfork` stub the bionic API of this crate level lacks. With NDK r27
  or older, add the no-op `pthread_atfork` shim back to `rust/src/lib.rs`.
  `cargo-ndk` is required.
- `sccache` is picked up automatically by the Gradle task when installed.
- `release` is thin LTO/4 CGUs for iteration; use `--profile dist` for final.
- Gradle caches are enabled; `buildRust` declares inputs/outputs. Keep one Cargo
  target dir.
- `./gradlew :android:assembleDebug` is the normal loop.

## Known gaps

- 3D player: ammo counters (not in demo data). The player UI itself is Android-owned: compact
  auto-hiding chrome, immersive bars, dark bottom sheets, a free-camera
  joystick and an "analyse demo" action in the detections sheet.
- Analyzer is a sibling path, not a fork URL yet.
- TF2 asset import is a foreground SAF copy with validation; test at real size.
- Build on Windows: the checkout may live under a non-ASCII path; the
  `android.overridePathCheck=true` line in `gradle.properties` covers AGP.
