<p align="center">
  <img src=".github/logo.png" alt="YoutubeRust Logo" width="112" />
</p>

<h1 align="center">YoutubeRust</h1>

<p align="center">
  <strong>A fast, ad-free Android YouTube client powered by a native Rust core.</strong><br/>
  Zero-lag WebView playback, Rust JNI AdBlock &amp; SponsorBlock, true screen-off background audio, native PiP, and smart fullscreen gestures.
</p>

<p align="center">
  <a href="https://github.com/sonnietran190586/youtuberust/releases/latest">
    <img src="https://img.shields.io/badge/Download-APK%20v1.1.0-F25C22?style=for-the-badge&logo=android&logoColor=white" alt="Download APK v1.1.0" />
  </a>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(arm64--v8a)-18181B?style=for-the-badge" alt="Android 8.0+ arm64-v8a" />
  <img src="https://img.shields.io/badge/Core-Rust%20%2B%20JNI-B7410E?style=for-the-badge&logo=rust&logoColor=white" alt="Rust + JNI" />
</p>

---

## Why YoutubeRust?

YoutubeRust pairs Android's lightweight WebView with a **native Rust engine (`source/rust-core`)** over JNI — keeping the official mobile YouTube experience responsive while stripping ads, tracking, and friction.

| Capability | What It Does |
| :--- | :--- |
| **Rust AdBlock + SponsorBlock** | Blocks ad requests at the network layer, prunes ad payloads in JS, and auto-skips SponsorBlock segments. Filter lists auto-update every **6 hours** in the background without slowing cold start. |
| **Background Play & Native PiP** | Keep listening with the screen off via a native `MediaSession` notification, or pop videos into hardware-accelerated Android Picture-in-Picture with preserved aspect ratio and rotation. |
| **Remembered Per-Video State & History** | Saves **watched position**, **playback speed**, and **rotation (`0°/90°/180°/270°`)** directly in Rust with a **30-day Watch History**, **Saved Videos** bookmarks, configurable startup screen, and a **Home Resume Bar**. |
| **Portrait, Startup & Fullscreen Ergonomics** | Instant native **Startup Skeleton** with auto-cached YouTube header, custom white `R` video loader, near-black/dark-grey bar cropping (including PiP), **Sleep Timer**, and swipe gestures for **brightness**, **volume**, and **speed**. |
| **Ambient Light & Picture Presets** | Subtle **Ambient Light** edge glow (battery-smart Save Mode) plus **Enhance (`Low / Medium / High`)** and **Vivid** video presets. |

---

## Download & Install

1. Open the [**Latest Release**](https://github.com/sonnietran190586/youtuberust/releases/latest) page on GitHub.
2. Download **`YoutubeRust-v1.1.0.apk`** (Android 8.0+ / `arm64-v8a`).
3. Tap the APK to install (enable **Install from unknown sources** if prompted).

---

## Repository Structure

```text
YoutubeRust/
├── source/
│   ├── rust-core/       # Native Rust library: uBlock/EasyList engine, updater, local_store, JNI bridge
│   └── android-app/     # Kotlin Android app: WebView host, PiP, MediaSession service, gestures, UI scripts
├── scripts/             # Build & verification scripts (verify.ps1)
└── README.md
```

---

## Build from Source

### Prerequisites
- **Android SDK** (API 26+) & **Android NDK**
- **Rust toolchain** + [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk) (if rebuilding `libyoutuberust_android_core.so`)
- **JDK 17+**

### Quick Build
```powershell
# Optional: rebuild native Rust library for arm64-v8a
cd source/rust-core
cargo ndk -t arm64-v8a -o ../android-app/app/src/main/jniLibs build --release

# Verify & build Debug APK
cd ../..
powershell -ExecutionPolicy Bypass -File scripts/verify.ps1 -Build
```

Output APK: `source/android-app/app/build/outputs/apk/debug/YoutubeRust-v1.1.0-debug.apk`
