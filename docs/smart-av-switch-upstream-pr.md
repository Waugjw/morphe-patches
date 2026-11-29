# Draft upstream pull request

## Title

YouTube Music: improve Audio/Video switching and add optional background discovery

## Summary

- Keep the existing native Audio/Video pill. Preserve the selected recording pair within the current queue occurrence and return to the exact original item ID.
- Defer user switches across active Crossfade transitions with playback and queue validation. Use the native same-item switch to reveal an existing video's picture.
- Add opt-in background discovery for the current track, with an optional Wi-Fi restriction, a bounded result list, and an optional official-MV indicator. The main switch remains independent.
- Keep PLAYER authorization and verification, confirmed SQLite mappings, and speculative discovery separate. Preserve the existing request and response limits.

## Review map

- `AudioVideoPillHook.kt` identifies the native pill, access branch, and native mode helpers.
- `EnableAudioVideoSwitchPatch` and `AudioVideoSwitchPlayback` coordinate queue occurrence, native handoff, and position restoration.
- `AudioVideoSearch` and `AudioVideoSearchClient` handle discovery, ranking, and verification. `BackgroundAudioVideoSearch` owns speculative work and its RAM snapshot.
- `AudioVideoChoiceDialog` displays a discovery snapshot, and `SmartVideoCache` persists confirmed Audio–Video mappings.

## Validation

See the P9 section of [PROGRESS.md](../PROGRESS.md) for the exact JVM, APK and ART results. Device playback and network conditions require an Android device.

- With the main patch alone, repeat Audio A → Video B → Audio A and check the selected mode, actual media ID, position and pause state. Repeat from Video A in headphone mode with a substituted MV B.
- Reveal an existing video's picture with Crossfade on and off. During an active fade, test waiting, pause, and skipping to another queue item before the deferred switch runs.
- Exercise duplicate IDs, Shuffle, Repeat, Autoplay, Jam, Cast, and offline playback. Confirm the surrounding queue and selection remain intact.
- With the optional patch installed, exercise disabled, Wi-Fi-only, and enabled discovery. Try an unfinished search, an empty result, and one or more alternatives. Confirm that playback continues until selection, the official-MV indicator disappears when stale, and manual switching works on mobile data.

## Upstream integration

Review against current Morphe before submission. Keep the optional patch disabled by default and retain the existing supported YouTube Music version metadata. Consider splitting the review into native switch corrections and optional discovery while keeping their shared search API. P9 is the baseline for future reuse of discovery and verification. This proposal contains no playlist replacement feature.
