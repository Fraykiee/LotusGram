package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ThemesHorizontalListCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;
import java.util.Collections;

/**
 * Redesigned Customization preferences screen with live deleted-message & bubble radius preview,
 * inline segmented controls, 8 deleted-mark + 8 UI-accent swatches, player customization,
 * pill switches, themes carousel, Quick Dock, and useful functions.
 */
public class LotusAppearanceActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_TRANSLUCENT_DELETED = 1;
    private static final int ID_DELETED_MARK_SEG = 2;
    private static final int ID_NAVIGATION = 3;
    private static final int ID_GESTURES = 4;
    private static final int ID_OPEN_CHAT_SETTINGS = 5;
    private static final int ID_QUICK_MENU_DOCK = 6;
    private static final int ID_QUICK_MENU_REPLY = 7;
    private static final int ID_QUICK_MENU_COPY = 8;
    private static final int ID_QUICK_MENU_FORWARD = 9;
    private static final int ID_QUICK_MENU_EDIT = 10;
    private static final int ID_QUICK_MENU_DELETE = 11;
    private static final int ID_QUICK_MENU_KEEP_ORIGINAL = 12;
    private static final int ID_BACKGROUND_SERVICE = 13;
    private static final int ID_BACKGROUND_STYLE_SEG = 14;
    private static final int ID_BACKGROUND_KAOMOJI = 15;
    private static final int ID_BACKGROUND_CUSTOM_TEXT = 16;
    private static final int ID_LOCAL_PREMIUM = 17;
    private static final int ID_DISABLE_ADS = 18;
    private static final int ID_GHOST_STATUS_DIALOGS = 19;
    private static final int ID_HIDE_STORIES = 20;
    private static final int ID_MODERN_PLAYER = 21;
    private static final int ID_PLAYER_GLOW = 22;
    private static final int ID_SHOW_SECONDS = 23;
    private static final int ID_FORCE_SNOW = 24;
    private static final int ID_HIDE_AB_STATUS = 25;
    private static final int ID_HIDE_FAB = 26;
    private static final int ID_HIDE_ALL_CHATS = 27;
    private static final int ID_TITLE_TEXT_MODE = 28;
    private static final int ID_CUSTOM_TITLE_TEXT = 29;
    private static final int ID_QUICK_MENU_TRANSLATE = 30;
    private static final int ID_CHAT_LIST_LAST_SEEN_DOT = 31;
    private static final int ID_ATMOSPHERE_STYLE = 32;
    private static final int ID_CUSTOM_FONT = 33;
    private static final int ID_TRANSLATOR = 34;
    private static final int ID_ICON_PACKS = 35;
    private static final int ID_WHISPER_KEY = 36;
    private static final int ID_THEME_PRESETS = 37;

    private static final int[] DELETED_SWATCH_COLORS = {
            0xFF8E9AA4, 0xFFF42A2A, 0xFFDE3B3B, 0xFFDA3272,
            0xFFBA28C8, 0xFF9C5BFF, 0xFF5D5CF5, 0xFF1E88E5
    };

    private static final int[] ACCENT_SWATCH_COLORS = {
            0, 0xFF2FA8E0, 0xFF5D7DF5, 0xFF9C5BFF,
            0xFF2EB88B, 0xFFF2A93B, 0xFFE66A4E, 0xFF8A96A6
    };

    private final ArrayList<Theme.ThemeInfo> defaultThemes = new ArrayList<>();
    private final ArrayList<Theme.ThemeInfo> customThemes = new ArrayList<>();
    private ThemesHorizontalListCell themesHorizontalListCell;
    private DeletedMessagePreviewView deletedPreviewView;
    private LotusSettingsUI.LotusColorSwatchesView deletedSwatchesView;
    private LotusSettingsUI.LotusColorSwatchesView accentSwatchesView;
    private BubbleRadiusSliderView bubbleRadiusSliderView;
    private AvatarCornersSliderView avatarCornersSliderView;
    private StickerSizeSliderView stickerSizeSliderView;
    private StickerPreviewView stickerPreviewView;
    private StickerShapeSelectorView stickerShapeSelectorView;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addWeakObserver(this, NotificationCenter.themeListUpdated);
        NotificationCenter.getGlobalInstance().addWeakObserver(this, NotificationCenter.didSetNewTheme);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.themeListUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.didSetNewTheme);
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        refreshThemeLists();
        themesHorizontalListCell = new ThemesHorizontalListCell(context, this, ThemeActivity.THEME_TYPE_THEMES_BROWSER, defaultThemes, customThemes);
        themesHorizontalListCell.setDrawDivider(false);
        themesHorizontalListCell.setFocusable(false);

        deletedPreviewView = new DeletedMessagePreviewView(context);
        deletedSwatchesView = new LotusSettingsUI.LotusColorSwatchesView(
                context, DELETED_SWATCH_COLORS, SharedSettings.deletedMarkColor.get(), color -> {
                    SharedSettings.deletedMarkColor.set(color);
                    if (deletedPreviewView != null) {
                        deletedPreviewView.invalidate();
                    }
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                });

        accentSwatchesView = new LotusSettingsUI.LotusColorSwatchesView(
                context, ACCENT_SWATCH_COLORS, SharedSettings.lotusAccentColor.get(), color -> {
                    SharedSettings.lotusAccentColor.set(color);
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                    if (bubbleRadiusSliderView != null) bubbleRadiusSliderView.invalidate();
                    if (stickerSizeSliderView != null) stickerSizeSliderView.invalidate();
                    if (stickerPreviewView != null) stickerPreviewView.invalidate();
                    if (stickerShapeSelectorView != null) stickerShapeSelectorView.invalidate();
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.notifyDataSetChanged();
                    }
                });

        bubbleRadiusSliderView = new BubbleRadiusSliderView(context, val -> {
            SharedSettings.setBubbleRadius(val);
            if (deletedPreviewView != null) {
                deletedPreviewView.invalidate();
            }
            if (stickerPreviewView != null) {
                stickerPreviewView.invalidate();
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        });

        avatarCornersSliderView = new AvatarCornersSliderView(context, val -> {
            SharedSettings.avatarCorners.set(val);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        });

        stickerPreviewView = new StickerPreviewView(context);
        stickerSizeSliderView = new StickerSizeSliderView(context, val -> {
            SharedSettings.stickerSize.set(val);
            if (stickerPreviewView != null) {
                stickerPreviewView.invalidate();
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        });
        stickerShapeSelectorView = new StickerShapeSelectorView(context, shape -> {
            SharedSettings.stickerShape.set(shape);
            if (stickerPreviewView != null) {
                stickerPreviewView.invalidate();
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        });

        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawingMode(RecyclerListView.SectionsDrawingMode.FULL_BACKGROUND);
        listView.setSectionsDrawBackground(true);
        listView.post(() -> {
            if (themesHorizontalListCell != null && listView != null) {
                themesHorizontalListCell.notifyDataSetChanged(listView.getMeasuredWidth());
                themesHorizontalListCell.scrollToCurrentTheme(listView.getMeasuredWidth(), false);
            }
        });
        return fragmentView;
    }

    private void refreshThemeLists() {
        defaultThemes.clear();
        customThemes.clear();
        for (int a = 0, n = Theme.themes.size(); a < n; a++) {
            Theme.ThemeInfo themeInfo = Theme.themes.get(a);
            if (themeInfo.pathToFile != null) {
                customThemes.add(themeInfo);
            } else {
                defaultThemes.add(themeInfo);
            }
        }
        Collections.sort(defaultThemes, (o1, o2) -> Integer.compare(o1.sortIndex, o2.sortIndex));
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
        return getString(R.string.LotusCustomizationTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.LotusStyleAndPlayerSection)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_THEME_PRESETS, R.drawable.msg_palette, 0xFFF472B6,
                "Пресеты тем LotusGram",
                "Готовые стили в 1 тап (AMOLED Pink, Midnight, Cyber, Sakura)",
                "6 стилей"));
        if (accentSwatchesView != null) {
            items.add(UItem.asCustom(accentSwatchesView, 54));
        }
        if (bubbleRadiusSliderView != null) {
            items.add(UItem.asCustom(bubbleRadiusSliderView, 82));
        }
        if (avatarCornersSliderView != null) {
            items.add(UItem.asCustom(avatarCornersSliderView, 86));
        }
        if (stickerSizeSliderView != null) {
            items.add(UItem.asCustom(stickerSizeSliderView, 82));
        }
        if (stickerPreviewView != null) {
            items.add(UItem.asCustom(stickerPreviewView, 278));
        }
        if (stickerShapeSelectorView != null) {
            items.add(UItem.asHeader(getString(R.string.LotusStickerShape)));
            items.add(UItem.asCustom(stickerShapeSelectorView, 118));
        }
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_MODERN_PLAYER, 0, 0,
                getString(R.string.LotusModernPlayer),
                getString(R.string.LotusModernPlayerInfo),
                SharedSettings.lotusModernPlayer.get()));
        if (SharedSettings.lotusModernPlayer.get()) {
            items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                    ID_PLAYER_GLOW, 0, 0xFF9C5BFF,
                    getString(R.string.LotusPlayerAmbientGlow),
                    getString(R.string.LotusPlayerAmbientGlowInfo),
                    SharedSettings.playerAmbientGlow.get()));
        }
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SHOW_SECONDS, 0, 0xFF2FA8E0,
                getString(R.string.LotusFormatTimeWithSeconds),
                getString(R.string.LotusFormatTimeWithSecondsInfo),
                SharedSettings.formatTimeWithSeconds.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_FORCE_SNOW, R.drawable.ic_lotus_snow, 0xFF60A5FA,
                getString(R.string.LotusSnowVibeTitle),
                getString(R.string.LotusSnowVibeInfo),
                SharedSettings.forceSnow.get()));
        if (SharedSettings.forceSnow.get()) {
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_ATMOSPHERE_STYLE, R.drawable.ic_lotus_round_fx, 0,
                    getString(R.string.LotusAtmosphereStyleTitle),
                    getString(R.string.LotusAtmosphereStyleInfo),
                    getAtmosphereSummary()));
        }
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_ICON_PACKS, R.drawable.ic_lotus_iconpacks, 0xFF38BDF8,
                getString(R.string.LotusIconPacksTitle),
                getString(R.string.LotusHubIconPacksDesc),
                org.telegram.utils.lotus.LotusIconPackManager.getInstance().getActivePack().name));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CUSTOM_FONT, R.drawable.ic_lotus_font, 0xFF9C5BFF,
                getString(R.string.LotusCustomFontTitle),
                getString(R.string.LotusCustomFontInfo),
                getCustomFontLabel(SharedSettings.lotusCustomFont.get())));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_WHISPER_KEY, R.drawable.ic_lotus_whisper, 0xFF42A5F5,
                getString(R.string.LotusWhisperApiKeyTitle),
                getString(R.string.LotusWhisperApiKeyInfo),
                TextUtils.isEmpty(SharedSettings.lotusWhisperApiKey.get()) ? getString(R.string.LotusStatusOff) : "Groq ✓"));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_TRANSLATOR, R.drawable.msg_translate, 0xFF42A5F5,
                getString(R.string.LotusTranslatorTitle),
                getString(R.string.LotusHubTranslatorDesc),
                org.telegram.utils.lotus.LotusTranslatorController.getInstance().getPairBadge()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_AB_STATUS, 0, 0xFF9C5BFF,
                getString(R.string.LotusHideActionBarStatus), null,
                SharedSettings.hideActionBarStatus.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_FAB, 0, 0xFF5D7DF5,
                getString(R.string.LotusHideFab), null,
                SharedSettings.hideFab.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_ALL_CHATS, 0, 0xFF2EB88B,
                getString(R.string.LotusHideAllChatsTab), null,
                SharedSettings.hideAllChatsTab.get()));

        String[] titleLabels = {
                getString(R.string.LotusTitleLotus),
                getString(R.string.LotusTitleName),
                getString(R.string.LotusTitleUsername),
                getString(R.string.LotusTitleCustom)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_TITLE_TEXT_MODE,
                getString(R.string.LotusTitleTextMode),
                null,
                titleLabels,
                SharedSettings.titleTextMode.get().ordinal(),
                idx -> {
                    SharedSettings.TitleTextMode[] vals = SharedSettings.TitleTextMode.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.titleTextMode.set(vals[idx]);
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                        }
                    }
                }));
        if (SharedSettings.titleTextMode.get() == SharedSettings.TitleTextMode.CUSTOM) {
            String customTitle = SharedSettings.customTitleText.get();
            items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                    ID_CUSTOM_TITLE_TEXT, 0, 0,
                    getString(R.string.LotusTitleCustom), null,
                    TextUtils.isEmpty(customTitle) ? getString(R.string.LotusBrandName) : customTitle));
        }

        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_NAVIGATION, R.drawable.msg_settings, 0xFF5D7DF5,
                getString(R.string.LotusNavigationTitle), null, null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_GESTURES, R.drawable.ic_lotus_gestures, 0xFF2FA8E0,
                getString(R.string.LotusGesturesTitle), null, null));

        items.add(UItem.asHeader(getString(R.string.LotusThemes)));
        if (themesHorizontalListCell != null) {
            items.add(UItem.asCustom(themesHorizontalListCell, 148));
        }
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_OPEN_CHAT_SETTINGS, R.drawable.ic_lotus_appearance, 0xFF9C5BFF,
                getString(R.string.LotusOpenChatSettings), null, null));

        items.add(UItem.asHeader(getString(R.string.LotusMessageMenuDock)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_QUICK_MENU_DOCK, 0, 0,
                getString(R.string.LotusQuickMenuDock),
                getString(R.string.LotusQuickMenuDockInfo),
                SharedSettings.quickMenuDock.get()));
        if (SharedSettings.quickMenuDock.get()) {
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(ID_QUICK_MENU_REPLY, getString(R.string.LotusQuickMenuReply), SharedSettings.quickMenuReply.get(), false));
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(ID_QUICK_MENU_COPY, getString(R.string.LotusQuickMenuCopy), SharedSettings.quickMenuCopy.get(), false));
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(ID_QUICK_MENU_FORWARD, getString(R.string.LotusQuickMenuForward), SharedSettings.quickMenuForward.get(), false));
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(ID_QUICK_MENU_EDIT, getString(R.string.LotusQuickMenuEdit), SharedSettings.quickMenuEdit.get(), false));
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(ID_QUICK_MENU_DELETE, getString(R.string.LotusQuickMenuDelete), SharedSettings.quickMenuDelete.get(), false));
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(ID_QUICK_MENU_TRANSLATE, getString(R.string.LotusQuickMenuTranslate), SharedSettings.quickMenuTranslate.get(), false));
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(ID_QUICK_MENU_KEEP_ORIGINAL, getString(R.string.LotusQuickMenuKeepOriginal), SharedSettings.quickMenuKeepInMenu.get(), false));
        }

        items.add(UItem.asHeader(getString(R.string.LotusUsefulFunctions)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_BACKGROUND_SERVICE, R.drawable.ic_lotus_bg_notif, 0xFF2EB88B,
                getString(R.string.LotusBackgroundEnable), null,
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
                            org.telegram.messenger.NotificationsService.refreshNotification();
                            if (listView != null && listView.adapter != null) {
                                listView.adapter.update(true);
                            }
                        }
                    }));
            if (SharedSettings.backgroundNotifStyle.get() == SharedSettings.BackgroundNotifStyle.KAOMOJI) {
                items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                        ID_BACKGROUND_KAOMOJI, 0, 0xFF2EB88B,
                        getString(R.string.LotusBackgroundKaomoji), null,
                        LotusGeneralActivity.getCurrentKaomojiLabel()));
            } else if (SharedSettings.backgroundNotifStyle.get() == SharedSettings.BackgroundNotifStyle.CUSTOM) {
                items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                        ID_BACKGROUND_CUSTOM_TEXT, 0, 0xFF2EB88B,
                        getString(R.string.LotusBackgroundCustomText), null,
                        LotusGeneralActivity.getCurrentCustomBgLabel()));
            }
        }
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_LOCAL_PREMIUM, 0, 0xFF9C5BFF,
                getString(R.string.LotusLocalPremium), null,
                SharedSettings.localPremium.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_DISABLE_ADS, 0, 0xFF2EB88B,
                getString(R.string.LotusDisableAds), null,
                SharedSettings.disableAds.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_GHOST_STATUS_DIALOGS, 0, 0xFF9C5BFF,
                getString(R.string.LotusGhostStatusInDialogs), null,
                SharedSettings.ghostStatusInDialogs.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_CHAT_LIST_LAST_SEEN_DOT, 0, 0xFFF5C518,
                getString(R.string.LotusChatListLastSeenDot),
                getString(R.string.LotusChatListLastSeenDotInfo),
                SharedSettings.chatListLastSeenDot.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_STORIES, 0, 0xFF8A96A6,
                getString(R.string.LotusHideStories), null,
                SharedSettings.hideStories.get()));
        items.add(UItem.asShadow(getString(R.string.LotusUsefulFunctionsInfo)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        Runnable refresh = () -> {
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
        };
        switch (item.id) {
            case ID_THEME_PRESETS:
                showLotusThemePresetsDialog();
                return;
            case ID_TRANSLUCENT_DELETED:
                SharedSettings.translucentDeleted.toggle();
                if (deletedPreviewView != null) {
                    deletedPreviewView.invalidate();
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_MODERN_PLAYER:
                SharedSettings.lotusModernPlayer.toggle();
                break;
            case ID_PLAYER_GLOW:
                SharedSettings.playerAmbientGlow.toggle();
                break;
            case ID_SHOW_SECONDS:
                SharedSettings.formatTimeWithSeconds.toggle();
                if (deletedPreviewView != null) {
                    deletedPreviewView.invalidate();
                }
                if (stickerPreviewView != null) {
                    stickerPreviewView.invalidate();
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                NotificationCenter.getInstance(currentAccount).postNotificationName(
                        NotificationCenter.updateInterfaces,
                        org.telegram.messenger.MessagesController.UPDATE_MASK_STATUS | org.telegram.messenger.MessagesController.UPDATE_MASK_ALL
                );
                break;
            case ID_NAVIGATION:
                presentFragment(new LotusNavigationActivity());
                return;
            case ID_GESTURES:
                presentFragment(new LotusChatsActivity());
                return;
            case ID_OPEN_CHAT_SETTINGS:
                presentFragment(new ThemeActivity(ThemeActivity.THEME_TYPE_BASIC));
                return;
            case ID_QUICK_MENU_DOCK:
                SharedSettings.quickMenuDock.toggle();
                break;
            case ID_QUICK_MENU_REPLY:
                SharedSettings.quickMenuReply.toggle();
                break;
            case ID_QUICK_MENU_COPY:
                SharedSettings.quickMenuCopy.toggle();
                break;
            case ID_QUICK_MENU_FORWARD:
                SharedSettings.quickMenuForward.toggle();
                break;
            case ID_QUICK_MENU_EDIT:
                SharedSettings.quickMenuEdit.toggle();
                break;
            case ID_QUICK_MENU_DELETE:
                SharedSettings.quickMenuDelete.toggle();
                break;
            case ID_QUICK_MENU_TRANSLATE:
                SharedSettings.quickMenuTranslate.toggle();
                break;
            case ID_QUICK_MENU_KEEP_ORIGINAL:
                SharedSettings.quickMenuKeepInMenu.toggle();
                break;
            case ID_BACKGROUND_SERVICE:
                LotusGeneralActivity.toggleBackgroundService();
                break;
            case ID_BACKGROUND_KAOMOJI:
                LotusGeneralActivity.showKaomojiPicker(this, refresh);
                return;
            case ID_BACKGROUND_CUSTOM_TEXT:
                LotusGeneralActivity.showCustomBgTextDialog(this, refresh);
                return;
            case ID_LOCAL_PREMIUM:
                SharedSettings.localPremium.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_DISABLE_ADS:
                SharedSettings.disableAds.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_GHOST_STATUS_DIALOGS:
                SharedSettings.ghostStatusInDialogs.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusGhostUpdated);
                break;
            case ID_CHAT_LIST_LAST_SEEN_DOT:
                SharedSettings.chatListLastSeenDot.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_STORIES:
                SharedSettings.hideStories.toggle();
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.storiesUpdated);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_FORCE_SNOW:
                SharedSettings.forceSnow.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_ATMOSPHERE_STYLE:
                showAtmospherePicker();
                return;
            case ID_CUSTOM_FONT:
                showCustomFontPicker();
                return;
            case ID_ICON_PACKS:
                presentFragment(new LotusIconPacksActivity());
                return;
            case ID_WHISPER_KEY:
                org.telegram.utils.lotus.LotusWhisperHelper.promptApiKey(this, refresh);
                return;
            case ID_TRANSLATOR:
                presentFragment(new LotusTranslatorActivity());
                return;
            case ID_HIDE_AB_STATUS:
                SharedSettings.hideActionBarStatus.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_FAB:
                SharedSettings.hideFab.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_ALL_CHATS:
                SharedSettings.hideAllChatsTab.toggle();
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.dialogFiltersUpdated);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_CUSTOM_TITLE_TEXT:
                showCustomTitleDialog(refresh);
                return;
            default:
                return;
        }
        refresh.run();
    }

    private String getAtmosphereSummary() {
        String[] names = {
                getString(R.string.LotusAtmoSnow),
                getString(R.string.LotusAtmoLotus),
                getString(R.string.LotusAtmoLeaves),
                getString(R.string.LotusAtmoRain),
                getString(R.string.LotusAtmoStars)
        };
        int eff = Math.max(0, Math.min(names.length - 1, SharedSettings.lotusAtmosphereEffect.get()));
        int inten = SharedSettings.lotusSnowIntensity.get();
        String intenLabel = inten == 0 ? "1/3" : (inten == 2 ? "3/3" : "2/3");
        return names[eff] + " · " + intenLabel;
    }

    private void showAtmospherePicker() {
        CharSequence[] effects = {
                getString(R.string.LotusAtmoSnow),
                getString(R.string.LotusAtmoLotus),
                getString(R.string.LotusAtmoLeaves),
                getString(R.string.LotusAtmoRain),
                getString(R.string.LotusAtmoStars)
        };
        LotusSettingsActivity.showRadioChoiceDialog(this, getString(R.string.LotusAtmosphereStyleTitle), effects,
                Math.max(0, Math.min(effects.length - 1, SharedSettings.lotusAtmosphereEffect.get())),
                effIdx -> {
                    SharedSettings.lotusAtmosphereEffect.set(effIdx);
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                    CharSequence[] intensities = {
                            getString(R.string.LotusAtmoIntensityLight),
                            getString(R.string.LotusAtmoIntensityMedium),
                            getString(R.string.LotusAtmoIntensityHeavy)
                    };
                    LotusSettingsActivity.showRadioChoiceDialog(this, getString(R.string.LotusAtmoIntensityTitle), intensities,
                            Math.max(0, Math.min(2, SharedSettings.lotusSnowIntensity.get())),
                            intIdx -> {
                                SharedSettings.lotusSnowIntensity.set(intIdx);
                                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                                if (listView != null && listView.adapter != null) {
                                    listView.adapter.update(true);
                                }
                            });
                });
    }

    private void showLotusThemePresetsDialog() {
        if (getParentActivity() == null) return;
        final String[] names = {
                "🌸 AMOLED Pink Lotus (Тёмная · Розовый)",
                "🌌 Midnight Glass (Тёмная · Индиго)",
                "⚡ Cyber Violet (Тёмная · Неон-фиолет)",
                "🌿 Emerald Matrix (Тёмная · Изумруд)",
                "🌅 Sunset Amber (Тёмная · Янтарь)",
                "🌷 Sakura Light (Светлая · Сакура)"
        };
        final String[] baseThemes = {"Night", "Night", "Night", "Night", "Night", "Blue"};
        final int[] accents = {0xFFF472B6, 0xFF6366F1, 0xFFA855F7, 0xFF10B981, 0xFFF59E0B, 0xFFEC4899};
        final int[] bubbleRadii = {18, 16, 14, 16, 18, 18};
        final int[] avatarCorners = {28, 24, 20, 24, 28, 28};

        int curAccent = SharedSettings.lotusAccentColor.get();
        int curSel = -1;
        for (int i = 0; i < accents.length; i++) {
            if (accents[i] == curAccent) {
                curSel = i;
                break;
            }
        }
        LotusSettingsActivity.showRadioChoiceDialog(this, "Пресеты тем LotusGram", names, curSel, idx -> {
            if (idx < 0 || idx >= names.length) return;
            try {
                Theme.ThemeInfo ti = Theme.getTheme(baseThemes[idx]);
                if (ti != null) {
                    Theme.applyTheme(ti, false);
                    Theme.saveCurrentTheme(ti, false, false, false);
                }
            } catch (Throwable ignore) {
            }
            SharedSettings.lotusAccentColor.set(accents[idx]);
            SharedSettings.setBubbleRadius(bubbleRadii[idx]);
            SharedSettings.avatarCorners.set(avatarCorners[idx]);
            if (bubbleRadiusSliderView != null) bubbleRadiusSliderView.invalidate();
            if (avatarCornersSliderView != null) avatarCornersSliderView.invalidate();
            if (stickerPreviewView != null) stickerPreviewView.invalidate();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            if (getParentLayout() != null) {
                getParentLayout().rebuildAllFragmentViews(false, false);
            }
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
            org.telegram.ui.Components.BulletinFactory.of(this)
                    .createSimpleBulletin(R.raw.contact_check, names[idx])
                    .show();
        });
    }

    private String getCustomFontLabel(String key) {
        if ("system".equals(key)) return getString(R.string.LotusFontSystem);
        if ("mono".equals(key)) return getString(R.string.LotusFontMono);
        if ("serif".equals(key)) return getString(R.string.LotusFontSerif);
        if ("condensed".equals(key)) return "Sans Condensed";
        if ("light".equals(key)) return "Sans Light";
        if ("casual".equals(key)) return "Casual / Rounded";
        if (TextUtils.isEmpty(key) || "default".equals(key)) return getString(R.string.LotusFontDefault);
        return key;
    }

    private void showCustomFontPicker() {
        ArrayList<String> keys = new ArrayList<>();
        ArrayList<CharSequence> labels = new ArrayList<>();
        keys.add("default"); labels.add(getString(R.string.LotusFontDefault));
        keys.add("system"); labels.add(getString(R.string.LotusFontSystem));
        keys.add("mono"); labels.add(getString(R.string.LotusFontMono));
        keys.add("serif"); labels.add(getString(R.string.LotusFontSerif));
        keys.add("condensed"); labels.add("Sans Condensed");
        keys.add("light"); labels.add("Sans Light");
        keys.add("casual"); labels.add("Casual / Rounded");

        try {
            java.io.File fontsDir = org.telegram.messenger.ApplicationLoader.applicationContext.getExternalFilesDir("fonts");
            if (fontsDir != null) {
                if (!fontsDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    fontsDir.mkdirs();
                }
                java.io.File[] files = fontsDir.listFiles();
                if (files != null) {
                    for (java.io.File f : files) {
                        if (f != null && f.isFile()) {
                            String ln = f.getName().toLowerCase(java.util.Locale.US);
                            if (ln.endsWith(".ttf") || ln.endsWith(".otf")) {
                                keys.add(f.getName());
                                labels.add(f.getName());
                            }
                        }
                    }
                }
            }
            java.io.File docsFonts = new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS), "LotusGram/Fonts");
            if (docsFonts.isDirectory() && docsFonts.canRead()) {
                java.io.File[] files = docsFonts.listFiles();
                if (files != null) {
                    for (java.io.File f : files) {
                        if (f != null && f.isFile()) {
                            String ln = f.getName().toLowerCase(java.util.Locale.US);
                            if ((ln.endsWith(".ttf") || ln.endsWith(".otf")) && !keys.contains(f.getName())) {
                                keys.add(f.getName());
                                labels.add(f.getName());
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignore) {
        }

        String cur = SharedSettings.lotusCustomFont.get();
        int sel = Math.max(0, keys.indexOf(cur));
        LotusSettingsActivity.showRadioChoiceDialog(this, getString(R.string.LotusCustomFontTitle),
                labels.toArray(new CharSequence[0]), sel, idx -> {
                    if (idx >= 0 && idx < keys.size()) {
                        SharedSettings.lotusCustomFont.set(keys.get(idx));
                        AndroidUtilities.clearLotusTypefaceCache();
                        if (getParentActivity() != null && getParentActivity().getWindow() != null) {
                            AndroidUtilities.applyLotusFontToViewTree(getParentActivity().getWindow().getDecorView());
                        }
                        if (getParentLayout() != null) {
                            getParentLayout().rebuildAllFragmentViews(false, false);
                        }
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                        }
                        org.telegram.ui.Components.BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusFontApplied)).show();
                    }
                });
    }

    private void showCustomTitleDialog(Runnable onUpdated) {
        Context context = getParentActivity();
        if (context == null) return;
        Theme.ResourcesProvider resourcesProvider = getResourceProvider();
        org.telegram.ui.Components.AlertsCreator.ThemedCursorEditText editText = new org.telegram.ui.Components.AlertsCreator.ThemedCursorEditText(context);
        editText.setBackground(null);
        org.telegram.ui.ActionBar.ThemeBind.lineColors(editText, Theme.key_dialogInputField, Theme.key_dialogInputFieldActivated, Theme.key_text_RedBold);
        editText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 16);
        org.telegram.ui.ActionBar.ThemeBind.textColor(editText, Theme.key_dialogTextBlack);
        org.telegram.ui.ActionBar.ThemeBind.hintTextColor(editText, Theme.key_dialogTextHint);
        editText.setHint(getString(R.string.LotusCustomTitleHint));
        editText.setMaxLines(1);
        editText.setSingleLine(true);
        editText.setGravity(android.view.Gravity.LEFT | android.view.Gravity.CENTER_VERTICAL);
        editText.setCursorColorKey(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        editText.setCursorSize(dp(20));
        editText.setCursorWidth(1.5f);
        String existing = SharedSettings.customTitleText.get();
        if (!TextUtils.isEmpty(existing)) {
            editText.setText(existing);
            editText.setSelection(existing.length());
        }
        android.widget.LinearLayout layout = new android.widget.LinearLayout(context);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.addView(editText, org.telegram.ui.Components.LayoutHelper.createLinear(org.telegram.ui.Components.LayoutHelper.MATCH_PARENT, 36, android.view.Gravity.TOP | android.view.Gravity.LEFT, 24, 12, 24, 4));
        org.telegram.ui.ActionBar.AlertDialog.Builder builder = new org.telegram.ui.ActionBar.AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.LotusTitleTextMode));
        builder.setView(layout);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.Save), (dialog, which) -> {
            SharedSettings.customTitleText.set(editText.getText() != null ? editText.getText().toString().trim() : "");
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            if (onUpdated != null) onUpdated.run();
        });
        showDialog(builder.create());
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private void refreshAllThemeViews() {
        if (fragmentView != null) {
            fragmentView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider()));
        }
        if (actionBar != null) {
            actionBar.updateColors();
        }
        if (themesHorizontalListCell != null && listView != null) {
            themesHorizontalListCell.notifyDataSetChanged(listView.getMeasuredWidth());
            themesHorizontalListCell.invalidate();
        }
        if (deletedPreviewView != null) deletedPreviewView.invalidate();
        if (deletedSwatchesView != null) deletedSwatchesView.invalidate();
        if (accentSwatchesView != null) accentSwatchesView.invalidate();
        if (bubbleRadiusSliderView != null) bubbleRadiusSliderView.invalidate();
        if (avatarCornersSliderView != null) avatarCornersSliderView.invalidate();
        if (stickerSizeSliderView != null) stickerSizeSliderView.invalidate();
        if (stickerPreviewView != null) stickerPreviewView.invalidate();
        if (stickerShapeSelectorView != null) stickerShapeSelectorView.invalidate();
        if (listView != null) {
            listView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider()));
            for (int i = 0, n = listView.getChildCount(); i < n; i++) {
                View child = listView.getChildAt(i);
                if (child instanceof Theme.Colorable) {
                    ((Theme.Colorable) child).updateColors();
                } else if (child != null) {
                    child.invalidate();
                }
            }
            if (listView.adapter != null) {
                listView.adapter.notifyDataSetChanged();
            }
            listView.invalidateViews();
            listView.invalidate();
        }
    }

    @Override
    public void onThemeColorsChanged() {
        super.onThemeColorsChanged();
        refreshAllThemeViews();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.themeListUpdated || id == NotificationCenter.didSetNewTheme) {
            refreshThemeLists();
            refreshAllThemeViews();
        }
    }

    private class DeletedMessagePreviewView extends View implements Theme.Colorable {
        @Override
        public void updateColors() {
            invalidate();
        }
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint avatarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint timePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint initialPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bgRect = new RectF();
        private final RectF bubbleRect = new RectF();

        DeletedMessagePreviewView(Context context) {
            super(context);
            namePaint.setTypeface(AndroidUtilities.bold());
            namePaint.setTextSize(dp(13));
            bodyPaint.setTextSize(dp(14));
            timePaint.setTextSize(dp(11));
            initialPaint.setTypeface(AndroidUtilities.bold());
            initialPaint.setTextSize(dp(15));
            initialPaint.setColor(Color.WHITE);
            initialPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            int wall = Theme.getColor(Theme.key_chat_wallpaper, getResourceProvider());
            if (wall == 0) {
                wall = Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider());
            }
            int wallDarker = ColorUtils.blendARGB(wall, Color.BLACK, 0.14f);
            bgPaint.setShader(new LinearGradient(0, 0, w, h, wall, wallDarker, Shader.TileMode.CLAMP));
            bgRect.set(dp(12), dp(8), w - dp(12), h - dp(8));
            canvas.drawRoundRect(bgRect, dp(14), dp(14), bgPaint);

            float avatarCx = bgRect.left + dp(28);
            float avatarCy = bgRect.bottom - dp(26);
            avatarPaint.setColor(Theme.getColor(Theme.key_avatar_nameInMessageBlue, getResourceProvider()));
            canvas.drawCircle(avatarCx, avatarCy, dp(16), avatarPaint);

            String senderName = "LotusGram";
            TLRPC.User self = UserConfig.getInstance(currentAccount).getCurrentUser();
            if (self != null && !TextUtils.isEmpty(UserObject.getUserName(self))) {
                senderName = UserObject.getUserName(self);
            }
            String initial = senderName.substring(0, 1).toUpperCase();
            canvas.drawText(initial, avatarCx, avatarCy + dp(5), initialPaint);

            int markColor = SharedSettings.deletedMarkColor.get();
            float bubbleAlpha = SharedSettings.translucentDeleted.get() ? 0.58f : 1.0f;
            int inBubbleColor = Theme.getColor(Theme.key_chat_inBubble, getResourceProvider());
            bubblePaint.setColor(ColorUtils.setAlphaComponent(inBubbleColor, Math.round(Color.alpha(inBubbleColor) * bubbleAlpha)));

            float bubbleLeft = avatarCx + dp(24);
            float bubbleRight = bgRect.right - dp(20);
            float rad = dp(Math.max(4, SharedSettings.getBubbleRadius()));
            bubbleRect.set(bubbleLeft, bgRect.top + dp(12), bubbleRight, bgRect.bottom - dp(12));
            canvas.drawRoundRect(bubbleRect, rad, rad, bubblePaint);

            namePaint.setColor(ColorUtils.setAlphaComponent(
                    Theme.getColor(Theme.key_avatar_nameInMessageBlue, getResourceProvider()),
                    Math.round(255 * (SharedSettings.translucentDeleted.get() ? 0.78f : 1f))));
            canvas.drawText(TextUtils.ellipsize(senderName, namePaint, bubbleRect.width() - dp(28), TextUtils.TruncateAt.END).toString(),
                    bubbleRect.left + dp(12), bubbleRect.top + dp(21), namePaint);

            int textColor = Theme.getColor(Theme.key_chat_messageTextIn, getResourceProvider());
            bodyPaint.setColor(ColorUtils.setAlphaComponent(textColor, Math.round(255 * (SharedSettings.translucentDeleted.get() ? 0.72f : 1f))));
            float bodyWidth = Math.max(dp(80), bubbleRect.width() - dp(24));
            StaticLayout bodyLayout = StaticLayout.Builder.obtain(
                    getString(R.string.LotusDeletedPreviewSample), 0, getString(R.string.LotusDeletedPreviewSample).length(), bodyPaint, (int) bodyWidth)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .build();
            canvas.save();
            canvas.translate(bubbleRect.left + dp(12), bubbleRect.top + dp(27));
            bodyLayout.draw(canvas);
            canvas.restore();

            String timeStr = SharedSettings.formatTimeWithSeconds.get() ? "00:48:13" : "00:48";
            timePaint.setColor(Theme.getColor(Theme.key_chat_inTimeText, getResourceProvider()));
            float timeW = timePaint.measureText(timeStr);
            float timeX = bubbleRect.right - dp(12) - timeW;
            float timeY = bubbleRect.bottom - dp(10);
            canvas.drawText(timeStr, timeX, timeY, timePaint);

            SharedSettings.DeletedMarkStyle style = SharedSettings.deletedMarkStyle.get();
            if (style == SharedSettings.DeletedMarkStyle.TEXT) {
                timePaint.setColor(markColor);
                String markText = getString(R.string.LotusDeletedTextMark);
                float mw = timePaint.measureText(markText);
                canvas.drawText(markText, timeX - mw - dp(5), timeY, timePaint);
            } else {
                int resId = R.drawable.ic_lotus_deleted_trash;
                if (style == SharedSettings.DeletedMarkStyle.GHOST) {
                    resId = R.drawable.ic_lotus_ghost;
                } else if (style == SharedSettings.DeletedMarkStyle.LOTUS) {
                    resId = R.drawable.ic_lotus_bg_notif;
                }
                Drawable d = ContextCompat.getDrawable(getContext(), resId);
                if (d != null) {
                    d = d.mutate();
                    d.setColorFilter(new PorterDuffColorFilter(markColor, PorterDuff.Mode.SRC_IN));
                    int size = dp(13);
                    int left = (int) (timeX - size - dp(4));
                    int top = (int) (timeY - size + dp(2));
                    d.setBounds(left, top, left + size, top + size);
                    d.draw(canvas);
                }
            }
        }
    }

    private class BubbleRadiusSliderView extends View implements Theme.Colorable {
        @Override
        public void updateColors() {
            invalidate();
        }
        private static final int MIN_VAL = 4;
        private static final int MAX_VAL = 22;

        private final TextPaint headerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final org.telegram.messenger.Utilities.Callback<Integer> onChanged;
        private int currentValue;
        private boolean dragging;

        BubbleRadiusSliderView(Context context, org.telegram.messenger.Utilities.Callback<Integer> onChanged) {
            super(context);
            this.onChanged = onChanged;
            this.currentValue = Math.max(MIN_VAL, Math.min(MAX_VAL, SharedSettings.getBubbleRadius()));
            headerPaint.setTextSize(dp(14.5f));
            headerPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextSize(dp(12f));
            badgeTextPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(dp(12f));
            setClickable(true);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(82);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            if (w <= 0) return;

            int accent = LotusSettingsUI.resolveAccent(getResourceProvider());
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider());
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider());
            float padX = dp(18);

            String title = getString(R.string.LotusBubbleRadius);
            headerPaint.setColor(accent);
            canvas.drawText(title, padX, dp(22), headerPaint);

            float titleW = headerPaint.measureText(title);
            String valStr = currentValue + " dp";
            float pillW = Math.max(dp(42), badgeTextPaint.measureText(valStr) + dp(14));
            float pillLeft = padX + titleW + dp(8);
            rect.set(pillLeft, dp(8), pillLeft + pillW, dp(26));
            badgeBgPaint.setColor(ColorUtils.setAlphaComponent(accent, 30));
            canvas.drawRoundRect(rect, dp(6), dp(6), badgeBgPaint);
            badgeTextPaint.setColor(accent);
            Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
            canvas.drawText(valStr, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, badgeTextPaint);

            labelPaint.setColor(grayColor);
            labelPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(MIN_VAL + " dp", padX, dp(45), labelPaint);
            labelPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(MAX_VAL + " dp", w - padX, dp(45), labelPaint);

            float trackLeft = padX;
            float trackRight = w - padX;
            float trackCy = dp(64);
            float trackH = dp(4.5f);
            float progress = (currentValue - MIN_VAL) / (float) (MAX_VAL - MIN_VAL);
            float thumbX = trackLeft + progress * (trackRight - trackLeft);

            trackBgPaint.setColor(ColorUtils.setAlphaComponent(grayColor, 55));
            rect.set(trackLeft, trackCy - trackH / 2f, trackRight, trackCy + trackH / 2f);
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackBgPaint);

            trackActivePaint.setColor(textColor);
            rect.set(trackLeft, trackCy - trackH / 2f, Math.max(trackLeft, thumbX - dp(4)), trackCy + trackH / 2f);
            if (rect.width() > 0) {
                canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackActivePaint);
            }

            thumbPaint.setColor(textColor);
            float thumbW = dp(dragging ? 5.5f : 4f);
            float thumbH = dp(dragging ? 20f : 17f);
            rect.set(thumbX - thumbW / 2f, trackCy - thumbH / 2f, thumbX + thumbW / 2f, trackCy + thumbH / 2f);
            canvas.drawRoundRect(rect, thumbW / 2f, thumbW / 2f, thumbPaint);
        }

        private void updateFromX(float x, boolean notifyNow) {
            float padX = dp(18);
            float usable = Math.max(1f, getWidth() - padX * 2f);
            float t = Math.max(0f, Math.min(1f, (x - padX) / usable));
            int nextVal = MIN_VAL + Math.round(t * (MAX_VAL - MIN_VAL));
            if (nextVal != currentValue) {
                currentValue = nextVal;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                SharedSettings.setBubbleRadius(currentValue);
                if (deletedPreviewView != null) {
                    deletedPreviewView.invalidate();
                }
                if (stickerPreviewView != null) {
                    stickerPreviewView.invalidate();
                }
                invalidate();
            }
            if (notifyNow && onChanged != null) {
                onChanged.run(currentValue);
            }
        }

        private float downX, downY;
        private boolean touchRejected;

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                touchRejected = false;
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (touchRejected) {
                    return false;
                }
                if (!dragging) {
                    float dx = Math.abs(event.getX() - downX);
                    float dy = Math.abs(event.getY() - downY);
                    if (dy > AndroidUtilities.touchSlop && dy > dx) {
                        touchRejected = true;
                        return false;
                    }
                    if (dx > AndroidUtilities.touchSlop && dx > dy * 1.1f) {
                        dragging = true;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                }
                if (dragging) {
                    updateFromX(event.getX(), false);
                    return true;
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                if (dragging) {
                    dragging = false;
                    updateFromX(event.getX(), true);
                    invalidate();
                    return true;
                } else if (action == MotionEvent.ACTION_UP && !touchRejected) {
                    float dx = Math.abs(event.getX() - downX);
                    float dy = Math.abs(event.getY() - downY);
                    if (dx < AndroidUtilities.touchSlop && dy < AndroidUtilities.touchSlop) {
                        updateFromX(event.getX(), true);
                        invalidate();
                        return true;
                    }
                }
                touchRejected = false;
            }
            return super.onTouchEvent(event);
        }
    }

    private class StickerSizeSliderView extends View implements Theme.Colorable {
        @Override
        public void updateColors() {
            invalidate();
        }
        private static final int MIN_VAL = 4;
        private static final int MAX_VAL = 20;

        private final TextPaint headerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final org.telegram.messenger.Utilities.Callback<Integer> onChanged;
        private int currentValue;
        private boolean dragging;

        StickerSizeSliderView(Context context, org.telegram.messenger.Utilities.Callback<Integer> onChanged) {
            super(context);
            this.onChanged = onChanged;
            this.currentValue = Math.max(MIN_VAL, Math.min(MAX_VAL, SharedSettings.stickerSize.get()));
            headerPaint.setTextSize(dp(14.5f));
            headerPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextSize(dp(12f));
            badgeTextPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(dp(12f));
            setClickable(true);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(82);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            if (w <= 0) return;

            int accent = LotusSettingsUI.resolveAccent(getResourceProvider());
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider());
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider());
            float padX = dp(18);

            String title = getString(R.string.LotusStickerSize);
            headerPaint.setColor(accent);
            canvas.drawText(title, padX, dp(22), headerPaint);

            float titleW = headerPaint.measureText(title);
            String valStr = String.valueOf(currentValue);
            float pillW = Math.max(dp(26), badgeTextPaint.measureText(valStr) + dp(12));
            float pillLeft = padX + titleW + dp(8);
            rect.set(pillLeft, dp(8), pillLeft + pillW, dp(26));
            badgeBgPaint.setColor(ColorUtils.setAlphaComponent(accent, 30));
            canvas.drawRoundRect(rect, dp(6), dp(6), badgeBgPaint);
            badgeTextPaint.setColor(accent);
            Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
            canvas.drawText(valStr, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, badgeTextPaint);

            labelPaint.setColor(grayColor);
            labelPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(getString(R.string.LotusStickerSizeSmall), padX, dp(45), labelPaint);
            labelPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(getString(R.string.LotusStickerSizeLarge), w - padX, dp(45), labelPaint);

            float trackLeft = padX;
            float trackRight = w - padX;
            float trackCy = dp(64);
            float trackH = dp(4.5f);
            float progress = (currentValue - MIN_VAL) / (float) (MAX_VAL - MIN_VAL);
            float thumbX = trackLeft + progress * (trackRight - trackLeft);

            trackBgPaint.setColor(ColorUtils.setAlphaComponent(grayColor, 55));
            rect.set(trackLeft, trackCy - trackH / 2f, trackRight, trackCy + trackH / 2f);
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackBgPaint);

            trackActivePaint.setColor(textColor);
            rect.set(trackLeft, trackCy - trackH / 2f, Math.max(trackLeft, thumbX - dp(4)), trackCy + trackH / 2f);
            if (rect.width() > 0) {
                canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackActivePaint);
            }

            thumbPaint.setColor(textColor);
            float thumbW = dp(dragging ? 5.5f : 4f);
            float thumbH = dp(dragging ? 20f : 17f);
            rect.set(thumbX - thumbW / 2f, trackCy - thumbH / 2f, thumbX + thumbW / 2f, trackCy + thumbH / 2f);
            canvas.drawRoundRect(rect, thumbW / 2f, thumbW / 2f, thumbPaint);
        }

        private void updateFromX(float x, boolean notifyNow) {
            float padX = dp(18);
            float usable = Math.max(1f, getWidth() - padX * 2f);
            float t = Math.max(0f, Math.min(1f, (x - padX) / usable));
            int nextVal = MIN_VAL + Math.round(t * (MAX_VAL - MIN_VAL));
            if (nextVal != currentValue) {
                currentValue = nextVal;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                SharedSettings.stickerSize.set(currentValue);
                if (stickerPreviewView != null) {
                    stickerPreviewView.invalidate();
                }
                invalidate();
            }
            if (notifyNow && onChanged != null) {
                onChanged.run(currentValue);
            }
        }

        private float downX, downY;
        private boolean touchRejected;

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                touchRejected = false;
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (touchRejected) {
                    return false;
                }
                if (!dragging) {
                    float dx = Math.abs(event.getX() - downX);
                    float dy = Math.abs(event.getY() - downY);
                    if (dy > AndroidUtilities.touchSlop && dy > dx) {
                        touchRejected = true;
                        return false;
                    }
                    if (dx > AndroidUtilities.touchSlop && dx > dy * 1.1f) {
                        dragging = true;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                }
                if (dragging) {
                    updateFromX(event.getX(), false);
                    return true;
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                if (dragging) {
                    dragging = false;
                    updateFromX(event.getX(), true);
                    invalidate();
                    return true;
                } else if (action == MotionEvent.ACTION_UP && !touchRejected) {
                    float dx = Math.abs(event.getX() - downX);
                    float dy = Math.abs(event.getY() - downY);
                    if (dx < AndroidUtilities.touchSlop && dy < AndroidUtilities.touchSlop) {
                        updateFromX(event.getX(), true);
                        invalidate();
                        return true;
                    }
                }
                touchRejected = false;
            }
            return super.onTouchEvent(event);
        }
    }

    private class StickerPreviewView extends View implements Theme.Colorable {
        @Override
        public void updateColors() {
            invalidate();
        }
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint replyBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint timeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint subPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint timePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bgRect = new RectF();
        private final RectF rect = new RectF();
        private final Rect srcRect = new Rect();
        private final Path clipPath = new Path();
        private final float[] radii = new float[8];
        private Bitmap stickerBitmap;

        StickerPreviewView(Context context) {
            super(context);
            namePaint.setTextSize(dp(13f));
            namePaint.setTypeface(AndroidUtilities.bold());
            textPaint.setTextSize(dp(14f));
            subPaint.setTextSize(dp(12.5f));
            timePaint.setTextSize(dp(10.5f));
            try {
                stickerBitmap = BitmapFactory.decodeResource(context.getResources(), R.drawable.lotus_sticker_preview);
            } catch (Throwable ignore) {
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(278);
            setMeasuredDimension(w, h);
        }

        private void fillShapeRadii(SharedSettings.StickerShape shape, boolean out) {
            if (shape == SharedSettings.StickerShape.ROUNDED) {
                float r = dp(14);
                for (int i = 0; i < 8; i++) radii[i] = r;
            } else if (shape == SharedSettings.StickerShape.MESSAGE) {
                float br = dp(Math.max(10, SharedSettings.getBubbleRadius()));
                float tail = dp(Math.min(6, Math.max(3, SharedSettings.getBubbleRadius() / 3)));
                radii[0] = radii[1] = br;
                radii[2] = radii[3] = br;
                radii[4] = radii[5] = out ? tail : br;
                radii[6] = radii[7] = out ? br : tail;
            } else {
                for (int i = 0; i < 8; i++) radii[i] = 0f;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            boolean dark = Theme.isCurrentThemeDark();
            boolean showSeconds = SharedSettings.formatTimeWithSeconds.get();
            int accent = LotusSettingsUI.resolveAccent(getResourceProvider());
            int inBubble = Theme.getColor(Theme.key_chat_inBubble, getResourceProvider());
            int textColor = Theme.getColor(Theme.key_chat_messageTextIn, getResourceProvider());
            int subColor = Theme.getColor(Theme.key_chat_inTimeText, getResourceProvider());

            bgRect.set(dp(14), dp(4), w - dp(14), h - dp(6));
            bgPaint.setShader(new LinearGradient(
                    bgRect.left, bgRect.top, bgRect.right, bgRect.bottom,
                    dark ? 0xFF10131A : 0xFFE9F0FA,
                    dark ? 0xFF171322 : 0xFFF4ECFA,
                    Shader.TileMode.CLAMP));
            canvas.drawRoundRect(bgRect, dp(16), dp(16), bgPaint);

            // Compute bottom-left incoming reply bubble geometry first so sticker never overlaps it
            String replyAuthor = "Fraykiee";
            String replyLabel = "Стикер";
            String replyBody = "ЭТО ЧТО ЗА ОСЁЛ АХХАХАХАХА";
            String replyTime = showSeconds ? "20:29:05" : "20:29";
            float bodyW = textPaint.measureText(replyBody);
            float rTimeW = timePaint.measureText(replyTime);
            float maxBubbleW = bgRect.width() - dp(24);
            boolean singleLineReply = (bodyW + rTimeW + dp(32)) <= maxBubbleW;
            float bubbleW = singleLineReply
                    ? Math.max(dp(190), bodyW + rTimeW + dp(32))
                    : maxBubbleW;
            StaticLayout replyBodyLayout = null;
            float bubbleH;
            if (singleLineReply) {
                bubbleH = dp(74);
            } else {
                int layoutW = Math.max(dp(100), (int) (bubbleW - dp(22)));
                textPaint.setColor(textColor);
                replyBodyLayout = StaticLayout.Builder.obtain(replyBody, 0, replyBody.length(), textPaint, layoutW)
                        .setMaxLines(2)
                        .setEllipsize(TextUtils.TruncateAt.END)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .build();
                bubbleH = dp(52) + replyBodyLayout.getHeight() + dp(18);
            }
            float bubbleBottom = bgRect.bottom - dp(10);
            float bubbleTop = bubbleBottom - bubbleH;

            // 1. Outgoing sticker on right (dynamically scaled + bounded inside card above reply bubble)
            float availStickerH = Math.max(dp(64), bubbleTop - (bgRect.top + dp(12)) - dp(12));
            float maxSticker = Math.min(dp(134), Math.min((bgRect.width() - dp(28)) * 0.46f, availStickerH));
            float minSticker = Math.min(dp(56), maxSticker);
            float sizeFraction = Math.max(0f, Math.min(1f, (SharedSettings.stickerSize.get() - 4f) / 16f));
            float stickerSize = minSticker + sizeFraction * Math.max(0f, maxSticker - minSticker);
            float stickerRight = bgRect.right - dp(14);
            float stickerLeft = stickerRight - stickerSize;
            float stickerTop = bgRect.top + dp(12);
            float stickerBottom = stickerTop + stickerSize;

            SharedSettings.StickerShape shape = SharedSettings.stickerShape.get();
            fillShapeRadii(shape, true);
            rect.set(stickerLeft, stickerTop, stickerRight, stickerBottom);

            if (stickerBitmap != null && !stickerBitmap.isRecycled()) {
                canvas.save();
                clipPath.reset();
                clipPath.addRoundRect(rect, radii, Path.Direction.CW);
                canvas.clipPath(clipPath);
                int bw = stickerBitmap.getWidth();
                int bh = stickerBitmap.getHeight();
                int side = Math.min(bw, bh);
                int sx = (bw - side) / 2;
                int sy = (bh - side) / 2;
                srcRect.set(sx, sy, sx + side, sy + side);
                canvas.drawBitmap(stickerBitmap, srcRect, rect, bmpPaint);
                canvas.restore();
            } else {
                bubblePaint.setColor(ColorUtils.setAlphaComponent(accent, 90));
                canvas.drawRoundRect(rect, dp(12), dp(12), bubblePaint);
            }

            // Sticker timestamp pill
            String stTime = showSeconds ? "20:28:14 ✓✓" : "20:28 ✓✓";
            float stTimeW = timePaint.measureText(stTime);
            float pillW = Math.min(stickerSize - dp(8), stTimeW + dp(10));
            float pillH = dp(17);
            RectF timePill = new RectF(stickerRight - pillW - dp(5), stickerBottom - pillH - dp(5), stickerRight - dp(5), stickerBottom - dp(5));
            timeBgPaint.setColor(0x99000000);
            canvas.drawRoundRect(timePill, pillH / 2f, pillH / 2f, timeBgPaint);
            timePaint.setColor(0xFFFFFFFF);
            Paint.FontMetrics tfm = timePaint.getFontMetrics();
            canvas.drawText(TextUtils.ellipsize(stTime, timePaint, pillW - dp(6), TextUtils.TruncateAt.END).toString(),
                    timePill.left + dp(5), timePill.centerY() - (tfm.ascent + tfm.descent) / 2f, timePaint);

            // 2. Top-left reply snippet card (awo) with clean multi-line wrapping
            String topName = "awo";
            String topMsg = "когда новая бетка лотуса?";
            float topCardMaxW = Math.max(dp(96), stickerLeft - bgRect.left - dp(24));
            float topTextMaxW = Math.max(dp(64), topCardMaxW - dp(18));
            subPaint.setColor(textColor);
            StaticLayout topMsgLayout = StaticLayout.Builder.obtain(topMsg, 0, topMsg.length(), subPaint, (int) topTextMaxW)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .build();
            float maxLineW = namePaint.measureText(topName);
            for (int i = 0; i < topMsgLayout.getLineCount(); i++) {
                maxLineW = Math.max(maxLineW, topMsgLayout.getLineWidth(i));
            }
            float topCardW = Math.min(topCardMaxW, maxLineW + dp(20));
            float topCardH = dp(24) + topMsgLayout.getHeight() + dp(10);
            RectF topCard = new RectF(bgRect.left + dp(12), bgRect.top + dp(14), bgRect.left + dp(12) + topCardW, bgRect.top + dp(14) + topCardH);
            replyBgPaint.setColor(ColorUtils.setAlphaComponent(inBubble, dark ? 225 : 240));
            canvas.drawRoundRect(topCard, dp(8), dp(8), replyBgPaint);
            barPaint.setColor(dark ? 0xFFFFFFFF : accent);
            canvas.drawRoundRect(new RectF(topCard.left, topCard.top, topCard.left + dp(3), topCard.bottom), dp(2), dp(2), barPaint);
            namePaint.setColor(dark ? 0xFFFFFFFF : accent);
            canvas.drawText(TextUtils.ellipsize(topName, namePaint, topCard.width() - dp(14), TextUtils.TruncateAt.END).toString(),
                    topCard.left + dp(9), topCard.top + dp(18), namePaint);
            canvas.save();
            canvas.translate(topCard.left + dp(9), topCard.top + dp(23));
            topMsgLayout.draw(canvas);
            canvas.restore();

            // 3. Bottom-left incoming reply bubble (Fraykiee replying to the sticker)
            RectF bRect = new RectF(bgRect.left + dp(12), bubbleTop, bgRect.left + dp(12) + bubbleW, bubbleBottom);
            bubblePaint.setColor(inBubble);
            float bRad = dp(Math.max(8, SharedSettings.getBubbleRadius()));
            canvas.drawRoundRect(bRect, bRad, bRad, bubblePaint);

            // Inner quote card inside Fraykiee's bubble
            RectF qRect = new RectF(bRect.left + dp(10), bRect.top + dp(8), bRect.right - dp(10), bRect.top + dp(44));
            replyBgPaint.setColor(ColorUtils.setAlphaComponent(accent, dark ? 34 : 26));
            canvas.drawRoundRect(qRect, dp(6), dp(6), replyBgPaint);
            barPaint.setColor(accent);
            canvas.drawRoundRect(new RectF(qRect.left, qRect.top, qRect.left + dp(3), qRect.bottom), dp(2), dp(2), barPaint);

            // Mini sticker thumb inside reply quote
            RectF thumbRect = new RectF(qRect.left + dp(7), qRect.top + dp(4), qRect.left + dp(35), qRect.bottom - dp(4));
            if (stickerBitmap != null && !stickerBitmap.isRecycled()) {
                canvas.save();
                clipPath.reset();
                clipPath.addRoundRect(thumbRect, dp(5), dp(5), Path.Direction.CW);
                canvas.clipPath(clipPath);
                int bw = stickerBitmap.getWidth();
                int bh = stickerBitmap.getHeight();
                int side = Math.min(bw, bh);
                srcRect.set((bw - side) / 2, (bh - side) / 2, (bw + side) / 2, (bh + side) / 2);
                canvas.drawBitmap(stickerBitmap, srcRect, thumbRect, bmpPaint);
                canvas.restore();
            }

            namePaint.setColor(accent);
            canvas.drawText(replyAuthor, thumbRect.right + dp(7), qRect.top + dp(16), namePaint);
            subPaint.setColor(subColor);
            canvas.drawText(replyLabel, thumbRect.right + dp(7), qRect.top + dp(31), subPaint);

            // Reply body text + timestamp
            textPaint.setColor(textColor);
            if (singleLineReply) {
                canvas.drawText(replyBody, bRect.left + dp(11), bRect.bottom - dp(11), textPaint);
            } else if (replyBodyLayout != null) {
                canvas.save();
                canvas.translate(bRect.left + dp(11), qRect.bottom + dp(6));
                replyBodyLayout.draw(canvas);
                canvas.restore();
            }
            timePaint.setColor(subColor);
            canvas.drawText(replyTime, bRect.right - dp(10) - rTimeW, bRect.bottom - dp(9), timePaint);
        }
    }

    private class StickerShapeSelectorView extends View implements Theme.Colorable {
        @Override
        public void updateColors() {
            invalidate();
        }
        private final Paint cardBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint innerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cardRect = new RectF();
        private final RectF innerRect = new RectF();
        private final Path shapePath = new Path();
        private final float[] shapeRadii = new float[8];
        private final org.telegram.messenger.Utilities.Callback<SharedSettings.StickerShape> onSelected;
        private SharedSettings.StickerShape selected;

        StickerShapeSelectorView(Context context, org.telegram.messenger.Utilities.Callback<SharedSettings.StickerShape> onSelected) {
            super(context);
            this.onSelected = onSelected;
            this.selected = SharedSettings.stickerShape.get();
            cardStrokePaint.setStyle(Paint.Style.STROKE);
            labelPaint.setTextSize(dp(12f));
            labelPaint.setTextAlign(Paint.Align.CENTER);
            setClickable(true);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(118);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            if (w <= 0) return;

            int accent = LotusSettingsUI.resolveAccent(getResourceProvider());
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider());
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider());
            boolean dark = Theme.isCurrentThemeDark();

            SharedSettings.StickerShape[] shapes = SharedSettings.StickerShape.values();
            String[] labels = {
                    getString(R.string.LotusStickerShapeDefault),
                    getString(R.string.LotusStickerShapeRounded),
                    getString(R.string.LotusStickerShapeMessage)
            };

            float padX = dp(16);
            float gap = dp(12);
            float cardW = (w - padX * 2f - gap * 2f) / 3f;
            float cardH = dp(76);
            float cardTop = dp(8);

            for (int i = 0; i < shapes.length; i++) {
                boolean isSel = shapes[i] == selected;
                float left = padX + i * (cardW + gap);
                cardRect.set(left, cardTop, left + cardW, cardTop + cardH);

                cardBgPaint.setColor(ColorUtils.setAlphaComponent(isSel ? accent : grayColor, isSel ? 22 : (dark ? 22 : 16)));
                canvas.drawRoundRect(cardRect, dp(14), dp(14), cardBgPaint);

                cardStrokePaint.setStrokeWidth(dp(isSel ? 2.1f : 1.1f));
                cardStrokePaint.setColor(isSel ? accent : ColorUtils.setAlphaComponent(grayColor, 75));
                canvas.drawRoundRect(cardRect, dp(14), dp(14), cardStrokePaint);

                float inset = dp(12);
                innerRect.set(cardRect.left + inset, cardRect.top + inset, cardRect.right - inset, cardRect.bottom - inset);
                innerPaint.setColor(ColorUtils.setAlphaComponent(isSel ? accent : grayColor, isSel ? 75 : 55));

                if (shapes[i] == SharedSettings.StickerShape.DEFAULT) {
                    canvas.drawRoundRect(innerRect, dp(2), dp(2), innerPaint);
                } else if (shapes[i] == SharedSettings.StickerShape.ROUNDED) {
                    canvas.drawRoundRect(innerRect, dp(10), dp(10), innerPaint);
                } else {
                    float br = dp(14);
                    float tail = dp(4);
                    shapeRadii[0] = shapeRadii[1] = br;
                    shapeRadii[2] = shapeRadii[3] = br;
                    shapeRadii[4] = shapeRadii[5] = tail;
                    shapeRadii[6] = shapeRadii[7] = br;
                    shapePath.reset();
                    shapePath.addRoundRect(innerRect, shapeRadii, Path.Direction.CW);
                    canvas.drawPath(shapePath, innerPaint);
                }

                labelPaint.setTypeface(isSel ? AndroidUtilities.bold() : android.graphics.Typeface.DEFAULT);
                labelPaint.setColor(isSel ? textColor : grayColor);
                canvas.drawText(
                        TextUtils.ellipsize(labels[i], labelPaint, cardW + dp(4), TextUtils.TruncateAt.END).toString(),
                        cardRect.centerX(),
                        cardRect.bottom + dp(20),
                        labelPaint
                );
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP && getWidth() > dp(32)) {
                float padX = dp(16);
                float usable = Math.max(1f, getWidth() - padX * 2f);
                int idx = Math.max(0, Math.min(2, (int) ((event.getX() - padX) / (usable / 3f))));
                SharedSettings.StickerShape next = SharedSettings.StickerShape.values()[idx];
                if (next != selected) {
                    selected = next;
                    playSoundEffect(SoundEffectConstants.CLICK);
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    invalidate();
                    if (onSelected != null) {
                        onSelected.run(next);
                    }
                }
                return true;
            }
            return event.getActionMasked() == MotionEvent.ACTION_DOWN || super.onTouchEvent(event);
        }
    }

    private class AvatarCornersSliderView extends View implements Theme.Colorable {
        private static final int MIN_VAL = 0;
        private static final int MAX_VAL = 28;

        private final TextPaint headerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint previewAvatarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final org.telegram.messenger.Utilities.Callback<Integer> onChanged;
        private int currentValue;
        private boolean dragging;

        AvatarCornersSliderView(Context context, org.telegram.messenger.Utilities.Callback<Integer> onChanged) {
            super(context);
            this.onChanged = onChanged;
            this.currentValue = Math.max(MIN_VAL, Math.min(MAX_VAL, SharedSettings.avatarCorners.get()));
            headerPaint.setTextSize(dp(14.5f));
            headerPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextSize(dp(12f));
            badgeTextPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(dp(12f));
            setClickable(true);
        }

        @Override
        public void updateColors() {
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(86);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            if (w <= 0) return;

            int accent = LotusSettingsUI.resolveAccent(getResourceProvider());
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider());
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider());
            float padX = dp(18);

            String title = getString(R.string.LotusAvatarCorners);
            headerPaint.setColor(accent);
            canvas.drawText(title, padX, dp(22), headerPaint);

            float titleW = headerPaint.measureText(title);
            String valStr = currentValue >= MAX_VAL
                    ? getString(R.string.LotusAvatarCircle)
                    : (currentValue == 0 ? getString(R.string.LotusAvatarSquare) : (currentValue + " dp"));
            float pillW = Math.max(dp(34), badgeTextPaint.measureText(valStr) + dp(12));
            float pillLeft = padX + titleW + dp(8);
            rect.set(pillLeft, dp(8), pillLeft + pillW, dp(26));
            badgeBgPaint.setColor(ColorUtils.setAlphaComponent(accent, 30));
            canvas.drawRoundRect(rect, dp(6), dp(6), badgeBgPaint);
            badgeTextPaint.setColor(accent);
            Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
            canvas.drawText(valStr, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, badgeTextPaint);

            // Live mini avatar corner preview on top right
            float avSize = dp(24);
            float avR = (avSize * 0.5f) * (currentValue / (float) MAX_VAL);
            rect.set(w - padX - avSize, dp(6), w - padX, dp(6) + avSize);
            previewAvatarPaint.setColor(ColorUtils.setAlphaComponent(accent, 195));
            canvas.drawRoundRect(rect, avR, avR, previewAvatarPaint);

            labelPaint.setColor(grayColor);
            labelPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(getString(R.string.LotusAvatarSquare), padX, dp(47), labelPaint);
            labelPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(getString(R.string.LotusAvatarCircle), w - padX, dp(47), labelPaint);

            float trackLeft = padX;
            float trackRight = w - padX;
            float trackCy = dp(67);
            float trackH = dp(5f);
            float progress = (currentValue - MIN_VAL) / (float) (MAX_VAL - MIN_VAL);
            float thumbX = trackLeft + progress * (trackRight - trackLeft);

            trackBgPaint.setColor(ColorUtils.setAlphaComponent(grayColor, 55));
            rect.set(trackLeft, trackCy - trackH / 2f, trackRight, trackCy + trackH / 2f);
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackBgPaint);

            trackActivePaint.setColor(accent);
            rect.set(trackLeft, trackCy - trackH / 2f, Math.max(trackLeft, thumbX - dp(4)), trackCy + trackH / 2f);
            if (rect.width() > 0) {
                canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackActivePaint);
            }

            thumbPaint.setColor(accent);
            float thumbW = dp(dragging ? 5.5f : 4f);
            float thumbH = dp(dragging ? 22f : 18f);
            rect.set(thumbX - thumbW / 2f, trackCy - thumbH / 2f, thumbX + thumbW / 2f, trackCy + thumbH / 2f);
            canvas.drawRoundRect(rect, thumbW / 2f, thumbW / 2f, thumbPaint);
        }

        private void updateFromX(float x, boolean notifyNow) {
            float padX = dp(18);
            float usable = Math.max(1f, getWidth() - padX * 2f);
            float t = Math.max(0f, Math.min(1f, (x - padX) / usable));
            int nextVal = MIN_VAL + Math.round(t * (MAX_VAL - MIN_VAL));
            if (nextVal != currentValue) {
                currentValue = nextVal;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                SharedSettings.avatarCorners.set(currentValue);
                invalidate();
            }
            if (notifyNow && onChanged != null) {
                onChanged.run(currentValue);
            }
        }

        private float downX, downY;
        private boolean touchRejected;

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                touchRejected = false;
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (touchRejected) {
                    return false;
                }
                if (!dragging) {
                    float dx = Math.abs(event.getX() - downX);
                    float dy = Math.abs(event.getY() - downY);
                    if (dy > AndroidUtilities.touchSlop && dy > dx) {
                        touchRejected = true;
                        return false;
                    }
                    if (dx > AndroidUtilities.touchSlop && dx > dy * 1.1f) {
                        dragging = true;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                }
                if (dragging) {
                    updateFromX(event.getX(), false);
                    return true;
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                if (dragging) {
                    dragging = false;
                    updateFromX(event.getX(), true);
                    invalidate();
                    return true;
                } else if (action == MotionEvent.ACTION_UP && !touchRejected) {
                    float dx = Math.abs(event.getX() - downX);
                    float dy = Math.abs(event.getY() - downY);
                    if (dx < AndroidUtilities.touchSlop && dy < AndroidUtilities.touchSlop) {
                        updateFromX(event.getX(), true);
                        invalidate();
                        return true;
                    }
                }
                touchRejected = false;
            }
            return super.onTouchEvent(event);
        }
    }
}
