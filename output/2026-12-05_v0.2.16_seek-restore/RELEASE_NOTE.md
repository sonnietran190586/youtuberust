# YoutubeRustAndroid v0.2.16

- Version code: 18
- Package: `com.youtuberust.android`
- APK: `YoutubeRustAndroid-v0.2.16-debug.apk`
- ABI: `arm64-v8a`
- SHA256: `B686D61A40F436997BE6EEF0E0D1CBE6B44AA1B99E92C4E1FDB93F7643F41616`

## Changes

- Restore saved video position after YouTube applies late metadata/seek events, including stale `t=` URL parameters.
- Keep saving video state suppressed until the restore correction is confirmed or expires, preventing the stale seek from overwriting the Rust-backed saved state.
- Preserve video position, playback rate, and rotation across reload/navigation independently of WebView cache.
- Includes the YoutubeRust top-bar tools menu, local report capture, menu dismissal, video layout, fullscreen controls, and popup-compatible touch behavior completed in the preceding v0.2.x builds.

## Verification

- `scripts/verify.ps1 -Build` succeeded.
- Installed on Vivo V2511; reload resumed at the saved position. The user confirmed playback no longer jumps back to the older URL position.
