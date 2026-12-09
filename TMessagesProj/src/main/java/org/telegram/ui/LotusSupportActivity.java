package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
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
 * Theme-adaptive Support / Donate screen for LotusGram with sleek virtual bank card
 * and 1-tap clipboard copy for payment requisites.
 */
public class LotusSupportActivity extends UniversalFragment {

    private static final String CARD_NUMBER_RAW = "";
    private static final String CARD_NUMBER_FORMATTED = "";

    private static final int ID_HERO_CARD = 1;
    private static final int ID_COPY_CARD_ROW = 2;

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
        items.add(UItem.asShadow(getString(R.string.LotusSupportFooter)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_COPY_CARD_ROW) {
            copyCardNumber();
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
            addView(bankCardView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 188, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 16));

            titleView = new TextView(context);
            titleView.setText(getString(R.string.LotusSupportTitle));
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setGravity(Gravity.CENTER);
            addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 6));

            subtitleView = new TextView(context);
            subtitleView.setText(getString(R.string.LotusSupportSubtitle));
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
            subtitleView.setGravity(Gravity.CENTER);
            subtitleView.setLineSpacing(dp(2), 1f);
            addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 12, 0, 12, 16));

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
            addView(copyButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 6));

            updateColors();
        }

        @Override
        public void updateColors() {
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            subtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
            copyButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(16), accent, ColorUtils.blendARGB(accent, Color.BLACK, 0.16f)));
            bankCardView.updateColors();
        }
    }

    private static final class VirtualBankCardView extends FrameLayout implements Theme.Colorable {
        private final Theme.ResourcesProvider resourcesProvider;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
            setPadding(dp(22), dp(20), dp(22), dp(20));
            setOnClickListener(v -> {
                if (onTap != null) onTap.run();
            });

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1));
            borderPaint.setColor(0x36FFFFFF);

            // Top row: Brand + MIR badge
            LinearLayout topRow = new LinearLayout(context);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView brandTv = new TextView(context);
            brandTv.setText(getString(R.string.LotusBrandName));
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
            badgeBg.setColor(0x2AFFFFFF);
            systemBadge.setBackground(badgeBg);
            topRow.addView(systemBadge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            addView(topRow, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

            // Middle: Card number in monospace bold
            TextView numberTv = new TextView(context);
            numberTv.setText(CARD_NUMBER_FORMATTED);
            numberTv.setTextColor(Color.WHITE);
            numberTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18.5f);
            numberTv.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            numberTv.setLetterSpacing(0.05f);
            numberTv.setSingleLine(true);
            addView(numberTv, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL, 0, 24, 0, 0));

            // Bottom row: subtitle + copy icon
            LinearLayout bottomRow = new LinearLayout(context);
            bottomRow.setOrientation(LinearLayout.HORIZONTAL);
            bottomRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView labelTv = new TextView(context);
            labelTv.setText(getString(R.string.LotusSupportCardTitle));
            labelTv.setTextColor(0xCCFFFFFF);
            labelTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            bottomRow.addView(labelTv, new LinearLayout.LayoutParams(0, LayoutHelper.WRAP_CONTENT, 1f));

            ImageView copyIv = new ImageView(context);
            copyIv.setImageResource(R.drawable.msg_copy);
            copyIv.setColorFilter(new PorterDuffColorFilter(0xE6FFFFFF, PorterDuff.Mode.SRC_IN));
            bottomRow.addView(copyIv, LayoutHelper.createLinear(18, 18));

            addView(bottomRow, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));

            updateColors();
        }

        @Override
        public void updateColors() {
            int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
            accentStart = ColorUtils.blendARGB(accent, 0xFF0E1626, 0.25f);
            accentEnd = ColorUtils.blendARGB(accent, 0xFF1D2940, 0.58f);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            cardRect.set(0, 0, w, h);
            float rad = dp(22);
            bgPaint.setShader(new LinearGradient(0, 0, w, h, accentStart, accentEnd, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(cardRect, rad, rad, bgPaint);

            // Soft decorative ambient circles clipped inside card
            canvas.save();
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(cardRect, rad, rad, android.graphics.Path.Direction.CW);
            canvas.clipPath(clip);
            glowPaint.setColor(0x22FFFFFF);
            canvas.drawCircle(w * 0.88f, h * 0.14f, dp(74), glowPaint);
            glowPaint.setColor(0x14FFFFFF);
            canvas.drawCircle(w * 0.14f, h * 0.92f, dp(64), glowPaint);
            canvas.restore();

            // Subtle EMV chip emblem
            chipPaint.setColor(0x45FFFFFF);
            chipRect.set(dp(22), dp(58), dp(58), dp(84));
            canvas.drawRoundRect(chipRect, dp(6), dp(6), chipPaint);

            canvas.drawRoundRect(cardRect, rad, rad, borderPaint);
            super.onDraw(canvas);
        }
    }
}
