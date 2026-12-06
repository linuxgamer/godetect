# GoDetect

Analyze demos on the go!

A port of [demo-analysis](https://github.com/Nocrex/demo-analysis) to android.

The Rust analyzer core and 3D player are compiled into a `.so`; the Kotlin app
communicates with it over JNI. The 3D player renders into a GLSurfaceView and
the Kotlin UI provides the Material controls.

## Features

- 22 algorithms from the current tf2-demo-analyser (including the ML,
  autostrafe, sniper and plain-aimbot detectors)
- Material 3D player: GLSurfaceView renderer with Kotlin/Material controls,
  first/third/free camera, crosshair, detection list, player list with profile
  links, auto-hiding chrome and a toggleable player/FPS/tick/time HUD
- 3D player audio: TF2 sounds and voice chat through the Rust mixer and an
  Android `AudioTrack` (sound VPKs must be imported), with a voice-chat switch
- Detections: numbered list, slow-motion review of every detection, in-world
  nameplates (name, class, health bar, uber, weapon), kill feed and chat overlays
- Visuals sheet: crosshair styles and sizes, glow outlines, ESP parts, voice
  chat, 60 fps cap (on by default) and adaptive render resolution
- Clip recording of the 3D player: screen capture to MP4 with share sheet
- All four Android ABIs: arm64-v8a, armeabi-v7a, x86, x86_64
- Free camera with a flight joystick, ascend/descend buttons and 0.25×–4×
  flight speed
- TF2 asset import through SAF (Settings → 3D player assets)
- 1–4 threaded analysis and a cancel button
- Detection tree: player (nickname + SteamID, hold to copy) → algorithm
  groups (long-press for a description) → ticks (tap for details, hold to
  copy the tick number)
- Demo card: author, author's SteamID, map (tap to copy), demo creation time,
  total detections, hold to copy values
- Open suspects on Steam/SteamHistory/Shadefall from the detection tree and
  the 3D player's player list
- Settings: theme (system/light/dark/AMOLED black) + Material you, app
  language (system/English/Russian), website for opening profiles, worker
  threads, demo size limit (1/4 of device RAM), algorithm parameters, desktop
  `params.json` import/export, reset to defaults
- Minimum Android 8.0 (API 26)

## Download

Grab **latest release** from [Releases](../../releases), or open the latest CI
run in [Actions](../../actions/workflows/android.yml) and download the
**demo-analysis-android-apks** artifact — it is a .zip file with apks yk

## 3D player assets

The 3D player needs TF2's `tf/*.vpk`, `tf/maps/*.bsp` and `hl2/*.vpk` (roughly
8–15 GB). They are not bundled. In the app open **Settings → 3D player assets**
and pick the Team Fortress 2 folder (the one containing `tf` and `hl2`); a
foreground service copies the required files into app storage. `adb push` into
`Android/data/dev.godetect.tf2demo/files/tf2` works too.

## Layout

```
/                          # repo root = Gradle project
├── android/               # app module (Kotlin)
├── rust/                  # cdylib crate: JNI (analysis + 3D player)
│   ├── vendor/            # patched tf-demo-parser and vmdl
│   └── src/player.rs      # GLSurfaceView/JNI player bridge
├── signing/               # shared debug keystore (CI + local)
└── SETUP.md               # environment setup
```

The analyzer is used from a checkout of
[wombo14/tf2-demo-analyser](https://github.com/wombo14/tf2-demo-analyser) with
the small Android patch in `patches/` (mobile render/control methods and GLES
shaders). No algorithm code is changed. The patched parser and vmdl are vendored
under `rust/vendor` because Cargo `[patch]` sections do not propagate from a
dependency.

## Build

```bash
export ANDROID_HOME=~/android-sdk
# NDK r28 (28.2.13676358) on both x86_64 and aarch64 hosts.
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
export JAVA_HOME=~/tools/jdk-21.0.12.1+1   # Gradle 8.x rejects Java 27
./gradlew :android:assembleDebug
```

[SETUP.md](SETUP.md) is much more detailed. CI does same stuff in
`.github/workflows/android.yml`.

## Credits

- [tf2-demo-analyser](https://github.com/wombo14/tf2-demo-analyser) — the analyzer and 3D player
- [demo-analysis](https://github.com/Nocrex/demo-analysis) — the original analyzer
- [tf2-demo-player-aio](https://github.com/eatthefreakingpaper/tf2-demo-player-aio) — the previous fork GoDetect used
- [tf-demo-parser](https://github.com/demostf/parser) — the demo parser


## Build performance

- Install `sccache`; the Gradle `buildRust` task passes `RUSTC_WRAPPER=sccache`
  when it finds the binary. The first build fills the cache, later/target-dir
  rebuilds are much faster.
- `rust/Cargo.toml` uses **thin LTO** for `release` (`codegen-units = 4`) so the
  debug APK loop is quick. Use `cargo build --profile dist` for the final
  fat-LTO `.so`.
- Gradle has `org.gradle.parallel`/`org.gradle.caching` enabled and `buildRust`
  declares inputs/outputs, so Kotlin-only builds skip Rust.
- Keep one `CARGO_TARGET_DIR` (the Gradle task uses `rust/target`); a new target
  directory means a full dependency rebuild.
