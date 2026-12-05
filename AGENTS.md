# Project instructions

## Supermatt project state
- Phase: complete
- Active item: none
- Grill-me gate: resolved-not-needed
- Gate scope: Player controls respond to taps; fullscreen buttons have visible circular backgrounds; pull-to-refresh is removed; video time, playback rate, and rotation persist before back, navigation, and reload; info menu closes when tapped outside and uses requested icon.
- Gate result: Requirements are concrete and acceptance can be verified on the device; no additional questions needed.
- Tickets: not needed (focused correction to v0.2.0)
- Task status: complete
- Retro status: complete
- Retro result: Report confirmed that YouTube's stale URL parameter `t=1279s` overwrote the Rust-saved position near 5800s. Added pending restore retries after metadata/seek events and prevented stale positions from being saved during restoration. Build v0.2.16 succeeded and was installed; the player was observed around 1:48 at the saved position, and the user confirmed reload now opens at the correct saved position instead of jumping backward.
- Next action: none
- Last skills used: supermatt, android-mirror, mattpocock-skills:diagnosing-bugs, mattpocock-skills:tdd
