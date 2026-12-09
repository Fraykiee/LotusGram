package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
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

import java.util.ArrayList;

/**
 * Redesigned Support / Donate screen for LotusGram:
 * - Glassmorphic Lotus virtual card with subtle glow, metallic EMV chip, and 1-tap copy
 * - Feature support pills (Servers / Updates / Ad-free)
 * - Quick actions: Copy card, GitHub source, Share LotusGram
 */
public class LotusSupportActivity extends UniversalFragment {

    private static final String CARD_NUMBER_RAW = "";
    private static final String CARD_NUMBER_FORMATTED = "";
    private static final String GITHUB_URL = "https://github.com/Fraykiee/LotusGram";

    private static final int ID_HERO_CARD = 1;
    private static final int ID_COPY_CARD_ROW = 2;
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
        AndroidUtilities.addToClipboard(CARD_NUMBER_RAW);
        BulletinFactory.of(this).createCopyBulletin(getString(R.string.LotusSupportCardCopied)).show();
    }

    private void shareLotusGram() {
        if (getParentActivity() == null) return;
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("text/plain");
            intent.putExtra(Intent.EXTRA_TEXT, "LotusGram — быстрый и красивый форк Telegram: " + GITHUB_URL);
            getParentActivity().startActivity(Intent.createChooser(intent, getString(R.string.ShareFile)));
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
        items.add(UItem.asHeader(getString(R.string.LotusSupportRequisitesHeader)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_COPY_CARD_ROW,
                R.drawable.filled_card_color,
                0,
                getString(R.string.LotusSupportCardTitle),
                CARD_NUMBER_FORMATTED,
                getString(R.string.Copy)
        ));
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
                "Поделиться LotusGram",
                "Рассказать друзьям о форке",
                null
        ));
        items.add(UItem.asShadow(getString(R.string.LotusSupportFooter)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_COPY_CARD_ROW) {
            copyCardNumber();
        } else if (item.id == ID_GITHUB_ROW) {
            if (getParentActivity() != null) {
                Browser.openUrl(getParentActivity(), GITHUB_URL);
            }
        } else if (item.id == ID_SHARE_ROW) {
            shareLotusGram();
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_COPY_CARD_ROW) {
            copyCardNumber();
            return true;
        }
        return false;
    }

    private static final class SupportHeroCardView extends LinearLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final VirtualBankCardView bankCardView;
        private final TextView titleView;
        private final TextView subtitleView;
        private final TextView[] perkChips = new TextView[3];
        private final TextView copyButton;

        SupportHeroCardView(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onCopy) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setTag(RecyclerListView.TAG_NOT_SECTION);
            setPadding(dp(16), dp(14), dp(16), dp(8));

            bankCardView = new VirtualBankCardView(context, resourcesProvider, onCopy);
            ScaleStateListAnimator.apply(bankCardView, 0.015f, 1.2f);
            addView(bankCardView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 196, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 16));

            titleView = new TextView(context);
            titleView.setText(getString(R.string.LotusSupportTitle));
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setGravity(Gravity.CENTER);
            addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

            subtitleView = new TextView(context);
            subtitleView.setText(getString(R.string.LotusSupportSubtitle));
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            subtitleView.setGravity(Gravity.CENTER);
            subtitleView.setLineSpacing(dp(2), 1f);
            addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 10, 0, 10, 14));

            // 3 compact perk pills
            LinearLayout perksRow = new LinearLayout(context);
            perksRow.setOrientation(HORIZONTAL);
            perksRow.setGravity(Gravity.CENTER);
            String[] perkLabels = {"⚡ Серверы", "🌸 Апдейты", "💎 Без рекламы"};
            for (int i = 0; i < 3; i++) {
                TextView chip = new TextView(context);
                chip.setText(perkLabels[i]);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
                chip.setTypeface(AndroidUtilities.bold());
                chip.setPadding(dp(11), dp(6), dp(11), dp(6));
                chip.setGravity(Gravity.CENTER);
                perkChips[i] = chip;
                perksRow.addView(chip, LayoutHelper.createLinear(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                        i > 0 ? 8 : 0, 0, 0, 0));
            }
            addView(perksRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 16));

            copyButton = new TextView(context);
            copyButton.setText(getString(R.string.LotusSupportCardCopy));
            copyButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            copyButton.setTypeface(AndroidUtilities.bold());
            copyButton.setGravity(Gravity.CENTER);
            copyButton.setTextColor(Color.WHITE);
            Drawable copyIcon = ContextCompat.getDrawable(context, R.drawable.msg_copy);
            if (copyIcon != null) {
                copyIcon = copyIcon.mutate();
                copyIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
                copyIcon.setBounds(0, 0, dp(18), dp(18));
                copyButton.setCompoundDrawables(copyIcon, null, null, null);
                copyButton.setCompoundDrawablePadding(dp(8));
            }
            copyButton.setPadding(dp(22), 0, dp(22), 0);
            ScaleStateListAnimator.apply(copyButton, 0.015f, 1.2f);
            copyButton.setOnClickListener(v -> {
                if (onCopy != null) onCopy.run();
            });
            addView(copyButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 6));

            updateColors();
        }

        @Override
        public void updateColors() {
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
            boolean isDark = ColorUtils.calculateLuminance(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider)) < 0.45;
            titleView.setTextColor(textColor);
            subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            copyButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(16), accent, ColorUtils.blendARGB(accent, Color.BLACK, 0.16f)));
            for (TextView chip : perkChips) {
                if (chip == null) continue;
                chip.setTextColor(accent);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(12));
                bg.setColor(ColorUtils.setAlphaComponent(accent, isDark ? 36 : 22));
                bg.setStroke(dp(1), ColorUtils.setAlphaComponent(accent, isDark ? 72 : 48));
                chip.setBackground(bg);
            }
            bankCardView.updateColors();
        }
    }

    private static final class VirtualBankCardView extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint chipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cardRect = new RectF();
        private final RectF chipRect = new RectF();
        private int accentStart;
        private int accentEnd;

        VirtualBankCardView(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onTap) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setWillNotDraw(false);
            setPadding(dp(22), dp(20), dp(22), dp(18));
            setOnClickListener(v -> {
                if (onTap != null) onTap.run();
            });

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1.2f));
            borderPaint.setColor(0x44FFFFFF);

            // Top row: Lotus Brand + MIR badge
            LinearLayout topRow = new LinearLayout(context);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView brandTv = new TextView(context);
            brandTv.setText("🌸 " + getString(R.string.LotusBrandName));
            brandTv.setTextColor(Color.WHITE);
            brandTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
            brandTv.setTypeface(AndroidUtilities.bold());
            topRow.addView(brandTv, new LinearLayout.LayoutParams(0, LayoutHelper.WRAP_CONTENT, 1f));

            TextView systemBadge = new TextView(context);
            systemBadge.setText("МИР");
            systemBadge.setTextColor(Color.WHITE);
            systemBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            systemBadge.setTypeface(AndroidUtilities.bold());
            systemBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setCornerRadius(dp(10));
            badgeBg.setColor(0x32FFFFFF);
            systemBadge.setBackground(badgeBg);
            topRow.addView(systemBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            addView(topRow, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

            // Middle: Card number in monospace bold
            TextView numberTv = new TextView(context);
            numberTv.setText(CARD_NUMBER_FORMATTED);
            numberTv.setTextColor(Color.WHITE);
            numberTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18.5f);
            numberTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            numberTv.setLetterSpacing(0.05f);
            addView(numberTv, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL, 0, 22, 0, 0));

            // Bottom row: Lotus supporter label + tap hint
            LinearLayout bottomRow = new LinearLayout(context);
            bottomRow.setOrientation(LinearLayout.HORIZONTAL);
            bottomRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView holderTv = new TextView(context);
            holderTv.setText("LOTUSGRAM SUPPORTER");
            holderTv.setTextColor(0xCCFFFFFF);
            holderTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            holderTv.setTypeface(AndroidUtilities.bold());
            holderTv.setLetterSpacing(0.08f);
            bottomRow.addView(holderTv, new LinearLayout.LayoutParams(0, LayoutHelper.WRAP_CONTENT, 1f));

            TextView hintTv = new TextView(context);
            hintTv.setText("Нажмите, чтобы скопировать");
            hintTv.setTextColor(0xB8FFFFFF);
            hintTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            bottomRow.addView(hintTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            addView(bottomRow, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));

            updateColors();
        }

        @Override
        public void updateColors() {
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
            accentStart = ColorUtils.blendARGB(accent, 0xFF1A1025, 0.32f);
            accentEnd = ColorUtils.blendARGB(accent, 0xFF6D28D9, 0.45f);
            bgPaint.setShader(null);
            glowPaint.setShader(null);
            glowPaint2.setShader(null);
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            bgPaint.setShader(null);
            glowPaint.setShader(null);
            glowPaint2.setShader(null);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = dp(22);
            cardRect.set(dp(1), dp(1), w - dp(1), h - dp(1));

            if (bgPaint.getShader() == null) {
                bgPaint.setShader(new LinearGradient(0, 0, w, h, accentStart, accentEnd, Shader.TileMode.CLAMP));
                glowPaint.setShader(new RadialGradient(w * 0.85f, h * 0.18f, w * 0.65f, 0x48FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                glowPaint2.setShader(new RadialGradient(w * 0.15f, h * 0.92f, w * 0.5f, 0x30F472B6, 0x00F472B6, Shader.TileMode.CLAMP));
            }
            canvas.drawRoundRect(cardRect, r, r, bgPaint);
            canvas.drawRoundRect(cardRect, r, r, glowPaint);
            canvas.drawRoundRect(cardRect, r, r, glowPaint2);

            // Metallic EMV chip
            chipPaint.setColor(0x55FDE68A);
            chipRect.set(dp(22), dp(54), dp(58), dp(80));
            canvas.drawRoundRect(chipRect, dp(6), dp(6), chipPaint);

            canvas.drawRoundRect(cardRect, r, r, borderPaint);
        }
    }
}
