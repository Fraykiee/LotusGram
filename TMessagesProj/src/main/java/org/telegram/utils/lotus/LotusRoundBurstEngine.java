package org.telegram.utils.lotus;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.SystemClock;

import org.telegram.utils.settings.SharedSettings;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Live iPhone-style burst effects engine for Round Video recording.
 * Supports 16 effects, combo stacking, customizable duration, origin/trajectory,
 * density, particle scale, and real-time 48kHz PCM audio mixing baked directly
 * into the recorded round video's AAC track + local speaker preview.
 */
public final class LotusRoundBurstEngine {

    public static final int AUDIO_SAMPLE_RATE = 48_000;

    public static final int ORIGIN_AUTO = 0;
    public static final int ORIGIN_BOTTOM = 1;
    public static final int ORIGIN_TOP = 2;
    public static final int ORIGIN_CENTER = 3;
    public static final int ORIGIN_EDGES = 4;
    public static final int ORIGIN_SPIRAL = 5;
    public static final int ORIGIN_CHAOS = 6;

    public enum Effect {
        NONE("", 0),
        POOP("💩", 0xFF8B5A2B),
        FIREWORKS("🎆", 0xFFF59E0B),
        HEARTS("❤️", 0xFFEF4444),
        FIRE("🔥", 0xFFFF6D00),
        CONFETTI("🎉", 0xFFEC4899),
        SNOW("❄️", 0xFF38BDF8),
        LOTUS("🌸", 0xFFF472B6),
        MONEY("💸", 0xFF22C55E),
        LIGHTNING("⚡", 0xFFFACC15),
        SKULL("💀", 0xFF94A3B8),
        LAUGH("😂", 0xFFFBBF24),
        CLOWN("🤡", 0xFFFB7185),
        STARS("⭐", 0xFFFDE047),
        BUBBLES("🫧", 0xFF67E8F9),
        KISS("💋", 0xFFF43F5E),
        RAINBOW("🌈", 0xFFA855F7);

        public final String emoji;
        public final int accent;

        Effect(String emoji, int accent) {
            this.emoji = emoji;
            this.accent = accent;
        }
    }

    private static final int MAX_CONCURRENT_BURSTS = 4;

    private static final class BurstParticle {
        float startX;
        float startY;
        float vx;
        float vy;
        float gravity;
        float sizeRatio;
        float rotStart;
        float rotSpeed;
        float delay;
        float spiralAngle;
        float spiralRadius;
        float spiralSpeed;
        boolean spiralMode;
        int color;
        String glyph;
    }

    private static final class ActiveBurst {
        final Effect effect;
        final long startTimeMs;
        final long durationMs;
        final BurstParticle[] particles;

        ActiveBurst(Effect effect, long startTimeMs, long durationMs, BurstParticle[] particles) {
            this.effect = effect;
            this.startTimeMs = startTimeMs;
            this.durationMs = durationMs;
            this.particles = particles;
        }
    }

    private static final class ActiveAudioClip {
        final short[] pcm;
        int offset;

        ActiveAudioClip(short[] pcm) {
            this.pcm = pcm;
            this.offset = 0;
        }
    }

    private static final int[] CONFETTI_COLORS = {
            0xFFFF3B30, 0xFFFFCC00, 0xFF34C759, 0xFF007AFF, 0xFFAF52DE, 0xFFFF2D55
    };

    private static final List<ActiveBurst> activeBursts = new ArrayList<>();
    private static final List<ActiveAudioClip> activeAudioClips = new ArrayList<>();
    private static final Object LOCK = new Object();
    private static final Object AUDIO_LOCK = new Object();

    private static final ExecutorService SOUND_EXECUTOR = createSoundExecutor();

    private static ExecutorService createSoundExecutor() {
        ThreadPoolExecutor ex = new ThreadPoolExecutor(
                0, 2, 15L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(4),
                r -> {
                    Thread t = new Thread(r, "LotusBurstSoundPreview");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy()
        );
        return ex;
    }

    private static final class RenderScratch {
        final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final ArrayList<ActiveBurst> snapshot = new ArrayList<>(MAX_CONCURRENT_BURSTS);
        Canvas offscreenCanvas;
        Bitmap boundBitmap;

        RenderScratch() {
            textPaint.setTextAlign(Paint.Align.CENTER);
        }
    }

    private static final ThreadLocal<RenderScratch> RENDER_SCRATCH = new ThreadLocal<RenderScratch>() {
        @Override
        protected RenderScratch initialValue() {
            return new RenderScratch();
        }
    };

    public static void triggerRandom() {
        Effect[] values = Effect.values();
        if (values.length <= 1) return;
        int idx = 1 + new Random().nextInt(values.length - 1);
        trigger(values[idx]);
    }

    public static void trigger(Effect effect) {
        if (effect == null || effect == Effect.NONE) {
            clear();
            return;
        }
        long durationMs = Math.max(1000L, Math.min(10000L, SharedSettings.lotusRoundBurstDurationMs.get()));
        int originMode = SharedSettings.lotusRoundBurstOrigin.get();
        int densityLevel = SharedSettings.lotusRoundBurstDensity.get();
        int scaleLevel = SharedSettings.lotusRoundBurstScale.get();
        boolean comboMode = SharedSettings.lotusRoundBurstComboMode.get();

        int count;
        switch (densityLevel) {
            case 0: count = 14; break;
            case 2: count = 46; break;
            case 3: count = 68; break;
            case 1:
            default: count = 28; break;
        }
        float scaleMul;
        switch (scaleLevel) {
            case 0: scaleMul = 0.75f; break;
            case 2: scaleMul = 1.35f; break;
            case 1:
            default: scaleMul = 1.0f; break;
        }

        Random rnd = new Random();
        BurstParticle[] arr = new BurstParticle[count];
        for (int i = 0; i < count; i++) {
            BurstParticle p = new BurstParticle();
            p.delay = rnd.nextFloat() * Math.min(0.6f, (durationMs / 1000f) * 0.22f);
            p.rotStart = rnd.nextFloat() * 360f;
            p.rotSpeed = (rnd.nextBoolean() ? 1f : -1f) * (80f + rnd.nextFloat() * 260f);
            p.sizeRatio = (0.082f + rnd.nextFloat() * 0.075f) * scaleMul;
            p.color = CONFETTI_COLORS[rnd.nextInt(CONFETTI_COLORS.length)];
            p.glyph = pickGlyph(effect, i);

            applyTrajectory(p, effect, originMode, i, count, rnd);
            arr[i] = p;
        }

        long now = SystemClock.uptimeMillis();
        ActiveBurst burst = new ActiveBurst(effect, now, durationMs, arr);
        synchronized (LOCK) {
            if (!comboMode) {
                activeBursts.clear();
            } else {
                while (activeBursts.size() >= MAX_CONCURRENT_BURSTS) {
                    activeBursts.remove(0);
                }
            }
            activeBursts.add(burst);
        }

        if (SharedSettings.lotusRoundBurstSoundEnabled.get()) {
            float vol = Math.max(0.05f, Math.min(1.0f, SharedSettings.lotusRoundBurstSoundVolume.get() / 100f));
            short[] pcm = synthesizeSoundPcm48k(effect, vol);
            synchronized (AUDIO_LOCK) {
                if (activeAudioClips.size() >= 4) {
                    activeAudioClips.remove(0);
                }
                activeAudioClips.add(new ActiveAudioClip(pcm));
            }
            playPcmOnSpeakerAsync(pcm);
        }
    }

    private static String pickGlyph(Effect effect, int i) {
        switch (effect) {
            case FIREWORKS: return (i % 3 == 0) ? "✨" : ((i % 3 == 1) ? "🎆" : "💥");
            case HEARTS: return (i % 3 == 0) ? "💖" : ((i % 3 == 1) ? "❤️" : "💕");
            case FIRE: return (i % 4 == 0) ? "✨" : "🔥";
            case CONFETTI: return (i % 2 == 0) ? "🎊" : "🎉";
            case SNOW: return (i % 4 == 0) ? "🌨️" : "❄️";
            case LOTUS: return (i % 3 == 0) ? "🌺" : "🌸";
            case MONEY: return (i % 3 == 0) ? "💵" : ((i % 3 == 1) ? "💸" : "💰");
            case LIGHTNING: return (i % 3 == 0) ? "💥" : "⚡";
            case SKULL: return (i % 3 == 0) ? "☠️" : "💀";
            case LAUGH: return (i % 2 == 0) ? "🤣" : "😂";
            case CLOWN: return (i % 3 == 0) ? "🎈" : "🤡";
            case STARS: return (i % 3 == 0) ? "🌟" : ((i % 3 == 1) ? "⭐" : "✨");
            case BUBBLES: return (i % 3 == 0) ? "💧" : "🫧";
            case KISS: return (i % 3 == 0) ? "😘" : "💋";
            case RAINBOW: return (i % 3 == 0) ? "✨" : ((i % 3 == 1) ? "🌈" : "🦄");
            default: return effect.emoji;
        }
    }

    private static void applyTrajectory(BurstParticle p, Effect effect, int originMode, int i, int count, Random rnd) {
        int mode = originMode;
        if (mode == ORIGIN_AUTO) {
            switch (effect) {
                case POOP:
                case FIREWORKS:
                case LIGHTNING:
                case CLOWN:
                    mode = ORIGIN_CENTER;
                    break;
                case HEARTS:
                case FIRE:
                case BUBBLES:
                case KISS:
                    mode = ORIGIN_BOTTOM;
                    break;
                case SNOW:
                case CONFETTI:
                case MONEY:
                case LOTUS:
                    mode = ORIGIN_TOP;
                    break;
                case STARS:
                case RAINBOW:
                    mode = ORIGIN_SPIRAL;
                    break;
                case SKULL:
                case LAUGH:
                default:
                    mode = ORIGIN_EDGES;
                    break;
            }
        }

        switch (mode) {
            case ORIGIN_BOTTOM: {
                p.startX = 0.10f + rnd.nextFloat() * 0.80f;
                p.startY = 1.06f + rnd.nextFloat() * 0.14f;
                p.vx = (rnd.nextFloat() - 0.5f) * 0.26f;
                p.vy = -(0.38f + rnd.nextFloat() * 0.48f);
                p.gravity = -0.04f;
                break;
            }
            case ORIGIN_TOP: {
                p.startX = 0.08f + rnd.nextFloat() * 0.84f;
                p.startY = -0.06f - rnd.nextFloat() * 0.20f;
                p.vx = (rnd.nextFloat() - 0.5f) * 0.30f;
                p.vy = 0.28f + rnd.nextFloat() * 0.42f;
                p.gravity = 0.16f;
                break;
            }
            case ORIGIN_EDGES: {
                double edgeAngle = (i / (float) Math.max(1, count)) * Math.PI * 2.0 + (rnd.nextFloat() - 0.5f) * 0.3f;
                float r = 0.62f + rnd.nextFloat() * 0.12f;
                p.startX = 0.5f + (float) Math.cos(edgeAngle) * r;
                p.startY = 0.5f + (float) Math.sin(edgeAngle) * r;
                float spd = 0.28f + rnd.nextFloat() * 0.36f;
                p.vx = -(float) Math.cos(edgeAngle) * spd;
                p.vy = -(float) Math.sin(edgeAngle) * spd;
                p.gravity = 0.06f;
                break;
            }
            case ORIGIN_SPIRAL: {
                p.spiralMode = true;
                p.spiralAngle = (float) ((i / (float) Math.max(1, count)) * Math.PI * 2.0);
                p.spiralRadius = 0.06f + rnd.nextFloat() * 0.12f;
                p.spiralSpeed = (rnd.nextBoolean() ? 1f : -1f) * (2.6f + rnd.nextFloat() * 2.0f);
                p.vx = 0.18f + rnd.nextFloat() * 0.22f; // radial expansion speed
                break;
            }
            case ORIGIN_CHAOS: {
                p.startX = 0.10f + rnd.nextFloat() * 0.80f;
                p.startY = 0.10f + rnd.nextFloat() * 0.80f;
                double a = rnd.nextDouble() * Math.PI * 2.0;
                float spd = 0.12f + rnd.nextFloat() * 0.30f;
                p.vx = (float) Math.cos(a) * spd;
                p.vy = (float) Math.sin(a) * spd;
                p.gravity = (rnd.nextFloat() - 0.5f) * 0.18f;
                break;
            }
            case ORIGIN_CENTER:
            default: {
                double a = rnd.nextDouble() * Math.PI * 2.0;
                float spd = 0.28f + rnd.nextFloat() * 0.52f;
                if (effect == Effect.FIREWORKS && originMode == ORIGIN_AUTO) {
                    boolean secondBurst = i >= count / 2;
                    p.startX = secondBurst ? 0.68f : 0.34f;
                    p.startY = secondBurst ? 0.36f : 0.44f;
                    p.delay = secondBurst ? 0.35f + rnd.nextFloat() * 0.2f : rnd.nextFloat() * 0.12f;
                    p.vx = (float) Math.cos(a) * spd;
                    p.vy = (float) Math.sin(a) * spd;
                    p.gravity = 0.24f;
                } else {
                    p.startX = 0.5f + (rnd.nextFloat() - 0.5f) * 0.14f;
                    p.startY = 0.5f + (rnd.nextFloat() - 0.5f) * 0.14f;
                    p.vx = (float) Math.cos(a) * spd;
                    p.vy = (float) Math.sin(a) * spd - 0.16f;
                    p.gravity = 0.32f;
                }
                break;
            }
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            activeBursts.clear();
        }
        synchronized (AUDIO_LOCK) {
            activeAudioClips.clear();
        }
    }

    public static boolean isActive() {
        long now = SystemClock.uptimeMillis();
        synchronized (LOCK) {
            if (activeBursts.isEmpty()) return false;
            for (int i = activeBursts.size() - 1; i >= 0; i--) {
                ActiveBurst b = activeBursts.get(i);
                if (now - b.startTimeMs >= b.durationMs) {
                    activeBursts.remove(i);
                }
            }
            return !activeBursts.isEmpty();
        }
    }

    public static void renderToCanvas(Canvas canvas, int width, int height) {
        if (width <= 0 || height <= 0) return;
        long now = SystemClock.uptimeMillis();
        RenderScratch scratch = RENDER_SCRATCH.get();
        if (scratch == null) return;
        ArrayList<ActiveBurst> snapshot = scratch.snapshot;
        snapshot.clear();
        synchronized (LOCK) {
            if (activeBursts.isEmpty()) return;
            for (int i = activeBursts.size() - 1; i >= 0; i--) {
                ActiveBurst b = activeBursts.get(i);
                if (now - b.startTimeMs >= b.durationMs) {
                    activeBursts.remove(i);
                }
            }
            if (activeBursts.isEmpty()) return;
            snapshot.addAll(activeBursts);
        }

        Paint textPaint = scratch.textPaint;
        Paint sparkPaint = scratch.sparkPaint;
        int minDim = Math.min(width, height);

        for (int bIdx = 0; bIdx < snapshot.size(); bIdx++) {
            ActiveBurst burst = snapshot.get(bIdx);
            long elapsedMs = now - burst.startTimeMs;
            if (elapsedMs < 0 || elapsedMs >= burst.durationMs) continue;

            float elapsedSec = elapsedMs / 1000f;
            long fadeWindow = Math.min(700L, burst.durationMs / 3L);
            float globalFade = elapsedMs > (burst.durationMs - fadeWindow)
                    ? Math.max(0f, (burst.durationMs - elapsedMs) / (float) fadeWindow)
                    : 1f;

            BurstParticle[] arr = burst.particles;
            for (int i = 0; i < arr.length; i++) {
                BurstParticle p = arr[i];
                float t = elapsedSec - p.delay;
                if (t <= 0f) continue;

                float popIn = Math.min(1f, t / 0.18f);
                float x;
                float y;
                if (p.spiralMode) {
                    float ang = p.spiralAngle + p.spiralSpeed * t;
                    float rad = p.spiralRadius + p.vx * t;
                    x = (0.5f + (float) Math.cos(ang) * rad) * width;
                    y = (0.5f + (float) Math.sin(ang) * rad) * height;
                } else {
                    x = (p.startX + p.vx * t) * width;
                    y = (p.startY + p.vy * t + 0.5f * p.gravity * t * t) * height;
                }

                float angle = p.rotStart + p.rotSpeed * t;
                int alpha = (int) (255 * popIn * globalFade);
                if (alpha <= 2) continue;

                canvas.save();
                canvas.translate(x, y);
                canvas.rotate(angle);

                if (burst.effect == Effect.FIREWORKS || burst.effect == Effect.CONFETTI || burst.effect == Effect.RAINBOW) {
                    sparkPaint.setColor(p.color);
                    sparkPaint.setAlpha(alpha);
                    float r = minDim * 0.018f * popIn;
                    canvas.drawCircle(0, 0, r, sparkPaint);
                }

                textPaint.setTextSize(minDim * p.sizeRatio * (0.65f + 0.35f * popIn));
                textPaint.setAlpha(alpha);
                canvas.drawText(p.glyph, 0, textPaint.getTextSize() * 0.35f, textPaint);
                canvas.restore();
            }
        }
    }

    public static void renderIntoBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return;
        bmp.eraseColor(Color.TRANSPARENT);
        RenderScratch scratch = RENDER_SCRATCH.get();
        Canvas c;
        if (scratch != null) {
            if (scratch.offscreenCanvas == null || scratch.boundBitmap != bmp) {
                scratch.offscreenCanvas = new Canvas(bmp);
                scratch.boundBitmap = bmp;
            }
            c = scratch.offscreenCanvas;
        } else {
            c = new Canvas(bmp);
        }
        renderToCanvas(c, bmp.getWidth(), bmp.getHeight());
    }

    /**
     * Mixes active burst sound effects directly into the 48kHz 16-bit mono PCM buffer
     * captured from AudioRecord before AAC encoding, so effects are heard inside the recorded video.
     */
    public static void mixIntoRecordedPcm(ByteBuffer pcmBuffer, int bytesRead) {
        if (pcmBuffer == null || bytesRead < 2) return;
        synchronized (AUDIO_LOCK) {
            if (activeAudioClips.isEmpty()) return;
            int sampleCount = bytesRead / 2;
            ByteOrder prevOrder = pcmBuffer.order();
            pcmBuffer.order(ByteOrder.LITTLE_ENDIAN);
            int basePos = pcmBuffer.position();

            for (int s = 0; s < sampleCount; s++) {
                int byteIdx = basePos + s * 2;
                int mixed = pcmBuffer.getShort(byteIdx);
                for (int c = 0; c < activeAudioClips.size(); c++) {
                    ActiveAudioClip clip = activeAudioClips.get(c);
                    if (clip.offset < clip.pcm.length) {
                        mixed += clip.pcm[clip.offset++];
                    }
                }
                if (mixed > 32767) mixed = 32767;
                else if (mixed < -32768) mixed = -32768;
                pcmBuffer.putShort(byteIdx, (short) mixed);
            }

            for (int c = activeAudioClips.size() - 1; c >= 0; c--) {
                if (activeAudioClips.get(c).offset >= activeAudioClips.get(c).pcm.length) {
                    activeAudioClips.remove(c);
                }
            }
            pcmBuffer.order(prevOrder);
        }
    }

    private static short[] synthesizeSoundPcm48k(Effect effect, float volume) {
        final int sr = AUDIO_SAMPLE_RATE;
        final float durationSec = (effect == Effect.FIREWORKS || effect == Effect.LIGHTNING || effect == Effect.RAINBOW)
                ? 0.65f : 0.48f;
        final int numSamples = (int) (sr * durationSec);
        short[] pcm = new short[numSamples];
        Random rnd = new Random();
        double gain = 24000.0 * volume;

        for (int i = 0; i < numSamples; i++) {
            float time = i / (float) sr;
            float env = (float) Math.sin(Math.min(1f, time / 0.015f) * Math.PI * 0.5)
                    * (float) Math.exp(-time * 4.5);
            double sample = 0.0;

            switch (effect) {
                case POOP: {
                    double freq = 265.0 - 165.0 * (time / durationSec) + 32.0 * Math.sin(2.0 * Math.PI * 19.0 * time);
                    sample = Math.sin(2.0 * Math.PI * freq * time) * 0.72 + (rnd.nextDouble() * 2.0 - 1.0) * 0.22;
                    break;
                }
                case FIREWORKS: {
                    double boom = Math.sin(2.0 * Math.PI * (115.0 - 65.0 * time) * time) * Math.exp(-time * 7.5);
                    double crackle = (rnd.nextDouble() * 2.0 - 1.0) * (time > 0.07f ? 0.58 : 0.25);
                    sample = boom * 0.75 + crackle * 0.48;
                    break;
                }
                case HEARTS:
                case LOTUS: {
                    double f1 = effect == Effect.HEARTS ? 523.25 : 587.33;
                    double f2 = effect == Effect.HEARTS ? 659.25 : 880.0;
                    double f = time < 0.16f ? f1 : f2;
                    sample = (Math.sin(2.0 * Math.PI * f * time) + 0.35 * Math.sin(2.0 * Math.PI * f * 2.0 * time)) * 0.55;
                    break;
                }
                case FIRE: {
                    double noise = (rnd.nextDouble() * 2.0 - 1.0);
                    sample = noise * 0.48 + Math.sin(2.0 * Math.PI * (150.0 + 40.0 * Math.sin(12.0 * time)) * time) * 0.35;
                    break;
                }
                case MONEY: {
                    double f = time < 0.12f ? 1046.5 : 1567.98;
                    sample = (Math.sin(2.0 * Math.PI * f * time) + 0.45 * Math.sin(2.0 * Math.PI * f * 2.0 * time)) * 0.52;
                    break;
                }
                case SNOW: {
                    sample = (Math.sin(2.0 * Math.PI * 1318.5 * time) + 0.5 * Math.sin(2.0 * Math.PI * 1760.0 * time)) * 0.48;
                    break;
                }
                case LIGHTNING: {
                    double zap = (rnd.nextDouble() * 2.0 - 1.0) * (time < 0.12f ? 0.9 : 0.35);
                    double thunder = Math.sin(2.0 * Math.PI * (85.0 - 40.0 * time) * time) * 0.7;
                    sample = zap * 0.55 + thunder * 0.65;
                    break;
                }
                case SKULL: {
                    // Dramatic low bass drop
                    double f = 140.0 * Math.exp(-time * 3.0) + 42.0;
                    sample = Math.tanh(Math.sin(2.0 * Math.PI * f * time) * 2.2) * 0.75;
                    break;
                }
                case LAUGH: {
                    // Bouncy "ha-ha-ha" 3-pulse synth
                    float pulse = (float) Math.max(0.0, Math.sin(Math.PI * (time * 9.0)));
                    double f = 440.0 + 180.0 * pulse;
                    sample = Math.sin(2.0 * Math.PI * f * time) * pulse * 0.7;
                    break;
                }
                case CLOWN: {
                    // Classic dual honk "beep-beep!"
                    boolean second = time > 0.22f;
                    double f = second ? 490.0 : 390.0;
                    double sq = Math.sin(2.0 * Math.PI * f * time) + 0.45 * Math.sin(2.0 * Math.PI * f * 3.0 * time);
                    double gate = (time < 0.16f || (time > 0.22f && time < 0.42f)) ? 1.0 : 0.0;
                    sample = sq * gate * 0.55;
                    break;
                }
                case STARS:
                case RAINBOW: {
                    double[] notes = {523.25, 659.25, 783.99, 1046.5, 1318.5};
                    int nIdx = Math.min(notes.length - 1, (int) ((time / durationSec) * notes.length));
                    double f = notes[nIdx];
                    sample = (Math.sin(2.0 * Math.PI * f * time) + 0.3 * Math.sin(2.0 * Math.PI * f * 2.0 * time)) * 0.55;
                    break;
                }
                case BUBBLES: {
                    // Rapid rising pitch pops
                    float seg = (time * 8.0f) % 1.0f;
                    double f = 320.0 + seg * 720.0;
                    sample = Math.sin(2.0 * Math.PI * f * time) * (1.0 - seg) * 0.65;
                    break;
                }
                case KISS: {
                    double pop = (time < 0.05f) ? Math.sin(2.0 * Math.PI * (900.0 - 600.0 * (time / 0.05f)) * time) * 0.85 : 0.0;
                    double sparkle = Math.sin(2.0 * Math.PI * 1174.66 * time) * Math.exp(-time * 6.0) * 0.35;
                    sample = pop + sparkle;
                    break;
                }
                case CONFETTI:
                default: {
                    double pop = (time < 0.04f ? (rnd.nextDouble() * 2.0 - 1.0) * 0.85 : 0.0);
                    double chord = (Math.sin(2.0 * Math.PI * 523.25 * time)
                            + Math.sin(2.0 * Math.PI * 659.25 * time)
                            + Math.sin(2.0 * Math.PI * 783.99 * time)) * 0.26;
                    sample = pop + chord;
                    break;
                }
            }
            int val = (int) Math.max(-32767, Math.min(32767, sample * env * gain));
            pcm[i] = (short) val;
        }
        return pcm;
    }

    private static void playPcmOnSpeakerAsync(short[] pcm) {
        SOUND_EXECUTOR.execute(() -> {
            AudioTrack track = null;
            try {
                int bufSize = Math.max(pcm.length * 2, AudioTrack.getMinBufferSize(
                        AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
                if (Build.VERSION.SDK_INT >= 21) {
                    track = new AudioTrack(
                            new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                    .build(),
                            new AudioFormat.Builder()
                                    .setSampleRate(AUDIO_SAMPLE_RATE)
                                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                    .build(),
                            bufSize,
                            AudioTrack.MODE_STATIC,
                            AudioManager.AUDIO_SESSION_ID_GENERATE);
                } else {
                    track = new AudioTrack(AudioManager.STREAM_MUSIC, AUDIO_SAMPLE_RATE,
                            AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                            bufSize, AudioTrack.MODE_STATIC);
                }
                track.write(pcm, 0, pcm.length);
                track.play();
                long waitMs = (long) ((pcm.length * 1000L) / AUDIO_SAMPLE_RATE) + 90L;
                Thread.sleep(waitMs);
            } catch (Throwable ignore) {
            } finally {
                if (track != null) {
                    try {
                        track.stop();
                        track.release();
                    } catch (Throwable ignore) {
                    }
                }
            }
        });
    }
}
