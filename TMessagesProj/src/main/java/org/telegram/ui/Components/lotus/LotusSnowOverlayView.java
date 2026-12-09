package org.telegram.ui.Components.lotus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.utils.settings.SharedSettings;

import java.util.Random;

/**
 * Lightweight, touch-transparent 60fps global atmospheric overlay for LotusGram.
 * Supports 5 seasonal effects:
 *   0 = Snow ❄️ (snowflakes + crystals + icy frost glow)
 *   1 = Lotus Petals 🌸 (floating pink sakura/lotus petals)
 *   2 = Autumn Leaves 🍁 (warm falling autumn leaves)
 *   3 = Rain 🌧 (angled diagonal raindrops)
 *   4 = Stars ✨ (twinkling golden/violet stardust)
 * Plus 3 intensity levels (0 = Light, 1 = Medium, 2 = Heavy).
 * Zero overhead when disabled (View.GONE).
 */
public final class LotusSnowOverlayView extends View implements NotificationCenter.NotificationCenterDelegate {

    public static final int EFFECT_SNOW = 0;
    public static final int EFFECT_LOTUS = 1;
    public static final int EFFECT_LEAVES = 2;
    public static final int EFFECT_RAIN = 3;
    public static final int EFFECT_STARS = 4;

    private static final int[] LOTUS_COLORS = {0xFFF9A8D4, 0xFFF472B6, 0xFFFBCFE8, 0xFFE879F9};
    private static final int[] LEAF_COLORS = {0xFFF97316, 0xFFEA580C, 0xFFF59E0B, 0xFFEF4444, 0xFFD97706};
    private static final int[] STAR_COLORS = {0xFFFEF08A, 0xFFE0E7FF, 0xFFC4B5FD, 0xFFFFFFFF};

    private static final class Particle {
        float x;
        float y;
        float size;
        float speedY;
        float driftAmp;
        float driftSpeed;
        float phase;
        float angle;
        float rotSpeed;
        int alpha;
        int color;
        boolean detailed;
    }

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint topGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ovalRect = new RectF();
    private final Path leafPath = new Path();
    private final Random random = new Random();

    private Particle[] particles = new Particle[0];
    private long lastFrameMs;
    private int lastWidth;
    private int lastHeight;
    private int lastIntensity = -1;
    private int lastEffect = -1;
    private boolean windowVisible = true;
    private int topGlowHeightPx;

    public LotusSnowOverlayView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        topGlowHeightPx = AndroidUtilities.dp(84);
        syncEnabledState();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        windowVisible = (visibility == VISIBLE);
        if (windowVisible && SharedSettings.forceSnow.get()) {
            lastFrameMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return false;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.reloadInterface);
        syncEnabledState();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.reloadInterface);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.reloadInterface) {
            syncEnabledState();
        }
    }

    public void syncEnabledState() {
        boolean enabled = SharedSettings.forceSnow.get();
        int targetVis = enabled ? VISIBLE : GONE;
        if (getVisibility() != targetVis) {
            setVisibility(targetVis);
        }
        int intensity = SharedSettings.lotusSnowIntensity.get();
        int effect = SharedSettings.lotusAtmosphereEffect.get();
        if (enabled) {
            if ((intensity != lastIntensity || effect != lastEffect) && lastWidth > 0 && lastHeight > 0) {
                updateTopGlow(effect);
                initParticles(lastWidth, lastHeight, intensity, effect);
            }
            lastFrameMs = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        lastWidth = w;
        lastHeight = h;
        if (w > 0 && h > 0) {
            int effect = SharedSettings.lotusAtmosphereEffect.get();
            updateTopGlow(effect);
            if (SharedSettings.forceSnow.get()) {
                initParticles(w, h, SharedSettings.lotusSnowIntensity.get(), effect);
            }
        }
    }

    private void updateTopGlow(int effect) {
        int c1;
        int c2;
        switch (effect) {
            case EFFECT_LOTUS:
                c1 = 0x26F472B6;
                c2 = 0x0CF9A8D4;
                break;
            case EFFECT_LEAVES:
                c1 = 0x22F97316;
                c2 = 0x0AF59E0B;
                break;
            case EFFECT_RAIN:
                c1 = 0x2460A5FA;
                c2 = 0x0A3B82F6;
                break;
            case EFFECT_STARS:
                c1 = 0x248B5CF6;
                c2 = 0x0AC4B5FD;
                break;
            case EFFECT_SNOW:
            default:
                c1 = 0x28BAE6FD;
                c2 = 0x0E7DD3FC;
                break;
        }
        topGlowPaint.setShader(new LinearGradient(
                0, 0, 0, AndroidUtilities.dp(84),
                new int[]{c1, c2, 0x00000000},
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP
        ));
    }

    private void initParticles(int w, int h, int intensity, int effect) {
        lastIntensity = intensity;
        lastEffect = effect;
        int base = effect == EFFECT_RAIN ? 80 : (effect == EFFECT_LOTUS || effect == EFFECT_LEAVES ? 42 : 64);
        int count = intensity == 0 ? (int) (base * 0.55f) : (intensity == 2 ? (int) (base * 1.65f) : base);
        particles = new Particle[count];
        float density = AndroidUtilities.density;
        for (int i = 0; i < count; i++) {
            Particle p = new Particle();
            resetParticle(p, w, h, true, density, intensity, effect);
            particles[i] = p;
        }
    }

    private void resetParticle(Particle p, int w, int h, boolean randomY, float density, int intensity, int effect) {
        float layer = random.nextFloat();
        p.x = random.nextFloat() * w;
        p.y = randomY ? random.nextFloat() * h : -AndroidUtilities.dp(18) - random.nextFloat() * AndroidUtilities.dp(28);
        float speedBoost = intensity == 2 ? 1.4f : (intensity == 0 ? 0.78f : 1.0f);
        p.phase = random.nextFloat() * (float) (Math.PI * 2.0);
        p.angle = random.nextFloat() * 360f;
        p.rotSpeed = (random.nextBoolean() ? 1f : -1f) * (20f + random.nextFloat() * 55f);

        switch (effect) {
            case EFFECT_LOTUS:
                p.size = (3.5f + layer * 4.5f) * density;
                p.speedY = (24f + layer * 44f) * density * speedBoost;
                p.driftAmp = (16f + layer * 28f) * density;
                p.driftSpeed = 0.7f + random.nextFloat() * 1.1f;
                p.alpha = (int) (130 + layer * 105);
                p.color = LOTUS_COLORS[random.nextInt(LOTUS_COLORS.length)];
                p.detailed = true;
                break;
            case EFFECT_LEAVES:
                p.size = (4.0f + layer * 5.0f) * density;
                p.speedY = (28f + layer * 48f) * density * speedBoost;
                p.driftAmp = (18f + layer * 34f) * density;
                p.driftSpeed = 0.55f + random.nextFloat() * 1.0f;
                p.alpha = (int) (140 + layer * 100);
                p.color = LEAF_COLORS[random.nextInt(LEAF_COLORS.length)];
                p.detailed = true;
                break;
            case EFFECT_RAIN:
                p.size = (8f + layer * 10f) * density;
                p.speedY = (280f + layer * 260f) * density * speedBoost;
                p.driftAmp = 0f;
                p.driftSpeed = 0f;
                p.alpha = (int) (80 + layer * 110);
                p.color = 0xFF93C5FD;
                p.detailed = false;
                break;
            case EFFECT_STARS:
                p.size = (1.8f + layer * 3.2f) * density;
                p.speedY = (8f + layer * 18f) * density * speedBoost;
                p.driftAmp = (4f + layer * 10f) * density;
                p.driftSpeed = 1.4f + random.nextFloat() * 2.2f;
                p.alpha = (int) (110 + layer * 140);
                p.color = STAR_COLORS[random.nextInt(STAR_COLORS.length)];
                p.detailed = layer > 0.55f;
                break;
            case EFFECT_SNOW:
            default:
                p.size = (1.3f + layer * 3.4f) * density;
                p.speedY = (26f + layer * 62f) * density * speedBoost;
                p.driftAmp = (8f + layer * 22f) * density;
                p.driftSpeed = 0.6f + random.nextFloat() * 1.4f;
                p.alpha = (int) (95 + layer * 135);
                p.color = Color.WHITE;
                p.detailed = layer > 0.72f;
                break;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!windowVisible || !SharedSettings.forceSnow.get() || lastWidth <= 0 || lastHeight <= 0) {
            return;
        }
        int intensity = SharedSettings.lotusSnowIntensity.get();
        int effect = SharedSettings.lotusAtmosphereEffect.get();
        if (particles.length == 0 || intensity != lastIntensity || effect != lastEffect) {
            updateTopGlow(effect);
            initParticles(lastWidth, lastHeight, intensity, effect);
        }

        long now = SystemClock.uptimeMillis();
        float dt = lastFrameMs == 0 ? 0.016f : Math.min(0.05f, (now - lastFrameMs) / 1000f);
        lastFrameMs = now;
        float timeSec = now / 1000f;

        canvas.drawRect(0, 0, lastWidth, topGlowHeightPx, topGlowPaint);

        float density = AndroidUtilities.density;
        if (effect == EFFECT_RAIN) {
            strokePaint.setStrokeWidth(Math.max(1f, 1.1f * density));
        }
        for (int i = 0; i < particles.length; i++) {
            Particle p = particles[i];
            p.y += p.speedY * dt;
            if (effect == EFFECT_RAIN) {
                p.x -= p.speedY * 0.16f * dt;
                if (p.x < -p.size) p.x += lastWidth + p.size * 2;
            }
            float drawX = p.x + (p.driftAmp > 0 ? (float) Math.sin(timeSec * p.driftSpeed + p.phase) * p.driftAmp : 0f);
            if (p.y > lastHeight + p.size * 3f) {
                resetParticle(p, lastWidth, lastHeight, false, density, intensity, effect);
                drawX = p.x;
            }

            switch (effect) {
                case EFFECT_LOTUS:
                    p.angle += p.rotSpeed * dt;
                    drawPetal(canvas, drawX, p.y, p.size, p.angle, p.color, p.alpha);
                    break;
                case EFFECT_LEAVES:
                    p.angle += p.rotSpeed * dt;
                    drawLeaf(canvas, drawX, p.y, p.size, p.angle, p.color, p.alpha);
                    break;
                case EFFECT_RAIN:
                    strokePaint.setColor(p.color);
                    strokePaint.setAlpha(p.alpha);
                    canvas.drawLine(drawX, p.y, drawX - p.size * 0.18f, p.y + p.size, strokePaint);
                    break;
                case EFFECT_STARS: {
                    float twinkle = 0.45f + 0.55f * (float) Math.sin(timeSec * p.driftSpeed * 2.2f + p.phase);
                    int a = (int) (p.alpha * twinkle);
                    if (p.detailed) {
                        drawSparkle(canvas, drawX, p.y, p.size * 1.4f, p.color, a);
                    } else {
                        fillPaint.setColor(p.color);
                        fillPaint.setAlpha(a);
                        canvas.drawCircle(drawX, p.y, p.size * 0.7f, fillPaint);
                    }
                    break;
                }
                case EFFECT_SNOW:
                default:
                    if (p.detailed) {
                        p.angle += p.rotSpeed * dt;
                        drawCrystalFlake(canvas, drawX, p.y, p.size * 1.25f, p.angle, p.alpha);
                    } else {
                        fillPaint.setColor(Color.WHITE);
                        fillPaint.setAlpha(p.alpha);
                        canvas.drawCircle(drawX, p.y, p.size, fillPaint);
                    }
                    break;
            }
        }

        postInvalidateOnAnimation();
    }

    private void drawCrystalFlake(Canvas canvas, float cx, float cy, float r, float angleDeg, int alpha) {
        strokePaint.setColor(0xFFE0F2FE);
        strokePaint.setAlpha(alpha);
        strokePaint.setStrokeWidth(Math.max(1f, r * 0.22f));
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(angleDeg);
        for (int arm = 0; arm < 3; arm++) {
            canvas.drawLine(-r, 0, r, 0, strokePaint);
            canvas.rotate(60f);
        }
        canvas.restore();
    }

    private void drawPetal(Canvas canvas, float cx, float cy, float r, float angleDeg, int color, int alpha) {
        fillPaint.setColor(color);
        fillPaint.setAlpha(alpha);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(angleDeg);
        ovalRect.set(-r, -r * 0.55f, r, r * 0.55f);
        canvas.drawOval(ovalRect, fillPaint);
        canvas.restore();
    }

    private void drawLeaf(Canvas canvas, float cx, float cy, float r, float angleDeg, int color, int alpha) {
        fillPaint.setColor(color);
        fillPaint.setAlpha(alpha);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(angleDeg);
        leafPath.reset();
        leafPath.moveTo(0, -r);
        leafPath.quadTo(r * 0.85f, 0, 0, r);
        leafPath.quadTo(-r * 0.85f, 0, 0, -r);
        leafPath.close();
        canvas.drawPath(leafPath, fillPaint);
        canvas.restore();
    }

    private void drawSparkle(Canvas canvas, float cx, float cy, float r, int color, int alpha) {
        strokePaint.setColor(color);
        strokePaint.setAlpha(alpha);
        strokePaint.setStrokeWidth(Math.max(1f, r * 0.2f));
        canvas.drawLine(cx - r, cy, cx + r, cy, strokePaint);
        canvas.drawLine(cx, cy - r, cx, cy + r, strokePaint);
    }
}
