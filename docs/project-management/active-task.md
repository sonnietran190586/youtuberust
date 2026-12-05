# Completed Work — YoutubeRustAndroid v0.2.16

- **Status:** Complete; app is temporarily stable on the user's Vivo V2511.
- **Final-for-now build:** `output/2026-12-05_v0.2.16_seek-restore/YoutubeRustAndroid-v0.2.16-debug.apk` (versionCode 18).
- **Handoff:** [docs/HANDOFF.md](../HANDOFF.md)
- **Release note:** [v0.2.16 RELEASE_NOTE.md](../../output/2026-12-05_v0.2.16_seek-restore/RELEASE_NOTE.md)

## Completed scope

- YoutubeRust tools menu in the YouTube top bar: block element, local diagnostics report, reload page, and app settings. The existing YouTube Settings customization bar remains.
- Requested tool icon and outside-tap dismissal for the menu.
- New fullscreen UI video inset reduced to 1.5% per side; landscape fullscreen controls grouped with consistent circular backgrounds; portrait layout remains below the video.
- Removed the pull-to-refresh touch layer so YouTube popups can receive swipes; reload remains available in the tools menu.
- Playback state (position, rate, rotation) persists in Rust app-private storage independently of WebView cache and is saved before navigation/reload.
- Fixed late YouTube seek overwriting the restored position. The diagnostic report showed saved position near 5800s while URL `t=1279s` was applied after restore. Restore retries after metadata/seek events and suppresses state writes while correction is pending.

## Verification

- `scripts/verify.ps1 -Build` passed for v0.2.16; APK SHA256: `B686D61A40F436997BE6EEF0E0D1CBE6B44AA1B99E92C4E1FDB93F7643F41616`.
- Installed on Vivo V2511. The player returned to the saved position after reload; the user confirmed it no longer jumps back to the older URL position.
- Temporary captures, old APK versions, and build caches have been removed; `output/` retains only the v0.2.16 APK and its release note.

## Remaining watch-out

- Intermittent Play/Pause control stalls were observed to recover without a source change. The root cause is still unconfirmed; the local report flow now records DOM, media events, UI inputs, JavaScript errors, long tasks, and native lifecycle/navigation events to help diagnose a future occurrence.
