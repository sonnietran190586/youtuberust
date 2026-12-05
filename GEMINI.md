# YoutubeRustAndroid — Project Rules (Layer 1)

## State Block
- active_kit: supermatt
- codeql: off
- project_name: YoutubeRustAndroid
- platform_scope: android-only (Rust JNI cdylib + Native Android WebView)
- description: Lightweight Android YouTube client powered by Rust adblock-rust + auto-updating uAssets, SponsorBlock, native zero-mirror PiP, background audio, touch Block Element, and mobile video rotation/portrait-locked fullscreen.
- updated_at: 2026-12-03
- handoff: docs/HANDOFF.md
- verify_script: scripts/verify.ps1
- active_task: docs/project-management/active-task.md
- decisions: docs/project-management/decisions.md
- adr: docs/design/adr/0001-rust-jni-android-webview-architecture.md

## Folder Map
- `source/rust-core/` — Rust `cdylib` (`youtuberust_android_core`) holding `adblock-rust`, `uAssets` updater, URL safety checks, and JNI exports.
- `source/android-app/` — Native Android Kotlin project (`com.youtuberust.android`) with WebView request interception, MediaSession background audio, native PiP, and injected JS UI/UX.
- `docs/` — Architecture Decision Records (`docs/design/adr/`), task tracking (`docs/project-management/`), and full project handoff (`docs/HANDOFF.md` — **read first**).
- `scripts/verify.ps1` — Project guardrail (JS syntax + Trusted Types `.innerHTML` ban + `RECEIVE_BOOT_COMPLETED` manifest check + optional `-Build`).
- `output/<YYYY-MM-DD_vX.Y.Z_slug>/` — Packaged `.apk` builds with mandatory `RELEASE_NOTE.md`.

## Security Invariants (Inherited from Hardened YoutubeRust)
1. **Strict origin allowlist**: only `youtube.com`, `youtu.be`, `youtube-nocookie.com`, and Google auth domains allowed inside the WebView; external links open in the system browser.
2. **In-app Rust interception**: `WebViewClient.shouldInterceptRequest` queries `adblock-rust` directly via JNI (no VPN/MITM TLS proxy).
3. **Trusted Types safe JS**: never use `.innerHTML` in injected scripts; construct DOM nodes via `createElement` / `createElementNS` / `textContent`.
4. **Zero telemetry/analytics injection**.
