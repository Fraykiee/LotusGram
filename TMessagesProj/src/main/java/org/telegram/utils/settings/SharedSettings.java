package org.telegram.utils.settings;

import android.app.Activity;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.SimpleActionBarDoneButton;
import org.telegram.utils.recorder.round.RoundVideoSession;
import org.telegram.utils.recorder.audio.AudioRecordingSession;

public final class SharedSettings {

    public static final BooleanSetting audioRecorderV2Enabled =
        BooleanSetting.of("audio_recorder_v2_enabled", BuildConfig.DEBUG_VERSION);

    public static final EnumSetting<AudioRecordingSession.NoiseSuppression> audioRecorderNoiseSuppression =
        EnumSetting.of("audio_recorder_noise_suppression", AudioRecordingSession.NoiseSuppression.DISABLED);

    public static final BooleanSetting roundVideoCamera2Enabled =
        BooleanSetting.of("round_video_camera2_enabled", true);
    public static final EnumSetting<RoundVideoSession.OutputResolution> roundVideoOutputResolution =
        EnumSetting.of("round_video_output_resolution", RoundVideoSession.OutputResolution.P480);

    public static final EnumSetting<RoundVideoSession.CameraResolution> roundVideoCameraResolution =
        EnumSetting.of("round_video_camera_resolution", RoundVideoSession.CameraResolution.HIGH);

    public static final EnumSetting<RoundVideoSession.FrameRate> roundVideoFrameRate =
        EnumSetting.of("round_video_frame_rate", RoundVideoSession.FrameRate.FPS_30);

    public static final IntSetting roundVideoVideoBitrate =
        IntSetting.of("round_video_video_bitrate", 1_200_000);

    public static final BooleanSetting roundVideoComposition =
        BooleanSetting.of("round_video_composition", true);

    public static final EnumSetting<RoundVideoSession.CameraFacing> roundVideoLastCamera =
        EnumSetting.of("round_video_last_camera", RoundVideoSession.CameraFacing.FRONT);

    public static final BooleanSetting roundVideoStartRear =
        BooleanSetting.of("lotus_round_video_start_rear", false);

    public static final BooleanSetting roundVideoAskCameraBeforeRecord =
        BooleanSetting.of("lotus_round_video_ask_camera", false);

    public static final BooleanSetting chatListLastSeenDot =
        BooleanSetting.of("lotus_chat_list_last_seen_dot", false);

    public static final StringSetting lotusIconPack =
        StringSetting.of("lotus_icon_pack", "default");

    public static final BooleanSetting lotusAutoTranslateIncoming =
        BooleanSetting.of("lotus_auto_translate_incoming", false);

    public static final BooleanSetting lotusAutoTranslateOutgoing =
        BooleanSetting.of("lotus_auto_translate_outgoing", false);

    public static final StringSetting lotusDeeplApiKey =
        StringSetting.of("lotus_deepl_api_key", "");

    public static final IntSetting lotusSnowIntensity =
        IntSetting.of("lotus_snow_intensity", 1);

    // 0=Snow, 1=Lotus Petals, 2=Autumn Leaves, 3=Rain, 4=Stars
    public static final IntSetting lotusAtmosphereEffect =
        IntSetting.of("lotus_atmosphere_effect", 0);

    // Custom UI font: "default", "system", "mono", "serif", or filename in files/fonts/
    public static final StringSetting lotusCustomFont =
        StringSetting.of("lotus_custom_font", "default");

    // Auto-burn own sent messages: 0=Off, 10, 30, 60, 300 seconds
    public static final IntSetting lotusAutoBurnSeconds =
        IntSetting.of("lotus_auto_burn_seconds", 0);

    // Whisper / Groq voice & round-video transcription API key
    public static final StringSetting lotusWhisperApiKey =
        StringSetting.of("lotus_whisper_api_key", "");

    public static final StringSetting lotusWhisperEndpoint =
        StringSetting.of("lotus_whisper_endpoint", "https://api.groq.com/openai/v1/audio/transcriptions");

    // Bypass noforwards restriction for copying & saving protected content
    public static final BooleanSetting lotusBypassNoForwards =
        BooleanSetting.of("lotus_bypass_no_forwards", false);

    // Save self-destructing / view-once voice messages, round videos, photos, and videos
    public static final BooleanSetting lotusSaveTtlMedia =
        BooleanSetting.of("lotus_save_ttl_media", false);

    // Use Yandex Maps tiles (EPSG:3395) instead of OpenStreetMap in the built-in map view
    public static final BooleanSetting lotusUseYandexMaps =
        BooleanSetting.of("lotus_use_yandex_maps", false);

    // Hide News tab in main bottom bar (long-press News tab or toggle in Navigation settings)
    public static final BooleanSetting hideNewsTab =
        BooleanSetting.of("lotus_hide_news_tab", false);

    // Round video real-time GL effect: 0=None, 1=Noir, 2=Sepia, 3=Frost, 4=Warm, 5=Neon, 6=Vignette
    public static final IntSetting lotusRoundVideoEffect =
        IntSetting.of("lotus_round_video_effect", 0);

    // Built-in TG WS Proxy (MTProto over WSS)
    public static final BooleanSetting lotusWsProxyEnabled =
        BooleanSetting.of("lotus_ws_proxy_enabled", false);

    public static final IntSetting lotusWsProxyPort =
        IntSetting.of("lotus_ws_proxy_port", 1443);

    public static final StringSetting lotusWsProxyCustomHost =
        StringSetting.of("lotus_ws_proxy_custom_host", "");

    public static final EnumSetting<SimpleActionBarDoneButton.Style> headerDoneButtonStyle =
        EnumSetting.of("header_done_button_style", SimpleActionBarDoneButton.Style.GLASS);

    public static final EnumSetting<SimpleActionBarDoneButton.Shape> headerDoneButtonShape =
        EnumSetting.of("header_done_button_shape", SimpleActionBarDoneButton.Shape.TEXT);

    public static final BooleanSetting roundNumbers =
        BooleanSetting.of("lotus_round_numbers", false);

    public static final BooleanSetting formatTimeWithSeconds =
        BooleanSetting.of("lotus_format_time_with_seconds", false);

    public static final BooleanSetting autoSendHighQuality =
        BooleanSetting.of("lotus_auto_send_hd", false);

    public enum AnimationStyle {
        SPRING,
        SILKY,
        DEFAULT
    }

    public enum StickerShape {
        DEFAULT,
        ROUNDED,
        MESSAGE
    }

    public enum DoubleTapAction {
        REACTION,
        REPLY,
        COPY,
        FORWARD,
        EDIT,
        DELETE,
        NONE
    }

    public enum BackgroundNotifStyle {
        KAOMOJI,
        CUSTOM,
        LIVE_STATUS,
        MINIMAL
    }

    public enum CameraEngine {
        CAMERA2,
        CAMERAX,
        CAMERA1
    }

    public enum DeletedMarkStyle {
        TRASH,
        GHOST,
        LOTUS,
        TEXT
    }

    public enum TabletMode {
        AUTO,
        ALWAYS,
        NEVER
    }

    public enum SwipeMessageAction {
        REPLY,
        FORWARD,
        COPY,
        EDIT,
        DELETE,
        NONE
    }

    public enum ChannelBottomButton {
        DEFAULT,
        DISCUSS,
        HIDE
    }

    public enum DownloadSpeedBoost {
        OFF,
        FAST,
        ULTRA
    }

    public enum TitleTextMode {
        LOTUS,
        NAME,
        USERNAME,
        CUSTOM
    }

    public enum TranslateDisplayMode {
        INLINE,
        SHEET
    }

    public enum TranslateProvider {
        GOOGLE,
        DEEPL,
        YANDEX,
        LINGVA,
        TELEGRAM
    }

    public static final BooleanSetting hidePhoneNumber =
        BooleanSetting.of("lotus_hide_phone", false);

    public static final BooleanSetting hideGramBalance =
        BooleanSetting.of("lotus_hide_gram_balance", false);

    public static final BooleanSetting musicRpcEnabled =
        BooleanSetting.of("lotus_music_rpc_enabled", false);

    public static final BooleanSetting musicRpcHideInGhost =
        BooleanSetting.of("lotus_music_rpc_hide_in_ghost", true);

    public static final BooleanSetting showIdAndDc =
        BooleanSetting.of("lotus_show_id_dc", false);

    public static final EnumSetting<AnimationStyle> animationStyle =
        EnumSetting.of("lotus_animation_style", AnimationStyle.SPRING);

    public static final BooleanSetting easySwipeBack =
        BooleanSetting.of("lotus_easy_swipe_back", true);

    public static final BooleanSetting quickMenuDock =
        BooleanSetting.of("lotus_quick_menu_dock", true);

    public static final BooleanSetting quickMenuReply =
        BooleanSetting.of("lotus_quick_menu_reply", true);

    public static final BooleanSetting quickMenuCopy =
        BooleanSetting.of("lotus_quick_menu_copy", true);

    public static final BooleanSetting quickMenuForward =
        BooleanSetting.of("lotus_quick_menu_forward", false);

    public static final BooleanSetting quickMenuEdit =
        BooleanSetting.of("lotus_quick_menu_edit", true);

    public static final BooleanSetting quickMenuDelete =
        BooleanSetting.of("lotus_quick_menu_delete", true);

    public static final BooleanSetting quickMenuTranslate =
        BooleanSetting.of("lotus_quick_menu_translate", false);

    public static final BooleanSetting quickMenuKeepInMenu =
        BooleanSetting.of("lotus_quick_menu_keep_in_menu", false);

    public static final EnumSetting<DoubleTapAction> doubleTapAction =
        EnumSetting.of("lotus_double_tap_action", DoubleTapAction.REACTION);

    public static final BooleanSetting hideStories =
        BooleanSetting.of("lotus_hide_stories", false);

    public static final BooleanSetting backgroundService =
        BooleanSetting.of("lotus_background_service", false);

    public static final EnumSetting<BackgroundNotifStyle> backgroundNotifStyle =
        EnumSetting.of("lotus_bg_notif_style_v2", BackgroundNotifStyle.KAOMOJI);

    public static final IntSetting backgroundKaomojiIndex =
        IntSetting.of("lotus_bg_kaomoji_index", 0);

    public static final StringSetting backgroundNotifCustomText =
        StringSetting.of("lotus_bg_notif_custom_text", "");

    public static final FloatSetting swipeBackAmplitude =
        FloatSetting.of("lotus_swipe_back_amplitude", 1.0f);

    public static final BooleanSetting translucentDeleted =
        BooleanSetting.of("lotus_translucent_deleted", false);

    public static final EnumSetting<DeletedMarkStyle> deletedMarkStyle =
        EnumSetting.of("lotus_deleted_mark_style", DeletedMarkStyle.TRASH);

    public static final IntSetting deletedMarkColor =
        IntSetting.of("lotus_deleted_mark_color", 0xFF9C5BFF);

    public static final EnumSetting<TabletMode> tabletMode =
        EnumSetting.of("lotus_tablet_mode", TabletMode.AUTO);

    public static final BooleanSetting hideBottomNavBar =
        BooleanSetting.of("lotus_hide_bottom_nav", false);

    public static final BooleanSetting hideNavLabels =
        BooleanSetting.of("lotus_hide_nav_labels", false);

    public static final EnumSetting<DoubleTapAction> doubleTapIncomingAction =
        EnumSetting.of("lotus_dt_incoming", DoubleTapAction.REACTION);

    public static final EnumSetting<DoubleTapAction> doubleTapOutgoingAction =
        EnumSetting.of("lotus_dt_outgoing", DoubleTapAction.REACTION);

    public static final EnumSetting<SwipeMessageAction> swipeMessageAction =
        EnumSetting.of("lotus_swipe_message_action", SwipeMessageAction.REPLY);

    public static final BooleanSetting wideChannelPosts =
        BooleanSetting.of("lotus_wide_channel_posts", false);

    public static final BooleanSetting hideGreetingSticker =
        BooleanSetting.of("lotus_hide_greeting_sticker", false);

    public static final EnumSetting<ChannelBottomButton> channelBottomButton =
        EnumSetting.of("lotus_channel_bottom_btn", ChannelBottomButton.DEFAULT);

    public static final BooleanSetting localPremium =
        BooleanSetting.of("lotus_local_premium", false);

    public static final BooleanSetting disableAds =
        BooleanSetting.of("lotus_disable_ads", true);

    public static final BooleanSetting ghostStatusInDialogs =
        BooleanSetting.of("lotus_ghost_status_dialogs", false);

    public static final EnumSetting<CameraEngine> cameraEngine =
        EnumSetting.of("lotus_camera_engine", CameraEngine.CAMERA2);

    public static final BooleanSetting seamlessCameraSwitch =
        BooleanSetting.of("lotus_seamless_camera_switch", true);

    public static final BooleanSetting roundVideoZoomPresets =
        BooleanSetting.of("lotus_round_zoom_presets", true);

    public static final BooleanSetting roundVideoMirrorFront =
        BooleanSetting.of("lotus_round_mirror_front", true);

    public static final BooleanSetting roundVideoStabilization =
        BooleanSetting.of("lotus_round_stabilization", true);

    public static final BooleanSetting lotusModernPlayer =
        BooleanSetting.of("lotus_modern_player", false);

    public static final BooleanSetting playerAmbientGlow =
        BooleanSetting.of("lotus_player_ambient_glow", false);

    public static final BooleanSetting hideKeyboardOnScroll =
        BooleanSetting.of("lotus_hide_keyboard_scroll", false);

    public static final BooleanSetting confirmCalls =
        BooleanSetting.of("lotus_confirm_calls", false);

    public static final IntSetting lotusAccentColor =
        IntSetting.of("lotus_ui_accent_color", 0);

    private static volatile boolean legacyAccentMigrated;

    public static void migrateLegacyAccentIfNeeded() {
        if (legacyAccentMigrated || ApplicationLoader.applicationContext == null) {
            return;
        }
        legacyAccentMigrated = true;
        try {
            android.content.SharedPreferences sp = SettingsPreferences.get();
            if (!sp.getBoolean("lotus_accent_theme_migrated_v1", false)) {
                int saved = sp.getInt("lotus_ui_accent_color", 0);
                if (saved == 0xFFE974B4 || saved == 0xFFEC72AE) {
                    lotusAccentColor.set(0);
                }
                sp.edit().putBoolean("lotus_accent_theme_migrated_v1", true).apply();
            }
        } catch (Throwable ignore) {
        }
    }

    public static final BooleanSetting hideContactsTab =
        BooleanSetting.of("lotus_hide_contacts_tab", false);

    public static final IntSetting stickerSize =
        IntSetting.of("lotus_sticker_size", 14);

    public static final EnumSetting<StickerShape> stickerShape =
        EnumSetting.of("lotus_sticker_shape", StickerShape.DEFAULT);

    public static final BooleanSetting predictiveSwipeBack =
        BooleanSetting.of("lotus_predictive_swipe_back", true);

    public static final BooleanSetting filterZalgo =
        BooleanSetting.of("lotus_filter_zalgo", false);

    public static final BooleanSetting disableNotificationDelay =
        BooleanSetting.of("lotus_disable_notif_delay", false);

    public static final EnumSetting<DownloadSpeedBoost> downloadSpeedBoost =
        EnumSetting.of("lotus_download_speed_boost", DownloadSpeedBoost.OFF);

    public static final BooleanSetting uploadSpeedBoost =
        BooleanSetting.of("lotus_upload_speed_boost", false);

    public static final IntSetting avatarCorners =
        IntSetting.of("lotus_avatar_corners", 28);

    public static final BooleanSetting forceSnow =
        BooleanSetting.of("lotus_force_snow", false);

    public static final BooleanSetting hideActionBarStatus =
        BooleanSetting.of("lotus_hide_ab_status", false);

    public static final BooleanSetting hideFab =
        BooleanSetting.of("lotus_hide_fab", false);

    public static final BooleanSetting hideAllChatsTab =
        BooleanSetting.of("lotus_hide_all_chats_tab", false);

    public static final EnumSetting<TitleTextMode> titleTextMode =
        EnumSetting.of("lotus_title_text_mode", TitleTextMode.LOTUS);

    public static final StringSetting customTitleText =
        StringSetting.of("lotus_custom_title_text", "");

    public static final BooleanSetting unlimitedRecentStickers =
        BooleanSetting.of("lotus_unlimited_recent_stickers", false);

    public static final BooleanSetting replaceEditedWithIcon =
        BooleanSetting.of("lotus_replace_edited_icon", false);

    public static final BooleanSetting hideShareButton =
        BooleanSetting.of("lotus_hide_share_button", false);

    public static final BooleanSetting commaAfterMention =
        BooleanSetting.of("lotus_comma_after_mention", false);

    public static final BooleanSetting hideSendAsButton =
        BooleanSetting.of("lotus_hide_send_as_button", false);

    public static final BooleanSetting roundVideoStaticZoom =
        BooleanSetting.of("lotus_round_static_zoom", false);

    public static final IntSetting doubleTapSeekDuration =
        IntSetting.of("lotus_double_tap_seek_sec", 10);

    public static final BooleanSetting unmuteVideoWithVolume =
        BooleanSetting.of("lotus_unmute_video_volume", false);

    public static final BooleanSetting lotusTranslatorEnabled =
        BooleanSetting.of("lotus_translator_enabled", true);

    public static final StringSetting lotusTranslateFromLang =
        StringSetting.of("lotus_translate_from_lang", "auto");

    public static final StringSetting lotusTranslateToLang =
        StringSetting.of("lotus_translate_to_lang", "");

    public static final EnumSetting<TranslateDisplayMode> lotusTranslateDisplayMode =
        EnumSetting.of("lotus_translate_display_mode", TranslateDisplayMode.INLINE);

    public static final EnumSetting<TranslateProvider> lotusTranslateProvider =
        EnumSetting.of("lotus_translate_provider", TranslateProvider.GOOGLE);

    public static final BooleanSetting lotusPluginsEnabled =
        BooleanSetting.of("lotus_plugins_enabled", false);

    public static final BooleanSetting lotusPluginsSafeMode =
        BooleanSetting.of("lotus_plugins_safe_mode", false);

    // Round Video live burst effects settings
    public static final IntSetting lotusRoundBurstDurationMs =
        IntSetting.of("lotus_round_burst_duration_ms", 3500);

    public static final IntSetting lotusRoundBurstOrigin =
        IntSetting.of("lotus_round_burst_origin", 0);

    public static final IntSetting lotusRoundBurstDensity =
        IntSetting.of("lotus_round_burst_density", 1);

    public static final IntSetting lotusRoundBurstScale =
        IntSetting.of("lotus_round_burst_scale", 1);

    public static final BooleanSetting lotusRoundBurstSoundEnabled =
        BooleanSetting.of("lotus_round_burst_sound_enabled", true);

    public static final IntSetting lotusRoundBurstSoundVolume =
        IntSetting.of("lotus_round_burst_sound_volume", 80);

    public static final BooleanSetting lotusRoundBurstComboMode =
        BooleanSetting.of("lotus_round_burst_combo_mode", true);

    public static float getStickerSizeScale() {
        int val = Math.max(4, Math.min(20, stickerSize.get()));
        // 4 -> 0.45x, 14 -> 1.0x (default), 20 -> 1.33x
        return 0.45f + (val - 4) * (0.55f / 10f);
    }

    private static volatile int cachedBubbleRadius = -1;

    public static void resetCachedBubbleRadius() {
        cachedBubbleRadius = -1;
    }

    public static int getBubbleRadius() {
        int cached = cachedBubbleRadius;
        if (cached >= 0) {
            return cached;
        }
        int resolved;
        if (SettingsPreferences.get().contains("lotus_bubble_radius")) {
            int saved = SettingsPreferences.get().getInt("lotus_bubble_radius", SharedConfig.bubbleRadius);
            resolved = Math.max(0, Math.min(22, saved));
            if (SharedConfig.bubbleRadius != resolved) {
                SharedConfig.bubbleRadius = resolved;
            }
        } else {
            resolved = Math.max(0, Math.min(22, SharedConfig.bubbleRadius));
        }
        cachedBubbleRadius = resolved;
        return resolved;
    }

    public static void setBubbleRadius(int radiusDp) {
        int clamped = Math.max(0, Math.min(22, radiusDp));
        cachedBubbleRadius = clamped;
        SharedConfig.bubbleRadius = clamped;
        SettingsPreferences.get().edit().putInt("lotus_bubble_radius", clamped).apply();
        ApplicationLoader.applicationContext
            .getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
            .edit()
            .putInt("bubbleRadius", clamped)
            .apply();
    }

    public static void toggleAutoSendHighQuality() {
        autoSendHighQuality.toggle();
        SharedConfig.photoHighQualityDefault = autoSendHighQuality.get();
        ApplicationLoader.applicationContext
            .getSharedPreferences("mainconfig", Activity.MODE_PRIVATE)
            .edit()
            .putBoolean("photoHighQualityDefault", SharedConfig.photoHighQualityDefault)
            .apply();
    }

    private SharedSettings() {
    }
}
