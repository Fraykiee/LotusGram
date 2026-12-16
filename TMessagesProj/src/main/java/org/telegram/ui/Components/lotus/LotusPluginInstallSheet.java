package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CheckBox2;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.utils.lotus.LotusTranslatorController;
import org.telegram.utils.lotus.plugins.LotusPluginEngine;
import org.telegram.utils.lotus.plugins.LotusPluginIconManager;
import org.telegram.utils.lotus.plugins.LotusPluginModels;
import org.telegram.utils.lotus.plugins.LotusPluginModels.LogEntry;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PermissionInfo;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginMeta;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginRecord;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * exteraGram-inspired LotusGram BottomSheets for:
 * 1) Rich `.plugin` / `.py` / `.lplugin` installation with Telegram sticker-pack icons,
 *    quick Translate & View Source buttons, collapsible warnings/permissions card with chips,
 *    full-width Install pill button & "Enable after installation" toggle.
 * 2) Built-in Code Editor with instant hot-reload.
 * 3) Live per-plugin Console & latency profiler viewer.
 */
public final class LotusPluginInstallSheet {

    private LotusPluginInstallSheet() {
    }

    private static void installReviewed(BaseFragment fragment, String source, boolean enable,
                                        Runnable cancel, LotusPluginEngine.InstallCallback callback) {
        LotusPluginEngine engine = LotusPluginEngine.getInstance();
        if (LotusPluginEngine.detectLanguage(source, null) != LotusPluginModels.PluginLanguage.PYTHON) {
            engine.installAsync(source, enable, callback);
            return;
        }
        if (fragment.getParentActivity() == null) {
            cancel.run();
            return;
        }
        org.telegram.ui.ActionBar.AlertDialog.Builder choice = new org.telegram.ui.ActionBar.AlertDialog.Builder(
                fragment.getParentActivity(), fragment.getResourceProvider());
        choice.setTitle("Python 3.11 · Chaquopy");
        choice.setMessage(getString(R.string.LotusPythonTrust));
        choice.setPositiveButton(getString(R.string.LotusPythonTrusted), (dialog, which) ->
                engine.installAsync(source, enable, true, callback));
        choice.setNeutralButton(getString(R.string.LotusPythonLimited), (dialog, which) ->
                engine.installAsync(source, enable, callback));
        choice.setNegativeButton(getString(R.string.Cancel), (dialog, which) -> cancel.run());
        org.telegram.ui.ActionBar.AlertDialog prompt = choice.create();
        prompt.setOnCancelListener(dialog -> cancel.run());
        prompt.show();
    }

    public static void showFromFile(@Nullable BaseFragment fragment, @Nullable File file) {
        showFromFile(fragment, file, null);
    }

    public static void showFromFile(@Nullable BaseFragment fragment, @Nullable File file, @Nullable String displayFileName) {
        if (fragment == null || fragment.getParentActivity() == null || file == null || !file.isFile()) {
            return;
        }
        String src = LotusPluginEngine.readFileUtf8(file);
        if (TextUtils.isEmpty(src)) {
            BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.LotusPluginReadError)).show();
            return;
        }
        File hintFile = !TextUtils.isEmpty(displayFileName) ? new File(displayFileName) : file;
        showFromSource(fragment, src, hintFile, null);
    }

    public static void showFromSource(
            @Nullable BaseFragment fragment,
            @Nullable String source,
            @Nullable File sourceFile,
            @Nullable Runnable onInstalled
    ) {
        if (fragment == null || fragment.getParentActivity() == null || TextUtils.isEmpty(source)) {
            return;
        }
        Context ctx = fragment.getParentActivity();
        Theme.ResourcesProvider rp = fragment.getResourceProvider();
        PluginMeta meta = LotusPluginEngine.parseMetadata(source, sourceFile);
        try {
            LotusPluginEngine.validateSource(source, meta);
        } catch (IllegalArgumentException invalid) {
            android.widget.Toast.makeText(ctx, invalid.getMessage(), android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        LotusPluginEngine engine = LotusPluginEngine.getInstance();
        PluginRecord existing = engine.getPlugin(meta.id);
        boolean isUpdate = existing != null;

        int sheetBg = Theme.getColor(Theme.key_dialogBackground, rp);
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, rp);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, rp);
        boolean isDark = ColorUtils.calculateLuminance(sheetBg) < 0.45;
        int accent = LotusSettingsUI.resolveAccent(rp);
        int cardBg = ColorUtils.blendARGB(sheetBg, accent, isDark ? .14f : .08f);

        BottomSheet.Builder builder = new BottomSheet.Builder(ctx, false, rp);
        ScrollView outerScroll = new ScrollView(ctx);
        outerScroll.setFillViewport(true);
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{ColorUtils.blendARGB(sheetBg, accent, isDark ? .23f : .13f), sheetBg, sheetBg});
        surface.setCornerRadii(new float[]{dp(32), dp(32), dp(32), dp(32), 0, 0, 0, 0});
        outerScroll.setBackground(surface);
        outerScroll.setVerticalScrollBarEnabled(false);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(12), dp(20), dp(22));
        outerScroll.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        View handle = new View(ctx);
        handle.setBackground(Theme.createRoundRectDrawable(dp(2), ColorUtils.setAlphaComponent(textPrimary, 72)));
        root.addView(handle, LayoutHelper.createLinear(36, 4, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 8));

        // Source and translation remain accessible without opening a submenu.
        FrameLayout topBar = new FrameLayout(ctx);
        LinearLayout quickPill = new LinearLayout(ctx);
        quickPill.setOrientation(LinearLayout.HORIZONTAL);
        quickPill.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable quickPillBg = new GradientDrawable();
        quickPillBg.setCornerRadius(dp(20));
        quickPillBg.setColor(cardBg);
        quickPill.setBackground(quickPillBg);
        quickPill.setPadding(dp(4), dp(4), dp(4), dp(4));

        ImageView translateBtn = new ImageView(ctx);
        translateBtn.setImageResource(R.drawable.msg_translate);
        translateBtn.setScaleType(ImageView.ScaleType.CENTER);
        translateBtn.setColorFilter(new PorterDuffColorFilter(textPrimary, PorterDuff.Mode.SRC_IN));
        translateBtn.setBackground(Theme.createSelectorDrawable(ColorUtils.setAlphaComponent(textPrimary, 26), Theme.RIPPLE_MASK_CIRCLE_AUTO));
        translateBtn.setContentDescription(getString(R.string.TranslateMessage));
        quickPill.addView(translateBtn, LayoutHelper.createLinear(36, 36));

        ImageView sourceBtn = new ImageView(ctx);
        sourceBtn.setImageResource(R.drawable.msg_openin);
        sourceBtn.setScaleType(ImageView.ScaleType.CENTER);
        sourceBtn.setColorFilter(new PorterDuffColorFilter(textPrimary, PorterDuff.Mode.SRC_IN));
        sourceBtn.setBackground(Theme.createSelectorDrawable(ColorUtils.setAlphaComponent(textPrimary, 26), Theme.RIPPLE_MASK_CIRCLE_AUTO));
        sourceBtn.setContentDescription(getString(R.string.LotusPluginViewSource));
        quickPill.addView(sourceBtn, LayoutHelper.createLinear(36, 36, 2, 0, 0, 0));

        topBar.addView(quickPill, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.RIGHT | Gravity.TOP));

        ScaleStateListAnimator.apply(sourceBtn);
        ScaleStateListAnimator.apply(translateBtn);
        LotusFlowerView flower = new LotusFlowerView(ctx);
        flower.setTint(accent);
        topBar.addView(flower, LayoutHelper.createFrame(116, 116, Gravity.CENTER_HORIZONTAL | Gravity.TOP, 0, 8, 0, 0));
        FrameLayout iconWrapper = new FrameLayout(ctx);
        FrameLayout iconBox = new FrameLayout(ctx);
        iconBox.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(20));
            }
        });
        iconBox.setClipToOutline(true);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setCornerRadius(dp(20));
        int iconTint = meta.accentColor != 0 ? meta.accentColor : accent;
        iconBg.setColor(ColorUtils.blendARGB(sheetBg, iconTint, isDark ? .24f : .12f));
        iconBox.setBackground(iconBg);

        Bitmap previewBmp = LotusPluginIconManager.getInstance().getIconBitmap(meta.id, meta.icon);
        if (previewBmp != null && !previewBmp.isRecycled()) {
            ImageView img = new ImageView(ctx);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setImageBitmap(previewBmp);
            iconBox.addView(img, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        } else if (LotusPluginIconManager.isStickerSpec(meta.icon)) {
            BackupImageView stickerView = new BackupImageView(ctx);
            stickerView.setAspectFit(true);
            iconBox.addView(stickerView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

            ImageView fallbackPuzzle = new ImageView(ctx);
            fallbackPuzzle.setImageResource(R.drawable.ic_lotus_plugin_file);
            fallbackPuzzle.setColorFilter(new PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN));
            iconBox.addView(fallbackPuzzle, LayoutHelper.createFrame(34, 34, Gravity.CENTER));

            boolean immediatelyLoaded = LotusPluginIconManager.getInstance().bindStickerIcon(
                    stickerView, meta.icon, 96, () -> fallbackPuzzle.setVisibility(View.GONE));
            if (immediatelyLoaded) {
                fallbackPuzzle.setVisibility(View.GONE);
            }
        } else if (LotusPluginIconManager.isEmojiSpec(meta.icon)) {
            TextView emojiTv = new TextView(ctx);
            emojiTv.setText(meta.icon.trim());
            emojiTv.setGravity(Gravity.CENTER);
            emojiTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 36);
            iconBox.addView(emojiTv, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));
        } else {
            ImageView iconView = new ImageView(ctx);
            iconView.setImageResource(LotusPluginModels.resolveIconRes(meta.icon));
            iconView.setColorFilter(new PorterDuffColorFilter(iconTint, PorterDuff.Mode.SRC_IN));
            iconBox.addView(iconView, LayoutHelper.createFrame(36, 36, Gravity.CENTER));
        }
        iconWrapper.addView(iconBox, LayoutHelper.createFrame(78, 78, Gravity.CENTER));

        // Bottom-right circular puzzle badge (like exteraGram)
        FrameLayout badgeCircle = new FrameLayout(ctx);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.OVAL);
        badgeBg.setColor(accent);
        badgeBg.setStroke(dp(2.5f), sheetBg);
        badgeCircle.setBackground(badgeBg);
        ImageView badgeIcon = new ImageView(ctx);
        badgeIcon.setImageResource(R.drawable.ic_lotus_plugin_file);
        badgeIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        badgeCircle.addView(badgeIcon, LayoutHelper.createFrame(13, 13, Gravity.CENTER));
        iconWrapper.addView(badgeCircle, LayoutHelper.createFrame(26, 26, Gravity.RIGHT | Gravity.BOTTOM));

        topBar.addView(iconWrapper, LayoutHelper.createFrame(86, 86, Gravity.CENTER_HORIZONTAL | Gravity.TOP, 0, 23, 0, 0));
        root.addView(topBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Centered Title
        TextView nameTv = new TextView(ctx);
        nameTv.setText(meta.name);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
        nameTv.setLetterSpacing(-0.02f);
        nameTv.setTypeface(AndroidUtilities.bold());
        nameTv.setTextColor(textPrimary);
        nameTv.setGravity(Gravity.CENTER);
        root.addView(nameTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 4));

        // Centered Subtitle: "Версия 2.0 • @kvucoPlugins"
        String authorDisplay = !TextUtils.isEmpty(meta.author)
                ? meta.author
                : "Community";
        TextView metaTv = new TextView(ctx);
        metaTv.setText(getString(R.string.LotusPluginVersionPrefix) + " " + meta.version + "  •  " + authorDisplay);
        metaTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        metaTv.setTextColor(textSecondary);
        metaTv.setGravity(Gravity.CENTER);
        root.addView(metaTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        // Centered Trust / Engine badge pill
        boolean network = meta.hasPermission(LotusPluginModels.PERM_NETWORK);
        boolean managesMessages = meta.hasPermission(LotusPluginModels.PERM_MANAGE_MESSAGES);
        boolean hasHighRisk = network || managesMessages;
        int pillColor = hasHighRisk ? 0xFFF59E0B : accent;
        LinearLayout trustPill = new LinearLayout(ctx);
        trustPill.setOrientation(LinearLayout.HORIZONTAL);
        trustPill.setGravity(Gravity.CENTER_VERTICAL);
        trustPill.setPadding(dp(12), dp(5), dp(14), dp(5));
        GradientDrawable trustBg = new GradientDrawable();
        trustBg.setCornerRadius(dp(16));
        trustBg.setColor(ColorUtils.setAlphaComponent(pillColor, isDark ? 36 : 24));
        trustPill.setBackground(trustBg);

        ImageView trustIcon = new ImageView(ctx);
        trustIcon.setImageResource(hasHighRisk ? R.drawable.ic_lotus_safe_mode : R.drawable.ic_lotus_plugin_file);
        trustIcon.setColorFilter(new PorterDuffColorFilter(pillColor, PorterDuff.Mode.SRC_IN));
        trustPill.addView(trustIcon, LayoutHelper.createLinear(15, 15, 0, 0, 6, 0));

        TextView trustTv = new TextView(ctx);
        boolean python = meta.language == LotusPluginModels.PluginLanguage.PYTHON;
        String runtime = python ? "Python 3.11 / JS" :
                LotusPluginEngine.usesQuickJs(meta, source) ? "QuickJS-NG" : "Rhino";
        trustTv.setText(network
                ? getString(R.string.LotusPluginSourceNetworkBadge)
                : runtime + "  ·  " + meta.language.extension);
        trustTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        trustTv.setTypeface(AndroidUtilities.bold());
        trustTv.setTextColor(pillColor);
        trustPill.addView(trustTv);

        root.addView(trustPill, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 16));

        // Description Card (translatable via top-right button)
        final TextView descTv;
        if (!TextUtils.isEmpty(meta.description)) {
            FrameLayout descCard = new FrameLayout(ctx);
            descCard.setPadding(dp(16), dp(14), dp(16), dp(14));
            GradientDrawable descBg = new GradientDrawable();
            descBg.setCornerRadius(dp(16));
            descBg.setColor(cardBg);
            descCard.setBackground(descBg);

            descTv = new TextView(ctx);
            descTv.setText(meta.description);
            descTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            descTv.setTextColor(textPrimary);
            descTv.setLineSpacing(dp(2.5f), 1f);
            descCard.addView(descTv, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            root.addView(descCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        } else {
            descTv = null;
            translateBtn.setVisibility(View.GONE);
        }

        // Wire Translate button
        final boolean[] isTranslated = new boolean[]{false};
        final String[] cachedTranslation = new String[]{null};
        translateBtn.setOnClickListener(v -> {
            if (descTv == null || TextUtils.isEmpty(meta.description)) return;
            if (isTranslated[0]) {
                isTranslated[0] = false;
                descTv.setText(meta.description);
                translateBtn.setColorFilter(new PorterDuffColorFilter(textPrimary, PorterDuff.Mode.SRC_IN));
                return;
            }
            if (!TextUtils.isEmpty(cachedTranslation[0])) {
                isTranslated[0] = true;
                descTv.setText(cachedTranslation[0]);
                translateBtn.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
                return;
            }
            String toLang = LocaleController.getInstance().getCurrentLocaleInfo().pluralLangCode;
            if (TextUtils.isEmpty(toLang)) toLang = "ru";
            translateBtn.setAlpha(0.5f);
            LotusTranslatorController.getInstance().translateText(
                    UserConfig.selectedAccount,
                    meta.description,
                    LotusTranslatorController.LANG_AUTO,
                    toLang,
                    null,
                    0,
                    new LotusTranslatorController.TranslationCallback() {
                        @Override
                        public void onSuccess(LotusTranslatorController.TranslationResult result) {
                            translateBtn.setAlpha(1f);
                            if (result != null && !TextUtils.isEmpty(result.translatedText)) {
                                cachedTranslation[0] = result.translatedText;
                                isTranslated[0] = true;
                                descTv.setText(result.translatedText);
                                translateBtn.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
                            } else {
                                BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.TranslationFailedAlert1)).show();
                            }
                        }

                        @Override
                        public void onError(boolean rateLimit, String errorMessage) {
                            translateBtn.setAlpha(1f);
                            BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.TranslationFailedAlert1)).show();
                        }
                    }
            );
        });

        // Collapsible Warnings / Permissions Card with category chips (exteraGram-style)
        boolean usesHooks = source.contains("hook_all_methods") || source.contains("hook_method") || source.contains("find_class");
        boolean usesSettings = source.contains("create_settings") || source.contains("settings:");

        LinearLayout warnCard = new LinearLayout(ctx);
        warnCard.setOrientation(LinearLayout.VERTICAL);
        warnCard.setPadding(dp(14), dp(13), dp(14), dp(13));
        GradientDrawable warnCardBg = new GradientDrawable();
        warnCardBg.setCornerRadius(dp(24));
        warnCardBg.setColor(cardBg);
        warnCard.setBackground(warnCardBg);

        LinearLayout warnHeaderRow = new LinearLayout(ctx);
        warnHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        warnHeaderRow.setGravity(Gravity.CENTER_VERTICAL);

        int warnColor = hasHighRisk ? 0xFFEF4444 : (usesHooks || python ? 0xFFF59E0B : 0xFF10B981);
        FrameLayout warnIconBox = new FrameLayout(ctx);
        GradientDrawable warnIconBg = new GradientDrawable();
        warnIconBg.setCornerRadius(dp(10));
        warnIconBg.setColor(ColorUtils.setAlphaComponent(warnColor, isDark ? 42 : 28));
        warnIconBox.setBackground(warnIconBg);

        ImageView warnIcon = new ImageView(ctx);
        warnIcon.setImageResource(R.drawable.ic_lotus_safe_mode);
        warnIcon.setColorFilter(new PorterDuffColorFilter(warnColor, PorterDuff.Mode.SRC_IN));
        warnIconBox.addView(warnIcon, LayoutHelper.createFrame(18, 18, Gravity.CENTER));
        warnHeaderRow.addView(warnIconBox, LayoutHelper.createLinear(34, 34, 0, 0, 12, 0));

        LinearLayout warnTextCol = new LinearLayout(ctx);
        warnTextCol.setOrientation(LinearLayout.VERTICAL);

        TextView warnTitle = new TextView(ctx);
        warnTitle.setText(getString(R.string.LotusPluginPermissionsTitle) + " · " + meta.permissions.size());
        warnTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        warnTitle.setTypeface(AndroidUtilities.bold());
        warnTitle.setTextColor(textPrimary);
        warnTextCol.addView(warnTitle);

        TextView warnSub = new TextView(ctx);
        warnSub.setText(python ? getString(R.string.LotusPythonModeHint) : managesMessages ? getString(R.string.LotusPluginManageMessages) : network
                ? getString(R.string.LotusPluginNetworkWarning)
                : getString(R.string.LotusPluginNoCriticalIssues));
        warnSub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        warnSub.setTextColor(textSecondary);
        warnTextCol.addView(warnSub);

        warnHeaderRow.addView(warnTextCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ImageView chevron = new ImageView(ctx);
        chevron.setImageResource(R.drawable.msg_arrowright);
        chevron.setColorFilter(new PorterDuffColorFilter(textSecondary, PorterDuff.Mode.SRC_IN));
        warnHeaderRow.addView(chevron, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL));

        warnCard.addView(warnHeaderRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Category Chips row
        HorizontalScrollView chipsScroll = new HorizontalScrollView(ctx);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipsRow = new LinearLayout(ctx);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsScroll.addView(chipsRow);

        if (usesHooks) {
            chipsRow.addView(makeChip(ctx, getString(R.string.LotusPluginChipAppHooks), 0xFFF59E0B, isDark));
        }
        if (network) {
            chipsRow.addView(makeChip(ctx, getString(R.string.LotusPluginChipNetwork), 0xFFEF4444, isDark));
        }
        if (usesSettings) {
            chipsRow.addView(makeChip(ctx, getString(R.string.LotusPluginChipSettings), accent, isDark));
        }
        if (network) {
            chipsRow.addView(makeChip(ctx, runtime + " · " + meta.language.extension, meta.language.badgeColor, isDark));
        }
        chipsScroll.setVisibility(chipsRow.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        warnCard.addView(chipsScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 10, 0, 0));

        // Expandable detailed permissions list
        LinearLayout permsDetailBox = new LinearLayout(ctx);
        permsDetailBox.setOrientation(LinearLayout.VERTICAL);
        permsDetailBox.setVisibility(View.GONE);
        permsDetailBox.setPadding(0, dp(10), 0, 0);
        if (meta.permissions.isEmpty()) {
            TextView noneTv = new TextView(ctx);
            noneTv.setText("• " + getString(R.string.LotusPluginNoPermissions));
            noneTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            noneTv.setTextColor(0xFF10B981);
            permsDetailBox.addView(noneTv);
        } else {
            for (int i = 0; i < meta.permissions.size(); i++) {
                PermissionInfo pi = LotusPluginModels.describePermission(meta.permissions.get(i));
                TextView row = new TextView(ctx);
                row.setText((pi.risk == LotusPluginModels.RiskLevel.HIGH ? "⚠ " : "• ") + pi.title);
                row.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
                row.setTextColor(pi.risk == LotusPluginModels.RiskLevel.HIGH ? 0xFFEF4444 : textPrimary);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(3);
                permsDetailBox.addView(row, rLp);
            }
        }
        warnCard.addView(permsDetailBox);

        ScaleStateListAnimator.apply(warnCard, .02f, 1.4f);
        warnCard.setOnClickListener(v -> {
            animateExpansion(root);
            boolean expanded = permsDetailBox.getVisibility() == View.VISIBLE;
            permsDetailBox.setVisibility(expanded ? View.GONE : View.VISIBLE);
            chevron.animate().rotation(expanded ? 0f : 90f).setDuration(180).start();
        });
        root.addView(warnCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        // Collapsible source code preview (toggled via top-right source button)
        ScrollView codeScroll = new ScrollView(ctx);
        codeScroll.setVisibility(View.GONE);
        GradientDrawable codeBg = new GradientDrawable();
        codeBg.setCornerRadius(dp(14));
        codeBg.setColor(ColorUtils.setAlphaComponent(Color.BLACK, isDark ? 105 : 16));
        codeScroll.setBackground(codeBg);
        codeScroll.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView codeTv = new TextView(ctx);
        codeTv.setText(source);
        codeTv.setTypeface(Typeface.MONOSPACE);
        codeTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        codeTv.setTextColor(textPrimary);
        codeTv.setTextIsSelectable(true);
        codeScroll.addView(codeTv);
        root.addView(codeScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 190, 0, 0, 0, 14));

        sourceBtn.setOnClickListener(v -> {
            animateExpansion(root);
            boolean showing = codeScroll.getVisibility() == View.VISIBLE;
            codeScroll.setVisibility(showing ? View.GONE : View.VISIBLE);
            sourceBtn.setColorFilter(new PorterDuffColorFilter(showing ? textPrimary : accent, PorterDuff.Mode.SRC_IN));
        });

        builder.setApplyTopPadding(false);
        builder.setCustomView(outerScroll);
        BottomSheet sheet = builder.create();

        sheet.setBackgroundColor(Color.TRANSPARENT);
        final boolean[] enableAfterInstall = new boolean[]{existing == null || existing.enabled};

        // Full-width rounded pill Install / Update CTA button
        TextView installBtn = new TextView(ctx);
        installBtn.setText(isUpdate ? getString(R.string.LotusPluginUpdate) : getString(R.string.LotusPluginInstall));
        installBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        installBtn.setTypeface(AndroidUtilities.bold());
        installBtn.setGravity(Gravity.CENTER);
        installBtn.setTextColor(Color.WHITE);
        installBtn.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(25), accent, ColorUtils.blendARGB(accent, Color.BLACK, 0.14f)));
        ScaleStateListAnimator.apply(installBtn, 0.045f, 1.6f);


        // Centered "Включить после установки" row (exteraGram-style, crisp in all themes)
        LinearLayout enableRow = new LinearLayout(ctx);
        enableRow.setOrientation(LinearLayout.HORIZONTAL);
        enableRow.setGravity(Gravity.CENTER);
        enableRow.setPadding(dp(12), dp(6), dp(12), dp(6));

        InstallCheckCircleView checkBox = new InstallCheckCircleView(ctx, accent, textSecondary);
        checkBox.setChecked(enableAfterInstall[0], false);
        enableRow.addView(checkBox, LayoutHelper.createLinear(22, 22, 0, 0, 9, 0));

        TextView enableLabel = new TextView(ctx);
        enableLabel.setText(getString(R.string.LotusPluginEnableAfterInstall));
        enableLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        enableLabel.setTextColor(textPrimary);
        enableRow.addView(enableLabel);

        enableRow.setMinimumHeight(dp(48));
        enableRow.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(16), cardBg, ColorUtils.blendARGB(cardBg, accent, .18f)));
        ScaleStateListAnimator.apply(enableRow, .025f, 1.3f);
        enableRow.setSelected(enableAfterInstall[0]);
        enableRow.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            v.setSelected(!enableAfterInstall[0]);
            enableAfterInstall[0] = !enableAfterInstall[0];
            checkBox.setChecked(enableAfterInstall[0], true);
        });
        root.addView(enableRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));
        root.addView(installBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 54));
        final CharSequence buttonLabel = installBtn.getText();
        installBtn.setOnClickListener(v -> {
            if (!v.isEnabled()) return;
            v.setEnabled(false);
            enableRow.setEnabled(false);
            installBtn.setText(getString(R.string.LotusPluginInstalling));
            installBtn.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_lotus_plugin_file, 0, 0, 0);
            installBtn.setPadding(dp(20), 0, dp(20), 0);
            boolean enable = enableAfterInstall[0];
            String sourceToSave = source;
            if (meta.language == LotusPluginModels.PluginLanguage.PYTHON && !source.contains("__id__") && sourceFile != null) {
                sourceToSave = "__id__ = \"" + meta.id + "\"\n__name__ = \"" + meta.name + "\"\n" + source;
            }
            installReviewed(fragment, sourceToSave, enable, () -> {
                installBtn.setEnabled(true);
                enableRow.setEnabled(true);
                installBtn.setText(buttonLabel);
            }, (installed, error) -> {
                if (sheet.isShowing()) sheet.dismiss();
                if (fragment.getParentActivity() == null) return;
                if (installed != null && TextUtils.isEmpty(error)) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check,
                            getString(R.string.LotusPluginInstalledToast) + ": " + installed.meta.name).show();
                } else {
                    BulletinFactory.of(fragment).createErrorBulletin(TextUtils.isEmpty(error)
                            ? getString(R.string.LotusPluginLoadError) : error).show();
                }
                if (installed != null && onInstalled != null) onInstalled.run();
            });
        });

        iconWrapper.setScaleX(.65f);
        iconWrapper.setScaleY(.65f);
        iconWrapper.setRotation(-12f);
        iconWrapper.animate().rotation(0).scaleX(1).scaleY(1).setDuration(520)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.45f)).start();
        badgeCircle.setScaleX(0);
        badgeCircle.setScaleY(0);
        badgeCircle.animate().scaleX(1).scaleY(1).setStartDelay(160).setDuration(310)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
        for (int n = 2; n < root.getChildCount(); n++) {
            View row = root.getChildAt(n);
            if (row.getVisibility() != View.VISIBLE) continue;
            row.setAlpha(0f);
            row.setTranslationY(dp(14));
            row.animate().alpha(1).translationY(0).setStartDelay((n - 2) * 32L).setDuration(340)
                    .setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT).start();
        }
        fragment.showDialog(sheet);
    }

    private static void animateExpansion(LinearLayout root) {
        android.transition.TransitionSet change = new android.transition.TransitionSet();
        change.addTransition(new android.transition.ChangeBounds());
        change.addTransition(new android.transition.Fade());
        change.setDuration(240);
        change.setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT);
        android.transition.TransitionManager.beginDelayedTransition(root, change);
    }

    private static final class InstallCheckCircleView extends View {
        private final android.graphics.Paint fillPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint strokePaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint tickPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int accentColor;
        private float progress;
        private boolean checked;
        private android.animation.ValueAnimator animator;

        InstallCheckCircleView(Context context, int accentColor, int borderBase) {
            super(context);
            this.accentColor = accentColor;
            fillPaint.setColor(accentColor);
            strokePaint.setStyle(android.graphics.Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(1.8f));
            strokePaint.setColor(ColorUtils.setAlphaComponent(borderBase, 195));
            tickPaint.setStyle(android.graphics.Paint.Style.STROKE);
            tickPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            tickPaint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            tickPaint.setStrokeWidth(dp(2.1f));
            tickPaint.setColor(Color.WHITE);
        }

        void setChecked(boolean value, boolean animated) {
            checked = value;
            float target = value ? 1f : 0f;
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            if (animated && isAttachedToWindow()) {
                animator = android.animation.ValueAnimator.ofFloat(progress, target);
                animator.setDuration(180);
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
        protected void onDraw(android.graphics.Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = Math.min(cx, cy) - dp(1.5f);
            if (progress < 1f) {
                canvas.drawCircle(cx, cy, r, strokePaint);
            }
            if (progress > 0f) {
                fillPaint.setColor(accentColor);
                fillPaint.setAlpha((int) (255 * progress));
                canvas.drawCircle(cx, cy, r * (0.78f + 0.22f * progress), fillPaint);

                tickPaint.setAlpha((int) (255 * Math.min(1f, progress * 1.4f)));
                float x1 = cx - r * 0.42f;
                float y1 = cy + r * 0.02f;
                float x2 = cx - r * 0.10f;
                float y2 = cy + r * 0.34f;
                float x3 = cx + r * 0.46f;
                float y3 = cy - r * 0.30f;
                canvas.drawLine(x1, y1, x2, y2, tickPaint);
                canvas.drawLine(x2, y2, x3, y3, tickPaint);
            }
        }
    }

    private static TextView makeChip(Context ctx, String label, int color, boolean isDark) {
        TextView chip = new TextView(ctx);
        chip.setText(label);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        chip.setTypeface(AndroidUtilities.bold());
        chip.setTextColor(color);
        chip.setPadding(dp(10), dp(5), dp(10), dp(5));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(ColorUtils.setAlphaComponent(color, isDark ? 42 : 24));
        chip.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        return chip;
    }

    public static void showCodeEditorSheet(
            @Nullable BaseFragment fragment,
            @Nullable String existingPluginId,
            @NonNull String initialSource,
            @Nullable Runnable onSaved
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Context ctx = fragment.getParentActivity();
        Theme.ResourcesProvider rp = fragment.getResourceProvider();
        int sheetBg = Theme.getColor(Theme.key_dialogBackground, rp);
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, rp);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, rp);
        int accent = LotusSettingsUI.resolveAccent(rp);
        boolean isDark = ColorUtils.calculateLuminance(sheetBg) < 0.45;

        BottomSheet.Builder builder = new BottomSheet.Builder(ctx, true, rp);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(12), dp(16), dp(16));

        TextView titleTv = new TextView(ctx);
        titleTv.setText(existingPluginId == null
                ? getString(R.string.LotusPluginCreateNew)
                : getString(R.string.LotusPluginEditCode));
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        titleTv.setTypeface(AndroidUtilities.bold());
        titleTv.setTextColor(textPrimary);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(4);
        root.addView(titleTv, tLp);

        TextView hintTv = new TextView(ctx);
        hintTv.setText(getString(R.string.LotusPluginEditorHint));
        hintTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        hintTv.setTextColor(textSecondary);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.bottomMargin = dp(10);
        root.addView(hintTv, hLp);

        EditText editor = new EditText(ctx);
        editor.setText(initialSource);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        editor.setTextColor(textPrimary);
        editor.setHintTextColor(textSecondary);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        editor.setHorizontallyScrolling(false);
        editor.setMinLines(12);
        editor.setMaxLines(18);
        editor.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable edBg = new GradientDrawable();
        edBg.setCornerRadius(dp(12));
        edBg.setColor(ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 14 : 9));
        edBg.setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 90));
        editor.setBackground(edBg);

        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320));
        eLp.bottomMargin = dp(12);
        root.addView(editor, eLp);

        TextView errorTv = new TextView(ctx);
        errorTv.setVisibility(View.GONE);
        errorTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        errorTv.setTextColor(0xFFEF4444);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        errLp.bottomMargin = dp(10);
        root.addView(errorTv, errLp);

        builder.setCustomView(root);
        BottomSheet sheet = builder.create();
        sheet.setApplyBottomPadding(true);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView cancelBtn = makeButton(ctx, getString(R.string.Cancel),
                ColorUtils.setAlphaComponent(textSecondary, 34), textPrimary);
        cancelBtn.setOnClickListener(v -> sheet.dismiss());
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        cLp.rightMargin = dp(10);
        btnRow.addView(cancelBtn, cLp);

        TextView saveBtn = makeButton(ctx, getString(R.string.LotusPluginSaveReload), accent, Color.WHITE);
        saveBtn.setOnClickListener(v -> {
            String code = editor.getText() != null ? editor.getText().toString() : "";
            saveBtn.setEnabled(false);
            saveBtn.setText(getString(R.string.LotusPluginInstalling));
            installReviewed(fragment, code, true, () -> {
                saveBtn.setEnabled(true);
                saveBtn.setText(getString(R.string.LotusPluginSaveReload));
            }, (rec, error) -> {
                if (!sheet.isShowing()) return;
                saveBtn.setEnabled(true);
                saveBtn.setText(getString(R.string.LotusPluginSaveReload));
                if (rec == null || !TextUtils.isEmpty(error)) {
                    errorTv.setText(TextUtils.isEmpty(error) ? getString(R.string.LotusPluginLoadError) : error);
                    errorTv.setVisibility(View.VISIBLE);
                    return;
                }
                sheet.dismiss();
                if (fragment.getParentActivity() == null) return;
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check,
                        getString(R.string.LotusPluginSavedReloaded) + ": " + rec.meta.name).show();
                if (onSaved != null) onSaved.run();
            });
        });
        btnRow.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(46), 1.5f));
        root.addView(btnRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        fragment.showDialog(sheet);
    }

    public static void showConsoleSheet(@Nullable BaseFragment fragment, @Nullable PluginRecord record) {
        if (fragment == null || fragment.getParentActivity() == null || record == null) {
            return;
        }
        Context ctx = fragment.getParentActivity();
        Theme.ResourcesProvider rp = fragment.getResourceProvider();
        int sheetBg = Theme.getColor(Theme.key_dialogBackground, rp);
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, rp);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, rp);
        int accent = record.meta.accentColor != 0 ? record.meta.accentColor : LotusSettingsUI.resolveAccent(rp);
        boolean isDark = ColorUtils.calculateLuminance(sheetBg) < 0.45;

        BottomSheet.Builder builder = new BottomSheet.Builder(ctx, false, rp);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(12), dp(18), dp(16));

        TextView titleTv = new TextView(ctx);
        titleTv.setText(getString(R.string.LotusPluginConsole) + " · " + record.meta.name);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleTv.setTypeface(AndroidUtilities.bold());
        titleTv.setTextColor(textPrimary);
        root.addView(titleTv);

        String perf = record.getPerfSummary();
        TextView statsTv = new TextView(ctx);
        statsTv.setText(TextUtils.isEmpty(perf)
                ? getString(R.string.LotusPluginNoCallsYet)
                : getString(R.string.LotusPluginPerfPrefix) + " " + perf);
        statsTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        statsTv.setTextColor(accent);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(4);
        stLp.bottomMargin = dp(10);
        root.addView(statsTv, stLp);

        List<LogEntry> logs = record.getLogsSnapshot();
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss", Locale.US);
        StringBuilder sb = new StringBuilder();
        if (logs.isEmpty()) {
            sb.append(getString(R.string.LotusPluginConsoleEmpty));
        } else {
            for (int i = 0; i < logs.size(); i++) {
                LogEntry e = logs.get(i);
                sb.append('[').append(sdf.format(new Date(e.timestampMs))).append("] ")
                        .append(e.level).append(": ")
                        .append(e.message).append('\n');
            }
        }
        final String dump = sb.toString().trim();

        ScrollView vScroll = new ScrollView(ctx);
        HorizontalScrollView hScroll = new HorizontalScrollView(ctx);
        GradientDrawable logBg = new GradientDrawable();
        logBg.setCornerRadius(dp(12));
        logBg.setColor(ColorUtils.setAlphaComponent(Color.BLACK, isDark ? 105 : 18));
        vScroll.setBackground(logBg);
        vScroll.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView logTv = new TextView(ctx);
        logTv.setText(dump);
        logTv.setTypeface(Typeface.MONOSPACE);
        logTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
        logTv.setTextColor(textPrimary);
        logTv.setTextIsSelectable(true);
        hScroll.addView(logTv);
        vScroll.addView(hScroll);

        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(260));
        lLp.bottomMargin = dp(12);
        root.addView(vScroll, lLp);

        builder.setCustomView(root);
        BottomSheet sheet = builder.create();

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView clearBtn = makeButton(ctx, getString(R.string.Clear),
                ColorUtils.setAlphaComponent(textSecondary, 34), textPrimary);
        clearBtn.setOnClickListener(v -> {
            record.clearLogs();
            logTv.setText(getString(R.string.LotusPluginConsoleEmpty));
        });
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        clLp.rightMargin = dp(8);
        btnRow.addView(clearBtn, clLp);

        TextView copyBtn = makeButton(ctx, getString(R.string.Copy),
                ColorUtils.setAlphaComponent(accent, 34), accent);
        copyBtn.setOnClickListener(v -> {
            AndroidUtilities.addToClipboard(dump);
            sheet.dismiss();
            BulletinFactory.of(fragment).createCopyBulletin(getString(R.string.TextCopied)).show();
        });
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        cpLp.rightMargin = dp(8);
        btnRow.addView(copyBtn, cpLp);

        TextView okBtn = makeButton(ctx, getString(R.string.OK), accent, Color.WHITE);
        okBtn.setOnClickListener(v -> sheet.dismiss());
        btnRow.addView(okBtn, new LinearLayout.LayoutParams(0, dp(46), 1f));

        root.addView(btnRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        fragment.showDialog(sheet);
    }

    private static TextView makeButton(Context ctx, String text, int bgColor, int textColor) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setGravity(Gravity.CENTER);
        btn.setTextColor(textColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(bgColor);
        btn.setBackground(bg);
        btn.setClickable(true);
        return btn;
    }
}
