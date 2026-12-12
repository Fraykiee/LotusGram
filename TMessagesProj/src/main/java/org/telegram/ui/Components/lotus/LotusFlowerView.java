package org.telegram.ui.Components.lotus;

import android.content.Context;
import android.graphics.Color;
import android.view.View;

import androidx.core.graphics.ColorUtils;

public final class LotusFlowerView extends View {
    private final android.graphics.Path petals = new android.graphics.Path();
    private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
    private final android.animation.ObjectAnimator spin;

    public LotusFlowerView(Context context) {
        super(context);
        spin = android.animation.ObjectAnimator.ofFloat(this, View.ROTATION, 0f, 360f);
        spin.setInterpolator(new android.view.animation.LinearInterpolator());
        spin.setDuration(48000L);
        spin.setRepeatCount(android.animation.ValueAnimator.INFINITE);
    }

    public void setTint(int color) {
        paint.setColor(ColorUtils.setAlphaComponent(ColorUtils.blendARGB(color, Color.WHITE, .24f), 150));
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        petals.rewind();
        float radius = Math.min(w, h) * .495f;
        for (int i = 0; i < 240; i++) {
            double angle = i * Math.PI / 120;
            double r = radius * (.947 + .053 * Math.cos(12 * angle));
            float x = w * .5f + (float) (r * Math.cos(angle));
            float y = h * .5f + (float) (r * Math.sin(angle));
            if (i == 0) petals.moveTo(x, y);
            else petals.lineTo(x, y);
        }
        petals.close();
    }

    @Override protected void onDraw(android.graphics.Canvas canvas) {
        canvas.drawPath(petals, paint);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isShown()) spin.start();
    }

    @Override protected void onVisibilityChanged(View view, int visibility) {
        super.onVisibilityChanged(view, visibility);
        if (spin == null || !isAttachedToWindow()) return;
        if (!isShown()) spin.pause();
        else if (spin.isPaused()) spin.resume();
        else if (!spin.isStarted()) spin.start();
    }

    @Override protected void onDetachedFromWindow() {
        spin.cancel();
        super.onDetachedFromWindow();
    }
}
