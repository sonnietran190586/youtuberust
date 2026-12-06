# Project instructions

## Supermatt project state
- Phase: completed
- Active item: None (PiP return control freeze & Shorts tools icon resolved and user-verified on v0.2.21)
- Grill-me gate: resolved-not-needed
- Gate scope: Replace full-page reload on PiP return with in-place player/seek resync, update `#__yr_info_button` SVG icon, and align it outermost top-right on Shorts.
- Gate result: All changes implemented, verified via `scripts/verify.ps1 -Build` and Vivo V2511 testing, and user-confirmed fixed (`v0.2.21`, `SHA256: 8E3ADC3374047EB7DB52EA54B96FCA96BF6EF0794DA701C4074C9AA5F71164EC`).
- Tickets: not needed
- Task status: completed
- Retro status: not_due
- Retro result: Report confirmed that YouTube's stale URL parameter `t=1279s` overwrote the Rust-saved position near 5800s. Added pending restore retries after metadata/seek events and prevented stale positions from being saved during restoration. PiP return control desync was later diagnosed (`#movie_player` stuck at state `2` while `<video>` played) and resolved cleanly via in-place `±0.05s` micro-seek + `playVideo()` resync (`window.__yrResyncPlayerAfterPipExit()`).
- Next action: Ready for next user request (remember: after build/install, let user test manually on Vivo V2511 and inspect logs/DOM only if an issue occurs).
- Last skills used: supermatt, mattpocock-skills:grilling, android-mirror, mattpocock-skills:diagnosing-bugs, mattpocock-skills:tdd
