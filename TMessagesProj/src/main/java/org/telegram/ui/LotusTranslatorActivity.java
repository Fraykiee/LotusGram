package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.ui.Components.lotus.LotusTranslateSheet;
import org.telegram.utils.lotus.LotusTranslatorController;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;

/**
 * LotusGram message translator settings screen: enable/disable, source -> target language pair,
 * quick language swap, inline vs bottom-sheet display mode, translation provider, and Quick Menu option.
 */
public class LotusTranslatorActivity extends UniversalFragment {

    private static final int ID_ENABLE = 1;
    private static final int ID_FROM_LANG = 2;
    private static final int ID_TO_LANG = 3;
    private static final int ID_SWAP_LANGS = 4;
    private static final int ID_DISPLAY_MODE = 5;
    private static final int ID_PROVIDER = 6;
    private static final int ID_QUICK_MENU = 7;
    private static final int ID_AUTO_INCOMING = 8;
    private static final int ID_AUTO_OUTGOING = 9;
    private static final int ID_DEEPL_KEY = 10;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawingMode(RecyclerListView.SectionsDrawingMode.FULL_BACKGROUND);
        listView.setSectionsDrawBackground(true);
        return fragmentView;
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
        return getString(R.string.LotusTranslatorTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        LotusTranslatorController tc = LotusTranslatorController.getInstance();
        boolean enabled = SharedSettings.lotusTranslatorEnabled.get();

        items.add(UItem.asHeader(getString(R.string.LotusTranslatorTitle)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_ENABLE, R.drawable.msg_translate, 0xFF42A5F5,
                getString(R.string.LotusTranslatorEnable),
                getString(R.string.LotusTranslatorEnableInfo),
                enabled));

        if (!enabled) {
            return;
        }

        String fromCode = tc.getEffectiveFromLanguage();
        String toCode = tc.getEffectiveToLanguage();

        items.add(UItem.asHeader(getString(R.string.LotusTranslatorLanguagesSection)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_FROM_LANG, R.drawable.msg_language, 0xFF5D7DF5,
                getString(R.string.LotusTranslatorFromLang),
                getString(R.string.LotusTranslatorFromLangInfo),
                LotusTranslatorController.getLanguageDisplayName(fromCode)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_TO_LANG, R.drawable.msg_translate, 0xFF2EB88B,
                getString(R.string.LotusTranslatorToLang),
                getString(R.string.LotusTranslatorToLangInfo),
                LotusTranslatorController.getLanguageDisplayName(toCode)));

        if (tc.canSwapConfiguredLanguages()) {
            String swapBadge = LotusTranslatorController.getLanguageShortCode(fromCode)
                    + " ↔ "
                    + LotusTranslatorController.getLanguageShortCode(toCode);
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_SWAP_LANGS, R.drawable.msg_retry, 0xFF9C5BFF,
                    getString(R.string.LotusTranslatorSwapLangs),
                    null,
                    swapBadge));
        }

        items.add(UItem.asHeader(getString(R.string.LotusTranslatorBehaviorSection)));
        String[] modeLabels = {
                getString(R.string.LotusTranslatorModeInline),
                getString(R.string.LotusTranslatorModeSheet)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_DISPLAY_MODE,
                getString(R.string.LotusTranslatorDisplayMode),
                getString(R.string.LotusTranslatorDisplayModeInfo),
                modeLabels,
                SharedSettings.lotusTranslateDisplayMode.get().ordinal(),
                idx -> {
                    SharedSettings.TranslateDisplayMode[] vals = SharedSettings.TranslateDisplayMode.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.lotusTranslateDisplayMode.set(vals[idx]);
                    }
                }));

        SharedSettings.TranslateProvider curProvider = SharedSettings.lotusTranslateProvider.get();
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_PROVIDER, R.drawable.msg_link2, 0xFF5D7DF5,
                getString(R.string.LotusTranslatorProvider),
                getString(R.string.LotusTranslatorProviderInfo),
                getProviderLabel(curProvider)));

        if (curProvider == SharedSettings.TranslateProvider.DEEPL) {
            String key = SharedSettings.lotusDeeplApiKey.get();
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_DEEPL_KEY, R.drawable.msg_settings, 0xFF9C5BFF,
                    getString(R.string.LotusTranslatorDeeplKey),
                    getString(R.string.LotusTranslatorDeeplKeyInfo),
                    android.text.TextUtils.isEmpty(key) ? getString(R.string.LotusStatusOff) : "••••"));
        }

        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_AUTO_INCOMING, R.drawable.msg_translate, 0xFF2EB88B,
                getString(R.string.LotusTranslatorAutoIncoming),
                getString(R.string.LotusTranslatorAutoIncomingInfo),
                SharedSettings.lotusAutoTranslateIncoming.get()));

        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_AUTO_OUTGOING, R.drawable.msg_send, 0xFF2FA8E0,
                getString(R.string.LotusTranslatorAutoOutgoing),
                getString(R.string.LotusTranslatorAutoOutgoingInfo),
                SharedSettings.lotusAutoTranslateOutgoing.get()));

        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_QUICK_MENU, 0, 0,
                getString(R.string.LotusQuickMenuTranslate),
                getString(R.string.LotusQuickMenuTranslateInfo),
                SharedSettings.quickMenuTranslate.get()));
    }

    private String getProviderLabel(SharedSettings.TranslateProvider p) {
        switch (p) {
            case DEEPL: return "DeepL";
            case YANDEX: return "Yandex";
            case LINGVA: return "Lingva";
            case TELEGRAM: return getString(R.string.LotusTranslatorProviderTelegram);
            case GOOGLE:
            default: return getString(R.string.LotusTranslatorProviderGoogle);
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        LotusTranslatorController tc = LotusTranslatorController.getInstance();
        switch (item.id) {
            case ID_ENABLE:
                SharedSettings.lotusTranslatorEnabled.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_FROM_LANG:
                LotusTranslateSheet.showLanguagePickerDialog(
                        getParentActivity(),
                        getResourceProvider(),
                        getString(R.string.LotusTranslatorFromLang),
                        true,
                        tc.getEffectiveFromLanguage(),
                        code -> {
                            tc.setFromLanguage(code);
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                            if (listView != null && listView.adapter != null) {
                                listView.adapter.update(true);
                            }
                        }
                );
                return;
            case ID_TO_LANG:
                LotusTranslateSheet.showLanguagePickerDialog(
                        getParentActivity(),
                        getResourceProvider(),
                        getString(R.string.LotusTranslatorToLang),
                        false,
                        tc.getEffectiveToLanguage(),
                        code -> {
                            tc.setToLanguage(code);
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                            if (listView != null && listView.adapter != null) {
                                listView.adapter.update(true);
                            }
                        }
                );
                return;
            case ID_SWAP_LANGS:
                if (tc.swapConfiguredLanguages()) {
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                }
                break;
            case ID_PROVIDER: {
                SharedSettings.TranslateProvider[] vals = SharedSettings.TranslateProvider.values();
                CharSequence[] labels = new CharSequence[vals.length];
                for (int i = 0; i < vals.length; i++) {
                    labels[i] = getProviderLabel(vals[i]);
                }
                LotusSettingsActivity.showRadioChoiceDialog(
                        this,
                        getString(R.string.LotusTranslatorProvider),
                        labels,
                        SharedSettings.lotusTranslateProvider.get().ordinal(),
                        idx -> {
                            if (idx >= 0 && idx < vals.length) {
                                SharedSettings.lotusTranslateProvider.set(vals[idx]);
                                if (listView != null && listView.adapter != null) {
                                    listView.adapter.update(true);
                                }
                            }
                        }
                );
                return;
            }
            case ID_DEEPL_KEY: {
                if (getParentActivity() == null) return;
                android.widget.EditText input = new android.widget.EditText(getParentActivity());
                input.setText(SharedSettings.lotusDeeplApiKey.get());
                input.setHint("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx:fx");
                android.widget.FrameLayout wrap = new android.widget.FrameLayout(getParentActivity());
                int pad = org.telegram.messenger.AndroidUtilities.dp(20);
                wrap.setPadding(pad, pad / 2, pad, 0);
                wrap.addView(input);
                new org.telegram.ui.ActionBar.AlertDialog.Builder(getParentActivity(), getResourceProvider())
                        .setTitle(getString(R.string.LotusTranslatorDeeplKey))
                        .setView(wrap)
                        .setNegativeButton(getString(R.string.Cancel), null)
                        .setPositiveButton(getString(R.string.OK), (d, w) -> {
                            String val = input.getText() != null ? input.getText().toString().trim() : "";
                            SharedSettings.lotusDeeplApiKey.set(val);
                            if (listView != null && listView.adapter != null) {
                                listView.adapter.update(true);
                            }
                        })
                        .show();
                return;
            }
            case ID_AUTO_INCOMING:
                SharedSettings.lotusAutoTranslateIncoming.toggle();
                break;
            case ID_AUTO_OUTGOING:
                SharedSettings.lotusAutoTranslateOutgoing.toggle();
                break;
            case ID_QUICK_MENU:
                SharedSettings.quickMenuTranslate.toggle();
                break;
            default:
                return;
        }
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
