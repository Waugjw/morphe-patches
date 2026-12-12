# YouTube Music 9.50.51 integration

> Superseded delivery: the exported c5609d6d7 bundle was overwritten by the JVM jar task after buildAndroid and lacked root patch DEX. The APK/JVM checks below did not establish Android bundle loading. See [the Manager dev.11 correction](manager-dev11-compatibility.md).

Target: YouTube Music 9.50.51, version code 95051240, arm64-v8a, Android 9+.
Input APK SHA-256:
`63d6a062fdc9913d36f2459b3adb47e6af75fa8f31c9531d03ca0c7ec161c7b5`.

## Scope and recovery

The current official dev compatibility source advertises 9.50.51 as experimental:
[Morphe support commit 9582b5d3](https://github.com/MorpheApp/morphe-patches/commit/9582b5d3aa61b64e43b2f32c0da341402a9abd6f).
The generated README/released bundle can lag that source change.

This integration starts from 5104aeb7d and selectively backports the 9.50
compatibility changes. It does not merge all later Morphe changes or migrate the
Patcher API. The validated toolchain remains Patcher 2.8.2. The navigation bridge
adapts the existing Settings button to the new instance factory without adding
the unrelated Downloads navigation feature. Jam peek-height, gradient, GmsCore,
Android Auto and share-sheet fingerprints follow the official support change.

The device-tested recovery point 5a013edd2 and the stable integration branch are
unchanged. The contribution branches are also unchanged. Only the new
integration/ytm-9.50.51 branch receives this work.

## Confirmed renderer binding fix

A full patch run exposed a shared fingerprint/method-rename interaction with
Jam. On 9.50.51 the original APK reads the plain item's renderer and the wrapper
item's active renderer before calling the native queue-row binder. Jam renames
the implementation to patch_jamBindRow and installs a wrapper under the native
entry-point name. After mutation, Manual Replacement could search for a native
field read followed by a call to the renamed implementation; native callers
actually call the entry-point wrapper, so this fingerprint found no method.

ReplacementQueueDisplayHook now clears the shared match before resolving the
binder. When Jam has renamed it, a structural fingerprint resolves the existing
entry wrapper. Native field discovery uses that dispatch target; display
preparation still hooks the real implementation. No hardcoded obfuscated names,
new runtime hook, polling, queue rewrite, metadata request or new cache is added.
An explicit patch-time exception identifies unsupported future binding shapes.

A dedicated APK test runs after Jam, clears the shared match to reproduce the
renamed-method case, and checks both native renderer getters, materialization
hooks and the binder argument registers. It is run separately from the older
APK fixtures so singleton fingerprint caches cannot leak between APK versions
inside a shared test JVM.

Native queue preparation, occurrence provenance, insertion receipts, playback
transfer, backing-store snapshot protection, menu/dialog UI, Speed/Pitch Apply,
Crossfade, Audio/Video Switch, PostGain and Spoof Streams logic are preserved.

## Accepted validation results

- 2,780 Music JVM tests pass, without failures or skips.
- Six existing patch tests using the 9.49.51 fixtures pass in an isolated run.
- The dedicated Jam/renderer regression test passes against the 9.50.51 APK.
- The actual 9.50.51 APK patches with 69 named patches, including Manual song
  replacement, Playback speed, Crossfade and Smart loudness control.
- Full --validate passes. No force flag is used; the runner requires the target
  version, requested feature names, a nonzero patch count and no failed patch.
- All 11 DEX pass SDK dexdump/D8 and cross-DEX hierarchy checks. APK rebuild,
  signing and SDK APK/signature verification pass.
- Scoped static type/access analysis passes for 1,596 methods and 1,071 mutable
  field writes, including native queue/display bridges, speed-menu callers and
  the new navigation instance-factory bridge. This is not ART verification.

Initial attempts with a read-only temporary directory could not initialize test
fixtures; those were not counted as valid tests. A mixed-version test JVM also
showed stale fingerprint state; final native test runs isolate the two APKs.
The initial full patch failure was retained as evidence and fixed, not bypassed.

## Android checks still needed

No Android device/emulator execution was performed for this integration. Verify
real B playback, rapid Next, queue order/duplicates after process death, shuffle,
repeat, repeated A/B switching while playing and paused, Crossfade timing, menu
placement/theme and memory/ANR behavior on the phone. No phone RAM/CPU benchmark
or claim that every ANR is eliminated is made.

To preserve the local mapping data during the upgrade, patch the original
9.50.51 APK and install the update with the same package name and signing key as
the existing app. The MPP is the delivered patch bundle; the validation APK is
not an installation artifact for the user's phone.
