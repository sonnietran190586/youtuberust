# ADR 0001: Rust `cdylib` (JNI) + Native Android WebView Architecture

- **Status:** Accepted
- **Date:** 2026-12-02
- **Context:** Porting `YoutubeRust` (`d:\App\YoutubeRust`) from Windows-only Tauri/WebView2 to Android while keeping ad-blocking core in Rust, removing Ambilight (battery/GPU heavy on mobile), adding zero-mirror native Android PiP, background playback, portrait-locked fullscreen, and a touch-friendly Block Element bar.

## Decision
1. **Rust Core (`source/rust-core`, `cdylib` + `rlib`):**
   - Retains `adblock-rust` (`0.13`) + `reqwest` (`rustls-tls`, no OpenSSL) + `tokio` updater for the 7 uAssets/EasyList/EasyPrivacy lists.
   - Exposes a thin `jni` (`0.21`) bridge (`com.youtuberust.android.RustBridge`) compiled for `arm64-v8a` via `cargo-ndk`.
   - Adds per-list toggle (`lists_config.json`) and global on/off toggle (`set_enabled`).
2. **Native Android Shell (`source/android-app`):**
   - Uses Android `WebView` directly in `MainActivity` so `WebViewClient.shouldInterceptRequest` synchronously queries `RustBridge.nativeShouldBlockUrl` on every request without needing a local proxy or VPN.
   - Uses `BackgroundWebView` + `PlaybackService` (`foregroundServiceType="mediaPlayback"`, `MediaSessionCompat`) + JS Page Visibility shim for uninterrupted background/screen-off audio.
   - Uses native `enterPictureInPictureMode` (`PictureInPictureParams` + Play/Pause `RemoteAction`) paired with CSS class `html.__yr-pip-mode` hiding chrome around `<video>` — single hardware decoder stream, zero mirroring/canvas duplication.
   - Locks `SCREEN_ORIENTATION_PORTRAIT` on fullscreen entry (`onShowCustomView`) and exposes an explicit `"Toàn màn hình"` bar for horizontal videos.
   - Injects `/impeccable`-crafted Bottom Bar, Touch Element Picker with ancestor range slider, and App Settings Bottom Sheet (`app_ui.js`).

## Consequences
- No `Tauri` Android scaffold overhead or WebView interception blind spots; `shouldInterceptRequest` has 100% subresource coverage on Android.
- Core Rust adblock logic remains unit-testable on the host with `cargo test`.
