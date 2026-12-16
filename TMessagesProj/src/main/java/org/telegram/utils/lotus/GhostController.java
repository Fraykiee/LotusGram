package org.telegram.utils.lotus;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.StatsController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Controls Ghost Mode privacy features (global or per-account).
 * Supports 5 core stealth toggles with per-option locking, read-on-actions,
 * scheduled delay sending, silent mode, offline enforcement, and story stealth prompt.
 */
public final class GhostController {

    public enum Option {
        DONT_READ_MESSAGES("dont_read_messages"),
        DONT_READ_STORIES("dont_read_stories"),
        DONT_SEND_ONLINE("dont_send_online"),
        DONT_SEND_TYPING("dont_send_typing"),
        AUTO_OFFLINE("auto_offline");

        public final String key;

        Option(String key) {
            this.key = key;
        }
    }

    public enum SilentMode {
        NEVER,
        ALWAYS,
        GROUPS_ONLY
    }

    public static final int SCOPE_GLOBAL = -1;
    private static final String PREFS_NAME = "lotus_ghost_config";
    private static final long TEMP_READ_WINDOW_MS = 10_000L;
    private static final long AUTO_SCHEDULE_SUPPRESS_WINDOW_MS = 35_000L;
    private static final long SPEED_SAMPLE_TTL_MS = 10 * 60_000L;
    private static final Option[] ALL_OPTIONS = Option.values();
    private static final int OPTION_COUNT = ALL_OPTIONS.length;
    private static final int SCOPE_SLOTS = UserConfig.MAX_ACCOUNT_COUNT + 1;

    private static final class ScopeState {
        final boolean useCustom;
        final boolean master;
        final boolean[] options;
        final boolean[] locked;
        final int activeCount;
        final boolean readOnActions;
        final boolean scheduledSend;
        final SilentMode silentMode;
        final boolean suggestStories;

        ScopeState(
                boolean useCustom,
                boolean master,
                boolean[] options,
                boolean[] locked,
                int activeCount,
                boolean readOnActions,
                boolean scheduledSend,
                SilentMode silentMode,
                boolean suggestStories
        ) {
            this.useCustom = useCustom;
            this.master = master;
            this.options = options;
            this.locked = locked;
            this.activeCount = activeCount;
            this.readOnActions = readOnActions;
            this.scheduledSend = scheduledSend;
            this.silentMode = silentMode;
            this.suggestStories = suggestStories;
        }
    }

    private static volatile GhostController instance;

    private final SharedPreferences prefs;
    private final AtomicReferenceArray<ScopeState> scopeStates = new AtomicReferenceArray<>(SCOPE_SLOTS);
    private final AtomicIntegerArray persistedLastOfflineCache = new AtomicIntegerArray(UserConfig.MAX_ACCOUNT_COUNT);
    private final ConcurrentHashMap<Long, Long> tempAllowedReadDialogs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> recentAutoScheduledDialogs = new ConcurrentHashMap<>();
    private volatile double measuredUploadBytesPerSec;
    private volatile int measuredUploadNetworkType = -1;
    private volatile long measuredUploadTimestampMs;
    private final ConcurrentHashMap<Integer, Runnable> pendingOfflineRunnables = new ConcurrentHashMap<>();

    private GhostController() {
        prefs = ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
        reloadSettingsFromPrefs();
    }

    public static boolean hasInstance() {
        return instance != null;
    }

    public static GhostController getInstance() {
        if (instance == null) {
            synchronized (GhostController.class) {
                if (instance == null) {
                    instance = new GhostController();
                }
            }
        }
        return instance;
    }

    private static int scopeToSlot(int scope) {
        if (scope == SCOPE_GLOBAL) {
            return 0;
        }
        if (scope >= 0 && scope < UserConfig.MAX_ACCOUNT_COUNT) {
            return scope + 1;
        }
        return -1;
    }

    private ScopeState readScopeStateFromPrefs(int scope) {
        boolean useCustom = scope >= 0 && prefs.getBoolean(scopedKey(scope, "use_custom"), false);
        boolean[] options = new boolean[OPTION_COUNT];
        boolean[] locked = new boolean[OPTION_COUNT];
        int active = 0;
        for (int i = 0; i < OPTION_COUNT; i++) {
            Option opt = ALL_OPTIONS[i];
            boolean on = prefs.getBoolean(scopedKey(scope, opt.key), false);
            options[i] = on;
            if (on) active++;
            locked[i] = prefs.getBoolean(scopedKey(scope, opt.key + "_lock"), false);
        }
        boolean readOnActions = prefs.getBoolean(scopedKey(scope, "read_on_actions"), false);
        boolean scheduledSend = prefs.getBoolean(scopedKey(scope, "scheduled_send"), false);
        String silentName = prefs.getString(scopedKey(scope, "silent_mode"), SilentMode.NEVER.name());
        SilentMode silentMode;
        try {
            silentMode = SilentMode.valueOf(silentName);
        } catch (IllegalArgumentException e) {
            silentMode = SilentMode.NEVER;
        }
        boolean suggestStories = prefs.getBoolean(scopedKey(scope, "suggest_stories"), true);
        // Old installs only stored individual options. A single story preference
        // must not implicitly enable automatic scheduling or the master switch.
        boolean allUnlocked = true;
        boolean anyUnlocked = false;
        for (int i = 0; i < OPTION_COUNT; i++) {
            if (!locked[i]) {
                anyUnlocked = true;
                allUnlocked &= options[i];
            }
        }
        boolean master = prefs.getBoolean(scopedKey(scope, "master"), allUnlocked && anyUnlocked);
        return new ScopeState(useCustom, master && active > 0, options, locked, active, readOnActions, scheduledSend, silentMode, suggestStories);
    }

    private void refreshScopeState(int scope) {
        int slot = scopeToSlot(scope);
        if (slot >= 0) {
            scopeStates.set(slot, readScopeStateFromPrefs(scope));
        }
    }

    private ScopeState getScopeState(int scope) {
        int slot = scopeToSlot(scope);
        if (slot >= 0) {
            ScopeState state = scopeStates.get(slot);
            if (state != null) {
                return state;
            }
            state = readScopeStateFromPrefs(scope);
            // A background reader must not overwrite a newer UI toggle.
            if (scopeStates.compareAndSet(slot, null, state)) return state;
            return scopeStates.get(slot);
        }
        return readScopeStateFromPrefs(scope);
    }

    public void reloadSettingsFromPrefs() {
        scopeStates.set(0, readScopeStateFromPrefs(SCOPE_GLOBAL));
        for (int a : UserConfig.getKnownActiveSlots()) {
            scopeStates.set(a + 1, readScopeStateFromPrefs(a));
            persistedLastOfflineCache.set(a, prefs.getInt("acc_" + a + "_last_offline_ts", 0));
        }
    }

    public static boolean isReadTemporarilyAllowed() {
        return getInstance().hasAnyTempAllowedRead();
    }

    public boolean isReadTemporarilyAllowed(long dialogId) {
        if (dialogId == 0) {
            return hasAnyTempAllowedRead();
        }
        Long until = tempAllowedReadDialogs.get(dialogId);
        if (until == null) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        if (now <= until) {
            return true;
        }
        tempAllowedReadDialogs.remove(dialogId);
        return false;
    }

    private boolean hasAnyTempAllowedRead() {
        if (tempAllowedReadDialogs.isEmpty()) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        boolean valid = false;
        Iterator<Map.Entry<Long, Long>> it = tempAllowedReadDialogs.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Long> e = it.next();
            if (now <= e.getValue()) {
                valid = true;
            } else {
                it.remove();
            }
        }
        return valid;
    }

    public boolean isAccountCustom(int account) {
        if (account < 0) return false;
        return getScopeState(account).useCustom;
    }

    public void setAccountCustom(int account, boolean custom) {
        if (account < 0) return;
        boolean wasCustom = isAccountCustom(account);
        if (custom && !wasCustom) {
            SharedPreferences.Editor editor = prefs.edit();
            for (Option option : ALL_OPTIONS) {
                editor.putBoolean(scopedKey(account, option.key), getOption(SCOPE_GLOBAL, option));
                editor.putBoolean(scopedKey(account, option.key + "_lock"), isOptionLocked(SCOPE_GLOBAL, option));
            }
            editor.putBoolean(scopedKey(account, "master"), isGhostMasterEnabled(SCOPE_GLOBAL));
            editor.putBoolean(scopedKey(account, "read_on_actions"), getReadOnActions(SCOPE_GLOBAL));
            editor.putBoolean(scopedKey(account, "scheduled_send"), getUseScheduledSend(SCOPE_GLOBAL));
            editor.putString(scopedKey(account, "silent_mode"), getSendSilentMode(SCOPE_GLOBAL).name());
            editor.putBoolean(scopedKey(account, "suggest_stories"), getSuggestGhostForStories(SCOPE_GLOBAL));
            editor.putBoolean(scopedKey(account, "use_custom"), true);
            editor.apply();
        } else {
            prefs.edit().putBoolean(scopedKey(account, "use_custom"), custom).apply();
        }
        refreshScopeState(account);
        onGhostStateChanged(account);
    }

    public int resolveEffectiveScope(int account) {
        if (account < 0) return SCOPE_GLOBAL;
        return isAccountCustom(account) ? account : SCOPE_GLOBAL;
    }

    public boolean getOption(int scope, Option option) {
        int resolved = scope == SCOPE_GLOBAL ? SCOPE_GLOBAL : resolveEffectiveScope(scope);
        return getScopeState(resolved).options[option.ordinal()];
    }

    public boolean getOptionRaw(int scope, Option option) {
        return getScopeState(scope).options[option.ordinal()];
    }

    public void setOption(int scope, Option option, boolean value) {
        ScopeState before = getScopeState(scope);
        boolean lastOff = !value && before.options[option.ordinal()] && before.activeCount == 1;
        prefs.edit().putBoolean(scopedKey(scope, option.key), value)
                .putBoolean(scopedKey(scope, "master"), before.master && !lastOff).apply();
        refreshScopeState(scope);
        onGhostStateChanged(scope);
    }

    public boolean toggleOption(int scope, Option option) {
        boolean next = !getOptionRaw(scope, option);
        setOption(scope, option, next);
        return next;
    }

    public boolean isOptionLocked(int scope, Option option) {
        return getScopeState(scope).locked[option.ordinal()];
    }

    public boolean toggleOptionLocked(int scope, Option option) {
        boolean next = !isOptionLocked(scope, option);
        prefs.edit().putBoolean(scopedKey(scope, option.key + "_lock"), next)
                .putBoolean(scopedKey(scope, "master"), isGhostMasterEnabled(scope)).apply();
        refreshScopeState(scope);
        notifyChanged();
        return next;
    }

    public int getActiveCount(int scope) {
        return getScopeState(scope).activeCount;
    }

    public boolean isGhostMasterEnabled(int scope) {
        return getScopeState(scope).master;
    }

    public void setGhostMasterEnabled(int scope, boolean enabled) {
        SharedPreferences.Editor editor = prefs.edit();
        ScopeState state = getScopeState(scope);
        editor.putBoolean(scopedKey(scope, "master"), enabled);
        for (int i = 0; i < OPTION_COUNT; i++) {
            if (!state.locked[i]) {
                editor.putBoolean(scopedKey(scope, ALL_OPTIONS[i].key), enabled);
            }
        }
        editor.apply();
        refreshScopeState(scope);
        onGhostStateChanged(scope);
    }

    public boolean isDontReadMessages(int account) {
        return getOption(account, Option.DONT_READ_MESSAGES);
    }

    public boolean isDontReadStories(int account) {
        return getOption(account, Option.DONT_READ_STORIES);
    }

    public boolean isDontSendOnline(int account) {
        return getOption(account, Option.DONT_SEND_ONLINE);
    }

    public boolean isDontSendTyping(int account) {
        return getOption(account, Option.DONT_SEND_TYPING);
    }

    public boolean isAutoOffline(int account) {
        return getOption(account, Option.AUTO_OFFLINE);
    }

    public boolean getReadOnActions(int scope) {
        int resolved = scope == SCOPE_GLOBAL ? SCOPE_GLOBAL : resolveEffectiveScope(scope);
        return getScopeState(resolved).readOnActions;
    }

    public void setReadOnActions(int scope, boolean value) {
        prefs.edit().putBoolean(scopedKey(scope, "read_on_actions"), value).apply();
        refreshScopeState(scope);
        notifyChanged();
    }

    public boolean getUseScheduledSend(int scope) {
        int resolved = scope == SCOPE_GLOBAL ? SCOPE_GLOBAL : resolveEffectiveScope(scope);
        return getScopeState(resolved).scheduledSend;
    }

    /**
     * Scheduled ghost send is active only when Ghost Mode itself is enabled
     * and the scheduled-send behavior toggle is turned on.
     */
    public boolean isGhostScheduledSendActive(int account) {
        int resolved = resolveEffectiveScope(account);
        return isGhostMasterEnabled(resolved) && getUseScheduledSend(account);
    }

    public void noteAutoScheduledSend(int account, long dialogId, int delaySeconds) {
        if (dialogId == 0) {
            return;
        }
        long windowMs = Math.max(AUTO_SCHEDULE_SUPPRESS_WINDOW_MS, (Math.max(0, delaySeconds) + 60L) * 1000L);
        recentAutoScheduledDialogs.put(account + "_" + dialogId, SystemClock.elapsedRealtime() + windowMs);
    }

    public boolean shouldSuppressScheduledOpen(int account, long dialogId) {
        String key = account + "_" + dialogId;
        if (!isGhostScheduledSendActive(account)) {
            recentAutoScheduledDialogs.remove(key);
            return false;
        }
        Long until = recentAutoScheduledDialogs.get(key);
        if (until != null) {
            if (until > SystemClock.elapsedRealtime()) {
                return true;
            }
            recentAutoScheduledDialogs.remove(key);
        }
        return false;
    }

    public void recordUploadSample(long bytes, long elapsedMs) {
        if (bytes < 4096L || elapsedMs <= 20L) {
            return;
        }
        double sampleBps = (bytes * 1000.0) / elapsedMs;
        sampleBps = Math.max(4_000.0, Math.min(20_000_000.0, sampleBps));
        int netType = ApplicationLoader.getCurrentNetworkType();
        long now = SystemClock.elapsedRealtime();
        if (measuredUploadNetworkType != netType || measuredUploadBytesPerSec <= 0 || now - measuredUploadTimestampMs > SPEED_SAMPLE_TTL_MS) {
            measuredUploadBytesPerSec = sampleBps;
        } else {
            measuredUploadBytesPerSec = measuredUploadBytesPerSec * 0.65 + sampleBps * 0.35;
        }
        measuredUploadNetworkType = netType;
        measuredUploadTimestampMs = now;
    }

    public double estimateUploadBytesPerSec(int account) {
        int netType = ApplicationLoader.getCurrentNetworkType();
        double baseBps;
        if (ApplicationLoader.isConnectionSlow()) {
            baseBps = 28_000.0;
        } else if (netType == StatsController.TYPE_WIFI) {
            baseBps = 650_000.0;
        } else if (netType == StatsController.TYPE_ROAMING) {
            baseBps = 50_000.0;
        } else {
            baseBps = 200_000.0;
        }

        try {
            ConnectivityManager cm = (ConnectivityManager) ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities nc = active != null ? cm.getNetworkCapabilities(active) : null;
                if (nc != null) {
                    int upKbps = nc.getLinkUpstreamBandwidthKbps();
                    if (upKbps > 0) {
                        double linkBytesPerSec = (upKbps * 1000.0 / 8.0) * 0.30;
                        if (upKbps < 1500) {
                            baseBps = Math.min(baseBps, Math.max(12_000.0, linkBytesPerSec));
                        } else if (!ApplicationLoader.isConnectionSlow()) {
                            baseBps = Math.min(2_500_000.0, Math.max(45_000.0, Math.min(baseBps * 1.8, linkBytesPerSec)));
                        }
                    }
                }
            }
        } catch (Throwable ignore) {
        }

        long now = SystemClock.elapsedRealtime();
        if (measuredUploadNetworkType == netType && measuredUploadBytesPerSec > 0 && now - measuredUploadTimestampMs <= SPEED_SAMPLE_TTL_MS) {
            baseBps = Math.min(baseBps * 1.4, measuredUploadBytesPerSec * 0.85);
        }

        if (account >= 0 && ConnectionsManager.getInstance(account).getConnectionState() != ConnectionsManager.ConnectionStateConnected) {
            baseBps *= 0.55;
        }
        return Math.max(10_000.0, baseBps);
    }

    /**
     * Computes schedule delay in seconds from total payload bytes, optional video transcode
     * cost, and current estimated upload bandwidth so uploads finish before schedule_date fires.
     */
    public int computeScheduledSendDelaySeconds(int account, long mediaBytes, boolean videoTranscode, int videoDurationSec) {
        if (mediaBytes <= 0 && !videoTranscode) {
            int base = ApplicationLoader.isConnectionSlow() ? 18 : 13;
            if (account >= 0 && ConnectionsManager.getInstance(account).getConnectionState() != ConnectionsManager.ConnectionStateConnected) {
                base += 8;
            }
            return base;
        }
        double bps = estimateUploadBytesPerSec(account);
        long safeBytes = Math.max(32_768L, mediaBytes);
        double uploadSeconds = safeBytes / bps;
        double transcodeSeconds = videoTranscode ? Math.max(4.0, Math.max(1, videoDurationSec) * 0.45) : 0.0;
        double rawWork = uploadSeconds + transcodeSeconds;
        double margin = Math.max(5.0, rawWork * 0.35);
        int connPenalty = (account >= 0 && ConnectionsManager.getInstance(account).getConnectionState() != ConnectionsManager.ConnectionStateConnected) ? 10 : 0;
        int baseOverhead = 12;
        int total = (int) Math.ceil(baseOverhead + rawWork + margin + connPenalty);
        return Math.max(14, Math.min(600, total));
    }

    public int getPersistedLastOfflineTime(int account) {
        if (account < 0) {
            return 0;
        }
        if (account < UserConfig.MAX_ACCOUNT_COUNT) {
            return persistedLastOfflineCache.get(account);
        }
        return prefs.getInt("acc_" + account + "_last_offline_ts", 0);
    }

    public void savePersistedLastOfflineTime(int account, int timestamp) {
        if (account < 0 || timestamp <= 10_000) {
            return;
        }
        if (account < UserConfig.MAX_ACCOUNT_COUNT) {
            persistedLastOfflineCache.set(account, timestamp);
        }
        prefs.edit().putInt("acc_" + account + "_last_offline_ts", timestamp).apply();
    }

    public void setUseScheduledSend(int scope, boolean value) {
        prefs.edit().putBoolean(scopedKey(scope, "scheduled_send"), value).apply();
        refreshScopeState(scope);
        notifyChanged();
    }

    public SilentMode getSendSilentMode(int scope) {
        int resolved = scope == SCOPE_GLOBAL ? SCOPE_GLOBAL : resolveEffectiveScope(scope);
        return getScopeState(resolved).silentMode;
    }

    public void setSendSilentMode(int scope, SilentMode mode) {
        prefs.edit().putString(scopedKey(scope, "silent_mode"), mode.name()).apply();
        refreshScopeState(scope);
        notifyChanged();
    }

    public boolean shouldSendSilent(int account, long dialogId) {
        SilentMode mode = getSendSilentMode(account);
        if (mode == SilentMode.ALWAYS) {
            return true;
        }
        if (mode == SilentMode.GROUPS_ONLY) {
            return dialogId < 0;
        }
        return false;
    }

    public boolean getSuggestGhostForStories(int scope) {
        int resolved = scope == SCOPE_GLOBAL ? SCOPE_GLOBAL : resolveEffectiveScope(scope);
        return getScopeState(resolved).suggestStories;
    }

    public void setSuggestGhostForStories(int scope, boolean value) {
        prefs.edit().putBoolean(scopedKey(scope, "suggest_stories"), value).apply();
        refreshScopeState(scope);
        notifyChanged();
    }

    public void triggerAutoOffline(int account) {
        if (account < 0 || !UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        TL_account.updateStatus req = new TL_account.updateStatus();
        req.offline = true;
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
        });
    }

    /**
     * Immediately sends offline=true and schedules a follow-up offline pulse after 900ms
     * so server-side RPCs (send, reaction, edit) do not leave the account shown as Online.
     */
    public void forceOfflineSoon(int account) {
        if (account < 0 || !UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        if (!isDontSendOnline(account) && !isAutoOffline(account)) {
            return;
        }
        MessagesController.getInstance(account).markLotusOfflineNeeded();
        MessagesController.getInstance(account).applySelfOfflineLocally();
        triggerAutoOffline(account);
        Runnable prev = pendingOfflineRunnables.remove(account);
        if (prev != null) {
            Utilities.stageQueue.cancelRunnable(prev);
        }
        Runnable pulse = () -> {
            pendingOfflineRunnables.remove(account);
            if (isDontSendOnline(account) || isAutoOffline(account)) {
                MessagesController.getInstance(account).markLotusOfflineNeeded();
                triggerAutoOffline(account);
            }
        };
        pendingOfflineRunnables.put(account, pulse);
        Utilities.stageQueue.postRunnable(pulse, 900L);
    }

    public void onAppBackgrounded() {
        for (int a : UserConfig.getKnownActiveSlots()) {
            if (UserConfig.getInstance(a).isClientActivated() && (isAutoOffline(a) || isDontSendOnline(a))) {
                MessagesController.getInstance(a).markLotusOfflineNeeded();
                MessagesController.getInstance(a).applySelfOfflineLocally();
                triggerAutoOffline(a);
            }
        }
    }

    public void markDialogReadIfNeededOnAction(int account, long dialogId) {
        if (!getReadOnActions(account) || dialogId == 0) {
            return;
        }
        MessagesController mc = MessagesController.getInstance(account);
        TLRPC.Dialog dialog = mc.dialogs_dict.get(dialogId);
        int maxId = 0;
        int maxDate = ConnectionsManager.getInstance(account).getCurrentTime();
        if (dialog != null) {
            maxId = Math.max(dialog.top_message, dialog.read_inbox_max_id);
            if (dialog.last_message_date > 0) {
                maxDate = dialog.last_message_date;
            }
        } else {
            Integer known = mc.dialogs_read_inbox_max.get(dialogId);
            if (known != null) {
                maxId = known;
            }
        }
        if (maxId <= 0) {
            return;
        }
        tempAllowedReadDialogs.put(dialogId, SystemClock.elapsedRealtime() + TEMP_READ_WINDOW_MS);
        mc.markDialogAsRead(dialogId, maxId, maxId, maxDate, false, 0, 0, true, 0);
        mc.markMentionsAsRead(dialogId, 0);
        mc.markReactionsAsRead(dialogId, 0);
    }

    /**
     * Marks a dialog read on the Telegram server up to the specified message ID
     * without turning off Ghost Mode. Enforces offline right after if stealth online is enabled.
     */
    public void markDialogReadExplicitly(int account, long dialogId, int upToMessageId, int msgDate) {
        if (dialogId == 0) {
            return;
        }
        MessagesController mc = MessagesController.getInstance(account);
        int maxId = upToMessageId;
        int maxDate = msgDate > 0 ? msgDate : ConnectionsManager.getInstance(account).getCurrentTime();
        TLRPC.Dialog dialog = mc.dialogs_dict.get(dialogId);
        if (maxId <= 0 && dialog != null) {
            maxId = Math.max(dialog.top_message, dialog.read_inbox_max_id);
            if (dialog.last_message_date > 0) {
                maxDate = dialog.last_message_date;
            }
        }
        if (maxId <= 0) {
            return;
        }
        tempAllowedReadDialogs.put(dialogId, SystemClock.elapsedRealtime() + TEMP_READ_WINDOW_MS);
        mc.markDialogAsRead(dialogId, maxId, maxId, maxDate, false, 0, 0, true, 0);
        mc.markMentionsAsRead(dialogId, 0);
        mc.markReactionsAsRead(dialogId, 0);
        if (isDontSendOnline(account) || isAutoOffline(account)) {
            forceOfflineSoon(account);
        }
    }

    public void markDialogReadForStories(int account) {
        setOption(resolveEffectiveScope(account), Option.DONT_READ_STORIES, true);
    }

    private void onGhostStateChanged(int scope) {
        if (scope == SCOPE_GLOBAL) {
            for (int a : UserConfig.getKnownActiveSlots()) {
                if (!isAccountCustom(a) && UserConfig.getInstance(a).isClientActivated()) {
                    applyAccountTransition(a);
                }
            }
        } else if (UserConfig.getInstance(scope).isClientActivated()) {
            applyAccountTransition(scope);
        }
        notifyChanged();
    }

    private void applyAccountTransition(int account) {
        if (isDontSendOnline(account)) {
            forceOfflineSoon(account);
        } else {
            MessagesController.getInstance(account).clearLotusForceOffline();
            if (isAutoOffline(account)) {
                triggerAutoOffline(account);
            }
        }
    }

    private void notifyChanged() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusGhostUpdated));
    }

    private static String scopedKey(int scope, String key) {
        return (scope == SCOPE_GLOBAL ? "global_" : "acc_" + scope + "_") + key;
    }
}
