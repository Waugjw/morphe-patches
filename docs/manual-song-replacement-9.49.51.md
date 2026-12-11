# Manual replacement: native menu identity on 9.49.51

## Replacement editor UI — based on 33c4bea16

The editor and playback confirmation now use Morphe's existing themed
CustomDialog, ThemeUtils colors and shared buttons/input. The immutable native
row supplies the original title along with A's ID; a small local menu field
carries the title to the existing bounded action records. No title is obtained
from the currently playing song or from a network request.

A's name and copyable ID stay above the replacement field. Pasted supported
YouTube/YouTube Music URLs normalize immediately to an 11-character ID; direct
IDs work too. One validation helper is used on input and confirmation to reject
invalid IDs, A and the current B. The same menu action changes its label when a
mapping exists; edit pre-fills B and exposes Restore original. Saving C still
uses source A, and restoring only removes A's global mapping.

The existing playback/metadata verification exposes completion through a weak
UI callback. While pending, the editor shows progress and disables edit/save/
restore, retaining Cancel and the existing timeout. Failure restores editable
controls. Successful persistence and native row/queue updates occur before an
optional 180 ms closing fade; system-disabled animations are respected. No
additional hooks, polling, UI-only requests or Audio/Video integration are added.
Speed/Pitch, Crossfade, PostGain and Spoof Streams code remains untouched.

JVM coverage includes direct IDs, URL normalization, invalid/duplicate input,
original-title provenance with B displayed, and A→B edited to A→C while B's own
mapping remains independent. Device checks must still cover actual theme,
keyboard/layout, clipboard, loading/cancellation and the success transition;
this workspace cannot run Android/ART.

## Current behavior — native row/page context, after d31513c4

The phone log confirmed that d31513c4 opened the editor with `entry=null` even
though the menu header identified a song. The previous menu payload alone did
not supply the source playlist. An unconditional editor button also exposed
unrelated menus. Recognition now starts before the native command resolver.

On stock 9.49.51, `Ladno.c` puts the actual clicked `Ladgz` row into
`com.google.android.libraries.youtube.innertube.endpoint.tag`; `Laenp.K` obtains
that row from the native list adapter. The command also contains its sender
View. Its ancestry is matched to the current `Lgko` BrowseFragment root, then
`Lhcs.b()` reads the live native browse ID. Only a `VL` playlist page and a
single-song row qualify. Home/search/player/whole-playlist menus do not receive
the local page-scope marker needed to create the replacement action. A cached
menu's scope is stripped and recomputed for each command.

The row's immutable source proto `Ladgz.a` supplies A's WatchEndpoint. A small
native bridge uses the existing raw element-parser clone, bypassing replacement
hooks; it does not consult the current player, previous menu, or remove action.
The same menu's stateless like-button header ID must match A or the currently
rendered B in that exact row. Missing playlist IDs inherit only the live page's
playlist. All song types are accepted, including Official Audio and read-only
playlists. Global saving requires A and B IDs, not an occurrence. A native remove
action may optionally enrich a known A with its occurrence; exact queue changes
still require strict occurrence identity. Distinct occurrences of the same song
do not prevent global mapping, while conflicting song identities are rejected.

After save/restore/toggle, the existing refresh path re-renders the bound native
row from its immutable original proto, preserving A and its position while
applying B's title, artwork, artist, duration, primary playback command and native
menu. The native render cache is disposed and the existing RecyclerView adapter
is notified only if bytes changed. Only the rendered byte-buffer field loses
`final`; the original proto stays final. Weak row/page/view references retain no
payload or previous-menu ID. Existing local source markers prevent A→B→C.

The action remains directly after Add to Queue. Native B actions and exact A
removal continue to use existing logic. Speed & Pitch, Crossfade, PostGain,
Spoof Streams, preview guards and mapping storage are unchanged. No network
query, polling, SQLite, content-type gate or large cache was added. Logs are
limited to menu/confirmation events and triggered UI updates.

Validation targets only the supplied 9.49.51 arm64 APK with Patcher 2.8.2.
The targeted JVM suite covers readonly/page scoping, missing occurrence,
ambiguous IDs, repeated occurrences, all-type identity, five displayed fields,
native B playback, source A preservation and independent A→B/B→C mappings.
The real-APK regression also checks the native bridges, final-field handling
and both shared speed/manual menu register producers. SDK DEX verification and
static register analysis are recorded in the accompanying artifact report.
This workspace cannot execute Android/ART. Actual native command context,
readonly menus, immediate UI updates and native B actions still need phone
confirmation; static inspection is not evidence of successful device behavior.

## Historical implementation notes (superseded where noted)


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

## Header identity follow-up after 8184b3cd4

The device log establishes that the menu hook ran and failed to identify an entry;
SongMenuFilter subsequently identified U2do6ndKTDs. It does not expose the complete
menu payload or establish which optional endpoint fields were absent.

Reuse SongMenuFilter.findLikeButtonVideoId as a public stateless reader on the
bytes of the exact supplied menu. Do not use getMenuVideoId, page/last-menu state,
VideoInformation.getVideoId or a new cache. For a menu without the local source
marker, combine this ID with the same menu's native playlist/remove occurrence
when a remove action omits videoId (field 17). Preserve conflict rejection. The
original strict queue reader is unchanged. A local A→B marker still supplies A's
identity/type, with the header checked against its displayed B.

Stock 9.49.51 schema: playlist edit endpoint 60666189 is Lapik, with playlist ID
field 1 and repeated Lapij actions field 2. The action has string fields 3 and 17
and enum field 6; these fields are optional. Occurrence-only remove actions are
recognized by exact playlist/occurrence when preserving the original removal.
Video eligibility still comes from the existing matching native WatchEndpoint
MusicVideoType reader, never from the like button or text.

Five isolated JVM cases passed before building: the old entry-null shape, stale
last-menu/current-player IDs, missing context and Official Audio, conflicting
IDs/occurrences, and an A→B audio source marker. These are synthetic native-field
fixtures, not a captured payload from this device. No new native hook or other
feature change was introduced. The menu log now also reports headerId. If it is
null while the later SongMenuFilter log has an ID, the header is unavailable at
this hook stage; this fallback must not guess an ID or playlist/type in that case.

## Plain queue items, queue taps and display batches — after a11e753f4

Stock 9.49.51 uses both `hyk(J, apju, Z)` plain items and `hym(J, apkb,
 hcq)` counterpart wrappers. The old payload bridge selected only fields of
`apkb`, so `hyk` failed `instanceof PlaylistReplacement.Row` and scan skipped
it before attempting a native switch. Both implementations now expose their
original constructor payload; neither playback identity nor WatchNext is rewritten.

Up Next watch commands also carry `params`. The playlist-page tap heuristic is
unchanged. Manual queue taps additionally require exactly one matching native
playlist/occurrence/video tuple and the actual queue video ID. Duplicate IDs with
different occurrences remain valid; absent or ambiguous occurrences cannot arm a
switch. A single debug line records the accepted tap and its origin.

Native renderer writes (`hyk` constructor/update and `hym.z/w`) prepare a display
copy for every newly materialized mapped item, including continuation batches.
The UI binder consumes this cached copy. Only title, short/long byline, artwork
and duration change; the actual native queue item and its selection command stay
untouched until the existing native replacement transaction switches playback.
The cache lives on the native item, with no global holder list, listener, scroll
scan or metadata request. There is no four-item display limit. Mapping revision,
enabled state and native renderer identity invalidate the copy when needed.

Validation: 2,711 music JVM tests pass, including resolver → session → native
queue/player selection with plain/wrapped rows and playlist/queue commands,
ambiguous occurrences, 25-item display batches and 10-item continuation,
restore/toggle and independent mappings. The APK-backed hook regression passes
on stock 9.49.51. An additional check of 28 captured native queue renderers
confirms all five target metadata fields and byte-identical source watch
commands/IDs/occurrences. These checks do not replace Android/ART device testing.

## Manual insertion receipts and mapped Audio/Video pairs — based on 2f2e09f8a

Manual enqueue now retains one outstanding receipt across its bounded wait. A
failed wait does not authorize another enqueue. Existing native queue/player
events reconcile the full item identity snapshot, including insertions arriving
at a different index after Next. Rollback removes only the proven added item;
if that item is playing, cleanup waits, or completes replacement only when B
lands in A's exact original slot. Removal has its own expected snapshot: a void
native remove call alone does not settle the receipt. A lane change discards the
old receipt. Ambiguous changes keep the receipt pending instead of guessing a
row or sending another B. There is no new polling, listener, timeout increase or
unbounded retry. Failed attempts no longer permanently consume `attempted`, and
a pending upcoming occurrence can still be replaced after it becomes current.

Manual A/V pairing reads the same row's native watch config and persisted target
renderer. Stock 9.49.51 `aoos.<clinit>` confirms ATV=1, OMV=2 and UGC=3. Only a
proven video A → ATV B gets a manual pair; two videos do not. The existing switch
handler chooses this pair before network/picker lookup and uses the existing
native queue replacement and PlaybackTransfer. The pair is scoped to native
row/lane identity, retains the source occurrence across both directions and is
invalidated by a changed target mapping. Viewing A explicitly does not change
the mapping and is protected from manual scan/automatic version selection.
Pill state is published only when player ID and selected native queue item agree.
Known manual pairs skip background version search; Crossfade restrictions stay.

The existing transfer captures position, transport revision and MediaSession
state before dispatch. It restores only after the target is confirmed, with the
existing seek bounds/deadline and user-command cancellation. Two small pure
calculations were extracted without changing those bounds or timings so the JVM
suite can check duration clamp and pause/play decisions. Guard tests run the
production restore method with an intervening command or selection change.
Actual Android MediaSession seek/play/pause effects still need device testing.

Validation before packaging: 2,723 music JVM tests pass; no failures/skips. New
cases cover late insertion, repeated retry requests, changed insertion position,
selected late B, deferred cleanup, asynchronous removal receipt, rapid Next,
six A/B native switches preserving occurrence and mapping, Video→Video exclusion,
position bounds and transport revision. APK-backed menu/bridge regression remains
part of the final build. No Android/ART instance is available in this workspace.

The duration clamp now leaves 501 ms before the target's end: VideoInformation
uses <=500 ms to mean skip-to-end. This fixes the boundary when B is shorter
than A, without increasing the seek timeout. Native completion records source
identity before its worker acknowledges success; duplicate acknowledgements are
idempotent and cannot replace A's occurrence with B's fresh endpoint.

Final artifact validation: stock package 9.49.51 (94951240), arm64-v8a,
SHA-256 4c39bbf9fd40c1b7a6894e28d313100039730c1cd5a94eb06e922a713c215c5d.
Patcher 2.8.2 applied 68 patches; 11 DEX files passed dexdump/D8 and cross-DEX
hierarchy validation, followed by Android SDK APK/signature checks. Static
register/access analysis covered 881 methods and 506 field writes, including the
menu VerifyError regression. The final DEX contains the 501-ms clamp in
EnableAudioVideoSwitchPatch.playbackSeekTarget, not just the JVM test output.
These are build/static checks, not an ART execution claim.

## Native preload and durable source identity — based on c286ca91e

The actual payload is prepared before native hyk/hym construction and native
payload updates. For an exact playlist entry with validated saved metadata, the
native renderer and its playback command become B together. A wrapper keeps its
native identity/position but replaces its main renderer and stale counterparts;
B's endpoint stays standalone, never B plus A's playlist/occurrence endpoint.
Ordinary prepared items therefore require no enqueue/move/remove transaction.
The existing insertion receipts and playback transfer remain for explicit A/V
switches and legacy items that were already materialized.

A private protobuf field on the native payload carries the original payload A,
exact playlist/occurrence and the chosen target/temporary Video state. Native
Lgnt persistence copies the whole payload; Lgkd restoration recreates the list in
its saved order. The preparation hook does not change the native UID argument,
queue index, saved position, shuffle state or list membership. An already
prepared B returns its existing payload rather than inserting B again. Restoring
or disabling the mapping can reconstruct the original payload without a metadata
request. The saved original is bounded to 64 KiB; oversized input is left intact
by the preparation hook. Parsed provenance is cached on the immutable native
protobuf itself, and is collected with that native data.

A/V resolves the exact source from this payload after RAM choices are gone,
including different sources targeting the same B. It does not reverse-search
mapping values. Temporary viewing of A survives serialization; updating A's
mapped target retains that Video choice. Unmarked standalone B cached by older
releases cannot safely reveal its lost source/occurrence; it is left untouched
until native playlist context supplies the original entry again.

The supplied ANR stack proves main holds ibs and waits for abrm; thread 22's stack
is unavailable. The old patch snapshot used Labri.o -> abrm.subList -> backing
store, the opposite order. AV/manual and Jam snapshots now share one native
backing-store snapshot bridge and never acquire the observable lane monitor.
This removes that patch-owned lock-order path; it is not a claim that all ANRs
have been reproduced or eliminated on Android.

Phase validation: 2,728 music JVM tests pass, including persisted payload
roundtrip with RAM associations cleared, edited native order, duplicate IDs and
multiple A -> B origins, restore/toggle, independent A -> B/B -> C, explicit Video,
and retained receipt/rapid-Next/Crossfade/transfer regression coverage. The
APK-backed test checks constructor payload arguments without modifying native
UID registers, both item classes and the backing-store snapshot bridge.
56 real plain/wrapped renderer fixtures retain exact A/playlist/occurrence while
both native video ID and playback endpoint are B (636,434 source bytes;
1,346,570 marked bytes across those fixtures; not an Android heap measurement).
Patcher 2.8.2 applied 68 patches to 9.49.51; 11 DEX, SDK APK/signature checks,
915-method/512-field-write static analysis and the menu VerifyError regression
passed. No ART device is available: actual cold start/process kill, player
buffering, native preload/Crossfade timing and queue persistence ordering still
require Android testing.

## Morphe v2.6.0-dev.10 integration

The native-preparation/snapshot changes were committed separately as 4490c8f8e
on top of c286ca91e. The following integration squashes official dev.10
59b65a078abc21f04c652ee9b1022f3cbce326c9 without merging its branch history.
The three conflicting areas retain the shared speed-aware ExoPlayer interface
and Crossfade release behavior, manual tap selection with the upstream native
queue endpoint builder, and both manual replacement and new upstream settings.
PostGain source is unchanged by this integration. The new SheetBottomDialog API
uses dismissImmediately for Speed/Pitch Apply. Compatibility metadata explicitly
retains the tested 9.49.51 target (upstream replaced it with 9.49.53); a test now
checks this target, and final APK validation rejects a successful zero-patch run.

Native payload preparation also leaves a known REMOTE/Cast queue untouched.
9.49.51's native queue mode has LOCAL/REMOTE values, and its empty local backing
store reports LOCAL. No extra network request, polling or global payload cache
was introduced. Stored provenance is bounded per item and follows native payload
lifetime; wire-size fixture totals above are not RAM benchmarks.

All 3,725 Android-module JVM tests (2,775 Music and 950 YouTube) pass. Patch tests
have 90 cases, 81 executed successfully and 9 explicitly skipped by their
platform/APK gates. APK-backed native menu/register/snapshot/preparation tests
use the supplied 9.49.51 APK. These tests cover payload serialization, duplicate
occurrences, explicit Video state and retained insertion-receipt/playback-transfer
regressions; they do not execute Android's queue persistence or player.

Runtime limitations remain: there is no connected Android/ART device or emulator.
SDK dexdump/D8 and custom DEX analysis cannot prove ART verification, actual first
player request timing, native preload/Crossfade timing, process-death queue
restoration, pause/seek transfer or ANR elimination. On the phone, verify a cold
start and process kill after user reorder/shuffle, duplicate origins sharing B,
rapid Next with late insertion, repeat/Crossfade and repeated A/B switches both
playing and paused. An old unmarked B cannot be assigned a source by guessing.

Final integrated APK validation: Patcher 2.8.2 applied 69 patches to the supplied
9.49.51 APK, with no failed patches. All 11 DEX passed SDK dexdump/D8, cross-DEX
hierarchy checks and APK/signature validation. Custom static register/access
analysis covered 912 methods and 512 mutable field writes, and the native menu
VerifyError regression passed. This remains static/build validation, not ART.
