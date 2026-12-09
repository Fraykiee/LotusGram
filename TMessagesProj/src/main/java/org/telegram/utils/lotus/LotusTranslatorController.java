package org.telegram.utils.lotus;

import android.net.Uri;
import android.text.TextUtils;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.TranslateController;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.utils.settings.SharedSettings;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LotusGram message translator controller.
 * Supports explicit source -> target language pairs (including auto-detect -> target),
 * multi-endpoint translation with automatic fallback (Google gtx -> Google clients5 -> Telegram),
 * LRU result caching, and per-message inline translation state inside chat bubbles.
 */
public final class LotusTranslatorController {

    public static final String LANG_AUTO = "auto";

    public static final class LanguageItem {
        public final String code;
        public final String nativeName;
        public final String shortCode;

        public LanguageItem(String code, String nativeName, String shortCode) {
            this.code = code;
            this.nativeName = nativeName;
            this.shortCode = shortCode;
        }
    }

    public static final class TranslationResult {
        public final String translatedText;
        public final String detectedFromLang;
        public final String fromLang;
        public final String toLang;
        public final ArrayList<TLRPC.MessageEntity> entities;

        public TranslationResult(String translatedText, String detectedFromLang, String fromLang, String toLang, ArrayList<TLRPC.MessageEntity> entities) {
            this.translatedText = translatedText;
            this.detectedFromLang = detectedFromLang;
            this.fromLang = fromLang;
            this.toLang = toLang;
            this.entities = entities != null ? entities : new ArrayList<>();
        }
    }

    public static final class InlineTranslation {
        public final String text;
        public final String detectedFromLang;
        public final String fromLang;
        public final String toLang;
        public final ArrayList<TLRPC.MessageEntity> entities;

        public InlineTranslation(String text, String detectedFromLang, String fromLang, String toLang, ArrayList<TLRPC.MessageEntity> entities) {
            this.text = text;
            this.detectedFromLang = detectedFromLang;
            this.fromLang = fromLang;
            this.toLang = toLang;
            this.entities = entities != null ? new ArrayList<>(entities) : new ArrayList<>();
        }

        public TLRPC.TL_textWithEntities toTextWithEntities() {
            TLRPC.TL_textWithEntities result = new TLRPC.TL_textWithEntities();
            result.text = text != null ? text : "";
            result.entities = new ArrayList<>(entities);
            return result;
        }
    }

    public interface TranslationCallback {
        void onSuccess(TranslationResult result);
        void onError(boolean rateLimit, String errorMessage);
    }

    private static final String[] USER_AGENTS = {
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:126.0) Gecko/20100101 Firefox/126.0"
    };

    private static final int MAX_ENCODED_CHUNK_LEN = 4200;
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 15_000;

    private static final List<LanguageItem> TARGET_LANGUAGES;
    private static final List<LanguageItem> SOURCE_LANGUAGES;

    static {
        ArrayList<LanguageItem> targets = new ArrayList<>();
        targets.add(new LanguageItem("ru", "Русский", "RU"));
        targets.add(new LanguageItem("en", "English", "EN"));
        targets.add(new LanguageItem("uk", "Українська", "UK"));
        targets.add(new LanguageItem("be", "Беларуская", "BE"));
        targets.add(new LanguageItem("kk", "Қазақша", "KK"));
        targets.add(new LanguageItem("uz", "Oʻzbekcha", "UZ"));
        targets.add(new LanguageItem("az", "Azərbaycan", "AZ"));
        targets.add(new LanguageItem("ka", "ქართული", "KA"));
        targets.add(new LanguageItem("hy", "Հայերեն", "HY"));
        targets.add(new LanguageItem("de", "Deutsch", "DE"));
        targets.add(new LanguageItem("fr", "Français", "FR"));
        targets.add(new LanguageItem("es", "Español", "ES"));
        targets.add(new LanguageItem("it", "Italiano", "IT"));
        targets.add(new LanguageItem("pt", "Português", "PT"));
        targets.add(new LanguageItem("pl", "Polski", "PL"));
        targets.add(new LanguageItem("tr", "Türkçe", "TR"));
        targets.add(new LanguageItem("zh-CN", "简体中文", "ZH"));
        targets.add(new LanguageItem("zh-TW", "繁體中文", "ZH-TW"));
        targets.add(new LanguageItem("ja", "日本語", "JA"));
        targets.add(new LanguageItem("ko", "한국어", "KO"));
        targets.add(new LanguageItem("ar", "العربية", "AR"));
        targets.add(new LanguageItem("hi", "हिन्दी", "HI"));
        targets.add(new LanguageItem("nl", "Nederlands", "NL"));
        targets.add(new LanguageItem("cs", "Čeština", "CS"));
        targets.add(new LanguageItem("sk", "Slovenčina", "SK"));
        targets.add(new LanguageItem("ro", "Română", "RO"));
        targets.add(new LanguageItem("bg", "Български", "BG"));
        targets.add(new LanguageItem("sr", "Српски", "SR"));
        targets.add(new LanguageItem("hr", "Hrvatski", "HR"));
        targets.add(new LanguageItem("sl", "Slovenščina", "SL"));
        targets.add(new LanguageItem("el", "Ελληνικά", "EL"));
        targets.add(new LanguageItem("he", "עברית", "HE"));
        targets.add(new LanguageItem("sv", "Svenska", "SV"));
        targets.add(new LanguageItem("no", "Norsk", "NO"));
        targets.add(new LanguageItem("da", "Dansk", "DA"));
        targets.add(new LanguageItem("fi", "Suomi", "FI"));
        targets.add(new LanguageItem("hu", "Magyar", "HU"));
        targets.add(new LanguageItem("vi", "Tiếng Việt", "VI"));
        targets.add(new LanguageItem("th", "ไทย", "TH"));
        targets.add(new LanguageItem("id", "Bahasa Indonesia", "ID"));
        targets.add(new LanguageItem("ms", "Bahasa Melayu", "MS"));
        targets.add(new LanguageItem("fa", "فارسی", "FA"));
        targets.add(new LanguageItem("lt", "Lietuvių", "LT"));
        targets.add(new LanguageItem("lv", "Latviešu", "LV"));
        targets.add(new LanguageItem("et", "Eesti", "ET"));
        targets.add(new LanguageItem("sq", "Shqip", "SQ"));
        targets.add(new LanguageItem("mk", "Македонски", "MK"));
        targets.add(new LanguageItem("tg", "Тоҷикӣ", "TG"));
        targets.add(new LanguageItem("ky", "Кыргызча", "KY"));
        TARGET_LANGUAGES = Collections.unmodifiableList(targets);

        ArrayList<LanguageItem> sources = new ArrayList<>(targets.size() + 1);
        sources.add(new LanguageItem(LANG_AUTO, "Auto", "AUTO"));
        sources.addAll(targets);
        SOURCE_LANGUAGES = Collections.unmodifiableList(sources);
    }

    private static volatile LotusTranslatorController instance;

    private final DispatchQueue queue = new DispatchQueue("LotusTranslatorQueue");
    private final LruCache<String, TranslationResult> resultCache = new LruCache<>(200);
    private final ConcurrentHashMap<String, InlineTranslation> activeInlineTranslations = new ConcurrentHashMap<>();
    private final Set<String> translatingMessageKeys = ConcurrentHashMap.newKeySet();

    private LotusTranslatorController() {
    }

    public static boolean hasInstance() {
        return instance != null;
    }

    public static LotusTranslatorController getInstance() {
        if (instance == null) {
            synchronized (LotusTranslatorController.class) {
                if (instance == null) {
                    instance = new LotusTranslatorController();
                }
            }
        }
        return instance;
    }

    public static List<LanguageItem> getSourceLanguages() {
        return SOURCE_LANGUAGES;
    }

    public static List<LanguageItem> getTargetLanguages() {
        return TARGET_LANGUAGES;
    }

    public static String normalizeCode(String raw, boolean allowAuto) {
        if (TextUtils.isEmpty(raw)) {
            return allowAuto ? LANG_AUTO : resolveDefaultTargetLanguage();
        }
        String code = raw.trim().replace('_', '-');
        if (LANG_AUTO.equalsIgnoreCase(code) || "und".equalsIgnoreCase(code)) {
            return allowAuto ? LANG_AUTO : resolveDefaultTargetLanguage();
        }
        if ("nb".equalsIgnoreCase(code)) {
            code = "no";
        } else if ("iw".equalsIgnoreCase(code)) {
            code = "he";
        } else if ("in".equalsIgnoreCase(code)) {
            code = "id";
        } else if (code.equalsIgnoreCase("zh-hans") || code.equalsIgnoreCase("zh-cn") || code.equalsIgnoreCase("zh")) {
            code = "zh-CN";
        } else if (code.equalsIgnoreCase("zh-hant") || code.equalsIgnoreCase("zh-tw") || code.equalsIgnoreCase("zh-hk")) {
            code = "zh-TW";
        } else {
            int dash = code.indexOf('-');
            if (dash > 0) {
                code = code.substring(0, dash);
            }
            code = code.toLowerCase(Locale.US);
        }
        for (int i = 0; i < TARGET_LANGUAGES.size(); i++) {
            if (TARGET_LANGUAGES.get(i).code.equalsIgnoreCase(code)) {
                return TARGET_LANGUAGES.get(i).code;
            }
        }
        return code;
    }

    public static String resolveDefaultTargetLanguage() {
        try {
            Locale loc = LocaleController.getInstance().getCurrentLocale();
            if (loc != null && !TextUtils.isEmpty(loc.getLanguage())) {
                String lang = loc.getLanguage().toLowerCase(Locale.US);
                if ("zh".equals(lang)) {
                    String country = loc.getCountry();
                    return ("TW".equalsIgnoreCase(country) || "HK".equalsIgnoreCase(country)) ? "zh-TW" : "zh-CN";
                }
                if ("nb".equals(lang)) lang = "no";
                if ("iw".equals(lang)) lang = "he";
                if ("in".equals(lang)) lang = "id";
                for (int i = 0; i < TARGET_LANGUAGES.size(); i++) {
                    if (TARGET_LANGUAGES.get(i).code.equalsIgnoreCase(lang)) {
                        return TARGET_LANGUAGES.get(i).code;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return "ru";
    }

    public String getEffectiveFromLanguage() {
        return normalizeCode(SharedSettings.lotusTranslateFromLang.get(), true);
    }

    public String getEffectiveToLanguage() {
        String saved = SharedSettings.lotusTranslateToLang.get();
        if (TextUtils.isEmpty(saved)) {
            return resolveDefaultTargetLanguage();
        }
        return normalizeCode(saved, false);
    }

    public void setFromLanguage(String code) {
        SharedSettings.lotusTranslateFromLang.set(normalizeCode(code, true));
    }

    public void setToLanguage(String code) {
        SharedSettings.lotusTranslateToLang.set(normalizeCode(code, false));
    }

    public boolean canSwapConfiguredLanguages() {
        String from = getEffectiveFromLanguage();
        String to = getEffectiveToLanguage();
        return !LANG_AUTO.equals(from) && !TextUtils.equals(from, to);
    }

    public boolean swapConfiguredLanguages() {
        if (!canSwapConfiguredLanguages()) {
            return false;
        }
        String from = getEffectiveFromLanguage();
        String to = getEffectiveToLanguage();
        SharedSettings.lotusTranslateFromLang.set(to);
        SharedSettings.lotusTranslateToLang.set(from);
        return true;
    }

    public static String getLanguageDisplayName(String code) {
        if (TextUtils.isEmpty(code) || LANG_AUTO.equalsIgnoreCase(code) || "und".equalsIgnoreCase(code)) {
            return LocaleController.getString(R.string.LotusTranslateLangAuto);
        }
        String norm = normalizeCode(code, false);
        try {
            Locale uiLocale = LocaleController.getInstance().getCurrentLocale();
            if (uiLocale == null) {
                uiLocale = Locale.getDefault();
            }
            Locale target;
            if ("zh-CN".equals(norm)) {
                target = Locale.SIMPLIFIED_CHINESE;
            } else if ("zh-TW".equals(norm)) {
                target = Locale.TRADITIONAL_CHINESE;
            } else {
                target = new Locale(norm);
            }
            String display = target.getDisplayName(uiLocale);
            if (!TextUtils.isEmpty(display) && !display.equalsIgnoreCase(norm)) {
                return display.substring(0, 1).toUpperCase(uiLocale) + display.substring(1);
            }
        } catch (Throwable ignore) {
        }
        for (int i = 0; i < TARGET_LANGUAGES.size(); i++) {
            LanguageItem item = TARGET_LANGUAGES.get(i);
            if (item.code.equalsIgnoreCase(norm)) {
                return item.nativeName;
            }
        }
        return norm.toUpperCase(Locale.US);
    }

    public static String getLanguageNativeName(String code) {
        if (TextUtils.isEmpty(code) || LANG_AUTO.equalsIgnoreCase(code)) {
            return LocaleController.getString(R.string.LotusTranslateLangAutoShort);
        }
        String norm = normalizeCode(code, false);
        for (int i = 0; i < TARGET_LANGUAGES.size(); i++) {
            LanguageItem item = TARGET_LANGUAGES.get(i);
            if (item.code.equalsIgnoreCase(norm)) {
                return item.nativeName;
            }
        }
        return norm.toUpperCase(Locale.US);
    }

    public static String getLanguageShortCode(String code) {
        if (TextUtils.isEmpty(code) || LANG_AUTO.equalsIgnoreCase(code) || "und".equalsIgnoreCase(code)) {
            return LocaleController.getString(R.string.LotusTranslateLangAutoShort);
        }
        String norm = normalizeCode(code, false);
        for (int i = 0; i < TARGET_LANGUAGES.size(); i++) {
            LanguageItem item = TARGET_LANGUAGES.get(i);
            if (item.code.equalsIgnoreCase(norm)) {
                return item.shortCode;
            }
        }
        return norm.toUpperCase(Locale.US);
    }

    public String getPairBadge() {
        if (!SharedSettings.lotusTranslatorEnabled.get()) {
            return LocaleController.getString(R.string.LotusStatusOff);
        }
        return getLanguageShortCode(getEffectiveFromLanguage()) + " → " + getLanguageShortCode(getEffectiveToLanguage());
    }

    // --- Inline Per-Message State ---

    private static String messageKey(int account, long dialogId, int msgId) {
        return account + ":" + dialogId + ":" + msgId;
    }

    public InlineTranslation getActiveInlineTranslation(int account, long dialogId, int msgId) {
        if (msgId == 0 || activeInlineTranslations.isEmpty()) {
            return null;
        }
        return activeInlineTranslations.get(messageKey(account, dialogId, msgId));
    }

    public boolean hasActiveInlineTranslation(int account, MessageObject messageObject) {
        if (messageObject == null || activeInlineTranslations.isEmpty()) {
            return false;
        }
        return activeInlineTranslations.containsKey(messageKey(account, messageObject.getDialogId(), messageObject.getId()));
    }

    public boolean hasActiveInlineTranslation(int account, MessageObject primary, MessageObject.GroupedMessages group) {
        if (activeInlineTranslations.isEmpty()) {
            return false;
        }
        if (hasActiveInlineTranslation(account, primary)) {
            return true;
        }
        if (group != null && group.messages != null) {
            for (int i = 0; i < group.messages.size(); i++) {
                if (hasActiveInlineTranslation(account, group.messages.get(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    public MessageObject findActiveInlineMessage(int account, MessageObject primary, MessageObject.GroupedMessages group) {
        if (hasActiveInlineTranslation(account, primary)) {
            return primary;
        }
        if (group != null && group.messages != null) {
            for (int i = 0; i < group.messages.size(); i++) {
                MessageObject m = group.messages.get(i);
                if (hasActiveInlineTranslation(account, m)) {
                    return m;
                }
            }
        }
        return primary;
    }

    public boolean isTranslating(int account, MessageObject messageObject) {
        if (messageObject == null || translatingMessageKeys.isEmpty()) {
            return false;
        }
        return translatingMessageKeys.contains(messageKey(account, messageObject.getDialogId(), messageObject.getId()));
    }

    public void clearInlineTranslation(int account, MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return;
        }
        String key = messageKey(account, messageObject.getDialogId(), messageObject.getId());
        activeInlineTranslations.remove(key);
        translatingMessageKeys.remove(key);
        messageObject.messageOwner.translatedText = null;
        messageObject.messageOwner.translatedToLanguage = null;
        AndroidUtilities.runOnUIThread(() -> {
            NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.messageTranslated, messageObject, false, false);
        });
    }

    public void translateMessageInline(
            int account,
            MessageObject targetMsg,
            TLRPC.InputPeer peer,
            String fromLang,
            String toLang,
            Utilities.Callback<String> onError
    ) {
        if (targetMsg == null || targetMsg.messageOwner == null || TextUtils.isEmpty(targetMsg.messageOwner.message)) {
            if (onError != null) {
                AndroidUtilities.runOnUIThread(() -> onError.run(LocaleController.getString(R.string.TranslationFailedAlert2)));
            }
            return;
        }
        final String key = messageKey(account, targetMsg.getDialogId(), targetMsg.getId());
        if (!translatingMessageKeys.add(key)) {
            return;
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.messageTranslating, targetMsg));

        final String originalText = targetMsg.messageOwner.message;
        translateText(account, originalText, fromLang, toLang, peer, targetMsg.getId(), new TranslationCallback() {
            @Override
            public void onSuccess(TranslationResult result) {
                translatingMessageKeys.remove(key);
                if (result == null || TextUtils.isEmpty(result.translatedText)) {
                    NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.messageTranslating, targetMsg);
                    if (onError != null) {
                        onError.run(LocaleController.getString(R.string.TranslationFailedAlert2));
                    }
                    return;
                }
                InlineTranslation inline = new InlineTranslation(
                        result.translatedText,
                        result.detectedFromLang,
                        result.fromLang,
                        result.toLang,
                        result.entities
                );
                activeInlineTranslations.put(key, inline);
                targetMsg.messageOwner.translatedText = inline.toTextWithEntities();
                targetMsg.messageOwner.translatedToLanguage = inline.toLang;
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.messageTranslated, targetMsg, false, false);
            }

            @Override
            public void onError(boolean rateLimit, String errorMessage) {
                translatingMessageKeys.remove(key);
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.messageTranslating, targetMsg);
                if (onError != null) {
                    onError.run(LocaleController.getString(rateLimit ? R.string.TranslationFailedAlert1 : R.string.TranslationFailedAlert2));
                }
            }
        });
    }

    // --- Translation Engine ---

    public void translateText(
            int account,
            String text,
            String fromLangRaw,
            String toLangRaw,
            TLRPC.InputPeer peer,
            int msgId,
            TranslationCallback callback
    ) {
        if (callback == null) {
            return;
        }
        if (TextUtils.isEmpty(text)) {
            AndroidUtilities.runOnUIThread(() -> callback.onError(false, "empty"));
            return;
        }
        final String fromLang = normalizeCode(fromLangRaw, true);
        final String toLang = normalizeCode(toLangRaw, false);
        final String cacheKey = fromLang + "|" + toLang + "|" + text;
        TranslationResult cached;
        synchronized (resultCache) {
            cached = resultCache.get(cacheKey);
        }
        if (cached != null) {
            final TranslationResult hit = cached;
            AndroidUtilities.runOnUIThread(() -> callback.onSuccess(hit));
            return;
        }

        SharedSettings.TranslateProvider provider = SharedSettings.lotusTranslateProvider.get();
        // Telegram's TL_messages_translateText does not honor explicit from_lang, so only try Telegram first when fromLang == auto.
        if (provider == SharedSettings.TranslateProvider.TELEGRAM && LANG_AUTO.equals(fromLang) && account >= 0) {
            translateViaTelegram(account, text, fromLang, toLang, peer, msgId, new TranslationCallback() {
                @Override
                public void onSuccess(TranslationResult result) {
                    putCache(cacheKey, result);
                    callback.onSuccess(result);
                }

                @Override
                public void onError(boolean rateLimit, String errorMessage) {
                    translateViaGoogleAsync(account, text, fromLang, toLang, peer, msgId, cacheKey, false, callback);
                }
            });
            return;
        }

        if (provider == SharedSettings.TranslateProvider.DEEPL
                || provider == SharedSettings.TranslateProvider.YANDEX
                || provider == SharedSettings.TranslateProvider.LINGVA) {
            translateViaAlternativeProviderAsync(provider, account, text, fromLang, toLang, peer, msgId, cacheKey, callback);
            return;
        }

        translateViaGoogleAsync(account, text, fromLang, toLang, peer, msgId, cacheKey, account >= 0, callback);
    }

    public void maybeAutoTranslateIncoming(int account, MessageObject msg) {
        if (msg == null || msg.messageOwner == null || msg.isOutOwner()) {
            return;
        }
        if (!SharedSettings.lotusTranslatorEnabled.get() || !SharedSettings.lotusAutoTranslateIncoming.get()) {
            return;
        }
        String text = msg.messageOwner.message;
        if (TextUtils.isEmpty(text) || text.trim().length() < 3) {
            return;
        }
        String toLang = getEffectiveToLanguage();
        if (looksLikeTargetScript(text, toLang)) {
            return;
        }
        translateMessageInline(account, msg, null, getEffectiveFromLanguage(), toLang, null);
    }

    private static boolean looksLikeTargetScript(String text, String toLang) {
        if (TextUtils.isEmpty(text) || TextUtils.isEmpty(toLang)) return false;
        String norm = toLang.toLowerCase(Locale.US);
        int cyrillic = 0;
        int latin = 0;
        int len = Math.min(text.length(), 160);
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if ((c >= '\u0400' && c <= '\u04FF')) cyrillic++;
            else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) latin++;
        }
        int total = cyrillic + latin;
        if (total < 3) return true;
        if (norm.equals("ru") || norm.equals("uk") || norm.equals("be") || norm.equals("kk") || norm.equals("bg") || norm.equals("sr")) {
            return cyrillic > total * 0.65f;
        }
        if (norm.equals("en")) {
            return latin > total * 0.80f && cyrillic == 0;
        }
        return false;
    }

    private void translateViaAlternativeProviderAsync(
            SharedSettings.TranslateProvider provider,
            int account,
            String text,
            String fromLang,
            String toLang,
            TLRPC.InputPeer peer,
            int msgId,
            String cacheKey,
            TranslationCallback callback
    ) {
        queue.postRunnable(() -> {
            TranslationResult result = null;
            try {
                if (provider == SharedSettings.TranslateProvider.DEEPL) {
                    result = executeDeepL(text, fromLang, toLang);
                } else if (provider == SharedSettings.TranslateProvider.YANDEX) {
                    result = executeYandex(text, fromLang, toLang);
                } else if (provider == SharedSettings.TranslateProvider.LINGVA) {
                    result = executeLingva(text, fromLang, toLang);
                }
            } catch (Throwable t) {
                FileLog.e("LotusTranslator." + provider.name(), t);
            }
            if (result != null && !TextUtils.isEmpty(result.translatedText)) {
                final TranslationResult finalRes = result;
                putCache(cacheKey, finalRes);
                AndroidUtilities.runOnUIThread(() -> callback.onSuccess(finalRes));
            } else {
                // Automatic seamless fallback to Google so translation never fails silently
                translateViaGoogleAsync(account, text, fromLang, toLang, peer, msgId, cacheKey, account >= 0, callback);
            }
        });
    }

    private TranslationResult executeDeepL(String text, String fromLang, String toLang) throws Exception {
        String apiKey = SharedSettings.lotusDeeplApiKey.get();
        if (TextUtils.isEmpty(apiKey)) {
            return null;
        }
        String endpoint = apiKey.trim().endsWith(":fx")
                ? "https://api-free.deepl.com/v2/translate"
                : "https://api.deepl.com/v2/translate";
        JSONObject payload = new JSONObject();
        JSONArray arr = new JSONArray();
        arr.put(text);
        payload.put("text", arr);
        payload.put("target_lang", toLang.toUpperCase(Locale.US).replace("ZH-CN", "ZH"));
        if (!LANG_AUTO.equals(fromLang)) {
            payload.put("source_lang", fromLang.toUpperCase(Locale.US).replace("ZH-CN", "ZH"));
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Authorization", "DeepL-Auth-Key " + apiKey.trim());
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setDoOutput(true);
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            conn.getOutputStream().write(bytes);
            if (conn.getResponseCode() == 200) {
                String body = readStreamUtf8(conn.getInputStream());
                JSONObject json = new JSONObject(body);
                JSONArray trs = json.optJSONArray("translations");
                if (trs != null && trs.length() > 0) {
                    JSONObject first = trs.optJSONObject(0);
                    if (first != null) {
                        String out = first.optString("text", "");
                        String det = first.optString("detected_source_language", "").toLowerCase(Locale.US);
                        if (!TextUtils.isEmpty(out)) {
                            return new TranslationResult(out, det, fromLang, toLang, null);
                        }
                    }
                }
            }
        } finally {
            conn.disconnect();
        }
        return null;
    }

    private TranslationResult executeYandex(String text, String fromLang, String toLang) throws Exception {
        String langParam = LANG_AUTO.equals(fromLang) ? toLang : (fromLang + "-" + toLang);
        String urlStr = "https://translate.yandex.net/api/v1/tr.json/translate?srv=android&lang="
                + Uri.encode(langParam) + "&text=" + Uri.encode(text);
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENTS[0]);
            if (conn.getResponseCode() == 200) {
                String body = readStreamUtf8(conn.getInputStream());
                JSONObject json = new JSONObject(body);
                JSONArray arr = json.optJSONArray("text");
                if (arr != null && arr.length() > 0) {
                    String out = arr.optString(0, "");
                    if (!TextUtils.isEmpty(out)) {
                        return new TranslationResult(out, null, fromLang, toLang, null);
                    }
                }
            }
        } finally {
            conn.disconnect();
        }
        return null;
    }

    private TranslationResult executeLingva(String text, String fromLang, String toLang) throws Exception {
        String src = LANG_AUTO.equals(fromLang) ? "auto" : fromLang;
        String urlStr = "https://lingva.ml/api/v1/" + Uri.encode(src) + "/" + Uri.encode(toLang) + "/" + Uri.encode(text);
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        try {
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", USER_AGENTS[1]);
            if (conn.getResponseCode() == 200) {
                String body = readStreamUtf8(conn.getInputStream());
                JSONObject json = new JSONObject(body);
                String out = json.optString("translation", "");
                if (!TextUtils.isEmpty(out)) {
                    return new TranslationResult(out, null, fromLang, toLang, null);
                }
            }
        } finally {
            conn.disconnect();
        }
        return null;
    }

    private void putCache(String key, TranslationResult result) {
        if (result == null || TextUtils.isEmpty(result.translatedText)) {
            return;
        }
        synchronized (resultCache) {
            resultCache.put(key, result);
        }
    }

    private void translateViaTelegram(
            int account,
            String text,
            String fromLang,
            String toLang,
            TLRPC.InputPeer peer,
            int msgId,
            TranslationCallback callback
    ) {
        try {
            TLRPC.TL_messages_translateText req = new TLRPC.TL_messages_translateText();
            if (peer != null && msgId > 0) {
                req.flags |= 1;
                req.peer = peer;
                req.id.add(msgId);
            } else {
                req.flags |= 2;
                TLRPC.TL_textWithEntities tw = new TLRPC.TL_textWithEntities();
                tw.text = text;
                req.text.add(tw);
            }
            req.to_lang = TranslateController.normalizeLanguage(toLang);
            ConnectionsManager.getInstance(account).sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
                if (res instanceof TLRPC.TL_messages_translateResult) {
                    TLRPC.TL_messages_translateResult tr = (TLRPC.TL_messages_translateResult) res;
                    if (tr.result != null && !tr.result.isEmpty() && tr.result.get(0) != null && !TextUtils.isEmpty(tr.result.get(0).text)) {
                        TLRPC.TL_textWithEntities first = tr.result.get(0);
                        callback.onSuccess(new TranslationResult(first.text, null, fromLang, toLang, first.entities));
                        return;
                    }
                }
                callback.onError(false, err != null ? err.text : "telegram_translate_failed");
            }));
        } catch (Throwable e) {
            FileLog.e(e);
            AndroidUtilities.runOnUIThread(() -> callback.onError(false, e.getMessage()));
        }
    }

    private void translateViaGoogleAsync(
            int account,
            String text,
            String fromLang,
            String toLang,
            TLRPC.InputPeer peer,
            int msgId,
            String cacheKey,
            boolean allowTelegramFallback,
            TranslationCallback callback
    ) {
        queue.postRunnable(() -> {
            HttpTranslateOutcome outcome = executeGoogleChunked(text, fromLang, toLang, true);
            if (!outcome.ok) {
                HttpTranslateOutcome backup = executeGoogleChunked(text, fromLang, toLang, false);
                if (backup.ok) {
                    outcome = backup;
                } else {
                    outcome.rateLimit = outcome.rateLimit || backup.rateLimit;
                }
            }

            if (outcome.ok && !TextUtils.isEmpty(outcome.text)) {
                TranslationResult res = new TranslationResult(
                        outcome.text,
                        outcome.detectedLang,
                        fromLang,
                        toLang,
                        null
                );
                putCache(cacheKey, res);
                AndroidUtilities.runOnUIThread(() -> callback.onSuccess(res));
                return;
            }

            if (allowTelegramFallback) {
                final boolean wasRateLimit = outcome.rateLimit;
                translateViaTelegram(account, text, fromLang, toLang, peer, msgId, new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        putCache(cacheKey, result);
                        callback.onSuccess(result);
                    }

                    @Override
                    public void onError(boolean rateLimit, String errorMessage) {
                        callback.onError(wasRateLimit || rateLimit, errorMessage);
                    }
                });
            } else {
                final boolean rateLimited = outcome.rateLimit;
                final String errMsg = outcome.error;
                AndroidUtilities.runOnUIThread(() -> callback.onError(rateLimited, errMsg));
            }
        });
    }

    private static final class HttpTranslateOutcome {
        boolean ok;
        String text;
        String detectedLang;
        boolean rateLimit;
        String error;
    }

    private HttpTranslateOutcome executeGoogleChunked(String rawText, String fromLang, String toLang, boolean primaryGtx) {
        HttpTranslateOutcome out = new HttpTranslateOutcome();
        ArrayList<String> chunks = splitRawTextForEncoding(rawText, MAX_ENCODED_CHUNK_LEN);
        StringBuilder full = new StringBuilder();
        String detected = null;
        for (int i = 0; i < chunks.size(); i++) {
            HttpTranslateOutcome part = primaryGtx
                    ? requestGoogleGtx(chunks.get(i), fromLang, toLang)
                    : requestGoogleClients5(chunks.get(i), fromLang, toLang);
            if (!part.ok || part.text == null) {
                out.ok = false;
                out.rateLimit = part.rateLimit;
                out.error = part.error;
                return out;
            }
            if (detected == null && !TextUtils.isEmpty(part.detectedLang)) {
                detected = part.detectedLang;
            }
            full.append(part.text);
        }
        out.ok = true;
        out.text = full.toString();
        out.detectedLang = detected;
        return out;
    }

    private HttpTranslateOutcome requestGoogleGtx(String chunk, String fromLang, String toLang) {
        HttpTranslateOutcome out = new HttpTranslateOutcome();
        HttpURLConnection conn = null;
        try {
            String urlStr = "https://translate.googleapis.com/translate_a/single?client=gtx"
                    + "&sl=" + Uri.encode(fromLang)
                    + "&tl=" + Uri.encode(toLang)
                    + "&dt=t&ie=UTF-8&oe=UTF-8&q=" + Uri.encode(chunk);
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", randomUserAgent());
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code == 429) {
                out.rateLimit = true;
                out.error = "HTTP 429";
                return out;
            }
            if (code < 200 || code >= 300) {
                out.error = "HTTP " + code;
                return out;
            }

            String body = readStreamUtf8(conn.getInputStream());
            JSONArray root = new JSONArray(new JSONTokener(body));
            JSONArray segments = root.optJSONArray(0);
            if (segments == null) {
                out.error = "empty_segments";
                return out;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < segments.length(); i++) {
                JSONArray seg = segments.optJSONArray(i);
                if (seg != null && !seg.isNull(0)) {
                    String piece = seg.optString(0, "");
                    if (!TextUtils.isEmpty(piece)) {
                        sb.append(piece);
                    }
                }
            }
            String detected = root.length() > 2 && !root.isNull(2) ? root.optString(2, null) : null;
            if (!TextUtils.isEmpty(detected)) {
                out.detectedLang = normalizeCode(detected, false);
            }
            if (chunk.startsWith("\n") && !sb.toString().startsWith("\n")) {
                sb.insert(0, '\n');
            }
            out.ok = true;
            out.text = sb.toString();
            return out;
        } catch (Throwable e) {
            out.error = e.getMessage();
            return out;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private HttpTranslateOutcome requestGoogleClients5(String chunk, String fromLang, String toLang) {
        HttpTranslateOutcome out = new HttpTranslateOutcome();
        HttpURLConnection conn = null;
        try {
            String urlStr = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"
                    + "&sl=" + Uri.encode(fromLang)
                    + "&tl=" + Uri.encode(toLang)
                    + "&q=" + Uri.encode(chunk);
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", randomUserAgent());
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code == 429) {
                out.rateLimit = true;
                out.error = "HTTP 429";
                return out;
            }
            if (code < 200 || code >= 300) {
                out.error = "HTTP " + code;
                return out;
            }

            String body = readStreamUtf8(conn.getInputStream());
            JSONArray root = new JSONArray(new JSONTokener(body));
            StringBuilder sb = new StringBuilder();
            String detected = null;
            for (int i = 0; i < root.length(); i++) {
                Object elem = root.opt(i);
                if (elem instanceof JSONArray) {
                    JSONArray pair = (JSONArray) elem;
                    if (!pair.isNull(0)) {
                        sb.append(pair.optString(0, ""));
                    }
                    if (detected == null && pair.length() > 1 && !pair.isNull(1)) {
                        detected = pair.optString(1, null);
                    }
                } else if (elem instanceof String) {
                    sb.append((String) elem);
                }
            }
            if (sb.length() == 0) {
                out.error = "empty_clients5";
                return out;
            }
            if (!TextUtils.isEmpty(detected)) {
                out.detectedLang = normalizeCode(detected, false);
            }
            out.ok = true;
            out.text = sb.toString();
            return out;
        } catch (Throwable e) {
            out.error = e.getMessage();
            return out;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static ArrayList<String> splitRawTextForEncoding(String text, int maxEncodedLength) {
        ArrayList<String> parts = new ArrayList<>();
        if (TextUtils.isEmpty(text)) {
            return parts;
        }
        if (Uri.encode(text).length() <= maxEncodedLength) {
            parts.add(text);
            return parts;
        }
        int start = 0;
        int len = text.length();
        while (start < len) {
            // Worst-case UTF-8 percent-encoding for Cyrillic/CJK is ~9-12 chars per code unit; step conservatively then grow.
            int end = Math.min(len, start + Math.max(200, maxEncodedLength / 6));
            while (end < len && Uri.encode(text.substring(start, Math.min(len, end + 150))).length() <= maxEncodedLength) {
                end = Math.min(len, end + 150);
            }
            while (end > start + 1 && Uri.encode(text.substring(start, end)).length() > maxEncodedLength) {
                end = start + Math.max(1, (end - start) * 3 / 4);
            }
            if (end < len) {
                int nl = text.lastIndexOf('\n', end - 1);
                if (nl > start) {
                    end = nl + 1;
                } else {
                    int sp = text.lastIndexOf(' ', end - 1);
                    if (sp > start) {
                        end = sp + 1;
                    }
                }
            }
            parts.add(text.substring(start, end));
            start = end;
        }
        return parts;
    }

    private static String readStreamUtf8(InputStream is) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) > 0) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    private static String randomUserAgent() {
        int idx = (int) (Math.random() * USER_AGENTS.length);
        if (idx < 0 || idx >= USER_AGENTS.length) {
            idx = 0;
        }
        return USER_AGENTS[idx];
    }
}
