package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.AndroidUtilities.lerp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.utils.settings.SharedSettings;

import java.util.Arrays;
import java.util.Objects;

/**
 * Modern LotusGram settings UI kit providing spring-animated pill switches,
 * tinted squircle action cards, inline sliding segmented controls, and hub hero cards.
 */
public final class LotusSettingsUI {

    private LotusSettingsUI() {
    }

    public static int resolveAccent(Theme.ResourcesProvider resourcesProvider) {
        SharedSettings.migrateLegacyAccentIfNeeded();
        int custom = SharedSettings.lotusAccentColor.get();
        if (custom != 0) {
            return custom;
        }
        int themeAccent = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        if (Color.alpha(themeAccent) == 0) {
            themeAccent = Theme.getColor(Theme.key_windowBackgroundWhiteValueText, resourcesProvider);
        }
        return themeAccent;
    }

    private static void drawChevron(Canvas canvas, Paint paint, float cx, float cy, float rotationDeg, float sizeDp) {
        canvas.save();
        canvas.translate(cx, cy);
        if (rotationDeg != 0f) {
            canvas.rotate(rotationDeg);
        }
        float r = dp(sizeDp);
        canvas.drawLine(-r * 0.45f, -r, r * 0.55f, 0f, paint);
        canvas.drawLine(r * 0.55f, 0f, -r * 0.45f, r, paint);
        canvas.restore();
    }

    private static void drawLockGlyph(Canvas canvas, Paint paint, float cx, float cy, float scaleDp) {
        float s = dp(scaleDp);
        RectF body = new RectF(cx - s * 0.55f, cy - s * 0.08f, cx + s * 0.55f, cy + s * 0.65f);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(body, s * 0.18f, s * 0.18f, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1.5f, s * 0.18f));
        RectF arc = new RectF(cx - s * 0.34f, cy - s * 0.62f, cx + s * 0.34f, cy + s * 0.05f);
        canvas.drawArc(arc, 180f, 180f, false, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    // =========================================================================================
    // 1. Sleek Animated Pill Switch View (replaces clunky stock Switch)
    // =========================================================================================

    public static class LotusSwitchView extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF trackRect = new RectF();
        private final RectF thumbRect = new RectF();

        private boolean checked;
        private float progress;
        private float pressProgress;
        private ValueAnimator progressAnimator;
        private int accentColor = Theme.getColor(Theme.key_featuredStickers_addButton);
        private int uncheckedTrackColor = 0x338899AA;
        private int uncheckedStrokeColor = 0x448899AA;

        public LotusSwitchView(Context context) {
            super(context);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dpf2(1.25f));
            thumbPaint.setColor(Color.WHITE);
        }

        public void setAccentColor(int accent, int baseTextColor) {
            this.accentColor = accent;
            this.uncheckedTrackColor = ColorUtils.setAlphaComponent(baseTextColor, 26);
            this.uncheckedStrokeColor = ColorUtils.setAlphaComponent(baseTextColor, 54);
            invalidate();
        }

        public boolean isChecked() {
            return checked;
        }

        public void setChecked(boolean checked, boolean animated) {
            if (this.checked == checked && animated) {
                return;
            }
            this.checked = checked;
            float target = checked ? 1f : 0f;
            if (progressAnimator != null) {
                progressAnimator.cancel();
                progressAnimator = null;
            }
            if (animated && isAttachedToWindow()) {
                progressAnimator = ValueAnimator.ofFloat(progress, target);
                progressAnimator.setDuration(220);
                progressAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                progressAnimator.addUpdateListener(anim -> {
                    progress = (float) anim.getAnimatedValue();
                    invalidate();
                });
                progressAnimator.start();
            } else {
                progress = target;
                invalidate();
            }
        }

        @Override
        public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            pressProgress = pressed ? 1f : 0f;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(dp(48), dp(28));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float pad = dp(1);
            trackRect.set(pad, pad, w - pad, h - pad);
            float radius = trackRect.height() / 2f;

            int trackColor = ColorUtils.blendARGB(uncheckedTrackColor, accentColor, progress);
            trackPaint.setColor(trackColor);
            canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

            if (progress < 0.99f) {
                strokePaint.setColor(ColorUtils.setAlphaComponent(uncheckedStrokeColor,
                        Math.round(Color.alpha(uncheckedStrokeColor) * (1f - progress))));
                canvas.drawRoundRect(trackRect, radius, radius, strokePaint);
            }

            float thumbH = lerp(dp(18), dp(21), progress);
            float stretch = pressProgress * dp(3.5f);
            float thumbW = thumbH + stretch;
            float minLeft = trackRect.left + dp(4);
            float maxLeft = trackRect.right - dp(3.5f) - thumbW;
            float thumbLeft = lerp(minLeft, maxLeft, progress);
            float cy = trackRect.centerY();

            shadowPaint.setColor(ColorUtils.setAlphaComponent(Color.BLACK, Math.round(lerp(24, 42, progress))));
            thumbRect.set(thumbLeft, cy - thumbH / 2f + dp(1), thumbLeft + thumbW, cy + thumbH / 2f + dp(1));
            canvas.drawRoundRect(thumbRect, thumbH / 2f, thumbH / 2f, shadowPaint);

            thumbPaint.setColor(ColorUtils.blendARGB(0xFFEAEFF5, Color.WHITE, progress));
            thumbRect.set(thumbLeft, cy - thumbH / 2f, thumbLeft + thumbW, cy + thumbH / 2f);
            canvas.drawRoundRect(thumbRect, thumbH / 2f, thumbH / 2f, thumbPaint);
        }
    }

    // =========================================================================================
    // 2. Clean Toggle Row Cell (Icon Squircle + Title + Subtitle + Lock + LotusSwitchView)
    // =========================================================================================

    public static class ToggleData {
        public int iconTintColor;
        public CharSequence subtitle;
        public boolean locked;
    }

    public static class LotusToggleCell extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final ImageView iconView;
        private final FrameLayout iconBadge;
        private final TextView titleView;
        private final TextView subtitleView;
        private final LockBadgeView lockView;
        private final LotusSwitchView switchView;
        private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean needDivider;
        private int boundId = Integer.MIN_VALUE;
        private UItem lastItem;

        public LotusToggleCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setWillNotDraw(false);
            setPadding(dp(16), dp(11), dp(16), dp(11));

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            addView(row, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            iconBadge = new FrameLayout(context);
            iconView = new ImageView(context);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            iconBadge.addView(iconView, LayoutHelper.createFrame(20, 20, Gravity.CENTER));
            row.addView(iconBadge, LayoutHelper.createLinear(36, 36, Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            titleView.setTypeface(AndroidUtilities.bold());
            textCol.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            subtitleView = new TextView(context);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            subtitleView.setLineSpacing(dp(1), 1f);
            textCol.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

            lockView = new LockBadgeView(context);
            row.addView(lockView, LayoutHelper.createLinear(20, 20, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

            switchView = new LotusSwitchView(context);
            row.addView(switchView, LayoutHelper.createLinear(48, 28, Gravity.CENTER_VERTICAL));
        }

        public void bind(UItem item, boolean divider) {
            boolean animated = boundId == item.id;
            boundId = item.id;
            needDivider = divider;
            lastItem = item;

            int accent = resolveAccent(resourcesProvider);
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);

            ToggleData data = item.object instanceof ToggleData ? (ToggleData) item.object : null;
            int tint = data != null && data.iconTintColor != 0 ? data.iconTintColor : accent;

            if (item.iconResId != 0) {
                org.telegram.utils.lotus.LotusIconPackManager iconMgr = org.telegram.utils.lotus.LotusIconPackManager.getInstance();
                boolean hasCustomArchiveIcon = iconMgr.hasCustomArchiveIcon(getContext(), item.iconResId);
                iconBadge.setVisibility(VISIBLE);
                iconBadge.setBackground(Theme.createRoundRectDrawable(dp(11), ColorUtils.setAlphaComponent(tint, 34)));
                iconView.setImageDrawable(iconMgr.getDrawable(getContext(), item.iconResId));
                if (hasCustomArchiveIcon) {
                    iconView.clearColorFilter();
                } else {
                    iconView.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
                }
            } else {
                iconBadge.setVisibility(GONE);
            }

            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setText(item.text);
            titleView.setTextColor(textColor);

            CharSequence sub = data != null ? data.subtitle : item.subtext;
            if (!TextUtils.isEmpty(sub)) {
                subtitleView.setVisibility(VISIBLE);
                subtitleView.setTypeface(AndroidUtilities.getRegularTypeface());
                subtitleView.setText(sub);
                subtitleView.setTextColor(grayColor);
            } else {
                subtitleView.setVisibility(GONE);
            }

            boolean locked = item.locked || (data != null && data.locked);
            lockView.setVisibility(locked ? VISIBLE : GONE);
            lockView.setColor(accent);

            switchView.setAccentColor(item.red ? Theme.getColor(Theme.key_text_RedBold, resourcesProvider) : accent, grayColor);
            switchView.setChecked(item.checked, animated);
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            invalidate();
        }

        @Override
        public void updateColors() {
            if (lastItem != null) {
                bind(lastItem, needDivider);
            } else {
                titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
                subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
                dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                int left = iconBadge.getVisibility() == VISIBLE ? dp(66) : dp(16);
                canvas.drawLine(left, getHeight() - 1, getWidth() - dp(16), getHeight() - 1, dividerPaint);
            }
        }

        public static class Factory extends UItem.UItemFactory<LotusToggleCell> {
            static { setup(new Factory()); }

            @Override
            public LotusToggleCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                LotusToggleCell cell = new LotusToggleCell(context, resourcesProvider);
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return cell;
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                ((LotusToggleCell) view).bind(item, divider);
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a.id == b.id && a.iconResId == b.iconResId;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a.id == b.id && a.checked == b.checked && a.locked == b.locked && a.red == b.red
                        && a.iconResId == b.iconResId && TextUtils.equals(a.text, b.text) && TextUtils.equals(a.subtext, b.subtext);
            }

            public static UItem of(int id, int iconResId, int iconTintColor, CharSequence title, CharSequence subtitle, boolean checked) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.iconResId = iconResId;
                item.text = title;
                item.subtext = subtitle;
                item.checked = checked;
                ToggleData data = new ToggleData();
                data.iconTintColor = iconTintColor;
                data.subtitle = subtitle;
                item.object = data;
                return item;
            }

            public static UItem of(int id, CharSequence title, CharSequence subtitle, boolean checked) {
                return of(id, 0, 0, title, subtitle, checked);
            }
        }
    }

    private static class LockBadgeView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color = Theme.getColor(Theme.key_featuredStickers_addButton);

        LockBadgeView(Context context) {
            super(context);
        }

        void setColor(int color) {
            this.color = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            paint.setColor(color);
            drawLockGlyph(canvas, paint, getWidth() / 2f, getHeight() / 2f, 8f);
        }
    }

    // =========================================================================================
    // 3. Modern Action Card Row (Squircle Icon + Title + Subtitle + Pill Value Badge + Chevron)
    // =========================================================================================

    public static class LotusActionCell extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final FrameLayout iconBadge;
        private final ImageView iconView;
        private final TextView titleView;
        private final TextView subtitleView;
        private final TextView valuePillView;
        private final ChevronView chevronView;
        private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean needDivider;
        private UItem lastItem;

        public LotusActionCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setWillNotDraw(false);
            setPadding(dp(16), dp(12), dp(16), dp(12));

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            addView(row, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            iconBadge = new FrameLayout(context);
            iconView = new ImageView(context);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            iconBadge.addView(iconView, LayoutHelper.createFrame(20, 20, Gravity.CENTER));
            row.addView(iconBadge, LayoutHelper.createLinear(36, 36, Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            titleView.setTypeface(AndroidUtilities.bold());
            textCol.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            subtitleView = new TextView(context);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            subtitleView.setLineSpacing(dp(1), 1f);
            textCol.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

            valuePillView = new TextView(context);
            valuePillView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            valuePillView.setTypeface(AndroidUtilities.bold());
            valuePillView.setPadding(dp(10), dp(4), dp(10), dp(4));
            valuePillView.setMaxLines(1);
            valuePillView.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(valuePillView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 6, 0));

            chevronView = new ChevronView(context);
            row.addView(chevronView, LayoutHelper.createLinear(14, 18, Gravity.CENTER_VERTICAL));
        }

        public void bind(UItem item, boolean divider) {
            needDivider = divider;
            lastItem = item;
            int accent = resolveAccent(resourcesProvider);
            int tint = item.red
                    ? Theme.getColor(Theme.key_text_RedBold, resourcesProvider)
                    : (item.intValue != 0 ? item.intValue : accent);
            int textColor = item.red
                    ? Theme.getColor(Theme.key_text_RedBold, resourcesProvider)
                    : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);

            if (item.iconResId != 0) {
                org.telegram.utils.lotus.LotusIconPackManager iconMgr = org.telegram.utils.lotus.LotusIconPackManager.getInstance();
                boolean hasCustomArchiveIcon = iconMgr.hasCustomArchiveIcon(getContext(), item.iconResId);
                iconBadge.setVisibility(VISIBLE);
                iconBadge.setBackground(Theme.createRoundRectDrawable(dp(11), ColorUtils.setAlphaComponent(tint, 34)));
                boolean brandLogo = item.iconResId == R.drawable.ic_lotus_logo_round;
                if (brandLogo) {
                    iconView.setImageResource(R.drawable.ic_lotus_logo_round);
                } else {
                    iconView.setImageDrawable(iconMgr.getDrawable(getContext(), item.iconResId));
                }
                if (brandLogo || hasCustomArchiveIcon) {
                    iconView.clearColorFilter();
                } else {
                    iconView.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
                }
            } else {
                iconBadge.setVisibility(GONE);
            }

            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setText(item.text);
            titleView.setTextColor(textColor);

            if (!TextUtils.isEmpty(item.subtext)) {
                subtitleView.setVisibility(VISIBLE);
                subtitleView.setTypeface(AndroidUtilities.getRegularTypeface());
                subtitleView.setText(item.subtext);
                subtitleView.setTextColor(grayColor);
            } else {
                subtitleView.setVisibility(GONE);
            }

            if (!TextUtils.isEmpty(item.textValue)) {
                valuePillView.setVisibility(VISIBLE);
                valuePillView.setText(item.textValue);
                valuePillView.setTextColor(tint);
                valuePillView.setBackground(Theme.createRoundRectDrawable(dp(10), ColorUtils.setAlphaComponent(tint, 26)));
            } else {
                valuePillView.setVisibility(GONE);
            }

            chevronView.setVisibility(item.red ? GONE : VISIBLE);
            chevronView.setColor(ColorUtils.setAlphaComponent(grayColor, 175));
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            invalidate();
        }

        @Override
        public void updateColors() {
            if (lastItem != null) {
                bind(lastItem, needDivider);
            } else {
                titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
                subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
                dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                int left = iconBadge.getVisibility() == VISIBLE ? dp(66) : dp(16);
                canvas.drawLine(left, getHeight() - 1, getWidth() - dp(16), getHeight() - 1, dividerPaint);
            }
        }

        public static class Factory extends UItem.UItemFactory<LotusActionCell> {
            static { setup(new Factory()); }

            @Override
            public LotusActionCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                LotusActionCell cell = new LotusActionCell(context, resourcesProvider);
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return cell;
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                ((LotusActionCell) view).bind(item, divider);
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a.id == b.id && a.iconResId == b.iconResId;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a.id == b.id && a.intValue == b.intValue && a.red == b.red
                        && TextUtils.equals(a.text, b.text) && TextUtils.equals(a.subtext, b.subtext)
                        && TextUtils.equals(a.textValue, b.textValue);
            }

            public static UItem of(int id, int iconResId, int iconTintColor, CharSequence title, CharSequence subtitle, CharSequence valuePill) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.iconResId = iconResId;
                item.intValue = iconTintColor;
                item.text = title;
                item.subtext = subtitle;
                item.textValue = valuePill;
                return item;
            }
        }
    }

    private static class ChevronView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ChevronView(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(dpf2(1.8f));
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            drawChevron(canvas, paint, getWidth() / 2f, getHeight() / 2f, 0f, 4.2f);
        }
    }

    // =========================================================================================
    // 4. Inline Sliding Pill Segmented Control (replaces clunky modal radio lists)
    // =========================================================================================

    public static class LotusSegmentedCell extends LinearLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final TextView labelView;
        private final TextView subtitleView;
        private final SegmentedBarView barView;
        private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean needDivider;

        public LotusSegmentedCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setWillNotDraw(false);
            setPadding(dp(16), dp(12), dp(16), dp(14));

            labelView = new TextView(context);
            labelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
            labelView.setTypeface(AndroidUtilities.bold());
            addView(labelView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            subtitleView = new TextView(context);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.2f);
            addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

            barView = new SegmentedBarView(context, resourcesProvider);
            addView(barView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 10, 0, 0));
        }

        public void bind(UItem item, boolean divider) {
            needDivider = divider;
            labelView.setText(item.text);
            labelView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));

            if (!TextUtils.isEmpty(item.subtext)) {
                subtitleView.setVisibility(VISIBLE);
                subtitleView.setText(item.subtext);
                subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            } else {
                subtitleView.setVisibility(GONE);
            }

            String[] options = item.texts;
            @SuppressWarnings("unchecked")
            Utilities.Callback<Integer> callback = item.intCallback;
            barView.setOptions(item.id, options, item.intValue, idx -> {
                item.intValue = idx;
                if (callback != null) {
                    callback.run(idx);
                }
            });
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            invalidate();
        }

        @Override
        public void updateColors() {
            labelView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            barView.invalidate();
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                canvas.drawLine(dp(16), getHeight() - 1, getWidth() - dp(16), getHeight() - 1, dividerPaint);
            }
        }

        private static class SegmentedBarView extends View {
            private final Theme.ResourcesProvider resourcesProvider;
            private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rect = new RectF();

            private int boundId = Integer.MIN_VALUE;
            private String[] options = new String[0];
            private int selectedIndex;
            private float animatedIndex;
            private float animatedCol;
            private float animatedRow;
            private float pillScale = 1f;
            private int pressedIndex = -1;
            private float downX;
            private float downY;
            private boolean touchCanceled;
            private boolean twoRows;
            private ValueAnimator animator;
            private Utilities.Callback<Integer> callback;

            SegmentedBarView(Context context, Theme.ResourcesProvider resourcesProvider) {
                super(context);
                this.resourcesProvider = resourcesProvider;
                textPaint.setTextSize(dp(12.5f));
                textPaint.setTypeface(AndroidUtilities.bold());
                textPaint.setTextAlign(Paint.Align.CENTER);
                setClickable(true);
            }

            private boolean shouldUseTwoRows(int availWidth) {
                if (options.length < 4 || availWidth <= 0) {
                    return false;
                }
                float segW = (availWidth - dp(6)) / (float) options.length;
                for (String opt : options) {
                    if (textPaint.measureText(opt) > segW - dp(8)) {
                        return true;
                    }
                }
                return false;
            }

            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int w = MeasureSpec.getSize(widthMeasureSpec);
                boolean nextTwoRows = shouldUseTwoRows(w);
                if (twoRows != nextTwoRows) {
                    twoRows = nextTwoRows;
                    if (animator == null || !animator.isRunning()) {
                        animatedIndex = selectedIndex;
                        animatedCol = twoRows ? (selectedIndex % 2) : selectedIndex;
                        animatedRow = twoRows ? (selectedIndex / 2) : 0f;
                    }
                    invalidate();
                }
                setMeasuredDimension(w, dp(twoRows ? 86 : 42));
            }

            private void animateToSelection(int clamped, boolean animated) {
                float targetCol = twoRows ? (clamped % 2) : clamped;
                float targetRow = twoRows ? (clamped / 2) : 0f;
                this.selectedIndex = clamped;
                if (animator != null) {
                    animator.cancel();
                    animator = null;
                }
                if (animated && isAttachedToWindow()) {
                    final float startIdx = animatedIndex;
                    final float startCol = animatedCol;
                    final float startRow = animatedRow;
                    animator = ValueAnimator.ofFloat(0f, 1f);
                    animator.setDuration(260);
                    animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                    animator.addUpdateListener(a -> {
                        float t = (float) a.getAnimatedValue();
                        animatedIndex = lerp(startIdx, clamped, t);
                        animatedCol = lerp(startCol, targetCol, t);
                        animatedRow = lerp(startRow, targetRow, t);
                        pillScale = 1f - 0.04f * (float) Math.sin(t * Math.PI);
                        invalidate();
                    });
                    animator.start();
                } else {
                    animatedIndex = clamped;
                    animatedCol = targetCol;
                    animatedRow = targetRow;
                    pillScale = 1f;
                    invalidate();
                }
            }

            void setOptions(int id, String[] opts, int selected, Utilities.Callback<Integer> cb) {
                boolean sameId = boundId == id && Arrays.equals(this.options, opts);
                this.boundId = id;
                this.options = opts != null ? opts : new String[0];
                this.callback = cb;
                int mw = getMeasuredWidth();
                if (mw > 0) {
                    twoRows = shouldUseTwoRows(mw);
                }
                int clamped = Math.max(0, Math.min(Math.max(0, this.options.length - 1), selected));
                if (!sameId) {
                    animateToSelection(clamped, false);
                    requestLayout();
                } else if (this.selectedIndex != clamped) {
                    animateToSelection(clamped, true);
                }
                invalidate();
            }

            private int indexAt(float x, float y) {
                if (options.length == 0) return -1;
                int idx;
                if (twoRows) {
                    int cols = 2;
                    int rows = (options.length + 1) / 2;
                    int c = Math.max(0, Math.min(cols - 1, (int) (x / Math.max(1f, getWidth() / (float) cols))));
                    int r = Math.max(0, Math.min(rows - 1, (int) (y / Math.max(1f, getHeight() / (float) rows))));
                    idx = r * cols + c;
                } else {
                    idx = (int) (x / Math.max(1f, getWidth() / (float) options.length));
                }
                return Math.max(0, Math.min(options.length - 1, idx));
            }

            @Override
            protected void onDraw(Canvas canvas) {
                int w = getWidth();
                int h = getHeight();
                if (w <= 0 || h <= 0 || options.length == 0) return;

                int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
                int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
                int accent = resolveAccent(resourcesProvider);

                bgPaint.setColor(ColorUtils.setAlphaComponent(grayColor, 26));
                rect.set(0, 0, w, h);
                canvas.drawRoundRect(rect, dp(14), dp(14), bgPaint);

                int count = options.length;
                float pad = dp(4);
                Paint.FontMetrics fm = textPaint.getFontMetrics();

                if (twoRows) {
                    int cols = 2;
                    int rows = (count + 1) / 2;
                    float segW = (w - pad * 2f) / cols;
                    float segH = (h - pad * 2f) / rows;
                    if (pressedIndex >= 0 && pressedIndex < count && pressedIndex != selectedIndex) {
                        int pr = pressedIndex / cols;
                        int pc = pressedIndex % cols;
                        rect.set(pad + pc * segW, pad + pr * segH, pad + (pc + 1) * segW, pad + (pr + 1) * segH);
                        pillPaint.setColor(ColorUtils.setAlphaComponent(grayColor, 24));
                        canvas.drawRoundRect(rect, dp(10.5f), dp(10.5f), pillPaint);
                    }
                    float pillLeft = pad + animatedCol * segW;
                    float pillTop = pad + animatedRow * segH;
                    float insetX = segW * (1f - pillScale) * 0.5f;
                    float insetY = segH * (1f - pillScale) * 0.5f;
                    rect.set(pillLeft + insetX, pillTop + insetY, pillLeft + segW - insetX, pillTop + segH - insetY);
                    pillPaint.setColor(ColorUtils.setAlphaComponent(accent, 48));
                    canvas.drawRoundRect(rect, dp(10.5f), dp(10.5f), pillPaint);

                    for (int i = 0; i < count; i++) {
                        int r = i / cols;
                        int c = i % cols;
                        float dist = Math.min(1f, Math.max(Math.abs(animatedCol - c), Math.abs(animatedRow - r)));
                        int col = ColorUtils.blendARGB(accent, ColorUtils.blendARGB(grayColor, textColor, 0.35f), dist);
                        textPaint.setColor(col);
                        float cellCy = pad + segH * (r + 0.5f);
                        float textY = cellCy - (fm.ascent + fm.descent) / 2f;
                        String label = TextUtils.ellipsize(options[i], textPaint, segW - dp(10), TextUtils.TruncateAt.END).toString();
                        canvas.drawText(label, pad + segW * (c + 0.5f), textY, textPaint);
                    }
                } else {
                    float segW = (w - pad * 2f) / count;
                    if (pressedIndex >= 0 && pressedIndex < count && pressedIndex != selectedIndex) {
                        rect.set(pad + pressedIndex * segW, pad, pad + (pressedIndex + 1) * segW, h - pad);
                        pillPaint.setColor(ColorUtils.setAlphaComponent(grayColor, 24));
                        canvas.drawRoundRect(rect, dp(9.5f), dp(9.5f), pillPaint);
                    }
                    float pillLeft = pad + animatedIndex * segW;
                    float insetX = segW * (1f - pillScale) * 0.5f;
                    float insetY = (h - pad * 2f) * (1f - pillScale) * 0.5f;
                    rect.set(pillLeft + insetX, pad + insetY, pillLeft + segW - insetX, h - pad - insetY);

                    pillPaint.setColor(ColorUtils.setAlphaComponent(accent, 48));
                    canvas.drawRoundRect(rect, dp(9.5f), dp(9.5f), pillPaint);

                    float textY = h / 2f - (fm.ascent + fm.descent) / 2f;
                    for (int i = 0; i < count; i++) {
                        float dist = Math.min(1f, Math.abs(animatedIndex - i));
                        int col = ColorUtils.blendARGB(accent, ColorUtils.blendARGB(grayColor, textColor, 0.35f), dist);
                        textPaint.setColor(col);
                        String label = TextUtils.ellipsize(options[i], textPaint, segW - dp(8), TextUtils.TruncateAt.END).toString();
                        canvas.drawText(label, pad + segW * (i + 0.5f), textY, textPaint);
                    }
                }
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (options.length == 0) return false;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downX = event.getX();
                    downY = event.getY();
                    touchCanceled = false;
                    pressedIndex = indexAt(downX, downY);
                    invalidate();
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    if (!touchCanceled) {
                        float slop = AndroidUtilities.touchSlop;
                        if (Math.abs(event.getX() - downX) > slop || Math.abs(event.getY() - downY) > slop) {
                            touchCanceled = true;
                            pressedIndex = -1;
                            invalidate();
                        }
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    touchCanceled = true;
                    pressedIndex = -1;
                    invalidate();
                    return false;
                } else if (action == MotionEvent.ACTION_UP) {
                    int idx = indexAt(event.getX(), event.getY());
                    pressedIndex = -1;
                    if (!touchCanceled && idx >= 0 && idx != selectedIndex) {
                        playSoundEffect(SoundEffectConstants.CLICK);
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        animateToSelection(idx, true);
                        if (callback != null) {
                            callback.run(idx);
                        }
                    } else {
                        invalidate();
                    }
                    return true;
                }
                return super.onTouchEvent(event);
            }
        }

        public static class Factory extends UItem.UItemFactory<LotusSegmentedCell> {
            static { setup(new Factory()); }

            @Override
            public LotusSegmentedCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                LotusSegmentedCell cell = new LotusSegmentedCell(context, resourcesProvider);
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return cell;
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                ((LotusSegmentedCell) view).bind(item, divider);
            }

            @Override
            public boolean isClickable() {
                return false;
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a.id == b.id;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a.id == b.id && a.intValue == b.intValue && Arrays.equals(a.texts, b.texts)
                        && TextUtils.equals(a.text, b.text) && TextUtils.equals(a.subtext, b.subtext);
            }

            public static UItem of(int id, CharSequence title, CharSequence subtitle, String[] choices, int selectedIndex, Utilities.Callback<Integer> onSelected) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.text = title;
                item.subtext = subtitle;
                item.texts = choices;
                item.intValue = selectedIndex;
                item.intCallback = onSelected;
                return item;
            }
        }
    }

    // =========================================================================================
    // 5. Sleek Expandable Ghost Master Header + Sub-Option Row
    // =========================================================================================

    public static class LotusGhostMasterCell extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final FrameLayout iconBadge;
        private final ImageView iconView;
        private final TextView titleView;
        private final TextView countPill;
        private final ExpandChevronView expandChevron;
        private final LotusSwitchView switchView;
        private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean needDivider;
        private int boundId = Integer.MIN_VALUE;
        private UItem lastItem;

        public LotusGhostMasterCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setWillNotDraw(false);
            setPadding(dp(16), dp(14), dp(16), dp(14));

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            addView(row, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            iconBadge = new FrameLayout(context);
            iconView = new ImageView(context);
            iconView.setImageResource(R.drawable.ic_lotus_ghost);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            iconBadge.addView(iconView, LayoutHelper.createFrame(22, 22, Gravity.CENTER));
            row.addView(iconBadge, LayoutHelper.createLinear(40, 40, Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));

            LinearLayout titleRow = new LinearLayout(context);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            textCol.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            titleView.setTypeface(AndroidUtilities.bold());
            titleRow.addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            countPill = new TextView(context);
            countPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            countPill.setTypeface(AndroidUtilities.bold());
            countPill.setPadding(dp(8), dp(2), dp(8), dp(2));
            titleRow.addView(countPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 8, 0, 0, 0));

            expandChevron = new ExpandChevronView(context);
            expandChevron.setPadding(dp(8), dp(8), dp(8), dp(8));
            row.addView(expandChevron, LayoutHelper.createLinear(32, 32, Gravity.CENTER_VERTICAL, 0, 0, 6, 0));

            switchView = new LotusSwitchView(context);
            row.addView(switchView, LayoutHelper.createLinear(48, 28, Gravity.CENTER_VERTICAL));
        }

        public void bind(UItem item, boolean divider) {
            boolean animated = boundId == item.id;
            boundId = item.id;
            needDivider = divider;
            lastItem = item;

            int accent = resolveAccent(resourcesProvider);
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);

            iconBadge.setBackground(Theme.createRoundRectDrawable(dp(12), ColorUtils.setAlphaComponent(accent, item.checked ? 42 : 24)));
            iconView.setColorFilter(new PorterDuffColorFilter(item.checked ? accent : grayColor, PorterDuff.Mode.SRC_IN));

            titleView.setText(item.text);
            titleView.setTextColor(textColor);

            countPill.setText(item.animatedText);
            countPill.setTextColor(item.checked ? accent : grayColor);
            countPill.setBackground(Theme.createRoundRectDrawable(dp(9), ColorUtils.setAlphaComponent(item.checked ? accent : grayColor, 28)));

            expandChevron.setColor(grayColor);
            expandChevron.setExpanded(!item.collapsed, animated);
            expandChevron.setOnClickListener(null);
            expandChevron.setClickable(false);

            switchView.setAccentColor(accent, grayColor);
            switchView.setChecked(item.checked, animated);
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            invalidate();
        }

        public boolean isTouchOnSwitch(float x) {
            int switchZoneWidth = dp(48 + 16 + 4);
            return getWidth() > 0 && x >= getWidth() - switchZoneWidth;
        }

        @Override
        public void updateColors() {
            if (lastItem != null) {
                bind(lastItem, needDivider);
            } else {
                titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
                dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                canvas.drawLine(dp(70), getHeight() - 1, getWidth() - dp(16), getHeight() - 1, dividerPaint);
            }
        }

        private static class ExpandChevronView extends View {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private float rotation = 90f;
            private ValueAnimator animator;

            ExpandChevronView(Context context) {
                super(context);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(dpf2(1.9f));
                setClickable(true);
            }

            void setColor(int color) {
                paint.setColor(color);
                invalidate();
            }

            void setExpanded(boolean expanded, boolean animated) {
                float target = expanded ? 270f : 90f;
                if (animator != null) {
                    animator.cancel();
                    animator = null;
                }
                if (animated && isAttachedToWindow()) {
                    animator = ValueAnimator.ofFloat(rotation, target);
                    animator.setDuration(200);
                    animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                    animator.addUpdateListener(a -> {
                        rotation = (float) a.getAnimatedValue();
                        invalidate();
                    });
                    animator.start();
                } else {
                    rotation = target;
                    invalidate();
                }
            }

            @Override
            protected void onDraw(Canvas canvas) {
                drawChevron(canvas, paint, getWidth() / 2f, getHeight() / 2f, rotation, 4.5f);
            }
        }

        public static class Factory extends UItem.UItemFactory<LotusGhostMasterCell> {
            static { setup(new Factory()); }

            @Override
            public LotusGhostMasterCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                LotusGhostMasterCell cell = new LotusGhostMasterCell(context, resourcesProvider);
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return cell;
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                ((LotusGhostMasterCell) view).bind(item, divider);
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a.id == b.id;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a.id == b.id && a.checked == b.checked && a.collapsed == b.collapsed
                        && TextUtils.equals(a.text, b.text) && TextUtils.equals(a.animatedText, b.animatedText);
            }

            public static UItem of(int id, CharSequence title, CharSequence countBadge, boolean checked, boolean expanded, View.OnClickListener onExpandClick) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.text = title;
                item.animatedText = countBadge;
                item.checked = checked;
                item.collapsed = !expanded;
                item.clickCallback = onExpandClick;
                return item;
            }
        }
    }

    public static class LotusSubOptionCell extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final SubCheckView checkView;
        private final TextView titleView;
        private final LockBadgeView lockView;
        private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean needDivider;
        private int boundId = Integer.MIN_VALUE;
        private UItem lastItem;

        public LotusSubOptionCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setWillNotDraw(false);
            setPadding(dp(22), dp(11), dp(16), dp(11));

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            addView(row, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            checkView = new SubCheckView(context);
            row.addView(checkView, LayoutHelper.createLinear(22, 22, Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
            row.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

            lockView = new LockBadgeView(context);
            row.addView(lockView, LayoutHelper.createLinear(20, 20, Gravity.CENTER_VERTICAL));
        }

        public void bind(UItem item, boolean divider) {
            boolean animated = boundId == item.id;
            boundId = item.id;
            needDivider = divider;
            lastItem = item;

            int accent = resolveAccent(resourcesProvider);
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);

            checkView.setAccentColor(accent, grayColor);
            checkView.setChecked(item.checked, animated);

            titleView.setText(item.text);
            titleView.setTextColor(textColor);

            lockView.setVisibility(item.locked ? VISIBLE : GONE);
            lockView.setColor(accent);
            dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
            invalidate();
        }

        @Override
        public void updateColors() {
            if (lastItem != null) {
                bind(lastItem, needDivider);
            } else {
                titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
                dividerPaint.setColor(Theme.getColor(Theme.key_divider, resourcesProvider));
                invalidate();
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (needDivider) {
                canvas.drawLine(dp(58), getHeight() - 1, getWidth() - dp(16), getHeight() - 1, dividerPaint);
            }
        }

        private static class SubCheckView extends View {
            private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rect = new RectF();
            private boolean checked;
            private float progress;
            private ValueAnimator animator;
            private int accentColor = Theme.getColor(Theme.key_featuredStickers_addButton);
            private int borderColor = 0x558899AA;

            SubCheckView(Context context) {
                super(context);
                strokePaint.setStyle(Paint.Style.STROKE);
                strokePaint.setStrokeWidth(dpf2(1.7f));
                tickPaint.setStyle(Paint.Style.STROKE);
                tickPaint.setStrokeCap(Paint.Cap.ROUND);
                tickPaint.setStrokeJoin(Paint.Join.ROUND);
                tickPaint.setStrokeWidth(dpf2(2f));
                tickPaint.setColor(Color.WHITE);
            }

            void setAccentColor(int accent, int gray) {
                this.accentColor = accent;
                this.borderColor = ColorUtils.setAlphaComponent(gray, 110);
                invalidate();
            }

            void setChecked(boolean checked, boolean animated) {
                if (this.checked == checked && animated) return;
                this.checked = checked;
                float target = checked ? 1f : 0f;
                if (animator != null) {
                    animator.cancel();
                    animator = null;
                }
                if (animated && isAttachedToWindow()) {
                    animator = ValueAnimator.ofFloat(progress, target);
                    animator.setDuration(190);
                    animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                    animator.addUpdateListener(a -> {
                        progress = (float) a.getAnimatedValue();
                        invalidate();
                    });
                    animator.start();
                } else {
                    progress = target;
                    invalidate();
                }
            }

            @Override
            protected void onDraw(Canvas canvas) {
                float w = getWidth();
                float h = getHeight();
                float pad = dp(1);
                rect.set(pad, pad, w - pad, h - pad);
                float rad = dp(7);

                if (progress > 0.01f) {
                    fillPaint.setColor(ColorUtils.setAlphaComponent(accentColor, Math.round(255 * progress)));
                    canvas.drawRoundRect(rect, rad, rad, fillPaint);
                }
                if (progress < 0.99f) {
                    strokePaint.setColor(ColorUtils.setAlphaComponent(borderColor, Math.round(Color.alpha(borderColor) * (1f - progress))));
                    canvas.drawRoundRect(rect, rad, rad, strokePaint);
                }
                if (progress > 0.25f) {
                    float cx = w / 2f;
                    float cy = h / 2f;
                    tickPaint.setAlpha(Math.round(255 * Math.min(1f, (progress - 0.25f) / 0.75f)));
                    canvas.drawLine(cx - dp(4), cy + dp(0.2f), cx - dp(1), cy + dp(3.2f), tickPaint);
                    canvas.drawLine(cx - dp(1), cy + dp(3.2f), cx + dp(4.5f), cy - dp(2.8f), tickPaint);
                }
            }
        }

        public static class Factory extends UItem.UItemFactory<LotusSubOptionCell> {
            static { setup(new Factory()); }

            @Override
            public LotusSubOptionCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                LotusSubOptionCell cell = new LotusSubOptionCell(context, resourcesProvider);
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return cell;
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                ((LotusSubOptionCell) view).bind(item, divider);
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a.id == b.id;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                return a.id == b.id && a.checked == b.checked && a.locked == b.locked && TextUtils.equals(a.text, b.text);
            }

            public static UItem of(int id, CharSequence title, boolean checked, boolean locked) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.text = title;
                item.checked = checked;
                item.locked = locked;
                return item;
            }
        }
    }

    // =========================================================================================
    // 6. Lotus Main Hub Hero Card (Aura Glow + Brand Pill + Quick-Status Toggle Chips)
    // =========================================================================================

    public static class HubHeroData {
        public CharSequence brandTitle;
        public CharSequence versionText;
        public boolean ghostOn;
        public boolean spyOn;
        public boolean bgOn;
        public Runnable onCopyVersion;
        public Runnable onToggleGhost;
        public Runnable onOpenSpy;
        public Runnable onToggleBg;
    }

    public static class LotusHubHeroCell extends LinearLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ImageView logoView;
        private final TextView titleView;
        private final TextView versionPill;
        private final QuickChipView ghostChip;
        private final QuickChipView spyChip;
        private final QuickChipView bgChip;
        private HubHeroData lastData;

        public LotusHubHeroCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setWillNotDraw(false);
            setPadding(dp(20), dp(12), dp(20), dp(20));

            logoView = new ImageView(context);
            logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logoView.setImageResource(R.drawable.ic_lotus_logo_round);
            addView(logoView, LayoutHelper.createLinear(88, 88, Gravity.CENTER_HORIZONTAL, 0, 6, 0, 0));

            titleView = new TextView(context);
            titleView.setGravity(Gravity.CENTER_HORIZONTAL);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 23);
            titleView.setTypeface(AndroidUtilities.bold());
            addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 14, 0, 0));

            versionPill = new TextView(context);
            versionPill.setGravity(Gravity.CENTER);
            versionPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            versionPill.setTypeface(AndroidUtilities.bold());
            versionPill.setPadding(dp(12), dp(4), dp(12), dp(4));
            addView(versionPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 6, 0, 0));

            LinearLayout chipsRow = new LinearLayout(context);
            chipsRow.setOrientation(LinearLayout.HORIZONTAL);
            chipsRow.setGravity(Gravity.CENTER);
            addView(chipsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 16, 0, 0));

            ghostChip = new QuickChipView(context);
            spyChip = new QuickChipView(context);
            bgChip = new QuickChipView(context);
            chipsRow.addView(ghostChip, LayoutHelper.createLinear(0, 36, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
            chipsRow.addView(spyChip, LayoutHelper.createLinear(0, 36, 1f, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
            chipsRow.addView(bgChip, LayoutHelper.createLinear(0, 36, 1f, Gravity.CENTER_VERTICAL));
        }

        public void bind(HubHeroData data) {
            lastData = data;
            int accent = resolveAccent(resourcesProvider);
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);

            titleView.setText(data.brandTitle);
            titleView.setTextColor(textColor);

            versionPill.setText(data.versionText);
            versionPill.setTextColor(accent);
            versionPill.setBackground(Theme.createRoundRectDrawable(dp(12), ColorUtils.setAlphaComponent(accent, 26)));
            versionPill.setOnClickListener(v -> {
                if (data.onCopyVersion != null) data.onCopyVersion.run();
            });

            ghostChip.bind(R.drawable.ic_lotus_ghost, LocaleController.getString(R.string.LotusChipGhost), data.ghostOn, accent, grayColor, data.onToggleGhost);
            spyChip.bind(R.drawable.ic_lotus_spy, LocaleController.getString(R.string.LotusChipSpy), data.spyOn, 0xFF7C6BFF, grayColor, data.onOpenSpy);
            bgChip.bind(R.drawable.ic_lotus_bg_notif, LocaleController.getString(R.string.LotusChipBg), data.bgOn, 0xFF2EB88B, grayColor, data.onToggleBg);
            invalidate();
        }

        @Override
        public void updateColors() {
            if (lastData != null) {
                bind(lastData);
            } else {
                titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int accent = resolveAccent(resourcesProvider);
            float cx = getWidth() / 2f;
            float cy = dp(18 + 44);
            float radius = dp(78);
            auraPaint.setShader(new RadialGradient(cx, cy, radius,
                    ColorUtils.setAlphaComponent(accent, 48),
                    ColorUtils.setAlphaComponent(accent, 0),
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, radius, auraPaint);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec);
        }

        private static class QuickChipView extends LinearLayout {
            private final ImageView iconView;
            private final TextView labelView;
            private final View dotView;

            QuickChipView(Context context) {
                super(context);
                setOrientation(HORIZONTAL);
                setGravity(Gravity.CENTER);
                setPadding(dp(8), 0, dp(8), 0);

                iconView = new ImageView(context);
                iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                addView(iconView, LayoutHelper.createLinear(15, 15, Gravity.CENTER_VERTICAL, 0, 0, 5, 0));

                labelView = new TextView(context);
                labelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.2f);
                labelView.setTypeface(AndroidUtilities.bold());
                labelView.setMaxLines(1);
                labelView.setEllipsize(TextUtils.TruncateAt.END);
                addView(labelView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 0, 5, 0));

                dotView = new View(context);
                addView(dotView, LayoutHelper.createLinear(6, 6, Gravity.CENTER_VERTICAL));
            }

            void bind(int iconRes, CharSequence label, boolean active, int accentColor, int grayColor, Runnable onTap) {
                setBackground(Theme.createRoundRectDrawable(dp(12),
                        active ? ColorUtils.setAlphaComponent(accentColor, 34) : ColorUtils.setAlphaComponent(grayColor, 22)));
                iconView.setImageResource(iconRes);
                iconView.setColorFilter(new PorterDuffColorFilter(active ? accentColor : grayColor, PorterDuff.Mode.SRC_IN));
                labelView.setText(label);
                labelView.setTextColor(active ? accentColor : grayColor);
                dotView.setBackground(Theme.createCircleDrawable(dp(3), active ? accentColor : ColorUtils.setAlphaComponent(grayColor, 90)));
                setOnClickListener(v -> {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    if (onTap != null) onTap.run();
                });
            }
        }

        public static class Factory extends UItem.UItemFactory<LotusHubHeroCell> {
            static { setup(new Factory()); }

            @Override
            public LotusHubHeroCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
                LotusHubHeroCell cell = new LotusHubHeroCell(context, resourcesProvider);
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                cell.setTag(RecyclerListView.TAG_NOT_SECTION);
                return cell;
            }

            @Override
            public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
                if (item.object instanceof HubHeroData) {
                    ((LotusHubHeroCell) view).bind((HubHeroData) item.object);
                }
            }

            @Override
            public boolean isShadow() {
                return true;
            }

            @Override
            public boolean isClickable() {
                return false;
            }

            @Override
            public boolean equals(UItem a, UItem b) {
                return a.id == b.id;
            }

            @Override
            public boolean contentsEquals(UItem a, UItem b) {
                if (!(a.object instanceof HubHeroData) || !(b.object instanceof HubHeroData)) return false;
                HubHeroData ha = (HubHeroData) a.object;
                HubHeroData hb = (HubHeroData) b.object;
                return ha.ghostOn == hb.ghostOn && ha.spyOn == hb.spyOn && ha.bgOn == hb.bgOn
                        && TextUtils.equals(ha.versionText, hb.versionText);
            }

            public static UItem of(int id, HubHeroData data) {
                UItem item = UItem.ofFactory(Factory.class);
                item.id = id;
                item.object = data;
                return item;
            }
        }
    }

    // =========================================================================================
    // 7. Reusable Interactive Color Swatch Strip (8 swatches with animated selection ring)
    // =========================================================================================

    public static class LotusColorSwatchesView extends View implements Theme.Colorable {
        private final Paint swatchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int[] colors;
        private int selectedColor;
        private Utilities.Callback<Integer> callback;

        public LotusColorSwatchesView(Context context, int[] colors, int selectedColor, Utilities.Callback<Integer> callback) {
            super(context);
            this.colors = colors;
            this.selectedColor = selectedColor;
            this.callback = callback;
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(dpf2(2.4f));
            setClickable(true);
        }

        public void setSelectedColor(int selectedColor) {
            this.selectedColor = selectedColor;
            invalidate();
        }

        @Override
        public void updateColors() {
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(54);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0 || colors == null || colors.length == 0) return;

            int count = colors.length;
            float padX = dp(16);
            float usableW = w - padX * 2f;
            float step = usableW / count;
            float cy = h / 2f;
            float radius = Math.min(dp(15), step * 0.36f);
            for (int i = 0; i < count; i++) {
                float cx = padX + step * (i + 0.5f);
                int raw = colors[i];
                int c = raw == 0 ? Theme.getColor(Theme.key_featuredStickers_addButton) : raw;
                if (raw == selectedColor) {
                    ringPaint.setColor(c);
                    canvas.drawCircle(cx, cy, radius + dp(3.5f), ringPaint);
                    swatchPaint.setColor(c);
                    canvas.drawCircle(cx, cy, radius - dp(1f), swatchPaint);
                } else {
                    swatchPaint.setColor(c);
                    canvas.drawCircle(cx, cy, radius, swatchPaint);
                }
                if (raw == 0) {
                    // Subtle inner dot indicating "Follow active Telegram theme"
                    swatchPaint.setColor(Color.WHITE);
                    canvas.drawCircle(cx, cy, dp(4f), swatchPaint);
                }
            }
        }

        private float downX, downY;
        private boolean touchMoved;

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (colors == null || colors.length == 0) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                touchMoved = false;
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (!touchMoved && (Math.abs(event.getX() - downX) > AndroidUtilities.touchSlop || Math.abs(event.getY() - downY) > AndroidUtilities.touchSlop)) {
                    touchMoved = true;
                }
                return !touchMoved;
            } else if (action == MotionEvent.ACTION_CANCEL) {
                touchMoved = true;
                return false;
            }
            if (action == MotionEvent.ACTION_UP && !touchMoved && getWidth() > dp(32)) {
                float padX = dp(16);
                float usableW = getWidth() - padX * 2f;
                int index = (int) ((event.getX() - padX) / (usableW / colors.length));
                index = Math.max(0, Math.min(colors.length - 1, index));
                selectedColor = colors[index];
                playSoundEffect(SoundEffectConstants.CLICK);
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                invalidate();
                if (callback != null) {
                    callback.run(selectedColor);
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
