package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.utils.lotus.plugins.LotusPluginIconManager;
import org.telegram.utils.lotus.plugins.LotusPluginModels;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginMeta;

import java.util.Objects;

/**
 * Sleek rounded-card plugin cell matching LotusGram's modern Plugins UI:
 * - 48dp rounded-square icon supporting custom bitmaps, Telegram sticker packs (`pack/idx`), emoji, or vectors
 * - Bold plugin title + compact rounded version pill (`v1.4.2`)
 * - 2-line description + optional error/status subtitle
 * - Inline pill LotusSwitchView + vertical `⋮` overflow menu button (for installed plugins) OR action pill (for catalog)
 */
public class LotusPluginCell extends FrameLayout implements Theme.Colorable {

    public static final class Data {
        @NonNull public final PluginMeta meta;
        public final boolean showSwitch;
        public final boolean checked;
        public final boolean loaded;
        public final boolean crashPaused;
        @Nullable public final String footerText;
        @Nullable public final String actionPillText;
        public final int actionPillColor;
        @Nullable public final Utilities.Callback<Boolean> onToggle;
        @Nullable public final Utilities.Callback<View> onMoreClick;
        public final long iconGeneration;

        public Data(
                @NonNull PluginMeta meta,
                boolean showSwitch,
                boolean checked,
                boolean loaded,
                boolean crashPaused,
                @Nullable String footerText,
                @Nullable String actionPillText,
                int actionPillColor,
                @Nullable Utilities.Callback<Boolean> onToggle
        ) {
            this(meta, showSwitch, checked, loaded, crashPaused, footerText, actionPillText, actionPillColor, onToggle, null);
        }

        public Data(
                @NonNull PluginMeta meta,
                boolean showSwitch,
                boolean checked,
                boolean loaded,
                boolean crashPaused,
                @Nullable String footerText,
                @Nullable String actionPillText,
                int actionPillColor,
                @Nullable Utilities.Callback<Boolean> onToggle,
                @Nullable Utilities.Callback<View> onMoreClick
        ) {
            this.meta = meta;
            this.showSwitch = showSwitch;
            this.checked = checked;
            this.loaded = loaded;
            this.crashPaused = crashPaused;
            this.footerText = footerText;
            this.actionPillText = actionPillText;
            this.actionPillColor = actionPillColor;
            this.onToggle = onToggle;
            this.onMoreClick = onMoreClick;
            this.iconGeneration = LotusPluginIconManager.getInstance().getGeneration();
        }
    }

    private final Theme.ResourcesProvider resourcesProvider;
    private final FrameLayout cardContainer;
    private final FrameLayout iconBox;
    private final BackupImageView stickerIconView;
    private final ImageView bitmapIconView;
    private final ImageView vectorIconView;
    private final TextView emojiIconView;
    private final LinearLayout textColumn;
    private final TextView titleView;
    private final TextView versionPillView;
    private final TextView descView;
    private final TextView footerView;
    private final LinearLayout rightControls;
    private final LotusSettingsUI.LotusSwitchView switchView;
    private final ImageView moreButtonView;
    private final TextView actionPillView;

    private Data boundData;

    public LotusPluginCell(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setPadding(dp(14), dp(5), dp(14), dp(5));

        cardContainer = new FrameLayout(context);
        cardContainer.setPadding(dp(14), dp(13), dp(10), dp(13));
        addView(cardContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // 48dp rounded-square icon box
        iconBox = new FrameLayout(context);
        iconBox.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(13));
            }
        });
        iconBox.setClipToOutline(true);

        stickerIconView = new BackupImageView(context);
        stickerIconView.setAspectFit(true);
        stickerIconView.setVisibility(GONE);
        iconBox.addView(stickerIconView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        bitmapIconView = new ImageView(context);
        bitmapIconView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bitmapIconView.setVisibility(GONE);
        iconBox.addView(bitmapIconView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        vectorIconView = new ImageView(context);
        vectorIconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iconBox.addView(vectorIconView, LayoutHelper.createFrame(24, 24, Gravity.CENTER));

        emojiIconView = new TextView(context);
        emojiIconView.setGravity(Gravity.CENTER);
        emojiIconView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
        emojiIconView.setIncludeFontPadding(false);
        emojiIconView.setVisibility(GONE);
        iconBox.addView(emojiIconView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));

        cardContainer.addView(iconBox, LayoutHelper.createFrame(48, 48, Gravity.LEFT | Gravity.CENTER_VERTICAL));

        // Right controls: switch + overflow menu OR catalog pill
        rightControls = new LinearLayout(context);
        rightControls.setOrientation(LinearLayout.HORIZONTAL);
        rightControls.setGravity(Gravity.CENTER_VERTICAL);

        switchView = new LotusSettingsUI.LotusSwitchView(context);
        switchView.setClickable(true);
        switchView.setOnClickListener(v -> {
            if (boundData != null && boundData.onToggle != null) {
                boolean next = !switchView.isChecked();
                switchView.setChecked(next, true);
                boundData.onToggle.run(next);
            }
        });
        rightControls.addView(switchView, LayoutHelper.createLinear(48, 28, Gravity.CENTER_VERTICAL));

        moreButtonView = new ImageView(context);
        moreButtonView.setImageResource(R.drawable.ic_ab_other);
        moreButtonView.setScaleType(ImageView.ScaleType.CENTER);
        moreButtonView.setPadding(dp(4), dp(6), dp(2), dp(6));
        moreButtonView.setOnClickListener(v -> {
            if (boundData != null && boundData.onMoreClick != null) {
                boundData.onMoreClick.run(v);
            }
        });
        rightControls.addView(moreButtonView, LayoutHelper.createLinear(30, 36, Gravity.CENTER_VERTICAL, 4, 0, 0, 0));

        cardContainer.addView(rightControls, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.RIGHT | Gravity.CENTER_VERTICAL));

        actionPillView = new TextView(context);
        actionPillView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        actionPillView.setTypeface(AndroidUtilities.bold());
        actionPillView.setPadding(dp(12), dp(6), dp(12), dp(6));
        actionPillView.setGravity(Gravity.CENTER);
        actionPillView.setVisibility(GONE);
        cardContainer.addView(actionPillView, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 4, 0));

        // Center text column
        textColumn = new LinearLayout(context);
        textColumn.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(titleView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        versionPillView = new TextView(context);
        versionPillView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f);
        versionPillView.setTypeface(AndroidUtilities.bold());
        versionPillView.setPadding(dp(7), dp(2), dp(7), dp(2));
        versionPillView.setSingleLine(true);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vLp.leftMargin = dp(8);
        titleRow.addView(versionPillView, vLp);

        textColumn.addView(titleRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        descView = new TextView(context);
        descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        descView.setMaxLines(2);
        descView.setEllipsize(TextUtils.TruncateAt.END);
        descView.setLineSpacing(dp(1.5f), 1f);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(3);
        textColumn.addView(descView, dLp);

        footerView = new TextView(context);
        footerView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        footerView.setSingleLine(true);
        footerView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(3);
        textColumn.addView(footerView, fLp);

        cardContainer.addView(textColumn, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.LEFT | Gravity.CENTER_VERTICAL,
                62, 0, 88, 0
        ));

        updateColors();
    }

    public void setData(@NonNull Data data, boolean divider) {
        boolean samePlugin = boundData != null && boundData.meta.id.equals(data.meta.id);
        this.boundData = data;

        PluginMeta meta = data.meta;
        int accent = LotusSettingsUI.resolveAccent(resourcesProvider);
        int pluginAccent = meta.accentColor != 0 ? meta.accentColor : accent;
        boolean dimIcon = data.showSwitch && !data.checked;
        int effectiveAccent = dimIcon ? ColorUtils.blendARGB(pluginAccent, 0xFF7B8494, 0.45f) : pluginAccent;

        boolean isDark = Theme.isCurrentThemeDark();

        // Icon rendering priority: Custom override / URL bitmap -> Telegram Sticker Pack -> Emoji -> Vector
        Bitmap bmp = LotusPluginIconManager.getInstance().getIconBitmap(meta.id, meta.icon);
        if (bmp != null && !bmp.isRecycled()) {
            bitmapIconView.setImageBitmap(bmp);
            bitmapIconView.setAlpha(dimIcon ? 0.55f : 1f);
            bitmapIconView.setVisibility(VISIBLE);
            stickerIconView.setVisibility(GONE);
            vectorIconView.setVisibility(GONE);
            emojiIconView.setVisibility(GONE);
            iconBox.setBackground(makeSquircleBg(effectiveAccent, isDark, false));
        } else if (LotusPluginIconManager.isStickerSpec(meta.icon)) {
            stickerIconView.setAlpha(dimIcon ? 0.55f : 1f);
            stickerIconView.setVisibility(VISIBLE);
            bitmapIconView.setVisibility(GONE);
            vectorIconView.setVisibility(GONE);
            emojiIconView.setVisibility(GONE);
            iconBox.setBackground(makeSquircleBg(effectiveAccent, isDark, false));
            LotusPluginIconManager.getInstance().bindStickerIcon(stickerIconView, meta.icon, 56, null);
        } else if (LotusPluginIconManager.isEmojiSpec(meta.icon)) {
            emojiIconView.setText(meta.icon.trim());
            emojiIconView.setAlpha(dimIcon ? 0.55f : 1f);
            emojiIconView.setVisibility(VISIBLE);
            stickerIconView.setVisibility(GONE);
            bitmapIconView.setVisibility(GONE);
            vectorIconView.setVisibility(GONE);
            iconBox.setBackground(makeSquircleBg(effectiveAccent, isDark, true));
        } else {
            vectorIconView.setImageResource(LotusPluginModels.resolveIconRes(meta.icon));
            vectorIconView.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            vectorIconView.setAlpha(dimIcon ? 0.65f : 1f);
            vectorIconView.setVisibility(VISIBLE);
            stickerIconView.setVisibility(GONE);
            bitmapIconView.setVisibility(GONE);
            emojiIconView.setVisibility(GONE);
            iconBox.setBackground(makeSquircleBg(effectiveAccent, isDark, true));
        }

        // Title + version pill
        titleView.setText(meta.name);
        String ver = !TextUtils.isEmpty(meta.version)
                ? (meta.version.startsWith("v") ? meta.version : ("v" + meta.version))
                : "v1.0";
        versionPillView.setText(ver);

        // Description
        if (!TextUtils.isEmpty(meta.description)) {
            descView.setText(meta.description);
            descView.setVisibility(VISIBLE);
        } else {
            descView.setVisibility(GONE);
        }

        // Footer (shown for errors / Crash-Guard or catalog author metadata)
        if (!TextUtils.isEmpty(data.footerText)) {
            footerView.setText(data.footerText);
            footerView.setVisibility(VISIBLE);
        } else {
            footerView.setVisibility(GONE);
        }

        // Right controls
        FrameLayout.LayoutParams colLp = (FrameLayout.LayoutParams) textColumn.getLayoutParams();
        if (data.showSwitch) {
            rightControls.setVisibility(VISIBLE);
            actionPillView.setVisibility(GONE);
            moreButtonView.setVisibility(data.onMoreClick != null ? VISIBLE : GONE);
            int offBase = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);
            switchView.setAccentColor(accent, offBase);
            switchView.setChecked(data.checked, samePlugin);
            colLp.rightMargin = data.onMoreClick != null ? dp(88) : dp(60);
        } else {
            rightControls.setVisibility(GONE);
            actionPillView.setVisibility(VISIBLE);
            actionPillView.setText(data.actionPillText != null ? data.actionPillText : "");
            int pillColor = data.actionPillColor != 0 ? data.actionPillColor : accent;
            actionPillView.setTextColor(pillColor);
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(dp(14));
            pillBg.setColor(ColorUtils.setAlphaComponent(pillColor, isDark ? 48 : 28));
            actionPillView.setBackground(pillBg);
            colLp.rightMargin = dp(104);
        }

        updateColors();
        invalidate();
    }

    public boolean isTouchOnControls(float x) {
        if (rightControls.getVisibility() != VISIBLE) {
            return false;
        }
        float controlsLeft = cardContainer.getLeft() + rightControls.getLeft() - dp(10);
        return x >= controlsLeft;
    }

    private static GradientDrawable makeSquircleBg(int accent, boolean isDark, boolean gradientStyle) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(13));
        if (gradientStyle) {
            int start = ColorUtils.blendARGB(accent, Color.WHITE, isDark ? 0.10f : 0.14f);
            int end = ColorUtils.blendARGB(accent, Color.BLACK, isDark ? 0.24f : 0.14f);
            d.setOrientation(GradientDrawable.Orientation.TL_BR);
            d.setColors(new int[]{
                    ColorUtils.setAlphaComponent(start, isDark ? 200 : 228),
                    ColorUtils.setAlphaComponent(end, isDark ? 185 : 215)
            });
        } else {
            d.setColor(ColorUtils.setAlphaComponent(accent, isDark ? 42 : 24));
        }
        return d;
    }

    @Override
    public void updateColors() {
        boolean isDark = Theme.isCurrentThemeDark();
        int cardBg = Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider);
        int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider);
        int strokeColor = ColorUtils.setAlphaComponent(textColor, isDark ? 22 : 16);
        GradientDrawable cardDrawable = new GradientDrawable();
        cardDrawable.setCornerRadius(dp(18));
        cardDrawable.setColor(cardBg);
        cardDrawable.setStroke(dp(1), strokeColor);
        cardContainer.setBackground(cardDrawable);

        titleView.setTextColor(textColor);
        titleView.setTypeface(AndroidUtilities.bold());

        int verBgColor = ColorUtils.setAlphaComponent(textColor, isDark ? 24 : 16);
        GradientDrawable verBg = new GradientDrawable();
        verBg.setCornerRadius(dp(8));
        verBg.setColor(verBgColor);
        versionPillView.setBackground(verBg);
        versionPillView.setTextColor(grayColor);

        descView.setTextColor(grayColor);
        moreButtonView.setColorFilter(new PorterDuffColorFilter(
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider), PorterDuff.Mode.SRC_IN));

        if (boundData != null && boundData.crashPaused) {
            footerView.setTextColor(0xFFEF4444);
        } else if (boundData != null && boundData.showSwitch && boundData.checked && boundData.loaded) {
            footerView.setTextColor(0xFF10B981);
        } else {
            footerView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider));
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY), heightMeasureSpec);
    }

    public static class Factory extends UItem.UItemFactory<LotusPluginCell> {
        static {
            setup(new Factory());
        }

        @Override
        public LotusPluginCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            LotusPluginCell cell = new LotusPluginCell(context, resourcesProvider);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return cell;
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            if (item.object instanceof Data) {
                ((LotusPluginCell) view).setData((Data) item.object, divider);
            }
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            if (!(a.object instanceof Data) || !(b.object instanceof Data)) return false;
            return Objects.equals(((Data) a.object).meta.id, ((Data) b.object).meta.id);
        }

        @Override
        public boolean contentsEquals(UItem a, UItem b) {
            if (!(a.object instanceof Data) || !(b.object instanceof Data)) return false;
            Data da = (Data) a.object;
            Data db = (Data) b.object;
            return da.checked == db.checked
                    && da.loaded == db.loaded
                    && da.crashPaused == db.crashPaused
                    && da.showSwitch == db.showSwitch
                    && da.iconGeneration == db.iconGeneration
                    && Objects.equals(da.meta.version, db.meta.version)
                    && Objects.equals(da.meta.icon, db.meta.icon)
                    && Objects.equals(da.footerText, db.footerText)
                    && Objects.equals(da.actionPillText, db.actionPillText);
        }

        public static UItem of(int id, @NonNull Data data) {
            UItem item = UItem.ofFactory(Factory.class);
            item.id = id;
            item.object = data;
            item.transparent = true;
            return item;
        }
    }
}
