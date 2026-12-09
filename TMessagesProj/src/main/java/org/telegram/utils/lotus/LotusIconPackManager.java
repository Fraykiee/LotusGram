package org.telegram.utils.lotus;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorFilter;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Environment;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.SparseIntArray;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.utils.settings.SharedSettings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Telegram UI Icon Pack manager for LotusGram.
 * Supports built-in curated icon styles (Default, Solar, Minimal Mono, Neon, Winter Frost)
 * as well as custom user icon packs (.zip / .lotusicons) dropped into the iconpacks folder.
 */
public final class LotusIconPackManager {

    public static final String PACK_DEFAULT = "default";
    public static final String PACK_SOLAR = "solar";
    public static final String PACK_MINIMAL = "minimal_mono";
    public static final String PACK_FILLED = "soft_filled";
    // Legacy IDs kept for safe migration of existing preferences
    public static final String PACK_NEON = "neon_cyber";
    public static final String PACK_WINTER = "winter_frost";

    private static volatile SparseIntArray solarVectorMap;
    private static volatile SparseIntArray minimalVectorMap;
    private static volatile SparseIntArray filledVectorMap;

    public static final class IconPackInfo {
        @NonNull public final String id;
        @NonNull public final String name;
        @NonNull public final String author;
        @NonNull public final String version;
        @NonNull public final String description;
        public final int accentColor;
        public final int tintColor; // 0 = no forced tint
        public final boolean builtIn;
        @Nullable public final File archiveFile;

        public IconPackInfo(
                @NonNull String id,
                @NonNull String name,
                @NonNull String author,
                @NonNull String version,
                @NonNull String description,
                int accentColor,
                int tintColor,
                boolean builtIn,
                @Nullable File archiveFile
        ) {
            this.id = id;
            this.name = name;
            this.author = author;
            this.version = version;
            this.description = description;
            this.accentColor = accentColor;
            this.tintColor = tintColor;
            this.builtIn = builtIn;
            this.archiveFile = archiveFile;
        }
    }

    private static volatile LotusIconPackManager instance;
    private static volatile Boolean cachedIsDefaultPack;

    private final LruCache<String, Bitmap> customBitmapCache = new LruCache<>(128);
    private final LruCache<String, Bitmap> styledBitmapCache = new LruCache<>(256);
    private final List<IconPackInfo> cachedPacks = new ArrayList<>();
    private final ConcurrentHashMap<Integer, String> resNameCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Boolean> iconTargetCache = new ConcurrentHashMap<>();
    private volatile boolean scanned = false;
    private volatile IconPackInfo activePackCached;
    private volatile String activePackIdCached;
    private volatile Set<String> activeArchiveEntries = Collections.emptySet();
    private volatile HashMap<String, String> activeArchiveEntryPaths = new HashMap<>();

    private LotusIconPackManager() {
    }

    public static LotusIconPackManager getInstance() {
        if (instance == null) {
            synchronized (LotusIconPackManager.class) {
                if (instance == null) {
                    instance = new LotusIconPackManager();
                }
            }
        }
        return instance;
    }

    public static boolean isDefaultPackFast() {
        Boolean cached = cachedIsDefaultPack;
        if (cached != null) {
            return cached;
        }
        if (ApplicationLoader.applicationContext == null) {
            return true;
        }
        try {
            String id = SharedSettings.lotusIconPack.get();
            boolean isDef = TextUtils.isEmpty(id) || PACK_DEFAULT.equals(id);
            cachedIsDefaultPack = isDef;
            return isDef;
        } catch (Throwable ignore) {
            return true;
        }
    }

    @NonNull
    public String getActivePackId() {
        String id = SharedSettings.lotusIconPack.get();
        return TextUtils.isEmpty(id) ? PACK_DEFAULT : id;
    }

    public void refreshActiveCache() {
        cachedIsDefaultPack = null;
        activePackCached = null;
        activePackIdCached = null;
        activeArchiveEntries = Collections.emptySet();
        activeArchiveEntryPaths = new HashMap<>();
        customBitmapCache.evictAll();
        styledBitmapCache.evictAll();
        getActivePack();
    }

    public void trimMemory() {
        customBitmapCache.evictAll();
        styledBitmapCache.evictAll();
    }

    public void setActivePackId(@NonNull String packId) {
        SharedSettings.lotusIconPack.set(packId);
        refreshActiveCache();
        try {
            if (ApplicationLoader.applicationContext != null) {
                org.telegram.ui.ActionBar.Theme.reloadAllResources(ApplicationLoader.applicationContext);
            }
        } catch (Throwable ignore) {
        }
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
    }

    public int getActiveTintColor() {
        if (isDefaultPackFast()) {
            return 0;
        }
        return getActivePack().tintColor;
    }

    public int resolveTintColor(int fallbackTint) {
        int activeTint = getActiveTintColor();
        return activeTint != 0 ? activeTint : fallbackTint;
    }

    public boolean hasCustomArchiveIcon(@NonNull Context context, @DrawableRes int resId) {
        if (resId == 0 || isDefaultPackFast()) {
            return false;
        }
        IconPackInfo active = getActivePack();
        if (active.builtIn || active.archiveFile == null || activeArchiveEntries.isEmpty()) {
            return false;
        }
        String resName = getResourceNameCached(context.getResources(), resId);
        return resName != null && activeArchiveEntries.contains(resName);
    }

    @Nullable
    private String getResourceNameCached(@NonNull Resources res, int resId) {
        String cached = resNameCache.get(resId);
        if (cached != null) {
            return cached.isEmpty() ? null : cached;
        }
        try {
            String name = res.getResourceEntryName(resId);
            resNameCache.put(resId, name != null ? name : "");
            return name;
        } catch (Throwable ignore) {
            resNameCache.put(resId, "");
            return null;
        }
    }

    private boolean isIconPackTarget(@NonNull Resources res, int resId) {
        Boolean cached = iconTargetCache.get(resId);
        if (cached != null) {
            return cached;
        }
        String name = getResourceNameCached(res, resId);
        boolean ok = isIconPackTargetName(name);
        iconTargetCache.put(resId, ok);
        return ok;
    }

    private static boolean isIconPackTargetName(@Nullable String name) {
        if (TextUtils.isEmpty(name)) return false;
        if (name.startsWith("ip_") || name.startsWith("ic_lotus_")
                || name.startsWith("ic_launcher") || name.startsWith("tg_splash")
                || name.contains("logo") || name.contains("bg_") || name.contains("_bg")
                || name.contains("bubble") || name.contains("shadow") || name.contains("gradient")
                || name.contains("avatar") || name.contains("placeholder") || name.contains("thumb")
                || name.contains("badge") || name.contains("emoji") || name.contains("popup_")
                || name.contains("banner") || name.contains("divider") || name.contains("selector")
                || name.contains("ripple") || name.contains("verified_check") || name.contains("bar_")
                || name.contains("card") || name.contains("circle") || name.contains("rect")
                || name.contains("_color") || name.contains("level") || name.contains("widget_preview")) {
            return false;
        }
        return name.startsWith("msg_")
                || name.startsWith("msg2_")
                || name.startsWith("outline_")
                || name.startsWith("input_")
                || name.startsWith("calls_")
                || name.startsWith("profile_")
                || name.startsWith("chats_")
                || name.startsWith("settings_")
                || name.startsWith("smiles_")
                || name.startsWith("player_")
                || name.startsWith("photo_")
                || name.startsWith("formatting_")
                || name.startsWith("ic_ab_")
                || name.startsWith("list_")
                || name.startsWith("menu_")
                || name.startsWith("media_")
                || name.startsWith("tabs_")
                || name.startsWith("attach_")
                || name.startsWith("filled_")
                || name.startsWith("dialog_")
                || name.startsWith("mini_")
                || name.startsWith("send_")
                || name.startsWith("header_")
                || name.startsWith("ab_")
                || name.startsWith("ic_send")
                || name.startsWith("ic_smile")
                || name.startsWith("ic_call")
                || name.startsWith("ic_chat");
    }

    @DrawableRes
    public int resolveTabAnimationDrawable(@Nullable String tabName) {
        if (TextUtils.isEmpty(tabName) || isDefaultPackFast()) {
            return 0;
        }
        String activeId = getActivePackId();
        int style = 0; // 1 = solar, 2 = min, 3 = fill
        if (PACK_SOLAR.equals(activeId) || PACK_WINTER.equals(activeId)) {
            style = 1;
        } else if (PACK_MINIMAL.equals(activeId)) {
            style = 2;
        } else if (PACK_FILLED.equals(activeId) || PACK_NEON.equals(activeId)) {
            style = 3;
        } else {
            return 0;
        }
        switch (tabName) {
            case "CHATS":
                return style == 1 ? R.drawable.ip_solar_tab_chats : (style == 2 ? R.drawable.ip_min_tab_chats : R.drawable.ip_fill_tab_chats);
            case "NEWS":
            case "ARTICLE":
                return style == 1 ? R.drawable.ip_solar_tab_news : (style == 2 ? R.drawable.ip_min_tab_news : R.drawable.ip_fill_tab_news);
            case "CONTACTS":
                return style == 1 ? R.drawable.ip_solar_msg_contacts : (style == 2 ? R.drawable.ip_min_msg_contacts : R.drawable.ip_fill_msg_contacts);
            case "SETTINGS":
                return style == 1 ? R.drawable.ip_solar_msg_settings : (style == 2 ? R.drawable.ip_min_msg_settings : R.drawable.ip_fill_msg_settings);
            case "CALLS":
                return style == 1 ? R.drawable.ip_solar_msg_calls : (style == 2 ? R.drawable.ip_min_msg_calls : R.drawable.ip_fill_msg_calls);
            case "GALLERY":
                return style == 1 ? R.drawable.ip_solar_msg_gallery : (style == 2 ? R.drawable.ip_min_msg_gallery : R.drawable.ip_fill_msg_gallery);
            case "FILES":
                return style == 1 ? R.drawable.ip_solar_tab_files : (style == 2 ? R.drawable.ip_min_tab_files : R.drawable.ip_fill_tab_files);
            case "LOCATION":
                return style == 1 ? R.drawable.ip_solar_tab_location : (style == 2 ? R.drawable.ip_min_tab_location : R.drawable.ip_fill_tab_location);
            case "MUSIC":
                return style == 1 ? R.drawable.ip_solar_tab_music : (style == 2 ? R.drawable.ip_min_tab_music : R.drawable.ip_fill_tab_music);
            case "POLL":
                return style == 1 ? R.drawable.ip_solar_tab_poll : (style == 2 ? R.drawable.ip_min_tab_poll : R.drawable.ip_fill_tab_poll);
            case "GIFT":
                return style == 1 ? R.drawable.ip_solar_msg_input_gift : (style == 2 ? R.drawable.ip_min_msg_input_gift : R.drawable.ip_fill_msg_input_gift);
            case "WALLET":
            case "MONETIZATION":
                return style == 1 ? R.drawable.ip_solar_tab_wallet : (style == 2 ? R.drawable.ip_min_tab_wallet : R.drawable.ip_fill_tab_wallet);
            case "STICKER":
                return style == 1 ? R.drawable.ip_solar_msg_sticker : (style == 2 ? R.drawable.ip_min_msg_sticker : R.drawable.ip_fill_msg_sticker);
            case "EMOJI":
            case "SYMBOLS":
                return style == 1 ? R.drawable.ip_solar_input_smile : (style == 2 ? R.drawable.ip_min_input_smile : R.drawable.ip_fill_input_smile);
            case "CHECKLIST":
                return style == 1 ? R.drawable.ip_solar_tab_checklist : (style == 2 ? R.drawable.ip_min_tab_checklist : R.drawable.ip_fill_tab_checklist);
            case "COLORS":
                return style == 1 ? R.drawable.ip_solar_msg_palette : (style == 2 ? R.drawable.ip_min_msg_palette : R.drawable.ip_fill_msg_palette);
            case "REPLIES":
                return style == 1 ? R.drawable.ip_solar_msg_reply : (style == 2 ? R.drawable.ip_min_msg_reply : R.drawable.ip_fill_msg_reply);
            case "LINK":
                return style == 1 ? R.drawable.ip_solar_msg_link2 : (style == 2 ? R.drawable.ip_min_msg_link2 : R.drawable.ip_fill_msg_link2);
            case "BOOSTS":
            case "MODELS":
                return style == 1 ? R.drawable.ip_solar_settings_premium : (style == 2 ? R.drawable.ip_min_settings_premium : R.drawable.ip_fill_settings_premium);
            case "STORIES_SAVED":
                return style == 1 ? R.drawable.ip_solar_msg_saved : (style == 2 ? R.drawable.ip_min_msg_saved : R.drawable.ip_fill_msg_saved);
            case "STORIES_ARCHIVE":
                return style == 1 ? R.drawable.ip_solar_msg_archive : (style == 2 ? R.drawable.ip_min_msg_archive : R.drawable.ip_fill_msg_archive);
            default:
                return 0;
        }
    }

    private void indexCustomArchive(@Nullable File archive) {
        if (archive == null || !archive.exists()) {
            activeArchiveEntries = Collections.emptySet();
            activeArchiveEntryPaths = new HashMap<>();
            return;
        }
        HashSet<String> names = new HashSet<>();
        HashMap<String, String> paths = new HashMap<>();
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.isDirectory()) continue;
                String p = e.getName();
                String lower = p.toLowerCase(Locale.US);
                if (!lower.endsWith(".png") && !lower.endsWith(".webp")) continue;
                String base = p;
                int slash = base.lastIndexOf('/');
                if (slash >= 0) base = base.substring(slash + 1);
                int dot = base.lastIndexOf('.');
                if (dot <= 0) continue;
                String resName = base.substring(0, dot);
                names.add(resName);
                paths.put(resName, p);
            }
        } catch (Throwable t) {
            FileLog.e("LotusIconPackManager.indexCustomArchive", t);
        }
        activeArchiveEntries = names;
        activeArchiveEntryPaths = paths;
    }

    @Nullable
    public File getIconPacksDir() {
        try {
            File ext = ApplicationLoader.applicationContext.getExternalFilesDir("iconpacks");
            if (ext != null) {
                if (!ext.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    ext.mkdirs();
                }
                File readme = new File(ext, "README.txt");
                if (!readme.exists()) {
                    try (FileOutputStream fos = new FileOutputStream(readme)) {
                        String text = "LotusGram Icon Packs Folder\n"
                                + "===========================\n"
                                + "Drop .lotusicons or .zip icon pack archives here.\n"
                                + "Each archive should contain manifest.json and icons/<res_name>.png (or .webp).\n"
                                + "Then open Settings -> LotusGram -> Icon Packs.\n";
                        fos.write(text.getBytes(StandardCharsets.UTF_8));
                    }
                }
                return ext;
            }
        } catch (Throwable t) {
            FileLog.e("LotusIconPackManager.getIconPacksDir", t);
        }
        return null;
    }

    @NonNull
    public String getIconPacksDirDisplayPath() {
        File dir = getIconPacksDir();
        if (dir != null) {
            String path = dir.getAbsolutePath();
            int idx = path.indexOf("/Android/");
            if (idx >= 0) {
                return path.substring(idx + 1) + "/";
            }
            return path;
        }
        return "Android/data/" + ApplicationLoader.getApplicationId() + "/files/iconpacks/";
    }

    @NonNull
    public synchronized List<IconPackInfo> getAllPacks(boolean forceRescan) {
        if (!scanned || forceRescan) {
            rescanLocked();
            scanned = true;
        }
        return Collections.unmodifiableList(new ArrayList<>(cachedPacks));
    }

    @NonNull
    public IconPackInfo getActivePack() {
        String activeId = getActivePackId();
        IconPackInfo cached = activePackCached;
        if (cached != null && activeId.equals(activePackIdCached)) {
            return cached;
        }
        List<IconPackInfo> all = getAllPacks(false);
        IconPackInfo found = all.get(0);
        for (int i = 0; i < all.size(); i++) {
            if (activeId.equals(all.get(i).id)) {
                found = all.get(i);
                break;
            }
        }
        activePackCached = found;
        activePackIdCached = activeId;
        if (!found.builtIn && found.archiveFile != null) {
            indexCustomArchive(found.archiveFile);
        } else {
            activeArchiveEntries = Collections.emptySet();
            activeArchiveEntryPaths = new HashMap<>();
        }
        return found;
    }

    private void rescanLocked() {
        cachedPacks.clear();
        cachedPacks.add(new IconPackInfo(
                PACK_DEFAULT, "Telegram Default", "Telegram", "13.4.4",
                "Оригинальные иконки Telegram без изменений",
                0xFF2AABEE, 0, true, null));
        cachedPacks.add(new IconPackInfo(
                PACK_SOLAR, "Solar Rounded", "LotusGram", "3.0",
                "Перерисованные скруглённые иконки с мягким duotone-эффектом",
                0xFFF59E0B, 0, true, null));
        cachedPacks.add(new IconPackInfo(
                PACK_MINIMAL, "Minimal Thin", "LotusGram", "3.0",
                "Перерисованные ультратонкие минималистичные иконки",
                0xFF8A96A6, 0, true, null));
        cachedPacks.add(new IconPackInfo(
                PACK_FILLED, "Soft Filled", "LotusGram", "3.0",
                "Перерисованные сплошные иконки в стиле SF Symbols / Material You",
                0xFF5D7DF5, 0, true, null));

        ArrayList<File> dirs = new ArrayList<>();
        File primary = getIconPacksDir();
        if (primary != null && primary.isDirectory()) {
            dirs.add(primary);
        }
        try {
            File docs = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "LotusGram/IconPacks");
            if (docs.isDirectory() && docs.canRead()) {
                dirs.add(docs);
            }
        } catch (Throwable ignore) {
        }

        for (File dir : dirs) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (f == null || !f.isFile()) continue;
                String lower = f.getName().toLowerCase(Locale.US);
                if (!lower.endsWith(".zip") && !lower.endsWith(".lotusicons")) {
                    continue;
                }
                IconPackInfo custom = parseCustomPackArchive(f);
                if (custom != null) {
                    cachedPacks.add(custom);
                }
            }
        }
    }

    @Nullable
    private IconPackInfo parseCustomPackArchive(@NonNull File file) {
        try (ZipFile zip = new ZipFile(file)) {
            String fallbackId = "custom_" + file.getName().replaceAll("[^a-zA-Z0-9_\\-]", "_").toLowerCase(Locale.US);
            String id = fallbackId;
            String name = file.getName().replaceAll("\\.(zip|lotusicons)$", "");
            String author = "Community";
            String version = "1.0";
            String desc = "Пользовательский иконпак (" + file.getName() + ")";
            int accent = 0xFF5D7DF5;
            int tint = 0;

            ZipEntry manifest = zip.getEntry("manifest.json");
            if (manifest != null) {
                String jsonStr = readZipEntryUtf8(zip, manifest);
                if (!TextUtils.isEmpty(jsonStr)) {
                    JSONObject obj = new JSONObject(jsonStr);
                    if (!TextUtils.isEmpty(obj.optString("id"))) {
                        id = obj.optString("id").replaceAll("[^a-zA-Z0-9_\\-]", "_").toLowerCase(Locale.US);
                    }
                    if (!TextUtils.isEmpty(obj.optString("name"))) name = obj.optString("name");
                    if (!TextUtils.isEmpty(obj.optString("author"))) author = obj.optString("author");
                    if (!TextUtils.isEmpty(obj.optString("version"))) version = obj.optString("version");
                    if (!TextUtils.isEmpty(obj.optString("description"))) desc = obj.optString("description");
                    String colorStr = obj.optString("accentColor", "");
                    if (!TextUtils.isEmpty(colorStr)) {
                        try {
                            accent = android.graphics.Color.parseColor(colorStr.startsWith("#") ? colorStr : "#" + colorStr);
                        } catch (Throwable ignore) {
                        }
                    }
                    String tintStr = obj.optString("tintColor", "");
                    if (!TextUtils.isEmpty(tintStr)) {
                        try {
                            tint = android.graphics.Color.parseColor(tintStr.startsWith("#") ? tintStr : "#" + tintStr);
                        } catch (Throwable ignore) {
                        }
                    }
                }
            }
            return new IconPackInfo(id, name, author, version, desc, accent, tint, false, file);
        } catch (Throwable t) {
            FileLog.e("LotusIconPackManager.parseCustomPackArchive[" + file.getName() + "]", t);
            return null;
        }
    }

    /**
     * Resolves a Telegram drawable resource through the active LotusGram icon pack.
     * For custom .lotusicons/.zip packs, checks icons/<resName>.png or .webp inside the archive.
     * For built-in style packs, applies curated color filters where appropriate.
     */
    @Nullable
    public Drawable getDrawable(@NonNull Context context, @DrawableRes int resId) {
        IconPackInfo active = getActivePack();
        if (PACK_DEFAULT.equals(active.id)) {
            return ContextCompat.getDrawable(context, resId);
        }

        if (!active.builtIn && active.archiveFile != null && active.archiveFile.exists()) {
            try {
                String resName = context.getResources().getResourceEntryName(resId);
                String cacheKey = active.id + ":" + resName;
                Bitmap cached = customBitmapCache.get(cacheKey);
                if (cached == null) {
                    cached = loadBitmapFromArchive(active.archiveFile, resName);
                    if (cached != null) {
                        customBitmapCache.put(cacheKey, cached);
                    }
                }
                if (cached != null) {
                    BitmapDrawable bd = new BitmapDrawable(context.getResources(), cached);
                    if (active.tintColor != 0) {
                        bd.setColorFilter(new PorterDuffColorFilter(active.tintColor, PorterDuff.Mode.SRC_IN));
                    }
                    return bd;
                }
            } catch (Throwable ignore) {
            }
        }

        int mappedRes = resolveMappedDrawableId(resId);
        return ContextCompat.getDrawable(context, mappedRes != 0 ? mappedRes : resId);
    }

    @DrawableRes
    public int resolveMappedDrawableId(int resId) {
        if (resId == 0 || isDefaultPackFast()) {
            return 0;
        }
        String activeId = getActivePackId();
        SparseIntArray map;
        if (PACK_SOLAR.equals(activeId) || PACK_WINTER.equals(activeId)) {
            map = getSolarVectorMap();
        } else if (PACK_MINIMAL.equals(activeId)) {
            map = getMinimalVectorMap();
        } else if (PACK_FILLED.equals(activeId) || PACK_NEON.equals(activeId)) {
            map = getFilledVectorMap();
        } else {
            return 0;
        }
        return map.get(resId, 0);
    }

    private static SparseIntArray getSolarVectorMap() {
        SparseIntArray m = solarVectorMap;
        if (m != null) return m;
        m = new SparseIntArray(229);
        m.put(R.drawable.ic_ab_back, R.drawable.ip_solar_ic_ab_back);
        m.put(R.drawable.msg_arrow_back, R.drawable.ip_solar_ic_ab_back);
        m.put(R.drawable.ic_ab_other, R.drawable.ip_solar_ic_ab_other);
        m.put(R.drawable.outline_header_search, R.drawable.ip_solar_outline_header_search);
        m.put(R.drawable.outline_header_lock_24, R.drawable.ip_solar_outline_header_lock_24);
        m.put(R.drawable.outline_header_qr_24, R.drawable.ip_solar_msg_qrcode);
        m.put(R.drawable.msg_arrowright, R.drawable.ip_solar_msg_arrowright);
        m.put(R.drawable.settings_arrow, R.drawable.ip_solar_msg_arrowright);
        m.put(R.drawable.msg_cancel, R.drawable.ip_solar_msg_cancel);
        m.put(R.drawable.ic_close_white, R.drawable.ip_solar_msg_cancel);
        m.put(R.drawable.miniplayer_close, R.drawable.ip_solar_msg_cancel);
        m.put(R.drawable.input_clear, R.drawable.ip_solar_msg_cancel);
        m.put(R.drawable.input_attach, R.drawable.ip_solar_input_attach);
        m.put(R.drawable.msg_input_attach2, R.drawable.ip_solar_input_attach);
        m.put(R.drawable.nav_edit_attach, R.drawable.ip_solar_input_attach);
        m.put(R.drawable.input_mic, R.drawable.ip_solar_input_mic);
        m.put(R.drawable.input_mic_pressed, R.drawable.ip_solar_input_mic);
        m.put(R.drawable.input_dictation, R.drawable.ip_solar_input_mic);
        m.put(R.drawable.msg_voice_unmuted, R.drawable.ip_solar_input_mic);
        m.put(R.drawable.input_video, R.drawable.ip_solar_input_video);
        m.put(R.drawable.input_video_pressed, R.drawable.ip_solar_input_video);
        m.put(R.drawable.input_video_story, R.drawable.ip_solar_input_video);
        m.put(R.drawable.input_smile, R.drawable.ip_solar_input_smile);
        m.put(R.drawable.smiles_tab_smiles, R.drawable.ip_solar_input_smile);
        m.put(R.drawable.input_keyboard, R.drawable.ip_solar_input_keyboard);
        m.put(R.drawable.msg_send, R.drawable.ip_solar_msg_send);
        m.put(R.drawable.send_plane_24, R.drawable.ip_solar_msg_send);
        m.put(R.drawable.send_plane_26, R.drawable.ip_solar_msg_send);
        m.put(R.drawable.send_outline, R.drawable.ip_solar_msg_send);
        m.put(R.drawable.attach_send, R.drawable.ip_solar_msg_send);
        m.put(R.drawable.msg_input_gift, R.drawable.ip_solar_msg_input_gift);
        m.put(R.drawable.input_gift_s, R.drawable.ip_solar_msg_input_gift);
        m.put(R.drawable.menu_gift, R.drawable.ip_solar_msg_input_gift);
        m.put(R.drawable.msg_gift_premium, R.drawable.ip_solar_msg_input_gift);
        m.put(R.drawable.settings_gift, R.drawable.ip_solar_msg_input_gift);
        m.put(R.drawable.input_bot1, R.drawable.ip_solar_input_bot);
        m.put(R.drawable.input_bot2, R.drawable.ip_solar_input_bot);
        m.put(R.drawable.msg_addbot, R.drawable.ip_solar_input_bot);
        m.put(R.drawable.input_schedule, R.drawable.ip_solar_input_schedule);
        m.put(R.drawable.input_calendar1, R.drawable.ip_solar_input_schedule);
        m.put(R.drawable.input_calendar2, R.drawable.ip_solar_input_schedule);
        m.put(R.drawable.msg_calendar2, R.drawable.ip_solar_input_schedule);
        m.put(R.drawable.input_done, R.drawable.ip_solar_input_done);
        m.put(R.drawable.input_notify_on, R.drawable.ip_solar_msg_notifications);
        m.put(R.drawable.input_notify_off, R.drawable.ip_solar_msg_mute);
        m.put(R.drawable.input_reply, R.drawable.ip_solar_msg_reply);
        m.put(R.drawable.input_forward, R.drawable.ip_solar_msg_forward);
        m.put(R.drawable.input_ai, R.drawable.ip_solar_msg_photoeditor);
        m.put(R.drawable.msg_sticker, R.drawable.ip_solar_msg_sticker);
        m.put(R.drawable.msg2_sticker, R.drawable.ip_solar_msg_sticker);
        m.put(R.drawable.msg2_archived_stickers, R.drawable.ip_solar_msg_sticker);
        m.put(R.drawable.smiles_tab_stickers, R.drawable.ip_solar_msg_sticker);
        m.put(R.drawable.msg_gif, R.drawable.ip_solar_msg_gif);
        m.put(R.drawable.msg2_gif, R.drawable.ip_solar_msg_gif);
        m.put(R.drawable.smiles_tab_gif, R.drawable.ip_solar_msg_gif);
        m.put(R.drawable.smiles_tab_search, R.drawable.ip_solar_msg_search);
        m.put(R.drawable.smiles_inputsearch, R.drawable.ip_solar_msg_search);
        m.put(R.drawable.smiles_tab_settings, R.drawable.ip_solar_msg_settings);
        m.put(R.drawable.smiles_tab_clear, R.drawable.ip_solar_msg_delete);
        m.put(R.drawable.smiles_info, R.drawable.ip_solar_msg_info);
        m.put(R.drawable.settings_account, R.drawable.ip_solar_settings_account);
        m.put(R.drawable.settings_chat, R.drawable.ip_solar_tab_chats);
        m.put(R.drawable.settings_privacy, R.drawable.ip_solar_settings_privacy);
        m.put(R.drawable.settings_sounds, R.drawable.ip_solar_msg_notifications);
        m.put(R.drawable.settings_data, R.drawable.ip_solar_settings_data);
        m.put(R.drawable.settings_folders, R.drawable.ip_solar_msg_folders);
        m.put(R.drawable.settings_devices, R.drawable.ip_solar_settings_devices);
        m.put(R.drawable.settings_power, R.drawable.ip_solar_settings_power);
        m.put(R.drawable.settings_language, R.drawable.ip_solar_msg_language);
        m.put(R.drawable.settings_premium, R.drawable.ip_solar_settings_premium);
        m.put(R.drawable.settings_stars, R.drawable.ip_solar_settings_premium);
        m.put(R.drawable.settings_business, R.drawable.ip_solar_settings_business);
        m.put(R.drawable.settings_faq, R.drawable.ip_solar_msg_help);
        m.put(R.drawable.settings_features, R.drawable.ip_solar_settings_features);
        m.put(R.drawable.settings_policy, R.drawable.ip_solar_settings_policy);
        m.put(R.drawable.settings_ask, R.drawable.ip_solar_settings_ask);
        m.put(R.drawable.settings_wallet, R.drawable.ip_solar_tab_wallet);
        m.put(R.drawable.settings_wallet_dark, R.drawable.ip_solar_tab_wallet);
        m.put(R.drawable.settings_calls, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.settings_channel, R.drawable.ip_solar_msg_channel);
        m.put(R.drawable.settings_group, R.drawable.ip_solar_msg_groups);
        m.put(R.drawable.settings_invite, R.drawable.ip_solar_msg_addcontact);
        m.put(R.drawable.profile_newmsg, R.drawable.ip_solar_tab_chats);
        m.put(R.drawable.profile_phone, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.profile_video, R.drawable.ip_solar_msg_videocall);
        m.put(R.drawable.profile_discuss, R.drawable.ip_solar_tab_chats);
        m.put(R.drawable.profile_qr_scan_24, R.drawable.ip_solar_msg_qrcode);
        m.put(R.drawable.group_edit, R.drawable.ip_solar_msg_edit);
        m.put(R.drawable.group_edit_profile, R.drawable.ip_solar_msg_edit);
        m.put(R.drawable.filled_fab_compose_32, R.drawable.ip_solar_filled_fab_compose_32);
        m.put(R.drawable.outline_fab_story_24, R.drawable.ip_solar_outline_fab_story_24);
        m.put(R.drawable.msg_stories_add, R.drawable.ip_solar_outline_fab_story_24);
        m.put(R.drawable.outline_saved_24, R.drawable.ip_solar_msg_saved);
        m.put(R.drawable.outline_groups_24, R.drawable.ip_solar_msg_groups);
        m.put(R.drawable.chats_pin, R.drawable.ip_solar_msg_pin);
        m.put(R.drawable.chats_unpin, R.drawable.ip_solar_msg_unpin);
        m.put(R.drawable.chats_archive, R.drawable.ip_solar_msg_archive);
        m.put(R.drawable.chats_archive_box, R.drawable.ip_solar_msg_archive);
        m.put(R.drawable.chats_archive_pin, R.drawable.ip_solar_msg_pin);
        m.put(R.drawable.chats_archive_muted, R.drawable.ip_solar_msg_mute);
        m.put(R.drawable.chats_saved, R.drawable.ip_solar_msg_saved);
        m.put(R.drawable.chats_replies, R.drawable.ip_solar_msg_reply);
        m.put(R.drawable.chats_undo, R.drawable.ip_solar_msg_retry);
        m.put(R.drawable.menu_day_mode_24, R.drawable.ip_solar_menu_day_mode_24);
        m.put(R.drawable.menu_night_mode_24, R.drawable.ip_solar_menu_night_mode_24);
        m.put(R.drawable.msg_search, R.drawable.ip_solar_msg_search);
        m.put(R.drawable.msg_settings, R.drawable.ip_solar_msg_settings);
        m.put(R.drawable.msg_settings_old, R.drawable.ip_solar_msg_settings);
        m.put(R.drawable.msg_copy, R.drawable.ip_solar_msg_copy);
        m.put(R.drawable.msg_forward, R.drawable.ip_solar_msg_forward);
        m.put(R.drawable.msg_edit, R.drawable.ip_solar_msg_edit);
        m.put(R.drawable.msg_delete, R.drawable.ip_solar_msg_delete);
        m.put(R.drawable.msg_translate, R.drawable.ip_solar_msg_translate);
        m.put(R.drawable.msg_download, R.drawable.ip_solar_msg_download);
        m.put(R.drawable.msg_gallery, R.drawable.ip_solar_msg_gallery);
        m.put(R.drawable.msg_camera, R.drawable.ip_solar_msg_camera);
        m.put(R.drawable.msg_pin, R.drawable.ip_solar_msg_pin);
        m.put(R.drawable.msg_unpin, R.drawable.ip_solar_msg_unpin);
        m.put(R.drawable.msg_mute, R.drawable.ip_solar_msg_mute);
        m.put(R.drawable.msg_unmute, R.drawable.ip_solar_msg_unmute);
        m.put(R.drawable.msg_archive, R.drawable.ip_solar_msg_archive);
        m.put(R.drawable.msg_unarchive, R.drawable.ip_solar_msg_archive);
        m.put(R.drawable.msg_archive_hide, R.drawable.ip_solar_msg_archive);
        m.put(R.drawable.msg_folders, R.drawable.ip_solar_msg_folders);
        m.put(R.drawable.msg_addfolder, R.drawable.ip_solar_msg_addfolder);
        m.put(R.drawable.msg_removefolder, R.drawable.ip_solar_msg_delete);
        m.put(R.drawable.msg_groups, R.drawable.ip_solar_msg_groups);
        m.put(R.drawable.msg_channel, R.drawable.ip_solar_msg_channel);
        m.put(R.drawable.msg_contacts, R.drawable.ip_solar_msg_contacts);
        m.put(R.drawable.msg_calls, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.msg_calls_regular, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.msg_callback, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.call, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.msg_videocall, R.drawable.ip_solar_msg_videocall);
        m.put(R.drawable.msg2_videocall, R.drawable.ip_solar_msg_videocall);
        m.put(R.drawable.msg_info, R.drawable.ip_solar_msg_info);
        m.put(R.drawable.msg_share, R.drawable.ip_solar_msg_share);
        m.put(R.drawable.msg_shareout, R.drawable.ip_solar_msg_share);
        m.put(R.drawable.msg_link2, R.drawable.ip_solar_msg_link2);
        m.put(R.drawable.msg_link, R.drawable.ip_solar_msg_link2);
        m.put(R.drawable.msg2_link2, R.drawable.ip_solar_msg_link2);
        m.put(R.drawable.msg_fave, R.drawable.ip_solar_msg_fave);
        m.put(R.drawable.msg_unfave, R.drawable.ip_solar_msg_fave);
        m.put(R.drawable.msg_saved, R.drawable.ip_solar_msg_saved);
        m.put(R.drawable.msg_notifications, R.drawable.ip_solar_msg_notifications);
        m.put(R.drawable.msg2_notifications, R.drawable.ip_solar_msg_notifications);
        m.put(R.drawable.msg_secret, R.drawable.ip_solar_msg_secret);
        m.put(R.drawable.msg2_secret, R.drawable.ip_solar_msg_secret);
        m.put(R.drawable.msg_theme, R.drawable.ip_solar_msg_theme);
        m.put(R.drawable.msg_palette, R.drawable.ip_solar_msg_palette);
        m.put(R.drawable.msg_language, R.drawable.ip_solar_msg_language);
        m.put(R.drawable.msg2_language, R.drawable.ip_solar_msg_language);
        m.put(R.drawable.msg_help, R.drawable.ip_solar_msg_help);
        m.put(R.drawable.msg2_help, R.drawable.ip_solar_msg_help);
        m.put(R.drawable.msg2_ask_question, R.drawable.ip_solar_settings_ask);
        m.put(R.drawable.msg_add, R.drawable.ip_solar_msg_add);
        m.put(R.drawable.msg_qrcode, R.drawable.ip_solar_msg_qrcode);
        m.put(R.drawable.msg_openin, R.drawable.ip_solar_msg_openin);
        m.put(R.drawable.msg_block, R.drawable.ip_solar_msg_block);
        m.put(R.drawable.msg_block2, R.drawable.ip_solar_msg_block);
        m.put(R.drawable.msg2_block2, R.drawable.ip_solar_msg_block);
        m.put(R.drawable.msg_retry, R.drawable.ip_solar_msg_retry);
        m.put(R.drawable.msg_select, R.drawable.ip_solar_msg_select);
        m.put(R.drawable.msg_list, R.drawable.ip_solar_msg_list);
        m.put(R.drawable.filled_button_reply, R.drawable.ip_solar_msg_reply);
        m.put(R.drawable.menu_reply, R.drawable.ip_solar_msg_reply);
        m.put(R.drawable.filled_reply_quote, R.drawable.ip_solar_msg_reply);
        m.put(R.drawable.msg_viewreplies, R.drawable.ip_solar_msg_reply);
        m.put(R.drawable.msg_addcontact, R.drawable.ip_solar_msg_addcontact);
        m.put(R.drawable.msg_contact_add, R.drawable.ip_solar_msg_addcontact);
        m.put(R.drawable.msg_reactions2, R.drawable.ip_solar_msg_reactions2);
        m.put(R.drawable.msg2_reactions2, R.drawable.ip_solar_msg_reactions2);
        m.put(R.drawable.msg_clear, R.drawable.ip_solar_msg_clear);
        m.put(R.drawable.msg_leave, R.drawable.ip_solar_msg_leave);
        m.put(R.drawable.msg_report, R.drawable.ip_solar_msg_report);
        m.put(R.drawable.msg_stats, R.drawable.ip_solar_msg_stats);
        m.put(R.drawable.msg_autodelete, R.drawable.ip_solar_msg_autodelete);
        m.put(R.drawable.msg2_autodelete, R.drawable.ip_solar_msg_autodelete);
        m.put(R.drawable.msg_home, R.drawable.ip_solar_msg_home);
        m.put(R.drawable.msg_markread, R.drawable.ip_solar_msg_markread);
        m.put(R.drawable.msg_markunread, R.drawable.ip_solar_msg_markunread);
        m.put(R.drawable.msg_discussion, R.drawable.ip_solar_tab_chats);
        m.put(R.drawable.msg2_discussion, R.drawable.ip_solar_tab_chats);
        m.put(R.drawable.msg_openprofile, R.drawable.ip_solar_settings_account);
        m.put(R.drawable.msg_admins, R.drawable.ip_solar_msg_admins);
        m.put(R.drawable.msg_topics, R.drawable.ip_solar_msg_topics);
        m.put(R.drawable.msg_viewintopic, R.drawable.ip_solar_msg_topics);
        m.put(R.drawable.msg_mention, R.drawable.ip_solar_msg_mention);
        m.put(R.drawable.msg_customize, R.drawable.ip_solar_msg_customize);
        m.put(R.drawable.msg_voicechat, R.drawable.ip_solar_msg_voicechat);
        m.put(R.drawable.msg_photoeditor, R.drawable.ip_solar_msg_photoeditor);
        m.put(R.drawable.msg_sendfile, R.drawable.ip_solar_tab_files);
        m.put(R.drawable.msg_location, R.drawable.ip_solar_tab_location);
        m.put(R.drawable.msg_contact, R.drawable.ip_solar_settings_account);
        m.put(R.drawable.msg_user_remove, R.drawable.ip_solar_msg_delete);
        m.put(R.drawable.msg_replace, R.drawable.ip_solar_msg_retry);
        m.put(R.drawable.msg_settings_premium, R.drawable.ip_solar_settings_premium);
        m.put(R.drawable.msg_premium_liststar, R.drawable.ip_solar_settings_premium);
        m.put(R.drawable.msg2_data, R.drawable.ip_solar_settings_data);
        m.put(R.drawable.msg2_battery, R.drawable.ip_solar_settings_power);
        m.put(R.drawable.msg2_devices, R.drawable.ip_solar_settings_devices);
        m.put(R.drawable.msg2_folder, R.drawable.ip_solar_msg_folders);
        m.put(R.drawable.msg2_email, R.drawable.ip_solar_msg2_email);
        m.put(R.drawable.msg2_permissions, R.drawable.ip_solar_settings_privacy);
        m.put(R.drawable.msg2_policy, R.drawable.ip_solar_settings_policy);
        m.put(R.drawable.msg2_trending, R.drawable.ip_solar_msg2_trending);
        m.put(R.drawable.msg2_animations, R.drawable.ip_solar_msg_photoeditor);
        m.put(R.drawable.msg2_speech, R.drawable.ip_solar_input_mic);
        m.put(R.drawable.msg2_smile_status, R.drawable.ip_solar_input_smile);
        m.put(R.drawable.msg2_chats_add, R.drawable.ip_solar_msg_add);
        m.put(R.drawable.msg2_call_earpiece, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.player_new_repeatall, R.drawable.ip_solar_player_repeat);
        m.put(R.drawable.player_new_repeatone, R.drawable.ip_solar_player_repeat);
        m.put(R.drawable.player_new_repeat_off, R.drawable.ip_solar_player_repeat);
        m.put(R.drawable.player_new_repeat_reverse, R.drawable.ip_solar_player_repeat);
        m.put(R.drawable.player_new_shuffle, R.drawable.ip_solar_player_shuffle);
        m.put(R.drawable.player_new_shuffle_off, R.drawable.ip_solar_player_shuffle);
        m.put(R.drawable.player_new_repeat_shuffle, R.drawable.ip_solar_player_shuffle);
        m.put(R.drawable.player_new_order, R.drawable.ip_solar_msg_list);
        m.put(R.drawable.calls_speaker, R.drawable.ip_solar_calls_speaker);
        m.put(R.drawable.calls_bluetooth, R.drawable.ip_solar_calls_bluetooth);
        m.put(R.drawable.calls_headphones, R.drawable.ip_solar_calls_headphones);
        m.put(R.drawable.calls_menu_headset, R.drawable.ip_solar_calls_headphones);
        m.put(R.drawable.calls_menu_phone, R.drawable.ip_solar_msg_calls);
        m.put(R.drawable.calls_mute_mini, R.drawable.ip_solar_msg_mute);
        m.put(R.drawable.calls_unmute, R.drawable.ip_solar_input_mic);
        m.put(R.drawable.calls_video, R.drawable.ip_solar_msg_videocall);
        m.put(R.drawable.calls_camera_mini, R.drawable.ip_solar_msg_camera);
        m.put(R.drawable.calls_decline, R.drawable.ip_solar_calls_decline);
        solarVectorMap = m;
        return m;
    }

    private static SparseIntArray getMinimalVectorMap() {
        SparseIntArray m = minimalVectorMap;
        if (m != null) return m;
        m = new SparseIntArray(229);
        m.put(R.drawable.ic_ab_back, R.drawable.ip_min_ic_ab_back);
        m.put(R.drawable.msg_arrow_back, R.drawable.ip_min_ic_ab_back);
        m.put(R.drawable.ic_ab_other, R.drawable.ip_min_ic_ab_other);
        m.put(R.drawable.outline_header_search, R.drawable.ip_min_outline_header_search);
        m.put(R.drawable.outline_header_lock_24, R.drawable.ip_min_outline_header_lock_24);
        m.put(R.drawable.outline_header_qr_24, R.drawable.ip_min_msg_qrcode);
        m.put(R.drawable.msg_arrowright, R.drawable.ip_min_msg_arrowright);
        m.put(R.drawable.settings_arrow, R.drawable.ip_min_msg_arrowright);
        m.put(R.drawable.msg_cancel, R.drawable.ip_min_msg_cancel);
        m.put(R.drawable.ic_close_white, R.drawable.ip_min_msg_cancel);
        m.put(R.drawable.miniplayer_close, R.drawable.ip_min_msg_cancel);
        m.put(R.drawable.input_clear, R.drawable.ip_min_msg_cancel);
        m.put(R.drawable.input_attach, R.drawable.ip_min_input_attach);
        m.put(R.drawable.msg_input_attach2, R.drawable.ip_min_input_attach);
        m.put(R.drawable.nav_edit_attach, R.drawable.ip_min_input_attach);
        m.put(R.drawable.input_mic, R.drawable.ip_min_input_mic);
        m.put(R.drawable.input_mic_pressed, R.drawable.ip_min_input_mic);
        m.put(R.drawable.input_dictation, R.drawable.ip_min_input_mic);
        m.put(R.drawable.msg_voice_unmuted, R.drawable.ip_min_input_mic);
        m.put(R.drawable.input_video, R.drawable.ip_min_input_video);
        m.put(R.drawable.input_video_pressed, R.drawable.ip_min_input_video);
        m.put(R.drawable.input_video_story, R.drawable.ip_min_input_video);
        m.put(R.drawable.input_smile, R.drawable.ip_min_input_smile);
        m.put(R.drawable.smiles_tab_smiles, R.drawable.ip_min_input_smile);
        m.put(R.drawable.input_keyboard, R.drawable.ip_min_input_keyboard);
        m.put(R.drawable.msg_send, R.drawable.ip_min_msg_send);
        m.put(R.drawable.send_plane_24, R.drawable.ip_min_msg_send);
        m.put(R.drawable.send_plane_26, R.drawable.ip_min_msg_send);
        m.put(R.drawable.send_outline, R.drawable.ip_min_msg_send);
        m.put(R.drawable.attach_send, R.drawable.ip_min_msg_send);
        m.put(R.drawable.msg_input_gift, R.drawable.ip_min_msg_input_gift);
        m.put(R.drawable.input_gift_s, R.drawable.ip_min_msg_input_gift);
        m.put(R.drawable.menu_gift, R.drawable.ip_min_msg_input_gift);
        m.put(R.drawable.msg_gift_premium, R.drawable.ip_min_msg_input_gift);
        m.put(R.drawable.settings_gift, R.drawable.ip_min_msg_input_gift);
        m.put(R.drawable.input_bot1, R.drawable.ip_min_input_bot);
        m.put(R.drawable.input_bot2, R.drawable.ip_min_input_bot);
        m.put(R.drawable.msg_addbot, R.drawable.ip_min_input_bot);
        m.put(R.drawable.input_schedule, R.drawable.ip_min_input_schedule);
        m.put(R.drawable.input_calendar1, R.drawable.ip_min_input_schedule);
        m.put(R.drawable.input_calendar2, R.drawable.ip_min_input_schedule);
        m.put(R.drawable.msg_calendar2, R.drawable.ip_min_input_schedule);
        m.put(R.drawable.input_done, R.drawable.ip_min_input_done);
        m.put(R.drawable.input_notify_on, R.drawable.ip_min_msg_notifications);
        m.put(R.drawable.input_notify_off, R.drawable.ip_min_msg_mute);
        m.put(R.drawable.input_reply, R.drawable.ip_min_msg_reply);
        m.put(R.drawable.input_forward, R.drawable.ip_min_msg_forward);
        m.put(R.drawable.input_ai, R.drawable.ip_min_msg_photoeditor);
        m.put(R.drawable.msg_sticker, R.drawable.ip_min_msg_sticker);
        m.put(R.drawable.msg2_sticker, R.drawable.ip_min_msg_sticker);
        m.put(R.drawable.msg2_archived_stickers, R.drawable.ip_min_msg_sticker);
        m.put(R.drawable.smiles_tab_stickers, R.drawable.ip_min_msg_sticker);
        m.put(R.drawable.msg_gif, R.drawable.ip_min_msg_gif);
        m.put(R.drawable.msg2_gif, R.drawable.ip_min_msg_gif);
        m.put(R.drawable.smiles_tab_gif, R.drawable.ip_min_msg_gif);
        m.put(R.drawable.smiles_tab_search, R.drawable.ip_min_msg_search);
        m.put(R.drawable.smiles_inputsearch, R.drawable.ip_min_msg_search);
        m.put(R.drawable.smiles_tab_settings, R.drawable.ip_min_msg_settings);
        m.put(R.drawable.smiles_tab_clear, R.drawable.ip_min_msg_delete);
        m.put(R.drawable.smiles_info, R.drawable.ip_min_msg_info);
        m.put(R.drawable.settings_account, R.drawable.ip_min_settings_account);
        m.put(R.drawable.settings_chat, R.drawable.ip_min_tab_chats);
        m.put(R.drawable.settings_privacy, R.drawable.ip_min_settings_privacy);
        m.put(R.drawable.settings_sounds, R.drawable.ip_min_msg_notifications);
        m.put(R.drawable.settings_data, R.drawable.ip_min_settings_data);
        m.put(R.drawable.settings_folders, R.drawable.ip_min_msg_folders);
        m.put(R.drawable.settings_devices, R.drawable.ip_min_settings_devices);
        m.put(R.drawable.settings_power, R.drawable.ip_min_settings_power);
        m.put(R.drawable.settings_language, R.drawable.ip_min_msg_language);
        m.put(R.drawable.settings_premium, R.drawable.ip_min_settings_premium);
        m.put(R.drawable.settings_stars, R.drawable.ip_min_settings_premium);
        m.put(R.drawable.settings_business, R.drawable.ip_min_settings_business);
        m.put(R.drawable.settings_faq, R.drawable.ip_min_msg_help);
        m.put(R.drawable.settings_features, R.drawable.ip_min_settings_features);
        m.put(R.drawable.settings_policy, R.drawable.ip_min_settings_policy);
        m.put(R.drawable.settings_ask, R.drawable.ip_min_settings_ask);
        m.put(R.drawable.settings_wallet, R.drawable.ip_min_tab_wallet);
        m.put(R.drawable.settings_wallet_dark, R.drawable.ip_min_tab_wallet);
        m.put(R.drawable.settings_calls, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.settings_channel, R.drawable.ip_min_msg_channel);
        m.put(R.drawable.settings_group, R.drawable.ip_min_msg_groups);
        m.put(R.drawable.settings_invite, R.drawable.ip_min_msg_addcontact);
        m.put(R.drawable.profile_newmsg, R.drawable.ip_min_tab_chats);
        m.put(R.drawable.profile_phone, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.profile_video, R.drawable.ip_min_msg_videocall);
        m.put(R.drawable.profile_discuss, R.drawable.ip_min_tab_chats);
        m.put(R.drawable.profile_qr_scan_24, R.drawable.ip_min_msg_qrcode);
        m.put(R.drawable.group_edit, R.drawable.ip_min_msg_edit);
        m.put(R.drawable.group_edit_profile, R.drawable.ip_min_msg_edit);
        m.put(R.drawable.filled_fab_compose_32, R.drawable.ip_min_filled_fab_compose_32);
        m.put(R.drawable.outline_fab_story_24, R.drawable.ip_min_outline_fab_story_24);
        m.put(R.drawable.msg_stories_add, R.drawable.ip_min_outline_fab_story_24);
        m.put(R.drawable.outline_saved_24, R.drawable.ip_min_msg_saved);
        m.put(R.drawable.outline_groups_24, R.drawable.ip_min_msg_groups);
        m.put(R.drawable.chats_pin, R.drawable.ip_min_msg_pin);
        m.put(R.drawable.chats_unpin, R.drawable.ip_min_msg_unpin);
        m.put(R.drawable.chats_archive, R.drawable.ip_min_msg_archive);
        m.put(R.drawable.chats_archive_box, R.drawable.ip_min_msg_archive);
        m.put(R.drawable.chats_archive_pin, R.drawable.ip_min_msg_pin);
        m.put(R.drawable.chats_archive_muted, R.drawable.ip_min_msg_mute);
        m.put(R.drawable.chats_saved, R.drawable.ip_min_msg_saved);
        m.put(R.drawable.chats_replies, R.drawable.ip_min_msg_reply);
        m.put(R.drawable.chats_undo, R.drawable.ip_min_msg_retry);
        m.put(R.drawable.menu_day_mode_24, R.drawable.ip_min_menu_day_mode_24);
        m.put(R.drawable.menu_night_mode_24, R.drawable.ip_min_menu_night_mode_24);
        m.put(R.drawable.msg_search, R.drawable.ip_min_msg_search);
        m.put(R.drawable.msg_settings, R.drawable.ip_min_msg_settings);
        m.put(R.drawable.msg_settings_old, R.drawable.ip_min_msg_settings);
        m.put(R.drawable.msg_copy, R.drawable.ip_min_msg_copy);
        m.put(R.drawable.msg_forward, R.drawable.ip_min_msg_forward);
        m.put(R.drawable.msg_edit, R.drawable.ip_min_msg_edit);
        m.put(R.drawable.msg_delete, R.drawable.ip_min_msg_delete);
        m.put(R.drawable.msg_translate, R.drawable.ip_min_msg_translate);
        m.put(R.drawable.msg_download, R.drawable.ip_min_msg_download);
        m.put(R.drawable.msg_gallery, R.drawable.ip_min_msg_gallery);
        m.put(R.drawable.msg_camera, R.drawable.ip_min_msg_camera);
        m.put(R.drawable.msg_pin, R.drawable.ip_min_msg_pin);
        m.put(R.drawable.msg_unpin, R.drawable.ip_min_msg_unpin);
        m.put(R.drawable.msg_mute, R.drawable.ip_min_msg_mute);
        m.put(R.drawable.msg_unmute, R.drawable.ip_min_msg_unmute);
        m.put(R.drawable.msg_archive, R.drawable.ip_min_msg_archive);
        m.put(R.drawable.msg_unarchive, R.drawable.ip_min_msg_archive);
        m.put(R.drawable.msg_archive_hide, R.drawable.ip_min_msg_archive);
        m.put(R.drawable.msg_folders, R.drawable.ip_min_msg_folders);
        m.put(R.drawable.msg_addfolder, R.drawable.ip_min_msg_addfolder);
        m.put(R.drawable.msg_removefolder, R.drawable.ip_min_msg_delete);
        m.put(R.drawable.msg_groups, R.drawable.ip_min_msg_groups);
        m.put(R.drawable.msg_channel, R.drawable.ip_min_msg_channel);
        m.put(R.drawable.msg_contacts, R.drawable.ip_min_msg_contacts);
        m.put(R.drawable.msg_calls, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.msg_calls_regular, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.msg_callback, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.call, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.msg_videocall, R.drawable.ip_min_msg_videocall);
        m.put(R.drawable.msg2_videocall, R.drawable.ip_min_msg_videocall);
        m.put(R.drawable.msg_info, R.drawable.ip_min_msg_info);
        m.put(R.drawable.msg_share, R.drawable.ip_min_msg_share);
        m.put(R.drawable.msg_shareout, R.drawable.ip_min_msg_share);
        m.put(R.drawable.msg_link2, R.drawable.ip_min_msg_link2);
        m.put(R.drawable.msg_link, R.drawable.ip_min_msg_link2);
        m.put(R.drawable.msg2_link2, R.drawable.ip_min_msg_link2);
        m.put(R.drawable.msg_fave, R.drawable.ip_min_msg_fave);
        m.put(R.drawable.msg_unfave, R.drawable.ip_min_msg_fave);
        m.put(R.drawable.msg_saved, R.drawable.ip_min_msg_saved);
        m.put(R.drawable.msg_notifications, R.drawable.ip_min_msg_notifications);
        m.put(R.drawable.msg2_notifications, R.drawable.ip_min_msg_notifications);
        m.put(R.drawable.msg_secret, R.drawable.ip_min_msg_secret);
        m.put(R.drawable.msg2_secret, R.drawable.ip_min_msg_secret);
        m.put(R.drawable.msg_theme, R.drawable.ip_min_msg_theme);
        m.put(R.drawable.msg_palette, R.drawable.ip_min_msg_palette);
        m.put(R.drawable.msg_language, R.drawable.ip_min_msg_language);
        m.put(R.drawable.msg2_language, R.drawable.ip_min_msg_language);
        m.put(R.drawable.msg_help, R.drawable.ip_min_msg_help);
        m.put(R.drawable.msg2_help, R.drawable.ip_min_msg_help);
        m.put(R.drawable.msg2_ask_question, R.drawable.ip_min_settings_ask);
        m.put(R.drawable.msg_add, R.drawable.ip_min_msg_add);
        m.put(R.drawable.msg_qrcode, R.drawable.ip_min_msg_qrcode);
        m.put(R.drawable.msg_openin, R.drawable.ip_min_msg_openin);
        m.put(R.drawable.msg_block, R.drawable.ip_min_msg_block);
        m.put(R.drawable.msg_block2, R.drawable.ip_min_msg_block);
        m.put(R.drawable.msg2_block2, R.drawable.ip_min_msg_block);
        m.put(R.drawable.msg_retry, R.drawable.ip_min_msg_retry);
        m.put(R.drawable.msg_select, R.drawable.ip_min_msg_select);
        m.put(R.drawable.msg_list, R.drawable.ip_min_msg_list);
        m.put(R.drawable.filled_button_reply, R.drawable.ip_min_msg_reply);
        m.put(R.drawable.menu_reply, R.drawable.ip_min_msg_reply);
        m.put(R.drawable.filled_reply_quote, R.drawable.ip_min_msg_reply);
        m.put(R.drawable.msg_viewreplies, R.drawable.ip_min_msg_reply);
        m.put(R.drawable.msg_addcontact, R.drawable.ip_min_msg_addcontact);
        m.put(R.drawable.msg_contact_add, R.drawable.ip_min_msg_addcontact);
        m.put(R.drawable.msg_reactions2, R.drawable.ip_min_msg_reactions2);
        m.put(R.drawable.msg2_reactions2, R.drawable.ip_min_msg_reactions2);
        m.put(R.drawable.msg_clear, R.drawable.ip_min_msg_clear);
        m.put(R.drawable.msg_leave, R.drawable.ip_min_msg_leave);
        m.put(R.drawable.msg_report, R.drawable.ip_min_msg_report);
        m.put(R.drawable.msg_stats, R.drawable.ip_min_msg_stats);
        m.put(R.drawable.msg_autodelete, R.drawable.ip_min_msg_autodelete);
        m.put(R.drawable.msg2_autodelete, R.drawable.ip_min_msg_autodelete);
        m.put(R.drawable.msg_home, R.drawable.ip_min_msg_home);
        m.put(R.drawable.msg_markread, R.drawable.ip_min_msg_markread);
        m.put(R.drawable.msg_markunread, R.drawable.ip_min_msg_markunread);
        m.put(R.drawable.msg_discussion, R.drawable.ip_min_tab_chats);
        m.put(R.drawable.msg2_discussion, R.drawable.ip_min_tab_chats);
        m.put(R.drawable.msg_openprofile, R.drawable.ip_min_settings_account);
        m.put(R.drawable.msg_admins, R.drawable.ip_min_msg_admins);
        m.put(R.drawable.msg_topics, R.drawable.ip_min_msg_topics);
        m.put(R.drawable.msg_viewintopic, R.drawable.ip_min_msg_topics);
        m.put(R.drawable.msg_mention, R.drawable.ip_min_msg_mention);
        m.put(R.drawable.msg_customize, R.drawable.ip_min_msg_customize);
        m.put(R.drawable.msg_voicechat, R.drawable.ip_min_msg_voicechat);
        m.put(R.drawable.msg_photoeditor, R.drawable.ip_min_msg_photoeditor);
        m.put(R.drawable.msg_sendfile, R.drawable.ip_min_tab_files);
        m.put(R.drawable.msg_location, R.drawable.ip_min_tab_location);
        m.put(R.drawable.msg_contact, R.drawable.ip_min_settings_account);
        m.put(R.drawable.msg_user_remove, R.drawable.ip_min_msg_delete);
        m.put(R.drawable.msg_replace, R.drawable.ip_min_msg_retry);
        m.put(R.drawable.msg_settings_premium, R.drawable.ip_min_settings_premium);
        m.put(R.drawable.msg_premium_liststar, R.drawable.ip_min_settings_premium);
        m.put(R.drawable.msg2_data, R.drawable.ip_min_settings_data);
        m.put(R.drawable.msg2_battery, R.drawable.ip_min_settings_power);
        m.put(R.drawable.msg2_devices, R.drawable.ip_min_settings_devices);
        m.put(R.drawable.msg2_folder, R.drawable.ip_min_msg_folders);
        m.put(R.drawable.msg2_email, R.drawable.ip_min_msg2_email);
        m.put(R.drawable.msg2_permissions, R.drawable.ip_min_settings_privacy);
        m.put(R.drawable.msg2_policy, R.drawable.ip_min_settings_policy);
        m.put(R.drawable.msg2_trending, R.drawable.ip_min_msg2_trending);
        m.put(R.drawable.msg2_animations, R.drawable.ip_min_msg_photoeditor);
        m.put(R.drawable.msg2_speech, R.drawable.ip_min_input_mic);
        m.put(R.drawable.msg2_smile_status, R.drawable.ip_min_input_smile);
        m.put(R.drawable.msg2_chats_add, R.drawable.ip_min_msg_add);
        m.put(R.drawable.msg2_call_earpiece, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.player_new_repeatall, R.drawable.ip_min_player_repeat);
        m.put(R.drawable.player_new_repeatone, R.drawable.ip_min_player_repeat);
        m.put(R.drawable.player_new_repeat_off, R.drawable.ip_min_player_repeat);
        m.put(R.drawable.player_new_repeat_reverse, R.drawable.ip_min_player_repeat);
        m.put(R.drawable.player_new_shuffle, R.drawable.ip_min_player_shuffle);
        m.put(R.drawable.player_new_shuffle_off, R.drawable.ip_min_player_shuffle);
        m.put(R.drawable.player_new_repeat_shuffle, R.drawable.ip_min_player_shuffle);
        m.put(R.drawable.player_new_order, R.drawable.ip_min_msg_list);
        m.put(R.drawable.calls_speaker, R.drawable.ip_min_calls_speaker);
        m.put(R.drawable.calls_bluetooth, R.drawable.ip_min_calls_bluetooth);
        m.put(R.drawable.calls_headphones, R.drawable.ip_min_calls_headphones);
        m.put(R.drawable.calls_menu_headset, R.drawable.ip_min_calls_headphones);
        m.put(R.drawable.calls_menu_phone, R.drawable.ip_min_msg_calls);
        m.put(R.drawable.calls_mute_mini, R.drawable.ip_min_msg_mute);
        m.put(R.drawable.calls_unmute, R.drawable.ip_min_input_mic);
        m.put(R.drawable.calls_video, R.drawable.ip_min_msg_videocall);
        m.put(R.drawable.calls_camera_mini, R.drawable.ip_min_msg_camera);
        m.put(R.drawable.calls_decline, R.drawable.ip_min_calls_decline);
        minimalVectorMap = m;
        return m;
    }

    private static SparseIntArray getFilledVectorMap() {
        SparseIntArray m = filledVectorMap;
        if (m != null) return m;
        m = new SparseIntArray(229);
        m.put(R.drawable.ic_ab_back, R.drawable.ip_fill_ic_ab_back);
        m.put(R.drawable.msg_arrow_back, R.drawable.ip_fill_ic_ab_back);
        m.put(R.drawable.ic_ab_other, R.drawable.ip_fill_ic_ab_other);
        m.put(R.drawable.outline_header_search, R.drawable.ip_fill_outline_header_search);
        m.put(R.drawable.outline_header_lock_24, R.drawable.ip_fill_outline_header_lock_24);
        m.put(R.drawable.outline_header_qr_24, R.drawable.ip_fill_msg_qrcode);
        m.put(R.drawable.msg_arrowright, R.drawable.ip_fill_msg_arrowright);
        m.put(R.drawable.settings_arrow, R.drawable.ip_fill_msg_arrowright);
        m.put(R.drawable.msg_cancel, R.drawable.ip_fill_msg_cancel);
        m.put(R.drawable.ic_close_white, R.drawable.ip_fill_msg_cancel);
        m.put(R.drawable.miniplayer_close, R.drawable.ip_fill_msg_cancel);
        m.put(R.drawable.input_clear, R.drawable.ip_fill_msg_cancel);
        m.put(R.drawable.input_attach, R.drawable.ip_fill_input_attach);
        m.put(R.drawable.msg_input_attach2, R.drawable.ip_fill_input_attach);
        m.put(R.drawable.nav_edit_attach, R.drawable.ip_fill_input_attach);
        m.put(R.drawable.input_mic, R.drawable.ip_fill_input_mic);
        m.put(R.drawable.input_mic_pressed, R.drawable.ip_fill_input_mic);
        m.put(R.drawable.input_dictation, R.drawable.ip_fill_input_mic);
        m.put(R.drawable.msg_voice_unmuted, R.drawable.ip_fill_input_mic);
        m.put(R.drawable.input_video, R.drawable.ip_fill_input_video);
        m.put(R.drawable.input_video_pressed, R.drawable.ip_fill_input_video);
        m.put(R.drawable.input_video_story, R.drawable.ip_fill_input_video);
        m.put(R.drawable.input_smile, R.drawable.ip_fill_input_smile);
        m.put(R.drawable.smiles_tab_smiles, R.drawable.ip_fill_input_smile);
        m.put(R.drawable.input_keyboard, R.drawable.ip_fill_input_keyboard);
        m.put(R.drawable.msg_send, R.drawable.ip_fill_msg_send);
        m.put(R.drawable.send_plane_24, R.drawable.ip_fill_msg_send);
        m.put(R.drawable.send_plane_26, R.drawable.ip_fill_msg_send);
        m.put(R.drawable.send_outline, R.drawable.ip_fill_msg_send);
        m.put(R.drawable.attach_send, R.drawable.ip_fill_msg_send);
        m.put(R.drawable.msg_input_gift, R.drawable.ip_fill_msg_input_gift);
        m.put(R.drawable.input_gift_s, R.drawable.ip_fill_msg_input_gift);
        m.put(R.drawable.menu_gift, R.drawable.ip_fill_msg_input_gift);
        m.put(R.drawable.msg_gift_premium, R.drawable.ip_fill_msg_input_gift);
        m.put(R.drawable.settings_gift, R.drawable.ip_fill_msg_input_gift);
        m.put(R.drawable.input_bot1, R.drawable.ip_fill_input_bot);
        m.put(R.drawable.input_bot2, R.drawable.ip_fill_input_bot);
        m.put(R.drawable.msg_addbot, R.drawable.ip_fill_input_bot);
        m.put(R.drawable.input_schedule, R.drawable.ip_fill_input_schedule);
        m.put(R.drawable.input_calendar1, R.drawable.ip_fill_input_schedule);
        m.put(R.drawable.input_calendar2, R.drawable.ip_fill_input_schedule);
        m.put(R.drawable.msg_calendar2, R.drawable.ip_fill_input_schedule);
        m.put(R.drawable.input_done, R.drawable.ip_fill_input_done);
        m.put(R.drawable.input_notify_on, R.drawable.ip_fill_msg_notifications);
        m.put(R.drawable.input_notify_off, R.drawable.ip_fill_msg_mute);
        m.put(R.drawable.input_reply, R.drawable.ip_fill_msg_reply);
        m.put(R.drawable.input_forward, R.drawable.ip_fill_msg_forward);
        m.put(R.drawable.input_ai, R.drawable.ip_fill_msg_photoeditor);
        m.put(R.drawable.msg_sticker, R.drawable.ip_fill_msg_sticker);
        m.put(R.drawable.msg2_sticker, R.drawable.ip_fill_msg_sticker);
        m.put(R.drawable.msg2_archived_stickers, R.drawable.ip_fill_msg_sticker);
        m.put(R.drawable.smiles_tab_stickers, R.drawable.ip_fill_msg_sticker);
        m.put(R.drawable.msg_gif, R.drawable.ip_fill_msg_gif);
        m.put(R.drawable.msg2_gif, R.drawable.ip_fill_msg_gif);
        m.put(R.drawable.smiles_tab_gif, R.drawable.ip_fill_msg_gif);
        m.put(R.drawable.smiles_tab_search, R.drawable.ip_fill_msg_search);
        m.put(R.drawable.smiles_inputsearch, R.drawable.ip_fill_msg_search);
        m.put(R.drawable.smiles_tab_settings, R.drawable.ip_fill_msg_settings);
        m.put(R.drawable.smiles_tab_clear, R.drawable.ip_fill_msg_delete);
        m.put(R.drawable.smiles_info, R.drawable.ip_fill_msg_info);
        m.put(R.drawable.settings_account, R.drawable.ip_fill_settings_account);
        m.put(R.drawable.settings_chat, R.drawable.ip_fill_tab_chats);
        m.put(R.drawable.settings_privacy, R.drawable.ip_fill_settings_privacy);
        m.put(R.drawable.settings_sounds, R.drawable.ip_fill_msg_notifications);
        m.put(R.drawable.settings_data, R.drawable.ip_fill_settings_data);
        m.put(R.drawable.settings_folders, R.drawable.ip_fill_msg_folders);
        m.put(R.drawable.settings_devices, R.drawable.ip_fill_settings_devices);
        m.put(R.drawable.settings_power, R.drawable.ip_fill_settings_power);
        m.put(R.drawable.settings_language, R.drawable.ip_fill_msg_language);
        m.put(R.drawable.settings_premium, R.drawable.ip_fill_settings_premium);
        m.put(R.drawable.settings_stars, R.drawable.ip_fill_settings_premium);
        m.put(R.drawable.settings_business, R.drawable.ip_fill_settings_business);
        m.put(R.drawable.settings_faq, R.drawable.ip_fill_msg_help);
        m.put(R.drawable.settings_features, R.drawable.ip_fill_settings_features);
        m.put(R.drawable.settings_policy, R.drawable.ip_fill_settings_policy);
        m.put(R.drawable.settings_ask, R.drawable.ip_fill_settings_ask);
        m.put(R.drawable.settings_wallet, R.drawable.ip_fill_tab_wallet);
        m.put(R.drawable.settings_wallet_dark, R.drawable.ip_fill_tab_wallet);
        m.put(R.drawable.settings_calls, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.settings_channel, R.drawable.ip_fill_msg_channel);
        m.put(R.drawable.settings_group, R.drawable.ip_fill_msg_groups);
        m.put(R.drawable.settings_invite, R.drawable.ip_fill_msg_addcontact);
        m.put(R.drawable.profile_newmsg, R.drawable.ip_fill_tab_chats);
        m.put(R.drawable.profile_phone, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.profile_video, R.drawable.ip_fill_msg_videocall);
        m.put(R.drawable.profile_discuss, R.drawable.ip_fill_tab_chats);
        m.put(R.drawable.profile_qr_scan_24, R.drawable.ip_fill_msg_qrcode);
        m.put(R.drawable.group_edit, R.drawable.ip_fill_msg_edit);
        m.put(R.drawable.group_edit_profile, R.drawable.ip_fill_msg_edit);
        m.put(R.drawable.filled_fab_compose_32, R.drawable.ip_fill_filled_fab_compose_32);
        m.put(R.drawable.outline_fab_story_24, R.drawable.ip_fill_outline_fab_story_24);
        m.put(R.drawable.msg_stories_add, R.drawable.ip_fill_outline_fab_story_24);
        m.put(R.drawable.outline_saved_24, R.drawable.ip_fill_msg_saved);
        m.put(R.drawable.outline_groups_24, R.drawable.ip_fill_msg_groups);
        m.put(R.drawable.chats_pin, R.drawable.ip_fill_msg_pin);
        m.put(R.drawable.chats_unpin, R.drawable.ip_fill_msg_unpin);
        m.put(R.drawable.chats_archive, R.drawable.ip_fill_msg_archive);
        m.put(R.drawable.chats_archive_box, R.drawable.ip_fill_msg_archive);
        m.put(R.drawable.chats_archive_pin, R.drawable.ip_fill_msg_pin);
        m.put(R.drawable.chats_archive_muted, R.drawable.ip_fill_msg_mute);
        m.put(R.drawable.chats_saved, R.drawable.ip_fill_msg_saved);
        m.put(R.drawable.chats_replies, R.drawable.ip_fill_msg_reply);
        m.put(R.drawable.chats_undo, R.drawable.ip_fill_msg_retry);
        m.put(R.drawable.menu_day_mode_24, R.drawable.ip_fill_menu_day_mode_24);
        m.put(R.drawable.menu_night_mode_24, R.drawable.ip_fill_menu_night_mode_24);
        m.put(R.drawable.msg_search, R.drawable.ip_fill_msg_search);
        m.put(R.drawable.msg_settings, R.drawable.ip_fill_msg_settings);
        m.put(R.drawable.msg_settings_old, R.drawable.ip_fill_msg_settings);
        m.put(R.drawable.msg_copy, R.drawable.ip_fill_msg_copy);
        m.put(R.drawable.msg_forward, R.drawable.ip_fill_msg_forward);
        m.put(R.drawable.msg_edit, R.drawable.ip_fill_msg_edit);
        m.put(R.drawable.msg_delete, R.drawable.ip_fill_msg_delete);
        m.put(R.drawable.msg_translate, R.drawable.ip_fill_msg_translate);
        m.put(R.drawable.msg_download, R.drawable.ip_fill_msg_download);
        m.put(R.drawable.msg_gallery, R.drawable.ip_fill_msg_gallery);
        m.put(R.drawable.msg_camera, R.drawable.ip_fill_msg_camera);
        m.put(R.drawable.msg_pin, R.drawable.ip_fill_msg_pin);
        m.put(R.drawable.msg_unpin, R.drawable.ip_fill_msg_unpin);
        m.put(R.drawable.msg_mute, R.drawable.ip_fill_msg_mute);
        m.put(R.drawable.msg_unmute, R.drawable.ip_fill_msg_unmute);
        m.put(R.drawable.msg_archive, R.drawable.ip_fill_msg_archive);
        m.put(R.drawable.msg_unarchive, R.drawable.ip_fill_msg_archive);
        m.put(R.drawable.msg_archive_hide, R.drawable.ip_fill_msg_archive);
        m.put(R.drawable.msg_folders, R.drawable.ip_fill_msg_folders);
        m.put(R.drawable.msg_addfolder, R.drawable.ip_fill_msg_addfolder);
        m.put(R.drawable.msg_removefolder, R.drawable.ip_fill_msg_delete);
        m.put(R.drawable.msg_groups, R.drawable.ip_fill_msg_groups);
        m.put(R.drawable.msg_channel, R.drawable.ip_fill_msg_channel);
        m.put(R.drawable.msg_contacts, R.drawable.ip_fill_msg_contacts);
        m.put(R.drawable.msg_calls, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.msg_calls_regular, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.msg_callback, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.call, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.msg_videocall, R.drawable.ip_fill_msg_videocall);
        m.put(R.drawable.msg2_videocall, R.drawable.ip_fill_msg_videocall);
        m.put(R.drawable.msg_info, R.drawable.ip_fill_msg_info);
        m.put(R.drawable.msg_share, R.drawable.ip_fill_msg_share);
        m.put(R.drawable.msg_shareout, R.drawable.ip_fill_msg_share);
        m.put(R.drawable.msg_link2, R.drawable.ip_fill_msg_link2);
        m.put(R.drawable.msg_link, R.drawable.ip_fill_msg_link2);
        m.put(R.drawable.msg2_link2, R.drawable.ip_fill_msg_link2);
        m.put(R.drawable.msg_fave, R.drawable.ip_fill_msg_fave);
        m.put(R.drawable.msg_unfave, R.drawable.ip_fill_msg_fave);
        m.put(R.drawable.msg_saved, R.drawable.ip_fill_msg_saved);
        m.put(R.drawable.msg_notifications, R.drawable.ip_fill_msg_notifications);
        m.put(R.drawable.msg2_notifications, R.drawable.ip_fill_msg_notifications);
        m.put(R.drawable.msg_secret, R.drawable.ip_fill_msg_secret);
        m.put(R.drawable.msg2_secret, R.drawable.ip_fill_msg_secret);
        m.put(R.drawable.msg_theme, R.drawable.ip_fill_msg_theme);
        m.put(R.drawable.msg_palette, R.drawable.ip_fill_msg_palette);
        m.put(R.drawable.msg_language, R.drawable.ip_fill_msg_language);
        m.put(R.drawable.msg2_language, R.drawable.ip_fill_msg_language);
        m.put(R.drawable.msg_help, R.drawable.ip_fill_msg_help);
        m.put(R.drawable.msg2_help, R.drawable.ip_fill_msg_help);
        m.put(R.drawable.msg2_ask_question, R.drawable.ip_fill_settings_ask);
        m.put(R.drawable.msg_add, R.drawable.ip_fill_msg_add);
        m.put(R.drawable.msg_qrcode, R.drawable.ip_fill_msg_qrcode);
        m.put(R.drawable.msg_openin, R.drawable.ip_fill_msg_openin);
        m.put(R.drawable.msg_block, R.drawable.ip_fill_msg_block);
        m.put(R.drawable.msg_block2, R.drawable.ip_fill_msg_block);
        m.put(R.drawable.msg2_block2, R.drawable.ip_fill_msg_block);
        m.put(R.drawable.msg_retry, R.drawable.ip_fill_msg_retry);
        m.put(R.drawable.msg_select, R.drawable.ip_fill_msg_select);
        m.put(R.drawable.msg_list, R.drawable.ip_fill_msg_list);
        m.put(R.drawable.filled_button_reply, R.drawable.ip_fill_msg_reply);
        m.put(R.drawable.menu_reply, R.drawable.ip_fill_msg_reply);
        m.put(R.drawable.filled_reply_quote, R.drawable.ip_fill_msg_reply);
        m.put(R.drawable.msg_viewreplies, R.drawable.ip_fill_msg_reply);
        m.put(R.drawable.msg_addcontact, R.drawable.ip_fill_msg_addcontact);
        m.put(R.drawable.msg_contact_add, R.drawable.ip_fill_msg_addcontact);
        m.put(R.drawable.msg_reactions2, R.drawable.ip_fill_msg_reactions2);
        m.put(R.drawable.msg2_reactions2, R.drawable.ip_fill_msg_reactions2);
        m.put(R.drawable.msg_clear, R.drawable.ip_fill_msg_clear);
        m.put(R.drawable.msg_leave, R.drawable.ip_fill_msg_leave);
        m.put(R.drawable.msg_report, R.drawable.ip_fill_msg_report);
        m.put(R.drawable.msg_stats, R.drawable.ip_fill_msg_stats);
        m.put(R.drawable.msg_autodelete, R.drawable.ip_fill_msg_autodelete);
        m.put(R.drawable.msg2_autodelete, R.drawable.ip_fill_msg_autodelete);
        m.put(R.drawable.msg_home, R.drawable.ip_fill_msg_home);
        m.put(R.drawable.msg_markread, R.drawable.ip_fill_msg_markread);
        m.put(R.drawable.msg_markunread, R.drawable.ip_fill_msg_markunread);
        m.put(R.drawable.msg_discussion, R.drawable.ip_fill_tab_chats);
        m.put(R.drawable.msg2_discussion, R.drawable.ip_fill_tab_chats);
        m.put(R.drawable.msg_openprofile, R.drawable.ip_fill_settings_account);
        m.put(R.drawable.msg_admins, R.drawable.ip_fill_msg_admins);
        m.put(R.drawable.msg_topics, R.drawable.ip_fill_msg_topics);
        m.put(R.drawable.msg_viewintopic, R.drawable.ip_fill_msg_topics);
        m.put(R.drawable.msg_mention, R.drawable.ip_fill_msg_mention);
        m.put(R.drawable.msg_customize, R.drawable.ip_fill_msg_customize);
        m.put(R.drawable.msg_voicechat, R.drawable.ip_fill_msg_voicechat);
        m.put(R.drawable.msg_photoeditor, R.drawable.ip_fill_msg_photoeditor);
        m.put(R.drawable.msg_sendfile, R.drawable.ip_fill_tab_files);
        m.put(R.drawable.msg_location, R.drawable.ip_fill_tab_location);
        m.put(R.drawable.msg_contact, R.drawable.ip_fill_settings_account);
        m.put(R.drawable.msg_user_remove, R.drawable.ip_fill_msg_delete);
        m.put(R.drawable.msg_replace, R.drawable.ip_fill_msg_retry);
        m.put(R.drawable.msg_settings_premium, R.drawable.ip_fill_settings_premium);
        m.put(R.drawable.msg_premium_liststar, R.drawable.ip_fill_settings_premium);
        m.put(R.drawable.msg2_data, R.drawable.ip_fill_settings_data);
        m.put(R.drawable.msg2_battery, R.drawable.ip_fill_settings_power);
        m.put(R.drawable.msg2_devices, R.drawable.ip_fill_settings_devices);
        m.put(R.drawable.msg2_folder, R.drawable.ip_fill_msg_folders);
        m.put(R.drawable.msg2_email, R.drawable.ip_fill_msg2_email);
        m.put(R.drawable.msg2_permissions, R.drawable.ip_fill_settings_privacy);
        m.put(R.drawable.msg2_policy, R.drawable.ip_fill_settings_policy);
        m.put(R.drawable.msg2_trending, R.drawable.ip_fill_msg2_trending);
        m.put(R.drawable.msg2_animations, R.drawable.ip_fill_msg_photoeditor);
        m.put(R.drawable.msg2_speech, R.drawable.ip_fill_input_mic);
        m.put(R.drawable.msg2_smile_status, R.drawable.ip_fill_input_smile);
        m.put(R.drawable.msg2_chats_add, R.drawable.ip_fill_msg_add);
        m.put(R.drawable.msg2_call_earpiece, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.player_new_repeatall, R.drawable.ip_fill_player_repeat);
        m.put(R.drawable.player_new_repeatone, R.drawable.ip_fill_player_repeat);
        m.put(R.drawable.player_new_repeat_off, R.drawable.ip_fill_player_repeat);
        m.put(R.drawable.player_new_repeat_reverse, R.drawable.ip_fill_player_repeat);
        m.put(R.drawable.player_new_shuffle, R.drawable.ip_fill_player_shuffle);
        m.put(R.drawable.player_new_shuffle_off, R.drawable.ip_fill_player_shuffle);
        m.put(R.drawable.player_new_repeat_shuffle, R.drawable.ip_fill_player_shuffle);
        m.put(R.drawable.player_new_order, R.drawable.ip_fill_msg_list);
        m.put(R.drawable.calls_speaker, R.drawable.ip_fill_calls_speaker);
        m.put(R.drawable.calls_bluetooth, R.drawable.ip_fill_calls_bluetooth);
        m.put(R.drawable.calls_headphones, R.drawable.ip_fill_calls_headphones);
        m.put(R.drawable.calls_menu_headset, R.drawable.ip_fill_calls_headphones);
        m.put(R.drawable.calls_menu_phone, R.drawable.ip_fill_msg_calls);
        m.put(R.drawable.calls_mute_mini, R.drawable.ip_fill_msg_mute);
        m.put(R.drawable.calls_unmute, R.drawable.ip_fill_input_mic);
        m.put(R.drawable.calls_video, R.drawable.ip_fill_msg_videocall);
        m.put(R.drawable.calls_camera_mini, R.drawable.ip_fill_msg_camera);
        m.put(R.drawable.calls_decline, R.drawable.ip_fill_calls_decline);
        filledVectorMap = m;
        return m;
    }

    @Nullable
    private Bitmap loadBitmapFromArchive(@NonNull File archive, @NonNull String resName) {
        String[] candidates = {
                "icons/" + resName + ".png",
                "icons/" + resName + ".webp",
                resName + ".png",
                resName + ".webp"
        };
        try (ZipFile zip = new ZipFile(archive)) {
            for (String path : candidates) {
                ZipEntry entry = zip.getEntry(path);
                if (entry != null) {
                    try (InputStream is = zip.getInputStream(entry)) {
                        return BitmapFactory.decodeStream(is);
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static String readZipEntryUtf8(ZipFile zip, ZipEntry entry) throws Exception {
        try (InputStream is = zip.getInputStream(entry); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public boolean importPackFile(@NonNull File sourceFile) {
        File dir = getIconPacksDir();
        if (dir == null || !sourceFile.exists()) return false;
        File dst = new File(dir, sourceFile.getName());
        try (FileInputStream in = new FileInputStream(sourceFile); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            getAllPacks(true);
            return true;
        } catch (Throwable t) {
            FileLog.e("LotusIconPackManager.importPackFile", t);
            return false;
        }
    }

    @Nullable
    public IconPackInfo importPackFromUri(@NonNull Context context, @NonNull Uri uri) {
        File dir = getIconPacksDir();
        if (dir == null) return null;
        String fileName = "pack_" + System.currentTimeMillis() + ".lotusicons";
        try (android.database.Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String displayName = cursor.getString(idx);
                    if (!TextUtils.isEmpty(displayName)) {
                        fileName = displayName.replaceAll("[^a-zA-Z0-9._\\-]", "_");
                        String lower = fileName.toLowerCase(Locale.US);
                        if (!lower.endsWith(".lotusicons") && !lower.endsWith(".zip")) {
                            fileName += ".lotusicons";
                        }
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        File dst = new File(dir, fileName);
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(dst)) {
            if (in == null) return null;
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            IconPackInfo parsed = parseCustomPackArchive(dst);
            if (parsed == null) {
                //noinspection ResultOfMethodCallIgnored
                dst.delete();
                return null;
            }
            getAllPacks(true);
            return parsed;
        } catch (Throwable t) {
            FileLog.e("LotusIconPackManager.importPackFromUri", t);
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
            return null;
        }
    }

    @Nullable
    Drawable tryResolveOverlayDrawable(@NonNull Resources baseResources, int resId) {
        if (resId == 0 || isDefaultPackFast()) {
            return null;
        }
        IconPackInfo active = getActivePack();
        if (PACK_DEFAULT.equals(active.id)) {
            return null;
        }
        if (!active.builtIn && active.archiveFile != null && !activeArchiveEntries.isEmpty()) {
            String resName = getResourceNameCached(baseResources, resId);
            if (resName != null && activeArchiveEntries.contains(resName)) {
                String cacheKey = active.id + ":" + resName;
                Bitmap cached = customBitmapCache.get(cacheKey);
                if (cached == null) {
                    String exactPath = activeArchiveEntryPaths.get(resName);
                    cached = exactPath != null
                            ? loadBitmapFromArchiveExact(active.archiveFile, exactPath)
                            : loadBitmapFromArchive(active.archiveFile, resName);
                    if (cached != null) {
                        customBitmapCache.put(cacheKey, cached);
                    }
                }
                if (cached != null) {
                    BitmapDrawable bd = new BitmapDrawable(baseResources, cached);
                    if (active.tintColor != 0) {
                        bd.setColorFilter(new PorterDuffColorFilter(active.tintColor, PorterDuff.Mode.SRC_IN));
                    }
                    return bd;
                }
            }
        }
        return null;
    }

    @Nullable
    private Bitmap loadBitmapFromArchiveExact(@NonNull File archive, @NonNull String entryPath) {
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry entry = zip.getEntry(entryPath);
            if (entry != null) {
                try (InputStream is = zip.getInputStream(entry)) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inDensity = DisplayMetrics.DENSITY_XXHIGH;
                    if (ApplicationLoader.applicationContext != null) {
                        opts.inTargetDensity = ApplicationLoader.applicationContext.getResources().getDisplayMetrics().densityDpi;
                    }
                    return BitmapFactory.decodeStream(is, null, opts);
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    @NonNull
    public Resources wrapResources(@NonNull Resources base) {
        if (base instanceof LotusResourcesWrapper) {
            return base;
        }
        return new LotusResourcesWrapper(base);
    }

    private static final class StyledPackBitmapDrawable extends BitmapDrawable {
        StyledPackBitmapDrawable(Resources res, Bitmap bitmap) {
            super(res, bitmap);
        }
    }

    /**
     * Procedurally restyles any remaining unmapped monochrome Telegram UI icon into the active
     * built-in pack's visual language (Solar Duotone, Minimal Thin, or Soft Filled) using fast
     * alpha-channel morphology, cached in styledBitmapCache.
     */
    @Nullable
    Drawable tryStylizeUnmappedDrawable(@NonNull Resources res, int resId, @Nullable Drawable original) {
        if (original == null || resId == 0 || isDefaultPackFast() || original instanceof StyledPackBitmapDrawable) {
            return original;
        }
        if (original instanceof android.graphics.drawable.NinePatchDrawable
                || original instanceof android.graphics.drawable.ColorDrawable
                || original instanceof android.graphics.drawable.StateListDrawable) {
            return original;
        }
        String activeId = getActivePackId();
        int mode; // 1 = solar duotone, 2 = minimal thin, 3 = soft filled
        if (PACK_SOLAR.equals(activeId) || PACK_WINTER.equals(activeId)) {
            mode = 1;
        } else if (PACK_MINIMAL.equals(activeId)) {
            mode = 2;
        } else if (PACK_FILLED.equals(activeId) || PACK_NEON.equals(activeId)) {
            mode = 3;
        } else {
            return original;
        }
        if (!isIconPackTarget(res, resId)) {
            return original;
        }

        String cacheKey = activeId + "#" + resId;
        Bitmap cached = styledBitmapCache.get(cacheKey);
        if (cached != null && !cached.isRecycled()) {
            StyledPackBitmapDrawable bd = new StyledPackBitmapDrawable(res, cached);
            bd.setTargetDensity(res.getDisplayMetrics());
            return bd;
        }

        int w = original.getIntrinsicWidth();
        int h = original.getIntrinsicHeight();
        if (w <= 4 || h <= 4 || w > 192 || h > 192) {
            return original;
        }

        try {
            Bitmap src = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(src);
            Drawable copy = original.getConstantState() != null ? original.getConstantState().newDrawable(res).mutate() : original;
            copy.setBounds(0, 0, w, h);
            copy.draw(canvas);

            int total = w * h;
            int[] px = new int[total];
            src.getPixels(px, 0, w, 0, 0, w, h);

            // Verify icon is monochrome so colorful artwork/badges are never altered
            int refR = -1, refG = -1, refB = -1;
            int visibleCount = 0;
            for (int i = 0; i < total; i++) {
                int c = px[i];
                int a = (c >>> 24) & 0xFF;
                if (a < 40) continue;
                visibleCount++;
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                if (refR == -1) {
                    refR = r;
                    refG = g;
                    refB = b;
                } else if (Math.abs(r - refR) > 36 || Math.abs(g - refG) > 36 || Math.abs(b - refB) > 36) {
                    src.recycle();
                    iconTargetCache.put(resId, false);
                    return original;
                }
            }
            if (visibleCount < 8) {
                src.recycle();
                return original;
            }

            int[] out = new int[total];
            int baseRgb = ((refR & 0xFF) << 16) | ((refG & 0xFF) << 8) | (refB & 0xFF);
            int radius = w >= 64 ? 2 : 1;

            for (int y = 0; y < h; y++) {
                int rowOff = y * w;
                for (int x = 0; x < w; x++) {
                    int idx = rowOff + x;
                    int a = (px[idx] >>> 24) & 0xFF;
                    int minN = 255;
                    int maxN = 0;
                    for (int dy = -radius; dy <= radius; dy++) {
                        int ny = y + dy;
                        if (ny < 0 || ny >= h) {
                            minN = 0;
                            continue;
                        }
                        int nRow = ny * w;
                        for (int dx = -radius; dx <= radius; dx++) {
                            int nx = x + dx;
                            if (nx < 0 || nx >= w) {
                                minN = 0;
                                continue;
                            }
                            int na = (px[nRow + nx] >>> 24) & 0xFF;
                            if (na < minN) minN = na;
                            if (na > maxN) maxN = na;
                        }
                    }

                    int newA;
                    if (mode == 1) {
                        // Solar Rounded Duotone: crisp 100% outline edge + soft 34% interior fill
                        int edge = Math.max(0, a - minN);
                        int interior = (minN * 88) / 255;
                        newA = Math.min(255, Math.max(edge, interior));
                    } else if (mode == 2) {
                        // Minimal Thin: delicate thin-line contour extraction / stroke thinning
                        int edge = Math.max(0, a - minN);
                        int thinned = (minN * 14) / 255;
                        newA = Math.min(255, Math.max((edge * 230) / 255, thinned));
                    } else {
                        // Soft Filled: fuller rounded bold silhouettes
                        int dilated = (maxN * 215 + a * 40) / 255;
                        newA = Math.min(255, Math.max(a, dilated));
                    }
                    out[idx] = newA > 0 ? ((newA << 24) | baseRgb) : 0;
                }
            }

            Bitmap resultBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            resultBmp.setDensity(res.getDisplayMetrics().densityDpi);
            resultBmp.setPixels(out, 0, w, 0, 0, w, h);
            src.recycle();

            styledBitmapCache.put(cacheKey, resultBmp);
            StyledPackBitmapDrawable bd = new StyledPackBitmapDrawable(res, resultBmp);
            bd.setTargetDensity(res.getDisplayMetrics());
            return bd;
        } catch (Throwable ignore) {
            return original;
        }
    }

    @SuppressWarnings("deprecation")
    private static final class LotusResourcesWrapper extends Resources {
        LotusResourcesWrapper(@NonNull Resources base) {
            super(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration());
        }

        @Override
        public Drawable getDrawable(int id) throws NotFoundException {
            LotusIconPackManager mgr = LotusIconPackManager.getInstance();
            Drawable custom = mgr.tryResolveOverlayDrawable(this, id);
            if (custom != null) {
                return custom;
            }
            int mapped = mgr.resolveMappedDrawableId(id);
            if (mapped != 0) {
                return super.getDrawable(mapped);
            }
            return mgr.tryStylizeUnmappedDrawable(this, id, super.getDrawable(id));
        }

        @Override
        public Drawable getDrawable(int id, @Nullable Theme theme) throws NotFoundException {
            LotusIconPackManager mgr = LotusIconPackManager.getInstance();
            Drawable custom = mgr.tryResolveOverlayDrawable(this, id);
            if (custom != null) {
                return custom;
            }
            int mapped = mgr.resolveMappedDrawableId(id);
            if (mapped != 0) {
                return super.getDrawable(mapped, theme);
            }
            return mgr.tryStylizeUnmappedDrawable(this, id, super.getDrawable(id, theme));
        }

        @Override
        public Drawable getDrawableForDensity(int id, int density) throws NotFoundException {
            LotusIconPackManager mgr = LotusIconPackManager.getInstance();
            Drawable custom = mgr.tryResolveOverlayDrawable(this, id);
            if (custom != null) {
                return custom;
            }
            int mapped = mgr.resolveMappedDrawableId(id);
            if (mapped != 0) {
                return super.getDrawableForDensity(mapped, density);
            }
            return mgr.tryStylizeUnmappedDrawable(this, id, super.getDrawableForDensity(id, density));
        }

        @Override
        public Drawable getDrawableForDensity(int id, int density, @Nullable Theme theme) {
            LotusIconPackManager mgr = LotusIconPackManager.getInstance();
            Drawable custom = mgr.tryResolveOverlayDrawable(this, id);
            if (custom != null) {
                return custom;
            }
            int mapped = mgr.resolveMappedDrawableId(id);
            if (mapped != 0) {
                return super.getDrawableForDensity(mapped, density, theme);
            }
            return mgr.tryStylizeUnmappedDrawable(this, id, super.getDrawableForDensity(id, density, theme));
        }

        @Override
        public void getValue(int id, android.util.TypedValue outValue, boolean resolveRefs) throws NotFoundException {
            int mapped = LotusIconPackManager.getInstance().resolveMappedDrawableId(id);
            super.getValue(mapped != 0 ? mapped : id, outValue, resolveRefs);
        }

        @Override
        public void getValueForDensity(int id, int density, android.util.TypedValue outValue, boolean resolveRefs) throws NotFoundException {
            int mapped = LotusIconPackManager.getInstance().resolveMappedDrawableId(id);
            super.getValueForDensity(mapped != 0 ? mapped : id, density, outValue, resolveRefs);
        }
    }
}
