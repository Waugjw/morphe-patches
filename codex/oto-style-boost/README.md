# Oto-style Song Volume Boost for Morphe (source patch; not an MPP)

## Evidence from the supplied Oto Music 5.1.2 APKM

The `base.apk` carries two DEX files. In the MediaPlayer code path, obfuscated class `Lі݀;`, method `a̔(I)V`:

- clamps the requested gain to 0..24 (dB);
- multiplies it by 100 (Android millibels);
- creates `android.media.audiofx.LoudnessEnhancer` using `MediaPlayer.getAudioSessionId()`;
- sets the gain through `setTargetGain(int)` and enables the audio effect;
- disables the effect when gain is zero.

Other sound processing paths may exist in the APK; the observation above does not prove which engine is active during every playback session. This is a behavior-level reimplementation using the public Android API, not copied proprietary source.

Morphe's default `SmartLoudnessPatch.java` instead uses session `DynamicsProcessing` limiter post-gain for song boost, requesting up to +6.02 dB at 100%, with a fallback to `LoudnessEnhancer` when post-gain is not available. On some paths normalization can cancel the fallback boost, and when playback is offloaded/session-invalid, effects are not applied.

## This experimental change

- Retains the original Morphe post-gain behavior as **default**.
- Adds opt-in **Oto-style strong boost (experimental)** in Smart Loudness's player menu.
- Requests up to **+24 dB** using Android `LoudnessEnhancer` per active `AudioTrack` session (0%-100% slider mapped linearly to 0..24 dB).
- Applies track loudness attenuation on `AudioTrack` independently; other positive gains are combined and total effect gain capped at +24 dB.
- Ramps gain via existing 25 mB/25 ms scheduling, retains existing crossfade headroom handling and audio-session release flow.
- Resets the slider to 0% when opting in, requires a confirmation and preserves the existing >20% confirmation behavior.
- Enables explicit song boost even if "Disable loudness normalization" was toggled; skips track-target compensation in that case.
- Logs when Android audio offload bypasses boost.

## Apply using Codex Cloud (no push)

1. Put `oto_style_boost_patch.py` in the root of your Morphe `morphe-patches` working tree.
2. Run `python3 oto_style_boost_patch.py --check`. This performs anchored, all-file validation and prints a diff, without changing files.
3. Review the diff, then run `python3 oto_style_boost_patch.py --apply`.
4. Inspect `git diff --check` and `git diff`.
5. Have Codex run the existing Smart Loudness, Crossfade and audio-session tests, then build a personal MPP and patch the relevant YT Music version. Check DEX and Android ART verification using the toolchain in the workspace.
6. Test on Samsung SM-A035F, Android 13: no boost, 10%, 20%, 50%, switch tracks, resume from background, crossfade; start at moderate media volume. Avoid starting at 100%. Compare low-volume audio, loud audio, wired/Bluetooth/phone speaker routes as applicable.
7. If there is no audible change, inspect logs for offloaded audio session, invalid/non-matching session, `hasControl()` false, `setEnabled()` failures, `SmartLoudnessPatch` exceptions and whether the setting key actually updates.

**Do not commit, push, open a PR or publish an MPP without separate explicit approval.**

## Status and limitations

- APKM was inspected at the DEX bytecode level. Code path and gain mapping are verified in the supplied binary.
- The source-edit script passed Python syntax validation and a **synthetic anchor fixture** test only. It has **not** been applied to a real local Morphe checkout, compiled, run through Gradle, or device-tested. It produces source edits, **not a ready-to-install APK or MPP**.
- `LoudnessEnhancer` may compress heavily at high gain; requested dB values are not achieved acoustic output levels. +24 dB is extreme and risks hearing damage/distortion. Keep the default mode unless testing requires otherwise.
- Audio offload and remote Cast are still not supported by the session effect; they must be verified/disabled separately if used.

## Relevant official Android documentation

- https://developer.android.com/reference/android/media/audiofx/LoudnessEnhancer
- https://developer.android.com/reference/android/media/audiofx/DynamicsProcessing.Limiter