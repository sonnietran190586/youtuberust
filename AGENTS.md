# Project instructions

## Tooling Pointers
- **Verify & Build APK:** `powershell -ExecutionPolicy Bypass -File scripts\verify.ps1 -Build` (JS syntax, Trusted Types CSP, Manifest/WebView security invariants, `cargo test`, Gradle `assembleDebug`).
- **Rust core tests:** `cargo test` inside `source\rust-core`.
- **Rust Android `.so`:** `cargo ndk -t arm64-v8a -o source\android-app\app\src\main\jniLibs build --release` inside `source\rust-core`.
- **ADB:** `C:\AndroidSDK\platform-tools\adb.exe` (not on default PATH).
- **1-Week Thermal & Battery Analysis:** `powershell -ExecutionPolicy Bypass -File scripts\analyze-thermal.ps1` (pulls `/sdcard/Android/data/com.youtuberust.android/files/telemetry/thermal_history.jsonl` from device and summarizes unplugged vs charging temps, activity breakdown, FX/Ambilight impact, `Δ°C/10 min`, and charge transitions).

## Supermatt project state
- Phase: complete
- Active item: v1.0.0 Security, uBlock/SponsorBlock, CPU/GPU/Battery Optimizations & 1-Week Thermal Telemetry
- Grill-me gate: resolved-not-needed
- Gate scope: Harden trust boundaries (5 security fixes), expand uBlock custom lists + SponsorBlock v2, eliminate thermal/battery hotspots, add zero-overhead `ThermalTelemetryLogger`, and apply `/retro` guardrails.
- Gate result: Implemented & verified 1-pass `feConvolveMatrix` + CSS `saturate/contrast`, demand-driven Ambilight `rAF`, `0.22×` WebGL canvas + cached uniforms, stopped post-10s bar-scan timer, RAM-cached + smart-flushed `video_state.json`, on-device `ThermalTelemetryLogger` (`thermal_history.jsonl`), `scripts/analyze-thermal.ps1`, and `/retro` checks in `verify.ps1` + `mod.rs`.
- Tickets: not needed
- Task status: complete
- Retro status: complete
- Next action: Check back in ~1 week (`2026-12-14`) — connect phone and run `scripts\analyze-thermal.ps1` to evaluate real-world thermal/battery/charging history.
- Last skills used: supermatt, retro, code-review, systematic-debugging, cloudflare-security-audit, swarm, android-mirror
