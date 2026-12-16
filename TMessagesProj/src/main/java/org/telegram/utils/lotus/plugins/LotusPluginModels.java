package org.telegram.utils.lotus.plugins;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Data models for the LotusGram sandboxed JavaScript plugin engine.
 */
public final class LotusPluginModels {

    public static final int CURRENT_API_VERSION = 3;
    public static final String PERM_DEVICE_INFO = "device_info";
    public static final String PERM_NETWORK_INFO = "network_info";
    public static final String PERM_MANAGE_MESSAGES = "manage_messages";

    public static final String PERM_COMMANDS = "commands";
    public static final String PERM_SEND_MESSAGES = "send_messages";
    public static final String PERM_READ_MESSAGES = "read_messages";
    public static final String PERM_MESSAGE_MENU = "message_menu";
    public static final String PERM_NETWORK = "network";
    public static final String PERM_CLIPBOARD = "clipboard";
    public static final String PERM_STORAGE = "storage";
    public static final String PERM_UI = "ui";
    public static final String PERM_TOAST = "toast";

    public static final String MENU_MESSAGE = "MESSAGE_ACTION_MENU";
    public static final String MENU_CHAT = "CHAT_ACTION_MENU";
    public static final String MENU_PROFILE = "PROFILE_ACTION_MENU";
    public static final String MENU_CHAT_BUTTON = "CHAT_BUTTON";

    @NonNull
    public static String normalizeMenuType(@Nullable String raw) {
        if (raw == null) return MENU_MESSAGE;
        String up = raw.trim().toUpperCase(Locale.US);
        if (up.equals("CHAT") || up.equals("CHAT_MENU") || up.equals(MENU_CHAT)) {
            return MENU_CHAT;
        }
        if (up.equals("PROFILE") || up.equals("PROFILE_MENU") || up.equals(MENU_PROFILE)) {
            return MENU_PROFILE;
        }
        if (up.equals("BUTTON") || up.equals("TOOLBAR") || up.equals("CHAT_TOOLBAR") || up.equals(MENU_CHAT_BUTTON)) {
            return MENU_CHAT_BUTTON;
        }
        return MENU_MESSAGE;
    }

    public enum RiskLevel {
        LOW,
        MEDIUM,
        HIGH
    }

    public enum PluginLanguage {
        JAVASCRIPT("JS", ".lplugin", 0xFFF59E0B),
        PYTHON("PY", ".plugin", 0xFF3776AB);

        public final String badge;
        public final String extension;
        public final int badgeColor;

        PluginLanguage(String badge, String extension, int badgeColor) {
            this.badge = badge;
            this.extension = extension;
            this.badgeColor = badgeColor;
        }
    }

    public static final class PermissionInfo {
        public final String key;
        public final String title;
        public final RiskLevel risk;
        public final int color;

        public PermissionInfo(String key, String title, RiskLevel risk, int color) {
            this.key = key;
            this.title = title;
            this.risk = risk;
            this.color = color;
        }
    }

    public static PermissionInfo describePermission(@NonNull String perm) {
        switch (perm.toLowerCase(Locale.US).trim()) {
            case PERM_DEVICE_INFO:
                return new PermissionInfo(PERM_DEVICE_INFO, LocaleController.getString(R.string.LotusPluginDeviceInfo), RiskLevel.MEDIUM, 0xFFF59E0B);
            case PERM_NETWORK_INFO:
                return new PermissionInfo(PERM_NETWORK_INFO, LocaleController.getString(R.string.LotusPluginNetworkInfo), RiskLevel.MEDIUM, 0xFFF59E0B);
            case PERM_MANAGE_MESSAGES:
                return new PermissionInfo(PERM_MANAGE_MESSAGES, LocaleController.getString(R.string.LotusPluginManageMessages), RiskLevel.HIGH, 0xFFEF4444);
            case PERM_COMMANDS:
                return new PermissionInfo(PERM_COMMANDS, LocaleController.getString(R.string.LotusPluginPermCommands), RiskLevel.LOW, 0xFF5D7DF5);
            case PERM_SEND_MESSAGES:
                return new PermissionInfo(PERM_SEND_MESSAGES, LocaleController.getString(R.string.LotusPluginPermSend), RiskLevel.MEDIUM, 0xFFF59E0B);
            case PERM_READ_MESSAGES:
                return new PermissionInfo(PERM_READ_MESSAGES, LocaleController.getString(R.string.LotusPluginPermRead), RiskLevel.MEDIUM, 0xFFF59E0B);
            case PERM_MESSAGE_MENU:
                return new PermissionInfo(PERM_MESSAGE_MENU, LocaleController.getString(R.string.LotusPluginPermMenu), RiskLevel.LOW, 0xFF9C5BFF);
            case PERM_NETWORK:
                return new PermissionInfo(PERM_NETWORK, LocaleController.getString(R.string.LotusPluginPermNetwork), RiskLevel.HIGH, 0xFFEF4444);
            case PERM_CLIPBOARD:
                return new PermissionInfo(PERM_CLIPBOARD, LocaleController.getString(R.string.LotusPluginPermClipboard), RiskLevel.LOW, 0xFF2FA8E0);
            case PERM_STORAGE:
                return new PermissionInfo(PERM_STORAGE, LocaleController.getString(R.string.LotusPluginPermStorage), RiskLevel.LOW, 0xFF2EB88B);
            case PERM_UI:
                return new PermissionInfo(PERM_UI, LocaleController.getString(R.string.LotusPluginPermUi), RiskLevel.LOW, 0xFF5D7DF5);
            case PERM_TOAST:
                return new PermissionInfo(PERM_TOAST, LocaleController.getString(R.string.LotusPluginPermToast), RiskLevel.LOW, 0xFF2EB88B);
            default:
                return new PermissionInfo(perm, perm, RiskLevel.MEDIUM, 0xFF8A96A6);
        }
    }

    public static int resolveIconRes(@Nullable String iconName) {
        if (iconName == null) {
            return R.drawable.msg_bots;
        }
        String key = iconName.toLowerCase(Locale.US).trim();
        if (key.startsWith("msg_")) {
            key = key.substring(4);
        }
        switch (key) {
            case "magic":
            case "spark":
            case "sparkles":
            case "emoji_activities":
                return R.drawable.msg_emoji_activities;
            case "inspect":
            case "info":
                return R.drawable.msg_info;
            case "search":
                return R.drawable.msg_search;
            case "format":
            case "edit":
            case "text":
                return R.drawable.msg_edit;
            case "globe":
            case "net":
            case "network":
            case "rate":
            case "link":
            case "link2":
                return R.drawable.msg_link2;
            case "bolt":
            case "fast":
            case "instant":
            case "snippet":
            case "snippets":
                return R.drawable.msg_instant;
            case "shield":
            case "lock":
            case "ghost":
                return R.drawable.ic_lotus_ghost;
            case "spy":
            case "eye":
                return R.drawable.ic_lotus_spy;
            case "filter":
                return R.drawable.ic_lotus_filter;
            case "translate":
                return R.drawable.msg_translate;
            case "copy":
                return R.drawable.msg_copy;
            case "settings":
                return R.drawable.msg_settings;
            case "forward":
                return R.drawable.msg_forward;
            case "share":
                return R.drawable.msg_share;
            case "send":
                return R.drawable.msg_send;
            case "pin":
                return R.drawable.msg_pin;
            case "star":
            case "fave":
            case "favorite":
                return R.drawable.msg_fave;
            case "download":
                return R.drawable.msg_download;
            case "delete":
            case "trash":
                return R.drawable.msg_delete;
            case "gallery":
            case "photo":
            case "image":
                return R.drawable.msg_gallery;
            case "palette":
            case "theme":
            case "color":
                return R.drawable.msg_palette;
            case "help":
            case "question":
            case "docs":
                return R.drawable.msg_help;
            case "groups":
            case "users":
                return R.drawable.msg_groups;
            case "block":
                return R.drawable.msg_block;
            case "retry":
            case "reload":
            case "refresh":
                return R.drawable.msg_retry;
            case "folders":
            case "folder":
                return R.drawable.msg_folders;
            case "list":
                return R.drawable.msg_list;
            case "msgbubble":
            case "chat":
            case "message":
                return R.drawable.msg_msgbubble;
            case "reactions2":
            case "heart":
                return R.drawable.msg_reactions2;
            case "openin":
                return R.drawable.msg_openin;
            case "code":
            case "bots":
            case "bot":
            default:
                return R.drawable.msg_bots;
        }
    }

    public static final class PluginMeta {
        @NonNull public final String id;
        @NonNull public final String name;
        @NonNull public final String version;
        @NonNull public final String author;
        @NonNull public final String description;
        @NonNull public final String icon;
        public final int accentColor;
        public final int minApiVersion, targetApiVersion;
        @NonNull public final PluginLanguage language;
        @NonNull public final List<String> permissions;
        @Nullable public final File sourceFile;
        public final long fileSizeBytes;

        public PluginMeta(
                @NonNull String id,
                @NonNull String name,
                @NonNull String version,
                @NonNull String author,
                @NonNull String description,
                @NonNull String icon,
                int accentColor,
                int minApiVersion, int targetApiVersion,
                @NonNull PluginLanguage language,
                @NonNull List<String> permissions,
                @Nullable File sourceFile,
                long fileSizeBytes
        ) {
            this.id = id;
            this.name = name;
            this.version = version;
            this.author = author;
            this.description = description;
            this.icon = icon;
            this.accentColor = accentColor;
            this.minApiVersion = minApiVersion;
            this.targetApiVersion = targetApiVersion;
            this.language = language;
            this.permissions = Collections.unmodifiableList(new ArrayList<>(permissions));
            this.sourceFile = sourceFile;
            this.fileSizeBytes = fileSizeBytes;
        }

        public boolean hasPermission(@NonNull String perm) {
            for (int i = 0; i < permissions.size(); i++) {
                if (perm.equalsIgnoreCase(permissions.get(i))) {
                    return true;
                }
            }
            return false;
        }
    }

    public static final class SettingSpec {
        @NonNull public final String type; // header, switch, input, selector, slider, text, button, divider
        @NonNull public final String key;
        @NonNull public final String title;
        @NonNull public final String subtitle;
        @NonNull public final String defaultValue;
        @NonNull public final List<String> options;
        public final int min;
        public final int max;
        @NonNull public final String actionName;
        @NonNull public final String onChangeCallbackId;

        public SettingSpec(
                @NonNull String type,
                @NonNull String key,
                @NonNull String title,
                @NonNull String subtitle,
                @NonNull String defaultValue,
                @NonNull List<String> options,
                int min,
                int max,
                @NonNull String actionName
        ) {
            this(type, key, title, subtitle, defaultValue, options, min, max, actionName, "");
        }

        public SettingSpec(
                @NonNull String type,
                @NonNull String key,
                @NonNull String title,
                @NonNull String subtitle,
                @NonNull String defaultValue,
                @NonNull List<String> options,
                int min,
                int max,
                @NonNull String actionName,
                @NonNull String onChangeCallbackId
        ) {
            this.type = type;
            this.key = key;
            this.title = title;
            this.subtitle = subtitle;
            this.defaultValue = defaultValue;
            this.options = Collections.unmodifiableList(new ArrayList<>(options));
            this.min = min;
            this.max = max;
            this.actionName = actionName;
            this.onChangeCallbackId = onChangeCallbackId;
        }
    }

    /**
     * Mutable invocation record passed across bridged exteraGram MethodHook callbacks.
     */
    public static final class HookCall {
        @NonNull public final Object[] args;
        public boolean hasEarlyResult;
        @Nullable public Object earlyResult;

        public HookCall(@NonNull Object[] args) {
            this.args = args;
        }

        public boolean getBooleanArg(int index, boolean fallback) {
            if (index < 0 || index >= args.length || args[index] == null) {
                return fallback;
            }
            Object v = args[index];
            if (v instanceof Boolean) {
                return (Boolean) v;
            }
            return "true".equalsIgnoreCase(String.valueOf(v));
        }
    }

    /**
     * Allowlisted sandbox proxy for bridged Telegram objects (e.g. MediaController) exposed to MethodHook plugins.
     */
    public static final class SafeJavaObjectProxy {
        private final Object target;
        private final String className;

        public SafeJavaObjectProxy(@Nullable Object target, @NonNull String className) {
            this.target = target;
            this.className = className;
        }

        public SafeJavaClassProxy getClassProxy() {
            return new SafeJavaClassProxy(className);
        }

        public void cleanupPlayer(boolean notify, boolean stopService) {
            if (target instanceof org.telegram.messenger.MediaController) {
                ((org.telegram.messenger.MediaController) target).cleanupPlayer(notify, stopService);
            }
        }

        @Nullable
        public Object readField(@NonNull String fieldName) {
            return readAllowlistedField(fieldName);
        }

        @Nullable
        Object readAllowlistedField(@NonNull String fieldName) {
            if (target == null) return null;
            if (target instanceof org.telegram.messenger.MediaController) {
                if ("playingMessageObject".equals(fieldName)) {
                    org.telegram.messenger.MessageObject msg = ((org.telegram.messenger.MediaController) target).getPlayingMessageObject();
                    return msg != null ? new SafeMessageProxy(msg) : null;
                }
                if ("voiceMessagesPlaylist".equals(fieldName)) {
                    try {
                        java.lang.reflect.Field f = org.telegram.messenger.MediaController.class.getDeclaredField("voiceMessagesPlaylist");
                        f.setAccessible(true);
                        Object raw = f.get(target);
                        if (raw instanceof java.util.List) {
                            return new SafeListProxy((java.util.List<?>) raw);
                        }
                    } catch (Throwable ignore) {
                    }
                    return null;
                }
            }
            return null;
        }
    }

    public static final class SafeJavaClassProxy {
        private final String className;

        public SafeJavaClassProxy(@NonNull String className) {
            this.className = className;
        }

        public String getName() {
            return className;
        }

        public SafeJavaFieldProxy getDeclaredField(String fieldName) {
            if ("playingMessageObject".equals(fieldName) || "voiceMessagesPlaylist".equals(fieldName)) {
                return new SafeJavaFieldProxy(fieldName);
            }
            throw new IllegalArgumentException("Field not exposed in sandbox: " + fieldName);
        }

        @Nullable
        public SafeJavaClassProxy getSuperclass() {
            return null;
        }
    }

    public static final class SafeJavaFieldProxy {
        private final String fieldName;

        public SafeJavaFieldProxy(@NonNull String fieldName) {
            this.fieldName = fieldName;
        }

        public void setAccessible(boolean flag) {
            // Allowlisted safe proxy — no raw reflection needed
        }

        @Nullable
        public Object get(@Nullable Object owner) {
            if (owner instanceof SafeJavaObjectProxy) {
                return ((SafeJavaObjectProxy) owner).readAllowlistedField(fieldName);
            }
            return null;
        }
    }

    public static final class SafeMessageProxy {
        final org.telegram.messenger.MessageObject message;

        public SafeMessageProxy(@NonNull org.telegram.messenger.MessageObject message) {
            this.message = message;
        }

        public boolean isVoice() {
            return message.isVoice();
        }

        public boolean isRoundVideo() {
            return message.isRoundVideo();
        }

        public long getDialogId() {
            return message.getDialogId();
        }

        public int getId() {
            return message.getId();
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o instanceof SafeMessageProxy) {
                return message.equals(((SafeMessageProxy) o).message);
            }
            return message.equals(o);
        }

        @Override
        public int hashCode() {
            return message.hashCode();
        }
    }

    public static final class SafeListProxy {
        private final java.util.List<?> list;

        public SafeListProxy(@NonNull java.util.List<?> list) {
            this.list = list;
        }

        public int size() {
            return list.size();
        }

        public int indexOf(@Nullable Object item) {
            Object raw = item instanceof SafeMessageProxy ? ((SafeMessageProxy) item).message : item;
            return list.indexOf(raw);
        }

        @Nullable
        public Object get(int index) {
            if (index < 0 || index >= list.size()) {
                return null;
            }
            Object el = list.get(index);
            if (el instanceof org.telegram.messenger.MessageObject) {
                return new SafeMessageProxy((org.telegram.messenger.MessageObject) el);
            }
            return el;
        }

        @Nullable
        public Object __py_get(int index) {
            return get(index);
        }
    }

    public static final class MenuActionItem {
        @NonNull public final String pluginId;
        @NonNull public final String actionId;
        @NonNull public final String title;
        @NonNull public final String iconName;

        public MenuActionItem(
                @NonNull String pluginId,
                @NonNull String actionId,
                @NonNull String title,
                @NonNull String iconName
        ) {
            this.pluginId = pluginId;
            this.actionId = actionId;
            this.title = title;
            this.iconName = iconName;
        }
    }

    /**
     * Client-wide interactive menu / button entry registered dynamically by a plugin
     * (compatible with exteraGram's MenuItemData + LotusGram Chat ActionBar quick buttons).
     */
    public static final class DynamicMenuItem {
        @NonNull public final String pluginId;
        @NonNull public final String itemId;
        @NonNull public final String menuType;
        @NonNull public final String text;
        @NonNull public final String subtext;
        @NonNull public final String iconName;
        public final int iconRes;
        public final int accentColor;
        @NonNull public final String callbackId;

        public DynamicMenuItem(
                @NonNull String pluginId,
                @NonNull String itemId,
                @NonNull String menuType,
                @NonNull String text,
                @NonNull String subtext,
                @NonNull String iconName,
                int accentColor,
                @NonNull String callbackId
        ) {
            this.pluginId = pluginId;
            this.itemId = itemId;
            this.menuType = normalizeMenuType(menuType);
            this.text = text;
            this.subtext = subtext;
            this.iconName = iconName;
            this.iconRes = resolveIconRes(iconName);
            this.accentColor = accentColor;
            this.callbackId = callbackId;
        }
    }

    public static final class OutgoingHookResult {
        public enum Action {
            PASS,
            MODIFY,
            CANCEL
        }

        public static final OutgoingHookResult PASS = new OutgoingHookResult(Action.PASS, null);
        public static final OutgoingHookResult CANCEL = new OutgoingHookResult(Action.CANCEL, null);

        @NonNull public final Action action;
        @Nullable public final String newText;
        public final boolean stopPropagation;

        @Nullable public final java.util.ArrayList<org.telegram.tgnet.TLRPC.MessageEntity> entities;

        public OutgoingHookResult(@NonNull Action action, @Nullable String newText) {
            this(action, newText, null);
        }

        public OutgoingHookResult(Action action, String newText, java.util.ArrayList<org.telegram.tgnet.TLRPC.MessageEntity> entities) {
            this(action, newText, entities, false);
        }

        public OutgoingHookResult(Action action, String newText, java.util.ArrayList<org.telegram.tgnet.TLRPC.MessageEntity> entities, boolean stopPropagation) {
            this.stopPropagation = stopPropagation;
            this.action = action;
            this.newText = newText;
            this.entities = entities;
        }

        public static OutgoingHookResult modify(@NonNull String text) {
            return new OutgoingHookResult(Action.MODIFY, text);
        }
    }

    public static final class LogEntry {
        public final long timestampMs;
        @NonNull public final String level; // INFO, WARN, ERROR
        @NonNull public final String message;

        public LogEntry(long timestampMs, @NonNull String level, @NonNull String message) {
            this.timestampMs = timestampMs;
            this.level = level;
            this.message = message;
        }
    }

    public static final class PluginRecord {
        private static final int MAX_LOGS = 80;
        final java.util.TreeMap<Integer, Integer> pythonLines = new java.util.TreeMap<>();

        @NonNull public PluginMeta meta;
        public volatile boolean enabled;
        public volatile boolean loaded;
        public volatile boolean autoDisabledByCrash;
        @Nullable public volatile String lastError;
        public volatile int consecutiveErrors;
        public volatile long totalCalls;
        public volatile long totalMicros;
        public volatile boolean hasOnCommand;
        public volatile boolean hasOnSendMessage;
        public volatile boolean hasOnReceiveMessage;
        public volatile boolean hasOnMessageMenu;
        @NonNull public volatile List<SettingSpec> settings = Collections.emptyList();
        private final ArrayDeque<LogEntry> logs = new ArrayDeque<>(MAX_LOGS);

        public PluginRecord(@NonNull PluginMeta meta, boolean enabled) {
            this.meta = meta;
            this.enabled = enabled;
        }

        public void addLog(@NonNull String level, @NonNull String msg) {
            synchronized (logs) {
                if (logs.size() >= MAX_LOGS) {
                    logs.removeFirst();
                }
                logs.addLast(new LogEntry(System.currentTimeMillis(), level, msg));
            }
        }

        public List<LogEntry> getLogsSnapshot() {
            synchronized (logs) {
                return new ArrayList<>(logs);
            }
        }

        public void clearLogs() {
            synchronized (logs) {
                logs.clear();
            }
        }

        public void recordCallMicros(long micros) {
            totalCalls++;
            totalMicros += Math.max(0L, micros);
        }

        public String getPerfSummary() {
            long calls = totalCalls;
            if (calls <= 0) {
                return "";
            }
            double avgMs = (totalMicros / (double) calls) / 1000.0;
            return String.format(Locale.US, "%.2f ms · %d", avgMs, calls);
        }
    }

    public static final class CatalogTemplate {
        @NonNull public final String id;
        @NonNull public final String sourceCode;
        @NonNull public final PluginMeta meta;

        public CatalogTemplate(@NonNull String id, @NonNull String sourceCode, @NonNull PluginMeta meta) {
            this.id = id;
            this.sourceCode = sourceCode;
            this.meta = meta;
        }
    }

    private LotusPluginModels() {
    }
}
