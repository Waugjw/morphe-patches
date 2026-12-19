#!/usr/bin/env python3
"""Prepare/apply an opt-in Oto-style LoudnessEnhancer boost to Morphe source.

Usage in Morphe repository root:
    python3 oto_style_boost_patch.py --check
    python3 oto_style_boost_patch.py --apply

No GitHub operations, commits, or APK builds are performed by this script.
"""
from pathlib import Path
import argparse
import difflib
import sys

FILES = {
    "extensions/music/src/main/java/app/morphe/extension/music/settings/Settings.java": [
        (
            '    public static final IntegerSetting SMART_LOUDNESS_SONG_BOOST = new IntegerSetting("morphe_music_smart_loudness_song_boost", 0);',
            '    public static final IntegerSetting SMART_LOUDNESS_SONG_BOOST = new IntegerSetting("morphe_music_smart_loudness_song_boost", 0);\n'
            '    // Opt-in: preserves the original +6 dB boost for existing users.\n'
            '    public static final BooleanSetting SMART_LOUDNESS_OTO_BOOST = new BooleanSetting("morphe_music_smart_loudness_oto_boost", FALSE);'
        ),
    ],
    "extensions/music/src/main/java/app/morphe/extension/music/patches/SmartLoudnessPatch.java": [
        (
            '                || Settings.SMART_LOUDNESS_SONG_BOOST.key.equals(key)\n'
            '                || Settings.CROSSFADE_ENABLED.key.equals(key)',
            '                || Settings.SMART_LOUDNESS_SONG_BOOST.key.equals(key)\n'
            '                || Settings.SMART_LOUDNESS_OTO_BOOST.key.equals(key)\n'
            '                || Settings.CROSSFADE_ENABLED.key.equals(key)'
        ),
        (
            '        return Settings.SMART_LOUDNESS.get()\n'
            '                && !Settings.DISABLE_LOUDNESS_NORMALIZATION.get()\n'
            '                && !CastingPatch.isStreamingToSpeaker();',
            '        // Boost may work independently from track loudness normalization.\n'
            '        return Settings.SMART_LOUDNESS.get()\n'
            '                && (!Settings.DISABLE_LOUDNESS_NORMALIZATION.get() || songBoostPercent() > 0)\n'
            '                && !CastingPatch.isStreamingToSpeaker();'
        ),
        (
            '    static float songBoostDb(int percent) {\n'
            '        return (float) (20.0 * Math.log10(1.0 + percent / 100.0));\n'
            '    }',
            '    static float songBoostDb(int percent) {\n'
            '        return (float) (20.0 * Math.log10(1.0 + percent / 100.0));\n'
            '    }\n\n'
            '    // Oto Music 5.1.2 MediaPlayer path requests 0..24 dB via LoudnessEnhancer.\n'
            '    // Only used with the explicitly enabled Oto-style option.\n'
            '    static float otoBoostDb(int percent) {\n'
            '        return 24.0f * Math.max(0, Math.min(100, percent)) / 100.0f;\n'
            '    }\n\n'
            '    static float displayedBoostDb(int percent) {\n'
            '        return Settings.SMART_LOUDNESS_OTO_BOOST.get() ? otoBoostDb(percent) : songBoostDb(percent);\n'
            '    }'
        ),
        (
            '            offloaded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && track.isOffloadedPlayback();',
            '            offloaded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && track.isOffloadedPlayback();\n'
            '            if (offloaded) {\n'
            '                Logger.printDebug(() -> "Song volume boost unavailable on offloaded audio session " + sessionId);\n'
            '            }'
        ),
        (
            '            final float adjustmentDb = compensationDb(target(), loudness, nativeGain, mode);\n'
            '            final float boostDb = songBoostDb(songBoostPercent());\n'
            '            songBoostGainMb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P\n'
            '                    && !postGainUnavailable && track.getChannelCount() <= 2 ? Math.round(boostDb * 100.0f) : 0;\n'
            '            // Keep target attenuation with post-gain. Otherwise, use the standard\n'
            '            // Smart Loudness path, including its combined boost on unsupported sessions.\n'
            '            final float volumeAdjustmentDb = songBoostGainMb > 0 ? adjustmentDb : adjustmentDb + boostDb;\n'
            '            volumeScale = dbToLinear(Math.min(0.0f, volumeAdjustmentDb));\n'
            '            standardGainMb = Math.round(Math.max(0.0f, volumeAdjustmentDb) * 100.0f);',
            '            final float adjustmentDb = Settings.DISABLE_LOUDNESS_NORMALIZATION.get()\n'
            '                    ? 0.0f : compensationDb(target(), loudness, nativeGain, mode);\n'
            '            final boolean otoStyle = Settings.SMART_LOUDNESS_OTO_BOOST.get();\n'
            '            final float boostDb = otoStyle\n'
            '                    ? otoBoostDb(songBoostPercent()) : songBoostDb(songBoostPercent());\n'
            '            songBoostGainMb = !otoStyle && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P\n'
            '                    && !postGainUnavailable && track.getChannelCount() <= 2\n'
            '                    ? Math.round(boostDb * 100.0f) : 0;\n'
            '            // Preserve the old PostGain and fallback paths in standard mode.\n'
            '            // In Oto-style mode keep normalization attenuation on the AudioTrack,\n'
            '            // but request boost independently using LoudnessEnhancer.\n'
            '            final float volumeAdjustmentDb = otoStyle || songBoostGainMb > 0\n'
            '                    ? adjustmentDb : adjustmentDb + boostDb;\n'
            '            volumeScale = dbToLinear(Math.min(0.0f, volumeAdjustmentDb));\n'
            '            standardGainMb = Math.round(Math.max(0.0f, volumeAdjustmentDb) * 100.0f);\n'
            '            if (otoStyle && boostDb > 0.0f) {\n'
            '                // Cap the total LoudnessEnhancer request at Oto\'s 24 dB.\n'
            '                standardGainMb = Math.min(2400, standardGainMb + Math.round(boostDb * 100.0f));\n'
            '            }'
        ),
        (
            '                    && (songBoostGainMb > 0 || isPostGain() || postGainUnavailable && boostDb > 0.0f)) {',
            '                    && (songBoostGainMb > 0 || isPostGain()\n'
            '                    || postGainUnavailable && boostDb > 0.0f\n'
            '                    || otoStyle && boostDb > 0.0f)) {'
        ),
    ],
    "extensions/music/src/main/java/app/morphe/extension/music/patches/SmartLoudnessMenuPatch.java": [
        (
            '        content.addView(slider);\n'
            '        content.addView(CustomDialog.createText(context,\n'
            '                str("morphe_music_smart_loudness_song_boost_summary"), TEXT_SIZE_BODY));\n'
            '    }\n\n'
            '    private static void saveSongBoost(SeekBar slider)',
            '        content.addView(slider);\n'
            '        TextView boostSummary = CustomDialog.createText(context,\n'
            '                str(Settings.SMART_LOUDNESS_OTO_BOOST.get()\n'
            '                        ? "morphe_music_smart_loudness_oto_boost_summary"\n'
            '                        : "morphe_music_smart_loudness_song_boost_summary"), TEXT_SIZE_BODY);\n'
            '        content.addView(boostSummary);\n\n'
            '        Switch otoSwitch = CustomDialog.createSwitch(context,\n'
            '                str("morphe_music_smart_loudness_oto_boost"),\n'
            '                Settings.SMART_LOUDNESS_OTO_BOOST.get());\n'
            '        otoSwitch.setOnClickListener(view -> {\n'
            '            if (!otoSwitch.isChecked()) {\n'
            '                Settings.SMART_LOUDNESS_OTO_BOOST.save(false);\n'
            '                boostValue.setText(songBoostText(slider.getProgress()));\n'
            '                boostSummary.setText(str("morphe_music_smart_loudness_song_boost_summary"));\n'
            '                return;\n'
            '            }\n'
            '            // Never promote a pre-existing 100% (+6 dB) setting straight to +24 dB.\n'
            '            otoSwitch.setChecked(false);\n'
            '            new CustomDialog.Builder(context)\n'
            '                    .setTitle(str("morphe_music_smart_loudness_oto_boost"))\n'
            '                    .setMessage(str("morphe_music_smart_loudness_oto_boost_confirm"))\n'
            '                    .setOkButton(() -> {\n'
            '                        Settings.SMART_LOUDNESS_SONG_BOOST.save(0);\n'
            '                        slider.setProgress(0);\n'
            '                        Settings.SMART_LOUDNESS_OTO_BOOST.save(true);\n'
            '                        otoSwitch.setChecked(true);\n'
            '                        boostValue.setText(songBoostText(0));\n'
            '                        boostSummary.setText(str("morphe_music_smart_loudness_oto_boost_summary"));\n'
            '                    })\n'
            '                    .setCancelButton()\n'
            '                    .show();\n'
            '        });\n'
            '        content.addView(otoSwitch);\n'
            '    }\n\n'
            '    private static void saveSongBoost(SeekBar slider)'
        ),
        (
            '        return str("morphe_music_smart_loudness_song_boost_value", percent, SmartLoudnessPatch.songBoostDb(percent));',
            '        return str("morphe_music_smart_loudness_song_boost_value", percent, SmartLoudnessPatch.displayedBoostDb(percent));'
        ),
    ],
    "patches/src/main/resources/addresources/values/music/strings.xml": [
        (
            '    <string name="morphe_music_smart_loudness_song_boost_summary">Requests up to twice the signal amplitude (+6 dB). Higher gain can cause clipping, especially on loud tracks.</string>',
            '    <string name="morphe_music_smart_loudness_song_boost_summary">Requests up to twice the signal amplitude (+6 dB). Higher gain can cause clipping, especially on loud tracks.</string>\n'
            '    <string name="morphe_music_smart_loudness_oto_boost">Oto-style strong boost (experimental)</string>\n'
            '    <string name="morphe_music_smart_loudness_oto_boost_summary">Uses Android LoudnessEnhancer. Up to +24 dB requested, with compression; real loudness depends on the audio and output device. Start low.</string>\n'
            '    <string name="morphe_music_smart_loudness_oto_boost_confirm">Enable stronger experimental boost? It uses the Android LoudnessEnhancer path with up to +24 dB requested gain, like Oto Music 5.1.2. Boost resets to 0%. Increase slowly: loud sound can damage your hearing, headphones or speakers.</string>'
        ),
    ],
}

def transform(root: Path):
    updated = {}
    for relative, operations in FILES.items():
        path = root / relative
        if not path.is_file():
            raise RuntimeError(f"Required file missing: {relative}")
        old = path.read_text(encoding='utf-8')
        new = old
        for before, after in operations:
            count = new.count(before)
            if count != 1:
                raise RuntimeError(f"Expected exactly one matching anchor ({count} found) in {relative}: {before[:90]!r}")
            new = new.replace(before, after, 1)
        updated[path] = (old, new)
    return updated

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('--check', action='store_true', help='Validate all anchors and print diff without changing files')
    group.add_argument('--apply', action='store_true', help='Write modified files; no commit/push')
    parser.add_argument('--repo', type=Path, default=Path.cwd(), help='Path to Morphe repo root')
    a = parser.parse_args()
    try:
        changed = transform(a.repo)
    except Exception as e:
        print(f'ERROR: {e}', file=sys.stderr)
        return 1
    for p, (old, new) in changed.items():
        rel = str(p.relative_to(a.repo))
        diff = ''.join(difflib.unified_diff(old.splitlines(True), new.splitlines(True),
                     fromfile=f'a/{rel}', tofile=f'b/{rel}'))
        if a.check:
            print(diff)
        elif a.apply:
            p.write_text(new, encoding='utf-8')
            print(f'UPDATED {rel}')
    print('Check complete; no source changes were written.' if a.check else
          'Source files updated locally. Not compiled or tested; no git operations performed.')
    return 0

if __name__=='__main__':
    raise SystemExit(main())