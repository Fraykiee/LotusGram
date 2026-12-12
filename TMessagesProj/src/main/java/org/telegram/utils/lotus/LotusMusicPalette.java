package org.telegram.utils.lotus;

import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.core.graphics.ColorUtils;

public final class LotusMusicPalette {
    private LotusMusicPalette() {}

    public static int accent(Bitmap bmp, int fallback) {
        if (bmp == null || bmp.isRecycled() || bmp.getWidth() <= 0 || bmp.getHeight() <= 0) {
            return fallback;
        }
        try {
            Bitmap tiny = Bitmap.createScaledBitmap(bmp, 12, 12, true);
            float bestScore = -1f;
            int bestColor = fallback;
            float[] hsv = new float[3];
            for (int y = 0; y < tiny.getHeight(); y++) {
                for (int x = 0; x < tiny.getWidth(); x++) {
                    int px = tiny.getPixel(x, y);
                    Color.colorToHSV(px, hsv);
                    float sat = hsv[1];
                    float val = hsv[2];
                    if (Color.alpha(px) < 128 || val < 0.25f || sat < 0.22f) continue;
                    float score = sat * 1.3f + val;
                    if (score > bestScore) {
                        bestScore = score;
                        bestColor = px;
                    }
                }
            }
            if (tiny != bmp) {
                tiny.recycle();
            }
            if (bestScore > 0f) {
                Color.colorToHSV(bestColor, hsv);
                hsv[1] = Math.max(0.45f, Math.min(0.85f, hsv[1]));
                hsv[2] = Math.max(0.68f, Math.min(0.95f, hsv[2]));
                int color = Color.HSVToColor(hsv);
                // Keep white control icons legible even on yellow or green artwork.
                while (ColorUtils.calculateContrast(Color.WHITE, color) < 3.5) {
                    color = ColorUtils.blendARGB(color, Color.BLACK, 0.08f);
                }
                return color;
            }
        } catch (RuntimeException ignore) {
        }
        return fallback;
    }
}
