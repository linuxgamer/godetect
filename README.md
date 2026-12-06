# GoDetect

Analyze demos on the go

A port of [tf2-demo-analyser](https://github.com/wombo14/tf2-demo-analyser) to android.

The Rust core is compiled into a `.so`, the Kotlin app
communicates with it over JNI.

## Features

- 22 algorithms from tf2-demo-analyser
- Material 3D player: mobile-first controls, feature parity is still not reached
- 60 fps cap (on by default) and adaptive render resolution to fight low fps
- Clip recording of the 3D player: screen capture to MP4 with share sheet
- TF2 asset import through SAF (Settings → 3D player assets)
- Steam/SteamHistory/Shadefall can be used to view profiles
- Material you styling, AMOLED theme, Russian and English languages
- Minimum Android 8.0

## Download

Grab **latest release** from [Releases](../../releases), or use one from [Actions](../../actions/workflows/android.yml) and download the
**demo-analysis-android-apks** artifact — it is a .zip file with the APKs inside

## 3D player assets

The 3D player needs TF2's files (roughly
8–15 GB). In the app open **Settings → 3D player assets**
and pick the Team Fortress 2 folder (the one containing `tf` and `hl2`), files will get copied. `adb push` into `Android/data/dev.godetect.tf2demo/files/tf2` works too.

## Layout

```
/                          # repo root = Gradle project
├── android/               # app module (Kotlin)
├── rust/                  # cdylib crate: JNI (analysis + 3D player)
│   ├── vendor/            # patched tf-demo-parser and vmdl
│   └── src/player.rs      # GLSurfaceView/JNI player bridge
├── android/signing/       # shared debug keystore (CI + local)
├── docs/                  # SETUP.md and release notes
├── patches/               # the analyzer patch
└── tf2-demo-analyser/     # local analyzer checkout (gitignored, CI clones it)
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

[SETUP.md](docs/SETUP.md) is much more detailed. CI does same stuff in
`.github/workflows/android.yml`.

## Credits

- [tf2-demo-analyser](https://github.com/wombo14/tf2-demo-analyser) — the analyzer and 3D player
- [demo-analysis](https://github.com/Nocrex/demo-analysis) — the original analyzer
- [tf-demo-parser](https://github.com/demostf/parser) — the demo parser
