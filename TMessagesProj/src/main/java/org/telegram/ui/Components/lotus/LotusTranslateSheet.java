package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.RadioColorCell;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.utils.lotus.LotusTranslatorController;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Themed LotusGram translation BottomSheet with interactive source/target language chips,
 * swap button, selectable translated text, collapsible original preview, and searchable language picker.
 */
public class LotusTranslateSheet extends BottomSheet {

    private final int account;
    private final String originalText;
    private final TLRPC.InputPeer peer;
    private final int msgId;
    private final boolean noForwards;

    private String fromLang;
    private String toLang;
    private String detectedFromLang;
    private String lastTranslatedText;
    private int requestSeq = 0;

    private final TextView fromChipView;
    private final TextView toChipView;
    private final FrameLayout swapButton;
    private final LinearLayout loadingBox;
    private final LinearLayout errorBox;
    private final TextView errorTextView;
    private final TextView translatedTextView;
    private final TextView originalPreviewView;
    private final TextView copyButton;
    private boolean originalExpanded = false;

    public LotusTranslateSheet(
            Context context,
            int account,
            String originalText,
            String fromLang,
            String toLang,
            TLRPC.InputPeer peer,
            int msgId,
            boolean noForwards,
            Theme.ResourcesProvider resourcesProvider
    ) {
        super(context, false, resourcesProvider);
        this.account = account;
        this.originalText = originalText != null ? originalText : "";
        this.fromLang = LotusTranslatorController.normalizeCode(fromLang, true);
        this.toLang = LotusTranslatorController.normalizeCode(toLang, false);
        this.peer = peer;
        this.msgId = msgId;
        this.noForwards = noForwards;

        fixNavigationBar();

        int bgColor = getThemedColor(Theme.key_dialogBackground);
        int textColor = getThemedColor(Theme.key_dialogTextBlack);
        int grayColor = getThemedColor(Theme.key_dialogTextGray2);
        int dividerColor = getThemedColor(Theme.key_divider);
        int accent = SharedSettings.lotusAccentColor.get();
        if (accent == 0) {
            accent = getThemedColor(Theme.key_featuredStickers_addButton);
        }

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(10), dp(18), dp(16));

        // Handle pill
        View handle = new View(context);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setCornerRadius(dp(2));
        handleBg.setColor(ColorUtils.setAlphaComponent(grayColor, 90));
        handle.setBackground(handleBg);
        root.addView(handle, LayoutHelper.createLinear(36, 4, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

        // Title row
        LinearLayout titleRow = new LinearLayout(context);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView iconView = new ImageView(context);
        iconView.setImageResource(R.drawable.msg_translate);
        iconView.setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        titleRow.addView(iconView, LayoutHelper.createLinear(22, 22, 0, 0, 8, 0));

        TextView titleView = new TextView(context);
        titleView.setText(getString(R.string.LotusTranslatorTitle));
        titleView.setTextColor(textColor);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        titleView.setTypeface(AndroidUtilities.bold());
        titleRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        root.addView(titleRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Language pair selector row: [From v] [Swap] [To v]
        LinearLayout pairRow = new LinearLayout(context);
        pairRow.setOrientation(LinearLayout.HORIZONTAL);
        pairRow.setGravity(Gravity.CENTER_VERTICAL);

        fromChipView = createLangChip(context, accent, textColor);
        fromChipView.setOnClickListener(v -> showLanguagePickerDialog(
                context,
                resourcesProvider,
                getString(R.string.LotusTranslatorFromLang),
                true,
                this.fromLang,
                chosen -> {
                    if (!TextUtils.equals(this.fromLang, chosen)) {
                        this.fromLang = chosen;
                        this.detectedFromLang = null;
                        updatePairChips();
                        triggerTranslate();
                    }
                }
        ));
        pairRow.addView(fromChipView, LayoutHelper.createLinear(0, 38, 1f));

        swapButton = new FrameLayout(context);
        GradientDrawable swapBg = new GradientDrawable();
        swapBg.setShape(GradientDrawable.OVAL);
        swapBg.setColor(ColorUtils.setAlphaComponent(accent, 28));
        swapButton.setBackground(swapBg);

        TextView swapArrow = new TextView(context);
        swapArrow.setText("⇄");
        swapArrow.setTextColor(accent);
        swapArrow.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        swapArrow.setTypeface(AndroidUtilities.bold());
        swapArrow.setGravity(Gravity.CENTER);
        swapButton.addView(swapArrow, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        swapButton.setOnClickListener(v -> {
            String effectiveFrom = LotusTranslatorController.LANG_AUTO.equals(this.fromLang)
                    ? this.detectedFromLang
                    : this.fromLang;
            if (TextUtils.isEmpty(effectiveFrom) || TextUtils.equals(effectiveFrom, this.toLang)) {
                return;
            }
            String oldTo = this.toLang;
            this.fromLang = oldTo;
            this.toLang = effectiveFrom;
            this.detectedFromLang = null;
            updatePairChips();
            triggerTranslate();
        });
        pairRow.addView(swapButton, LayoutHelper.createLinear(36, 36, 8, 0, 8, 0));

        toChipView = createLangChip(context, accent, textColor);
        toChipView.setOnClickListener(v -> showLanguagePickerDialog(
                context,
                resourcesProvider,
                getString(R.string.LotusTranslatorToLang),
                false,
                this.toLang,
                chosen -> {
                    if (!TextUtils.equals(this.toLang, chosen)) {
                        this.toLang = chosen;
                        updatePairChips();
                        triggerTranslate();
                    }
                }
        ));
        pairRow.addView(toChipView, LayoutHelper.createLinear(0, 38, 1f));

        root.addView(pairRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        // Divider
        View div1 = new View(context);
        div1.setBackgroundColor(dividerColor);
        root.addView(div1, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1, 0, 0, 0, 10));

        // Scrollable content area
        ScrollView scrollView = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxH = Math.min(dp(340), AndroidUtilities.displaySize.y / 2);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        scrollView.setVerticalScrollBarEnabled(true);

        LinearLayout contentCol = new LinearLayout(context);
        contentCol.setOrientation(LinearLayout.VERTICAL);

        // Loading indicator
        loadingBox = new LinearLayout(context);
        loadingBox.setOrientation(LinearLayout.HORIZONTAL);
        loadingBox.setGravity(Gravity.CENTER);
        loadingBox.setPadding(0, dp(24), 0, dp(24));

        ProgressBar progressBar = new ProgressBar(context);
        progressBar.setIndeterminate(true);
        if (progressBar.getIndeterminateDrawable() != null) {
            progressBar.getIndeterminateDrawable().setColorFilter(new PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN));
        }
        loadingBox.addView(progressBar, LayoutHelper.createLinear(22, 22, 0, 0, 10, 0));

        TextView loadingLabel = new TextView(context);
        loadingLabel.setText(getString(R.string.LotusTranslateLoading));
        loadingLabel.setTextColor(grayColor);
        loadingLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        loadingBox.addView(loadingLabel, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        contentCol.addView(loadingBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Error container
        errorBox = new LinearLayout(context);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER_HORIZONTAL);
        errorBox.setPadding(0, dp(16), 0, dp(16));
        errorBox.setVisibility(View.GONE);

        errorTextView = new TextView(context);
        errorTextView.setTextColor(getThemedColor(Theme.key_text_RedRegular));
        errorTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        errorTextView.setGravity(Gravity.CENTER);
        errorBox.addView(errorTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));

        TextView retryBtn = new TextView(context);
        retryBtn.setText(getString(R.string.Retry));
        retryBtn.setTextColor(accent);
        retryBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        retryBtn.setTypeface(AndroidUtilities.bold());
        retryBtn.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable retryBg = new GradientDrawable();
        retryBg.setCornerRadius(dp(10));
        retryBg.setColor(ColorUtils.setAlphaComponent(accent, 26));
        retryBtn.setBackground(retryBg);
        retryBtn.setOnClickListener(v -> triggerTranslate());
        errorBox.addView(retryBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        contentCol.addView(errorBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Translated text
        translatedTextView = new TextView(context);
        translatedTextView.setTextColor(textColor);
        translatedTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, Math.max(15, SharedConfig.fontSize));
        translatedTextView.setLineSpacing(dp(3), 1f);
        translatedTextView.setTextIsSelectable(!noForwards);
        translatedTextView.setVisibility(View.GONE);
        contentCol.addView(translatedTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 12));

        // Collapsible original preview box
        LinearLayout origCard = new LinearLayout(context);
        origCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable origBg = new GradientDrawable();
        origBg.setCornerRadius(dp(10));
        origBg.setColor(ColorUtils.setAlphaComponent(grayColor, 20));
        origCard.setBackground(origBg);
        origCard.setPadding(dp(12), dp(9), dp(12), dp(9));

        TextView origHeader = new TextView(context);
        origHeader.setText(getString(R.string.LotusTranslateOriginalLabel));
        origHeader.setTextColor(grayColor);
        origHeader.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        origHeader.setTypeface(AndroidUtilities.bold());
        origCard.addView(origHeader, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 3));

        originalPreviewView = new TextView(context);
        originalPreviewView.setTextColor(grayColor);
        originalPreviewView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        originalPreviewView.setMaxLines(3);
        originalPreviewView.setEllipsize(TextUtils.TruncateAt.END);
        originalPreviewView.setText(Emoji.replaceEmoji(this.originalText, originalPreviewView.getPaint().getFontMetricsInt(), false));
        origCard.addView(originalPreviewView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        origCard.setOnClickListener(v -> {
            originalExpanded = !originalExpanded;
            originalPreviewView.setMaxLines(originalExpanded ? Integer.MAX_VALUE : 3);
            originalPreviewView.setEllipsize(originalExpanded ? null : TextUtils.TruncateAt.END);
        });
        contentCol.addView(origCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 4));

        scrollView.addView(contentCol, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        root.addView(scrollView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 14));

        // Footer buttons: [Copy] [Close]
        LinearLayout footerRow = new LinearLayout(context);
        footerRow.setOrientation(LinearLayout.HORIZONTAL);
        footerRow.setGravity(Gravity.CENTER_VERTICAL);

        copyButton = new TextView(context);
        copyButton.setText(getString(R.string.Copy));
        copyButton.setTextColor(accent);
        copyButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        copyButton.setTypeface(AndroidUtilities.bold());
        copyButton.setGravity(Gravity.CENTER);
        GradientDrawable copyBg = new GradientDrawable();
        copyBg.setCornerRadius(dp(12));
        copyBg.setColor(ColorUtils.setAlphaComponent(accent, 28));
        copyButton.setBackground(copyBg);
        copyButton.setEnabled(false);
        copyButton.setAlpha(0.45f);
        copyButton.setOnClickListener(v -> {
            if (!TextUtils.isEmpty(lastTranslatedText) && !noForwards) {
                AndroidUtilities.addToClipboard(lastTranslatedText);
                BulletinFactory.of(container, resourcesProvider).createCopyBulletin(getString(R.string.TextCopied)).show();
            }
        });
        if (!noForwards) {
            footerRow.addView(copyButton, LayoutHelper.createLinear(0, 44, 1f, 0, 0, 8, 0));
        }

        TextView closeButton = new TextView(context);
        closeButton.setText(getString(R.string.Close));
        closeButton.setTextColor(Color.WHITE);
        closeButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        closeButton.setTypeface(AndroidUtilities.bold());
        closeButton.setGravity(Gravity.CENTER);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setCornerRadius(dp(12));
        closeBg.setColor(accent);
        closeButton.setBackground(closeBg);
        closeButton.setOnClickListener(v -> dismiss());
        footerRow.addView(closeButton, LayoutHelper.createLinear(0, 44, 1f));

        root.addView(footerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        setBackgroundColor(bgColor);
        setCustomView(root);
        updatePairChips();
        triggerTranslate();
    }

    private TextView createLangChip(Context context, int accent, int textColor) {
        TextView tv = new TextView(context);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(dp(10), 0, dp(10), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(11));
        bg.setColor(ColorUtils.setAlphaComponent(accent, 22));
        tv.setBackground(bg);
        return tv;
    }

    private void updatePairChips() {
        String fromLabel;
        if (LotusTranslatorController.LANG_AUTO.equals(fromLang)) {
            if (!TextUtils.isEmpty(detectedFromLang)) {
                fromLabel = LotusTranslatorController.getLanguageDisplayName(detectedFromLang) + " (" + getString(R.string.LotusTranslateLangAutoShort) + ") ▾";
            } else {
                fromLabel = getString(R.string.LotusTranslateLangAutoShort) + " ▾";
            }
        } else {
            fromLabel = LotusTranslatorController.getLanguageDisplayName(fromLang) + " ▾";
        }
        fromChipView.setText(fromLabel);
        toChipView.setText(LotusTranslatorController.getLanguageDisplayName(toLang) + " ▾");

        String effectiveFrom = LotusTranslatorController.LANG_AUTO.equals(fromLang) ? detectedFromLang : fromLang;
        boolean canSwap = !TextUtils.isEmpty(effectiveFrom) && !TextUtils.equals(effectiveFrom, toLang);
        swapButton.setEnabled(canSwap);
        swapButton.setAlpha(canSwap ? 1f : 0.35f);
    }

    private void triggerTranslate() {
        final int seq = ++requestSeq;
        lastTranslatedText = null;
        copyButton.setEnabled(false);
        copyButton.setAlpha(0.45f);
        loadingBox.setVisibility(View.VISIBLE);
        errorBox.setVisibility(View.GONE);
        translatedTextView.setVisibility(View.GONE);

        LotusTranslatorController.getInstance().translateText(
                account,
                originalText,
                fromLang,
                toLang,
                peer,
                msgId,
                new LotusTranslatorController.TranslationCallback() {
                    @Override
                    public void onSuccess(LotusTranslatorController.TranslationResult result) {
                        if (seq != requestSeq || isDismissed()) {
                            return;
                        }
                        loadingBox.setVisibility(View.GONE);
                        errorBox.setVisibility(View.GONE);
                        lastTranslatedText = result.translatedText;
                        if (!TextUtils.isEmpty(result.detectedFromLang)) {
                            detectedFromLang = result.detectedFromLang;
                        }
                        updatePairChips();
                        CharSequence rendered = Emoji.replaceEmoji(
                                lastTranslatedText,
                                translatedTextView.getPaint().getFontMetricsInt(),
                                false
                        );
                        translatedTextView.setText(rendered);
                        translatedTextView.setVisibility(View.VISIBLE);
                        copyButton.setEnabled(!noForwards);
                        copyButton.setAlpha(noForwards ? 0.45f : 1f);
                    }

                    @Override
                    public void onError(boolean rateLimit, String errorMessage) {
                        if (seq != requestSeq || isDismissed()) {
                            return;
                        }
                        loadingBox.setVisibility(View.GONE);
                        translatedTextView.setVisibility(View.GONE);
                        errorTextView.setText(getString(rateLimit ? R.string.TranslationFailedAlert1 : R.string.TranslationFailedAlert2));
                        errorBox.setVisibility(View.VISIBLE);
                    }
                }
        );
    }

    /**
     * Reusable searchable language picker dialog used both in LotusTranslatorActivity and LotusTranslateSheet.
     */
    public static void showLanguagePickerDialog(
            Context context,
            Theme.ResourcesProvider resourcesProvider,
            CharSequence title,
            boolean includeAuto,
            String selectedCode,
            Utilities.Callback<String> onSelected
    ) {
        if (context == null) {
            return;
        }
        final String normalizedSelected = LotusTranslatorController.normalizeCode(selectedCode, includeAuto);
        final List<LotusTranslatorController.LanguageItem> sourceList = includeAuto
                ? LotusTranslatorController.getSourceLanguages()
                : LotusTranslatorController.getTargetLanguages();
        final ArrayList<LotusTranslatorController.LanguageItem> filtered = new ArrayList<>(sourceList);

        int textColor = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int hintColor = Theme.getColor(Theme.key_dialogTextGray2, resourcesProvider);
        int radioBg = Theme.getColor(Theme.key_radioBackground, resourcesProvider);
        int radioChecked = Theme.getColor(Theme.key_dialogRadioBackgroundChecked, resourcesProvider);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);

        EditText searchInput = new EditText(context);
        searchInput.setHint(getString(R.string.Search));
        searchInput.setTextColor(textColor);
        searchInput.setHintTextColor(hintColor);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        searchInput.setSingleLine(true);
        searchInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setCornerRadius(dp(10));
        searchBg.setColor(ColorUtils.setAlphaComponent(hintColor, 26));
        searchInput.setBackground(searchBg);
        container.addView(searchInput, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 16, 4, 16, 8));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(title);

        RecyclerListView rv = new RecyclerListView(context, resourcesProvider) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int maxH = Math.min(dp(380), (int) (AndroidUtilities.displaySize.y * 0.55f));
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        rv.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        RecyclerView.Adapter<RecyclerView.ViewHolder> adapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                RadioColorCell cell = new RadioColorCell(context, resourcesProvider);
                cell.setPadding(dp(6), 0, dp(6), 0);
                cell.setCheckColor(radioBg, radioChecked);
                cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return new RecyclerListView.Holder(cell);
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                RadioColorCell cell = (RadioColorCell) holder.itemView;
                LotusTranslatorController.LanguageItem item = filtered.get(position);
                String display = LotusTranslatorController.getLanguageDisplayName(item.code);
                String label;
                if (LotusTranslatorController.LANG_AUTO.equals(item.code)) {
                    label = display;
                } else if (!display.equalsIgnoreCase(item.nativeName)) {
                    label = display + " — " + item.nativeName;
                } else {
                    label = display;
                }
                cell.setTextAndValue(label, item.code.equalsIgnoreCase(normalizedSelected));
                cell.setOnClickListener(v -> {
                    AndroidUtilities.hideKeyboard(searchInput);
                    builder.getDismissRunnable().run();
                    if (onSelected != null) {
                        onSelected.run(item.code);
                    }
                });
            }

            @Override
            public int getItemCount() {
                return filtered.size();
            }
        };
        rv.setAdapter(adapter);
        container.addView(rv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                filtered.clear();
                for (int i = 0; i < sourceList.size(); i++) {
                    LotusTranslatorController.LanguageItem item = sourceList.get(i);
                    if (q.isEmpty()) {
                        filtered.add(item);
                        continue;
                    }
                    String display = LotusTranslatorController.getLanguageDisplayName(item.code).toLowerCase(Locale.ROOT);
                    String nativeName = item.nativeName.toLowerCase(Locale.ROOT);
                    String code = item.code.toLowerCase(Locale.ROOT);
                    if (display.contains(q) || nativeName.contains(q) || code.contains(q)) {
                        filtered.add(item);
                    }
                }
                adapter.notifyDataSetChanged();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        builder.setView(container);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.show();
    }
}
