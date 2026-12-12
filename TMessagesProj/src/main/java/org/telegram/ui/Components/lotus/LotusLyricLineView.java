package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.ui.Components.CubicBezierInterpolator;

/** A single line cue. The highlight marks a line change, not word timestamps. */
public final class LotusLyricLineView extends TextView {
    private boolean active, past;
    private float focus;
    private int tint = 0xFFE0DEFF;
    private ValueAnimator transition;
    private final Matrix transform = new Matrix();
    private LinearGradient highlight;

    public LotusLyricLineView(Context context) {
        super(context);
        setIncludeFontPadding(false);
        setLetterSpacing(-0.018f);
        applyFocus();
    }

    /** Stagger just the visible rows, even when opening halfway through a song. */
    public static void reveal(java.util.List<LotusLyricLineView> lines, android.widget.ScrollView scroll) {
        int top = scroll.getScrollY();
        int bottom = top + scroll.getHeight();
        int order = 0;
        for (LotusLyricLineView line : lines) {
            if (line.getBottom() <= top) continue;
            if (line.getTop() >= bottom) break;
            line.animate().cancel();
            line.setAlpha(0f);
            line.setTranslationX(dp(14));
            line.animate().alpha(1f).translationX(0f).setStartDelay(order++ * 35L)
                    .setDuration(360L).setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
        }
    }

    public void setAccent(int accent) {
        tint = ColorUtils.blendARGB(accent, Color.WHITE, 0.68f);
        applyFocus();
    }

    public void setState(boolean current, boolean previous, boolean animate) {
        if (active == current && past == previous && animate) return;
        active = current;
        past = previous;
        if (transition != null) transition.cancel();
        clearHighlight();
        float start = focus;
        float end = active ? 1f : 0f;
        if (!animate || !isAttachedToWindow() || getWidth() == 0 || !isShown()
                || (!active && start == 0f)) {
            focus = end;
            applyFocus();
            return;
        }
        if (active) {
            highlight = new LinearGradient(0, 0, getWidth(), 0,
                    new int[]{tint, Color.WHITE, Color.WHITE, tint},
                    new float[]{0f, .35f, .57f, 1f}, Shader.TileMode.CLAMP);
        }
        transition = ValueAnimator.ofFloat(0f, 1f);
        transition.setDuration(active ? 680 : 340);
        transition.setInterpolator(new LinearInterpolator());
        transition.addUpdateListener(a -> {
            float t = a.getAnimatedFraction();
            float eased = CubicBezierInterpolator.EASE_OUT_QUINT.getInterpolation(t);
            focus = start + (end - start) * eased;
            applyFocus();
            if (highlight != null) {
                if (t >= 1f) {
                    clearHighlight();
                } else {
                    float shift = (2f * t - 1f) * getWidth();
                    transform.setTranslate(getLayout() != null && getLayout().getParagraphDirection(0) < 0 ? -shift : shift, 0);
                    highlight.setLocalMatrix(transform);
                    getPaint().setShader(highlight);
                }
                invalidate();
            }
        });
        transition.start();
    }

    private void clearHighlight() {
        highlight = null;
        getPaint().setShader(null);
    }

    private void applyFocus() {
        setTextColor(ColorUtils.blendARGB(past ? 0x75FFFFFF : 0xA3FFFFFF, tint, focus));
        float scale = 0.955f + 0.065f * focus;
        setScaleX(scale);
        setScaleY(scale);
        setTranslationY(-dp(2) * focus);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (transition != null) transition.cancel();
        clearHighlight();
        focus = active ? 1f : 0f;
        applyFocus();
        super.onDetachedFromWindow();
    }
}
