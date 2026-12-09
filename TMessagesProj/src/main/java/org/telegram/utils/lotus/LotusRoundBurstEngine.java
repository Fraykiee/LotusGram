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
 * Live iPhone-style burst, weather, and lens-throw effects engine for Round Video recording.
 * Supports 26 effects (rain, thunderstorm with zigzag lightning, lens-throw splat + drip,
 * shockwave bomb, camera flash, etc.), combo stacking, 8 trajectories, customizable
 * duration/density/scale, and layered 48kHz PCM SFX baked directly into the recorded MP4 audio.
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
    public static final int ORIGIN_THROW = 7;

    public enum Effect {
        NONE("", 0),
        POOP("💩", 0xFF8B5A2B),
        TOMATO("🍅", 0xFFEF4444),
        EGG("🥚", 0xFFFDE047),
        CAKE("🎂", 0xFFF472B6),
        SNOWBALL("⛄", 0xFFBAE6FD),
        RAIN("🌧", 0xFF60A5FA),
        STORM("⛈", 0xFFFACC15),
        LIGHTNING("⚡", 0xFFFDE047),
        BOMB("💣", 0xFFFF6D00),
        FLASH("📸", 0xFFFFFFFF),
        FIREWORKS("🎆", 0xFFF59E0B),
        HEARTS("❤️", 0xFFEF4444),
        FIRE("🔥", 0xFFFF6D00),
        CONFETTI("🎉", 0xFFEC4899),
        SNOW("❄️", 0xFF38BDF8),
        LOTUS("🌸", 0xFFF472B6),
        MONEY("💸", 0xFF22C55E),
        SKULL("💀", 0xFF94A3B8),
        LAUGH("😂", 0xFFFBBF24),
        CLOWN("🤡", 0xFFFB7185),
        STARS("⭐", 0xFFFDE047),
        BUBBLES("🫧", 0xFF67E8F9),
        KISS("💋", 0xFFF43F5E),
        RAINBOW("🌈", 0xFFA855F7),
        GHOST("👻", 0xFFE2E8F0),
        BUTTERFLY("🦋", 0xFF38BDF8),
        UFO("🛸", 0xFF4ADE80),
        DIAMOND("💎", 0xFF38BDF8),
        MUSIC("🎵", 0xFFC084FC);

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
        boolean rainStreak;
        boolean throwMain;
        boolean throwSplat;
        float targetX;
        float targetY;
        int color;
        String glyph;
    }

    private static final class ActiveBurst {
        final Effect effect;
        final long startTimeMs;
        final long durationMs;
        final int resolvedMode;
        final float boltSeedX;
        final BurstParticle[] particles;

        ActiveBurst(Effect effect, long startTimeMs, long durationMs, int resolvedMode, float boltSeedX, BurstParticle[] particles) {
            this.effect = effect;
            this.startTimeMs = startTimeMs;
            this.durationMs = durationMs;
            this.resolvedMode = resolvedMode;
            this.boltSeedX = boltSeedX;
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
        return new ThreadPoolExecutor(
                0, 2, 15L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(4),
                r -> {
                    Thread t = new Thread(r, "LotusBurstSoundPreview");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy()
        );
    }

    private static final class RenderScratch {
        final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final ArrayList<ActiveBurst> snapshot = new ArrayList<>(MAX_CONCURRENT_BURSTS);
        Canvas offscreenCanvas;
        Bitmap boundBitmap;

        RenderScratch() {
            textPaint.setTextAlign(Paint.Align.CENTER);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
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

        int resolvedMode = resolveOriginMode(effect, originMode);
        int count;
        switch (densityLevel) {
            case 0: count = 16; break;
            case 2: count = 48; break;
            case 3: count = 72; break;
            case 1:
            default: count = 30; break;
        }
        if (effect == Effect.RAIN || effect == Effect.STORM) {
            count = Math.min(90, count + 24);
        } else if (resolvedMode == ORIGIN_THROW) {
            count = Math.min(26, Math.max(14, count / 2));
        }

        float scaleMul;
        switch (scaleLevel) {
            case 0: scaleMul = 0.75f; break;
            case 2: scaleMul = 1.35f; break;
            case 1:
            default: scaleMul = 1.0f; break;
        }

        Random rnd = new Random();
        float throwTargetX = 0.34f + rnd.nextFloat() * 0.32f;
        float throwTargetY = 0.34f + rnd.nextFloat() * 0.28f;
        BurstParticle[] arr = new BurstParticle[count];

        for (int i = 0; i < count; i++) {
            BurstParticle p = new BurstParticle();
            p.delay = rnd.nextFloat() * Math.min(0.55f, (durationMs / 1000f) * 0.2f);
            p.rotStart = rnd.nextFloat() * 360f;
            p.rotSpeed = (rnd.nextBoolean() ? 1f : -1f) * (80f + rnd.nextFloat() * 250f);
            p.sizeRatio = (0.082f + rnd.nextFloat() * 0.075f) * scaleMul;
            p.color = (effect == Effect.CONFETTI || effect == Effect.FIREWORKS || effect == Effect.RAINBOW)
                    ? CONFETTI_COLORS[rnd.nextInt(CONFETTI_COLORS.length)]
                    : effect.accent;
            p.glyph = pickGlyph(effect, i);

            if (effect == Effect.RAIN || effect == Effect.STORM) {
                p.rainStreak = (i % 5 != 0);
                p.startX = rnd.nextFloat() * 1.25f;
                p.startY = -0.15f - rnd.nextFloat() * 0.9f;
                p.vx = -0.26f - rnd.nextFloat() * 0.10f;
                p.vy = 1.25f + rnd.nextFloat() * 0.75f;
                p.gravity = 0.22f;
                p.delay = rnd.nextFloat() * 0.85f;
                p.rotStart = 0f;
                p.rotSpeed = 0f;
                p.color = effect == Effect.STORM ? 0xFF93C5FD : 0xFF60A5FA;
            } else if (resolvedMode == ORIGIN_THROW) {
                if (i == 0) {
                    // Main thrown projectile flying right into the camera lens & sticking!
                    p.throwMain = true;
                    p.delay = 0f;
                    p.startX = 0.5f;
                    p.startY = 1.15f;
                    p.targetX = throwTargetX;
                    p.targetY = throwTargetY;
                    p.sizeRatio = 0.28f * scaleMul;
                    p.rotStart = -25f + rnd.nextFloat() * 50f;
                    p.rotSpeed = 280f;
                    p.glyph = effect.emoji;
                } else {
                    // Splatter droplets & secondary chunks bursting on impact (t >= 0.26s)
                    p.throwSplat = true;
                    p.delay = 0.26f + rnd.nextFloat() * 0.05f;
                    double a = (i / (float) Math.max(1, count - 1)) * Math.PI * 2.0 + (rnd.nextFloat() - 0.5f) * 0.4f;
                    float dist = 0.14f + rnd.nextFloat() * 0.34f;
                    p.startX = throwTargetX;
                    p.startY = throwTargetY;
                    p.targetX = throwTargetX + (float) Math.cos(a) * dist;
                    p.targetY = throwTargetY + (float) Math.sin(a) * dist;
                    p.vy = 0.05f + rnd.nextFloat() * 0.11f; // slow lens drip
                    p.sizeRatio = (0.045f + rnd.nextFloat() * 0.055f) * scaleMul;
                    p.rotSpeed = (rnd.nextBoolean() ? 1f : -1f) * 40f;
                }
            } else {
                applyTrajectory(p, effect, resolvedMode, originMode, i, count, rnd);
            }
            arr[i] = p;
        }

        long now = SystemClock.uptimeMillis();
        ActiveBurst burst = new ActiveBurst(effect, now, durationMs, resolvedMode, 0.28f + rnd.nextFloat() * 0.44f, arr);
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
            short[] pcm = synthesizeSoundPcm48k(effect, resolvedMode == ORIGIN_THROW, vol);
            synchronized (AUDIO_LOCK) {
                if (activeAudioClips.size() >= 4) {
                    activeAudioClips.remove(0);
                }
                activeAudioClips.add(new ActiveAudioClip(pcm));
            }
            playPcmOnSpeakerAsync(pcm);
        }
    }

    private static int resolveOriginMode(Effect effect, int originMode) {
        if (originMode != ORIGIN_AUTO) {
            return originMode;
        }
        switch (effect) {
            case TOMATO:
            case EGG:
            case CAKE:
            case SNOWBALL:
                return ORIGIN_THROW;
            case POOP:
            case FIREWORKS:
            case LIGHTNING:
            case BOMB:
            case FLASH:
            case CLOWN:
                return ORIGIN_CENTER;
            case HEARTS:
            case FIRE:
            case BUBBLES:
            case KISS:
            case GHOST:
            case MUSIC:
                return ORIGIN_BOTTOM;
            case SNOW:
            case CONFETTI:
            case MONEY:
            case LOTUS:
            case RAIN:
            case STORM:
            case DIAMOND:
                return ORIGIN_TOP;
            case STARS:
            case RAINBOW:
            case BUTTERFLY:
            case UFO:
                return ORIGIN_SPIRAL;
            case SKULL:
            case LAUGH:
            default:
                return ORIGIN_EDGES;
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
            case STORM: return (i % 3 == 0) ? "⚡" : "🌧";
            case RAIN: return "💧";
            case BOMB: return (i % 2 == 0) ? "💥" : "💣";
            case FLASH: return (i % 2 == 0) ? "✨" : "📸";
            case TOMATO: return (i % 3 == 0) ? "💦" : "🍅";
            case EGG: return (i % 3 == 0) ? "🍳" : "🥚";
            case CAKE: return (i % 3 == 0) ? "🍰" : "🎂";
            case SNOWBALL: return (i % 2 == 0) ? "❄️" : "⛄";
            case SKULL: return (i % 3 == 0) ? "☠️" : "💀";
            case LAUGH: return (i % 2 == 0) ? "🤣" : "😂";
            case CLOWN: return (i % 3 == 0) ? "🎈" : "🤡";
            case STARS: return (i % 3 == 0) ? "🌟" : ((i % 3 == 1) ? "⭐" : "✨");
            case BUBBLES: return (i % 3 == 0) ? "💧" : "🫧";
            case KISS: return (i % 3 == 0) ? "😘" : "💋";
            case RAINBOW: return (i % 3 == 0) ? "✨" : ((i % 3 == 1) ? "🌈" : "🦄");
            case GHOST: return (i % 3 == 0) ? "✨" : "👻";
            case BUTTERFLY: return (i % 3 == 0) ? "✨" : "🦋";
            case UFO: return (i % 3 == 0) ? "👽" : ((i % 3 == 1) ? "🛸" : "✨");
            case DIAMOND: return (i % 3 == 0) ? "✨" : "💎";
            case MUSIC: return (i % 3 == 0) ? "🎶" : ((i % 3 == 1) ? "🎵" : "🎧");
            default: return effect.emoji;
        }
    }

    private static void applyTrajectory(BurstParticle p, Effect effect, int mode, int rawOrigin, int i, int count, Random rnd) {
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
                p.vx = 0.18f + rnd.nextFloat() * 0.22f;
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
                if (effect == Effect.FIREWORKS && rawOrigin == ORIGIN_AUTO) {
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
        Paint strokePaint = scratch.strokePaint;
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

            // Screen-wide special effects (Camera Flash / Bomb Shockwave / Lightning Bolt)
            if (burst.effect == Effect.FLASH && elapsedSec < 0.45f) {
                int flashA = (int) (235 * Math.max(0f, 1f - elapsedSec / 0.45f));
                sparkPaint.setColor(Color.WHITE);
                sparkPaint.setAlpha(flashA);
                canvas.drawRect(0, 0, width, height, sparkPaint);
            } else if (burst.effect == Effect.BOMB && elapsedSec < 0.55f) {
                float p = elapsedSec / 0.55f;
                int flashA = (int) (190 * (1f - p));
                sparkPaint.setColor(0xFFFF6D00);
                sparkPaint.setAlpha(flashA);
                canvas.drawRect(0, 0, width, height, sparkPaint);
                strokePaint.setColor(0xFFFDE047);
                strokePaint.setAlpha((int) (220 * (1f - p)));
                strokePaint.setStrokeWidth(minDim * 0.03f * (1f - p * 0.6f));
                canvas.drawCircle(width * 0.5f, height * 0.5f, minDim * 0.55f * p, strokePaint);
            } else if ((burst.effect == Effect.STORM || burst.effect == Effect.LIGHTNING)
                    && (elapsedSec < 0.28f || (elapsedSec > 0.72f && elapsedSec < 0.96f))) {
                float local = elapsedSec < 0.28f ? (1f - elapsedSec / 0.28f) : (1f - (elapsedSec - 0.72f) / 0.24f);
                sparkPaint.setColor(0xFFE0F2FE);
                sparkPaint.setAlpha((int) (135 * local));
                canvas.drawRect(0, 0, width, height, sparkPaint);
                drawLightningBolt(canvas, width, height, burst.boltSeedX, local, strokePaint);
            }

            // Camera shake offset right after a throw impact!
            float shakeX = 0f;
            float shakeY = 0f;
            if (burst.resolvedMode == ORIGIN_THROW && elapsedSec >= 0.24f && elapsedSec < 0.46f) {
                float decay = 1f - (elapsedSec - 0.24f) / 0.22f;
                shakeX = (float) Math.sin(elapsedSec * 95f) * minDim * 0.025f * decay;
                shakeY = (float) Math.cos(elapsedSec * 82f) * minDim * 0.025f * decay;
            }

            BurstParticle[] arr = burst.particles;
            for (int i = 0; i < arr.length; i++) {
                BurstParticle p = arr[i];
                float t = elapsedSec - p.delay;
                if (t <= 0f) continue;

                if (p.rainStreak) {
                    float rx = ((p.startX + p.vx * t) % 1.3f + 1.3f) % 1.3f - 0.15f;
                    float ry = ((p.startY + p.vy * t) % 1.35f + 1.35f) % 1.35f - 0.15f;
                    float x1 = rx * width;
                    float y1 = ry * height;
                    float len = minDim * 0.075f;
                    strokePaint.setColor(p.color);
                    strokePaint.setAlpha((int) (190 * globalFade));
                    strokePaint.setStrokeWidth(Math.max(1.5f, minDim * 0.006f));
                    canvas.drawLine(x1, y1, x1 - len * 0.24f, y1 + len, strokePaint);
                    continue;
                }

                if (p.throwMain) {
                    float impactT = 0.26f;
                    float x;
                    float y;
                    float scale;
                    float angle;
                    if (t < impactT) {
                        float prog = t / impactT;
                        float ease = 1f - (1f - prog) * (1f - prog);
                        x = (p.startX + (p.targetX - p.startX) * ease) * width;
                        y = (p.startY + (p.targetY - p.startY) * ease) * height;
                        scale = 0.35f + 1.05f * ease;
                        angle = p.rotStart + p.rotSpeed * t;
                    } else {
                        float stickT = t - impactT;
                        x = p.targetX * width + shakeX;
                        y = (p.targetY + stickT * 0.045f) * height + shakeY;
                        // Squash-and-stretch on impact!
                        float squash = stickT < 0.12f ? (1f + 0.32f * (1f - stickT / 0.12f)) : 1f;
                        scale = 1.4f * squash;
                        angle = p.rotStart * 0.4f;
                        // Soft splat stain behind the stuck object
                        sparkPaint.setColor(burst.effect.accent);
                        sparkPaint.setAlpha((int) (135 * globalFade));
                        canvas.drawCircle(x, y, minDim * p.sizeRatio * 0.65f * squash, sparkPaint);
                    }
                    int alpha = (int) (255 * globalFade);
                    if (alpha > 2) {
                        canvas.save();
                        canvas.translate(x, y);
                        canvas.rotate(angle);
                        textPaint.setTextSize(minDim * p.sizeRatio * scale);
                        textPaint.setAlpha(alpha);
                        canvas.drawText(p.glyph, 0, textPaint.getTextSize() * 0.35f, textPaint);
                        canvas.restore();
                    }
                    continue;
                }

                if (p.throwSplat) {
                    float spread = Math.min(1f, t / 0.14f);
                    float ease = 1f - (1f - spread) * (1f - spread);
                    float drip = Math.max(0f, t - 0.14f) * p.vy;
                    float x = (p.startX + (p.targetX - p.startX) * ease) * width + shakeX;
                    float y = (p.startY + (p.targetY - p.startY) * ease + drip) * height + shakeY;
                    int alpha = (int) (235 * globalFade);
                    if (alpha > 2) {
                        sparkPaint.setColor(burst.effect.accent);
                        sparkPaint.setAlpha((int) (alpha * 0.72f));
                        canvas.drawCircle(x, y, minDim * p.sizeRatio * 0.55f, sparkPaint);
                        textPaint.setTextSize(minDim * p.sizeRatio * 1.15f);
                        textPaint.setAlpha(alpha);
                        canvas.drawText(p.glyph, x, y + textPaint.getTextSize() * 0.35f, textPaint);
                    }
                    continue;
                }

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

    private static void drawLightningBolt(Canvas canvas, int w, int h, float seedX, float intensity, Paint paint) {
        float x = seedX * w;
        float y = 0f;
        int segs = 6;
        float stepY = h / (float) segs;
        paint.setColor(0xFFFDE047);
        paint.setAlpha((int) (245 * intensity));
        paint.setStrokeWidth(Math.max(3f, Math.min(w, h) * 0.018f));
        for (int i = 0; i < segs; i++) {
            float nx = x + ((i % 2 == 0 ? 1f : -1f) * w * (0.06f + (i * 0.012f)));
            float ny = y + stepY;
            canvas.drawLine(x, y, nx, ny, paint);
            x = nx;
            y = ny;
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

    private static short[] synthesizeSoundPcm48k(Effect effect, boolean isThrow, float volume) {
        final int sr = AUDIO_SAMPLE_RATE;
        final float durationSec;
        if (effect == Effect.STORM || effect == Effect.RAIN) {
            durationSec = 1.15f;
        } else if (effect == Effect.BOMB || effect == Effect.FIREWORKS || effect == Effect.LIGHTNING || isThrow) {
            durationSec = 0.72f;
        } else {
            durationSec = 0.54f;
        }
        final int numSamples = (int) (sr * durationSec);
        short[] pcm = new short[numSamples];
        Random rnd = new Random();
        double gain = 26500.0 * volume;
        double lpState = 0.0;
        double phase = 0.0;

        for (int i = 0; i < numSamples; i++) {
            float time = i / (float) sr;
            double white = rnd.nextDouble() * 2.0 - 1.0;
            lpState = lpState * 0.88 + white * 0.12;
            float env = (float) Math.sin(Math.min(1f, time / 0.012f) * Math.PI * 0.5)
                    * (float) Math.exp(-time * (durationSec > 0.9f ? 2.4 : 4.2));
            double sample = 0.0;

            if (isThrow) {
                // Whoosh (0..0.24s) -> Juicy SPLAT impact (0.24s+)
                if (time < 0.24f) {
                    float p = time / 0.24f;
                    double whooshFreq = 240.0 + 520.0 * p;
                    phase += 2.0 * Math.PI * whooshFreq / sr;
                    sample = (lpState * 0.65 + Math.sin(phase) * 0.25) * p;
                    env = 0.85f;
                } else {
                    float st = time - 0.24f;
                    double thud = Math.sin(2.0 * Math.PI * (150.0 * Math.exp(-st * 14.0) + 45.0) * st) * Math.exp(-st * 10.0);
                    double squelch = Math.sin(2.0 * Math.PI * (340.0 - 210.0 * st + 45.0 * Math.sin(55.0 * st)) * st) * Math.exp(-st * 7.5);
                    double splash = (white * 0.55 + lpState * 0.75) * Math.exp(-st * 9.0);
                    sample = thud * 0.85 + squelch * 0.45 + splash * 0.65;
                    env = 1.0f;
                }
            } else {
                switch (effect) {
                    case POOP: {
                        // Punchy comedic wet raspberry / splat
                        double f = 145.0 - 75.0 * (time / durationSec) + 38.0 * Math.sin(2.0 * Math.PI * 24.0 * time);
                        phase += 2.0 * Math.PI * Math.max(40.0, f) / sr;
                        double buzz = Math.tanh(Math.sin(phase) * 2.6) * 0.65;
                        sample = buzz + lpState * 0.75 + white * 0.12;
                        break;
                    }
                    case RAIN: {
                        // Natural rain patter + droplets
                        double drop = (Math.sin(2.0 * Math.PI * (900.0 + 300.0 * Math.sin(time * 19.0)) * time) * 0.12);
                        sample = lpState * 0.85 + white * 0.18 + drop;
                        env = (float) Math.min(1.0, time / 0.15) * (float) Math.min(1.0, (durationSec - time) / 0.28);
                        break;
                    }
                    case STORM:
                    case LIGHTNING: {
                        double crack = (time < 0.16f) ? white * 0.95 * (1.0 - time / 0.16) : 0.0;
                        double rumbleF = 72.0 - 28.0 * (time / durationSec);
                        double rumble = Math.tanh((Math.sin(2.0 * Math.PI * rumbleF * time) + lpState * 1.4) * 1.5) * 0.8;
                        sample = crack + rumble * Math.exp(-time * 2.2);
                        env = 1.0f;
                        break;
                    }
                    case BOMB: {
                        double sub = Math.sin(2.0 * Math.PI * (120.0 * Math.exp(-time * 6.0) + 34.0) * time);
                        double blast = Math.tanh((sub * 1.6 + lpState * 1.8 + white * 0.45) * 1.4) * Math.exp(-time * 3.6);
                        sample = blast;
                        env = 1.0f;
                        break;
                    }
                    case FLASH: {
                        // Crisp shutter double-click
                        boolean c1 = time < 0.035f;
                        boolean c2 = time > 0.065f && time < 0.095f;
                        double click = (c1 || c2) ? (white * 0.85 + Math.sin(2.0 * Math.PI * 2200.0 * time) * 0.4) : 0.0;
                        double charge = Math.sin(2.0 * Math.PI * (1800.0 + 2400.0 * time) * time) * 0.12 * Math.exp(-time * 4.0);
                        sample = click + charge;
                        env = 1.0f;
                        break;
                    }
                    case FIREWORKS: {
                        double boom = Math.sin(2.0 * Math.PI * (115.0 - 65.0 * time) * time) * Math.exp(-time * 6.5);
                        double crackle = white * (time > 0.07f && ((i / 180) % 3 == 0) ? 0.72 : 0.18);
                        sample = boom * 0.8 + crackle * 0.55;
                        break;
                    }
                    case HEARTS:
                    case LOTUS: {
                        double f1 = effect == Effect.HEARTS ? 523.25 : 587.33;
                        double f2 = effect == Effect.HEARTS ? 659.25 : 880.0;
                        double f = time < 0.16f ? f1 : f2;
                        sample = (Math.sin(2.0 * Math.PI * f * time) + 0.35 * Math.sin(2.0 * Math.PI * f * 2.0 * time)) * 0.58;
                        break;
                    }
                    case FIRE: {
                        sample = lpState * 0.9 + white * 0.25 + Math.sin(2.0 * Math.PI * (140.0 + 45.0 * Math.sin(14.0 * time)) * time) * 0.32;
                        break;
                    }
                    case MONEY: {
                        double f = time < 0.11f ? 1046.5 : 1567.98;
                        sample = (Math.sin(2.0 * Math.PI * f * time) + 0.5 * Math.sin(2.0 * Math.PI * f * 2.0 * time) + 0.25 * Math.sin(2.0 * Math.PI * f * 3.0 * time)) * 0.45;
                        break;
                    }
                    case SNOW:
                    case DIAMOND: {
                        double[] notes = {1046.5, 1318.5, 1567.98, 2093.0};
                        int idx = Math.min(notes.length - 1, (int) ((time / durationSec) * notes.length));
                        double f = notes[idx];
                        sample = (Math.sin(2.0 * Math.PI * f * time) + 0.4 * Math.sin(2.0 * Math.PI * f * 2.0 * time)) * 0.48;
                        break;
                    }
                    case SKULL: {
                        double f = 145.0 * Math.exp(-time * 3.0) + 40.0;
                        sample = Math.tanh(Math.sin(2.0 * Math.PI * f * time) * 2.4) * 0.78;
                        break;
                    }
                    case LAUGH: {
                        float pulse = (float) Math.max(0.0, Math.sin(Math.PI * (time * 9.5)));
                        double f = 440.0 + 190.0 * pulse;
                        sample = Math.sin(2.0 * Math.PI * f * time) * pulse * 0.72;
                        break;
                    }
                    case CLOWN: {
                        boolean second = time > 0.22f;
                        double f = second ? 495.0 : 385.0;
                        double sq = Math.sin(2.0 * Math.PI * f * time) + 0.45 * Math.sin(2.0 * Math.PI * f * 3.0 * time);
                        double gate = (time < 0.17f || (time > 0.22f && time < 0.44f)) ? 1.0 : 0.0;
                        sample = sq * gate * 0.58;
                        break;
                    }
                    case UFO: {
                        double f = 680.0 + 260.0 * Math.sin(2.0 * Math.PI * 11.0 * time);
                        phase += 2.0 * Math.PI * f / sr;
                        sample = Math.sin(phase) * 0.65;
                        break;
                    }
                    case GHOST: {
                        double f = 460.0 - 190.0 * (time / durationSec) + 28.0 * Math.sin(2.0 * Math.PI * 7.5 * time);
                        phase += 2.0 * Math.PI * f / sr;
                        sample = Math.sin(phase) * 0.62;
                        break;
                    }
                    case STARS:
                    case RAINBOW:
                    case BUTTERFLY:
                    case MUSIC: {
                        double[] notes = {523.25, 659.25, 783.99, 1046.5, 1318.5};
                        int nIdx = Math.min(notes.length - 1, (int) ((time / durationSec) * notes.length));
                        double f = notes[nIdx];
                        sample = (Math.sin(2.0 * Math.PI * f * time) + 0.32 * Math.sin(2.0 * Math.PI * f * 2.0 * time)) * 0.55;
                        break;
                    }
                    case BUBBLES: {
                        float seg = (time * 8.5f) % 1.0f;
                        double f = 320.0 + seg * 740.0;
                        sample = Math.sin(2.0 * Math.PI * f * time) * (1.0 - seg) * 0.68;
                        break;
                    }
                    case KISS: {
                        double pop = (time < 0.055f) ? Math.sin(2.0 * Math.PI * (920.0 - 620.0 * (time / 0.055f)) * time) * 0.88 : 0.0;
                        double sparkle = Math.sin(2.0 * Math.PI * 1174.66 * time) * Math.exp(-time * 6.0) * 0.35;
                        sample = pop + sparkle;
                        break;
                    }
                    case CONFETTI:
                    default: {
                        double pop = (time < 0.045f ? white * 0.9 : 0.0);
                        double chord = (Math.sin(2.0 * Math.PI * 523.25 * time)
                                + Math.sin(2.0 * Math.PI * 659.25 * time)
                                + Math.sin(2.0 * Math.PI * 783.99 * time)) * 0.27;
                        sample = pop + chord;
                        break;
                    }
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
