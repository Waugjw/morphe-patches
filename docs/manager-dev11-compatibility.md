# Manager 2.11.0 / dev.11 bundle compatibility

## Confirmed failure

The delivered `morphe-95051-c5609d6d7.mpp` has JVM class files and a
459-holder patch index, but no root `classes.dex` or `classesN.dex`. Its only
DEX is the nested `generated/extensions/signature.dex`, which cannot define the
patch classes for Android's DexClassLoader. Manager's nested-DEX existence check
therefore cannot establish that the patch bundle is loadable. Desktop can list
and apply its JVM classes, which is why the prior CLI APK checks missed this
packaging failure.

The upstream Gradle plugin's jar task and buildAndroid mutate the same MPP path.
A later test run regenerated the JVM archive after buildAndroid. The subsequent
CLI validation still succeeded because it used the JVM class files. The release
pipeline must finish all tests, run buildAndroid and verify the Android bundle,
then copy the artifact to a frozen path before CLI validation and export.

## Scope

Manager v2.11.0 uses Patcher 2.9.0. Official patches v2.6.0-dev.11 also moved to
Patcher 2.9.0 and patches library 2.4.1 in upstream commit
`599a2d332ddded38eb5718979152194163f8a523`. This branch applies that API migration
on top of c5609d6d7, retaining its 9.50.51 support and integrated features. This
is a selective compatibility backport, not a merge of all upstream dev history.
The bundle metadata is now 2.6.0-dev.11 / Patcher 2.9.0.

The first 2.9.0 full validation exposed one further compatibility requirement:
`NativeQueueList` inherits six concrete List methods from the Android framework,
which the new patch-interface checker cannot resolve. The same explicit methods
already exist upstream in dev.11 (the NativeQueueList portion of
`f64a1dd4be6c6c3046f3b8f9dab64f43f59d37d2`). Only those declarations are taken;
the unrelated album-shuffle feature and removal of our listener no-op are not.
Read methods retain the existing synchronized backing list, mutation methods
retain AbstractList behavior, and the independent subList snapshot is preserved.
Three JVM cases check duplicate positions/read operations, unsupported insertion
and snapshot independence. The 9.50.51 Jam/renderer APK test now also enables
Patcher validation, covering the entire native interface adapter.

All other Java extension sources are unchanged from c5609d6d7. Manual Replacement,
persistent Audio/Video switching, queue provenance and late insertion receipts,
playback transfer, native batch rendering, snapshot/ANR protections, Speed/Pitch,
Crossfade, PostGain and Spoof Streams keep their runtime logic. The stable
integration branch and the device-tested 5a013edd2 recovery point are unchanged.

`verifyAndroidBundle` runs after buildAndroid. It requires nonempty root DEX,
parses their class definitions, checks every indexed patch holder is present,
checks the bundle/Patcher manifest versions and requires named patches,
including both contributed features, Crossfade and Smart loudness control.
It loads JVM patch classes from the actual artifact rather than the main
compilation output. A frozen-copy validation and checksum prevent subsequent
Gradle work from silently changing the delivered file.

## Validation

- 2,783 Music JVM tests pass, zero failures/errors/skips, including the three
  native-list ABI/snapshot cases.
- Six existing patch regressions pass on Patcher 2.9.0 with the isolated 9.49.51
  fixtures; the separate 9.50.51 native Jam/renderer regression passes with
  `validate = true` after the explicit List declarations.
- The verifier rejects the exact previously delivered c5609d6d7 file for missing
  root patch DEX. The final MPP passes: one root DEX, 459 indexed patch holders
  all defined in DEX, 307 named patches loaded from the artifact's JVM classes,
  and expected 2.6.0-dev.11 / 2.9.0 manifest values.
- SDK dexdump passes on the final MPP's root classes.dex.
- The frozen final MPP patches the real 9.50.51 arm64-v8a APK with 69 named
  patches. Full Desktop 2.7.0 --validate succeeds, including patch interface
  completeness. No force flag, zero-patch acceptance or validation bypass is used.
- All 11 resulting APK DEX pass SDK dexdump/D8 and cross-DEX hierarchy checks.
  APK rebuild/signing and SDK APK/signature verification pass.
- Scoped static analysis passes for 1,596 native methods and 1,071 mutable field
  writes. This is not ART verification.
- The delivered MPP checksum is checked against the exact frozen file used for
  the successful APK run. No later Gradle jar output is substituted.

Final command order: all selected JVM/APK tests, then
`:patches:verifyAndroidBundle -PpatchesName="Morphe Patches (Waugjw integration)"`,
then copy the MPP out of build/libs, validate that frozen copy, commit and export.
The original failed 2.9.0 full validation was fixed using the upstream declarations;
it is not counted as a passing test or bypassed.

No Android device/emulator execution was performed. Manager's actual on-device
import/loading and playback still need confirmation on the phone. Verify B
playback, rapid Next, cold start/process death queue order and duplicates,
A/B switching in both directions while playing/paused, retained playback position,
Crossfade and memory/ANR behavior. Keep the original app package and signing key
when updating to preserve local mappings.
