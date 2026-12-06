# GoDetect v2.0

The 3D player is a real player now: sound, voice chat, review mode, nameplates,
overlays and clip recording, with a reworked Material UI and a proper release
pipeline.

## 3D player

- **Audio** — TF2 sounds and **voice chat** play through the Rust mixer and an
  Android `AudioTrack` (no cpal/oboe in the APK). Requires the sound VPKs in the
  imported assets. Latency is kept low by emptying the sample ring while paused.
- **Review mode** — “Review all detections” plays every hit in order: 4 s
  lead-in, 0.5× slow motion, 2 s tail, first person on the detected player, with
  a progress banner. Any play/pause, seek, marker tap or camera change stops it.
- **Overlays** — in-world nameplates (name, class, health text and bar, uber,
  active weapon; nearest 12, decluttered, auto-shrinking), kill feed and chat in
  black panels at the top corners. Nameplates follow the glow team filter.
- **Visuals sheet** — crosshair on/off, style and size (real on-screen size),
  glow outlines, ESP parts, voice chat, HUD parts, 60 fps cap, adaptive
  resolution; everything persisted.
- **Clips** — record the player with MediaProjection into an MP4 and share it.
- **Performance** — adaptive internal resolution (0.5–0.75) with a 60 fps cap
  enabled by default to avoid overheating; the recorder button, HUD and controls
  no longer fight for the bottom edge.
- **Stability** — fixed the texture corruption, the black gap after loading, the
  stale-native crash, the demo-copy truncation, and the POV choppiness caused by
  stepped snapshot positions (the camera is now smoothed).

## App

- Full Russian localisation for the assets and player UI, “детекты” wording.
- AMOLED theme, Material 3 settings rebuilt, gear menu with pick/run/settings.
- Demo card shows the map; values copy on long-press only.
- Player list: team, class, health, SteamID, copy and profile buttons.
- Landscape main screen scrolls; detections are reachable.
- Detection list is numbered with time, tick and de-duplicated names.

## Build

- All four ABIs: `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`
  (`rust/vendor/unrar-rs` patched for 32-bit `mode_t`).
- CI checks out `wombo14/tf2-demo-analyser` at `af86636`, applies
  `patches/tf2-demo-analyser-android.patch`, builds with NDK 28 and runs the unit
  tests.

## Known limits

- Ammo is not recorded in demos, so no ammo counter.
- Sound and voice need the TF2 sound VPKs imported.
- Clip recording asks for screen-capture permission each time (Android policy).
