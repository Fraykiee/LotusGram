package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.NotificationsService;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;

/**
 * General LotusGram preferences screen (privacy/profile identity and background service).
 */
public class LotusGeneralActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HIDE_PHONE = 1;
    private static final int ID_SHOW_ID_DC = 2;
    private static final int ID_BACKGROUND_SERVICE = 3;
    private static final int ID_BACKGROUND_STYLE_SEG = 4;
    private static final int ID_BACKGROUND_KAOMOJI = 5;
    private static final int ID_BACKGROUND_CUSTOM_TEXT = 6;
    private static final int ID_FILTER_ZALGO = 7;
    private static final int ID_DISABLE_NOTIF_DELAY = 8;
    private static final int ID_DOWNLOAD_BOOST_SEG = 9;
    private static final int ID_UPLOAD_BOOST = 10;
    private static final int ID_EXPORT_SETTINGS = 11;
    private static final int ID_IMPORT_SETTINGS = 12;
    private static final int ID_HIDE_GRAM_BALANCE = 13;
    private static final int ID_MUSIC_RPC_ENABLE = 14;
    private static final int ID_MUSIC_RPC_HIDE_GHOST = 15;
    private static final int ID_MUSIC_RPC_ACCESS = 16;
    private static final int ID_USE_YANDEX_MAPS = 17;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.reloadInterface);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.reloadInterface);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.reloadInterface && listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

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
        return getString(R.string.LotusGeneral);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.LotusPrivacy)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_PHONE, 0, 0xFF5D7DF5,
                getString(R.string.LotusHidePhone),
                getString(R.string.LotusHidePhoneInfo),
                SharedSettings.hidePhoneNumber.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_GRAM_BALANCE, 0, 0xFF42A5F5,
                getString(R.string.LotusHideGramBalance),
                getString(R.string.LotusHideGramBalanceInfo),
                SharedSettings.hideGramBalance.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SHOW_ID_DC, 0, 0xFF2FA8E0,
                getString(R.string.LotusShowIdAndDc),
                getString(R.string.LotusShowIdAndDcInfo),
                SharedSettings.showIdAndDc.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_FILTER_ZALGO, 0, 0xFF9C5BFF,
                getString(R.string.LotusFilterZalgo),
                getString(R.string.LotusFilterZalgoInfo),
                SharedSettings.filterZalgo.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_DISABLE_NOTIF_DELAY, 0, 0xFFF2A93B,
                getString(R.string.LotusDisableNotifDelay), null,
                SharedSettings.disableNotificationDelay.get()));

        items.add(UItem.asHeader(getString(R.string.LotusMusicRpcSection)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_MUSIC_RPC_ENABLE, R.drawable.ic_lotus_music_rpc, 0xFF1DB954,
                getString(R.string.LotusMusicRpcEnable),
                getString(R.string.LotusMusicRpcEnableInfo),
                SharedSettings.musicRpcEnabled.get()));
        if (SharedSettings.musicRpcEnabled.get()) {
            items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                    ID_MUSIC_RPC_HIDE_GHOST, 0, 0xFF9C5BFF,
                    getString(R.string.LotusMusicRpcHideInGhost), null,
                    SharedSettings.musicRpcHideInGhost.get()));
            boolean accessGranted = getParentActivity() != null
                    && org.telegram.utils.lotus.LotusMediaRpcService.isPermissionGranted(getParentActivity());
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_MUSIC_RPC_ACCESS, R.drawable.msg_notifications, accessGranted ? 0xFF1DB954 : 0xFF42A5F5,
                    getString(R.string.LotusMusicRpcExternalAccess),
                    getString(accessGranted ? R.string.LotusMusicRpcExternalGranted : R.string.LotusMusicRpcExternalPrompt),
                    null));
        }

        items.add(UItem.asHeader(getString(R.string.LotusMapsSection)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_USE_YANDEX_MAPS, R.drawable.msg_location, 0xFFFC3F1D,
                getString(R.string.LotusUseYandexMaps),
                getString(R.string.LotusUseYandexMapsInfo),
                SharedSettings.lotusUseYandexMaps.get()));

        items.add(UItem.asHeader(getString(R.string.LotusDownloadSpeedBoost)));
        String[] boostLabels = {
                getString(R.string.LotusDownloadBoostOff),
                getString(R.string.LotusDownloadBoostFast),
                getString(R.string.LotusDownloadBoostUltra)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_DOWNLOAD_BOOST_SEG,
                getString(R.string.LotusDownloadSpeedBoost),
                getString(R.string.LotusDownloadBoostInfo),
                boostLabels,
                SharedSettings.downloadSpeedBoost.get().ordinal(),
                idx -> {
                    SharedSettings.DownloadSpeedBoost[] vals = SharedSettings.DownloadSpeedBoost.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.downloadSpeedBoost.set(vals[idx]);
                    }
                }));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_UPLOAD_BOOST, 0, 0xFF2EB88B,
                getString(R.string.LotusUploadSpeedBoost), null,
                SharedSettings.uploadSpeedBoost.get()));

        items.add(UItem.asHeader(getString(R.string.LotusBackgroundWork)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_BACKGROUND_SERVICE, R.drawable.ic_lotus_bg_notif, 0xFF2EB88B,
                getString(R.string.LotusBackgroundEnable),
                getString(R.string.LotusBackgroundEnableInfo),
                SharedSettings.backgroundService.get()));
        if (SharedSettings.backgroundService.get()) {
            String[] bgLabels = {
                    getString(R.string.LotusBgStyleKaomoji),
                    getString(R.string.LotusBgStyleCustom),
                    getString(R.string.LotusBgStyleLive),
                    getString(R.string.LotusBgStyleMinimal)
            };
            items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                    ID_BACKGROUND_STYLE_SEG,
                    getString(R.string.LotusBackgroundStyle),
                    null,
                    bgLabels,
                    SharedSettings.backgroundNotifStyle.get().ordinal(),
                    idx -> {
                        SharedSettings.BackgroundNotifStyle[] vals = SharedSettings.BackgroundNotifStyle.values();
                        if (idx >= 0 && idx < vals.length) {
                            SharedSettings.backgroundNotifStyle.set(vals[idx]);
                            NotificationsService.refreshNotification();
                            if (listView != null && listView.adapter != null) {
                                listView.adapter.update(true);
                            }
                        }
                    }));
            if (SharedSettings.backgroundNotifStyle.get() == SharedSettings.BackgroundNotifStyle.KAOMOJI) {
                items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                        ID_BACKGROUND_KAOMOJI, 0, 0xFF2EB88B,
                        getString(R.string.LotusBackgroundKaomoji), null,
                        getCurrentKaomojiLabel()));
            } else if (SharedSettings.backgroundNotifStyle.get() == SharedSettings.BackgroundNotifStyle.CUSTOM) {
                items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                        ID_BACKGROUND_CUSTOM_TEXT, 0, 0xFF2EB88B,
                        getString(R.string.LotusBackgroundCustomText), null,
                        getCurrentCustomBgLabel()));
            }
        }

        items.add(UItem.asHeader(getString(R.string.LotusBackupSection)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_EXPORT_SETTINGS, R.drawable.msg_shareout, 0xFF5D7DF5,
                getString(R.string.LotusExportSettings), null, null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_IMPORT_SETTINGS, R.drawable.msg_download, 0xFF2EB88B,
                getString(R.string.LotusImportSettings), null, null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        Runnable refresh = () -> {
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
        };
        switch (item.id) {
            case ID_HIDE_PHONE:
                SharedSettings.hidePhoneNumber.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_SHOW_ID_DC:
                SharedSettings.showIdAndDc.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_GRAM_BALANCE:
                SharedSettings.hideGramBalance.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_MUSIC_RPC_ENABLE:
                SharedSettings.musicRpcEnabled.toggle();
                org.telegram.utils.lotus.LotusMusicRpcController.getInstance().onSettingsChanged();
                break;
            case ID_MUSIC_RPC_HIDE_GHOST:
                SharedSettings.musicRpcHideInGhost.toggle();
                org.telegram.utils.lotus.LotusMusicRpcController.getInstance().onSettingsChanged();
                break;
            case ID_MUSIC_RPC_ACCESS:
                if (getParentActivity() != null) {
                    try {
                        android.content.Intent intent = new android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                        getParentActivity().startActivity(intent);
                    } catch (Throwable ignore) {
                    }
                }
                return;
            case ID_USE_YANDEX_MAPS:
                SharedSettings.lotusUseYandexMaps.toggle();
                org.telegram.messenger.LotusOsmMapsProvider.trimTileCache();
                break;
            case ID_FILTER_ZALGO:
                SharedSettings.filterZalgo.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_DISABLE_NOTIF_DELAY:
                SharedSettings.disableNotificationDelay.toggle();
                break;
            case ID_UPLOAD_BOOST:
                SharedSettings.uploadSpeedBoost.toggle();
                break;
            case ID_EXPORT_SETTINGS:
                org.telegram.utils.lotus.LotusBackupHelper.exportAndShare(this);
                return;
            case ID_IMPORT_SETTINGS:
                showImportSettingsDialog(refresh);
                return;
            case ID_BACKGROUND_SERVICE:
                toggleBackgroundService();
                break;
            case ID_BACKGROUND_KAOMOJI:
                showKaomojiPicker(this, refresh);
                return;
            case ID_BACKGROUND_CUSTOM_TEXT:
                showCustomBgTextDialog(this, refresh);
                return;
            default:
                return;
        }
        refresh.run();
    }

    public static void toggleBackgroundService() {
        SharedSettings.backgroundService.toggle();
        org.telegram.tgnet.ConnectionsManager.syncPushConnectionsForBackgroundService();
        if (SharedSettings.backgroundService.get()) {
            NotificationsService.refreshNotification();
        } else {
            ApplicationLoader.startPushService();
        }
    }

    public static String getCurrentKaomojiLabel() {
        int idx = SharedSettings.backgroundKaomojiIndex.get();
        if (idx < 0 || idx >= NotificationsService.KAOMOJI_PRESETS.length) {
            idx = 0;
        }
        return NotificationsService.KAOMOJI_PRESETS[idx];
    }

    public static String getCurrentCustomBgLabel() {
        String currentText = SharedSettings.backgroundNotifCustomText.get();
        if (TextUtils.isEmpty(currentText) || TextUtils.isEmpty(currentText.trim())) {
            return getString(R.string.LotusBgMinimalText);
        }
        return currentText;
    }

    public static void showKaomojiPicker(BaseFragment fragment, Runnable onUpdated) {
        int currentIndex = SharedSettings.backgroundKaomojiIndex.get();
        if (currentIndex < 0 || currentIndex >= NotificationsService.KAOMOJI_PRESETS.length) {
            currentIndex = 0;
        }
        CharSequence[] labels = NotificationsService.KAOMOJI_PRESETS;
        LotusSettingsActivity.showRadioChoiceDialog(fragment, getString(R.string.LotusBackgroundKaomoji), labels, currentIndex, index -> {
            SharedSettings.backgroundKaomojiIndex.set(index);
            NotificationsService.refreshNotification();
            if (onUpdated != null) {
                onUpdated.run();
            }
        });
    }

    public static void showCustomBgTextDialog(BaseFragment fragment, Runnable onUpdated) {
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        AlertsCreator.ThemedCursorEditText editText = new AlertsCreator.ThemedCursorEditText(context);
        editText.setBackground(null);
        ThemeBind.lineColors(editText, Theme.key_dialogInputField, Theme.key_dialogInputFieldActivated, Theme.key_text_RedBold);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        ThemeBind.textColor(editText, Theme.key_dialogTextBlack);
        ThemeBind.hintTextColor(editText, Theme.key_dialogTextHint);
        editText.setHint(getString(R.string.LotusBackgroundCustomTextHint));
        editText.setMaxLines(1);
        editText.setSingleLine(true);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editText.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        editText.setImeOptions(EditorInfo.IME_ACTION_DONE);
        editText.setCursorColorKey(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        editText.setCursorSize(dp(20));
        editText.setCursorWidth(1.5f);
        String existing = SharedSettings.backgroundNotifCustomText.get();
        if (!TextUtils.isEmpty(existing)) {
            editText.setText(existing);
            editText.setSelection(existing.length());
        }

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, Gravity.TOP | Gravity.LEFT, 24, 12, 24, 4));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.LotusBackgroundCustomText));
        builder.setView(layout);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.Save), (dialog, which) -> {
            SharedSettings.backgroundNotifCustomText.set(editText.getText() != null ? editText.getText().toString().trim() : "");
            NotificationsService.refreshNotification();
            if (onUpdated != null) {
                onUpdated.run();
            }
        });
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        }));
        fragment.showDialog(dialog);
    }

    private void showImportSettingsDialog(Runnable onUpdated) {
        Context context = getParentActivity();
        if (context == null) return;
        Theme.ResourcesProvider resourcesProvider = getResourceProvider();
        AlertsCreator.ThemedCursorEditText editText = new AlertsCreator.ThemedCursorEditText(context);
        editText.setBackground(null);
        ThemeBind.lineColors(editText, Theme.key_dialogInputField, Theme.key_dialogInputFieldActivated, Theme.key_text_RedBold);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        ThemeBind.textColor(editText, Theme.key_dialogTextBlack);
        ThemeBind.hintTextColor(editText, Theme.key_dialogTextHint);
        editText.setHint(getString(R.string.LotusImportSettingsHint));
        editText.setMaxLines(5);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        editText.setGravity(Gravity.LEFT | Gravity.TOP);
        editText.setCursorColorKey(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        editText.setCursorSize(dp(18));
        editText.setCursorWidth(1.5f);

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT, 24, 12, 24, 4));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.LotusImportSettings));
        builder.setView(layout);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.Save), (dialog, which) -> {
            String json = editText.getText() != null ? editText.getText().toString() : "";
            boolean ok = org.telegram.utils.lotus.LotusBackupHelper.importSettingsFromJson(json);
            if (ok) {
                org.telegram.ui.Components.BulletinFactory.of(LotusGeneralActivity.this)
                        .createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusBackupImported))
                        .show();
                if (onUpdated != null) onUpdated.run();
            } else {
                org.telegram.ui.Components.BulletinFactory.of(LotusGeneralActivity.this)
                        .createErrorBulletin(getString(R.string.LotusBackupError))
                        .show();
            }
        });
        showDialog(builder.create());
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
