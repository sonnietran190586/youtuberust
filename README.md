<p align="center">
  <img src="docs/branding/logo-kit/youtuberust-app-icon-512.png" alt="YoutubeRust Logo" width="128" />
</p>

<h1 align="center">YoutubeRustAndroid</h1>

<p align="center">
  <strong>Android YouTube WebView client powered by a Rust core (`rust-core` via JNI) — AdBlock, SponsorBlock, native PiP, background playback, ambient light, and smart video controls.</strong>
</p>

<p align="center">
  <a href="https://github.com/sonnietran190586/youtuberust/releases/latest">
    <img src="https://img.shields.io/badge/Download-APK%20v1.0.0-F25C22?style=for-the-badge&logo=android&logoColor=white" alt="Download APK v1.0.0" />
  </a>
</p>

---

## Download & Install

1. Go to the [**Latest Release (Releases)**](https://github.com/sonnietran190586/youtuberust/releases/latest) page.
2. Download **`YoutubeRust-v1.0.0.apk`** (Android 8.0+ / `arm64-v8a`).
3. Open the downloaded `.apk` on your Android device and allow **Install from unknown sources** if prompted.

---

## Features

- **Rust Core Engine (`source/rust-core`)**
  - Written in Rust and bridged to Android via JNI (`jni_bridge.rs` / `RustBridge.kt`).
  - Persists video configuration and playback state in Rust (`local_store.rs`) — including per-video **rotation**, **watched timestamp/progress**, and **playback speed** — completely independent of WebView cache clearing.
- **WebView + AdBlock + SponsorBlock (6-Hour Auto-Update)**
  - Uses Android WebView (`BackgroundWebView.kt`) paired with Rust-managed AdBlock and SponsorBlock rules (`adblock/mod.rs`, `adblock/updater.rs`) that automatically refresh every **6 hours**.
- **Native Picture-in-Picture (PiP) & Background Playback**
  - Native Android PiP mode with proper aspect ratio & rotation handling, plus foreground `PlaybackService` (`MediaSession` controls for play/pause/seek and screen-off background playback).
- **Vertical Video Rotation Button**
  - Quick toggle (`0° / 90° / 180° / 270°`) for vertical videos uploaded sideways, plus automatic inline 3:4 portrait framing.
- **Automatic Black-Bar & Aspect-Ratio Detection**
  - Detects letterbox/pillarbox black bars and adjusts video sizing dynamically to maximize screen usage.
- **Video Picture Enhancer**
  - Built-in real-time visual presets including **Enhance** (`Low`, `Medium`, `High`) and **Vivid**.
- **Modern Player UI & Ambient Light (with Battery Save Mode)**
  - Redesigned mobile player overlay (`app_ui.js`, `player_tools.js`) and dynamic **Ambient Light** glow (`ambilight.js`) with an automatic **Save Mode** (uses static thumbnail lighting on battery and switches to realtime sampling while charging).
- **Fullscreen Touch Gestures**
  - Smooth swipe gestures in fullscreen (`FullscreenGestureFrameLayout.kt`) to adjust **screen brightness**, **media volume**, and **playback speed**.

---

## Project Structure

```text
YoutubeRustAndroid/
├── source/
│   ├── rust-core/          # Rust library: AdBlock/SponsorBlock updater, JNI bridge, local_store
│   └── android-app/        # Kotlin Android app (WebView, PiP, PlaybackService, Gestures, JS tools)
├── docs/
│   ├── branding/logo-kit/  # Official Obsidian (#18181B) + Rust Orange (#F25C22) logo kit & guidelines
│   ├── design/adr/         # Architecture Decision Records
│   ├── HANDOFF.md
│   └── project-management/
└── output/                 # Versioned APK builds & release notes
```

---

## Build Instructions

### Prerequisites
- Android SDK (API 26+) & NDK
- Rust toolchain + `cargo-ndk` (if rebuilding `rust-core` native `.so` libraries)
- JDK 17+

### Build Android Debug APK
```powershell
cd source/android-app
gradle :app:assembleDebug
```

The output APK will be generated at:
`source/android-app/app/build/outputs/apk/debug/app-debug.apk`

---

## Branding & Logo Kit

Full vector masters, monochrome/dark variants, web/PWA icons, and brand guidelines are located in [`docs/branding/logo-kit/`](docs/branding/logo-kit/BRAND_GUIDELINES.md).
