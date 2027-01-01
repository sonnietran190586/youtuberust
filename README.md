<p align="center">
  <img src=".github/logo.png" alt="YoutubeRust Logo" width="112" />
</p>

<h1 align="center">YoutubeRust</h1>

<p align="center">
  <strong>A fast, ad-free Android YouTube client powered by a native Rust core.</strong><br/>
  Watch and download from 1,000+ sites with yt-dlp, zero-lag WebView playback, Rust JNI AdBlock &amp; SponsorBlock, true screen-off background audio, native PiP, and smart fullscreen gestures.
</p>

<p align="center">
  <a href="https://github.com/sonnietran190586/youtuberust/releases/latest">
    <img src="https://img.shields.io/badge/Download-APK%20v1.2.0-F25C22?style=for-the-badge&logo=android&logoColor=white" alt="Download APK v1.2.0" />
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
| **Offline Downloads from 1,000+ Sites** | Save video or audio for offline viewing from more than **1,000 websites** supported by [yt-dlp](https://github.com/yt-dlp/yt-dlp). Share a link to YoutubeRust from another app, or use **Downloads** in the `R` menu. |
| **High Quality Player & Streaming** | Stream **YouTube, Facebook, Instagram and Threads** videos in a native fullscreen player with gestures, quality selection, equalizer and PiP. Some videos or sites require you to sign in. |
| **Saved Video Lists** | Group saved videos into your own lists by topic, **without downloading them**. |
| **Ambient Light & Picture Presets** | Subtle **Ambient Light** edge glow (battery-smart Save Mode) plus **Enhance (`Low / Medium / High`)** and **Vivid** video presets. |

---

## Download & Install

1. Open the [**Latest Release**](https://github.com/sonnietran190586/youtuberust/releases/latest) page on GitHub.
2. Download **`YoutubeRust-v1.2.0.apk`** (Android 8.0+ / `arm64-v8a`).
3. Tap the APK to install (enable **Install from unknown sources** if prompted).

---

## Good to Know

- **Streaming and downloads depend on yt-dlp.** When a site changes, they may stop working until yt-dlp is updated. Update it, or switch between its Stable, Nightly and Master channels, in **Settings → Check for updates**.
- **Sign-in:** some videos or sites only play after you sign in. Facebook, Instagram and Threads sign-in is in **Settings**.
- **Logs:** the app keeps error and playback logs for **30 days** to help find and fix bugs. They stay on your phone and are never sent automatically.
- **Privacy:** YoutubeRust does not collect user data.
- Download only content you have the right to save, and follow the terms of each site.

### Lưu ý (Tiếng Việt)

- **Tải về xem offline** từ hơn **1.000 trang web** được yt-dlp hỗ trợ.
- **Xem trực tuyến** video từ Facebook, Instagram, Threads. Một số video hay trang web phải đăng nhập mới xem được.
- **Tạo danh sách** các video đã lưu, không cần tải về.
- **Xem trực tuyến và tải về phụ thuộc vào yt-dlp.** Khi một trang web thay đổi, hai tính năng này có thể tạm hỏng cho tới khi yt-dlp được cập nhật. Cập nhật trong **Cài đặt → Kiểm tra cập nhật**.
- **Nhật ký:** app giữ nhật ký lỗi và phát video trong **30 ngày** để tiện theo dõi, sửa lỗi. Nhật ký nằm trong điện thoại, không tự gửi đi đâu.
- App **không thu thập dữ liệu người dùng**.

---

## Repository Structure

```text
YoutubeRust/
├── source/
│   ├── rust-core/       # Native Rust library: uBlock/EasyList engine, updater, local_store, JNI bridge
│   ├── ferro-core/      # Native Rust library: High Quality player (libmpv), audio effects, downloads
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

# Optional: rebuild the High Quality player library
cd ../ferro-core
cargo ndk -t arm64-v8a --platform 24 -o ../android-app/ferro/src/main/jniLibs build -p ferrodl_runtime --release

# Verify & build Debug APK
cd ../..
powershell -ExecutionPolicy Bypass -File scripts/verify.ps1 -Build
```

Output APK: `source/android-app/app/build/outputs/apk/debug/YoutubeRust-v1.2.0-debug.apk`

---

## License

YoutubeRust is released under the [GNU GPL v3.0](LICENSE). It builds on:

- [yt-dlp](https://github.com/yt-dlp/yt-dlp) and [youtubedl-android](https://github.com/yausername/youtubedl-android) with FFmpeg
- [mpv](https://github.com/mpv-player/mpv) through [libmpv-android](https://github.com/jarnedemeulemeester/libmpv-android)
- Audio effects and sample files based on [JamesDSP](https://github.com/james34602/JamesDSPManager) and [RootlessJamesDSP](https://github.com/timschneeb/RootlessJamesDSP)
- [adblock-rust](https://github.com/brave/adblock-rust) and [SponsorBlock](https://sponsor.ajay.app)
