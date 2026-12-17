package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.RadioColorCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.FilterController;
import org.telegram.utils.lotus.GhostController;
import org.telegram.utils.lotus.LotusIconPackManager;
import org.telegram.utils.lotus.LotusTranslatorController;
import org.telegram.utils.lotus.SpyController;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Main LotusGram settings hub organized into modern cards with live quick-status chips.
 */
public class LotusSettingsActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_HERO = 1;
    private static final int ID_GHOST = 2;
    private static final int ID_SPY = 3;
    private static final int ID_FILTERS = 4;
    private static final int ID_APPEARANCE = 5;
    private static final int ID_CHATS = 6;
    private static final int ID_CAMERA = 7;
    private static final int ID_GENERAL = 8;
    private static final int ID_TRANSLATOR = 9;
    private static final int ID_PLUGINS = 10;
    private static final int ID_ICON_PACKS = 11;
    private static final int ID_SNOW_VIBE = 12;
    private static final int ID_ATMOSPHERE_STYLE = 13;
    private static final int ID_CUSTOM_FONT = 14;
    private static final int ID_WS_PROXY = 15;
    private static final int ID_WS_PROXY_HOST = 16;
    private static final int ID_BYPASS_NOFORWARDS = 17;
    private static final int ID_WHISPER_KEY = 18;
    private static final int ID_PROXY = 19;
    private static final int ID_SUPPORT = 20;
    private static final int ID_SEARCH_MENU = 99;
    private static final int ID_SEARCH_RESULT_BASE = 1000;

    private static final class SearchEntry {
        final String title;
        final String subtitle;
        final String keywords;
        final int iconRes;
        final int color;
        final int targetId;

        SearchEntry(String title, String subtitle, String keywords, int iconRes, int color, int targetId) {
            this.title = title;
            this.subtitle = subtitle;
            this.keywords = keywords.toLowerCase(Locale.ROOT);
            this.iconRes = iconRes;
            this.color = color;
            this.targetId = targetId;
        }
    }

    private String searchQuery = "";
    private boolean isSearching = false;
    private final ArrayList<SearchEntry> searchIndex = new ArrayList<>();
    private final ArrayList<SearchEntry> searchResults = new ArrayList<>();

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusGhostUpdated);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusFiltersUpdated);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusPluginsUpdated);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.reloadInterface);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusGhostUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusFiltersUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusPluginsUpdated);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.reloadInterface);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (listView != null && listView.adapter != null) {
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
        buildSearchIndex();
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawingMode(RecyclerListView.SectionsDrawingMode.FULL_BACKGROUND);
        listView.setSectionsDrawBackground(true);

        if (actionBar != null) {
            ActionBarMenu menu = actionBar.createMenu();
            ActionBarMenuItem searchItem = menu.addItem(ID_SEARCH_MENU, R.drawable.outline_header_search)
                    .setIsSearchField(true)
                    .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                        @Override
                        public void onSearchExpand() {
                            isSearching = true;
                            updateSearchResults("");
                        }

                        @Override
                        public void onSearchCollapse() {
                            isSearching = false;
                            searchQuery = "";
                            searchResults.clear();
                            if (listView != null && listView.adapter != null) {
                                listView.adapter.update(true);
                            }
                        }

                        @Override
                        public void onTextChanged(android.widget.EditText editText) {
                            String q = editText != null && editText.getText() != null ? editText.getText().toString() : "";
                            updateSearchResults(q);
                        }
                    });
            searchItem.setSearchFieldHint(getString(R.string.LotusSearchHint));
        }
        return fragmentView;
    }

    private void buildSearchIndex() {
        searchIndex.clear();
        searchIndex.add(new SearchEntry(getString(R.string.LotusGhostTitle), getString(R.string.LotusHubGhostDesc),
                "ghost призрак невидимка онлайн статус читалка истории typing печатает отложенная отправка",
                R.drawable.ic_lotus_ghost, 0xFF9C5BFF, ID_GHOST));
        searchIndex.add(new SearchEntry(getString(R.string.LotusSpyTitle), getString(R.string.LotusHubSpyDesc),
                "spy шпион удаленные сообщения история редактирования архив last seen прочитано",
                R.drawable.ic_lotus_spy, 0xFF5D7DF5, ID_SPY));
        searchIndex.add(new SearchEntry(getString(R.string.LotusFiltersTitle), getString(R.string.LotusHubFiltersDesc),
                "filters фильтры regex ключевые слова shadowban теневой бан zalgo заблокированные",
                R.drawable.ic_lotus_filter, 0xFFE66A4E, ID_FILTERS));
        searchIndex.add(new SearchEntry(getString(R.string.LotusIconPacksTitle), getString(R.string.LotusHubIconPacksDesc),
                "icons iconpack иконпаки иконки solar neon winter minimal lotusicons",
                R.drawable.ic_lotus_iconpacks, 0xFF38BDF8, ID_ICON_PACKS));
        searchIndex.add(new SearchEntry(getString(R.string.LotusSnowVibeTitle), getString(R.string.LotusSnowVibeInfo),
                "snow снег снежки зима снежный вайб лепестки лотоса сакура листья дождь звезды метель интенсивность",
                R.drawable.ic_lotus_snow, 0xFF60A5FA, ID_APPEARANCE));
        searchIndex.add(new SearchEntry(getString(R.string.LotusAtmosphereStyleTitle), getString(R.string.LotusAtmosphereStyleInfo),
                "эффекты атмосфера снег сакура лотос листья дождь звезды интенсивность метель",
                R.drawable.ic_lotus_round_fx, 0, ID_APPEARANCE));
        searchIndex.add(new SearchEntry(getString(R.string.LotusCustomFontTitle), getString(R.string.LotusCustomFontInfo),
                "font шрифт ttf otf mono serif system кастомный шрифт",
                R.drawable.ic_lotus_font, 0xFF9C5BFF, ID_APPEARANCE));
        searchIndex.add(new SearchEntry(getString(R.string.LotusProxyTitle), getString(R.string.LotusHubProxyDesc),
                "proxy прокси socks5 mtproto ws wss websocket tg ws proxy обход блокировок",
                R.drawable.ic_lotus_ws_proxy, 0xFF2EB88B, ID_PROXY));
        searchIndex.add(new SearchEntry(getString(R.string.LotusWsProxyTitle), getString(R.string.LotusWsProxyInfo),
                "ws proxy wss websocket tg ws proxy обход блокировок cloudflare прокси",
                R.drawable.ic_lotus_ws_proxy, 0xFF2EB88B, ID_WS_PROXY));
        searchIndex.add(new SearchEntry(getString(R.string.LotusSupportTitle), getString(R.string.LotusHubSupportDesc),
                "support donate поддержать донат реквизиты карта помощь разработка",
                R.drawable.filled_gift_simple, 0, ID_SUPPORT));
        searchIndex.add(new SearchEntry(getString(R.string.LotusBypassNoForwardsTitle), getString(R.string.LotusBypassNoForwardsInfo),
                "noforwards запрет копирования скачивание защищенного контента сохранение",
                R.drawable.ic_lotus_bypass_forward, 0xFFE66A4E, ID_SPY));
        searchIndex.add(new SearchEntry(getString(R.string.LotusSpySaveTtlTitle), getString(R.string.LotusSpySaveTtlInfo),
                "ttl истекающие голосовые гс одноразовые исчезающие уничтожающиеся фото видео кружки",
                R.drawable.ic_lotus_ttl_save, 0xFF2EB88B, ID_SPY));
        searchIndex.add(new SearchEntry(getString(R.string.LotusWhisperApiKeyTitle), getString(R.string.LotusWhisperApiKeyInfo),
                "whisper groq расшифровка голосовых кружков без премиум stt",
                R.drawable.ic_lotus_whisper, 0xFF42A5F5, ID_WHISPER_KEY));
        searchIndex.add(new SearchEntry(getString(R.string.LotusCustomizationTitle), getString(R.string.LotusHubCustomDesc),
                "appearance кастомизация monet amoled тема плеер стикеры пузыри аватар кружочки активности статус в сети",
                R.drawable.ic_lotus_appearance, 0, ID_APPEARANCE));
        searchIndex.add(new SearchEntry(getString(R.string.LotusChatListLastSeenDot), getString(R.string.LotusChatListLastSeenDotInfo),
                "кружочки список чатов онлайн желтый красный оранжевый last seen dot индикатор активности",
                R.drawable.msg_msgbubble, 0xFFF5C518, ID_APPEARANCE));
        searchIndex.add(new SearchEntry(getString(R.string.LotusChatsAndGestures), getString(R.string.LotusHubChatsDesc),
                "chats жесты свайп двойной тап быстрое меню dock канал hd фото",
                R.drawable.ic_lotus_gestures, 0xFF2FA8E0, ID_CHATS));
        searchIndex.add(new SearchEntry(getString(R.string.LotusCameraTitle), getString(R.string.LotusHubCameraDesc),
                "camera камера кружки round video фронтальная основная выбор камеры zoom 60fps rnnoise стабилизация",
                R.drawable.ic_lotus_camera, 0xFF2EB88B, ID_CAMERA));
        searchIndex.add(new SearchEntry(getString(R.string.LotusRoundAskCamera), getString(R.string.LotusRoundAskCameraInfo),
                "выбор камеры до записи кружка фронтальная основная rear front round video",
                R.drawable.ic_lotus_camera, 0xFF5D7DF5, ID_CAMERA));
        searchIndex.add(new SearchEntry(getString(R.string.LotusTranslatorTitle), getString(R.string.LotusHubTranslatorDesc),
                "translator переводчик автопереводчик google deepl yandex lingva telegram провайдер язык",
                R.drawable.msg_translate, 0xFF42A5F5, ID_TRANSLATOR));
        searchIndex.add(new SearchEntry(getString(R.string.LotusPluginsTitle), getString(R.string.LotusHubPluginsDesc),
                "plugins плагины python js lplugin скрипты консоль api v2",
                R.drawable.ic_lotus_plugins, 0xFF9C5BFF, ID_PLUGINS));
        searchIndex.add(new SearchEntry(getString(R.string.LotusGeneral), getString(R.string.LotusHubGeneralDesc),
                "general общие скорость загрузки boost бекап backup экспорт чата html json фоновый сервис id dc",
                R.drawable.msg_settings, 0xFF8A96A6, ID_GENERAL));
        searchIndex.add(new SearchEntry(getString(R.string.LotusUseYandexMaps), getString(R.string.LotusUseYandexMapsInfo),
                "yandex яндекс карты maps geo геопозиция локация osm openstreetmap спутник",
                R.drawable.msg_location, 0xFFFC3F1D, ID_GENERAL));
    }

    private void updateSearchResults(String query) {
        searchQuery = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        searchResults.clear();
        for (int i = 0; i < searchIndex.size(); i++) {
            SearchEntry e = searchIndex.get(i);
            if (searchQuery.isEmpty()
                    || e.title.toLowerCase(Locale.ROOT).contains(searchQuery)
                    || e.subtitle.toLowerCase(Locale.ROOT).contains(searchQuery)
                    || e.keywords.contains(searchQuery)) {
                searchResults.add(e);
            }
        }
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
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
        return "";
    }

    private String getAppVersionText() {
        try {
            PackageInfo pInfo = ApplicationLoader.applicationContext.getPackageManager()
                    .getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0);
            int code = pInfo.versionCode / 10;
            return String.format(Locale.US, "%s (%d)", pInfo.versionName, code);
        } catch (Exception e) {
            FileLog.e(e);
        }
        return "";
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (isSearching) {
            items.add(UItem.asHeader(searchResults.isEmpty()
                    ? getString(R.string.NoResult)
                    : getString(R.string.LotusSearchResults)));
            for (int i = 0; i < searchResults.size(); i++) {
                SearchEntry e = searchResults.get(i);
                items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                        ID_SEARCH_RESULT_BASE + i,
                        e.iconRes,
                        e.color,
                        e.title,
                        e.subtitle,
                        null));
            }
            return;
        }

        GhostController gc = GhostController.getInstance();
        int scope = gc.resolveEffectiveScope(currentAccount);
        int activeGhost = gc.getActiveCount(scope);
        boolean ghostOn = gc.isGhostMasterEnabled(scope);
        SpyController spy = SpyController.getInstance();
        boolean spyOn = spy.isSaveDeletedMessages() || spy.isSaveEditHistory();
        FilterController fc = FilterController.getInstance();

        LotusSettingsUI.HubHeroData hero = new LotusSettingsUI.HubHeroData();
        hero.brandTitle = getString(R.string.LotusBrandName);
        hero.versionText = getAppVersionText();
        hero.ghostOn = ghostOn;
        hero.spyOn = spyOn;
        hero.bgOn = SharedSettings.backgroundService.get();
        hero.onCopyVersion = () -> {
            String version = getAppVersionText();
            String copyText = TextUtils.isEmpty(version)
                    ? getString(R.string.LotusBrandName)
                    : getString(R.string.LotusBrandName) + " " + version;
            AndroidUtilities.addToClipboard(copyText);
            BulletinFactory.of(this).createCopyBulletin(getString(R.string.LotusVersionCopied)).show();
        };
        hero.onToggleGhost = () -> {
            gc.setGhostMasterEnabled(scope, !gc.isGhostMasterEnabled(scope));
            listView.adapter.update(true);
        };
        hero.onOpenSpy = () -> presentFragment(new LotusSpyActivity());
        hero.onToggleBg = () -> {
            LotusGeneralActivity.toggleBackgroundService();
            listView.adapter.update(true);
        };

        items.add(LotusSettingsUI.LotusHubHeroCell.Factory.of(ID_HERO, hero));

        items.add(UItem.asHeader(getString(R.string.LotusSectionPrivacyModules)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_GHOST, R.drawable.ic_lotus_ghost, 0xFF9C5BFF,
                getString(R.string.LotusGhostTitle),
                getString(R.string.LotusHubGhostDesc),
                activeGhost + "/5"));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_SPY, R.drawable.ic_lotus_spy, 0xFF5D7DF5,
                getString(R.string.LotusSpyTitle),
                getString(R.string.LotusHubSpyDesc),
                spyOn ? getString(R.string.LotusStatusOn) : getString(R.string.LotusStatusOff)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_FILTERS, R.drawable.ic_lotus_filter, 0xFFE66A4E,
                getString(R.string.LotusFiltersTitle),
                getString(R.string.LotusHubFiltersDesc),
                fc.isFiltersEnabled() ? String.valueOf(fc.getRules().size()) : getString(R.string.LotusStatusOff)));

        items.add(UItem.asHeader(getString(R.string.LotusSectionExperience)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_APPEARANCE, R.drawable.ic_lotus_appearance, 0,
                getString(R.string.LotusCustomizationTitle),
                getString(R.string.LotusHubCustomDesc),
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CHATS, R.drawable.ic_lotus_gestures, 0xFF2FA8E0,
                getString(R.string.LotusChatsAndGestures),
                getString(R.string.LotusHubChatsDesc),
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CAMERA, R.drawable.ic_lotus_camera, 0xFF2EB88B,
                getString(R.string.LotusCameraTitle),
                getString(R.string.LotusHubCameraDesc),
                SharedSettings.cameraEngine.get() == SharedSettings.CameraEngine.CAMERAX ? "CameraX" : "Camera2"));
        boolean proxyActive = org.telegram.utils.lotus.LotusWsProxyServer.getInstance().isRunning()
                || org.telegram.messenger.SharedConfig.isProxyEnabled();
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_PROXY, R.drawable.ic_lotus_ws_proxy, 0xFF2EB88B,
                getString(R.string.LotusProxyTitle),
                org.telegram.utils.lotus.LotusWsProxyServer.getInstance().isRunning()
                        ? ("TG WS Proxy · 127.0.0.1:" + org.telegram.utils.lotus.LotusWsProxyServer.getInstance().getBoundPort())
                        : getString(R.string.LotusHubProxyDesc),
                proxyActive ? getString(R.string.LotusStatusOn) : getString(R.string.LotusStatusOff)));
        String pluginsBadge = org.telegram.utils.lotus.plugins.LotusPluginEngine.hasInstance()
                ? String.valueOf(org.telegram.utils.lotus.plugins.LotusPluginEngine.getInstance().getEnabledCount())
                : (SharedSettings.lotusPluginsEnabled.get() ? "PY/JS" : getString(R.string.LotusStatusOff));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_PLUGINS, R.drawable.ic_lotus_plugins, 0xFF9C5BFF,
                getString(R.string.LotusPluginsTitle),
                getString(R.string.LotusHubPluginsDesc),
                pluginsBadge));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_GENERAL, R.drawable.msg_settings, 0xFF8A96A6,
                getString(R.string.LotusGeneral),
                getString(R.string.LotusHubGeneralDesc),
                null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_SUPPORT, R.drawable.filled_gift_simple, 0xFFEC4899,
                getString(R.string.LotusSupportTitle),
                getString(R.string.LotusHubSupportDesc),
                null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id >= ID_SEARCH_RESULT_BASE) {
            int idx = item.id - ID_SEARCH_RESULT_BASE;
            if (idx >= 0 && idx < searchResults.size()) {
                int targetId = searchResults.get(idx).targetId;
                if (actionBar != null && actionBar.isSearchFieldVisible()) {
                    actionBar.closeSearchField();
                }
                openHubTarget(targetId);
            }
            return;
        }
        openHubTarget(item.id);
    }

    private void openHubTarget(int id) {
        switch (id) {
            case ID_GHOST:
                presentFragment(new LotusGhostActivity());
                break;
            case ID_SPY:
                presentFragment(new LotusSpyActivity());
                break;
            case ID_FILTERS:
                presentFragment(new LotusFiltersActivity());
                break;
            case ID_ICON_PACKS:
                presentFragment(new LotusIconPacksActivity());
                break;
            case ID_SNOW_VIBE:
                SharedSettings.forceSnow.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
                break;
            case ID_ATMOSPHERE_STYLE:
                showAtmospherePicker();
                break;
            case ID_CUSTOM_FONT:
                showCustomFontPicker(this);
                break;
            case ID_BYPASS_NOFORWARDS:
                SharedSettings.lotusBypassNoForwards.toggle();
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
                break;
            case ID_WHISPER_KEY:
                org.telegram.utils.lotus.LotusWhisperHelper.promptApiKey(this, () -> {
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                });
                break;
            case ID_PROXY:
                presentFragment(new LotusProxyActivity());
                break;
            case ID_WS_PROXY:
                presentFragment(new LotusWsProxyActivity());
                break;
            case ID_SUPPORT:
                presentFragment(new LotusSupportActivity());
                break;
            case ID_WS_PROXY_HOST:
                showWsProxyHostDialog();
                break;
            case ID_APPEARANCE:
                presentFragment(new LotusAppearanceActivity());
                break;
            case ID_CHATS:
                presentFragment(new LotusChatsActivity());
                break;
            case ID_CAMERA:
                presentFragment(new LotusCameraActivity());
                break;
            case ID_TRANSLATOR:
                presentFragment(new LotusTranslatorActivity());
                break;
            case ID_PLUGINS:
                presentFragment(new LotusPluginsActivity());
                break;
            case ID_GENERAL:
                presentFragment(new LotusGeneralActivity());
                break;
        }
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
        showRadioChoiceDialog(this, getString(R.string.LotusAtmosphereStyleTitle), effects,
                Math.max(0, Math.min(effects.length - 1, SharedSettings.lotusAtmosphereEffect.get())),
                effIdx -> {
                    SharedSettings.lotusAtmosphereEffect.set(effIdx);
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                    CharSequence[] intensities = {
                            getString(R.string.LotusAtmoIntensityLight),
                            getString(R.string.LotusAtmoIntensityMedium),
                            getString(R.string.LotusAtmoIntensityHeavy)
                    };
                    showRadioChoiceDialog(this, getString(R.string.LotusAtmoIntensityTitle), intensities,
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

    static void showCustomFontPicker(UniversalFragment fragment) {
        if (fragment.getParentActivity() == null) return;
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

        String current = SharedSettings.lotusCustomFont.get();
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider colors = fragment.getResourceProvider();
        AlertDialog.Builder builder = new AlertDialog.Builder(context, colors);
        builder.setTitle(getString(R.string.LotusCustomFontTitle));
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int index = 0; index < keys.size(); index++) {
            String key = keys.get(index);
            RadioColorCell row = new RadioColorCell(context, colors);
            row.setCheckColor(Theme.getColor(Theme.key_dialogRadioBackground, colors),
                    Theme.getColor(Theme.key_dialogRadioBackgroundChecked, colors));
            android.graphics.Typeface face = AndroidUtilities.previewLotusFont(key);
            if (face == null) {
                row.setTextAndText2AndValue(labels.get(index), getString(R.string.LotusFontUnavailable), key.equals(current));
                row.setAlpha(.55f);
            } else {
                android.text.SpannableString sample = new android.text.SpannableString(getString(R.string.LotusFontSample));
                sample.setSpan(new org.telegram.ui.Components.TypefaceSpan(face), 0, sample.length(), 0);
                row.setTextAndText2AndValue(labels.get(index), sample, key.equals(current));
                row.setOnClickListener(v -> {
                    builder.getDismissRunnable().run();
                    if (fragment.getParentLayout() == null) return;
                    android.os.Parcelable scroll = fragment.listView != null && fragment.listView.getLayoutManager() != null
                            ? fragment.listView.getLayoutManager().onSaveInstanceState() : null;
                    SharedSettings.lotusCustomFont.set(key);
                    AndroidUtilities.clearLotusTypefaceCache();
                    // Include the visible settings screen: its sliders own their TextPaint objects.
                    fragment.getParentLayout().rebuildAllFragmentViews(true, true);
                    if (scroll != null && fragment.listView != null && fragment.listView.getLayoutManager() != null) {
                        fragment.listView.getLayoutManager().onRestoreInstanceState(scroll);
                    }
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, getString(R.string.LotusFontApplied)).show();
                });
            }
            rows.addView(row);
        }
        builder.setView(rows);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        fragment.showDialog(builder.create());
    }

    private void showWsProxyHostDialog() {
        if (getParentActivity() == null) return;
        android.widget.EditText input = new android.widget.EditText(getParentActivity());
        input.setText(SharedSettings.lotusWsProxyCustomHost.get());
        input.setHint("worker.example.workers.dev");
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(getParentActivity());
        int pad = dp(20);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(input);
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.LotusWsProxyCustomHost))
                .setMessage(getString(R.string.LotusWsProxyCustomHostInfo))
                .setView(wrap)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Save), (d, w) -> {
                    String v = input.getText() != null ? input.getText().toString().trim() : "";
                    SharedSettings.lotusWsProxyCustomHost.set(v);
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                })
                .show();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    /**
     * Shows a consistent single-choice radio picker dialog styled with the current theme.
     */
    public static void showRadioChoiceDialog(
            BaseFragment fragment,
            CharSequence title,
            CharSequence[] labels,
            int selectedIndex,
            Utilities.Callback<Integer> onSelected
    ) {
        if (fragment == null || fragment.getParentActivity() == null || labels == null || labels.length == 0) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(title);

        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            RadioColorCell cell = new RadioColorCell(context, resourcesProvider);
            cell.setPadding(dp(4), 0, dp(4), 0);
            cell.setCheckColor(
                    Theme.getColor(Theme.key_radioBackground, resourcesProvider),
                    Theme.getColor(Theme.key_dialogRadioBackgroundChecked, resourcesProvider)
            );
            cell.setTextAndValue(labels[i], selectedIndex == i);
            cell.setOnClickListener(v -> {
                builder.getDismissRunnable().run();
                if (onSelected != null) {
                    onSelected.run(index);
                }
            });
            layout.addView(cell);
        }

        builder.setView(layout);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        fragment.showDialog(builder.create());
    }
}
