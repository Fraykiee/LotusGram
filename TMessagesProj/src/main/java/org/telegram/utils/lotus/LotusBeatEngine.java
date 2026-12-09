package org.telegram.utils.lotus;

import android.os.SystemClock;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;

import java.nio.ByteBuffer;

/**
 * Lightweight lock-free real-time PCM beat and energy tracker fed from ExoPlayer's TeeAudioProcessor.
 * Used by {@link org.telegram.ui.Components.lotus.LotusModernPlayerView} for beat-reactive lighting.
 */
public final class LotusBeatEngine {

    private static volatile long lastConsumerPingMs;
    private static volatile long lastPcmMs;
    private static volatile float rawEnergy;
    private static volatile float rawBeat;

    private static float emaEnergy = 0.08f;
    private static float emaSlowBass = 0.08f;
    private static float smoothedEnergy;
    private static float smoothedBeat;
    private static float bassAccumulator;

    private LotusBeatEngine() {
    }

    public static void pingConsumer() {
        lastConsumerPingMs = SystemClock.uptimeMillis();
    }

    public static boolean isInterested() {
        return SystemClock.uptimeMillis() - lastConsumerPingMs < 1200L;
    }

    public static void reset() {
        rawEnergy = 0f;
        rawBeat = 0f;
        smoothedEnergy = 0f;
        smoothedBeat = 0f;
        emaEnergy = 0.08f;
        emaSlowBass = 0.08f;
    }

    /**
     * Analyzes incoming PCM bytes using absolute reads without advancing buffer position.
     */
    public static void onAudioBuffer(ByteBuffer buffer, boolean playing, int channelCount, int encoding) {
        if (!playing || buffer == null || buffer == AudioProcessor.EMPTY_BUFFER) {
            rawEnergy = 0f;
            rawBeat = 0f;
            return;
        }
        final int pos = buffer.position();
        final int limit = buffer.limit();
        final int bytes = limit - pos;
        if (bytes < 4) {
            return;
        }
        // Fast path for 16-bit PCM (default ExoPlayer output); gracefully subsample other encodings
        if (encoding != C.ENCODING_PCM_16BIT && encoding != 0 && encoding != 2) {
            return;
        }

        final int ch = Math.max(1, channelCount);
        final int frameBytes = ch * 2;
        final int strideFrames = Math.max(1, (bytes / frameBytes) / 64);
        final int stepBytes = frameBytes * strideFrames;

        double sumSq = 0.0;
        double bassSq = 0.0;
        float lp = bassAccumulator;
        int samples = 0;

        for (int i = pos; i + 1 < limit; i += stepBytes) {
            short s = (short) ((buffer.get(i) & 0xff) | (buffer.get(i + 1) << 8));
            float norm = s / 32768f;
            lp += 0.18f * (norm - lp);
            sumSq += norm * norm;
            bassSq += lp * lp;
            samples++;
        }
        bassAccumulator = lp;
        if (samples == 0) {
            return;
        }

        float rms = (float) Math.sqrt(sumSq / samples);
        float bassRms = (float) Math.sqrt(bassSq / samples);

        // Adaptive envelope normalizer so quiet and loud masters both pulse nicely
        emaEnergy = emaEnergy * 0.96f + rms * 0.04f;
        emaSlowBass = emaSlowBass * 0.94f + bassRms * 0.06f;

        float normEnergy = Math.min(1f, rms / Math.max(0.06f, emaEnergy * 1.45f));
        float transientDelta = Math.max(0f, (bassRms - emaSlowBass * 1.05f) / Math.max(0.035f, emaSlowBass));
        float transientBeat = Math.min(1f, transientDelta * 1.15f + normEnergy * 0.35f);

        rawEnergy = normEnergy;
        rawBeat = transientBeat;
        lastPcmMs = SystemClock.uptimeMillis();
    }

    /**
     * Steps UI smoothing on draw tick and returns current beat pulse in [0, 1].
     */
    public static float sampleBeat(boolean isPlaying) {
        long now = SystemClock.uptimeMillis();
        if (!isPlaying || now - lastPcmMs > 320L) {
            smoothedBeat += (0f - smoothedBeat) * 0.16f;
            smoothedEnergy += (0f - smoothedEnergy) * 0.16f;
            if (smoothedBeat < 0.002f) smoothedBeat = 0f;
            if (smoothedEnergy < 0.002f) smoothedEnergy = 0f;
            return smoothedBeat;
        }
        float targetBeat = rawBeat;
        float rateBeat = targetBeat > smoothedBeat ? 0.45f : 0.11f;
        smoothedBeat += (targetBeat - smoothedBeat) * rateBeat;

        float targetEnergy = rawEnergy;
        float rateEnergy = targetEnergy > smoothedEnergy ? 0.32f : 0.10f;
        smoothedEnergy += (targetEnergy - smoothedEnergy) * rateEnergy;
        return Math.min(1f, Math.max(0f, smoothedBeat));
    }

    public static float getSmoothedEnergy() {
        return Math.min(1f, Math.max(0f, smoothedEnergy));
    }
}
