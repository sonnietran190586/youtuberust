# Active Task — In-Place Player Resync on PiP Return & Shorts Tools Icon

- **Status:** **Done (user-confirmed fixed)** on **YoutubeRustAndroid v0.2.21** (`versionCode` 23).
- **Latest Verified APK:** `output/2026-12-06_v0.2.21_pip-return-reload/YoutubeRustAndroid-v0.2.21-debug.apk` (`SHA256`: `8E3ADC3374047EB7DB52EA54B96FCA96BF6EF0794DA701C4074C9AA5F71164EC`).
- **Handoff:** [docs/HANDOFF.md](../HANDOFF.md)

## 1. PiP Return Control Freeze — Root Cause & Final Fix

- **Root Cause:** During PiP entry/playback, `background_play.js` blocks YouTube's internal `video.pause()`, keeping `<video>` playing (`video.paused === false`) while YouTube's internal `#movie_player.getPlayerState()` drops to `2` (PAUSED). Returning from PiP restored `#player-control-overlay` in that desynced state. Double-tapping to seek +10s fixed it because `seekTo` forces `seeking -> seeked -> playing` and resyncs `#movie_player` back to `1` (PLAYING).
- **Solution (`v0.2.21` final):** Replaced the full-page `webView.reload()` workaround with in-place resync:
  - `MainActivity.kt` (`resyncPlayerAfterPipExit` flag on `onPictureInPictureModeChanged(false)`, dispatched `180ms` into `onResume()`).
  - `player_tools.js` (`window.__yrResyncPlayerAfterPipExit()`): forces `applyVideoAndContainerRotation()` + `resize`, performs an imperceptible `±0.05s` micro-seek through `mp.seekTo()` + `mp.playVideo()` while playing, and runs a `350ms` settle check if `mp.getPlayerState() !== 1`.
- **Verification:** `scripts/verify.ps1 -Build` passed (`VERIFY_ALL_PASSED`), live CDP confirmed `window.__yrNoReloadToken === 'alive'` (zero page reload) and `mp.getPlayerState() === 1` after PiP→app return, and the user confirmed on Vivo V2511 that the freeze is resolved.

## 2. Top-Right Tools Icon (`#__yr_info_button`) — Completed

- Replaced SVG with the user's `1024×1024` vector path (`22×22px`, `fill="currentColor"`, built with `createElementNS`).
- Fixed Shorts top-right placement in `app_ui.js` (`ensureUiStyles()` + `syncTopbarInfoButton()`): shifts Shorts' Search (`right: 88px !important`) and Shorts' `⋮` (`right: 40px !important`) so `#__yr_info_button` sits outermost on the far top-right (`[Search] [⋮] [Tools]`), matching Watch and Home identically.
