/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.SharedPreferences;
import android.media.AudioTrack;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;

import androidx.annotation.Nullable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.casting.CastingPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/**
 * Applies a loudness target and song volume boost on top of the app's normalization.
 * Song boost processes the decoded PCM with peak protection. Smart loudness keeps
 * its AudioTrack attenuation and per-session {@link LoudnessEnhancer}.
 */
@SuppressWarnings("unused")
public final class SmartLoudnessPatch {

    /**
     * Added to ExoPlayerImpl during patching.
     */
    public interface PlayerAccess {
        Object[] patch_getLoudnessRenderers();
    }

    /**
     * Added to the audio renderers during patching.
     */
    public interface RendererAccess {
        Object patch_getLoudnessSink();
    }

    /**
     * Added to ForwardingAudioSink during patching.
     */
    public interface SinkDelegate {
        Object patch_getLoudnessDelegate();
    }

    public static final int MIN_TARGET = -19;
    public static final int MAX_TARGET = -7;
    static final int DEFAULT_MAX_GAIN_DB = 3;
    static final int MEDIUM_MAX_GAIN_DB = 6;
    static final int MAX_GAIN_DB = 9;
    static final int[] MAX_GAIN_OPTIONS_DB = {DEFAULT_MAX_GAIN_DB, MEDIUM_MAX_GAIN_DB, MAX_GAIN_DB};

    /**
     * Gain cap with automatic distortion protection. The player has no true peak of the
     * decoded audio, so the headroom of a track is unknown.
     */
    private static final int AUTO_LIMIT_MAX_GAIN_DB = DEFAULT_MAX_GAIN_DB - 1;

    /**
     * Normalization mode of the volume stats when the track is normalized with its own loudness.
     */
    private static final int NORMALIZATION_MODE_TRACK = 2;

    /**
     * Peak of the mix of two overlapping Crossfade tracks, 1 dB below full scale.
     */
    private static final float CROSSFADE_MIX_CEILING = (float) Math.pow(10.0, -1.0 / 20.0);

    /**
     * Wrapping audio sinks the renderer sink is searched through.
     */
    private static final int MAX_SINK_DELEGATE_DEPTH = 4;

    /**
     * Keyed by audio sink.
     */
    private static final Map<Object, Output> outputs = new WeakHashMap<>();
    private static final Map<AudioTrack, Output> tracks = new ConcurrentHashMap<>();

    /**
     * Song volume boost that doubles the amplitude (+6 dB).
     */
    static final int MAX_SONG_BOOST_PERCENT = 100;
    /**
     * Song volume boost above which raising it needs to be confirmed.
     */
    static final int SONG_BOOST_CONFIRM_PERCENT = 20;

    private static final SharedPreferences.OnSharedPreferenceChangeListener settingListener = (prefs, key) -> {
        if (key == null || Settings.SMART_LOUDNESS_TARGET.key.equals(key)
                || Settings.SMART_LOUDNESS_MAX_GAIN.key.equals(key)
                || Settings.SMART_LOUDNESS_AUTO_LIMIT.key.equals(key)
                || Settings.SMART_LOUDNESS_CONFIRMED_GAIN.key.equals(key)
                || Settings.SMART_LOUDNESS_SONG_BOOST.key.equals(key)
                || Settings.CROSSFADE_ENABLED.key.equals(key)
                || Settings.DISABLE_LOUDNESS_NORMALIZATION.key.equals(key)
                || Settings.CASTING.key.equals(key)) {
            refreshOutputs();
        }
    };
    private static boolean listeningForSettings;

    private SmartLoudnessPatch() {
    }

    /**
     * Turning Smart loudness on or off restarts the app, so the hooks do nothing while it is off.
     */
    private static boolean canAdjust() {
        return Settings.SMART_LOUDNESS.get()
                && (!Settings.DISABLE_LOUDNESS_NORMALIZATION.get() || songBoostPercent() > 0)
                && !CastingPatch.isStreamingToSpeaker();
    }

    /** Smart loudness needs decoded output, including when its boost slider is initially zero. */
    public static boolean requiresPcm() { return Settings.SMART_LOUDNESS.get(); }

    public static int target() {
        return Math.max(MIN_TARGET, Math.min(MAX_TARGET, Settings.SMART_LOUDNESS_TARGET.get()));
    }

    static int songBoostPercent() {
        return Math.max(0, Math.min(MAX_SONG_BOOST_PERCENT, Settings.SMART_LOUDNESS_SONG_BOOST.get()));
    }

    /**
     * @return A perceptual boost intensity, with an unchanged maximum of +6.02 dB.
     */
    static float songBoostDb(int percent) {
        return (float) (20.0 * Math.log10(2.0) * Math.sqrt(Math.max(0, Math.min(100, percent)) / 100.0));
    }

    private static float dbToLinear(float gainDb) {
        return (float) Math.pow(10.0, gainDb / 20.0);
    }

    private static boolean isGainOption(int gain) {
        for (int option : MAX_GAIN_OPTIONS_DB) {
            if (option == gain) return true;
        }
        return false;
    }

    /**
     * @return The maximum gain the user chose.
     */
    static int maximumGainDb() {
        final int gain = Settings.SMART_LOUDNESS_MAX_GAIN.get();
        return isGainOption(gain) ? gain : DEFAULT_MAX_GAIN_DB;
    }

    /**
     * @return The maximum gain that is applied, which a gain above the default needs confirmed.
     */
    static int effectiveMaxGainDb() {
        if (Settings.SMART_LOUDNESS_AUTO_LIMIT.get()) {
            return Math.min(maximumGainDb(), AUTO_LIMIT_MAX_GAIN_DB);
        }
        final int confirmed = Settings.SMART_LOUDNESS_CONFIRMED_GAIN.get();
        return Math.min(maximumGainDb(), isGainOption(confirmed) ? confirmed : DEFAULT_MAX_GAIN_DB);
    }

    /**
     * @return The change of the normalized volume in dB to reach the target, or 0 to keep it.
     */
    static float compensationDb(int target, @Nullable Float loudness, @Nullable Float nativeGain, int mode) {
        if (mode != NORMALIZATION_MODE_TRACK || loudness == null || nativeGain == null
                || !Float.isFinite(loudness) || loudness >= 0.0f
                || !Float.isFinite(nativeGain) || nativeGain > 0.0f) {
            return 0.0f;
        }

        // Only the difference after the normalization of the app. A track the app already
        // lowered is not raised again, as it has no headroom.
        final float residual = target - (loudness + nativeGain);
        if (residual <= 0.0f) return residual;
        if (nativeGain < 0.0f) return 0.0f;

        // Round down to tenths of a dB, so small changes of the loudness do not change the gain.
        final float gain = Math.min(effectiveMaxGainDb(), residual);
        return (float) Math.floor(gain * 10.0) / 10.0f;
    }

    /**
     * Injection point.
     * Called from the Casting patch when the speaker connects or disconnects.
     */
    public static void onSpeakerRouteChanged() {
        if (!Settings.SMART_LOUDNESS.get()) return;
        Utils.runOnMainThread(SmartLoudnessPatch::refreshOutputs);
    }

    private static synchronized void refreshOutputs() {
        try {
            for (Output output : tracks.values()) output.updateGain();
            applyVolumes(null, null);
        } catch (Exception ex) {
            Logger.printException(() -> "refreshOutputs failure", ex);
        }
    }

    @Nullable
    private static Object audioSink(RendererAccess renderer) {
        Object sink = renderer.patch_getLoudnessSink();
        for (int depth = 0; depth < MAX_SINK_DELEGATE_DEPTH && sink instanceof SinkDelegate delegate; depth++) {
            sink = delegate.patch_getLoudnessDelegate();
        }
        return sink;
    }

    /**
     * Injection point.
     * Called when the normalization of the current track of a player changes.
     *
     * @param player     ExoPlayer.
     * @param loudness   Loudness of the track.
     * @param nativeGain Gain the app normalizes the track with.
     * @param mode       Normalization mode.
     */
    public static synchronized void onNormalization(Object player, @Nullable Float loudness,
                                                    @Nullable Float nativeGain, int mode) {
        try {
            if (!Settings.SMART_LOUDNESS.get() || !(player instanceof PlayerAccess access)) return;

            boolean changed = false;
            for (Object renderer : access.patch_getLoudnessRenderers()) {
                if (!(renderer instanceof RendererAccess rendererAccess)) continue;
                Object sink = audioSink(rendererAccess);
                if (sink == null) continue;

                Output output = outputs.computeIfAbsent(sink, key -> new Output());
                if (output.mode == mode && Objects.equals(output.loudness, loudness)
                        && Objects.equals(output.nativeGain, nativeGain)) {
                    continue;
                }
                output.loudness = loudness;
                output.nativeGain = nativeGain;
                output.mode = mode;
                output.updateGain();
                changed = true;
            }

            if (changed) applyVolumes(null, null);
        } catch (Exception ex) {
            Logger.printException(() -> "onNormalization failure", ex);
        }
    }

    /**
     * Injection point.
     * Called where the audio sink applies its volume, which already includes the normalization,
     * ducking and the Crossfade fade of the app.
     *
     * @return If the volume was applied, otherwise the original code applies it.
     */
    public static synchronized boolean setVolume(Object sink, AudioTrack track, float volume) {
        try {
            if (!Settings.SMART_LOUDNESS.get()) return false;

            Output output = outputs.computeIfAbsent(sink, key -> new Output());
            boolean newTrack = output.track != track;
            if (newTrack) {
                if (output.track != null) onAudioTrackReleased(output.track);
                output.setTrack(track);
                tracks.put(track, output);
                // Audio effects apply to the whole audio session.
                for (Output other : tracks.values()) {
                    if (other != output && other.sessionId == output.sessionId) other.releaseEffect();
                }
                if (!listeningForSettings) {
                    Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(settingListener);
                    listeningForSettings = true;
                }
            }
            output.nativeVolume = volume;
            if (newTrack) output.updateGain();
            return applyVolumes(output, null);
        } catch (Exception ex) {
            Logger.printException(() -> "setVolume failure", ex);
            return false;
        }
    }

    /** Reuses the existing decoded-audio write boundary, after native speed/pitch processing. */
    public static int writeAudio(AudioTrack track, java.nio.ByteBuffer buffer, int bytes, int mode) {
        if (!Settings.SMART_LOUDNESS.get()) return track.write(buffer, bytes, mode);
        Output output = tracks.get(track);
        if (output == null || output.offloaded || output.unsupportedPcm) return track.write(buffer, bytes, mode);
        // Only the renderer thread owns this state. Never hold the settings/queue lock across write.
        SongBoostPcm processor = output.pcm;
        if (processor == null) {
            if (output.pcmGain == 1) return track.write(buffer, bytes, mode);
            try { output.pcm = processor = new SongBoostPcm(track); }
            catch (IllegalArgumentException ex) {
                output.unsupportedPcm = true;
                Logger.printDebug(() -> "Song Volume Boost: unsupported PCM output");
                return track.write(buffer, bytes, mode);
            }
        }
        return processor.write(buffer, bytes, mode, output.pcmGain);
    }

    /** A seek/flush discards the pending transformed buffer as well as native audio. */
    public static void flushAudioTrack(AudioTrack track) {
        Output output = tracks.get(track);
        if (output != null && output.pcm != null) output.pcm.reset();
        track.flush();
    }

    /**
     * Injection point.
     */
    public static synchronized void startAudioTrack(AudioTrack track) {
        Output output = tracks.get(track);
        if (output != null) {
            try {
                if (output.stopped) {
                    output.stopped = false;
                    output.updateGain();
                }
                // Apply volume reductions of the mix before the first audible buffer.
                applyVolumes(null, track);
            } catch (Exception ex) {
                Logger.printException(() -> "startAudioTrack failure", ex);
            }
        }

        track.play();

        if (output != null) {
            try {
                applyVolumes(null, null);
            } catch (Exception ex) {
                Logger.printException(() -> "startAudioTrack failure", ex);
            }
        }
    }

    /**
     * Injection point.
     */
    public static synchronized void stopAudioTrack(AudioTrack track) {
        track.stop();

        Output output = tracks.get(track);
        if (output != null) {
            try {
                output.stopped = true;
                if (output.pcm != null) output.pcm.reset();
                output.resetNativeBoost();
                output.updateGain();
                applyVolumes(null, null);
            } catch (Exception ex) {
                Logger.printException(() -> "stopAudioTrack failure", ex);
            }
        }
    }

    /**
     * Injection point.
     */
    public static synchronized void releaseAudioTrack(AudioTrack track) {
        Output output = tracks.get(track);
        if (output != null) output.releaseEffect();

        track.release();

        if (output != null) onAudioTrackReleased(track);
    }

    private static void onAudioTrackReleased(AudioTrack track) {
        try {
            Output output = tracks.remove(track);
            if (output == null) return;

            output.releaseEffect();
            if (output.pcm != null) output.pcm.reset();
            output.pcm = null;
            output.pcmGain = 1;
            output.resetNativeBoost();
            output.track = null;
            output.volumeScale = 1.0f;

            // Another track of the session can use an effect now.
            for (Output other : tracks.values()) {
                if (other.sessionId == output.sessionId) other.updateGain();
            }
            applyVolumes(null, null);
        } catch (Exception ex) {
            Logger.printException(() -> "onAudioTrackReleased failure", ex);
        }
    }

    /**
     * @param requested     The output whose volume the app sets, or null.
     * @param startingTrack A track that is about to play, or null.
     * @return If the volume of the requested output was applied.
     */
    private static boolean applyVolumes(@Nullable Output requested, @Nullable AudioTrack startingTrack) {
        final boolean enabled = canAdjust();
        if (tracks.size() == 1 && requested != null) {
            requested.pendingVolume = requested.baseVolume(enabled);
            return requested.writeVolume();
        }

        prepareVolumes(enabled, startingTrack);

        // Apply decreases first, so an increase of one track cannot be applied
        // before the decrease of the other.
        boolean success = true;
        final boolean requestedDecrease = requested != null && requested.pendingVolume < requested.appliedVolume;
        for (Output output : tracks.values()) {
            if (output.pendingVolume < output.appliedVolume
                    && !output.writeVolume() && output == requested) {
                success = false;
            }
        }
        for (Output output : tracks.values()) {
            if ((output.pendingVolume > output.appliedVolume || (output == requested && !requestedDecrease))
                    && !output.writeVolume() && output == requested) {
                success = false;
            }
        }
        return success;
    }

    private static void prepareVolumes(boolean enabled, @Nullable AudioTrack startingTrack) {
        // The overlapping Crossfade tracks can peak in phase, so their sum is limited.
        final boolean limitMix = enabled && tracks.size() > 1 && Settings.CROSSFADE_ENABLED.get();
        float sum = 0.0f;
        float loudest = 0.0f;
        for (Output output : tracks.values()) {
            output.pendingVolume = output.baseVolume(enabled);
            output.mixing = limitMix && output.pendingVolume > 0.0f && output.isPlaying(startingTrack);
            if (output.mixing) {
                final float contribution = output.pendingVolume * output.effectMultiplier;
                sum += contribution;
                loudest = Math.max(loudest, contribution);
            }
        }

        final float scale = crossfadeScale(sum, loudest);
        if (scale < 1.0f) {
            for (Output output : tracks.values()) {
                if (output.mixing) output.pendingVolume *= scale;
            }
        }
    }

    /**
     * @param sum     Sum of the volumes of the overlapping tracks.
     * @param loudest Volume of the loudest track.
     * @return The multiplier of the volumes of all overlapping tracks.
     */
    static float crossfadeScale(float sum, float loudest) {
        if (sum <= loudest) return 1.0f;

        // Ramp in the 1 dB margin while the quieter tracks grow to a quarter of the mix,
        // so the margin does not jump in. The same multiplier for all tracks keeps the fade.
        final float overlap = Math.min(1.0f, 4.0f * (sum - loudest) / sum);
        final float ceiling = 1.0f - (1.0f - CROSSFADE_MIX_CEILING) * overlap;
        return Math.min(1.0f, ceiling / sum);
    }

    private static final class Output {
        @Nullable
        Float loudness;
        @Nullable
        Float nativeGain;
        int mode;
        @Nullable
        AudioTrack track;
        int sessionId;
        boolean offloaded;
        boolean stopped;
        float nativeVolume = 1.0f;
        float volumeScale = 1.0f;
        float appliedVolume = Float.NaN;
        float pendingVolume;
        boolean mixing;
        @Nullable
        AudioEffect effect;
        int effectGainMb;
        float effectMultiplier = 1.0f;
        int standardGainMb;
        volatile float pcmGain = 1;
        volatile SongBoostPcm pcm;
        boolean unsupportedPcm;
        float nativeBoost = 1;
        int nativeBoostMb, nativeBoostTargetMb, nativeRampGeneration;
        boolean nativeRampPending;
        Runnable nativeRamp;

        void setTrack(AudioTrack track) {
            resetNativeBoost();
            pcm = null;
            unsupportedPcm = false;
            pcmGain = 1;
            this.track = track;
            stopped = false;
            appliedVolume = Float.NaN;
            sessionId = track.getAudioSessionId();
            // Effects do not apply to offloaded playback.
            offloaded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && track.isOffloadedPlayback();
        }

        float baseVolume(boolean enabled) {
            return enabled ? Math.min(1, nativeVolume * volumeScale * nativeBoost) : nativeVolume;
        }

        boolean isPlaying(@Nullable AudioTrack startingTrack) {
            return !stopped && (track == startingTrack
                    || Objects.requireNonNull(track).getPlayState() == AudioTrack.PLAYSTATE_PLAYING);
        }

        boolean writeVolume() {
            if (CastingPatch.setVolume(track, pendingVolume) != AudioTrack.SUCCESS) return false;
            appliedVolume = pendingVolume;
            return true;
        }

        void updateGain() {
            volumeScale = 1.0f;
            pcmGain = 1;
            if (!canAdjust() || track == null || stopped || offloaded || sessionId <= 0) {
                resetNativeBoost();
                releaseEffect();
                return;
            }
            final float requestedBoost = dbToLinear(songBoostDb(songBoostPercent()));
            final float adjustmentDb = Settings.DISABLE_LOUDNESS_NORMALIZATION.get() ? 0.0f
                    : compensationDb(target(), loudness, nativeGain, mode);
            volumeScale = dbToLinear(Math.min(0.0f, adjustmentDb));
            if (!Settings.DISABLE_LOUDNESS_NORMALIZATION.get() && mode == NORMALIZATION_MODE_TRACK
                    && nativeGain != null && Float.isFinite(nativeGain) && nativeGain < 0) {
                // The source is already normalized downstream of PCM. Use its known headroom
                // without limiting the unattenuated samples first. Keep one constant boost
                // multiplier for the fade, rather than clipping each fade volume separately.
                float available = 1 / (dbToLinear(nativeGain) * volumeScale);
                float boost = Math.min(requestedBoost, available);
                nativeBoostTargetMb = Math.max(0, (int) Math.floor(2000 * Math.log10(boost)));
                if (nativeBoostMb != nativeBoostTargetMb) scheduleNativeBoost();
            } else {
                resetNativeBoost();
                pcmGain = requestedBoost;
            }
            standardGainMb = Math.round(Math.max(0.0f, adjustmentDb) * 100.0f);
            if (standardGainMb == 0) { releaseEffect(); return; }
            // Smart loudness remains per session; song boost is per AudioTrack.
            for (Output other : tracks.values()) {
                if (other != this && other.sessionId == sessionId) { releaseEffect(); return; }
            }
            if (effectGainMb != standardGainMb) applyEffect(standardGainMb);
        }

        private void resetNativeBoost() {
            nativeRampGeneration++;
            nativeRampPending = false;
            nativeRamp = null;
            nativeBoost = 1;
            nativeBoostMb = nativeBoostTargetMb = 0;
        }

        private void scheduleNativeBoost() {
            if (nativeRampPending) return;
            if (nativeRamp == null) {
                final int generation = nativeRampGeneration;
                nativeRamp = () -> {
                    synchronized (SmartLoudnessPatch.class) {
                        if (generation != nativeRampGeneration) return;
                        nativeRampPending = false;
                        if (track == null || stopped || !canAdjust()) { resetNativeBoost(); return; }
                        nativeBoostMb += Math.max(-25, Math.min(25, nativeBoostTargetMb - nativeBoostMb));
                        nativeBoost = dbToLinear(nativeBoostMb / 100f);
                        applyVolumes(null, null);
                        if (nativeBoostMb != nativeBoostTargetMb) scheduleNativeBoost();
                    }
                };
            }
            nativeRampPending = true;
            Utils.runOnMainThreadDelayed(nativeRamp, 25);
        }

        private boolean applyEffect(int gainMb) {
            if (gainMb == 0) return clearEffect();
            try {
                if (effect == null) effect = new LoudnessEnhancer(sessionId);
                if (effect.hasControl()) {
                    ((LoudnessEnhancer) effect).setTargetGain(gainMb);
                    if (effect.setEnabled(true) == AudioEffect.SUCCESS) {
                        effectGainMb = gainMb;
                        effectMultiplier = dbToLinear(gainMb / 100.0f);
                        return true;
                    }
                }
                Logger.printDebug(() -> "Could not apply loudness gain to session: " + sessionId);
            } catch (Exception ex) {
                Logger.printException(() -> "updateGain failure", ex);
            }
            clearEffect();
            return false;
        }

        boolean releaseEffect() { return clearEffect(); }

        private boolean clearEffect() {
            if (effect == null) return true;
            try {
                effect.release();
            } catch (Exception ex) {
                Logger.printException(() -> "releaseEffect failure", ex);
                return false;
            }
            effect = null;
            effectGainMb = 0;
            effectMultiplier = 1.0f;
            return true;
        }
    }
}
