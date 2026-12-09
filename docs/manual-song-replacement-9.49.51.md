# Manual replacement: native menu identity on 9.49.51

Base: `99e167b735c2bfe4566139eaf10622b75d9a042f`.
Inspected stock APK: version 9.49.51 / 94951240, SHA-256
`4c39bbf9fd40c1b7a6894e28d313100039730c1cd5a94eb06e922a713c215c5d`.

## Native source traced in the stock DEX

- `Ljda.e()` calls `Laamx.ab(Lanul)` before `TextView.setText`.
  For the service renderer `Lanuq`, `ab` reads `c:Lalpc` (protobuf field 1)
  and passes it to `Lacsq.k`. The menu binder displays supplied rich text;
  this path does not select a song/video label using a local enum or resource.
- Service action field 3 contains `QueueAddEndpoint` (163162354, `Laprl`).
  Its field 1 is `QueueTarget` (`Laprn`): video ID 1, playlist ID 2,
  and fallback command 4. The fallback can carry `WatchEndpoint` (48687757).
- `WatchEndpoint` (`Larym`) field 136656028 is `Laryl`; its field 136657325
  is `Laryk`. Field 2 is the MusicVideoType enum: its verifier `Laokx.i`
  dispatches to `Laoos.a(int)` (`isInRange` offset 0xb7).
  `Laoos` defines ATV=1, OMV=2, UGC=3. Only OMV/UGC are accepted.

## Change and limits

The menu reader now also reads this fallback type, which the base commit skipped.
It reads the opened playlist item's native ID and accepts an absent occurrence.
The row tap remains authoritative; a matching menu can supply an occurrence when
available, preserving the original native removal action. Conflicting sources
are rejected. Global storage remains keyed by source video ID. Queue mutation
still uses the strict occurrence reader. No hook, network request, polling,
cache, player-state fallback, or localized text comparison was added.

These are static schema and code-path findings. They do not establish which
optional fields the server supplies for the user's failing menu or prove that
the menu hook ran on that device. ART/device verification is unavailable here.
Speed & Pitch, Crossfade, PostGain, and source-preserving replacement code are
unchanged. No new MPP is published with this source-only change.

## Validation

- 17 targeted JVM tests passed: playlist occurrence/menu identity/display,
  native replacement, and independent global mappings (including A → B → C).
- `PlaybackSpeedMenuHookTest` passed against the stock APK above with
  Patcher 2.8.2: both renderers, public helper access, and List producer/register
  ordering after parameter cloning. This is a static hook regression test,
  not an ART verifier or an on-device menu test.
