package org.telegram.utils.lotus.plugins;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Environment;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.mozilla.javascript.Callable;
import org.mozilla.javascript.ClassShutter;
import org.mozilla.javascript.ContextFactory;
import org.mozilla.javascript.Function;
import org.mozilla.javascript.NativeArray;
import org.mozilla.javascript.NativeObject;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.TLRPC;
import org.telegram.utils.lotus.plugins.LotusPluginModels.DynamicMenuItem;
import org.telegram.utils.lotus.plugins.LotusPluginModels.MenuActionItem;
import org.telegram.utils.lotus.plugins.LotusPluginModels.OutgoingHookResult;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginLanguage;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginMeta;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginRecord;
import org.telegram.utils.lotus.plugins.LotusPluginModels.SettingSpec;
import org.telegram.utils.settings.SharedSettings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sandboxed, lazy-initialized JavaScript plugin engine for LotusGram.
 *
 * Key advantages over heavyweight Python/Xposed plugin engines:
 * - Zero startup cost & zero RAM overhead when no plugins are enabled.
 * - Lock-free volatile fast-path flags (~1ns) on all chat/send/receive hot paths.
 * - Strict Rhino ClassShutter sandbox: zero access to raw Java reflection, auth keys, or files.
 * - Hard instruction-count + wall-clock watchdog to prevent UI freezes / infinite loops.
 * - Automatic Crash-Guard (auto-disables plugins after 3 consecutive errors or any hang).
 * - Built-in per-plugin latency profiler & live console log buffer.
 */
public final class LotusPluginEngine {

    private static final String PREFS_STATE = "lotus_plugins_state";
    private static final String PLUGINS_DIR_NAME = "lotus_plugins";
    private static final String KEY_PYTHON_HASH = "trusted_cpython_sha256_";

    private static String digest(String source) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String KEY_ENABLED_PREFIX = "enabled_";
    private static final String KEY_DROPIN_PREFIX = "dropin_stamp_";
    private static final String DYN_MENU_ACTION_PREFIX = "__dyn:";
    private static final int MAX_CONSECUTIVE_ERRORS = 3;
    private static final long HOOK_TIMEOUT_UI_MS = 220L;
    private static final long HOOK_TIMEOUT_BG_MS = 1500L;
    private static final int INSTRUCTION_STEP = 4000;
    private static final Pattern HEADER_TAG_PATTERN = Pattern.compile("^\\s*(?://|#)\\s*@([a-zA-Z0-9_\\-]+)\\s+(.+?)\\s*$");
    private static final Pattern PY_ASSIGN_HEADER_PATTERN = Pattern.compile("^\\s*(__[a-zA-Z0-9_]+__)\\s*=\\s*(.+?)\\s*$");

    static long remainingBudget() {
        SandboxedContext cx = (SandboxedContext)org.mozilla.javascript.Context.getCurrentContext();
        long left = cx.deadlineMs - android.os.SystemClock.uptimeMillis();
        if (left <= 0) throw new PluginTimeoutError(cx.limitMs);
        return left;
    }

    static final class PluginTimeoutError extends Error {
        PluginTimeoutError(long limitMs) {
            super("Execution timeout exceeded (" + limitMs + " ms)");
        }
    }

    private static final class SandboxedContext extends org.mozilla.javascript.Context {
        long deadlineMs;
        long limitMs;

        SandboxedContext(ContextFactory factory) {
            super(factory);
        }
    }

    private static final class SandboxedContextFactory extends ContextFactory {
        private static final ClassShutter SHUTTER = className ->
                className != null && (
                        className.equals(LotusPluginSdk.class.getName())
                                || className.startsWith(LotusPluginModels.class.getName())
                                || className.equals("java.lang.String")
                                || className.equals("java.lang.Boolean")
                                || className.equals("java.lang.Integer")
                                || className.equals("java.lang.Long")
                                || className.equals("java.lang.Double")
                                || className.equals("java.lang.Float")
                                || className.equals("java.lang.Number")
                                || className.equals("java.lang.Object")
                );

        @Override
        protected org.mozilla.javascript.Context makeContext() {
            SandboxedContext cx = new SandboxedContext(this);
            cx.setOptimizationLevel(-1); // Android ART interpreted mode
            cx.setLanguageVersion(org.mozilla.javascript.Context.VERSION_ES6);
            cx.setInstructionObserverThreshold(INSTRUCTION_STEP);
            cx.getWrapFactory().setJavaPrimitiveWrap(false);
            cx.setClassShutter(SHUTTER);
            return cx;
        }

        @Override
        protected void observeInstructionCount(org.mozilla.javascript.Context cx, int instructionCount) {
            if (cx instanceof SandboxedContext) {
                SandboxedContext scx = (SandboxedContext) cx;
                if (scx.deadlineMs > 0L && android.os.SystemClock.uptimeMillis() > scx.deadlineMs) {
                    throw new PluginTimeoutError(scx.limitMs);
                }
            }
        }
    }

    private static final class LoadedInstance {
        final PluginRecord record;
        final Scriptable scope;
        final Scriptable pluginObj;
        final LotusPluginSdk sdk;
        LotusGuest guest;
        final Object executionLock = new Object();

        LoadedInstance(PluginRecord record, Scriptable scope, Scriptable pluginObj, LotusPluginSdk sdk) {
            this.record = record;
            this.scope = scope;
            this.pluginObj = pluginObj;
            this.sdk = sdk;
        }
    }

    private static volatile LotusPluginEngine instance;
    private static volatile boolean anyOutgoingHooks;
    private static volatile boolean anyReceiveHooks;
    private static volatile boolean anyMenuHooks;
    private static volatile boolean anyChatMenuItems;
    private static volatile boolean anyProfileMenuItems;
    private static volatile boolean anyChatButtons;
    private static volatile boolean anyMethodHooks;

    private static final class MethodHookEntry {
        final String hookId;
        final String pluginId;
        final String targetKey;
        final String beforeCbId;
        final String afterCbId;

        MethodHookEntry(String hookId, String pluginId, String targetKey, String beforeCbId, String afterCbId) {
            this.hookId = hookId;
            this.pluginId = pluginId;
            this.targetKey = targetKey;
            this.beforeCbId = beforeCbId;
            this.afterCbId = afterCbId;
        }
    }

    private final ConcurrentHashMap<String, List<MethodHookEntry>> methodHooksByTarget = new ConcurrentHashMap<>();
    private final AtomicInteger methodHookSeq = new AtomicInteger(1);

    private final SandboxedContextFactory contextFactory = new SandboxedContextFactory();
    private final DispatchQueue pluginQueue = new DispatchQueue("LotusPluginQueue");
    private final SharedPreferences statePrefs;
    private final ConcurrentHashMap<String, PluginRecord> records = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LoadedInstance> loadedInstances = new ConcurrentHashMap<>();
    private static final int MAX_TIMERS_PER_PLUGIN = 16;
    private static final long MIN_INTERVAL_MS = 250L;
    private static final long MAX_TIMER_DELAY_MS = 24L * 60L * 60L * 1000L;

    private static final class EventSub {
        final String eventName;
        final String callbackId;

        EventSub(String eventName, String callbackId) {
            this.eventName = eventName;
            this.callbackId = callbackId;
        }
    }

    private final ConcurrentHashMap<String, List<DynamicMenuItem>> dynamicMenusByPlugin = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<Integer, Runnable>> timersByPlugin = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<EventSub>> eventSubsByPlugin = new ConcurrentHashMap<>();
    private final AtomicInteger timerSeq = new AtomicInteger(1);
    private final ThreadLocal<Boolean> bypassOutgoing = new ThreadLocal<>();
    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private volatile File cachedPluginsDir;
    private volatile File cachedDropInDir;

    private LotusPluginEngine() {
        Context ctx = ApplicationLoader.applicationContext;
        statePrefs = ctx.getSharedPreferences(PREFS_STATE, Activity.MODE_PRIVATE);
    }

    public static boolean hasInstance() {
        return instance != null;
    }

    public static LotusPluginEngine getInstance() {
        if (instance == null) {
            synchronized (LotusPluginEngine.class) {
                if (instance == null) {
                    instance = new LotusPluginEngine();
                }
            }
        }
        return instance;
    }

    // --- Zero-Overhead Hot-Path Fast Checks (~1ns) ---

    public static boolean hasOutgoingHooks() {
        return anyOutgoingHooks
                && SharedSettings.lotusPluginsEnabled.get()
                && !SharedSettings.lotusPluginsSafeMode.get();
    }

    public static boolean hasReceiveHooks() {
        return anyReceiveHooks
                && SharedSettings.lotusPluginsEnabled.get()
                && !SharedSettings.lotusPluginsSafeMode.get();
    }

    public static boolean hasMenuHooks() {
        return anyMenuHooks
                && SharedSettings.lotusPluginsEnabled.get()
                && !SharedSettings.lotusPluginsSafeMode.get();
    }

    public static boolean hasChatMenuItems() {
        return anyChatMenuItems
                && SharedSettings.lotusPluginsEnabled.get()
                && !SharedSettings.lotusPluginsSafeMode.get();
    }

    public static boolean hasProfileMenuItems() {
        return anyProfileMenuItems
                && SharedSettings.lotusPluginsEnabled.get()
                && !SharedSettings.lotusPluginsSafeMode.get();
    }

    public static boolean hasChatButtons() {
        return anyChatButtons
                && SharedSettings.lotusPluginsEnabled.get()
                && !SharedSettings.lotusPluginsSafeMode.get();
    }

    public static boolean hasMethodHooks() {
        return anyMethodHooks
                && SharedSettings.lotusPluginsEnabled.get()
                && !SharedSettings.lotusPluginsSafeMode.get();
    }

    @NonNull
    String registerMethodHook(@NonNull String pluginId, @Nullable String className, @Nullable String methodName, @Nullable String beforeCbId, @Nullable String afterCbId) {
        if (TextUtils.isEmpty(className) || TextUtils.isEmpty(methodName)) {
            return "";
        }
        String key = className.trim() + "#" + methodName.trim();
        String hookId = "mh_" + methodHookSeq.getAndIncrement();
        MethodHookEntry entry = new MethodHookEntry(
                hookId,
                pluginId,
                key,
                beforeCbId != null ? beforeCbId : "",
                afterCbId != null ? afterCbId : ""
        );
        List<MethodHookEntry> list = methodHooksByTarget.computeIfAbsent(key, k -> Collections.synchronizedList(new ArrayList<>()));
        synchronized (list) {
            list.add(entry);
        }
        anyMethodHooks = true;
        return hookId;
    }

    void unregisterMethodHook(@NonNull String pluginId, @Nullable String hookId) {
        if (TextUtils.isEmpty(hookId)) return;
        for (List<MethodHookEntry> list : methodHooksByTarget.values()) {
            synchronized (list) {
                for (int i = list.size() - 1; i >= 0; i--) {
                    MethodHookEntry e = list.get(i);
                    if (hookId.equals(e.hookId) && pluginId.equals(e.pluginId)) {
                        list.remove(i);
                    }
                }
            }
        }
        recomputeMethodHookFlag();
    }

    private void removeAllMethodHooksForPlugin(@NonNull String pluginId) {
        for (List<MethodHookEntry> list : methodHooksByTarget.values()) {
            synchronized (list) {
                for (int i = list.size() - 1; i >= 0; i--) {
                    if (pluginId.equals(list.get(i).pluginId)) {
                        list.remove(i);
                    }
                }
            }
        }
        recomputeMethodHookFlag();
    }

    private void recomputeMethodHookFlag() {
        boolean any = false;
        for (List<MethodHookEntry> list : methodHooksByTarget.values()) {
            synchronized (list) {
                if (!list.isEmpty()) {
                    any = true;
                    break;
                }
            }
        }
        anyMethodHooks = any;
    }

    @Nullable
    public static LotusPluginModels.HookCall dispatchBeforeMethod(
            @NonNull String className,
            @NonNull String methodName,
            @Nullable Object thisObject,
            Object... args
    ) {
        if (!hasMethodHooks() || !hasInstance()) {
            return null;
        }
        return getInstance().dispatchBeforeMethodInternal(className, methodName, thisObject, args);
    }

    @Nullable
    private LotusPluginModels.HookCall dispatchBeforeMethodInternal(
            @NonNull String className,
            @NonNull String methodName,
            @Nullable Object thisObject,
            Object... args
    ) {
        String key = className + "#" + methodName;
        List<MethodHookEntry> list = methodHooksByTarget.get(key);
        if (list == null) {
            return null;
        }
        ArrayList<MethodHookEntry> snapshot;
        synchronized (list) {
            if (list.isEmpty()) {
                return null;
            }
            snapshot = new ArrayList<>(list);
        }
        Object[] mutableArgs = args != null ? args.clone() : new Object[0];
        LotusPluginModels.HookCall call = new LotusPluginModels.HookCall(mutableArgs);
        LotusPluginModels.SafeJavaObjectProxy proxy = new LotusPluginModels.SafeJavaObjectProxy(thisObject, className);

        for (int i = 0; i < snapshot.size(); i++) {
            MethodHookEntry entry = snapshot.get(i);
            if (TextUtils.isEmpty(entry.beforeCbId)) continue;
            LoadedInstance inst = loadedInstances.get(entry.pluginId);
            if (inst == null || !inst.record.enabled || !inst.record.loaded) continue;
            synchronized (inst.executionLock) {
                SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
                try {
                    Object invokeFn = ScriptableObject.getProperty(inst.scope, "__lotus_invoke_method_hook");
                    if (invokeFn instanceof Function) {
                        NativeArray jsArgs = (NativeArray) cx.newArray(inst.scope, mutableArgs.length);
                        for (int a = 0; a < mutableArgs.length; a++) {
                            jsArgs.put(a, jsArgs, toSafeJsValue(cx, inst.scope, mutableArgs[a]));
                        }
                        Object res = ((Function) invokeFn).call(cx, inst.scope, inst.scope, new Object[]{
                                entry.beforeCbId,
                                buildSafeObjectProxyBridge(cx, inst.scope, proxy),
                                jsArgs,
                                className
                        });
                        // Copy mutated args back from JS array
                        int len = Math.min(mutableArgs.length, (int) jsArgs.getLength());
                        for (int a = 0; a < len; a++) {
                            Object jsVal = jsArgs.get(a, jsArgs);
                            if (jsVal != Scriptable.NOT_FOUND) {
                                mutableArgs[a] = org.mozilla.javascript.Context.jsToJava(jsVal, Object.class);
                            }
                        }
                        if (res instanceof Scriptable) {
                            Scriptable rs = (Scriptable) res;
                            Object hasRes = ScriptableObject.getProperty(rs, "hasResult");
                            if (Boolean.TRUE.equals(hasRes)) {
                                call.hasEarlyResult = true;
                                Object rv = ScriptableObject.getProperty(rs, "result");
                                call.earlyResult = (rv == Scriptable.NOT_FOUND || rv == org.mozilla.javascript.Context.getUndefinedValue())
                                        ? null : org.mozilla.javascript.Context.jsToJava(rv, Object.class);
                            }
                        }
                    }
                } catch (Throwable t) {
                    inst.record.addLog("WARN", "MethodHook[" + methodName + "] error: " + formatError(t));
                } finally {
                    org.mozilla.javascript.Context.exit();
                }
            }
        }
        return call;
    }

    public void reloadPluginSettings(@NonNull String pluginId) {
        LoadedInstance inst = loadedInstances.get(pluginId);
        if (inst == null) return;
        synchronized (inst.executionLock) {
            SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
            try {
                inst.record.settings = extractSettingsSpecs(cx, inst.scope, inst.pluginObj);
            } catch (Throwable t) {
                FileLog.e("LotusPluginEngine.reloadPluginSettings", t);
            } finally {
                org.mozilla.javascript.Context.exit();
            }
        }
        notifyUpdated();
    }

    public static boolean isPluginFileName(@Nullable String name) {
        if (TextUtils.isEmpty(name)) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US).trim();
        return lower.endsWith(".lplugin")
                || lower.endsWith(".lotus.js")
                || lower.endsWith(".plugin");
    }

    @NonNull
    public static PluginLanguage detectLanguage(@NonNull String source, @Nullable File file) {
        if (file != null) {
            String lower = file.getName().toLowerCase(Locale.US);
            if (lower.endsWith(".plugin") || lower.endsWith(".py")) {
                return PluginLanguage.PYTHON;
            }
            if (lower.endsWith(".lplugin") || lower.endsWith(".js")) {
                return PluginLanguage.JAVASCRIPT;
            }
        }
        String clean = stripBom(source);
        if (clean.contains("registerPlugin(") || clean.contains("module.exports")) {
            return PluginLanguage.JAVASCRIPT;
        }
        if (clean.contains("__id__") || clean.contains("__name__") || clean.contains("from base_plugin")
                || clean.contains("BasePlugin")
                || Pattern.compile("(?m)^\\s*(?:def|class|from\\s+\\w+\\s+import|import)\\s+\\w+").matcher(clean).find()) {
            return PluginLanguage.PYTHON;
        }
        return PluginLanguage.JAVASCRIPT;
    }

    private static String stripBom(@Nullable String s) {
        if (s != null && !s.isEmpty() && s.charAt(0) == '\uFEFF') {
            return s.substring(1);
        }
        return s != null ? s : "";
    }

    public File getPluginsDir() {
        File dir = cachedPluginsDir;
        if (dir != null && dir.exists()) {
            return dir;
        }
        dir = new File(ApplicationLoader.applicationContext.getFilesDir(), PLUGINS_DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        cachedPluginsDir = dir;
        return dir;
    }

    /**
     * Public drop-in directory on external storage (no permissions needed on Android 6-16):
     * /sdcard/Android/data/<package>/files/plugins/
     * Dropping any .plugin / .py / .lplugin file here and restarting LotusGram (or opening Plugins)
     * automatically imports and enables it.
     */
    @Nullable
    public File getDropInDir() {
        File dir = cachedDropInDir;
        if (dir != null && dir.exists()) {
            return dir;
        }
        try {
            File ext = ApplicationLoader.applicationContext.getExternalFilesDir("plugins");
            if (ext != null) {
                if (!ext.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    ext.mkdirs();
                }
                File readme = new File(ext, "README.txt");
                if (!readme.exists()) {
                    writeFileAtomic(readme,
                            "LotusGram Plugins Drop-In Folder\n"
                                    + "================================\n"
                                    + "Drop your .plugin, .py, or .lplugin files into this folder\n"
                                    + "and restart LotusGram (or open Settings -> LotusGram -> Plugins).\n"
                                    + "They will be imported and enabled automatically!\n");
                }
                cachedDropInDir = ext;
                return ext;
            }
        } catch (Throwable t) {
            FileLog.e("LotusPluginEngine.getDropInDir", t);
        }
        return null;
    }

    @NonNull
    public String getDropInDirDisplayPath() {
        File dir = getDropInDir();
        if (dir != null) {
            String path = dir.getAbsolutePath();
            int idx = path.indexOf("/Android/");
            if (idx >= 0) {
                return path.substring(idx + 1) + "/";
            }
            return path;
        }
        return "Android/data/" + ApplicationLoader.getApplicationId() + "/files/plugins/";
    }

    /**
     * Scans the public drop-in folder(s) for new or modified .plugin/.py/.lplugin files
     * and auto-imports & enables them immediately. Returns count of newly synced files.
     */
    public int syncDropInFolder() {
        ensureInitializedInternal();
        return syncDropInFolderInternal(true);
    }

    private int syncDropInFolderInternal(boolean notifyIfChanged) {
        int synced = 0;
        ArrayList<File> dirsToScan = new ArrayList<>();
        File primary = getDropInDir();
        if (primary != null && primary.isDirectory()) {
            dirsToScan.add(primary);
        }
        try {
            File docs = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "LotusGram/Plugins");
            if (docs.isDirectory() && docs.canRead()) {
                dirsToScan.add(docs);
            }
        } catch (Throwable ignore) {
        }

        for (File dir : dirsToScan) {
            File[] files;
            try {
                files = dir.listFiles();
            } catch (Throwable ignore) {
                continue;
            }
            if (files == null) continue;
            for (File f : files) {
                if (f == null || !f.isFile() || !isPluginFileName(f.getName())) {
                    continue;
                }
                String stampKey = KEY_DROPIN_PREFIX + f.getName().toLowerCase(Locale.US);
                String currentStamp = f.lastModified() + ":" + f.length();
                if (currentStamp.equals(statePrefs.getString(stampKey, null))) {
                    continue;
                }
                String src = readFileUtf8(f);
                if (TextUtils.isEmpty(src)) {
                    continue;
                }
                try {
                    PluginMeta parsed = parseMetadata(src, f);
                    validateSource(src, parsed);
                    // Sensitive capabilities require a reviewed install, including on updates.
                    if (needsReview(parsed) || statePrefs.contains(KEY_PYTHON_HASH + parsed.id)) continue;
                    File target = new File(getPluginsDir(), parsed.id + parsed.language.extension);
                    writeFileAtomic(target, src);
                    PluginMeta meta = parseMetadata(src, target);
                    unloadPluginInternal(meta.id);
                    PluginRecord rec = new PluginRecord(meta, true);
                    records.put(meta.id, rec);
                    statePrefs.edit()
                            .putBoolean(KEY_ENABLED_PREFIX + meta.id, true)
                            .putString(stampKey, currentStamp)
                            .apply();
                    if (SharedSettings.lotusPluginsEnabled.get() && !SharedSettings.lotusPluginsSafeMode.get()) {
                        loadPluginInternal(rec, src);
                    }
                    synced++;
                } catch (Throwable t) {
                    FileLog.e("LotusPluginEngine.syncDropIn[" + f.getName() + "]", t);
                }
            }
        }
        if (synced > 0) {
            recomputeHookFlags();
            if (notifyIfChanged) {
                notifyUpdated();
            }
        }
        return synced;
    }

    /**
     * Lazy cold-start bootstrap: runs strictly in background and exits immediately
     * without touching Rhino if no plugins are installed or enabled.
     */
    public void initLazyAsync() {
        if (!SharedSettings.lotusPluginsEnabled.get() || SharedSettings.lotusPluginsSafeMode.get()) {
            return;
        }
        pluginQueue.postRunnable(this::ensureInitializedInternal);
    }

    public void ensureInitializedSync() {
        ensureInitializedInternal();
    }

    private void ensureInitializedInternal() {
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        try {
            File dir = getPluginsDir();
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f == null || !f.isFile() || !isPluginFileName(f.getName())) {
                        continue;
                    }
                    String source = readFileUtf8(f);
                    if (TextUtils.isEmpty(source)) {
                        continue;
                    }
                    PluginMeta meta = parseMetadata(source, f);
                    validateSource(source, meta);
                    boolean enabled = statePrefs.getBoolean(KEY_ENABLED_PREFIX + meta.id, false);
                    PluginRecord rec = new PluginRecord(meta, enabled);
                    records.put(meta.id, rec);
                    if (enabled && SharedSettings.lotusPluginsEnabled.get() && !SharedSettings.lotusPluginsSafeMode.get()) {
                        loadPluginInternal(rec, source);
                    }
                }
            }
            // Auto-discover & import any .plugin/.py/.lplugin files placed in the public drop-in folder
            syncDropInFolderInternal(false);
            recomputeHookFlags();
            notifyUpdated();
        } catch (Throwable t) {
            FileLog.e("LotusPluginEngine.ensureInitializedInternal", t);
        }
    }

    // --- Static Metadata Parser (Zero Execution) ---

    public static boolean usesQuickJs(PluginMeta meta, String source) {
        return meta.language == PluginLanguage.JAVASCRIPT &&
                !Pattern.compile("(?im)^\\s*//\\s*@runtime\\s+rhino\\s*$").matcher(source).find();
    }

    public static boolean needsReview(PluginMeta meta) {
        return meta.hasPermission(LotusPluginModels.PERM_MANAGE_MESSAGES) ||
                meta.hasPermission(LotusPluginModels.PERM_DEVICE_INFO) ||
                meta.hasPermission(LotusPluginModels.PERM_NETWORK_INFO);
    }

    public static void validateSource(String source, PluginMeta meta) {
        if (meta.minApiVersion < 1 || meta.minApiVersion > LotusPluginModels.CURRENT_API_VERSION ||
                (meta.targetApiVersion != 0 && meta.targetApiVersion < meta.minApiVersion)) {
            throw new IllegalArgumentException("Invalid or incompatible @minApi / @targetApi (Lotus API " +
                    LotusPluginModels.CURRENT_API_VERSION + ")");
        }
        if (meta.language == PluginLanguage.PYTHON) {
            String clean = stripBom(source);
            boolean base = Pattern.compile("(?m)^class\\s+\\w+\\s*\\([^)]*\\bBasePlugin\\b[^)]*\\)\\s*:").matcher(clean).find();
            boolean hooks = Pattern.compile("(?m)^def\\s+on_(?:command|send_message(?:_hook)?|(?:plugin_)?(?:load|unload)|message_menu(?:_click)?|receive_message|settings_action)\\s*\\(").matcher(clean).find();
            boolean id = Pattern.compile("(?m)^(?:__id__\\s*=|#\\s*@id\\s+)", Pattern.CASE_INSENSITIVE).matcher(clean).find();
            if (!base && !(hooks && id)) {
                throw new IllegalArgumentException("Expected a BasePlugin class or plugin ID and a supported Python hook");
            }
        }
    }

    @NonNull
    public static PluginMeta parseMetadata(@NonNull String source, @Nullable File file) {
        source = stripBom(source);
        PluginLanguage language = detectLanguage(source, file);
        String id = null;
        String name = null;
        String version = "1.0.0";
        String author = "Community";
        String description = "";
        String icon = language == PluginLanguage.PYTHON ? "🐍" : "code";
        int color = language == PluginLanguage.PYTHON ? 0xFF3776AB : 0xFF9C5BFF;
        int minApi = 1, targetApi = 0;
        List<String> perms = new ArrayList<>();
        boolean permsDeclared = false;

        String[] rawLines = source.split("\\r?\\n");
        int maxScan = Math.min(rawLines.length, 250);
        for (int idx = 0; idx < maxScan; idx++) {
            String line = rawLines[idx];

            // 1. Tag comments: `// @key value` or `# @key value`
            Matcher m = HEADER_TAG_PATTERN.matcher(line);
            if (m.matches()) {
                String key = m.group(1).toLowerCase(Locale.US);
                String val = m.group(2).trim();
                switch (key) {
                    case "id":
                        id = val.replaceAll("[^a-zA-Z0-9_\\-]", "_").toLowerCase(Locale.US);
                        break;
                    case "name":
                        name = val;
                        break;
                    case "version":
                        version = val;
                        break;
                    case "author":
                        author = val;
                        break;
                    case "description":
                    case "desc":
                        description = val;
                        break;
                    case "icon":
                    case "image":
                        icon = val;
                        break;
                    case "color":
                        color = parseColorSafe(val, color);
                        break;
                    case "targetapi":
                        try { targetApi = Integer.parseInt(val); }
                        catch (NumberFormatException invalid) { targetApi = -1; }
                        if (targetApi == 0) targetApi = -1;
                        break;
                    case "minapi":
                    case "api":
                        try {
                            minApi = Integer.parseInt(val);
                        } catch (NumberFormatException invalid) {
                            minApi = -1;
                        }
                        break;
                    case "permissions":
                    case "perms":
                        permsDeclared = true;
                        parsePermissionsInto(val, perms);
                        break;
                }
                continue;
            }

            // 2. Python / exteraGram top-level metadata constants: `__name__ = "..."` (supports multiline parens & triple quotes)
            Matcher pm = PY_ASSIGN_HEADER_PATTERN.matcher(line);
            if (pm.matches()) {
                String pyKey = pm.group(1);
                StringBuilder rawVal = new StringBuilder(pm.group(2));
                String trimmedVal = rawVal.toString().trim();
                if (trimmedVal.startsWith("\"\"\"") || trimmedVal.startsWith("'''")) {
                    String delim = trimmedVal.substring(0, 3);
                    int closePos = trimmedVal.indexOf(delim, 3);
                    while (closePos < 0 && idx + 1 < maxScan) {
                        idx++;
                        rawVal.append('\n').append(rawLines[idx]);
                        closePos = rawVal.indexOf(delim, rawVal.indexOf(delim) + 3);
                    }
                } else {
                    int depth = countBracketDelta(rawVal.toString());
                    while (depth > 0 && idx + 1 < maxScan) {
                        idx++;
                        rawVal.append(' ').append(rawLines[idx].trim());
                        depth += countBracketDelta(rawLines[idx]);
                    }
                }
                String unquoted = extractPythonLiteralString(rawVal.toString());
                switch (pyKey) {
                    case "__id__":
                        if (!TextUtils.isEmpty(unquoted)) {
                            id = unquoted.replaceAll("[^a-zA-Z0-9_\\-]", "_").toLowerCase(Locale.US);
                        }
                        break;
                    case "__name__":
                        if (!TextUtils.isEmpty(unquoted)) name = unquoted;
                        break;
                    case "__version__":
                        if (!TextUtils.isEmpty(unquoted)) version = unquoted;
                        break;
                    case "__author__":
                        if (!TextUtils.isEmpty(unquoted)) author = unquoted;
                        break;
                    case "__description__":
                        if (!TextUtils.isEmpty(unquoted)) description = unquoted;
                        break;
                    case "__icon__":
                    case "__image__":
                        if (!TextUtils.isEmpty(unquoted)) icon = unquoted;
                        break;
                    case "__color__":
                        color = parseColorSafe(unquoted, color);
                        break;
                    case "__permissions__":
                        permsDeclared = true;
                        parsePermissionsInto(rawVal.toString().replaceAll("[\\[\\]\"']", " "), perms);
                        break;
                }
            }
        }

        // For exteraGram-style Python plugins that omit __permissions__, grant standard local UI/message hooks
        // while NEVER auto-granting network access.
        if (language == PluginLanguage.PYTHON && !permsDeclared) {
            perms.add(LotusPluginModels.PERM_COMMANDS);
            perms.add(LotusPluginModels.PERM_SEND_MESSAGES);
            perms.add(LotusPluginModels.PERM_MESSAGE_MENU);
            perms.add(LotusPluginModels.PERM_UI);
            perms.add(LotusPluginModels.PERM_TOAST);
            perms.add(LotusPluginModels.PERM_CLIPBOARD);
            perms.add(LotusPluginModels.PERM_STORAGE);
        }

        if (TextUtils.isEmpty(id)) {
            if (file != null) {
                String base = file.getName();
                int dot = base.indexOf('.');
                if (dot > 0) base = base.substring(0, dot);
                id = base.replaceAll("[^a-zA-Z0-9_\\-]", "_").toLowerCase(Locale.US);
            }
            if (TextUtils.isEmpty(id)) {
                id = "plugin_" + Math.abs(source.hashCode() % 100000);
            }
        }
        if (TextUtils.isEmpty(name)) {
            name = id;
        }
        long size = file != null && file.isFile() ? file.length() : source.getBytes(StandardCharsets.UTF_8).length;
        return new PluginMeta(id, name, version, author, description, icon, color, minApi, targetApi, language, perms, file, size);
    }

    private static int parseColorSafe(@Nullable String val, int fallback) {
        if (TextUtils.isEmpty(val)) return fallback;
        try {
            String s = val.trim();
            return Color.parseColor(s.startsWith("#") ? s : "#" + s);
        } catch (Throwable ignore) {
            return fallback;
        }
    }

    private static void parsePermissionsInto(String raw, List<String> perms) {
        String[] parts = raw.split("[,\\s]+");
        for (String p : parts) {
            String trimmed = p.trim().toLowerCase(Locale.US);
            if (!trimmed.isEmpty() && !perms.contains(trimmed)) {
                perms.add(trimmed);
            }
        }
    }

    private static int countBracketDelta(String s) {
        int d = 0;
        char q = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (q != 0) {
                if (c == '\\') i++;
                else if (c == q) q = 0;
                continue;
            }
            if (c == '"' || c == '\'') q = c;
            else if (c == '#') break;
            else if (c == '(' || c == '[') d++;
            else if (c == ')' || c == ']') d--;
        }
        return d;
    }

    private static String extractPythonLiteralString(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("\"\"\"") || trimmed.startsWith("'''")) {
            String delim = trimmed.substring(0, 3);
            int end = trimmed.indexOf(delim, 3);
            if (end > 3) {
                return trimmed.substring(3, end).trim();
            }
        }
        StringBuilder sb = new StringBuilder();
        int len = raw.length();
        int i = 0;
        while (i < len) {
            char c = raw.charAt(i);
            if (c == '"' || c == '\'') {
                if (i + 2 < len && raw.charAt(i + 1) == c && raw.charAt(i + 2) == c) {
                    String delim = "" + c + c + c;
                    int end = raw.indexOf(delim, i + 3);
                    if (end >= i + 3) {
                        sb.append(raw, i + 3, end);
                        i = end + 3;
                        continue;
                    }
                }
                i++;
                while (i < len) {
                    char ch = raw.charAt(i);
                    if (ch == '\\' && i + 1 < len) {
                        char next = raw.charAt(++i);
                        if (next == 'n') sb.append('\n');
                        else if (next == 't') sb.append('\t');
                        else sb.append(next);
                        i++;
                    } else if (ch == c) {
                        i++;
                        break;
                    } else {
                        sb.append(ch);
                        i++;
                    }
                }
            } else if (c == '#') {
                break;
            } else {
                i++;
            }
        }
        return sb.toString().trim();
    }

    // --- Plugin Lifecycle Management ---

    public List<PluginRecord> getAllPlugins() {
        ensureInitializedInternal();
        ArrayList<PluginRecord> list = new ArrayList<>(records.values());
        Collections.sort(list, Comparator.comparing(r -> r.meta.name.toLowerCase(Locale.ROOT)));
        return list;
    }

    @Nullable
    public PluginRecord getPlugin(@Nullable String id) {
        if (TextUtils.isEmpty(id)) return null;
        ensureInitializedInternal();
        return records.get(id);
    }

    public int getEnabledCount() {
        int count = 0;
        for (PluginRecord r : records.values()) {
            if (r.enabled && r.loaded) {
                count++;
            }
        }
        return count;
    }

    public int getInstalledCount() {
        return records.size();
    }

    /** Serializes file picker imports with installs from chat and the code editor. */
    public void enqueueImport(@NonNull Runnable task) {
        pluginQueue.postRunnable(task);
    }

    public interface InstallCallback {
        void finished(@Nullable PluginRecord record, @Nullable String error);
    }

    public void installAsync(String source, boolean enable, InstallCallback callback) {
        installAsync(source, enable, false, callback);
    }

    public void installAsync(String source, boolean enable, boolean trustedPython, InstallCallback callback) {
        enqueueImport(() -> {
            try {
                PluginRecord result = installOrUpdateFromSource(source, enable, trustedPython);
                AndroidUtilities.runOnUIThread(() -> callback.finished(result, result.lastError));
            } catch (Exception ex) {
                AndroidUtilities.runOnUIThread(() -> callback.finished(null, formatError(ex)));
            }
        });
    }

    @NonNull
    public PluginRecord installOrUpdateFromSource(@NonNull String source, boolean enableImmediately) throws Exception {
        return installOrUpdateFromSource(source, enableImmediately, false);
    }

    private PluginRecord installOrUpdateFromSource(String source, boolean enableImmediately, boolean trustedPython) throws Exception {
        ensureInitializedInternal();
        if (TextUtils.isEmpty(source.trim())) {
            throw new IllegalArgumentException("Empty plugin source");
        }
        PluginMeta parsed = parseMetadata(source, null);
        validateSource(source, parsed);
        if (trustedPython && parsed.language != PluginLanguage.PYTHON) throw new IllegalArgumentException("Expected Python");
        PluginRecord existing = records.get(parsed.id);
        File target = new File(getPluginsDir(), parsed.id + parsed.language.extension);
        writeFileAtomic(target, source);
        PluginMeta meta = parseMetadata(source, target);

        // Keep the previous source if writing the replacement failed.
        if (existing != null && existing.meta.sourceFile != null && !existing.meta.sourceFile.equals(target)) {
            existing.meta.sourceFile.delete();
        }
        unloadPluginInternal(meta.id);

        boolean shouldEnable = enableImmediately;
        if (enableImmediately && !SharedSettings.lotusPluginsEnabled.get()) {
            SharedSettings.lotusPluginsEnabled.set(true);
        }
        PluginRecord record = new PluginRecord(meta, shouldEnable);
        records.put(meta.id, record);
        statePrefs.edit().putBoolean(KEY_ENABLED_PREFIX + meta.id, shouldEnable)
                .putString(KEY_PYTHON_HASH + meta.id, trustedPython ? digest(source) : null).apply();

        if (shouldEnable && SharedSettings.lotusPluginsEnabled.get() && !SharedSettings.lotusPluginsSafeMode.get()) {
            loadPluginInternal(record, source);
        }
        recomputeHookFlags();
        notifyUpdated();
        return record;
    }

    @Nullable
    public String readPluginSource(@NonNull String id) {
        PluginRecord rec = getPlugin(id);
        if (rec == null || rec.meta.sourceFile == null) {
            return null;
        }
        return readFileUtf8(rec.meta.sourceFile);
    }

    public boolean setPluginEnabled(@NonNull String id, boolean enabled) {
        ensureInitializedInternal();
        PluginRecord rec = records.get(id);
        if (rec == null) return false;
        rec.enabled = enabled;
        rec.autoDisabledByCrash = false;
        rec.consecutiveErrors = 0;
        rec.lastError = null;
        statePrefs.edit().putBoolean(KEY_ENABLED_PREFIX + id, enabled).apply();

        if (enabled && SharedSettings.lotusPluginsEnabled.get() && !SharedSettings.lotusPluginsSafeMode.get()) {
            String source = rec.meta.sourceFile != null ? readFileUtf8(rec.meta.sourceFile) : null;
            if (!TextUtils.isEmpty(source)) {
                loadPluginInternal(rec, source);
            }
        } else {
            unloadPluginInternal(id);
        }
        recomputeHookFlags();
        notifyUpdated();
        return rec.loaded;
    }

    public boolean reloadPlugin(@NonNull String id) {
        ensureInitializedInternal();
        PluginRecord rec = records.get(id);
        if (rec == null || rec.meta.sourceFile == null) return false;
        String source = readFileUtf8(rec.meta.sourceFile);
        if (TextUtils.isEmpty(source)) return false;
        PluginMeta next = parseMetadata(source, rec.meta.sourceFile);
        try {
            validateSource(source, next);
            if (!id.equals(next.id) || !rec.meta.permissions.containsAll(next.permissions)) {
                throw new IllegalArgumentException("Plugin ID or permissions changed. Reinstall to review.");
            }
        } catch (IllegalArgumentException ex) {
            rec.lastError = ex.getMessage();
            rec.addLog("ERROR", rec.lastError);
            return false;
        }
        unloadPluginInternal(id);
        rec.meta = next;
        rec.autoDisabledByCrash = false;
        rec.consecutiveErrors = 0;
        rec.lastError = null;
        if (rec.enabled && SharedSettings.lotusPluginsEnabled.get() && !SharedSettings.lotusPluginsSafeMode.get()) {
            loadPluginInternal(rec, source);
        }
        recomputeHookFlags();
        notifyUpdated();
        return rec.loaded;
    }

    public void deletePlugin(@NonNull String id) {
        ensureInitializedInternal();
        unloadPluginInternal(id);
        PluginRecord rec = records.remove(id);
        statePrefs.edit().remove(KEY_ENABLED_PREFIX + id).remove(KEY_PYTHON_HASH + id).apply();
        if (rec != null && rec.meta.sourceFile != null && rec.meta.sourceFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            rec.meta.sourceFile.delete();
        }
        LotusPluginIconManager.getInstance().clearCustomIcon(id);
        recomputeHookFlags();
        notifyUpdated();
    }

    public void onMasterToggleOrSafeModeChanged() {
        ensureInitializedInternal();
        boolean allowRun = SharedSettings.lotusPluginsEnabled.get() && !SharedSettings.lotusPluginsSafeMode.get();
        if (!allowRun) {
            for (String id : new ArrayList<>(loadedInstances.keySet())) {
                unloadPluginInternal(id);
            }
        } else {
            for (PluginRecord rec : records.values()) {
                if (rec.enabled && !rec.loaded && rec.meta.sourceFile != null) {
                    String src = readFileUtf8(rec.meta.sourceFile);
                    if (!TextUtils.isEmpty(src)) {
                        loadPluginInternal(rec, src);
                    }
                }
            }
        }
        recomputeHookFlags();
        notifyUpdated();
    }

    @Nullable
    public File exportPluginForSharing(@NonNull String id) {
        PluginRecord rec = getPlugin(id);
        if (rec == null || rec.meta.sourceFile == null || !rec.meta.sourceFile.isFile()) {
            return null;
        }
        try {
            Context ctx = ApplicationLoader.applicationContext;
            File base = ctx.getExternalCacheDir() != null ? ctx.getExternalCacheDir() : ctx.getCacheDir();
            File dir = new File(base, "lotus_plugins_share");
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            File out = new File(dir, rec.meta.id + rec.meta.language.extension);
            String src = readFileUtf8(rec.meta.sourceFile);
            if (src == null) return null;
            writeFileAtomic(out, src);
            return out;
        } catch (Throwable t) {
            FileLog.e("LotusPluginEngine.exportPluginForSharing", t);
            return null;
        }
    }

    // --- Sandboxed Evaluation & Loading ---

    private void loadPluginInternal(@NonNull PluginRecord record, @NonNull String source) {
        unloadPluginInternal(record.meta.id);
        long startNano = System.nanoTime();
        LotusGuest guest = null;
        SandboxedContext cx = null;
        try {
            validateSource(source, record.meta);
            if (record.meta.targetApiVersion > LotusPluginModels.CURRENT_API_VERSION) {
                record.addLog("WARN", "Plugin targets newer API " + record.meta.targetApiVersion);
            }
            cx = enterContext(HOOK_TIMEOUT_BG_MS);
            Scriptable scope = cx.initStandardObjects();
            // Strip reflection-capable Java globals if present
            ScriptableObject.deleteProperty(scope, "Packages");
            ScriptableObject.deleteProperty(scope, "java");
            ScriptableObject.deleteProperty(scope, "javax");
            ScriptableObject.deleteProperty(scope, "org");
            ScriptableObject.deleteProperty(scope, "com");
            ScriptableObject.deleteProperty(scope, "edu");
            ScriptableObject.deleteProperty(scope, "net");
            ScriptableObject.deleteProperty(scope, "JavaAdapter");
            ScriptableObject.deleteProperty(scope, "JavaImporter");
            ScriptableObject.deleteProperty(scope, "importClass");
            ScriptableObject.deleteProperty(scope, "importPackage");

            LotusPluginSdk sdk = new LotusPluginSdk(this, record);
            Scriptable rawSdkBridge = buildRawSdkBridge(cx, scope, sdk);
            ScriptableObject.putProperty(scope, "__rawLotus", rawSdkBridge);
            ScriptableObject.putProperty(scope, "lotus", rawSdkBridge);

            final Scriptable[] registeredHolder = new Scriptable[1];
            Callable registerFn = (c, s, thisObj, args) -> {
                if (args != null && args.length > 0 && args[0] instanceof Scriptable) {
                    registeredHolder[0] = (Scriptable) args[0];
                }
                return org.mozilla.javascript.Context.getUndefinedValue();
            };
            ScriptableObject.putProperty(scope, "registerPlugin", registerFn);

            // Also support returning an object or assigning module.exports
            Scriptable moduleObj = cx.newObject(scope);
            Scriptable exportsObj = cx.newObject(scope);
            ScriptableObject.putProperty(moduleObj, "exports", exportsObj);
            ScriptableObject.putProperty(scope, "module", moduleObj);
            ScriptableObject.putProperty(scope, "exports", exportsObj);

            // Clear stale dynamic UI hooks before re-evaluating plugin
            dynamicMenusByPlugin.remove(record.meta.id);

            boolean python = record.meta.language == PluginLanguage.PYTHON;
            boolean legacy = !usesQuickJs(record.meta, source);
            Scriptable pluginObj;
            String approved = statePrefs.getString(KEY_PYTHON_HASH + record.meta.id, null);
            if (approved != null) {
                if (!python || !approved.equals(digest(source))) {
                    throw new IllegalStateException("Python source changed. Review and reinstall this version.");
                }
                LotusCPython runtime = new LotusCPython(scope, rawSdkBridge);
                guest = runtime;
                runtime.start(record.meta.id, stripBom(source));
                cx.deadlineMs = android.os.SystemClock.uptimeMillis() + HOOK_TIMEOUT_BG_MS;
                pluginObj = runtime.bind(cx);
            } else if (!legacy) {
                LotusQuickJs runtime = new LotusQuickJs(scope, rawSdkBridge);
                guest = runtime;
                cx.deadlineMs = android.os.SystemClock.uptimeMillis() + HOOK_TIMEOUT_BG_MS;
                pluginObj = runtime.load(cx, JS_UI_BRIDGE_PRELUDE, source);
            } else {
                cx.evaluateString(scope, JS_UI_BRIDGE_PRELUDE, "__lotus_bridge.js", 1, null);
                String evalCode = python ? LotusPythonTranspiler.transpile(source, record.pythonLines) : source;
                cx.deadlineMs = android.os.SystemClock.uptimeMillis() + HOOK_TIMEOUT_BG_MS;
                Object evaluated = cx.evaluateString(scope, evalCode, record.meta.id + record.meta.language.extension, 1, null);
                pluginObj = registeredHolder[0];
                if (pluginObj == null) {
                    Object modExp = ScriptableObject.getProperty(moduleObj, "exports");
                    if (modExp instanceof Scriptable && ((Scriptable)modExp).getIds().length > 0) {
                        pluginObj = (Scriptable)modExp;
                    } else if (evaluated instanceof Scriptable) {
                        pluginObj = (Scriptable)evaluated;
                    }
                }
                if (pluginObj == null) throw new IllegalStateException("Expected registerPlugin({...}) or BasePlugin");
            }
            record.addLog("INFO", approved != null ? "CPython 3.11 / Chaquopy" : python ? "Python compatibility / Rhino" : legacy ? "Rhino" : "QuickJS-NG 0.18.0");
            LoadedInstance inst = new LoadedInstance(record, scope, pluginObj, sdk);
            inst.guest = guest;
            record.hasOnCommand = hasFunction(pluginObj, "onCommand");
            record.hasOnSendMessage = hasFunction(pluginObj, "onSendMessage");
            record.hasOnReceiveMessage = hasFunction(pluginObj, "onReceiveMessage");
            record.hasOnMessageMenu = hasFunction(pluginObj, "onMessageMenu");
            record.settings = extractSettingsSpecs(cx, scope, pluginObj);

            // Invoke onLoad() if defined
            if (hasFunction(pluginObj, "onLoad")) {
                callPluginFunctionLocked(cx, inst, "onLoad", new Object[0]);
            }

            loadedInstances.put(record.meta.id, inst);
            record.loaded = true;
            record.lastError = null;
            record.consecutiveErrors = 0;
            recomputeHookFlags();
            long micros = (System.nanoTime() - startNano) / 1000L;
            record.addLog("INFO", String.format(Locale.US, "Loaded v%s in %.2f ms", record.meta.version, micros / 1000.0));
        } catch (Throwable t) {
            if (guest != null) guest.close();
            loadedInstances.remove(record.meta.id);
            cancelAllTimersForPlugin(record.meta.id);
            eventSubsByPlugin.remove(record.meta.id);
            removeAllMethodHooksForPlugin(record.meta.id);
            dynamicMenusByPlugin.remove(record.meta.id);
            record.loaded = false;
            record.lastError = formatError(t, record);
            if (t instanceof PluginTimeoutError) {
                record.enabled = false;
                record.autoDisabledByCrash = true;
                statePrefs.edit().putBoolean(KEY_ENABLED_PREFIX + record.meta.id, false).apply();
            }
            record.addLog("ERROR", "Load failed: " + record.lastError);
            FileLog.e("LotusPluginEngine.loadPluginInternal[" + record.meta.id + "]", t);
        } finally {
            if (cx != null) {
                org.mozilla.javascript.Context.exit();
            }
        }
    }

    private static void putFn(Scriptable obj, String name, Callable fn) {
        ScriptableObject.putProperty(obj, name, fn);
    }

    private static String argStr(Object[] args, int idx, String def) {
        if (args == null || idx >= args.length || args[idx] == null || args[idx] == org.mozilla.javascript.Context.getUndefinedValue()) {
            return def;
        }
        return org.mozilla.javascript.Context.toString(args[idx]);
    }

    @Nullable
    private static String argStrOrNull(Object[] args, int idx) {
        if (args == null || idx >= args.length || args[idx] == null || args[idx] == org.mozilla.javascript.Context.getUndefinedValue()) {
            return null;
        }
        return org.mozilla.javascript.Context.toString(args[idx]);
    }

    private static boolean argBool(Object[] args, int idx, boolean def) {
        if (args == null || idx >= args.length || args[idx] == null || args[idx] == org.mozilla.javascript.Context.getUndefinedValue()) {
            return def;
        }
        return org.mozilla.javascript.Context.toBoolean(args[idx]);
    }

    private static double argNum(Object[] args, int idx, double def) {
        if (args == null || idx >= args.length || args[idx] == null || args[idx] == org.mozilla.javascript.Context.getUndefinedValue()) {
            return def;
        }
        double d = org.mozilla.javascript.Context.toNumber(args[idx]);
        return Double.isNaN(d) ? def : d;
    }

    private static int argInt(Object[] args, int idx, int def) {
        return (int) argNum(args, idx, def);
    }

    private static Object argObj(Object[] args, int idx) {
        if (args == null || idx >= args.length || args[idx] == org.mozilla.javascript.Context.getUndefinedValue()) {
            return null;
        }
        return args[idx];
    }

    /**
     * Pure-JS Scriptable bridge for LotusPluginSdk.
     * Avoids Rhino JavaMembers / LiveConnect reflection completely (which breaks on Android ART
     * in Rhino 1.7.14 due to missing desktop javax.lang.model.SourceVersion) and strengthens sandboxing.
     */
    private static Scriptable buildRawSdkBridge(org.mozilla.javascript.Context cx, Scriptable scope, LotusPluginSdk sdk) {
        Scriptable o = cx.newObject(scope);
        Object undef = org.mozilla.javascript.Context.getUndefinedValue();
        putFn(o, "log", (c, s, t, a) -> { sdk.log(argObj(a, 0)); return undef; });
        putFn(o, "warn", (c, s, t, a) -> { sdk.warn(argObj(a, 0)); return undef; });
        putFn(o, "errorLog", (c, s, t, a) -> { sdk.errorLog(argObj(a, 0)); return undef; });
        putFn(o, "getSetting", (c, s, t, a) -> sdk.getSetting(argStr(a, 0, ""), argObj(a, 1)));
        putFn(o, "getBoolSetting", (c, s, t, a) -> sdk.getBoolSetting(argStr(a, 0, ""), argBool(a, 1, false)));
        putFn(o, "getIntSetting", (c, s, t, a) -> sdk.getIntSetting(argStr(a, 0, ""), argInt(a, 1, 0)));
        putFn(o, "setSetting", (c, s, t, a) -> { sdk.setSetting(argStr(a, 0, ""), argObj(a, 1)); return undef; });
        putFn(o, "reloadPluginSettings", (c, s, t, a) -> { sdk.reloadPluginSettings(); return undef; });
        putFn(o, "registerMethodHook", (c, s, t, a) -> sdk.registerMethodHook(argStr(a, 0, ""), argStr(a, 1, ""), argStrOrNull(a, 2), argStrOrNull(a, 3)));
        putFn(o, "unregisterMethodHook", (c, s, t, a) -> { sdk.unregisterMethodHook(argStr(a, 0, "")); return undef; });
        putFn(o, "getStorage", (c, s, t, a) -> sdk.getStorage(argStr(a, 0, ""), argObj(a, 1)));
        putFn(o, "setStorage", (c, s, t, a) -> { sdk.setStorage(argStr(a, 0, ""), argObj(a, 1)); return undef; });
        putFn(o, "removeStorage", (c, s, t, a) -> { sdk.removeStorage(argStr(a, 0, "")); return undef; });
        putFn(o, "getStorageKeysJson", (c, s, t, a) -> sdk.getStorageKeysJson());
        putFn(o, "clearStorage", (c, s, t, a) -> { sdk.clearStorage(); return undef; });
        putFn(o, "toast", (c, s, t, a) -> { sdk.toast(argStr(a, 0, "")); return undef; });
        putFn(o, "error", (c, s, t, a) -> { sdk.error(argStr(a, 0, "")); return undef; });
        putFn(o, "bulletinInfo", (c, s, t, a) -> { sdk.bulletinInfo(argStr(a, 0, "")); return undef; });
        putFn(o, "bulletinSuccess", (c, s, t, a) -> { sdk.bulletinSuccess(argStr(a, 0, "")); return undef; });
        putFn(o, "bulletinError", (c, s, t, a) -> { sdk.bulletinError(argStr(a, 0, "")); return undef; });
        putFn(o, "showAlert", (c, s, t, a) -> { sdk.showAlert(argStr(a, 0, ""), argStr(a, 1, ""), argStrOrNull(a, 2), argStrOrNull(a, 3), argStrOrNull(a, 4)); return undef; });
        putFn(o, "showPrompt", (c, s, t, a) -> { sdk.showPrompt(argStr(a, 0, ""), argStrOrNull(a, 1), argStrOrNull(a, 2), argStrOrNull(a, 3)); return undef; });
        putFn(o, "showActionSheet", (c, s, t, a) -> { sdk.showActionSheet(argStr(a, 0, ""), argStr(a, 1, ""), argStrOrNull(a, 2)); return undef; });
        putFn(o, "openUrl", (c, s, t, a) -> { sdk.openUrl(argStr(a, 0, "")); return undef; });
        putFn(o, "addMenuItem", (c, s, t, a) -> sdk.addMenuItem(argStr(a, 0, ""), argStr(a, 1, ""), argStr(a, 2, ""), argStr(a, 3, ""), argStr(a, 4, ""), argStr(a, 5, ""), argStr(a, 6, "")));
        putFn(o, "removeMenuItem", (c, s, t, a) -> { sdk.removeMenuItem(argStr(a, 0, "")); return undef; });
        putFn(o, "addChatButton", (c, s, t, a) -> sdk.addChatButton(argStr(a, 0, ""), argStr(a, 1, ""), argStr(a, 2, ""), argStr(a, 3, ""), argStr(a, 4, "")));
        putFn(o, "getCurrentChatJson", (c, s, t, a) -> sdk.getCurrentChatJson());
        putFn(o, "getMeJson", (c, s, t, a) -> sdk.getMeJson());
        putFn(o, "openChat", (c, s, t, a) -> { sdk.openChat(argNum(a, 0, 0)); return undef; });
        putFn(o, "openUsername", (c, s, t, a) -> { sdk.openUsername(argStr(a, 0, "")); return undef; });
        putFn(o, "getClipboard", (c, s, t, a) -> sdk.getClipboard());
        putFn(o, "getDraft", (c, s, t, a) -> sdk.getDraft());
        putFn(o, "setDraft", (c, s, t, a) -> { sdk.setDraft(argStr(a, 0, "")); return undef; });
        putFn(o, "appendDraft", (c, s, t, a) -> { sdk.appendDraft(argStr(a, 0, "")); return undef; });
        putFn(o, "copy", (c, s, t, a) -> { sdk.copy(argStr(a, 0, "")); return undef; });
        putFn(o, "showSheet", (c, s, t, a) -> { sdk.showSheet(argStr(a, 0, ""), argStr(a, 1, "")); return undef; });
        putFn(o, "showSheetWithCopy", (c, s, t, a) -> { sdk.showSheetWithCopy(argStr(a, 0, ""), argStr(a, 1, ""), argStrOrNull(a, 2)); return undef; });
        putFn(o, "sendMessage", (c, s, t, a) -> { sdk.sendMessage(argNum(a, 0, 0), argStr(a, 1, "")); return undef; });
        putFn(o, "selectedAccount", (c, s, t, a) -> org.telegram.messenger.UserConfig.selectedAccount);
        putFn(o, "getDeviceInfo", (c, s, t, a) -> sdk.getDeviceInfo());
        putFn(o, "getNetworkInfo", (c, s, t, a) -> sdk.getNetworkInfo());
        putFn(o, "sendMessageEx", (c, s, t, a) -> {
            sdk.sendMessageEx(argNum(a, 0, 0), argStr(a, 1, ""), argBool(a, 2, false), argStr(a, 3, "{}"));
            return undef;
        });
        putFn(o, "editMessage", (c, s, t, a) -> {
            sdk.editMessage((long)argNum(a, 0, 0), (int)argNum(a, 1, 0), argStr(a, 2, ""), argStr(a, 3, "{}"));
            return undef;
        });
        putFn(o, "deleteMessage", (c, s, t, a) -> {
            sdk.deleteMessage((long)argNum(a, 0, 0), (int)argNum(a, 1, 0), argBool(a, 2, false));
            return undef;
        });
        putFn(o, "forwardMessage", (c, s, t, a) -> {
            sdk.forwardMessage((long)argNum(a, 0, 0), (int)argNum(a, 1, 0), (long)argNum(a, 2, 0), argBool(a, 3, false));
            return undef;
        });
        putFn(o, "scheduleTimer", (c, s, t, a) -> sdk.scheduleTimer(argStr(a, 0, ""), argNum(a, 1, 0), argBool(a, 2, false)));
        putFn(o, "cancelTimer", (c, s, t, a) -> { sdk.cancelTimer(argInt(a, 0, 0)); return undef; });
        putFn(o, "subscribeEvent", (c, s, t, a) -> { sdk.subscribeEvent(argStr(a, 0, ""), argStr(a, 1, "")); return undef; });
        putFn(o, "unsubscribeEvent", (c, s, t, a) -> { sdk.unsubscribeEvent(argStr(a, 0, "")); return undef; });
        putFn(o, "emitEvent", (c, s, t, a) -> { sdk.emitEvent(argStr(a, 0, ""), argStrOrNull(a, 1)); return undef; });
        putFn(o, "httpGetAsync", (c, s, t, a) -> { sdk.httpGetAsync(argStr(a, 0, ""), argStrOrNull(a, 1), argStr(a, 2, "")); return undef; });
        putFn(o, "httpRequestAsync", (c, s, t, a) -> { sdk.httpRequestAsync(argStr(a, 0, "GET"), argStr(a, 1, ""), argStrOrNull(a, 2), argStrOrNull(a, 3), argStr(a, 4, "")); return undef; });
        putFn(o, "getAppInfoJson", (c, s, t, a) -> sdk.getAppInfoJson());
        putFn(o, "formatDate", (c, s, t, a) -> sdk.formatDate(argNum(a, 0, 0)));
        putFn(o, "urlEncode", (c, s, t, a) -> sdk.urlEncode(argStr(a, 0, "")));
        putFn(o, "base64Encode", (c, s, t, a) -> sdk.base64Encode(argStr(a, 0, "")));
        putFn(o, "base64Decode", (c, s, t, a) -> sdk.base64Decode(argStr(a, 0, "")));
        putFn(o, "sha256", (c, s, t, a) -> sdk.sha256(argStr(a, 0, "")));
        putFn(o, "md5", (c, s, t, a) -> sdk.md5(argStr(a, 0, "")));
        putFn(o, "uuid", (c, s, t, a) -> sdk.uuid());
        return o;
    }

    private static Scriptable buildSafeObjectProxyBridge(org.mozilla.javascript.Context cx, Scriptable scope, LotusPluginModels.SafeJavaObjectProxy proxy) {
        Scriptable o = cx.newObject(scope);
        Object undef = org.mozilla.javascript.Context.getUndefinedValue();
        putFn(o, "cleanupPlayer", (c, s, t, a) -> {
            proxy.cleanupPlayer(argBool(a, 0, false), argBool(a, 1, false));
            return undef;
        });
        putFn(o, "readField", (c, s, t, a) -> toSafeJsValue(c, scope, proxy.readField(argStr(a, 0, ""))));
        return o;
    }

    @Nullable
    private static Object toSafeJsValue(org.mozilla.javascript.Context cx, Scriptable scope, @Nullable Object val) {
        if (val == null || val instanceof String || val instanceof Boolean || val instanceof Number) {
            return val;
        }
        if (val instanceof LotusPluginModels.SafeMessageProxy) {
            LotusPluginModels.SafeMessageProxy mp = (LotusPluginModels.SafeMessageProxy) val;
            Scriptable o = cx.newObject(scope);
            ScriptableObject.putProperty(o, "__msgDialogId", (double) mp.getDialogId());
            ScriptableObject.putProperty(o, "__msgId", mp.getId());
            putFn(o, "isVoice", (c, s, t, a) -> mp.isVoice());
            putFn(o, "isRoundVideo", (c, s, t, a) -> mp.isRoundVideo());
            putFn(o, "getDialogId", (c, s, t, a) -> (double) mp.getDialogId());
            putFn(o, "getId", (c, s, t, a) -> mp.getId());
            putFn(o, "equals", (c, s, t, a) -> {
                if (a != null && a.length > 0 && a[0] instanceof Scriptable) {
                    Scriptable other = (Scriptable) a[0];
                    Object od = ScriptableObject.getProperty(other, "__msgDialogId");
                    Object oi = ScriptableObject.getProperty(other, "__msgId");
                    if (od instanceof Number && oi instanceof Number) {
                        return ((Number) od).longValue() == mp.getDialogId() && ((Number) oi).intValue() == mp.getId();
                    }
                }
                return false;
            });
            return o;
        }
        if (val instanceof LotusPluginModels.SafeListProxy) {
            LotusPluginModels.SafeListProxy lp = (LotusPluginModels.SafeListProxy) val;
            Scriptable o = cx.newObject(scope);
            putFn(o, "size", (c, s, t, a) -> lp.size());
            putFn(o, "indexOf", (c, s, t, a) -> {
                if (a != null && a.length > 0 && a[0] instanceof Scriptable) {
                    Scriptable target = (Scriptable) a[0];
                    Object od = ScriptableObject.getProperty(target, "__msgDialogId");
                    Object oi = ScriptableObject.getProperty(target, "__msgId");
                    if (od instanceof Number && oi instanceof Number) {
                        long did = ((Number) od).longValue();
                        int mid = ((Number) oi).intValue();
                        for (int i = 0; i < lp.size(); i++) {
                            Object item = lp.get(i);
                            if (item instanceof LotusPluginModels.SafeMessageProxy) {
                                LotusPluginModels.SafeMessageProxy sm = (LotusPluginModels.SafeMessageProxy) item;
                                if (sm.getDialogId() == did && sm.getId() == mid) return i;
                            }
                        }
                        return -1;
                    }
                }
                return -1;
            });
            Callable getter = (c, s, t, a) -> toSafeJsValue(c, scope, lp.get(argInt(a, 0, -1)));
            putFn(o, "get", getter);
            putFn(o, "__py_get", getter);
            return o;
        }
        if (val instanceof MessageObject) {
            return toSafeJsValue(cx, scope, new LotusPluginModels.SafeMessageProxy((MessageObject) val));
        }
        return String.valueOf(val);
    }

    private static final String JS_UI_BRIDGE_PRELUDE =
            "var __lotus_cb_seq = 0;\n"
            + "var __lotus_callbacks = {};\n"
            + "function __lotus_reg_cb(fn, selfRef) {\n"
            + "  if (typeof fn !== 'function') return '';\n"
            + "  var id = '__cb_' + (++__lotus_cb_seq);\n"
            + "  __lotus_callbacks[id] = function(payload) { return fn.call(selfRef || null, payload); };\n"
            + "  return id;\n"
            + "}\n"
            + "function __lotus_invoke_cb(id, payload) {\n"
            + "  var fn = __lotus_callbacks[id];\n"
            + "  if (typeof fn === 'function') return fn(payload);\n"
            + "}\n"
            + "function __lotus_invoke_method_hook(cbId, javaProxy, jsArgs, className) {\n"
            + "  var fn = __lotus_callbacks[cbId];\n"
            + "  if (typeof fn !== 'function') return { hasResult: false, result: null };\n"
            + "  var clsObj = {\n"
            + "    getName: function() { return String(className || ''); },\n"
            + "    getSuperclass: function() { return null; },\n"
            + "    getDeclaredField: function(fieldName) {\n"
            + "      var getter = function(owner) { return (owner && owner.__proxy) ? owner.__proxy.readField(String(fieldName)) : null; };\n"
            + "      return {\n"
            + "        setAccessible: function() {},\n"
            + "        get: getter,\n"
            + "        __py_get: getter\n"
            + "      };\n"
            + "    }\n"
            + "  };\n"
            + "  var jsThis = {\n"
            + "    __proxy: javaProxy,\n"
            + "    getClass: function() { return clsObj; },\n"
            + "    cleanupPlayer: function(a, b) { javaProxy.cleanupPlayer(!!a, !!b); }\n"
            + "  };\n"
            + "  var state = { hasResult: false, result: null };\n"
            + "  var param = {\n"
            + "    thisObject: jsThis,\n"
            + "    args: jsArgs,\n"
            + "    setResult: function(v) { state.hasResult = true; state.result = v; },\n"
            + "    getResult: function() { return state.result; }\n"
            + "  };\n"
            + "  fn(param);\n"
            + "  return state;\n"
            + "}\n"
            + "var MenuItemType = {\n"
            + "  MESSAGE_ACTION_MENU: 'MESSAGE_ACTION_MENU',\n"
            + "  CHAT_ACTION_MENU: 'CHAT_ACTION_MENU',\n"
            + "  PROFILE_ACTION_MENU: 'PROFILE_ACTION_MENU',\n"
            + "  CHAT_BUTTON: 'CHAT_BUTTON',\n"
            + "  MESSAGE: 'MESSAGE_ACTION_MENU',\n"
            + "  CHAT: 'CHAT_ACTION_MENU',\n"
            + "  PROFILE: 'PROFILE_ACTION_MENU',\n"
            + "  BUTTON: 'CHAT_BUTTON'\n"
            + "};\n"
            + "var BulletinHelper = {\n"
            + "  show_info: function(m) { __rawLotus.bulletinInfo(String(m)); },\n"
            + "  show_success: function(m) { __rawLotus.bulletinSuccess(String(m)); },\n"
            + "  show_error: function(m) { __rawLotus.bulletinError(String(m)); },\n"
            + "  showInfo: function(m) { __rawLotus.bulletinInfo(String(m)); },\n"
            + "  showSuccess: function(m) { __rawLotus.bulletinSuccess(String(m)); },\n"
            + "  showError: function(m) { __rawLotus.bulletinError(String(m)); }\n"
            + "};\n"
            + "var __jsLotus = {\n"
            + "  log: function(m) { __rawLotus.log(m); },\n"
            + "  warn: function(m) { __rawLotus.warn(m); },\n"
            + "  errorLog: function(m) { __rawLotus.errorLog(m); },\n"
            + "  toast: function(t) { __rawLotus.toast(String(t)); },\n"
            + "  error: function(t) { __rawLotus.error(String(t)); },\n"
            + "  bulletinInfo: function(t) { __rawLotus.bulletinInfo(String(t)); },\n"
            + "  bulletinSuccess: function(t) { __rawLotus.bulletinSuccess(String(t)); },\n"
            + "  bulletinError: function(t) { __rawLotus.bulletinError(String(t)); },\n"
            + "  copy: function(t) { __rawLotus.copy(String(t)); },\n"
            + "  getSetting: function(k, d) { return String(__rawLotus.getSetting(String(k), d === undefined ? '' : d)); },\n"
            + "  getBoolSetting: function(k, d) { return !!__rawLotus.getBoolSetting(String(k), !!d); },\n"
            + "  getIntSetting: function(k, d) { return Number(__rawLotus.getIntSetting(String(k), d | 0)); },\n"
            + "  setSetting: function(k, v) { __rawLotus.setSetting(String(k), v); },\n"
            + "  getStorage: function(k, d) { return String(__rawLotus.getStorage(String(k), d === undefined ? '' : d)); },\n"
            + "  setStorage: function(k, v) { __rawLotus.setStorage(String(k), v); },\n"
            + "  removeStorage: function(k) { __rawLotus.removeStorage(String(k)); },\n"
            + "  getStorageKeys: function() { try { return JSON.parse(String(__rawLotus.getStorageKeysJson())); } catch (e) { return []; } },\n"
            + "  clearStorage: function() { __rawLotus.clearStorage(); },\n"
            + "  getStorageJson: function(k, defVal) { try { var s = String(__rawLotus.getStorage(String(k), '')); return s ? JSON.parse(s) : defVal; } catch (e) { return defVal; } },\n"
            + "  setStorageJson: function(k, obj) { __rawLotus.setStorage(String(k), JSON.stringify(obj)); },\n"
            + "  getClipboard: function() { return String(__rawLotus.getClipboard()); },\n"
            + "  showSheet: function(t, b) { __rawLotus.showSheet(String(t), String(b)); },\n"
            + "  showSheetWithCopy: function(t, b, c) { __rawLotus.showSheetWithCopy(String(t), String(b), c == null ? null : String(c)); },\n"
            + "  alert: function(title, msg, okText, cancelText, onOk) { __rawLotus.showAlert(String(title || ''), String(msg || ''), okText ? String(okText) : null, cancelText ? String(cancelText) : null, typeof onOk === 'function' ? __lotus_reg_cb(onOk, null) : null); },\n"
            + "  prompt: function(title, hint, defVal, onSubmit) { __rawLotus.showPrompt(String(title || ''), hint ? String(hint) : '', defVal ? String(defVal) : '', typeof onSubmit === 'function' ? __lotus_reg_cb(onSubmit, null) : null); },\n"
            + "  actionSheet: function(title, body, actions) {\n"
            + "    var norm = [];\n"
            + "    if (Array.isArray(actions)) {\n"
            + "      for (var i = 0; i < actions.length; i++) {\n"
            + "        var a = actions[i] || {};\n"
            + "        norm.push({ text: String(a.text || a.title || ''), copy: a.copy ? String(a.copy) : '', primary: !!a.primary, callbackId: typeof a.onClick === 'function' ? __lotus_reg_cb(a.onClick, null) : (typeof a.on_click === 'function' ? __lotus_reg_cb(a.on_click, null) : '') });\n"
            + "      }\n"
            + "    }\n"
            + "    __rawLotus.showActionSheet(String(title || ''), String(body || ''), JSON.stringify(norm));\n"
            + "  },\n"
            + "  openUrl: function(u) { __rawLotus.openUrl(String(u)); },\n"
            + "  addMenuItem: function(opts) {\n"
            + "    if (!opts) return '';\n"
            + "    var cb = typeof opts.onClick === 'function' ? opts.onClick : opts.on_click;\n"
            + "    var cbId = __lotus_reg_cb(cb, null);\n"
            + "    return String(__rawLotus.addMenuItem(String(opts.menuType || opts.menu_type || 'MESSAGE_ACTION_MENU'), opts.itemId || opts.item_id || '', String(opts.text || opts.title || ''), String(opts.icon || ''), String(opts.subtext || ''), String(opts.color || ''), cbId));\n"
            + "  },\n"
            + "  removeMenuItem: function(id) { __rawLotus.removeMenuItem(String(id)); },\n"
            + "  addChatButton: function(opts) {\n"
            + "    if (!opts) return '';\n"
            + "    var cb = typeof opts.onClick === 'function' ? opts.onClick : opts.on_click;\n"
            + "    var cbId = __lotus_reg_cb(cb, null);\n"
            + "    return String(__rawLotus.addChatButton(opts.itemId || opts.item_id || '', String(opts.text || opts.title || ''), String(opts.icon || 'msg_instant'), String(opts.color || ''), cbId));\n"
            + "  },\n"
            + "  getCurrentChat: function() { return JSON.parse(String(__rawLotus.getCurrentChatJson())); },\n"
            + "  getMe: function() { return JSON.parse(String(__rawLotus.getMeJson())); },\n"
            + "  openChat: function(did) { __rawLotus.openChat(Number(did)); },\n"
            + "  openUsername: function(u) { __rawLotus.openUsername(String(u || '')); },\n"
            + "  getDraft: function() { return String(__rawLotus.getDraft()); },\n"
            + "  setDraft: function(t) { __rawLotus.setDraft(String(t == null ? '' : t)); },\n"
            + "  appendDraft: function(t) { __rawLotus.appendDraft(String(t == null ? '' : t)); },\n"
            + "  getDeviceInfo: function() { return JSON.parse(__rawLotus.getDeviceInfo()); },\n"
            + "  getNetworkInfo: function() { return JSON.parse(__rawLotus.getNetworkInfo()); },\n"
            + "  editMessage: function(d, id, text, opts) { __rawLotus.editMessage(Number(d), Number(id), String(text), JSON.stringify(opts || {})); },\n"
            + "  deleteMessage: function(d, id, revoke) { __rawLotus.deleteMessage(Number(d), Number(id), !!revoke); },\n"
            + "  forwardMessage: function(from, id, to) { __rawLotus.forwardMessage(Number(from), Number(id), Number(to), false); },\n"
            + "  sendMedia: function(from, id, to) { __rawLotus.forwardMessage(Number(from), Number(id), Number(to), true); },\n"
            + "  sendMessage: function(did, txt, opts) {\n"
            + "    if (txt === undefined || (typeof txt === 'object' && txt !== null)) { opts = txt; txt = did; did = 0; }\n"
            + "    __rawLotus.sendMessageEx(Number(did), String(txt), !!(opts && opts.silent), JSON.stringify(opts || {}));\n"
            + "  },\n"
            + "  httpGetAsync: function(u, h, cb) { __rawLotus.httpGetAsync(String(u), h ? (typeof h === 'string' ? h : JSON.stringify(h)) : null, typeof cb === 'function' ? __lotus_reg_cb(cb, null) : String(cb)); },\n"
            + "  httpRequest: function(opts, cb) {\n"
            + "    if (!opts || !opts.url) return;\n"
            + "    var fn = cb || opts.onComplete || opts.callback;\n"
            + "    if (!fn) return new Promise(function(resolve, reject) { __jsLotus.httpRequest(opts, function(r) { if (r.error) reject(new Error(String(r.error))); else resolve(r); }); });\n"
            + "    var cbRef = typeof fn === 'function' ? __lotus_reg_cb(function(r) {\n"
            + "      delete __lotus_callbacks[cbRef];\n"
            + "      r.json = function() { try { return JSON.parse(r.body); } catch (e) { return null; } };\n"
            + "      return fn(r);\n"
            + "    }, null) : String(fn || '');\n"
            + "    var bodyStr = opts.body == null ? null : (typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body));\n"
            + "    var hdrStr = opts.headers ? (typeof opts.headers === 'string' ? opts.headers : JSON.stringify(opts.headers)) : null;\n"
            + "    __rawLotus.httpRequestAsync(String(opts.method || 'GET'), String(opts.url), hdrStr, bodyStr, cbRef);\n"
            + "  },\n"
            + "  httpGet: function(u, hOrCb, cb) {\n"
            + "    if (typeof hOrCb === 'function') { return __jsLotus.httpRequest({ method: 'GET', url: u }, hOrCb); }\n"
            + "    else { return __jsLotus.httpRequest({ method: 'GET', url: u, headers: hOrCb }, cb); }\n"
            + "  },\n"
            + "  httpPost: function(u, body, hOrCb, cb) {\n"
            + "    if (typeof hOrCb === 'function') { return __jsLotus.httpRequest({ method: 'POST', url: u, body: body }, hOrCb); }\n"
            + "    else { return __jsLotus.httpRequest({ method: 'POST', url: u, body: body, headers: hOrCb }, cb); }\n"
            + "  },\n"
            + "  setTimeout: function(fn, ms) { return Number(__rawLotus.scheduleTimer(__lotus_reg_cb(fn, null), Number(ms || 0), false)); },\n"
            + "  clearTimeout: function(id) { __rawLotus.cancelTimer(id | 0); },\n"
            + "  setInterval: function(fn, ms) { return Number(__rawLotus.scheduleTimer(__lotus_reg_cb(fn, null), Number(ms || 1000), true)); },\n"
            + "  clearInterval: function(id) { __rawLotus.cancelTimer(id | 0); },\n"
            + "  on: function(ev, fn) { __rawLotus.subscribeEvent(String(ev || ''), __lotus_reg_cb(fn, null)); },\n"
            + "  off: function(ev) { __rawLotus.unsubscribeEvent(String(ev || '')); },\n"
            + "  emit: function(ev, data) { __rawLotus.emitEvent(String(ev || ''), JSON.stringify(data === undefined ? null : data)); },\n"
            + "  getAppInfoJson: function() { return String(__rawLotus.getAppInfoJson()); },\n"
            + "  getAppInfo: function() { return JSON.parse(String(__rawLotus.getAppInfoJson())); },\n"
            + "  formatDate: function(ts) { return String(__rawLotus.formatDate(Number(ts))); },\n"
            + "  urlEncode: function(s) { return String(__rawLotus.urlEncode(String(s))); },\n"
            + "  base64Encode: function(s) { return String(__rawLotus.base64Encode(String(s))); },\n"
            + "  base64Decode: function(s) { return String(__rawLotus.base64Decode(String(s))); },\n"
            + "  sha256: function(s) { return String(__rawLotus.sha256(String(s))); },\n"
            + "  md5: function(s) { return String(__rawLotus.md5(String(s))); },\n"
            + "  uuid: function() { return String(__rawLotus.uuid()); }\n"
            + "};\n"
            + "lotus = __jsLotus;\n";

    private void unloadPluginInternal(@NonNull String id) {
        dynamicMenusByPlugin.remove(id);
        cancelAllTimersForPlugin(id);
        eventSubsByPlugin.remove(id);
        removeAllMethodHooksForPlugin(id);
        LoadedInstance inst = loadedInstances.remove(id);
        PluginRecord rec = records.get(id);
        if (rec != null) {
            rec.loaded = false;
            rec.hasOnCommand = false;
            rec.hasOnSendMessage = false;
            rec.hasOnReceiveMessage = false;
            rec.hasOnMessageMenu = false;
        }
        if (inst == null) return;
        synchronized (inst.executionLock) {
            if (hasFunction(inst.pluginObj, "onUnload")) {
                SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
                try {
                    callPluginFunctionLocked(cx, inst, "onUnload", new Object[0]);
                } catch (Throwable t) {
                    inst.record.addLog("WARN", "onUnload error: " + formatError(t));
                } finally {
                    org.mozilla.javascript.Context.exit();
                }
            }
            if (inst.guest != null) inst.guest.close();
        }
        inst.record.addLog("INFO", "Unloaded");
    }

    // --- Dynamic Client UI Menu & Button Registry ---

    void registerDynamicMenuItem(@NonNull String pluginId, @NonNull DynamicMenuItem item) {
        List<DynamicMenuItem> list = dynamicMenusByPlugin.computeIfAbsent(pluginId, k -> Collections.synchronizedList(new ArrayList<>()));
        synchronized (list) {
            for (int i = list.size() - 1; i >= 0; i--) {
                if (item.itemId.equals(list.get(i).itemId)) {
                    list.remove(i);
                }
            }
            list.add(item);
        }
        recomputeHookFlags();
    }

    void removeDynamicMenuItem(@NonNull String pluginId, @NonNull String itemId) {
        List<DynamicMenuItem> list = dynamicMenusByPlugin.get(pluginId);
        if (list != null) {
            synchronized (list) {
                for (int i = list.size() - 1; i >= 0; i--) {
                    if (itemId.equals(list.get(i).itemId)) {
                        list.remove(i);
                    }
                }
            }
        }
        recomputeHookFlags();
    }

    @NonNull
    public List<DynamicMenuItem> getDynamicMenuItems(@NonNull String menuType) {
        if (!SharedSettings.lotusPluginsEnabled.get() || SharedSettings.lotusPluginsSafeMode.get()) {
            return Collections.emptyList();
        }
        String normalized = LotusPluginModels.normalizeMenuType(menuType);
        ArrayList<DynamicMenuItem> result = new ArrayList<>();
        for (Map.Entry<String, List<DynamicMenuItem>> entry : dynamicMenusByPlugin.entrySet()) {
            LoadedInstance inst = loadedInstances.get(entry.getKey());
            if (inst == null || !inst.record.enabled || !inst.record.loaded) {
                continue;
            }
            List<DynamicMenuItem> items = entry.getValue();
            if (items == null) continue;
            synchronized (items) {
                for (int i = 0; i < items.size(); i++) {
                    DynamicMenuItem it = items.get(i);
                    if (normalized.equals(it.menuType)) {
                        result.add(it);
                    }
                }
            }
        }
        return result;
    }

    public void invokeDynamicMenuItem(@NonNull DynamicMenuItem item, @Nullable Map<String, Object> contextMap) {
        LoadedInstance inst = loadedInstances.get(item.pluginId);
        if (inst == null || !inst.record.enabled || !inst.record.loaded) {
            return;
        }
        long t0 = System.nanoTime();
        synchronized (inst.executionLock) {
            SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
            try {
                Scriptable ctxObj = cx.newObject(inst.scope);
                if (contextMap != null) {
                    for (Map.Entry<String, Object> e : contextMap.entrySet()) {
                        Object val = e.getValue();
                        if (val instanceof Long) {
                            ScriptableObject.putProperty(ctxObj, e.getKey(), ((Long) val).doubleValue());
                        } else {
                            ScriptableObject.putProperty(ctxObj, e.getKey(), val);
                        }
                    }
                }
                invokeScopeCallbackLocked(cx, inst, item.callbackId, ctxObj);
                inst.record.consecutiveErrors = 0;
            } catch (Throwable t) {
                handlePluginError(inst, "menu:" + item.itemId, t);
            } finally {
                inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                org.mozilla.javascript.Context.exit();
            }
        }
    }

    public void invokePluginCallback(@NonNull String pluginId, @NonNull String callbackId, @Nullable Object payload) {
        if (TextUtils.isEmpty(pluginId) || TextUtils.isEmpty(callbackId)) return;
        LoadedInstance inst = loadedInstances.get(pluginId);
        if (inst == null || !inst.record.enabled || !inst.record.loaded) return;
        long t0 = System.nanoTime();
        synchronized (inst.executionLock) {
            SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
            try {
                invokeScopeCallbackLocked(cx, inst, callbackId, payload);
                inst.record.consecutiveErrors = 0;
            } catch (Throwable t) {
                handlePluginError(inst, "callback:" + callbackId, t);
            } finally {
                inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                org.mozilla.javascript.Context.exit();
            }
        }
    }

    private static void invokeScopeCallbackLocked(SandboxedContext cx, LoadedInstance inst, String callbackId, @Nullable Object payload) {
        Object fn = ScriptableObject.getProperty(inst.scope, "__lotus_invoke_cb");
        if (fn instanceof Function) {
            ((Function) fn).call(cx, inst.scope, inst.scope, new Object[]{callbackId, payload});
            cx.processMicrotasks();
        }
    }

    private void recomputeHookFlags() {
        boolean out = false;
        boolean recv = false;
        boolean menu = false;
        boolean chatMenu = false;
        boolean profileMenu = false;
        boolean chatBtn = false;
        for (LoadedInstance inst : loadedInstances.values()) {
            PluginRecord r = inst.record;
            if (!r.enabled || !r.loaded) continue;
            if (r.hasOnCommand || r.hasOnSendMessage) out = true;
            if (r.hasOnReceiveMessage) recv = true;
            if (r.hasOnMessageMenu) menu = true;
            List<DynamicMenuItem> dyn = dynamicMenusByPlugin.get(r.meta.id);
            if (dyn != null) {
                synchronized (dyn) {
                    for (int i = 0; i < dyn.size(); i++) {
                        String t = dyn.get(i).menuType;
                        if (LotusPluginModels.MENU_MESSAGE.equals(t)) menu = true;
                        else if (LotusPluginModels.MENU_CHAT.equals(t)) chatMenu = true;
                        else if (LotusPluginModels.MENU_PROFILE.equals(t)) profileMenu = true;
                        else if (LotusPluginModels.MENU_CHAT_BUTTON.equals(t)) chatBtn = true;
                    }
                }
            }
        }
        anyOutgoingHooks = out;
        anyReceiveHooks = recv;
        anyMenuHooks = menu;
        anyChatMenuItems = chatMenu;
        anyProfileMenuItems = profileMenu;
        anyChatButtons = chatBtn;
    }

    // --- Hook Execution ---

    public void runBypassingOutgoingHooks(@NonNull Runnable action) {
        Boolean prev = bypassOutgoing.get();
        bypassOutgoing.set(Boolean.TRUE);
        try {
            action.run();
        } finally {
            if (prev == null) {
                bypassOutgoing.remove();
            } else {
                bypassOutgoing.set(prev);
            }
        }
    }

    /**
     * Runs chat commands (`.cmd args`) and outgoing message transformers before Telegram sends.
     */
    @NonNull
    public OutgoingHookResult dispatchOutgoingText(int account, long dialogId, @Nullable String text, boolean isCaption) {
        if (Boolean.TRUE.equals(bypassOutgoing.get()) || TextUtils.isEmpty(text) || !hasOutgoingHooks()) {
            return OutgoingHookResult.PASS;
        }
        String current = text;
        OutgoingHookResult result = OutgoingHookResult.PASS;

        // 1. Check dot-command (`.cmd args`) on non-caption messages
        if (!isCaption && current.length() >= 2 && current.charAt(0) == '.' && Character.isLetterOrDigit(current.charAt(1))) {
            String[] parts = current.substring(1).split("\\s+", 2);
            String cmdName = parts[0].toLowerCase(Locale.US);
            String cmdArgs = parts.length > 1 ? parts[1].trim() : "";

            for (LoadedInstance inst : loadedInstances.values()) {
                if (!inst.record.enabled || !inst.record.loaded || !inst.record.hasOnCommand) continue;
                if (!inst.record.meta.hasPermission(LotusPluginModels.PERM_COMMANDS)) continue;
                OutgoingHookResult res = invokeOutgoingOnInstance(inst, "onCommand", account, dialogId, current, cmdName, cmdArgs, false);
                if (res.action == OutgoingHookResult.Action.CANCEL) {
                    return OutgoingHookResult.CANCEL;
                }
                if (res.stopPropagation) return res;
                if (res.action == OutgoingHookResult.Action.MODIFY && res.newText != null) {
                    current = res.newText;
                    result = res;
                    break;
                }
            }
        }

        // 2. Run onSendMessage hooks
        for (LoadedInstance inst : loadedInstances.values()) {
            if (!inst.record.enabled || !inst.record.loaded || !inst.record.hasOnSendMessage) continue;
            if (!inst.record.meta.hasPermission(LotusPluginModels.PERM_SEND_MESSAGES)) continue;
            OutgoingHookResult res = invokeOutgoingOnInstance(inst, "onSendMessage", account, dialogId, current, null, null, isCaption);
            if (res.action == OutgoingHookResult.Action.CANCEL) {
                return OutgoingHookResult.CANCEL;
            }
            if (res.stopPropagation) return res;
            if (res.action == OutgoingHookResult.Action.MODIFY && res.newText != null) {
                current = res.newText;
                result = res;
            }
        }

        return result;
    }

    private OutgoingHookResult invokeOutgoingOnInstance(
            LoadedInstance inst,
            String fnName,
            int account,
            long dialogId,
            String text,
            @Nullable String cmdName,
            @Nullable String cmdArgs,
            boolean isCaption
    ) {
        long t0 = System.nanoTime();
        synchronized (inst.executionLock) {
            SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
            try {
                Scriptable arg = cx.newObject(inst.scope);
                ScriptableObject.putProperty(arg, "account", account);
                ScriptableObject.putProperty(arg, "dialogId", (double) dialogId);
                ScriptableObject.putProperty(arg, "dialog_id", (double) dialogId);
                ScriptableObject.putProperty(arg, "text", text);
                ScriptableObject.putProperty(arg, "isCaption", isCaption);
                if (cmdName != null) {
                    ScriptableObject.putProperty(arg, "name", cmdName);
                    ScriptableObject.putProperty(arg, "cmd", cmdName);
                    ScriptableObject.putProperty(arg, "command", cmdName);
                    ScriptableObject.putProperty(arg, "rawCommand", text.substring(0, cmdName.length() + 1));
                    ScriptableObject.putProperty(arg, "args", cmdArgs != null ? cmdArgs : "");
                }
                Object ret = callPluginFunctionLocked(cx, inst, fnName, new Object[]{arg});
                OutgoingHookResult result = parseOutgoingResult(cx, inst.scope, ret, text);
                if (result.newText != null && (result.newText.isEmpty() || result.newText.length() > 4096)) {
                    throw new IllegalArgumentException("Invalid outgoing plugin message length");
                }
                inst.record.consecutiveErrors = 0;
                return result;
            } catch (Throwable t) {
                handlePluginError(inst, fnName, t);
                return OutgoingHookResult.PASS;
            } finally {
                inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                org.mozilla.javascript.Context.exit();
            }
        }
    }

    private static OutgoingHookResult parseOutgoingResult(org.mozilla.javascript.Context cx, Scriptable scope, Object ret, String original) throws Exception {
        if (ret == null || ret == org.mozilla.javascript.Context.getUndefinedValue()) {
            return OutgoingHookResult.PASS;
        }
        if (ret instanceof CharSequence) {
            return original.contentEquals((CharSequence) ret) ? OutgoingHookResult.PASS : OutgoingHookResult.modify(ret.toString());
        }
        if (ret instanceof Boolean && !((Boolean) ret)) {
            return OutgoingHookResult.CANCEL;
        }
        if (ret instanceof Scriptable) {
            Scriptable obj = (Scriptable) ret;
            String action = optString(obj, "action", "");
            if ("cancel".equalsIgnoreCase(action)) {
                return OutgoingHookResult.CANCEL;
            }
            boolean last = "modify_final".equalsIgnoreCase(action);
            if (last || "modify".equalsIgnoreCase(action)) {
                String newText = optString(obj, "text", null);
                if (newText != null) {
                    String json = org.mozilla.javascript.NativeJSON.stringify(cx, scope, obj, null, null).toString();
                    LotusMessageFormat formatted = new LotusMessageFormat(newText, new org.json.JSONObject(json));
                    if (!last && formatted.entities == null && original.equals(formatted.text)) return OutgoingHookResult.PASS;
                    return new OutgoingHookResult(OutgoingHookResult.Action.MODIFY, formatted.text, formatted.entities, last);
                }
            }
        }
        return OutgoingHookResult.PASS;
    }

    /**
     * Collects dynamic message context-menu items from plugins implementing `onMessageMenu(msg)`.
     */
    @NonNull
    public List<MenuActionItem> collectMessageMenuItems(int account, @Nullable MessageObject msg) {
        if (msg == null || msg.messageOwner == null || !hasMenuHooks()) {
            return Collections.emptyList();
        }
        ArrayList<MenuActionItem> out = new ArrayList<>();
        for (LoadedInstance inst : loadedInstances.values()) {
            if (!inst.record.enabled || !inst.record.loaded || !inst.record.hasOnMessageMenu) continue;
            if (!inst.record.meta.hasPermission(LotusPluginModels.PERM_MESSAGE_MENU)) continue;
            long t0 = System.nanoTime();
            synchronized (inst.executionLock) {
                SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
                try {
                    Scriptable msgObj = buildMessageJsObject(cx, inst.scope, account, msg);
                    Object ret = callPluginFunctionLocked(cx, inst, "onMessageMenu", new Object[]{msgObj});
                    inst.record.consecutiveErrors = 0;
                    appendMenuItems(inst.record.meta, ret, out);
                } catch (Throwable t) {
                    handlePluginError(inst, "onMessageMenu", t);
                } finally {
                    inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                    org.mozilla.javascript.Context.exit();
                }
            }
        }
        // Also append exteraGram-style dynamic MESSAGE_ACTION_MENU items registered via add_menu_item()
        List<DynamicMenuItem> dynItems = getDynamicMenuItems(LotusPluginModels.MENU_MESSAGE);
        for (int i = 0; i < dynItems.size(); i++) {
            DynamicMenuItem di = dynItems.get(i);
            out.add(new MenuActionItem(di.pluginId, DYN_MENU_ACTION_PREFIX + di.callbackId, di.text, di.iconName));
        }
        return out;
    }

    private static void appendMenuItems(PluginMeta meta, @Nullable Object ret, List<MenuActionItem> out) {
        if (ret == null || ret == org.mozilla.javascript.Context.getUndefinedValue()) return;
        if (ret instanceof NativeArray) {
            NativeArray arr = (NativeArray) ret;
            for (int i = 0; i < arr.getLength(); i++) {
                appendSingleMenuItem(meta, arr.get(i, arr), out);
            }
        } else if (ret instanceof Scriptable) {
            appendSingleMenuItem(meta, ret, out);
        }
    }

    private static void appendSingleMenuItem(PluginMeta meta, @Nullable Object item, List<MenuActionItem> out) {
        if (!(item instanceof Scriptable)) return;
        Scriptable obj = (Scriptable) item;
        String title = optString(obj, "title", null);
        if (TextUtils.isEmpty(title)) return;
        String actionId = optString(obj, "id", "default");
        String icon = optString(obj, "icon", meta.icon);
        out.add(new MenuActionItem(meta.id, actionId, title, icon));
    }

    public void invokeMessageMenuAction(int account, @NonNull MenuActionItem item, @Nullable MessageObject msg) {
        if (msg == null || msg.messageOwner == null) return;
        LoadedInstance inst = loadedInstances.get(item.pluginId);
        if (inst == null || !inst.record.enabled || !inst.record.loaded) return;
        long t0 = System.nanoTime();
        synchronized (inst.executionLock) {
            SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
            try {
                Scriptable msgObj = buildMessageJsObject(cx, inst.scope, account, msg);
                if (item.actionId.startsWith(DYN_MENU_ACTION_PREFIX)) {
                    String cbId = item.actionId.substring(DYN_MENU_ACTION_PREFIX.length());
                    ScriptableObject.putProperty(msgObj, "dialog_id", (double) msg.getDialogId());
                    ScriptableObject.putProperty(msgObj, "message_id", msg.getId());
                    ScriptableObject.putProperty(msgObj, "sender_id", (double) msg.getFromChatId());
                    ScriptableObject.putProperty(msgObj, "is_outgoing", msg.isOutOwner());
                    invokeScopeCallbackLocked(cx, inst, cbId, msgObj);
                } else if (hasFunction(inst.pluginObj, "onMessageMenuClick")) {
                    callPluginFunctionLocked(cx, inst, "onMessageMenuClick", new Object[]{item.actionId, msgObj});
                }
                inst.record.consecutiveErrors = 0;
            } catch (Throwable t) {
                handlePluginError(inst, "onMessageMenuClick", t);
            } finally {
                inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                org.mozilla.javascript.Context.exit();
            }
        }
    }

    public void invokeSettingsButtonAction(@NonNull String pluginId, @NonNull String actionName) {
        LoadedInstance inst = loadedInstances.get(pluginId);
        if (inst == null || !inst.record.enabled || !inst.record.loaded) return;
        long t0 = System.nanoTime();
        synchronized (inst.executionLock) {
            SandboxedContext cx = enterContext(HOOK_TIMEOUT_UI_MS);
            try {
                if (actionName.startsWith("__cb_")) {
                    invokeScopeCallbackLocked(cx, inst, actionName, null);
                } else if (hasFunction(inst.pluginObj, "onSettingsAction")) {
                    callPluginFunctionLocked(cx, inst, "onSettingsAction", new Object[]{actionName});
                } else if (hasFunction(inst.pluginObj, actionName)) {
                    callPluginFunctionLocked(cx, inst, actionName, new Object[0]);
                }
                inst.record.consecutiveErrors = 0;
            } catch (Throwable t) {
                handlePluginError(inst, "onSettingsAction:" + actionName, t);
            } finally {
                inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                org.mozilla.javascript.Context.exit();
            }
        }
    }

    /**
     * Dispatches incoming messages asynchronously on the dedicated plugin background queue.
     */
    public void dispatchReceiveMessage(int account, @Nullable MessageObject msg) {
        if (msg == null || msg.messageOwner == null || !hasReceiveHooks()) {
            return;
        }
        final int msgId = msg.getId();
        final long dialogId = msg.getDialogId();
        final long senderId = msg.getFromChatId();
        final int date = msg.messageOwner.date;
        final boolean out = msg.isOutOwner();
        final String text = msg.messageText != null ? msg.messageText.toString()
                : (msg.caption != null ? msg.caption.toString() : "");

        pluginQueue.postRunnable(() -> {
            for (LoadedInstance inst : loadedInstances.values()) {
                if (!inst.record.enabled || !inst.record.loaded || !inst.record.hasOnReceiveMessage) continue;
                if (!inst.record.meta.hasPermission(LotusPluginModels.PERM_READ_MESSAGES)) continue;
                long t0 = System.nanoTime();
                synchronized (inst.executionLock) {
                    SandboxedContext cx = enterContext(HOOK_TIMEOUT_BG_MS);
                    try {
                        Scriptable arg = cx.newObject(inst.scope);
                        ScriptableObject.putProperty(arg, "account", account);
                        ScriptableObject.putProperty(arg, "id", msgId);
                        ScriptableObject.putProperty(arg, "dialogId", (double) dialogId);
                        ScriptableObject.putProperty(arg, "dialog_id", (double) dialogId);
                        ScriptableObject.putProperty(arg, "senderId", (double) senderId);
                        ScriptableObject.putProperty(arg, "sender_id", (double) senderId);
                        ScriptableObject.putProperty(arg, "date", date);
                        ScriptableObject.putProperty(arg, "isOut", out);
                        ScriptableObject.putProperty(arg, "text", text);
                        callPluginFunctionLocked(cx, inst, "onReceiveMessage", new Object[]{arg});
                        inst.record.consecutiveErrors = 0;
                    } catch (Throwable t) {
                        handlePluginError(inst, "onReceiveMessage", t);
                    } finally {
                        inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                        org.mozilla.javascript.Context.exit();
                    }
                }
            }
        });
    }

    int schedulePluginTimer(@NonNull String pluginId, @NonNull String callbackId, long delayMs, boolean repeat) {
        if (TextUtils.isEmpty(callbackId)) return 0;
        ConcurrentHashMap<Integer, Runnable> map = timersByPlugin.computeIfAbsent(pluginId, k -> new ConcurrentHashMap<>());
        if (map.size() >= MAX_TIMERS_PER_PLUGIN) {
            throw new IllegalStateException("Max active timers (" + MAX_TIMERS_PER_PLUGIN + ") exceeded");
        }
        final long clampedDelay = repeat
                ? Math.max(MIN_INTERVAL_MS, Math.min(delayMs, MAX_TIMER_DELAY_MS))
                : Math.max(0L, Math.min(delayMs, MAX_TIMER_DELAY_MS));
        final int timerId = timerSeq.getAndIncrement();
        final Runnable[] ref = new Runnable[1];
        ref[0] = () -> {
            LoadedInstance inst = loadedInstances.get(pluginId);
            if (inst == null || !inst.record.enabled || !inst.record.loaded) {
                map.remove(timerId);
                return;
            }
            if (!repeat) {
                map.remove(timerId);
            }
            invokePluginCallbackAsync(pluginId, callbackId, timerId);
            if (repeat && map.containsKey(timerId)) {
                pluginQueue.postRunnable(ref[0], clampedDelay);
            }
        };
        map.put(timerId, ref[0]);
        pluginQueue.postRunnable(ref[0], clampedDelay);
        return timerId;
    }

    void cancelPluginTimer(@NonNull String pluginId, int timerId) {
        ConcurrentHashMap<Integer, Runnable> map = timersByPlugin.get(pluginId);
        if (map != null) {
            Runnable r = map.remove(timerId);
            if (r != null) {
                pluginQueue.cancelRunnable(r);
            }
        }
    }

    private void cancelAllTimersForPlugin(@NonNull String pluginId) {
        ConcurrentHashMap<Integer, Runnable> map = timersByPlugin.remove(pluginId);
        if (map != null) {
            for (Runnable r : map.values()) {
                pluginQueue.cancelRunnable(r);
            }
            map.clear();
        }
    }

    void subscribePluginEvent(@NonNull String pluginId, @NonNull String eventName, @NonNull String callbackId) {
        if (TextUtils.isEmpty(eventName) || TextUtils.isEmpty(callbackId)) return;
        List<EventSub> list = eventSubsByPlugin.computeIfAbsent(pluginId, k -> Collections.synchronizedList(new ArrayList<>()));
        list.add(new EventSub(eventName.trim(), callbackId));
    }

    void unsubscribePluginEvent(@NonNull String pluginId, @NonNull String eventName) {
        List<EventSub> list = eventSubsByPlugin.get(pluginId);
        if (list == null) return;
        String target = eventName.trim();
        synchronized (list) {
            for (int i = list.size() - 1; i >= 0; i--) {
                if (target.isEmpty() || target.equals(list.get(i).eventName)) {
                    list.remove(i);
                }
            }
        }
    }

    void emitPluginEvent(@NonNull String fromPluginId, @NonNull String eventName, @NonNull String payloadJson) {
        if (TextUtils.isEmpty(eventName)) return;
        final String ev = eventName.trim();
        pluginQueue.postRunnable(() -> {
            for (Map.Entry<String, List<EventSub>> entry : eventSubsByPlugin.entrySet()) {
                String targetPluginId = entry.getKey();
                LoadedInstance inst = loadedInstances.get(targetPluginId);
                if (inst == null || !inst.record.enabled || !inst.record.loaded) continue;
                List<EventSub> subs = entry.getValue();
                if (subs == null) continue;
                ArrayList<String> matchingCbs = new ArrayList<>();
                synchronized (subs) {
                    for (int i = 0; i < subs.size(); i++) {
                        if (ev.equals(subs.get(i).eventName)) {
                            matchingCbs.add(subs.get(i).callbackId);
                        }
                    }
                }
                if (matchingCbs.isEmpty()) continue;
                long t0 = System.nanoTime();
                synchronized (inst.executionLock) {
                    SandboxedContext cx = enterContext(HOOK_TIMEOUT_BG_MS);
                    try {
                        Scriptable env = cx.newObject(inst.scope);
                        ScriptableObject.putProperty(env, "event", ev);
                        ScriptableObject.putProperty(env, "from", fromPluginId);
                        Object parsedData = payloadJson;
                        try {
                            Object jsonObj = ScriptableObject.getProperty(inst.scope, "JSON");
                            if (jsonObj instanceof Scriptable) {
                                Object parseFn = ScriptableObject.getProperty((Scriptable) jsonObj, "parse");
                                if (parseFn instanceof Function) {
                                    parsedData = ((Function) parseFn).call(cx, inst.scope, (Scriptable) jsonObj, new Object[]{payloadJson});
                                }
                            }
                        } catch (Throwable ignore) {
                        }
                        ScriptableObject.putProperty(env, "data", parsedData);
                        for (int i = 0; i < matchingCbs.size(); i++) {
                            invokeScopeCallbackLocked(cx, inst, matchingCbs.get(i), env);
                        }
                        inst.record.consecutiveErrors = 0;
                    } catch (Throwable t) {
                        handlePluginError(inst, "event:" + ev, t);
                    } finally {
                        inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                        org.mozilla.javascript.Context.exit();
                    }
                }
            }
        });
    }

    private void invokePluginCallbackAsync(@NonNull String pluginId, @NonNull String callbackId, @Nullable Object payload) {
        pluginQueue.postRunnable(() -> {
            LoadedInstance inst = loadedInstances.get(pluginId);
            if (inst == null || !inst.record.enabled || !inst.record.loaded) return;
            long t0 = System.nanoTime();
            synchronized (inst.executionLock) {
                SandboxedContext cx = enterContext(HOOK_TIMEOUT_BG_MS);
                try {
                    invokeScopeCallbackLocked(cx, inst, callbackId, payload);
                    inst.record.consecutiveErrors = 0;
                } catch (Throwable t) {
                    handlePluginError(inst, "timer:" + callbackId, t);
                } finally {
                    inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                    org.mozilla.javascript.Context.exit();
                }
            }
        });
    }

    void invokeAsyncCallback(@NonNull String pluginId, @NonNull String methodName, int statusCode, @NonNull String body, @NonNull String error) {
        pluginQueue.postRunnable(() -> {
            LoadedInstance inst = loadedInstances.get(pluginId);
            if (inst == null || !inst.record.enabled || !inst.record.loaded) return;
            long t0 = System.nanoTime();
            synchronized (inst.executionLock) {
                SandboxedContext cx = enterContext(HOOK_TIMEOUT_BG_MS);
                try {
                    Scriptable resp = cx.newObject(inst.scope);
                    ScriptableObject.putProperty(resp, "status", statusCode);
                    ScriptableObject.putProperty(resp, "ok", statusCode >= 200 && statusCode < 300 && TextUtils.isEmpty(error));
                    ScriptableObject.putProperty(resp, "body", body);
                    ScriptableObject.putProperty(resp, "error", error);
                    if (methodName.startsWith("__cb_")) {
                        invokeScopeCallbackLocked(cx, inst, methodName, resp);
                    } else if (hasFunction(inst.pluginObj, methodName)) {
                        callPluginFunctionLocked(cx, inst, methodName, new Object[]{resp});
                    }
                    inst.record.consecutiveErrors = 0;
                } catch (Throwable t) {
                    handlePluginError(inst, methodName, t);
                } finally {
                    inst.record.recordCallMicros((System.nanoTime() - t0) / 1000L);
                    org.mozilla.javascript.Context.exit();
                }
            }
        });
    }

    // --- Settings DSL Parsing ---

    private List<SettingSpec> extractSettingsSpecs(SandboxedContext cx, Scriptable scope, Scriptable pluginObj) {
        if (!hasFunction(pluginObj, "settings")) {
            return Collections.emptyList();
        }
        try {
            Object fn = ScriptableObject.getProperty(pluginObj, "settings");
            Object res = ((Function) fn).call(cx, scope, pluginObj, new Object[0]);
            if (!(res instanceof NativeArray)) {
                return Collections.emptyList();
            }
            NativeArray arr = (NativeArray) res;
            ArrayList<SettingSpec> specs = new ArrayList<>((int) arr.getLength());
            for (int i = 0; i < arr.getLength(); i++) {
                Object el = arr.get(i, arr);
                if (!(el instanceof Scriptable)) continue;
                Scriptable o = (Scriptable) el;
                String type = optString(o, "type", "text").toLowerCase(Locale.US);
                String key = optString(o, "key", "");
                String title = optString(o, "title", "");
                String subtitle = optString(o, "subtitle", "");
                Object defRaw = ScriptableObject.getProperty(o, "default");
                String defVal = (defRaw == null || defRaw == Scriptable.NOT_FOUND || defRaw == org.mozilla.javascript.Context.getUndefinedValue())
                        ? "" : org.mozilla.javascript.Context.toString(defRaw);
                ArrayList<String> opts = new ArrayList<>();
                Object optsRaw = ScriptableObject.getProperty(o, "options");
                if (optsRaw instanceof NativeArray) {
                    NativeArray oArr = (NativeArray) optsRaw;
                    for (int j = 0; j < oArr.getLength(); j++) {
                        opts.add(org.mozilla.javascript.Context.toString(oArr.get(j, oArr)));
                    }
                }
                int min = optInt(o, "min", 0);
                int max = optInt(o, "max", 100);
                String action = optString(o, "action", key);
                String onChange = optString(o, "onChange", "");
                specs.add(new SettingSpec(type, key, title, subtitle, defVal, opts, min, max, action, onChange));
            }
            return specs;
        } catch (Throwable t) {
            FileLog.e("LotusPluginEngine.extractSettingsSpecs", t);
            return Collections.emptyList();
        }
    }

    public SharedPreferences getPluginSettingsPrefs(@NonNull String pluginId) {
        String safeId = pluginId.replaceAll("[^a-zA-Z0-9_\\-]", "_");
        return ApplicationLoader.applicationContext.getSharedPreferences("lotus_plugin_cfg_" + safeId, Activity.MODE_PRIVATE);
    }

    // --- Helpers ---

    private Scriptable buildMessageJsObject(SandboxedContext cx, Scriptable scope, int account, @NonNull MessageObject msg) {
        TLRPC.Message owner = msg.messageOwner;
        Scriptable o = cx.newObject(scope);
        ScriptableObject.putProperty(o, "account", account);
        ScriptableObject.putProperty(o, "id", msg.getId());
        ScriptableObject.putProperty(o, "dialogId", (double) msg.getDialogId());
        ScriptableObject.putProperty(o, "senderId", (double) msg.getFromChatId());
        ScriptableObject.putProperty(o, "date", owner.date);
        ScriptableObject.putProperty(o, "editDate", owner.edit_date);
        ScriptableObject.putProperty(o, "isOut", msg.isOutOwner());
        ScriptableObject.putProperty(o, "isForwarded", owner.fwd_from != null);
        ScriptableObject.putProperty(o, "isReply", owner.reply_to != null);
        ScriptableObject.putProperty(o, "views", owner.views);
        ScriptableObject.putProperty(o, "forwards", owner.forwards);
        ScriptableObject.putProperty(o, "isChannel", DialogObject.isChatDialog(msg.getDialogId()));
        String text = "";
        if (!TextUtils.isEmpty(owner.message)) {
            text = owner.message;
        } else if (!TextUtils.isEmpty(msg.caption)) {
            text = msg.caption.toString();
        }
        ScriptableObject.putProperty(o, "text", text);
        String mediaType = "text";
        if (owner.media != null && !(owner.media instanceof TLRPC.TL_messageMediaEmpty)) {
            mediaType = owner.media.getClass().getSimpleName().replace("TL_messageMedia", "").toLowerCase(Locale.US);
        }
        ScriptableObject.putProperty(o, "mediaType", mediaType);
        String docName = msg.getDocumentName();
        ScriptableObject.putProperty(o, "fileName", docName != null ? docName : "");
        return o;
    }

    private SandboxedContext enterContext(long timeoutMs) {
        SandboxedContext cx = (SandboxedContext) contextFactory.enterContext();
        cx.limitMs = timeoutMs;
        cx.deadlineMs = android.os.SystemClock.uptimeMillis() + timeoutMs;
        return cx;
    }

    private static boolean hasFunction(Scriptable obj, String name) {
        Object prop = ScriptableObject.getProperty(obj, name);
        return prop instanceof Function;
    }

    private static Object callPluginFunctionLocked(SandboxedContext cx, LoadedInstance inst, String name, Object[] args) {
        Object prop = ScriptableObject.getProperty(inst.pluginObj, name);
        if (prop instanceof Function) {
            // The original guide documents (name, args, context), while bundled plugins take a single object.
            if ("onCommand".equals(name) && args.length == 1 && args[0] instanceof Scriptable) {
                Object arity = ScriptableObject.getProperty((Function) prop, "length");
                if (arity instanceof Number && ((Number) arity).intValue() >= 2) {
                    Scriptable command = (Scriptable) args[0];
                    args = new Object[]{ScriptableObject.getProperty(command, "name"),
                            ScriptableObject.getProperty(command, "args"), command};
                }
            }
            Object value = ((Function) prop).call(cx, inst.scope, inst.pluginObj, args);
            cx.processMicrotasks();
            return value;
        }
        return org.mozilla.javascript.Context.getUndefinedValue();
    }

    private void handlePluginError(LoadedInstance inst, String hookName, Throwable t) {
        String err = formatError(t, inst.record);
        inst.record.lastError = hookName + ": " + err;
        inst.record.addLog("ERROR", hookName + " -> " + err);
        inst.record.consecutiveErrors++;
        FileLog.e("LotusPluginEngine[" + inst.record.meta.id + "." + hookName + "]", t);

        if (t instanceof PluginTimeoutError || inst.record.consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
            inst.record.autoDisabledByCrash = true;
            inst.record.enabled = false;
            statePrefs.edit().putBoolean(KEY_ENABLED_PREFIX + inst.record.meta.id, false).apply();
            dynamicMenusByPlugin.remove(inst.record.meta.id);
            loadedInstances.remove(inst.record.meta.id, inst);
            if (inst.guest != null) inst.guest.close();
            cancelAllTimersForPlugin(inst.record.meta.id);
            eventSubsByPlugin.remove(inst.record.meta.id);
            removeAllMethodHooksForPlugin(inst.record.meta.id);
            inst.record.loaded = false;
            inst.record.hasOnCommand = false;
            inst.record.hasOnSendMessage = false;
            inst.record.hasOnReceiveMessage = false;
            inst.record.hasOnMessageMenu = false;
            recomputeHookFlags();
            inst.record.addLog("WARN", "Crash-Guard: plugin auto-disabled to keep LotusGram stable");
            notifyUpdated();
            inst.sdk.error("Lotus Crash-Guard: «" + inst.record.meta.name + "» отключён (" + err + ")");
        }
    }

    private static String formatError(Throwable t, PluginRecord record) {
        if (t instanceof org.mozilla.javascript.RhinoException && !record.pythonLines.isEmpty()) {
            org.mozilla.javascript.RhinoException error = (org.mozilla.javascript.RhinoException)t;
            int line = error.lineNumber();
            for (org.mozilla.javascript.ScriptStackElement frame : error.getScriptStack()) {
                if (frame.fileName != null && frame.fileName.endsWith(".plugin") &&
                        record.pythonLines.floorKey(frame.lineNumber) != null) {
                    line = frame.lineNumber;
                    break;
                }
            }
            java.util.Map.Entry<Integer, Integer> entry = record.pythonLines.floorEntry(line);
            if (entry != null) return "Python line " + entry.getValue() + " — " + formatError(t);
        }
        return formatError(t);
    }

    private static String formatError(Throwable t) {
        if (t == null) return "Unknown error";
        if (t instanceof org.mozilla.javascript.RhinoException) {
            org.mozilla.javascript.RhinoException error = (org.mozilla.javascript.RhinoException)t;
            return error.details() + " (" + error.sourceName() + ":" + error.lineNumber() + ") " + error.getScriptStackTrace();
        }
        String msg = t.getMessage();
        return TextUtils.isEmpty(msg) ? t.getClass().getSimpleName() : msg;
    }

    @Nullable
    private static String optString(Scriptable obj, String key, @Nullable String def) {
        Object v = ScriptableObject.getProperty(obj, key);
        if (v == null || v == Scriptable.NOT_FOUND || v == org.mozilla.javascript.Context.getUndefinedValue()) {
            return def;
        }
        return org.mozilla.javascript.Context.toString(v);
    }

    private static int optInt(Scriptable obj, String key, int def) {
        Object v = ScriptableObject.getProperty(obj, key);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        return def;
    }

    private static void notifyUpdated() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusPluginsUpdated)
        );
    }

    @Nullable
    public static String readFileUtf8(@Nullable File file) {
        if (file == null || !file.isFile() || file.length() <= 0 || file.length() > 512 * 1024) {
            return null;
        }
        try (FileInputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            FileLog.e("LotusPluginEngine.readFileUtf8", t);
            return null;
        }
    }

    private static void writeFileAtomic(@NonNull File target, @NonNull String content) throws Exception {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp");
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(bytes);
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
