# Contribution validation and compatibility report

Date: 11 December 2026. Status: prepared for Liso's review; no upstream issue or PR submitted.

## Baseline and review boundaries

The user-designated device-tested recovery point is `5a013edd2`. The stable
`integration/manual-replacement-speed-pitch` branch is unchanged and clean.
`recovery/device-tested-5a013edd2` points to the same commit.

The two contributions independently start from official Morphe v2.6.0-dev.10
`59b65a078`. Neither depends on the other feature. Their diffs exclude the
fork's Vietnamese translation overrides, integration history and unrelated
personal documentation. Only English `values/` source strings change; existing
Crowdin translations are untouched. Official version metadata is unchanged in
both standalone contribution branches. The separate combined validation bundle
adds 9.49.51 without removing any official target.

Official dev was also inspected at `c8a03a5bf256656a4272239325ae5d5b1462005f`.
Its supported Music targets and CONTRIBUTING.md are unchanged, but it includes
the Patcher 2.9 migration and tool updates. Both contribution diffs independently
pass `git apply --check` on that revision. This is an application check, not a
Patcher 2.9 build or runtime claim. All builds below use the pinned dev.10 base
and Patcher 2.8.2, matching the recovery bundle.

## Optimization and localization

- Disabled Speed/Pitch returns before timing-map locks and menu-row parsing.
  Its existing weak player references and enabled-only settings listener remain.
- Untouched disabled manual shelf/display rows avoid serialization, target parsing
  and display-state allocation. Known unmarked payloads return immediately while
  disabled. Previously replaced payloads still perform the cleanup needed to
  restore the original source; page/owner registration remains necessary for
  enabling the feature on an already open page.
- Removed the forced menu stack trace, made menu diagnostics debug-only, reused
  fixed field/path arrays and removed a redundant manual-to-auto-to-manual wrapper.
  The source-identity accessor used by insertion regression tests is retained.
- Native queue preparation, occurrence provenance, late insertion receipts,
  playback transfer and backing-store snapshot protection are preserved.
  Crossfade, Audio/Video Switch, PostGain/Spoof source, the dialog UI and speed
  sheet are unchanged relative to the tested baseline.
- New UI text, descriptions, comments and contribution documents are English.
  No translation files are modified relative to upstream. No network request,
  polling, database or new background worker was introduced for the cleanup.

## Fingerprints and version-specific paths

The rendered player-menu path exists on 9.35.54 and newer official targets,
but not 9.15.51. Speed/Pitch uses the existing version-check patch to require
that fingerprint only on the newer layout; the legacy menu path remains active.
It no longer uses a production `matchOrNull()` to hide this difference.

The direct native row-menu opener exists on 9.44.56 and newer official targets.
9.15.51/9.35.54 retain the command-resolver path. The direct opener is identified
by its endpoint tag and parameter signature, without the renamed obfuscated
predicate method. The page-model hook is scoped by the stable native
`com/google/android/apps/youtube/music/browse/BrowseFragment` identity; this
removes the two-fragment ambiguity found by validation on 9.15.51.

The shared menu match is still cleared after patches may clone parameters.
Patcher's parameter-register helper and temporary-register syntax replace the
corresponding hand calculation/free-register allocation.

## APK matrix

Each case ran the actual feature plus the existing Settings assistant patch and
required dependencies, with `--exclusive --validate`. Each applied both named
patches, rebuilt and signed the APK, and passed scoped native register/access
analysis. The runner rejects zero patches and requires the requested feature in
the applied list. APK hashes and per-case MPP hashes are in validation.json.

9.49.51 uses `-f` only in the standalone branch diagnostics because upstream no
longer advertises it. The final combined bundle advertises 9.49.51 explicitly
and was patched without force. No whole feature is silently version-gated away.

| Music version | Official status | Speed/Pitch validate + APK | Manual validate + APK | Analyzed methods: speed / manual | Android runtime |
|---|---|---|---|---|---|
| 9.15.51 | recommended (minimum) | Pass | Pass | 576 / 1272 | Not run |
| 9.35.54 | recommended (maximum) | Pass | Pass | 595 / 1292 | Not run |
| 9.44.56 | experimental | Pass | Pass | 583 / 1287 | Not run |
| 9.47.53 | experimental | Pass | Pass | 592 / 1298 | Not run |
| 9.49.53 | experimental | Pass | Pass | 643 / 1294 | Not run |
| 9.49.51 | extra device-baseline target | Pass | Pass | 643 / 1294 | Not run |

The latest recommended target (9.35.54), latest experimental target (9.49.53)
and minimum recommended target (9.15.51) all pass precise fingerprint validation.
This table does not claim SDK/ART validation for every individual matrix APK.

## JVM and DEX results

- Speed standalone: 2,700 Music JVM tests pass.
- Manual standalone: 2,776 Music JVM tests pass.
- Combined full regression run: 3,730 JVM tests pass (2,780 Music + 950 YouTube).
- Combined full patch suite: 94 cases, 85 executed successfully, 9 skipped by
  their existing platform/APK gates. After the final compatibility refinements,
  six targeted native APK tests pass: speed-only, manual-only and combined
  menu/queue bridge checks. Each standalone branch also passes its two targeted
  APK tests after its final fingerprint changes.
- Final combined 9.49.51 APK: 69 patches applied, no failed patch; 11 DEX pass
  SDK dexdump/D8, cross-DEX hierarchy and APK/signature checks.
- Combined custom analysis: 1,554 methods and 1,074 mutable field writes checked;
  the menu register regression passes. All 12 standalone matrix APKs also pass
  scoped native register/access checks (counts in the matrix/validation.json).
- Existing duplicate/late insertion, exact occurrence, serialization roundtrip,
  temporary Video choice, independent A-to-B/B-to-C, rapid Next, Crossfade and
  playback-transfer tests remain included. No Android playback was performed.

## Validation limitations and findings

A bare Speed-only SDK profile initially exposed missing assistant classes
referenced by existing shared lyrics code. It is not counted as successful SDK
validation. Final feature matrix profiles explicitly include the existing
Settings assistant patch; the full combined SDK run includes the normal default
patches. No unrelated lyrics/assistant packaging code was changed. This report
does not assert that every possible user-selected patch subset is SDK-clean.

Applying strict invoke-argument checks to every untouched native page method
also produced an erased-generic Optional inference mismatch. The failing native
method's 73 instruction trace is identical before/after patching. Strict custom
receiver/argument checks are scoped to injected bridges and menus calling the
new speed hooks; general MethodAnalyzer/access checks still cover the selected
native models. This is static analysis, not Android's ART verifier.

The SDK emulator is not installed. ADB could not initialize its read-only home
configuration in this environment. No ART/device test was executed. The user's
runtime result for 5a013edd2 is a recovery reference, not runtime validation of
these revised commits or the other Music versions.

On a phone, still verify cold start/process kill after reorder and shuffle,
restored current position/occurrences, rapid Next with late insertion, real B
playback/preload (not just metadata), paused/playing A/B transfer, repeated
switches when multiple sources share B, Crossfade timing, and memory/ANR behavior.
No Android heap/CPU benchmark or claim of eliminating every ANR is made.
Unmarked legacy B payloads still require fresh native playlist context rather
than reverse-ID guessing.

## Submission drafts

The review bundle contains two English feature descriptions, implementation
notes, standalone diffs, feature-request drafts, PR drafts and test evidence.
Speed/Pitch references existing open discussion #3064 (Pitch Controls); the
manual replacement search returned no matching song-replacement issue.
Liso/user approval is required before any upstream issue or PR is submitted.
