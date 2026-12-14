/* Copyright 2026 Morphe. See NOTICE for GPLv3 Section 7 terms. */
package app.morphe.extension.music.patches;

import android.media.AudioFormat;
import android.media.AudioTrack;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Per-output, stereo-linked peak protection. No added samples, delay, worker or session effect. */
final class SongBoostPcm {
    static final float CEILING = 0.9885531f; // -0.1 dBFS.
    private static final int BUFFER_BYTES = 8192;
    interface Writer { int write(ByteBuffer buffer, int bytes, int mode); }
    private final Writer writer;
    private final int channels, encoding, sampleBytes, frameBytes, rampFrames;
    private final float release;
    private final ByteBuffer output;
    private ByteBuffer input;
    private int inputPosition;
    private float gain = 1, target = 1, increment, limiter = 1;
    private int ramp;
    private volatile boolean resetRequested;

    SongBoostPcm(AudioTrack track) {
        this(track::write, track.getSampleRate(), track.getChannelCount(), track.getAudioFormat());
    }

    SongBoostPcm(Writer writer, int rate, int channelCount, int format) {
        this.writer = writer;
        channels = channelCount;
        encoding = format;
        sampleBytes = switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT -> 1;
            case AudioFormat.ENCODING_PCM_16BIT -> 2;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3;
            case AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4;
            default -> 0;
        };
        frameBytes = sampleBytes * channels;
        if (channels < 1 || channels > 8 || sampleBytes == 0 || rate <= 0) {
            throw new IllegalArgumentException("Unsupported PCM output");
        }
        rampFrames = Math.max(1, rate / 10); // 100 ms, advanced only by actual audio.
        release = (float) (1 - Math.exp(-1.0 / (rate * .060)));
        output = ByteBuffer.allocateDirect(BUFFER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        output.limit(0);
    }

    void reset() { resetRequested = true; }

    private float sample(ByteBuffer b, int p) {
        return switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT -> ((b.get(p) & 255) - 128) / 128f;
            case AudioFormat.ENCODING_PCM_16BIT -> b.getShort(p) / 32768f;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED ->
                    ((b.get(p) & 255) | ((b.get(p + 1) & 255) << 8) | (b.get(p + 2) << 16)) / 8388608f;
            case AudioFormat.ENCODING_PCM_32BIT -> b.getInt(p) / 2147483648f;
            default -> {
                float value = b.getFloat(p);
                yield Float.isFinite(value) ? value : 0;
            }
        };
    }

    private void sample(int p, float value) {
        switch (encoding) {
            case AudioFormat.ENCODING_PCM_8BIT -> output.put(p, (byte) (Math.round(value * 128) + 128));
            case AudioFormat.ENCODING_PCM_16BIT -> output.putShort(p, (short) Math.round(value * 32768));
            case AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                int v = Math.round(value * 8388608);
                output.put(p, (byte) v); output.put(p + 1, (byte) (v >> 8)); output.put(p + 2, (byte) (v >> 16));
            }
            case AudioFormat.ENCODING_PCM_32BIT -> output.putInt(p, (int) Math.max(Integer.MIN_VALUE,
                    Math.min(Integer.MAX_VALUE, Math.round(value * 2147483648.0))));
            default -> output.putFloat(p, value);
        }
    }

    int write(ByteBuffer source, int bytes, int mode, float requested) {
        if (source == null || bytes <= 0 || bytes > source.remaining()
                || bytes % frameBytes != 0 || mode != AudioTrack.WRITE_BLOCKING && mode != AudioTrack.WRITE_NON_BLOCKING) {
            return writer.write(source, bytes, mode);
        }
        if (resetRequested || input != null && (input != source || source.position() != inputPosition)) {
            input = null;
            output.limit(0);
            gain = target = limiter = 1;
            ramp = 0;
            resetRequested = false;
        }
        if (input == null) {
            if (requested == 1 && gain == 1 && limiter == 1) return writer.write(source, bytes, mode);
            int count = Math.min(Math.min(bytes, source.remaining()), output.capacity());
            count -= count % frameBytes;
            if (count == 0) return writer.write(source, bytes, mode);
            if (requested != target) {
                target = requested;
                ramp = rampFrames;
                increment = (target - gain) / ramp;
            }
            int start = source.position();
            ByteOrder order = source.order();
            source.order(ByteOrder.LITTLE_ENDIAN);
            output.clear();
            try {
                for (int offset = 0; offset < count; offset += frameBytes) {
                    if (ramp > 0) { gain += increment; if (--ramp == 0) gain = target; }
                    float peak = 0;
                    for (int c = 0; c < channels; c++) peak = Math.max(peak, Math.abs(sample(source, start + offset + c * sampleBytes)));
                    peak *= gain;
                    float desired = gain == 1 && target == 1 ? 1 : peak > CEILING ? CEILING / peak : 1;
                    limiter = Math.min(desired, limiter + (1 - limiter) * release);
                    if (1 - limiter < .000001f) limiter = 1;
                    float factor = gain * limiter;
                    for (int c = 0; c < channels; c++) sample(offset + c * sampleBytes, sample(source, start + offset + c * sampleBytes) * factor);
                }
            } finally { source.order(order); }
            output.position(0);
            output.limit(count);
            input = source;
            inputPosition = start;
        }
        // Retain the processed bytes on short/zero writes. Never amplify a retry twice.
        int limit = output.limit();
        int count = Math.min(Math.min(bytes, source.remaining()), output.remaining());
        output.limit(output.position() + count);
        int written;
        try { written = writer.write(output, count, mode); }
        finally { output.limit(limit); }
        if (written > 0) {
            source.position(source.position() + written);
            inputPosition += written;
        }
        if (!output.hasRemaining()) input = null;
        return written;
    }
}
