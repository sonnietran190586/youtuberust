# YoutubeRustAndroid — Project Handoff (`v0.2.21`)

> **Read this file first** before scanning `source/`. It records the current architecture, latest packaged version, build/verify toolchain, and known watch-outs as of **2026-12-06**.

## 1. Current Snapshot
- **Latest APK:** `output/2026-12-06_v0.2.21_pip-return-reload/YoutubeRustAndroid-v0.2.21-debug.apk`
  - **App version:** `0.2.21` (`versionCode` 23)
  - **ABI:** `arm64-v8a`
  - **SHA256:** `8E3ADC3374047EB7DB52EA54B96FCA96BF6EF0794DA701C4074C9AA5F71164EC`
  - **Release Notes:** [RELEASE_NOTE.md](../output/2026-12-06_v0.2.21_pip-return-reload/RELEASE_NOTE.md)
  - **Status:** Built, installed, and **user-verified on Vivo V2511** (in-place PiP return resync without page reload + Shorts outermost top-right tools button & new icon).
- **Verified Target Device:** Vivo V2511 (OriginOS / Android 16), wireless ADB/scrcpy (`10.160.238.116:5555`).
- **Google Account State:** User is signed in on `WebView` (`NEVER` run `adb shell pm clear com.youtuberust.android`).

---

## 2. Architecture & File Map

### Rust Core (`source/rust-core/`)
- `src/adblock/updater.rs`: 10 filter lists (`uBlockOrigin/uAssets`, `EasyList`, `EasyPrivacy`, `AdGuard`, etc.) compiled via `adblock-rust` (`cargo test`: 6 passed, 0 failed).
- `src/local_store.rs`: Local playback state keyed by YouTube video ID, atomic JSON persistence outside WebView cache, 30-day expiry, and oldest-first cleanup when over 10 MB. Stores manual diagnostic reports under app-private `filesDir/diagnostics/`.
- Compiled JNI library (`arm64-v8a`): `libyoutuberust_android_core.so` inside `source/android-app/app/src/main/jniLibs/arm64-v8a/` (intercepts ad requests via `WebViewClient.shouldInterceptRequest` without VPN/proxy).

### Native Android (`source/android-app/app/src/main/java/com/youtuberust/android/`)
- `AppLang.kt`: Shared i18n helper (`system` | `vi` | `en`, non-`vi` system defaults to `en`) reading `app_settings_json` from `youtuberust_prefs`; used by `MainActivity` (`getSystemLanguage()` bridge, PiP actions, share chooser, sleep admin prompt), `PlaybackService`, and `YouTubeNotificationPoller`.
- `MainActivity.kt`:
  - `volumeControlStream = AudioManager.STREAM_MUSIC`.
  - `BackgroundWebView` is hosted by the activity layout. The former pull-to-refresh layer has been removed so YouTube popups can receive vertical swipes.
  - The info-menu reload action calls `saveVideoStateThen`, clears WebView cache, then reloads with no-cache headers.
  - PiP diagnostics record entry request/result, Android PiP callbacks, activity pause/resume/stop, window focus, WebView visibility/attachment/focus/size, and WebView renderer loss in the native event ring buffer. On exiting PiP, `onPictureInPictureModeChanged(false)` sets `resyncPlayerAfterPipExit`, and `onResume()` waits `180ms` then calls `window.__yrResyncPlayerAfterPipExit()` to resync `#movie_player` in-place without reloading the page.
  - `FullscreenGestureFrameLayout` (`customView` fullscreen container, portrait-locked on entry; flips to `SCREEN_ORIENTATION_SENSOR_LANDSCAPE` only when user taps `"Toàn màn hình"`).
  - `syncKeepScreenOn()` (`FLAG_KEEP_SCREEN_ON` when `isVideoPlaying && isActivityResumed && !isInPictureInPictureMode`).
  - `triggerPauseToBackgroundPlay()` guarded by `isActivityResumed && pm?.isInteractive == true`; `suppressAutoPipOnce` suppresses auto-PiP when opening `Intent.createChooser` for native share.
  - `YouTubeNotificationJobService.syncSchedule(...)`.
  - `AndroidJsBridge`: existing settings/player methods plus `saveVideoState`, `loadVideoState`, `saveDiagnosticReport`, and `getNativeDiagnosticEvents` for local reports.
- `BackgroundWebView.kt`: `defStyleAttr = android.R.attr.webViewStyle`, visibility spoof (`View.VISIBLE` in `onWindowVisibilityChanged` and `onVisibilityChanged`) for background playback.
- `PlaybackService.kt`: Foreground `mediaPlayback` service + `MediaSessionCompat` + debounced updates + explicit `ACTION_PIP_PLAY` / `ACTION_PIP_PAUSE` controls.
- `FullscreenGestureFrameLayout.kt`:
  - Left vertical = brightness, Right vertical = `adjustStreamVolume(STREAM_MUSIC, ..., FLAG_SHOW_UI)` + 250ms `ADJUST_SAME` keepalive, Top-half horizontal = playback speed (step `0.05x`, range `0.25x–3.00x`).
  - **Zero-lag GPU HUD:** `hudTrackFill.scaleX` (`0.02f..1f`) avoids layout/measure thrashing during drags; `positionHudPill()` floats `14dp` above video top in portrait fullscreen (`videoTopPx - pillH - 14dp`) and clears `displayCutout.safeInsetTop` (`maxOf(cutoutTop, 28dp) + 14dp`) in landscape fullscreen.
  - **Speed swipe sync:** `onSpeedChange` updates live playback rate (`commit = false`); `finishGesture()` fires `onSpeedCommit` (`commit = true`) to persist `sessionStorage['yt-player-playback-rate']` and sync `movie_player.setPlaybackRate(r)` so YouTube's gear menu matches.
- Reload is available from the top-bar YoutubeRust tools menu. It saves the current video state before clearing WebView cache and reloading; there is no pull-to-refresh touch layer.
- `SleepAdminReceiver.kt` (+ `res/xml/device_admin_sleep.xml`): Optional Device Admin lock screen on sleep timer / 1-min pause-to-bg.
- `YouTubeNotificationPoller.kt` & `YouTubeNotificationJobService.kt`: 15-min `JobScheduler` (`RECEIVE_BOOT_COMPLETED` in `AndroidManifest.xml`); queries InnerTube `notification/get_notification_menu` with `clientName = "WEB"`, `SAPISIDHASH`, `hl`/`gl`; renders circular channel avatar (`LargeIcon`), 16:9 video thumbnail (`BigPictureStyle`, `BigTextStyle` fallback), and `"Mở video"` action button.

### Injected WebView JS (`source/android-app/app/src/main/assets/scripts/`)
> **Strict CSP Rule:** YouTube enforces Trusted Types (`innerHTML` throws). Always use `createElement` / `createElementNS` / `textContent`.

1. `background_play.js`: Visibility/focus spoofing, `HTMLMediaElement.prototype.pause` guard (`__yrUserWantsPlay` / `__yrAllowPauseUntil`), `__yrSetBackgroundState` (cancels pause-to-bg timer on background).
2. `adblock_cleaner.js`: Mobile ad DOM & JSON (`adPlacements`/`playerAds`/`adSlots`) cleanup.
3. `sponsorblock.js`: All 9 SponsorBlock categories.
4. `ambilight.js` (injected before `player_tools.js` & `app_ui.js`):
   - **Module A — Strict Desktop-Rule 10s-Lock Black-Bar Detector:** Ported from `bar-detection-worker.js` (`getAverageColor` outlier-trimmed border + strict pure-black gate `R+G+B <= 18, maxDiff <= 4` + 5-scanline 2D step-edge `getCertainty >= 0.65` + symmetry `<= 4%` + mode-voting cluster `groupBy = 0.7%`). Runs on a `1000ms` timer (off `rAF`) ONLY during the first `10s` of active playback per video, then hard-locks (`locked: true`) and shrinks its 2D canvas to `1×1` — zero mid-video dark-scene jumps, zero end-of-video shrink, zero 4K CPU/GPU overhead. Controlled by single `autoCropBlackBars` toggle (default `true`) in `Trình phát & Cử chỉ`.
   - **Module B — Fullscreen-Only Multi-Layer WebGL2 Ambilight (Zero CPU Readback in rAF):** Desktop-faithful 4-stage GPU pipeline (`FS_BLEND` with bar UV crop + temporal blend/flicker/HSV vibrance -> `FS_PROJECT` concentric outward `multiTexture()` rings -> 3 cascading H+V `FS_BLUR` Gaussian passes -> `FS_SHADOW_OUT` `ProjectorShadow` easing curve `16 / (curve * 0.64)` with smoothstep knee + OLED-safe debanding). Hides `#player-cinematics-container` and mounts `#__yr_al_canvas` at `z-index: -1` inside `#player-container-id` (`z-index: 4`). Supports Save Mode (`!AndroidBridge.isDeviceCharging()`).
5. `player_tools.js`:
   - **Dynamic True-Aspect Framing (All Ratios) & Watch End-Blur:** Applies locked `window.__yrBarState` (`contentW/contentH`) across every continuous aspect ratio on `/watch`: taller than `16:9` (`html.__yr-inline-portrait`, full-width up to `3/4` screen height `--yr-box-h`), wider than `16:9` (`html.__yr-watch-ultrawide`, shrinks `#player-container-id` + `.player-placeholder` to exact `max(140, boxW * aspect)` e.g. `441×184` for `2.40:1`, keeping sticky scroll & zero top/bottom black bars), and standard `16:9` (`html.__yr-watch-landscape`). Clips `#player-thumbnail-overlay` / `.ytp-cued-thumbnail-overlay` to the video frame in Fullscreen, and applies `html.__yr-watch-ended` (`blur(18px) brightness(0.55); transform: scale(1.08)`) when a video ends on `/watch`.
   - **New UI Player (`html.__yr-fs-new-ui`):** Insets Fullscreen video by `1.5%` per side (`97%` width, proportional height), `12px` rounded corners, customizable soft black drop shadow (`--yr-shadow-size`, `--yr-shadow-opacity`).
   - **Inline controls & Fullscreen:** `[AL]` and `[Moon]` (`#__yr_sleep_btn`) strictly gated on `Boolean(document.fullscreenElement)` and synced synchronously on `fullscreenchange`; `#__yr_sleep_btn` mounts ONLY inside `.player-controls-top` with `visibility: inherit; pointer-events: inherit;` so it fades/hides in exact lockstep with `[CC]` & `[Gear]`; landscape fullscreen switch joins the control row immediately left of `[AL]` at `44px`, while portrait keeps it below the video. Also hides topbar `"Mở ứng dụng"`/`"Open App"` button (`html.__yr-hide-open-app .__yr-open-app-btn`, default ON) without touching Search/Menu, and exposes `window.__yrRefreshPlayerI18n()`.
   - **Speed sync & Timers:** `window.__yrSetPlaybackRate(rate, commit)` updates `video.playbackRate`, `mp.setPlaybackRate(r)`, and (on `commit`) `sessionStorage['yt-player-playback-rate']` + `120ms` re-sync; 15s auto-hide controls (paused while Settings/Sleep sheet open) + 1-min pause-to-bg-play (foreground-only).
   - **Filters & Quality:** 5 GPU SVG filters (`enhance_low`, `enhance_med`, `enhance_high`, `vivid`, `sharpen`) + Smart Quality (`auto` stall-fallback vs `highest`) per `wifi`/`mobile`.
   - **Notifications & Universal Share:** `ytcfg.get('INNERTUBE_API_KEY')` sync to native poller; capture-phase `click` + `navigator.share`/`canShare` interceptor + 3-dot card menu context (`lastCardShareCtx`) calling `AndroidBridge.shareText(title, cleanYouTubeShareUrl(url))` (strips `si`/`pp`/`feature`/`app`/`embeds_referring_euri`, normalizes to `youtu.be/<id>` or `youtube.com/shorts/<id>`), toggleable via `nativeShareSheet` (`window.__yrNativeShareEnabled`) vs YouTube Web Share.
6. `app_ui.js`: Top-right tools button (`#__yr_info_button`, using the custom `1024×1024` vector icon at `22×22px` with `fill="currentColor"` via `createElementNS`) opening the 4-item dropdown (`Chặn phần tử`, `Báo lỗi`, `Tải lại trang`, `Tùy chỉnh ứng dụng`), plus the bottom pill **`Tùy chỉnh YoutubeRust`** / **`Customize YoutubeRust`** strictly on YouTube Settings pages. On Shorts (`ytm-mobile-topbar-renderer.shorts-topbar` / `body.page-shorts`), `#__yr_ui_css` shifts `.mobile-topbar-header-content` (`right: 88px !important`) and `.reel-player-overlay-top-bar` (`right: 40px !important`) so `#__yr_info_button` sits outermost on the far top-right (`[Search] [⋮] [Tools]`), matching Watch. Manual reports save a sanitized DOM, user note, media/buffer timeline, errors, long tasks, tap targets, network/visibility/fullscreen, and native activity/navigation breadcrumbs locally; no upload, stream URLs, cookies, or auth headers. PiP lifecycle events include JS focus/visibility and video/control geometry/style snapshots. `media:progress` is throttled to once per 15 seconds so lifecycle and error events remain in the bounded buffer.
7. Video resume & PiP return resync (`player_tools.js`): saves position, playback rate, and rotation about every 5 seconds, on rotation changes, page hide, and video navigation into `rust-core` `local_store.rs` (`video_state.json`). `pendingVideoStateRestore` prevents stale URL `t=` params from overwriting saved positions. For PiP→app return without page reload, `window.__yrResyncPlayerAfterPipExit()` dispatches `resize` + imperceptible `±0.05s` micro-seek via `mp.seekTo()` and `mp.playVideo()` (with a `350ms` settle check if `mp.getPlayerState() !== 1`) so YouTube's `#movie_player` state machine resyncs cleanly from `2` back to `1`.

---

## 3. Build, Verify & Device Testing Commands

- **Project Guardrail (JS syntax + Trusted Types + Manifest check, optional `-Build`):**
  ```powershell
  powershell -ExecutionPolicy Bypass -File d:\App\YoutubeRustAndroid\scripts\verify.ps1
  powershell -ExecutionPolicy Bypass -File d:\App\YoutubeRustAndroid\scripts\verify.ps1 -Build
  ```
- **Cached Gradle 8.14.4 Build:**
  ```powershell
  Set-Location "d:\App\YoutubeRustAndroid\source\android-app"
  & "C:\Users\ACER\.gradle\wrapper\dists\gradle-8.14.4-bin\92wwslzcyst3phie3o264zltu\gradle.bat" assembleDebug --no-daemon --max-workers=1
  ```
- **Install & Mirror via `AndroidMirror`:**
  ```powershell
  C:\nvm4w\nodejs\node.exe d:\App\AndroidMirror\code\dist\src\cli\index.js connect 10.160.238.116:5555
  C:\nvm4w\nodejs\node.exe d:\App\AndroidMirror\code\dist\src\cli\index.js install "d:\App\YoutubeRustAndroid\output\2026-12-06_v0.2.21_pip-return-reload\YoutubeRustAndroid-v0.2.21-debug.apk" -s 10.160.238.116:5555 --launch
  C:\nvm4w\nodejs\node.exe d:\App\AndroidMirror\code\dist\src\cli\index.js mirror --detached
  ```

- **User Testing Workflow:** After building and installing an updated APK onto Vivo V2511 (`NEVER` run `adb shell pm clear`), notify the user right away so they can test interactions manually on-device. Inspect device logs or live DOM via CDP only when diagnosing a reported issue.

---

## 4. Known Watch-outs / Next Backlog
1. **`PlaybackService.updateState` background start guard:** At `02:34` during an `am start` while screen was locked, `logcat` recorded one `ForegroundServiceStartNotAllowedException` from `PlaybackService.kt:64`. Wrapping `ContextCompat.startForegroundService(...)` in `runCatching` (or gating on foreground/PiP) will prevent that edge-case exception.
2. **Release signing:** Current deliverable is `assembleDebug` (`app-debug.apk`). Add a release keystore in `build.gradle.kts` when ready to ship signed release APKs.
