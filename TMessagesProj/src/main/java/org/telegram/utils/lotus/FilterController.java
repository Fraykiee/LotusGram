package org.telegram.utils.lotus;

import android.app.Activity;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * Local message filtering engine for LotusGram:
 * keyword/regex chat filters, local sender shadowban, and blocked user hiding.
 */
public final class FilterController {

    public static final class FilterRule {
        public final String id;
        public String query;
        public boolean regex;
        public boolean caseSensitive;
        public boolean wholeWord;
        public boolean enabled;
        private transient Pattern compiled;

        public FilterRule(String id, String query, boolean regex, boolean caseSensitive, boolean wholeWord, boolean enabled) {
            this.id = TextUtils.isEmpty(id) ? UUID.randomUUID().toString() : id;
            this.query = query == null ? "" : query;
            this.regex = regex;
            this.caseSensitive = caseSensitive;
            this.wholeWord = wholeWord;
            this.enabled = enabled;
        }

        public Pattern getPattern() {
            if (compiled != null || TextUtils.isEmpty(query)) {
                return compiled;
            }
            try {
                int flags = caseSensitive ? 0 : (Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                String expr = regex ? query : Pattern.quote(query);
                if (!regex && wholeWord) {
                    expr = "(?<!\\p{L})" + expr + "(?!\\p{L})";
                }
                compiled = Pattern.compile(expr, flags | Pattern.DOTALL);
            } catch (Throwable e) {
                FileLog.e(e);
                compiled = null;
            }
            return compiled;
        }

        public void invalidate() {
            compiled = null;
        }
    }

    private static final String PREFS_NAME = "lotus_filters_config";
    private static final String DATA_FILE = "lotus_filters.json";

    private static volatile FilterController instance;

    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<FilterRule> rules = new CopyOnWriteArrayList<>();
    private final Set<Long> shadowbannedPeers = ConcurrentHashMap.newKeySet();
    private final Object fileIoLock = new Object();
    private volatile boolean filtersEnabled;
    private volatile boolean applyInChats;
    private volatile boolean hideBlockedMessages;
    private volatile boolean hasEnabledRules;

    private FilterController() {
        prefs = ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
        reloadSettingsFromPrefs();
        Utilities.globalQueue.postRunnable(this::loadAsync);
    }

    public static boolean hasInstance() {
        return instance != null;
    }

    public static FilterController getInstance() {
        if (instance == null) {
            synchronized (FilterController.class) {
                if (instance == null) {
                    instance = new FilterController();
                }
            }
        }
        return instance;
    }

    public void reloadSettingsFromPrefs() {
        filtersEnabled = prefs.getBoolean("filters_enabled", true);
        applyInChats = prefs.getBoolean("apply_in_chats", true);
        hideBlockedMessages = prefs.getBoolean("hide_blocked_messages", true);
    }

    private void recomputeHasEnabledRules() {
        boolean any = false;
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).enabled) {
                any = true;
                break;
            }
        }
        hasEnabledRules = any;
    }

    public boolean isFiltersEnabled() {
        return filtersEnabled;
    }

    public void setFiltersEnabled(boolean enabled) {
        filtersEnabled = enabled;
        prefs.edit().putBoolean("filters_enabled", enabled).apply();
        notifyChanged();
    }

    public boolean isApplyInChats() {
        return applyInChats;
    }

    public void setApplyInChats(boolean apply) {
        applyInChats = apply;
        prefs.edit().putBoolean("apply_in_chats", apply).apply();
        notifyChanged();
    }

    public boolean isHideBlockedMessages() {
        return hideBlockedMessages;
    }

    public void setHideBlockedMessages(boolean hide) {
        hideBlockedMessages = hide;
        prefs.edit().putBoolean("hide_blocked_messages", hide).apply();
        notifyChanged();
    }

    public List<FilterRule> getRules() {
        return new ArrayList<>(rules);
    }

    public void addOrUpdateRule(FilterRule rule) {
        if (rule == null || TextUtils.isEmpty(rule.query.trim())) {
            return;
        }
        rule.invalidate();
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).id.equals(rule.id)) {
                rules.set(i, rule);
                recomputeHasEnabledRules();
                saveAsync();
                notifyChanged();
                return;
            }
        }
        rules.add(rule);
        recomputeHasEnabledRules();
        saveAsync();
        notifyChanged();
    }

    public void removeRule(String id) {
        for (int i = 0; i < rules.size(); i++) {
            if (rules.get(i).id.equals(id)) {
                rules.remove(i);
                recomputeHasEnabledRules();
                saveAsync();
                notifyChanged();
                return;
            }
        }
    }

    public void setRuleEnabled(String id, boolean enabled) {
        for (int i = 0; i < rules.size(); i++) {
            FilterRule r = rules.get(i);
            if (r.id.equals(id)) {
                r.enabled = enabled;
                recomputeHasEnabledRules();
                saveAsync();
                notifyChanged();
                return;
            }
        }
    }

    public List<Long> getShadowbannedPeers() {
        return new ArrayList<>(shadowbannedPeers);
    }

    public boolean isShadowbanned(long peerId) {
        return peerId != 0 && !shadowbannedPeers.isEmpty() && shadowbannedPeers.contains(peerId);
    }

    public void setShadowbanned(long peerId, boolean banned) {
        if (peerId == 0) return;
        if (banned) {
            shadowbannedPeers.add(peerId);
        } else {
            shadowbannedPeers.remove(peerId);
        }
        saveAsync();
        notifyChanged();
    }

    public boolean shouldHideMessage(int account, MessageObject messageObject) {
        if (!filtersEnabled || messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isOutOwner()) {
            return false;
        }
        boolean checkBlocked = hideBlockedMessages;
        boolean checkShadow = !shadowbannedPeers.isEmpty();
        boolean checkRules = applyInChats && hasEnabledRules;
        if (!checkBlocked && !checkShadow && !checkRules) {
            return false;
        }
        long senderId = messageObject.getFromChatId();
        if (checkBlocked && senderId > 0) {
            MessagesController mc = MessagesController.getInstance(account);
            if (mc.blockePeers.size() > 0 && mc.blockePeers.indexOfKey(senderId) >= 0) {
                return true;
            }
        }
        if (checkShadow && senderId != 0 && shadowbannedPeers.contains(senderId)) {
            return true;
        }
        if (checkRules) {
            CharSequence text = messageObject.messageText;
            if (TextUtils.isEmpty(text)) {
                text = messageObject.caption;
            }
            if (!TextUtils.isEmpty(text)) {
                String content = text.toString();
                for (int i = 0; i < rules.size(); i++) {
                    FilterRule rule = rules.get(i);
                    if (rule.enabled) {
                        Pattern p = rule.getPattern();
                        if (p != null && p.matcher(content).find()) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private void loadAsync() {
        boolean loadedAnything = false;
        synchronized (fileIoLock) {
            File file = new File(ApplicationLoader.applicationContext.getFilesDir(), DATA_FILE);
            if (!file.exists()) {
                return;
            }
            try (FileInputStream in = new FileInputStream(file)) {
                byte[] data = new byte[(int) file.length()];
                int read = in.read(data);
                if (read <= 0) return;
                JSONObject root = new JSONObject(new String(data, 0, read, StandardCharsets.UTF_8));
                JSONArray arr = root.optJSONArray("rules");
                if (arr != null) {
                    ArrayList<FilterRule> parsedRules = new ArrayList<>(arr.length());
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject obj = arr.optJSONObject(i);
                        if (obj == null) continue;
                        parsedRules.add(new FilterRule(
                                obj.optString("id"),
                                obj.optString("query"),
                                obj.optBoolean("regex", false),
                                obj.optBoolean("caseSensitive", false),
                                obj.optBoolean("wholeWord", false),
                                obj.optBoolean("enabled", true)
                        ));
                    }
                    if (!parsedRules.isEmpty()) {
                        for (int i = 0; i < parsedRules.size(); i++) {
                            FilterRule incoming = parsedRules.get(i);
                            boolean exists = false;
                            for (int j = 0; j < rules.size(); j++) {
                                if (rules.get(j).id.equals(incoming.id)) {
                                    exists = true;
                                    break;
                                }
                            }
                            if (!exists) {
                                rules.add(incoming);
                            }
                        }
                        recomputeHasEnabledRules();
                        loadedAnything = true;
                    }
                }
                JSONArray peers = root.optJSONArray("shadowban");
                if (peers != null) {
                    for (int i = 0; i < peers.length(); i++) {
                        long id = peers.optLong(i, 0L);
                        if (id != 0L) {
                            shadowbannedPeers.add(id);
                            loadedAnything = true;
                        }
                    }
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
        if (loadedAnything) {
            notifyChanged();
        }
    }

    private void saveAsync() {
        Utilities.globalQueue.postRunnable(() -> {
            synchronized (fileIoLock) {
                try {
                    JSONObject root = new JSONObject();
                    JSONArray arr = new JSONArray();
                    for (int i = 0; i < rules.size(); i++) {
                        FilterRule rule = rules.get(i);
                        JSONObject obj = new JSONObject();
                        obj.put("id", rule.id);
                        obj.put("query", rule.query);
                        obj.put("regex", rule.regex);
                        obj.put("caseSensitive", rule.caseSensitive);
                        obj.put("wholeWord", rule.wholeWord);
                        obj.put("enabled", rule.enabled);
                        arr.put(obj);
                    }
                    root.put("rules", arr);
                    JSONArray peers = new JSONArray();
                    for (Long id : shadowbannedPeers) {
                        peers.put(id);
                    }
                    root.put("shadowban", peers);

                    File dir = ApplicationLoader.applicationContext.getFilesDir();
                    File file = new File(dir, DATA_FILE);
                    File tmp = new File(dir, DATA_FILE + ".tmp");
                    byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(bytes);
                    }
                    if (!tmp.renameTo(file)) {
                        try (FileOutputStream out = new FileOutputStream(file)) {
                            out.write(bytes);
                        }
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    }
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }
        });
    }

    private void notifyChanged() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusFiltersUpdated));
    }
}
