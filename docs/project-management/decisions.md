# Decisions — YoutubeRustAndroid

## 2026-12-02 — v0.1.0 MVP Architecture & UX Decisions
1. **Separate workspace `d:\App\YoutubeRustAndroid`:** Keeps Windows `v0.3.3` release untouched while sharing Rust adblock logic and `icon.svg`.
2. **Rust JNI `cdylib` + Native Android WebView:** Directly intercepts all WebView network requests via `shouldInterceptRequest` and allows native `enterPictureInPictureMode` + `MediaSession` foreground playback without Tauri mobile workarounds.
3. **No Ambilight on Android:** Dropped intentionally per user requirement to preserve battery and thermal budget on mobile.
4. **Zero-mirror PiP:** Native Android PiP scales the active `MainActivity` window while CSS `html.__yr-pip-mode` isolates `<video>` to 100vw x 100vh.
5. **Portrait-locked Fullscreen:** Entering fullscreen forces `SCREEN_ORIENTATION_PORTRAIT` regardless of system auto-rotate; horizontal videos show an explicit `"Toàn màn hình"` bar to enter landscape on demand.
6. **Bottom Bar default visibility:** Visible only on YouTube Settings/Account pages by default; global toggle (`alwaysShowBar`) persists via `SharedPreferences`.
