package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.LotusBadgesController;

import java.util.ArrayList;

public class LotusSupportActivity extends UniversalFragment {

    private static final String CARD_NUMBER_RAW = org.telegram.messenger.BuildConfig.LOTUS_SUPPORT_CARD;
    private static final String CARD_NUMBER_FORMATTED = CARD_NUMBER_RAW.replaceAll("(.{4})(?!$)", "$1 ");
    private static final String GITHUB_URL = "https://github.com/Fraykiee/LotusGram";

    private static final int ID_HERO_CARD = 1;
    private static final int ID_GITHUB_ROW = 3;
    private static final int ID_SHARE_ROW = 4;

    private SupportHeroCardView heroCardView;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        heroCardView = new SupportHeroCardView(context, getResourceProvider(), this::copyCardNumber);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawingMode(RecyclerListView.SectionsDrawingMode.FULL_BACKGROUND);
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    private void copyCardNumber() {
        if (!AndroidUtilities.addToClipboard(CARD_NUMBER_RAW)) {
            BulletinFactory.of(this).createErrorBulletin(getString(R.string.ErrorOccurred)).show();
            return;
        }
        heroCardView.showCopied();
        BulletinFactory.of(this).createCopyBulletin(getString(R.string.LotusSupportCardCopied)).show();
    }

    private void shareLotusGram() {
        if (getParentActivity() == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, "LotusGram\n" + GITHUB_URL);
            getParentActivity().startActivity(Intent.createChooser(intent, getString(R.string.LotusSupportShare)));
        } catch (Throwable ignore) {
        }
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.LotusSupportTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (heroCardView != null) {
            heroCardView.updateColors();
            items.add(UItem.asCustom(ID_HERO_CARD, heroCardView));
        }
        items.add(UItem.asHeader(getString(R.string.LotusSupportLinks)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_GITHUB_ROW,
                R.drawable.msg_link2,
                0xFF6366F1,
                "GitHub · LotusGram",
                "github.com/Fraykiee/LotusGram",
                "★"
        ));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_SHARE_ROW,
                R.drawable.msg_share,
                0xFFEC4899,
                getString(R.string.LotusSupportShare),
                getString(R.string.LotusSupportShareHint),
                null
        ));
        items.add(UItem.asShadow(getString(R.string.LotusSupportFooter)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_GITHUB_ROW) {
            if (getParentActivity() != null) {
                Browser.openUrl(getParentActivity(), GITHUB_URL);
            }
        } else if (item.id == ID_SHARE_ROW) {
            shareLotusGram();
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private static final class SupportHeroCardView extends LinearLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resources;
        private final LinearLayout payment;
        private final TextView label, number, copy;
        private final Runnable resetCopy = () -> setCopied(false);

        SupportHeroCardView(Context context, Theme.ResourcesProvider resources, Runnable onCopy) {
            super(context);
            this.resources = resources;
            setOrientation(VERTICAL);
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setTag(RecyclerListView.TAG_NOT_SECTION);
            setPadding(dp(16), dp(12), dp(16), dp(8));

            LinearLayout hero = panel();
            GradientDrawable sky = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF542346, 0xFF301C3E, 0xFF211930});
            sky.setCornerRadius(dp(28));
            sky.setStroke(dp(1), 0x35FFB9DF);
            hero.setBackground(sky);
            hero.setPadding(dp(18), dp(6), dp(18), dp(22));
            hero.addView(new BadgeView(context), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 128));
            TextView title = text(hero, "Supporter", 28, true, 0);
            title.setTextColor(Color.WHITE);
            TextView threshold = text(hero, getString(R.string.LotusSupportThreshold), 14, true, 6);
            threshold.setBackground(rounded(0xFFFFCFE5, 20));
            threshold.setTextColor(0xFF571338);
            threshold.setPadding(dp(14), dp(5), dp(14), dp(5));
            TextView details = text(hero, getString(R.string.LotusSupportSubtitle), 15, false, 12);
            details.setLineSpacing(dp(2), 1f);
            details.setTextColor(0xFFF4E4F2);

            payment = panel();
            if (CARD_NUMBER_RAW.isEmpty()) payment.setVisibility(GONE);
            payment.setPadding(dp(14), dp(18), dp(14), dp(14));
            label = text(payment, getString(R.string.LotusSupportCardTitle), 14, true, 0);
            number = new TextView(context) {
                @Override
                protected void onMeasure(int widthSpec, int heightSpec) {
                    int available = MeasureSpec.getSize(widthSpec);
                    float size = dp(24);
                    if (available > 0) {
                        float width = getPaint().measureText(CARD_NUMBER_FORMATTED);
                        if (width > 0) size = Math.min(size, getTextSize() * (available - 1) / width);
                    }
                    if (getTextSize() != size) setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            number.setTypeface(Typeface.MONOSPACE);
            number.setTextDirection(TEXT_DIRECTION_LTR);
            number.setGravity(Gravity.CENTER);
            number.setText(CARD_NUMBER_FORMATTED);
            number.setPadding(0, dp(8), 0, dp(10));
            number.setOnClickListener(v -> onCopy.run());
            payment.addView(number, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            copy = text(payment, "", 16, true, 4);
            copy.getLayoutParams().width = LayoutHelper.MATCH_PARENT;
            copy.setMinHeight(dp(50));
            copy.setPadding(dp(12), dp(10), dp(12), dp(10));
            copy.setOnClickListener(v -> onCopy.run());
            ScaleStateListAnimator.apply(copy, .025f, 1.2f);
            setCopied(false);
            updateColors();
        }

        private LinearLayout panel() {
            LinearLayout panel = new LinearLayout(getContext());
            panel.setOrientation(VERTICAL);
            panel.setGravity(Gravity.CENTER_HORIZONTAL);
            addView(panel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));
            return panel;
        }

        private TextView text(LinearLayout panel, String value, int size, boolean bold, int top) {
            TextView view = new TextView(getContext());
            view.setText(value);
            view.setGravity(Gravity.CENTER);
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
            if (bold) view.setTypeface(AndroidUtilities.bold());
            panel.addView(view, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL, 0, top, 0, 0));
            return view;
        }

        private static GradientDrawable rounded(int fill, int radius) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(fill);
            bg.setCornerRadius(dp(radius));
            return bg;
        }

        @Override
        public void updateColors() {
            int surface = Theme.getColor(Theme.key_windowBackgroundWhite, resources);
            int ink = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resources);
            boolean dark = ColorUtils.calculateLuminance(surface) < .45;
            GradientDrawable bg = rounded(ColorUtils.blendARGB(surface, 0xFFF472B6, .055f), 24);
            bg.setStroke(dp(1), ColorUtils.setAlphaComponent(ink, 25));
            payment.setBackground(bg);
            label.setTextColor(ColorUtils.blendARGB(ink, surface, .28f));
            number.setTextColor(ink);
            int fill = dark ? 0xFFFFB7D9 : 0xFF9B245F;
            copy.setTextColor(dark ? 0xFF4A0C2B : Color.WHITE);
            copy.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(26), fill,
                    ColorUtils.blendARGB(fill, surface, .16f)));
        }

        private void setCopied(boolean done) {
            copy.setText(getString(done ? R.string.LotusSupportCardCopied : R.string.LotusSupportCardCopy));
        }

        void showCopied() {
            copy.removeCallbacks(resetCopy);
            setCopied(true);
            copy.postDelayed(resetCopy, 2000);
        }

        @Override
        protected void onDetachedFromWindow() {
            copy.removeCallbacks(resetCopy);
            setCopied(false);
            super.onDetachedFromWindow();
        }
    }

    private static final class BadgeView extends ImageView implements NotificationCenter.NotificationCenterDelegate {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path medal = new Path();
        private final RadialGradient glow;
        private boolean appeared;

        BadgeView(Context context) {
            super(context);
            setScaleType(ScaleType.FIT_CENTER);
            setPadding(0, dp(36), 0, dp(36));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            glow = new RadialGradient(0, 0, dp(108), 0x80F050A7, 0x00F050A7, Shader.TileMode.CLAMP);
            for (int i = 0; i < 180; i++) {
                double angle = Math.PI * i / 90;
                double radius = dp(45) + dp(2) * Math.cos(12 * angle);
                float x = (float) (radius * Math.cos(angle));
                float y = (float) (radius * Math.sin(angle));
                if (i == 0) medal.moveTo(x, y);
                else medal.lineTo(x, y);
            }
            medal.close();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusBadgesUpdated);
            LotusBadgesController.getInstance().syncIfNeeded(false);
            updateIcon();
            if (!appeared) {
                appeared = true;
                setScaleX(.75f);
                setScaleY(.75f);
                setRotation(-10);
                animate().scaleX(1).scaleY(1).rotation(0).setDuration(480)
                        .setInterpolator(new OvershootInterpolator(1.3f)).start();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusBadgesUpdated);
            super.onDetachedFromWindow();
        }

        @Override
        public void didReceivedNotification(int id, int account, Object... args) {
            updateIcon();
        }

        private void updateIcon() {
            Bitmap icon = LotusBadgesController.getInstance().getSupporterPreview();
            if (icon == null) setImageResource(R.drawable.ic_lotus_logo);
            else setImageBitmap(icon);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            canvas.save();
            canvas.scale(1f, .58f);
            paint.setShader(glow);
            canvas.drawCircle(0, 0, dp(108), paint);
            canvas.restore();
            paint.setShader(null);
            paint.setColor(0x33FFD4EF);
            canvas.drawPath(medal, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0x85FFC8E4);
            canvas.drawPath(medal, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFD6EC);
            spark(canvas, -72, -15, 6);
            spark(canvas, 76, 11, 5);
            spark(canvas, 59, -35, 3);
            spark(canvas, -57, 32, 3);
            canvas.restore();
            super.onDraw(canvas);
        }

        private void spark(Canvas canvas, int x, int y, int size) {
            float cx = dp(x), cy = dp(y), r = dp(size);
            canvas.drawOval(cx - r, cy - r * .2f, cx + r, cy + r * .2f, paint);
            canvas.drawOval(cx - r * .2f, cy - r, cx + r * .2f, cy + r, paint);
        }
    }
}
