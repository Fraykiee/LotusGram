package org.telegram.ui.ActionBar;

import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.util.SparseIntArray;

import androidx.annotation.ColorRes;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.ApplicationLoader;

/**
 * Generates and applies Material You (Monet) dynamic color palettes onto base Telegram themes.
 */
public final class MonetThemeHelper {

    public static final String MONET_DAY_ASSET = "monet_day.attheme";
    public static final String MONET_NIGHT_ASSET = "monet_night.attheme";
    public static final String MONET_AMOLED_ASSET = "monet_amoled.attheme";

    private MonetThemeHelper() {
    }

    public static boolean isMonetAsset(String assetName) {
        return MONET_DAY_ASSET.equals(assetName)
                || MONET_NIGHT_ASSET.equals(assetName)
                || MONET_AMOLED_ASSET.equals(assetName);
    }

    public static String getBaseAssetName(String assetName) {
        if (MONET_DAY_ASSET.equals(assetName)) {
            return "day.attheme";
        } else if (MONET_NIGHT_ASSET.equals(assetName)) {
            return "night.attheme";
        } else if (MONET_AMOLED_ASSET.equals(assetName)) {
            return "amoled.attheme";
        }
        return assetName;
    }

    public static boolean isDarkAsset(String assetName) {
        return MONET_NIGHT_ASSET.equals(assetName) || MONET_AMOLED_ASSET.equals(assetName);
    }

    public static boolean isAmoledAsset(String assetName) {
        return MONET_AMOLED_ASSET.equals(assetName);
    }

    public static int getMonetSeedHash() {
        Palette p = Palette.load(ApplicationLoader.applicationContext);
        int h = p.a1_500;
        h = 31 * h + p.a2_500;
        h = 31 * h + p.a3_500;
        h = 31 * h + p.n1_900;
        h = 31 * h + p.n1_50;
        return h;
    }

    public static int getPreviewBackgroundColor(boolean isDark, boolean isAmoled) {
        Palette p = Palette.load(ApplicationLoader.applicationContext);
        if (!isDark) {
            return p.n2_100;
        }
        return isAmoled ? Color.BLACK : p.n1_900;
    }

    public static int getPreviewInColor(boolean isDark, boolean isAmoled) {
        Palette p = Palette.load(ApplicationLoader.applicationContext);
        if (!isDark) {
            return p.n1_10;
        }
        return isAmoled ? ColorUtils.blendARGB(Color.BLACK, p.n2_900, 0.7f) : p.n2_800;
    }

    public static int getPreviewOutColor(boolean isDark, boolean isAmoled) {
        Palette p = Palette.load(ApplicationLoader.applicationContext);
        if (!isDark) {
            return p.a1_600;
        }
        return p.a1_300;
    }

    public static void applyMonetColors(SparseIntArray colors, boolean isDark, boolean isAmoled) {
        if (colors == null) {
            return;
        }
        Palette p = Palette.load(ApplicationLoader.applicationContext);
        if (isDark) {
            applyDarkMonet(colors, p, isAmoled);
        } else {
            applyLightMonet(colors, p);
        }
    }

    private static void applyLightMonet(SparseIntArray c, Palette p) {
        int bgPrimary = ColorUtils.blendARGB(Color.WHITE, p.n1_50, 0.35f);
        int bgSecondary = p.n2_100;
        int bgElevated = p.n1_50;
        int textPrimary = p.n1_900;
        int textSecondary = p.n2_600;
        int accent = p.a1_600;
        int accentDark = p.a1_700;
        int accentLight = p.a1_100;
        int accentMid = p.a1_500;

        c.put(Theme.key_windowBackgroundWhite, bgPrimary);
        c.put(Theme.key_windowBackgroundGray, bgSecondary);
        c.put(Theme.key_windowBackgroundUnchecked, p.n2_200);
        c.put(Theme.key_windowBackgroundChecked, accent);
        c.put(Theme.key_windowBackgroundCheckText, Color.WHITE);
        c.put(Theme.key_graySection, p.n2_50);
        c.put(Theme.key_graySectionText, textSecondary);
        c.put(Theme.key_divider, ColorUtils.setAlphaComponent(p.n2_400, 90));
        c.put(Theme.key_listSelector, ColorUtils.setAlphaComponent(accent, 28));
        c.put(Theme.key_settings_listSelector, ColorUtils.setAlphaComponent(accent, 28));

        c.put(Theme.key_windowBackgroundWhiteBlackText, textPrimary);
        c.put(Theme.key_windowBackgroundWhiteGrayText, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText2, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText3, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText4, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText5, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText6, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText7, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText8, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteHintText, p.n2_500);
        c.put(Theme.key_windowBackgroundWhiteGrayIcon, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteBlueText, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText2, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText3, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText4, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText5, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText6, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText7, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueHeader, accentDark);
        c.put(Theme.key_windowBackgroundWhiteBlueButton, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueIcon, accent);
        c.put(Theme.key_windowBackgroundWhiteValueText, accent);
        c.put(Theme.key_windowBackgroundWhiteLinkText, accentDark);
        c.put(Theme.key_windowBackgroundWhiteLinkSelection, ColorUtils.setAlphaComponent(accent, 52));
        c.put(Theme.key_windowBackgroundWhiteInputField, p.n2_300);
        c.put(Theme.key_windowBackgroundWhiteInputFieldActivated, accent);

        c.put(Theme.key_actionBarDefault, bgElevated);
        c.put(Theme.key_actionBarDefaultArchived, bgElevated);
        c.put(Theme.key_actionBarDefaultTitle, textPrimary);
        c.put(Theme.key_actionBarDefaultArchivedTitle, textPrimary);
        c.put(Theme.key_actionBarDefaultIcon, p.n1_800);
        c.put(Theme.key_actionBarDefaultArchivedIcon, p.n1_800);
        c.put(Theme.key_actionBarDefaultSubtitle, textSecondary);
        c.put(Theme.key_actionBarDefaultSearch, textPrimary);
        c.put(Theme.key_actionBarDefaultSearchPlaceholder, ColorUtils.setAlphaComponent(textSecondary, 180));
        c.put(Theme.key_actionBarDefaultSelector, ColorUtils.setAlphaComponent(accent, 36));
        c.put(Theme.key_actionBarActionModeDefault, p.n1_100);
        c.put(Theme.key_actionBarActionModeDefaultTop, p.n1_100);
        c.put(Theme.key_actionBarActionModeDefaultIcon, textPrimary);
        c.put(Theme.key_actionBarActionModeDefaultSelector, ColorUtils.setAlphaComponent(accent, 36));
        c.put(Theme.key_actionBarTabActiveText, accentDark);
        c.put(Theme.key_actionBarTabUnactiveText, textSecondary);
        c.put(Theme.key_actionBarTabLine, accent);
        c.put(Theme.key_actionBarTabSelector, ColorUtils.setAlphaComponent(accent, 28));
        c.put(Theme.key_actionBarDefaultSubmenuBackground, bgPrimary);
        c.put(Theme.key_actionBarDefaultSubmenuItem, textPrimary);
        c.put(Theme.key_actionBarDefaultSubmenuItemIcon, textSecondary);
        c.put(Theme.key_actionBarDefaultSubmenuSeparator, p.n2_100);
        c.put(Theme.key_actionBarDefaultArchivedSearch, textPrimary);
        c.put(Theme.key_actionBarDefaultArchivedSearchPlaceholder, ColorUtils.setAlphaComponent(textSecondary, 180));
        c.put(Theme.key_actionBarDefaultArchivedSelector, ColorUtils.setAlphaComponent(accent, 36));
        c.put(Theme.key_actionBarWhiteSelector, ColorUtils.setAlphaComponent(textPrimary, 20));
        c.put(Theme.key_actionBarActionModeReaction, bgSecondary);
        c.put(Theme.key_actionBarActionModeReactionDot, p.n2_300);
        c.put(Theme.key_actionBarActionModeReactionText, textSecondary);
        c.put(Theme.key_actionBarBrowser, bgElevated);

        c.put(Theme.key_glass_defaultIcon, ColorUtils.setAlphaComponent(textPrimary, 165));
        c.put(Theme.key_glass_defaultText, ColorUtils.setAlphaComponent(textPrimary, 185));
        c.put(Theme.key_glass_targetMainTabs, bgElevated);
        c.put(Theme.key_glass_targetMainTopPanel, bgElevated);
        c.put(Theme.key_glass_tabSelected, accent);
        c.put(Theme.key_glass_tabSelectedText, accentDark);
        c.put(Theme.key_glass_tabUnselected, textPrimary);

        c.put(Theme.key_telegram_color, accent);
        c.put(Theme.key_telegram_color_dialogsLogo, accent);
        c.put(Theme.key_telegram_color_text, accentDark);

        c.put(Theme.key_dialogBackground, bgPrimary);
        c.put(Theme.key_dialogBackgroundGray, bgSecondary);
        c.put(Theme.key_dialogTopBackground, accentLight);
        c.put(Theme.key_dialogTextBlack, textPrimary);
        c.put(Theme.key_dialogTextGray, textSecondary);
        c.put(Theme.key_dialogTextGray2, textSecondary);
        c.put(Theme.key_dialogTextGray3, textSecondary);
        c.put(Theme.key_dialogTextGray4, textSecondary);
        c.put(Theme.key_dialogTextHint, p.n2_500);
        c.put(Theme.key_dialogButton, accent);
        c.put(Theme.key_dialogButtonSelector, ColorUtils.setAlphaComponent(accent, 32));
        c.put(Theme.key_dialogTextBlue, accent);
        c.put(Theme.key_dialogTextBlue2, accent);
        c.put(Theme.key_dialogTextBlue4, accent);
        c.put(Theme.key_dialogTextLink, accentDark);
        c.put(Theme.key_dialogRoundCheckBox, accent);
        c.put(Theme.key_dialogIcon, textSecondary);
        c.put(Theme.key_dialogGrayLine, p.n2_200);
        c.put(Theme.key_dialogSearchBackground, bgSecondary);
        c.put(Theme.key_dialogSearchText, textPrimary);
        c.put(Theme.key_dialogSearchHint, textSecondary);
        c.put(Theme.key_dialogSearchIcon, textSecondary);
        c.put(Theme.key_dialogCheckboxSquareBackground, accent);
        c.put(Theme.key_dialogCheckboxSquareCheck, Color.WHITE);
        c.put(Theme.key_dialogCheckboxSquareUnchecked, p.n2_400);
        c.put(Theme.key_dialogCheckboxSquareDisabled, p.n2_300);
        c.put(Theme.key_dialogRoundCheckBoxCheck, Color.WHITE);
        c.put(Theme.key_dialogRadioBackground, p.n2_400);
        c.put(Theme.key_dialogRadioBackgroundChecked, accent);
        c.put(Theme.key_dialogInputField, p.n2_300);
        c.put(Theme.key_dialogInputFieldActivated, accent);
        c.put(Theme.key_dialogLineProgress, accent);
        c.put(Theme.key_dialogLineProgressBackground, p.n2_200);
        c.put(Theme.key_dialogLinkSelection, ColorUtils.setAlphaComponent(accent, 52));
        c.put(Theme.key_dialog_liveLocationProgress, accent);
        c.put(Theme.key_dialogFloatingButton, accent);
        c.put(Theme.key_dialogFloatingButtonPressed, accentDark);
        c.put(Theme.key_dialogFloatingIcon, Color.WHITE);
        c.put(Theme.key_dialogGiftsBackground, bgSecondary);
        c.put(Theme.key_dialogGiftsTabText, textSecondary);
        c.put(Theme.key_dialogEmptyImage, textSecondary);
        c.put(Theme.key_dialogEmptyText, textSecondary);
        c.put(Theme.key_dialogScrollGlow, bgElevated);

        c.put(Theme.key_switchTrack, p.n2_300);
        c.put(Theme.key_switchTrackChecked, accent);
        c.put(Theme.key_switch2TrackChecked, accent);
        c.put(Theme.key_switchTrackBlue, p.n2_300);
        c.put(Theme.key_switchTrackBlueChecked, accent);
        c.put(Theme.key_switchTrackBlueThumb, bgPrimary);
        c.put(Theme.key_switchTrackBlueThumbChecked, accentLight);
        c.put(Theme.key_switchTrackBlueSelector, ColorUtils.setAlphaComponent(p.n2_500, 30));
        c.put(Theme.key_switchTrackBlueSelectorChecked, ColorUtils.setAlphaComponent(accent, 48));
        c.put(Theme.key_checkboxSquareBackground, accent);
        c.put(Theme.key_checkboxSquareCheck, Color.WHITE);
        c.put(Theme.key_checkboxSquareUnchecked, p.n2_400);
        c.put(Theme.key_checkboxSquareDisabled, p.n2_300);
        c.put(Theme.key_radioBackground, p.n2_400);
        c.put(Theme.key_radioBackgroundChecked, accent);
        c.put(Theme.key_checkbox, accent);
        c.put(Theme.key_checkboxDisabled, p.n2_300);
        c.put(Theme.key_progressCircle, accent);
        c.put(Theme.key_fastScrollActive, accent);
        c.put(Theme.key_fastScrollInactive, p.n2_300);

        c.put(Theme.key_chats_name, textPrimary);
        c.put(Theme.key_chats_nameMessage, textPrimary);
        c.put(Theme.key_chats_nameMessage_threeLines, textPrimary);
        c.put(Theme.key_chats_nameArchived, textPrimary);
        c.put(Theme.key_chats_message, textSecondary);
        c.put(Theme.key_chats_message_threeLines, textSecondary);
        c.put(Theme.key_chats_messageArchived, textSecondary);
        c.put(Theme.key_chats_nameMessageArchived, textSecondary);
        c.put(Theme.key_chats_nameMessageArchived_threeLines, textSecondary);
        c.put(Theme.key_chats_date, textSecondary);
        c.put(Theme.key_chats_date_bold, textSecondary);
        c.put(Theme.key_chats_actionMessage, accentDark);
        c.put(Theme.key_chats_attachMessage, accentDark);
        c.put(Theme.key_chats_unreadCounter, accent);
        c.put(Theme.key_chats_unreadCounterMuted, p.n2_300);
        c.put(Theme.key_chats_unreadCounterText, Color.WHITE);
        c.put(Theme.key_topics_unreadCounter, accent);
        c.put(Theme.key_topics_unreadCounterMuted, p.n2_300);
        c.put(Theme.key_chats_menuBackground, bgPrimary);
        c.put(Theme.key_chats_menuTopBackground, accentMid);
        c.put(Theme.key_chats_menuTopBackgroundCats, accentLight);
        c.put(Theme.key_chats_menuItemText, textPrimary);
        c.put(Theme.key_chats_menuItemIcon, textSecondary);
        c.put(Theme.key_chats_menuItemCheck, accent);
        c.put(Theme.key_chats_menuPhone, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chats_menuPhoneCats, ColorUtils.setAlphaComponent(textSecondary, 215));
        c.put(Theme.key_chats_sentCheck, accent);
        c.put(Theme.key_chats_sentReadCheck, accent);
        c.put(Theme.key_chats_sentClock, accent);
        c.put(Theme.key_chats_onlineCircle, accentMid);
        c.put(Theme.key_chats_actionBackground, accent);
        c.put(Theme.key_chats_actionPressedBackground, accentDark);
        c.put(Theme.key_chats_actionIcon, Color.WHITE);
        c.put(Theme.key_chats_verifiedBackground, accent);
        c.put(Theme.key_chats_tabUnreadActiveBackground, accent);
        c.put(Theme.key_chats_tabUnreadUnactiveBackground, p.n2_500);
        c.put(Theme.key_chats_pinnedOverlay, ColorUtils.setAlphaComponent(accent, 14));
        c.put(Theme.key_chats_pinnedIcon, textSecondary);
        c.put(Theme.key_chats_muteIcon, p.n2_400);
        c.put(Theme.key_chats_mentionIcon, Color.WHITE);
        c.put(Theme.key_chats_archiveBackground, accent);
        c.put(Theme.key_chats_archivePullDownBackgroundActive, accent);
        c.put(Theme.key_chats_archivePinBackground, p.n2_300);
        c.put(Theme.key_chats_archivePullDownBackground, p.n2_200);
        c.put(Theme.key_chats_archiveIcon, Color.WHITE);
        c.put(Theme.key_chats_archiveText, Color.WHITE);
        c.put(Theme.key_chats_tabletSelectedOverlay, ColorUtils.setAlphaComponent(accent, 22));

        c.put(Theme.key_featuredStickers_addButton, accent);
        c.put(Theme.key_featuredStickers_addButton2, accentMid);
        c.put(Theme.key_featuredStickers_addButtonPressed, accentDark);
        c.put(Theme.key_featuredStickers_removeButtonText, accent);
        c.put(Theme.key_featuredStickers_buttonText, Color.WHITE);
        c.put(Theme.key_featuredStickers_buttonProgress, Color.WHITE);
        c.put(Theme.key_featuredStickers_addedIcon, accent);
        c.put(Theme.key_featuredStickers_unread, accent);
        c.put(Theme.key_picker_enabledButton, accent);
        c.put(Theme.key_picker_badge, accent);

        c.put(Theme.key_chat_wallpaper, p.n2_50);
        c.put(Theme.key_chat_wallpaper_gradient_to1, 0);
        c.put(Theme.key_chat_wallpaper_gradient_to2, 0);
        c.put(Theme.key_chat_wallpaper_gradient_to3, 0);
        c.put(Theme.key_chat_inBubble, bgPrimary);
        c.put(Theme.key_chat_inBubbleSelected, bgSecondary);
        c.put(Theme.key_chat_messageTextIn, textPrimary);
        c.put(Theme.key_chat_inTimeText, textSecondary);
        c.put(Theme.key_chat_inTimeSelectedText, accentDark);
        c.put(Theme.key_chat_inReplyLine, accent);
        c.put(Theme.key_chat_inReplyNameText, accentDark);
        c.put(Theme.key_chat_inReplyMessageText, textPrimary);
        c.put(Theme.key_chat_inForwardedNameText, accentDark);
        c.put(Theme.key_chat_inSiteNameText, accentDark);
        c.put(Theme.key_chat_inViaBotNameText, accentDark);
        c.put(Theme.key_chat_inContactNameText, accentDark);
        c.put(Theme.key_chat_inAudioTitleText, accentDark);
        c.put(Theme.key_chat_messageLinkIn, accentDark);
        c.put(Theme.key_chat_inVoiceSeekbarFill, accent);
        c.put(Theme.key_chat_inAudioSeekbarFill, accent);
        c.put(Theme.key_chat_inAudioProgress, accent);
        c.put(Theme.key_chat_inAudioSelectedProgress, accentDark);
        c.put(Theme.key_chat_inLoader, accent);
        c.put(Theme.key_chat_inFileBackground, p.n2_50);
        c.put(Theme.key_chat_inFileBackgroundSelected, p.n2_100);
        c.put(Theme.key_chat_inFileNameText, textPrimary);
        c.put(Theme.key_chat_inFileInfoText, textSecondary);

        c.put(Theme.key_chat_outBubble, accent);
        c.put(Theme.key_chat_outBubbleGradient1, accentMid);
        c.put(Theme.key_chat_outBubbleGradient2, 0);
        c.put(Theme.key_chat_outBubbleGradient3, 0);
        c.put(Theme.key_chat_outBubbleSelected, accentDark);
        c.put(Theme.key_chat_messageTextOut, Color.WHITE);
        c.put(Theme.key_chat_outReplyLine, Color.WHITE);
        c.put(Theme.key_chat_outReplyNameText, Color.WHITE);
        c.put(Theme.key_chat_outReplyMessageText, Color.WHITE);
        c.put(Theme.key_chat_outTimeText, ColorUtils.setAlphaComponent(Color.WHITE, 210));
        c.put(Theme.key_chat_outTimeSelectedText, Color.WHITE);
        c.put(Theme.key_chat_outSentCheck, Color.WHITE);
        c.put(Theme.key_chat_outSentCheckRead, Color.WHITE);
        c.put(Theme.key_chat_outSentCheckSelected, Color.WHITE);
        c.put(Theme.key_chat_outSentClock, ColorUtils.setAlphaComponent(Color.WHITE, 200));
        c.put(Theme.key_chat_outViews, ColorUtils.setAlphaComponent(Color.WHITE, 210));

        c.put(Theme.key_chat_messagePanelBackground, bgElevated);
        c.put(Theme.key_chat_messagePanelText, textPrimary);
        c.put(Theme.key_chat_messagePanelHint, textSecondary);
        c.put(Theme.key_chat_messagePanelIcons, p.n2_700);
        c.put(Theme.key_chat_messagePanelSend, accent);
        c.put(Theme.key_chat_messagePanelCursor, accent);
        c.put(Theme.key_chat_messagePanelVoiceBackground, accent);
        c.put(Theme.key_chat_topPanelBackground, bgElevated);
        c.put(Theme.key_chat_topPanelTitle, accentDark);
        c.put(Theme.key_chat_topPanelMessage, textSecondary);
        c.put(Theme.key_chat_topPanelLine, accent);
        c.put(Theme.key_chat_replyPanelName, accentDark);
        c.put(Theme.key_chat_replyPanelIcons, accent);
        c.put(Theme.key_chat_emojiPanelBackground, bgElevated);
        c.put(Theme.key_chat_emojiPanelIcon, textSecondary);
        c.put(Theme.key_chat_emojiBottomPanelIcon, textSecondary);
        c.put(Theme.key_chat_emojiPanelIconSelected, accent);
        c.put(Theme.key_chat_emojiPanelStickerPackSelectorLine, accent);
        c.put(Theme.key_chat_goDownButton, bgPrimary);
        c.put(Theme.key_chat_goDownButtonCounterBackground, accent);
        c.put(Theme.key_chat_goDownButtonCounter, Color.WHITE);
        c.put(Theme.key_chat_unreadMessagesStartBackground, bgElevated);
        c.put(Theme.key_chat_unreadMessagesStartText, accentDark);
        c.put(Theme.key_chat_unreadMessagesStartArrowIcon, accentDark);
        c.put(Theme.key_chat_status, accent);
        c.put(Theme.key_profile_status, accent);
        c.put(Theme.key_profile_actionBackground, accent);
        c.put(Theme.key_profile_actionPressedBackground, accentDark);
        c.put(Theme.key_profile_creatorIcon, accent);
        c.put(Theme.key_profile_verifiedBackground, accent);
        c.put(Theme.key_avatar_backgroundActionBarBlue, bgElevated);
        c.put(Theme.key_avatar_actionBarIconBlue, p.n1_800);
        c.put(Theme.key_avatar_subtitleInProfileBlue, textSecondary);
        c.put(Theme.key_player_background, bgElevated);
        c.put(Theme.key_player_buttonActive, accent);
        c.put(Theme.key_player_progress, accent);
        c.put(Theme.key_inappPlayerBackground, bgElevated);
        c.put(Theme.key_inappPlayerPlayPause, accent);

        c.put(Theme.key_avatar_backgroundSaved, accentMid);
        c.put(Theme.key_avatar_background2Saved, accentDark);
        c.put(Theme.key_avatar_backgroundArchived, p.n2_300);
        c.put(Theme.key_avatar_backgroundArchivedHidden, accentMid);
        c.put(Theme.key_avatar_actionBarSelectorBlue, ColorUtils.setAlphaComponent(accent, 36));
        c.put(Theme.key_avatar_backgroundInProfileBlue, bgElevated);

        c.put(Theme.key_profile_title, textPrimary);
        c.put(Theme.key_profile_tabText, textSecondary);
        c.put(Theme.key_profile_tabSelectedText, accentDark);
        c.put(Theme.key_profile_tabSelectedLine, accent);
        c.put(Theme.key_profile_tabSelector, ColorUtils.setAlphaComponent(accent, 28));
        c.put(Theme.key_profile_actionIcon, textSecondary);

        c.put(Theme.key_groupcreate_cursor, accent);
        c.put(Theme.key_groupcreate_hintText, p.n2_500);
        c.put(Theme.key_groupcreate_sectionText, textSecondary);
        c.put(Theme.key_groupcreate_spanBackground, bgSecondary);
        c.put(Theme.key_groupcreate_spanText, textPrimary);
        c.put(Theme.key_groupcreate_spanDelete, Color.WHITE);

        c.put(Theme.key_sharedMedia_linkPlaceholder, bgSecondary);
        c.put(Theme.key_sharedMedia_linkPlaceholderText, textSecondary);
        c.put(Theme.key_sharedMedia_photoPlaceholder, bgSecondary);
        c.put(Theme.key_sharedMedia_startStopLoadIcon, accent);

        c.put(Theme.key_contextProgressOuter1, accent);
        c.put(Theme.key_contextProgressInner1, ColorUtils.setAlphaComponent(accent, 75));
        c.put(Theme.key_contextProgressOuter4, textPrimary);
        c.put(Theme.key_contextProgressInner4, p.n2_300);
        c.put(Theme.key_returnToCallBackground, accentMid);
        c.put(Theme.key_returnToCallMutedBackground, p.n2_400);
        c.put(Theme.key_undo_background, p.n1_900);
        c.put(Theme.key_undo_cancelColor, p.a1_200);
        c.put(Theme.key_undo_infoColor, Color.WHITE);
        c.put(Theme.key_player_actionBarTitle, textPrimary);
        c.put(Theme.key_player_actionBarSubtitle, textSecondary);
        c.put(Theme.key_player_actionBarItems, textSecondary);
        c.put(Theme.key_player_actionBarSelector, ColorUtils.setAlphaComponent(accent, 30));
        c.put(Theme.key_player_button, textPrimary);
        c.put(Theme.key_player_progressBackground, p.n2_200);
        c.put(Theme.key_player_progressCachedBackground, accentLight);
        c.put(Theme.key_player_time, textSecondary);
        c.put(Theme.key_stickers_menu, textSecondary);
        c.put(Theme.key_stickers_menuSelector, ColorUtils.setAlphaComponent(accent, 28));
        c.put(Theme.key_stories_circle1, accentMid);
        c.put(Theme.key_stories_circle2, p.a3_500);
        c.put(Theme.key_stories_circle_dialog1, accentMid);
        c.put(Theme.key_stories_circle_dialog2, p.a3_500);
        c.put(Theme.key_files_folderIconBackground, accent);
        c.put(Theme.key_color_blue, accent);
        c.put(Theme.key_color_lightblue, accentMid);

        c.put(Theme.key_chat_TextSelectionCursor, accent);
        c.put(Theme.key_chat_textSelectBackground, ColorUtils.setAlphaComponent(accent, 85));
        c.put(Theme.key_chat_linkSelectBackground, ColorUtils.setAlphaComponent(accent, 65));
        c.put(Theme.key_chat_selectedBackground, ColorUtils.setAlphaComponent(accent, 42));
        c.put(Theme.key_chat_inTextSelectionHighlight, ColorUtils.setAlphaComponent(accent, 70));
        c.put(Theme.key_chat_outTextSelectionHighlight, ColorUtils.setAlphaComponent(Color.WHITE, 75));
        c.put(Theme.key_chat_attachActiveTab, accent);
        c.put(Theme.key_chat_attachUnactiveTab, textSecondary);
        c.put(Theme.key_chat_attachGalleryBackground, accentMid);
        c.put(Theme.key_chat_addContact, accentDark);
        c.put(Theme.key_chat_botSwitchToInlineText, accentDark);
        c.put(Theme.key_chat_fieldOverlayText, accentDark);
        c.put(Theme.key_chat_editMediaButton, accent);
        c.put(Theme.key_chat_inlineResultIcon, accent);
        c.put(Theme.key_chat_emojiPanelNewTrending, accent);
        c.put(Theme.key_chat_emojiPanelStickerSetNameHighlight, accent);
        c.put(Theme.key_chat_emojiPanelStickerPackSelector, ColorUtils.setAlphaComponent(accent, 28));
        c.put(Theme.key_chat_emojiSearchBackground, bgSecondary);
        c.put(Theme.key_chat_emojiSearchIcon, textSecondary);
        c.put(Theme.key_chat_inQuote, accentDark);
        c.put(Theme.key_chat_inPreviewLine, accent);
        c.put(Theme.key_chat_inPreviewInstantText, accentDark);
        c.put(Theme.key_chat_inInstant, accentDark);
        c.put(Theme.key_chat_inInstantSelected, accentDark);
        c.put(Theme.key_chat_inContactBackground, accent);
        c.put(Theme.key_chat_inLoaderSelected, accentDark);
        c.put(Theme.key_chat_inVoiceSeekbar, p.n2_300);
        c.put(Theme.key_chat_inVoiceSeekbarSelected, ColorUtils.setAlphaComponent(accent, 110));
        c.put(Theme.key_chat_inAudioSeekbar, p.n2_300);
        c.put(Theme.key_chat_inAudioSeekbarSelected, ColorUtils.setAlphaComponent(accent, 110));
        c.put(Theme.key_chat_inAdminSelectedText, textSecondary);
        c.put(Theme.key_chat_inAudioDurationSelectedText, textSecondary);
        c.put(Theme.key_chat_inAudioPerformerSelectedText, textPrimary);
        c.put(Theme.key_chat_inContactPhoneSelectedText, textPrimary);
        c.put(Theme.key_chat_inFileInfoSelectedText, textSecondary);
        c.put(Theme.key_chat_inReplyMediaMessageSelectedText, textSecondary);
        c.put(Theme.key_chat_inSentClockSelected, accentDark);
        c.put(Theme.key_chat_inVenueInfoSelectedText, textSecondary);
        c.put(Theme.key_chat_inViewsSelected, textSecondary);
        c.put(Theme.key_chat_inMenuSelected, accentDark);
        c.put(Theme.key_chat_inReactionButtonBackground, accent);
        c.put(Theme.key_chat_inReactionButtonText, accentDark);
        c.put(Theme.key_chat_inReactionButtonTextSelected, Color.WHITE);
        c.put(Theme.key_chat_reactionServiceButtonBackgroundSelected, accent);
        c.put(Theme.key_chat_reactionServiceButtonTextSelected, Color.WHITE);
        c.put(Theme.key_chat_serviceBackground, ColorUtils.setAlphaComponent(p.n1_900, 115));
        c.put(Theme.key_chat_serviceBackgroundSelected, ColorUtils.setAlphaComponent(p.n1_900, 155));
        c.put(Theme.key_chat_serviceText, Color.WHITE);
        c.put(Theme.key_chat_inBubbleShadow, ColorUtils.setAlphaComponent(p.n1_900, 32));
        c.put(Theme.key_chat_outBubbleShadow, ColorUtils.setAlphaComponent(accentDark, 48));
        c.put(Theme.key_chat_compact_reactionBackground, ColorUtils.setAlphaComponent(accent, 36));
        c.put(Theme.key_chat_compact_reactionBackgroundSelected, accent);
        c.put(Theme.key_chat_compact_reactionText, accentDark);
        c.put(Theme.key_chat_compact_reactionTextSelected, Color.WHITE);
        c.put(Theme.key_featuredStickers_addButton, accent);
        c.put(Theme.key_featuredStickers_addButtonPressed, accentDark);
        c.put(Theme.key_featuredStickers_buttonText, Color.WHITE);
        c.put(Theme.key_chat_outForwardedNameText, Color.WHITE);
        c.put(Theme.key_chat_outSiteNameText, Color.WHITE);
        c.put(Theme.key_chat_outViaBotNameText, Color.WHITE);
        c.put(Theme.key_chat_messageLinkOut, Color.WHITE);
        c.put(Theme.key_chat_outQuote, Color.WHITE);
        c.put(Theme.key_chat_outPreviewLine, Color.WHITE);
        c.put(Theme.key_chat_outInstant, Color.WHITE);
        c.put(Theme.key_chat_outInstantSelected, Color.WHITE);
        c.put(Theme.key_chat_outContactBackground, Color.WHITE);
        c.put(Theme.key_chat_outContactNameText, Color.WHITE);
        c.put(Theme.key_chat_outContactPhoneText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outContactPhoneSelectedText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outAudioTitleText, Color.WHITE);
        c.put(Theme.key_chat_outAudioDurationText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outAudioDurationSelectedText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outAudioPerformerText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outAudioPerformerSelectedText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outAudioSeekbar, ColorUtils.setAlphaComponent(Color.WHITE, 110));
        c.put(Theme.key_chat_outAudioSeekbarSelected, ColorUtils.setAlphaComponent(Color.WHITE, 110));
        c.put(Theme.key_chat_outVoiceSeekbar, ColorUtils.setAlphaComponent(Color.WHITE, 110));
        c.put(Theme.key_chat_outVoiceSeekbarSelected, ColorUtils.setAlphaComponent(Color.WHITE, 110));
        c.put(Theme.key_chat_outAudioSeekbarFill, Color.WHITE);
        c.put(Theme.key_chat_outVoiceSeekbarFill, Color.WHITE);
        c.put(Theme.key_chat_outAudioProgress, Color.WHITE);
        c.put(Theme.key_chat_outAudioSelectedProgress, Color.WHITE);
        c.put(Theme.key_chat_outLoader, Color.WHITE);
        c.put(Theme.key_chat_outLoaderSelected, Color.WHITE);
        c.put(Theme.key_chat_outFileBackground, ColorUtils.setAlphaComponent(Color.WHITE, 45));
        c.put(Theme.key_chat_outFileBackgroundSelected, ColorUtils.setAlphaComponent(Color.WHITE, 65));
        c.put(Theme.key_chat_outFileNameText, Color.WHITE);
        c.put(Theme.key_chat_outFileInfoText, ColorUtils.setAlphaComponent(Color.WHITE, 210));
        c.put(Theme.key_chat_outFileInfoSelectedText, ColorUtils.setAlphaComponent(Color.WHITE, 210));
        c.put(Theme.key_chat_outFileProgress, Color.WHITE);
        c.put(Theme.key_chat_outFileProgressSelected, Color.WHITE);
        c.put(Theme.key_chat_outCodeBackground, ColorUtils.setAlphaComponent(Color.BLACK, 28));
        c.put(Theme.key_chat_outMenu, ColorUtils.setAlphaComponent(Color.WHITE, 210));
        c.put(Theme.key_chat_outMenuSelected, ColorUtils.setAlphaComponent(Color.WHITE, 210));
        c.put(Theme.key_chat_outViewsSelected, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outSentClockSelected, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outReplyMediaMessageText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outReplyMediaMessageSelectedText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outVenueInfoText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outVenueInfoSelectedText, ColorUtils.setAlphaComponent(Color.WHITE, 215));
        c.put(Theme.key_chat_outReactionButtonBackground, Color.WHITE);
        c.put(Theme.key_chat_outReactionButtonText, Color.WHITE);
        c.put(Theme.key_chat_outReactionButtonTextSelected, accentDark);
        c.put(Theme.key_chat_recordVoiceCancel, accentDark);
        c.put(Theme.key_chat_recordedVoiceBackground, accent);
        c.put(Theme.key_chat_recordedVoiceDarkerBackground, accentDark);
        c.put(Theme.key_chat_recordedVoiceProgress, accentLight);
        c.put(Theme.key_chat_msgIvButtonPrimaryIn, accent);
        c.put(Theme.key_chat_msgIvButtonPrimaryInPressed, accentDark);
        c.put(Theme.key_chat_msgIvButtonPrimaryOut, accent);
        c.put(Theme.key_chat_msgIvButtonPrimaryOutPressed, accentDark);
        c.put(Theme.key_chat_msgIvButtonDefaultInlineInText, accentDark);
        c.put(Theme.key_chat_gifSaveHintBackground, p.n1_900);
        c.put(Theme.key_chat_gifSaveHintText, Color.WHITE);
    }

    private static void applyDarkMonet(SparseIntArray c, Palette p, boolean isAmoled) {
        int bgPrimary = isAmoled ? Color.BLACK : p.n1_900;
        int bgSecondary = isAmoled ? Color.BLACK : ColorUtils.blendARGB(p.n1_900, p.n1_1000, 0.55f);
        int bgElevated = isAmoled ? ColorUtils.blendARGB(Color.BLACK, p.n2_900, 0.72f) : p.n2_900;
        int bgElevated2 = isAmoled ? ColorUtils.blendARGB(Color.BLACK, p.n2_800, 0.65f) : p.n2_800;
        int textPrimary = p.n1_50;
        int textSecondary = p.n2_300;
        int accent = p.a1_200;
        int accentSoft = p.a1_300;
        int accentOn = p.a1_900;
        int outBubble = p.a1_700;
        int outBubblePressed = p.a1_600;
        int dividerColor = isAmoled ? ColorUtils.blendARGB(Color.BLACK, p.n2_800, 0.55f) : p.n2_800;

        c.put(Theme.key_windowBackgroundWhite, bgPrimary);
        c.put(Theme.key_windowBackgroundGray, bgSecondary);
        c.put(Theme.key_windowBackgroundUnchecked, bgElevated);
        c.put(Theme.key_windowBackgroundChecked, accent);
        c.put(Theme.key_windowBackgroundCheckText, accentOn);
        c.put(Theme.key_graySection, isAmoled ? ColorUtils.blendARGB(Color.BLACK, p.n2_900, 0.55f) : bgSecondary);
        c.put(Theme.key_graySectionText, textSecondary);
        c.put(Theme.key_divider, dividerColor);
        c.put(Theme.key_listSelector, ColorUtils.setAlphaComponent(accent, 34));
        c.put(Theme.key_settings_listSelector, ColorUtils.setAlphaComponent(accent, 34));

        c.put(Theme.key_windowBackgroundWhiteBlackText, textPrimary);
        c.put(Theme.key_windowBackgroundWhiteGrayText, ColorUtils.setAlphaComponent(textSecondary, 210));
        c.put(Theme.key_windowBackgroundWhiteGrayText2, ColorUtils.setAlphaComponent(textSecondary, 200));
        c.put(Theme.key_windowBackgroundWhiteGrayText3, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText4, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText5, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText6, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText7, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteGrayText8, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteHintText, p.n2_400);
        c.put(Theme.key_windowBackgroundWhiteGrayIcon, textSecondary);
        c.put(Theme.key_windowBackgroundWhiteBlueText, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText2, accentSoft);
        c.put(Theme.key_windowBackgroundWhiteBlueText3, accentSoft);
        c.put(Theme.key_windowBackgroundWhiteBlueText4, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText5, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText6, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueText7, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueHeader, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueButton, accent);
        c.put(Theme.key_windowBackgroundWhiteBlueIcon, accent);
        c.put(Theme.key_windowBackgroundWhiteValueText, accent);
        c.put(Theme.key_windowBackgroundWhiteLinkText, accent);
        c.put(Theme.key_windowBackgroundWhiteLinkSelection, ColorUtils.setAlphaComponent(accent, 60));
        c.put(Theme.key_windowBackgroundWhiteInputField, p.n2_600);
        c.put(Theme.key_windowBackgroundWhiteInputFieldActivated, accent);

        c.put(Theme.key_actionBarDefault, bgPrimary);
        c.put(Theme.key_actionBarDefaultArchived, bgPrimary);
        c.put(Theme.key_actionBarDefaultTitle, textPrimary);
        c.put(Theme.key_actionBarDefaultArchivedTitle, textPrimary);
        c.put(Theme.key_actionBarDefaultIcon, textPrimary);
        c.put(Theme.key_actionBarDefaultArchivedIcon, textPrimary);
        c.put(Theme.key_actionBarDefaultSubtitle, textSecondary);
        c.put(Theme.key_actionBarDefaultSearch, textPrimary);
        c.put(Theme.key_actionBarDefaultSearchPlaceholder, ColorUtils.setAlphaComponent(textSecondary, 170));
        c.put(Theme.key_actionBarDefaultSelector, ColorUtils.setAlphaComponent(accent, 38));
        c.put(Theme.key_actionBarActionModeDefault, bgElevated);
        c.put(Theme.key_actionBarActionModeDefaultTop, bgPrimary);
        c.put(Theme.key_actionBarActionModeDefaultIcon, textPrimary);
        c.put(Theme.key_actionBarActionModeDefaultSelector, ColorUtils.setAlphaComponent(accent, 42));
        c.put(Theme.key_actionBarTabActiveText, accent);
        c.put(Theme.key_actionBarTabUnactiveText, textSecondary);
        c.put(Theme.key_actionBarTabLine, accent);
        c.put(Theme.key_actionBarTabSelector, ColorUtils.setAlphaComponent(accent, 34));
        c.put(Theme.key_actionBarDefaultSubmenuBackground, bgElevated);
        c.put(Theme.key_actionBarDefaultSubmenuItem, textPrimary);
        c.put(Theme.key_actionBarDefaultSubmenuItemIcon, textSecondary);
        c.put(Theme.key_actionBarDefaultSubmenuSeparator, dividerColor);
        c.put(Theme.key_actionBarDefaultArchivedSearch, textPrimary);
        c.put(Theme.key_actionBarDefaultArchivedSearchPlaceholder, ColorUtils.setAlphaComponent(textSecondary, 170));
        c.put(Theme.key_actionBarDefaultArchivedSelector, ColorUtils.setAlphaComponent(accent, 38));
        c.put(Theme.key_actionBarWhiteSelector, ColorUtils.setAlphaComponent(textPrimary, 20));
        c.put(Theme.key_actionBarActionModeReaction, bgElevated2);
        c.put(Theme.key_actionBarActionModeReactionDot, p.n2_600);
        c.put(Theme.key_actionBarActionModeReactionText, textPrimary);
        c.put(Theme.key_actionBarBrowser, bgPrimary);

        c.put(Theme.key_glass_defaultIcon, ColorUtils.setAlphaComponent(textPrimary, 170));
        c.put(Theme.key_glass_defaultText, ColorUtils.setAlphaComponent(textPrimary, 190));
        c.put(Theme.key_glass_targetMainTabs, bgPrimary);
        c.put(Theme.key_glass_targetMainTopPanel, bgPrimary);
        c.put(Theme.key_glass_tabSelected, accent);
        c.put(Theme.key_glass_tabSelectedText, accent);
        c.put(Theme.key_glass_tabUnselected, textPrimary);

        c.put(Theme.key_telegram_color, accent);
        c.put(Theme.key_telegram_color_dialogsLogo, accent);
        c.put(Theme.key_telegram_color_text, accent);

        c.put(Theme.key_dialogBackground, bgElevated);
        c.put(Theme.key_dialogBackgroundGray, bgElevated2);
        c.put(Theme.key_dialogTopBackground, p.a1_800);
        c.put(Theme.key_dialogTextBlack, textPrimary);
        c.put(Theme.key_dialogTextGray, textSecondary);
        c.put(Theme.key_dialogTextGray2, textSecondary);
        c.put(Theme.key_dialogTextGray3, textSecondary);
        c.put(Theme.key_dialogTextGray4, textSecondary);
        c.put(Theme.key_dialogTextHint, p.n2_400);
        c.put(Theme.key_dialogButton, accent);
        c.put(Theme.key_dialogButtonSelector, ColorUtils.setAlphaComponent(accent, 38));
        c.put(Theme.key_dialogTextBlue, accent);
        c.put(Theme.key_dialogTextBlue2, accent);
        c.put(Theme.key_dialogTextBlue4, accent);
        c.put(Theme.key_dialogTextLink, accent);
        c.put(Theme.key_dialogRoundCheckBox, accent);
        c.put(Theme.key_dialogIcon, textSecondary);
        c.put(Theme.key_dialogGrayLine, dividerColor);
        c.put(Theme.key_dialogSearchBackground, bgElevated2);
        c.put(Theme.key_dialogSearchText, textPrimary);
        c.put(Theme.key_dialogSearchHint, textSecondary);
        c.put(Theme.key_dialogSearchIcon, textSecondary);
        c.put(Theme.key_dialogCheckboxSquareBackground, accentSoft);
        c.put(Theme.key_dialogCheckboxSquareCheck, accentOn);
        c.put(Theme.key_dialogCheckboxSquareUnchecked, p.n2_500);
        c.put(Theme.key_dialogCheckboxSquareDisabled, p.n2_700);
        c.put(Theme.key_dialogRoundCheckBoxCheck, accentOn);
        c.put(Theme.key_dialogRadioBackground, p.n2_500);
        c.put(Theme.key_dialogRadioBackgroundChecked, accent);
        c.put(Theme.key_dialogInputField, p.n2_600);
        c.put(Theme.key_dialogInputFieldActivated, accent);
        c.put(Theme.key_dialogLineProgress, accent);
        c.put(Theme.key_dialogLineProgressBackground, p.n2_700);
        c.put(Theme.key_dialogLinkSelection, ColorUtils.setAlphaComponent(accent, 60));
        c.put(Theme.key_dialog_liveLocationProgress, accent);
        c.put(Theme.key_dialogFloatingButton, accent);
        c.put(Theme.key_dialogFloatingButtonPressed, accentSoft);
        c.put(Theme.key_dialogFloatingIcon, accentOn);
        c.put(Theme.key_dialogGiftsBackground, bgSecondary);
        c.put(Theme.key_dialogGiftsTabText, textSecondary);
        c.put(Theme.key_dialogEmptyImage, textSecondary);
        c.put(Theme.key_dialogEmptyText, textSecondary);
        c.put(Theme.key_dialogScrollGlow, bgElevated);

        c.put(Theme.key_switchTrack, p.n2_600);
        c.put(Theme.key_switchTrackChecked, accentSoft);
        c.put(Theme.key_switch2TrackChecked, accentSoft);
        c.put(Theme.key_switchTrackBlue, p.n2_600);
        c.put(Theme.key_switchTrackBlueChecked, accentSoft);
        c.put(Theme.key_switchTrackBlueThumb, bgElevated);
        c.put(Theme.key_switchTrackBlueThumbChecked, accentOn);
        c.put(Theme.key_switchTrackBlueSelector, ColorUtils.setAlphaComponent(p.n2_400, 32));
        c.put(Theme.key_switchTrackBlueSelectorChecked, ColorUtils.setAlphaComponent(accent, 52));
        c.put(Theme.key_checkboxSquareBackground, accentSoft);
        c.put(Theme.key_checkboxSquareCheck, accentOn);
        c.put(Theme.key_checkboxSquareUnchecked, p.n2_500);
        c.put(Theme.key_checkboxSquareDisabled, p.n2_700);
        c.put(Theme.key_radioBackground, p.n2_500);
        c.put(Theme.key_radioBackgroundChecked, accent);
        c.put(Theme.key_checkbox, accentSoft);
        c.put(Theme.key_checkboxCheck, accentOn);
        c.put(Theme.key_checkboxDisabled, p.n2_700);
        c.put(Theme.key_progressCircle, accent);
        c.put(Theme.key_fastScrollActive, accent);
        c.put(Theme.key_fastScrollInactive, p.n2_700);

        c.put(Theme.key_chats_name, textPrimary);
        c.put(Theme.key_chats_nameMessage, textPrimary);
        c.put(Theme.key_chats_nameMessage_threeLines, textPrimary);
        c.put(Theme.key_chats_nameArchived, textPrimary);
        c.put(Theme.key_chats_message, textSecondary);
        c.put(Theme.key_chats_message_threeLines, textSecondary);
        c.put(Theme.key_chats_messageArchived, textSecondary);
        c.put(Theme.key_chats_nameMessageArchived, textSecondary);
        c.put(Theme.key_chats_nameMessageArchived_threeLines, textSecondary);
        c.put(Theme.key_chats_date, textSecondary);
        c.put(Theme.key_chats_date_bold, textSecondary);
        c.put(Theme.key_chats_actionMessage, accent);
        c.put(Theme.key_chats_attachMessage, accent);
        c.put(Theme.key_chats_unreadCounter, accent);
        c.put(Theme.key_chats_unreadCounterMuted, p.n2_700);
        c.put(Theme.key_chats_unreadCounterText, accentOn);
        c.put(Theme.key_topics_unreadCounter, accent);
        c.put(Theme.key_topics_unreadCounterMuted, p.n2_700);
        c.put(Theme.key_chats_menuBackground, bgPrimary);
        c.put(Theme.key_chats_menuTopBackground, bgElevated);
        c.put(Theme.key_chats_menuTopBackgroundCats, bgElevated);
        c.put(Theme.key_chats_menuItemText, textPrimary);
        c.put(Theme.key_chats_menuItemIcon, textSecondary);
        c.put(Theme.key_chats_menuItemCheck, accent);
        c.put(Theme.key_chats_menuPhone, ColorUtils.setAlphaComponent(textPrimary, 195));
        c.put(Theme.key_chats_menuPhoneCats, textSecondary);
        c.put(Theme.key_chats_sentCheck, accent);
        c.put(Theme.key_chats_sentReadCheck, accent);
        c.put(Theme.key_chats_sentClock, accent);
        c.put(Theme.key_chats_onlineCircle, accent);
        c.put(Theme.key_chats_actionBackground, p.a1_600);
        c.put(Theme.key_chats_actionPressedBackground, p.a1_700);
        c.put(Theme.key_chats_actionIcon, Color.WHITE);
        c.put(Theme.key_chats_verifiedBackground, accentSoft);
        c.put(Theme.key_chats_verifiedCheck, accentOn);
        c.put(Theme.key_chats_tabUnreadActiveBackground, accent);
        c.put(Theme.key_chats_tabUnreadUnactiveBackground, p.n2_300);
        c.put(Theme.key_chats_pinnedOverlay, ColorUtils.setAlphaComponent(accent, 18));
        c.put(Theme.key_chats_pinnedIcon, textSecondary);
        c.put(Theme.key_chats_muteIcon, p.n2_500);
        c.put(Theme.key_chats_mentionIcon, Color.WHITE);
        c.put(Theme.key_chats_archiveBackground, p.a1_600);
        c.put(Theme.key_chats_archivePullDownBackgroundActive, p.a1_600);
        c.put(Theme.key_chats_archivePinBackground, p.n2_700);
        c.put(Theme.key_chats_archivePullDownBackground, bgElevated2);
        c.put(Theme.key_chats_archiveIcon, Color.WHITE);
        c.put(Theme.key_chats_archiveText, Color.WHITE);
        c.put(Theme.key_chats_tabletSelectedOverlay, ColorUtils.setAlphaComponent(accent, 26));

        c.put(Theme.key_featuredStickers_addButton, accent);
        c.put(Theme.key_featuredStickers_addButton2, accentSoft);
        c.put(Theme.key_featuredStickers_addButtonPressed, accentSoft);
        c.put(Theme.key_featuredStickers_removeButtonText, accent);
        c.put(Theme.key_featuredStickers_buttonText, accentOn);
        c.put(Theme.key_featuredStickers_buttonProgress, accentOn);
        c.put(Theme.key_featuredStickers_addedIcon, accent);
        c.put(Theme.key_featuredStickers_unread, accent);
        c.put(Theme.key_picker_enabledButton, accent);
        c.put(Theme.key_picker_badge, accent);
        c.put(Theme.key_picker_badgeText, accentOn);

        c.put(Theme.key_chat_wallpaper, bgSecondary);
        c.put(Theme.key_chat_wallpaper_gradient_to1, 0);
        c.put(Theme.key_chat_wallpaper_gradient_to2, 0);
        c.put(Theme.key_chat_wallpaper_gradient_to3, 0);
        c.put(Theme.key_chat_inBubble, bgElevated);
        c.put(Theme.key_chat_inBubbleSelected, bgElevated2);
        c.put(Theme.key_chat_messageTextIn, textPrimary);
        c.put(Theme.key_chat_inTimeText, textSecondary);
        c.put(Theme.key_chat_inTimeSelectedText, accent);
        c.put(Theme.key_chat_inReplyLine, accent);
        c.put(Theme.key_chat_inReplyNameText, accent);
        c.put(Theme.key_chat_inReplyMessageText, textPrimary);
        c.put(Theme.key_chat_inForwardedNameText, accent);
        c.put(Theme.key_chat_inSiteNameText, accent);
        c.put(Theme.key_chat_inViaBotNameText, accent);
        c.put(Theme.key_chat_inContactNameText, accent);
        c.put(Theme.key_chat_inAudioTitleText, accent);
        c.put(Theme.key_chat_messageLinkIn, accent);
        c.put(Theme.key_chat_inVoiceSeekbarFill, accent);
        c.put(Theme.key_chat_inAudioSeekbarFill, accent);
        c.put(Theme.key_chat_inAudioProgress, accent);
        c.put(Theme.key_chat_inAudioSelectedProgress, accent);
        c.put(Theme.key_chat_inLoader, accent);
        c.put(Theme.key_chat_inFileBackground, bgElevated2);
        c.put(Theme.key_chat_inFileBackgroundSelected, p.n2_700);
        c.put(Theme.key_chat_inFileNameText, textPrimary);
        c.put(Theme.key_chat_inFileInfoText, textSecondary);

        c.put(Theme.key_chat_outBubble, outBubble);
        c.put(Theme.key_chat_outBubbleGradient1, outBubble);
        c.put(Theme.key_chat_outBubbleGradient2, 0);
        c.put(Theme.key_chat_outBubbleGradient3, 0);
        c.put(Theme.key_chat_outBubbleSelected, outBubblePressed);
        c.put(Theme.key_chat_messageTextOut, p.a1_10);
        c.put(Theme.key_chat_outReplyLine, p.a1_200);
        c.put(Theme.key_chat_outReplyNameText, p.a1_100);
        c.put(Theme.key_chat_outReplyMessageText, p.a1_10);
        c.put(Theme.key_chat_outForwardedNameText, p.a1_100);
        c.put(Theme.key_chat_outSiteNameText, p.a1_100);
        c.put(Theme.key_chat_outViaBotNameText, p.a1_100);
        c.put(Theme.key_chat_messageLinkOut, p.a1_200);
        c.put(Theme.key_chat_outTimeText, p.a1_200);
        c.put(Theme.key_chat_outTimeSelectedText, p.a1_100);
        c.put(Theme.key_chat_outSentCheck, p.a1_100);
        c.put(Theme.key_chat_outSentCheckRead, p.a1_100);
        c.put(Theme.key_chat_outSentCheckSelected, p.a1_10);
        c.put(Theme.key_chat_outSentClock, p.a1_200);
        c.put(Theme.key_chat_outViews, p.a1_200);

        c.put(Theme.key_chat_messagePanelBackground, bgPrimary);
        c.put(Theme.key_chat_messagePanelText, textPrimary);
        c.put(Theme.key_chat_messagePanelHint, ColorUtils.setAlphaComponent(textSecondary, 175));
        c.put(Theme.key_chat_messagePanelIcons, textSecondary);
        c.put(Theme.key_chat_messagePanelSend, accent);
        c.put(Theme.key_chat_messagePanelCursor, accent);
        c.put(Theme.key_chat_messagePanelVoiceBackground, p.a1_600);
        c.put(Theme.key_chat_topPanelBackground, bgPrimary);
        c.put(Theme.key_chat_topPanelTitle, accent);
        c.put(Theme.key_chat_topPanelMessage, textSecondary);
        c.put(Theme.key_chat_topPanelLine, accent);
        c.put(Theme.key_chat_replyPanelName, accent);
        c.put(Theme.key_chat_replyPanelIcons, accent);
        c.put(Theme.key_chat_emojiPanelBackground, bgElevated);
        c.put(Theme.key_chat_emojiPanelIcon, textSecondary);
        c.put(Theme.key_chat_emojiBottomPanelIcon, textSecondary);
        c.put(Theme.key_chat_emojiPanelIconSelected, accent);
        c.put(Theme.key_chat_emojiPanelStickerPackSelectorLine, accent);
        c.put(Theme.key_chat_emojiPanelShadowLine, dividerColor);
        c.put(Theme.key_chat_goDownButton, bgElevated);
        c.put(Theme.key_chat_goDownButtonCounterBackground, accent);
        c.put(Theme.key_chat_goDownButtonCounter, accentOn);
        c.put(Theme.key_chat_unreadMessagesStartBackground, bgElevated);
        c.put(Theme.key_chat_unreadMessagesStartText, accent);
        c.put(Theme.key_chat_unreadMessagesStartArrowIcon, accent);
        c.put(Theme.key_chat_status, accent);
        c.put(Theme.key_profile_status, accent);
        c.put(Theme.key_profile_actionBackground, p.a1_600);
        c.put(Theme.key_profile_actionPressedBackground, p.a1_700);
        c.put(Theme.key_profile_creatorIcon, accent);
        c.put(Theme.key_profile_verifiedBackground, accentSoft);
        c.put(Theme.key_profile_verifiedCheck, accentOn);
        c.put(Theme.key_avatar_backgroundActionBarBlue, bgPrimary);
        c.put(Theme.key_avatar_actionBarIconBlue, textPrimary);
        c.put(Theme.key_avatar_subtitleInProfileBlue, textSecondary);
        c.put(Theme.key_player_background, bgPrimary);
        c.put(Theme.key_player_buttonActive, accent);
        c.put(Theme.key_player_progress, accent);
        c.put(Theme.key_inappPlayerBackground, bgPrimary);
        c.put(Theme.key_inappPlayerPlayPause, accent);
        c.put(Theme.key_iv_background, bgPrimary);
        c.put(Theme.key_iv_backgroundGray, bgElevated);
        c.put(Theme.key_iv_navigationBackground, bgPrimary);

        c.put(Theme.key_avatar_backgroundSaved, p.a1_500);
        c.put(Theme.key_avatar_background2Saved, p.a1_700);
        c.put(Theme.key_avatar_backgroundArchived, p.n2_700);
        c.put(Theme.key_avatar_backgroundArchivedHidden, p.a1_500);
        c.put(Theme.key_avatar_actionBarSelectorBlue, ColorUtils.setAlphaComponent(accent, 38));
        c.put(Theme.key_avatar_backgroundInProfileBlue, bgElevated2);

        c.put(Theme.key_profile_title, textPrimary);
        c.put(Theme.key_profile_tabText, textSecondary);
        c.put(Theme.key_profile_tabSelectedText, accent);
        c.put(Theme.key_profile_tabSelectedLine, accent);
        c.put(Theme.key_profile_tabSelector, ColorUtils.setAlphaComponent(accent, 34));
        c.put(Theme.key_profile_actionIcon, textPrimary);

        c.put(Theme.key_groupcreate_cursor, accent);
        c.put(Theme.key_groupcreate_hintText, p.n2_400);
        c.put(Theme.key_groupcreate_sectionText, textSecondary);
        c.put(Theme.key_groupcreate_spanBackground, bgElevated2);
        c.put(Theme.key_groupcreate_spanText, textPrimary);
        c.put(Theme.key_groupcreate_spanDelete, Color.WHITE);

        c.put(Theme.key_sharedMedia_linkPlaceholder, bgElevated2);
        c.put(Theme.key_sharedMedia_linkPlaceholderText, textSecondary);
        c.put(Theme.key_sharedMedia_photoPlaceholder, bgElevated);
        c.put(Theme.key_sharedMedia_startStopLoadIcon, accent);

        c.put(Theme.key_contextProgressOuter1, accent);
        c.put(Theme.key_contextProgressInner1, ColorUtils.setAlphaComponent(accent, 75));
        c.put(Theme.key_contextProgressOuter4, textPrimary);
        c.put(Theme.key_contextProgressInner4, p.n2_600);
        c.put(Theme.key_returnToCallBackground, p.a1_600);
        c.put(Theme.key_returnToCallMutedBackground, p.n2_700);
        c.put(Theme.key_undo_background, bgElevated2);
        c.put(Theme.key_undo_cancelColor, accent);
        c.put(Theme.key_undo_infoColor, textPrimary);
        c.put(Theme.key_player_actionBarTitle, textPrimary);
        c.put(Theme.key_player_actionBarSubtitle, textSecondary);
        c.put(Theme.key_player_actionBarItems, textPrimary);
        c.put(Theme.key_player_actionBarSelector, ColorUtils.setAlphaComponent(accent, 34));
        c.put(Theme.key_player_button, textPrimary);
        c.put(Theme.key_player_progressBackground, p.n2_700);
        c.put(Theme.key_player_progressCachedBackground, p.n2_600);
        c.put(Theme.key_player_time, textSecondary);
        c.put(Theme.key_stickers_menu, textSecondary);
        c.put(Theme.key_stickers_menuSelector, ColorUtils.setAlphaComponent(accent, 34));
        int storyGrad2 = ColorUtils.blendARGB(p.a3_500, Color.WHITE, 0.35f);
        c.put(Theme.key_stories_circle1, accent);
        c.put(Theme.key_stories_circle2, storyGrad2);
        c.put(Theme.key_stories_circle_dialog1, accent);
        c.put(Theme.key_stories_circle_dialog2, storyGrad2);
        c.put(Theme.key_files_folderIconBackground, p.a1_600);
        c.put(Theme.key_color_blue, accent);
        c.put(Theme.key_color_lightblue, accentSoft);

        c.put(Theme.key_chat_TextSelectionCursor, accent);
        c.put(Theme.key_chat_textSelectBackground, ColorUtils.setAlphaComponent(accent, 85));
        c.put(Theme.key_chat_linkSelectBackground, ColorUtils.setAlphaComponent(accent, 65));
        c.put(Theme.key_chat_selectedBackground, ColorUtils.setAlphaComponent(accent, 42));
        c.put(Theme.key_chat_inTextSelectionHighlight, ColorUtils.setAlphaComponent(accent, 75));
        c.put(Theme.key_chat_outTextSelectionHighlight, ColorUtils.setAlphaComponent(p.a1_100, 80));
        c.put(Theme.key_chat_attachActiveTab, accent);
        c.put(Theme.key_chat_attachUnactiveTab, textSecondary);
        c.put(Theme.key_chat_attachGalleryBackground, p.a1_600);
        c.put(Theme.key_chat_addContact, accent);
        c.put(Theme.key_chat_botSwitchToInlineText, accent);
        c.put(Theme.key_chat_fieldOverlayText, accent);
        c.put(Theme.key_chat_editMediaButton, accent);
        c.put(Theme.key_chat_inlineResultIcon, accent);
        c.put(Theme.key_chat_emojiPanelNewTrending, accent);
        c.put(Theme.key_chat_emojiPanelStickerSetNameHighlight, accent);
        c.put(Theme.key_chat_emojiPanelStickerPackSelector, ColorUtils.setAlphaComponent(accent, 30));
        c.put(Theme.key_chat_emojiSearchBackground, bgElevated2);
        c.put(Theme.key_chat_emojiSearchIcon, textSecondary);
        c.put(Theme.key_chat_inQuote, accent);
        c.put(Theme.key_chat_inPreviewLine, accent);
        c.put(Theme.key_chat_inPreviewInstantText, accent);
        c.put(Theme.key_chat_inInstant, accent);
        c.put(Theme.key_chat_inInstantSelected, p.a1_100);
        c.put(Theme.key_chat_inContactBackground, p.a1_600);
        c.put(Theme.key_chat_inLoaderSelected, accentSoft);
        c.put(Theme.key_chat_inVoiceSeekbar, p.n2_600);
        c.put(Theme.key_chat_inVoiceSeekbarSelected, ColorUtils.setAlphaComponent(accent, 110));
        c.put(Theme.key_chat_inAudioSeekbar, p.n2_600);
        c.put(Theme.key_chat_inAudioSeekbarSelected, ColorUtils.setAlphaComponent(accent, 110));
        c.put(Theme.key_chat_inAdminSelectedText, textSecondary);
        c.put(Theme.key_chat_inAudioDurationSelectedText, textSecondary);
        c.put(Theme.key_chat_inAudioPerformerSelectedText, textPrimary);
        c.put(Theme.key_chat_inContactPhoneSelectedText, textPrimary);
        c.put(Theme.key_chat_inFileInfoSelectedText, textSecondary);
        c.put(Theme.key_chat_inReplyMediaMessageSelectedText, textSecondary);
        c.put(Theme.key_chat_inSentClockSelected, accent);
        c.put(Theme.key_chat_inVenueInfoSelectedText, textSecondary);
        c.put(Theme.key_chat_inViewsSelected, textSecondary);
        c.put(Theme.key_chat_inMenuSelected, accent);
        c.put(Theme.key_chat_inReactionButtonBackground, accent);
        c.put(Theme.key_chat_inReactionButtonText, accent);
        c.put(Theme.key_chat_inReactionButtonTextSelected, accentOn);
        c.put(Theme.key_chat_reactionServiceButtonBackgroundSelected, accent);
        c.put(Theme.key_chat_reactionServiceButtonTextSelected, accentOn);
        c.put(Theme.key_chat_serviceBackground, ColorUtils.setAlphaComponent(isAmoled ? p.n2_900 : p.n2_800, 210));
        c.put(Theme.key_chat_serviceBackgroundSelected, ColorUtils.setAlphaComponent(p.n2_700, 235));
        c.put(Theme.key_chat_serviceText, textPrimary);
        c.put(Theme.key_chat_inBubbleShadow, isAmoled ? ColorUtils.setAlphaComponent(p.n2_600, 95) : ColorUtils.setAlphaComponent(Color.BLACK, 90));
        c.put(Theme.key_chat_outBubbleShadow, ColorUtils.setAlphaComponent(p.a1_300, isAmoled ? 85 : 55));
        c.put(Theme.key_chat_compact_reactionBackground, ColorUtils.setAlphaComponent(accent, 42));
        c.put(Theme.key_chat_compact_reactionBackgroundSelected, accent);
        c.put(Theme.key_chat_compact_reactionText, accent);
        c.put(Theme.key_chat_compact_reactionTextSelected, accentOn);
        c.put(Theme.key_featuredStickers_addButton, accent);
        c.put(Theme.key_featuredStickers_addButtonPressed, accentSoft);
        c.put(Theme.key_featuredStickers_buttonText, accentOn);
        c.put(Theme.key_chat_outQuote, p.a1_100);
        c.put(Theme.key_chat_outPreviewLine, p.a1_200);
        c.put(Theme.key_chat_outInstant, p.a1_100);
        c.put(Theme.key_chat_outInstantSelected, p.a1_100);
        c.put(Theme.key_chat_outContactBackground, p.a1_200);
        c.put(Theme.key_chat_outContactNameText, p.a1_100);
        c.put(Theme.key_chat_outContactPhoneText, p.a1_200);
        c.put(Theme.key_chat_outContactPhoneSelectedText, p.a1_200);
        c.put(Theme.key_chat_outAudioTitleText, p.a1_100);
        c.put(Theme.key_chat_outAudioDurationText, p.a1_200);
        c.put(Theme.key_chat_outAudioDurationSelectedText, p.a1_200);
        c.put(Theme.key_chat_outAudioPerformerText, p.a1_200);
        c.put(Theme.key_chat_outAudioPerformerSelectedText, p.a1_200);
        c.put(Theme.key_chat_outAudioSeekbar, ColorUtils.setAlphaComponent(p.a1_100, 110));
        c.put(Theme.key_chat_outAudioSeekbarSelected, ColorUtils.setAlphaComponent(p.a1_100, 110));
        c.put(Theme.key_chat_outVoiceSeekbar, ColorUtils.setAlphaComponent(p.a1_100, 110));
        c.put(Theme.key_chat_outVoiceSeekbarSelected, ColorUtils.setAlphaComponent(p.a1_100, 110));
        c.put(Theme.key_chat_outAudioSeekbarFill, p.a1_100);
        c.put(Theme.key_chat_outVoiceSeekbarFill, p.a1_100);
        c.put(Theme.key_chat_outAudioProgress, p.a1_100);
        c.put(Theme.key_chat_outAudioSelectedProgress, p.a1_100);
        c.put(Theme.key_chat_outLoader, p.a1_100);
        c.put(Theme.key_chat_outLoaderSelected, p.a1_100);
        c.put(Theme.key_chat_outFileBackground, ColorUtils.setAlphaComponent(p.a1_100, 42));
        c.put(Theme.key_chat_outFileBackgroundSelected, ColorUtils.setAlphaComponent(p.a1_100, 72));
        c.put(Theme.key_chat_outFileNameText, p.a1_10);
        c.put(Theme.key_chat_outFileInfoText, p.a1_200);
        c.put(Theme.key_chat_outFileInfoSelectedText, p.a1_200);
        c.put(Theme.key_chat_outFileProgress, p.a1_100);
        c.put(Theme.key_chat_outFileProgressSelected, p.a1_100);
        c.put(Theme.key_chat_outCodeBackground, ColorUtils.setAlphaComponent(Color.BLACK, 45));
        c.put(Theme.key_chat_outMenu, p.a1_200);
        c.put(Theme.key_chat_outMenuSelected, p.a1_200);
        c.put(Theme.key_chat_outViewsSelected, p.a1_200);
        c.put(Theme.key_chat_outSentClockSelected, p.a1_200);
        c.put(Theme.key_chat_outReplyMediaMessageText, p.a1_200);
        c.put(Theme.key_chat_outReplyMediaMessageSelectedText, p.a1_200);
        c.put(Theme.key_chat_outVenueInfoText, p.a1_200);
        c.put(Theme.key_chat_outVenueInfoSelectedText, p.a1_200);
        c.put(Theme.key_chat_outReactionButtonBackground, p.a1_100);
        c.put(Theme.key_chat_outReactionButtonText, p.a1_10);
        c.put(Theme.key_chat_outReactionButtonTextSelected, accentOn);
        c.put(Theme.key_chat_recordVoiceCancel, accent);
        c.put(Theme.key_chat_recordedVoiceBackground, p.a1_600);
        c.put(Theme.key_chat_recordedVoiceDarkerBackground, p.a1_700);
        c.put(Theme.key_chat_recordedVoiceProgress, p.a1_200);
        c.put(Theme.key_chat_msgIvButtonPrimaryIn, accent);
        c.put(Theme.key_chat_msgIvButtonPrimaryInPressed, accentSoft);
        c.put(Theme.key_chat_msgIvButtonPrimaryOut, accent);
        c.put(Theme.key_chat_msgIvButtonPrimaryOutPressed, accentSoft);
        c.put(Theme.key_chat_msgIvButtonDefaultInlineInText, accent);
        c.put(Theme.key_chat_gifSaveHintBackground, bgElevated2);
        c.put(Theme.key_chat_gifSaveHintText, textPrimary);
    }

    private static final class Palette {
        final int a1_10, a1_50, a1_100, a1_200, a1_300, a1_500, a1_600, a1_700, a1_800, a1_900;
        final int a2_500;
        final int a3_500;
        final int n1_10, n1_50, n1_100, n1_800, n1_900, n1_1000;
        final int n2_50, n2_100, n2_200, n2_300, n2_400, n2_500, n2_600, n2_700, n2_800, n2_900;

        private Palette(
                int a1_10, int a1_50, int a1_100, int a1_200, int a1_300, int a1_500, int a1_600, int a1_700, int a1_800, int a1_900,
                int a2_500, int a3_500,
                int n1_10, int n1_50, int n1_100, int n1_800, int n1_900, int n1_1000,
                int n2_50, int n2_100, int n2_200, int n2_300, int n2_400, int n2_500, int n2_600, int n2_700, int n2_800, int n2_900
        ) {
            this.a1_10 = a1_10;
            this.a1_50 = a1_50;
            this.a1_100 = a1_100;
            this.a1_200 = a1_200;
            this.a1_300 = a1_300;
            this.a1_500 = a1_500;
            this.a1_600 = a1_600;
            this.a1_700 = a1_700;
            this.a1_800 = a1_800;
            this.a1_900 = a1_900;
            this.a2_500 = a2_500;
            this.a3_500 = a3_500;
            this.n1_10 = n1_10;
            this.n1_50 = n1_50;
            this.n1_100 = n1_100;
            this.n1_800 = n1_800;
            this.n1_900 = n1_900;
            this.n1_1000 = n1_1000;
            this.n2_50 = n2_50;
            this.n2_100 = n2_100;
            this.n2_200 = n2_200;
            this.n2_300 = n2_300;
            this.n2_400 = n2_400;
            this.n2_500 = n2_500;
            this.n2_600 = n2_600;
            this.n2_700 = n2_700;
            this.n2_800 = n2_800;
            this.n2_900 = n2_900;
        }

        static Palette load(Context context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && context != null) {
                return new Palette(
                        getColor(context, android.R.color.system_accent1_10, 0xFFFCFAFF),
                        getColor(context, android.R.color.system_accent1_50, 0xFFF3EEFF),
                        getColor(context, android.R.color.system_accent1_100, 0xFFEADDFF),
                        getColor(context, android.R.color.system_accent1_200, 0xFFD0BCFF),
                        getColor(context, android.R.color.system_accent1_300, 0xFFB69DF8),
                        getColor(context, android.R.color.system_accent1_500, 0xFF7F67BE),
                        getColor(context, android.R.color.system_accent1_600, 0xFF6750A4),
                        getColor(context, android.R.color.system_accent1_700, 0xFF4F378B),
                        getColor(context, android.R.color.system_accent1_800, 0xFF381E72),
                        getColor(context, android.R.color.system_accent1_900, 0xFF21005D),
                        getColor(context, android.R.color.system_accent2_500, 0xFF7A7289),
                        getColor(context, android.R.color.system_accent3_500, 0xFF986977),
                        getColor(context, android.R.color.system_neutral1_10, 0xFFFEF7FF),
                        getColor(context, android.R.color.system_neutral1_50, 0xFFF5EFF7),
                        getColor(context, android.R.color.system_neutral1_100, 0xFFEAE5EE),
                        getColor(context, android.R.color.system_neutral1_800, 0xFF322F35),
                        getColor(context, android.R.color.system_neutral1_900, 0xFF1C1B1F),
                        getColor(context, android.R.color.system_neutral1_1000, 0xFF000000),
                        getColor(context, android.R.color.system_neutral2_50, 0xFFF3EDF7),
                        getColor(context, android.R.color.system_neutral2_100, 0xFFE7E0EC),
                        getColor(context, android.R.color.system_neutral2_200, 0xFFCCC5D0),
                        getColor(context, android.R.color.system_neutral2_300, 0xFFAEA9B4),
                        getColor(context, android.R.color.system_neutral2_400, 0xFF938F99),
                        getColor(context, android.R.color.system_neutral2_500, 0xFF79747E),
                        getColor(context, android.R.color.system_neutral2_600, 0xFF605B65),
                        getColor(context, android.R.color.system_neutral2_700, 0xFF49454F),
                        getColor(context, android.R.color.system_neutral2_800, 0xFF322E38),
                        getColor(context, android.R.color.system_neutral2_900, 0xFF1D1A22)
                );
            }
            // Fallback Material You baseline palette for Android < 12
            return new Palette(
                    0xFFFCFAFF, 0xFFF3EEFF, 0xFFEADDFF, 0xFFD0BCFF, 0xFFB69DF8, 0xFF7F67BE, 0xFF6750A4, 0xFF4F378B, 0xFF381E72, 0xFF21005D,
                    0xFF7A7289, 0xFF986977,
                    0xFFFEF7FF, 0xFFF5EFF7, 0xFFEAE5EE, 0xFF322F35, 0xFF1C1B1F, 0xFF000000,
                    0xFFF3EDF7, 0xFFE7E0EC, 0xFFCCC5D0, 0xFFAEA9B4, 0xFF938F99, 0xFF79747E, 0xFF605B65, 0xFF49454F, 0xFF322E38, 0xFF1D1A22
            );
        }

        private static int getColor(Context context, @ColorRes int resId, int fallback) {
            try {
                return ContextCompat.getColor(context, resId);
            } catch (Throwable ignore) {
                return fallback;
            }
        }
    }
}
