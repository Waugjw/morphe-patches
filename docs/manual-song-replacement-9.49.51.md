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

## Review after 392323d78

- Missing menu playlist IDs inherit only the opened row's native playlist ID.
  Known watch/queue IDs are still checked against that row; no current-player ID
  or playback session is used to choose a menu source.
- An ephemeral 2048-entry source-token cache could lose A on eviction/reload.
  It is replaced by a small local unknown-proto marker on the exact menu:
  original entry A, original native type, displayed ID B. Native proto copies
  preserve this information without a cache, even when B is ATV/Official Audio.
- Destination actions are copied byte-for-byte from B's native menu, including
  opaque Share/Download/Like/playlist parameters. Only A's exact native removal
  action is retained. The queue-only fallback that left other media actions on A
  is removed. A selection without B's native menu cannot be saved or applied.
- Manual preview protection starts before opening B and lasts through metadata
  fetch/save. Keep Video, Auto Song Version and global rewriting yield while
  verification is pending. Already dispatched auto queue operations recheck the
  guard and undo their own insertion instead of removing the original item.
- Native shelf bindings retain their original row while disabled, so save,
  restore and toggle can rebind it. Previously applied fallback queue selections
  can restore A when disabled, using the existing exact-row mutation safeguards.
- Global storage remains keyed only by source ID; A→B and B→C remain independent.
  Occurrence is optional for opening a menu/saving, required for queue mutation.
- Info logs are limited to user menu creation/insertion, recognized pasted or
  submitted IDs, save/timeout and restore. No raw URL, polling or recurring log
  was added. Speed & Pitch hooks, Crossfade, PostGain and Spoof Streams are unchanged.

## Validation and device boundary

Target: supplied stock 9.49.51 arm64 APK above, Patcher 2.8.2 only.
31 targeted JVM cases passed; they cover missing playlist/occurrence, conflicting IDs, copied
A identity with B audio, byte-preserving native menu transfer, exact A removal,
duplicates, restore/rollback, repeated native rewriting and direct global maps.
The real-APK menu regression passed against 9.49.51: both native renderer hooks,
List register ordering and public helper access after parameter cloning.

DEX dataflow checks are separate from structural SDK verification; neither is
an ART/device execution test. This workspace has no usable Android runtime.
The phone must confirm actual menu hook invocation/optional server payloads,
each native media action on B, removal of the selected A duplicate, immediate
native/Litho refresh after save/restore/toggle, persisted state on relaunch,
shuffle/repeat and concurrent Keep Video/Auto Song Version during preview.
