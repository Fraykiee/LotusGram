package org.telegram.ui.Components.lotus;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import org.telegram.messenger.AndroidUtilities;

/**
 * Shared Material Design 3 Expressive path helpers for wavy playback scrubbers
 * and scalloped rotating circular progress indicators.
 */
public final class LotusExpressiveEffects {

    private static final ThreadLocal<Path> TMP_PATH = new ThreadLocal<Path>() {
        @Override
        protected Path initialValue() {
            return new Path();
        }
    };

    private static final ThreadLocal<Paint> TMP_STROKE_PAINT = new ThreadLocal<Paint>() {
        @Override
        protected Paint initialValue() {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            return p;
        }
    };

    private LotusExpressiveEffects() {
    }

    private static float smoothstep(float t) {
        float c = Math.max(0f, Math.min(1f, t));
        return c * c * (3f - 2f * c);
    }

    /**
     * Draws an M3 Expressive sinusoidal progress segment from startX to endX along centerY.
     * Gently tapers amplitude near both endpoints with a cubic smoothstep for clean joins.
     */
    public static void drawWavyLine(
            Canvas canvas,
            float startX,
            float endX,
            float centerY,
            float strokeWidthPx,
            float amplitudePx,
            float wavelengthPx,
            float phaseRad,
            Paint sourcePaint
    ) {
        float length = endX - startX;
        if (length <= 0.5f) {
            return;
        }
        Paint p = TMP_STROKE_PAINT.get();
        p.setColor(sourcePaint.getColor());
        p.setAlpha(sourcePaint.getAlpha());
        p.setColorFilter(sourcePaint.getColorFilter());
        p.setShader(sourcePaint.getShader());
        p.setStrokeWidth(Math.max(1.5f, strokeWidthPx));

        if (amplitudePx <= 0.15f || length < AndroidUtilities.dp(6)) {
            canvas.drawLine(startX, centerY, endX, centerY, p);
            return;
        }

        Path path = TMP_PATH.get();
        path.reset();
        float step = Math.max(2.0f, AndroidUtilities.dpf2(2.0f));
        float waveFreq = (float) (2.0 * Math.PI / Math.max(4f, wavelengthPx));
        float taperLen = Math.min(length * 0.30f, AndroidUtilities.dp(10));

        path.moveTo(startX, centerY);
        for (float dx = step; dx < length; dx += step) {
            float env = 1f;
            if (dx < taperLen) {
                env = smoothstep(dx / taperLen);
            } else if (length - dx < taperLen) {
                env = smoothstep((length - dx) / taperLen);
            }
            float y = centerY + (float) Math.sin(dx * waveFreq - phaseRad) * amplitudePx * env;
            path.lineTo(startX + dx, y);
        }
        path.lineTo(endX, centerY);
        canvas.drawPath(path, p);
    }

    /**
     * Draws an M3 Expressive scalloped/wavy circular arc inside bounds.
     */
    public static void drawWavyArc(
            Canvas canvas,
            RectF bounds,
            float startAngleDeg,
            float sweepAngleDeg,
            int lobes,
            float amplitudePx,
            float phaseRad,
            Paint strokePaint
    ) {
        float absSweep = Math.abs(sweepAngleDeg);
        if (absSweep <= 0.5f || bounds.width() <= 2f || bounds.height() <= 2f) {
            return;
        }
        if (amplitudePx <= 0.12f || lobes <= 0 || absSweep < 10f) {
            canvas.drawArc(bounds, startAngleDeg, sweepAngleDeg, false, strokePaint);
            return;
        }
        float cx = bounds.centerX();
        float cy = bounds.centerY();
        float rx = bounds.width() * 0.5f;
        float ry = bounds.height() * 0.5f;

        Path path = TMP_PATH.get();
        path.reset();

        int steps = Math.max(20, Math.round(absSweep / 3.0f));
        float totalSweepRad = (float) Math.toRadians(sweepAngleDeg);
        float startRad = (float) Math.toRadians(startAngleDeg);

        float endFadeWindow = Math.min(0.32f, Math.abs(totalSweepRad) * 0.25f);
        float sweepScale = absSweep < 355f ? smoothstep((absSweep - 10f) / 28f) : 1f;
        float effAmp = amplitudePx * sweepScale;

        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float angle = startRad + totalSweepRad * t;
            float env = 1f;
            if (absSweep < 355f) {
                float distFromStart = Math.abs(totalSweepRad * t);
                float distFromEnd = Math.abs(totalSweepRad * (1f - t));
                if (distFromStart < endFadeWindow) {
                    env = smoothstep(distFromStart / Math.max(0.01f, endFadeWindow));
                } else if (distFromEnd < endFadeWindow) {
                    env = smoothstep(distFromEnd / Math.max(0.01f, endFadeWindow));
                }
            }
            float wave = (float) Math.sin(angle * lobes + phaseRad) * effAmp * env;
            float px = cx + (rx + wave) * (float) Math.cos(angle);
            float py = cy + (ry + wave) * (float) Math.sin(angle);
            if (i == 0) {
                path.moveTo(px, py);
            } else {
                path.lineTo(px, py);
            }
        }
        canvas.drawPath(path, strokePaint);
    }
}
