package org.telegram.utils.lotus.plugins;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DocumentObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SvgHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Asynchronous, non-blocking custom icon & image loader for Lotus Plugins.
 * Supports:
 * 1) User-chosen local override image from device gallery (saved as custom_<id>.png)
 * 2) Inline Base64 data URIs in plugin code (`data:image/png;base64,...`)
 * 3) Remote HTTP/HTTPS image URLs in plugin code (`https://...`), disk-cached with SHA-256
 * 4) Emoji icons (`🐍`, `🔥`, `⚡`) detected cleanly without I/O
 */
public final class LotusPluginIconManager {

    private static final int MAX_ICON_PX = 160;
    private static final int MAX_DOWNLOAD_BYTES = 512 * 1024;
    private static final int HTTP_TIMEOUT_MS = 7000;

    private static volatile LotusPluginIconManager instance;

    private final ConcurrentHashMap<String, Bitmap> memoryCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TLRPC.TL_messages_stickerSet> stickerSetCache = new ConcurrentHashMap<>();
    private final Set<String> stickerInFlight = ConcurrentHashMap.newKeySet();
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private volatile File cachedDir;
    private final java.util.concurrent.atomic.AtomicLong generation = new java.util.concurrent.atomic.AtomicLong(0);

    private LotusPluginIconManager() {
    }

    public long getGeneration() {
        return generation.get();
    }

    public static LotusPluginIconManager getInstance() {
        if (instance == null) {
            synchronized (LotusPluginIconManager.class) {
                if (instance == null) {
                    instance = new LotusPluginIconManager();
                }
            }
        }
        return instance;
    }

    private File getIconsDir() {
        File dir = cachedDir;
        if (dir != null && dir.exists()) {
            return dir;
        }
        dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "lotus_plugins_icons");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        cachedDir = dir;
        return dir;
    }

    private static String safeId(@NonNull String pluginId) {
        return pluginId.replaceAll("[^a-zA-Z0-9_\\-]", "_");
    }

    public File getCustomOverrideFile(@NonNull String pluginId) {
        return new File(getIconsDir(), "custom_" + safeId(pluginId) + ".png");
    }

    public boolean hasCustomOverride(@NonNull String pluginId) {
        File f = getCustomOverrideFile(pluginId);
        return f.isFile() && f.length() > 0;
    }

    /**
     * Checks whether the icon spec is an image source (URL or data URI).
     */
    public static boolean isImageSpec(@Nullable String iconSpec) {
        if (TextUtils.isEmpty(iconSpec)) {
            return false;
        }
        String trimmed = iconSpec.trim();
        return trimmed.startsWith("https://")
                || trimmed.startsWith("http://")
                || trimmed.startsWith("data:image/");
    }

    /**
     * Checks whether the icon spec references a Telegram sticker pack entry,
     * e.g. `"EKCTEPArAM/28"` or `"exteraPlugins/0"`.
     */
    public static boolean isStickerSpec(@Nullable String iconSpec) {
        if (TextUtils.isEmpty(iconSpec) || isImageSpec(iconSpec)) {
            return false;
        }
        String trimmed = iconSpec.trim();
        int slash = trimmed.indexOf('/');
        if (slash <= 1 || slash >= trimmed.length() - 1 || trimmed.indexOf('/', slash + 1) >= 0) {
            return false;
        }
        String pack = trimmed.substring(0, slash);
        String idx = trimmed.substring(slash + 1);
        for (int i = 0; i < pack.length(); i++) {
            char c = pack.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_')) {
                return false;
            }
        }
        for (int i = 0; i < idx.length(); i++) {
            char c = idx.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * Binds a Telegram sticker pack icon (`"short_name/index"`) into a BackupImageView.
     * Supports static WebP, animated Lottie TGS, and WebM video stickers seamlessly.
     * Returns true if immediately bound from cache, or false while asynchronously fetching the sticker set.
     */
    public boolean bindStickerIcon(
            @NonNull BackupImageView imageView,
            @Nullable String iconSpec,
            int sizeDp,
            @Nullable Runnable onLoaded
    ) {
        if (!isStickerSpec(iconSpec)) {
            return false;
        }
        String trimmed = iconSpec.trim();
        int slash = trimmed.indexOf('/');
        String shortName = trimmed.substring(0, slash);
        int index;
        try {
            index = Integer.parseInt(trimmed.substring(slash + 1));
        } catch (Throwable ignore) {
            index = 0;
        }
        final int targetIndex = Math.max(0, index);
        final int account = UserConfig.selectedAccount;
        final String cacheKey = shortName.toLowerCase(java.util.Locale.US);

        TLRPC.TL_messages_stickerSet set = stickerSetCache.get(cacheKey);
        if (set == null) {
            try {
                set = MediaDataController.getInstance(account).getStickerSetByName(shortName);
                if (set != null && set.documents != null && !set.documents.isEmpty()) {
                    stickerSetCache.put(cacheKey, set);
                }
            } catch (Throwable ignore) {
            }
        }
        if (set != null && set.documents != null && !set.documents.isEmpty()) {
            applyStickerDocument(imageView, set, targetIndex, sizeDp);
            if (onLoaded != null) {
                onLoaded.run();
            }
            return true;
        }

        // Fetch sticker pack from Telegram servers asynchronously
        imageView.setTag(org.telegram.messenger.R.id.tag_lotus_sticker_spec, trimmed);
        if (stickerInFlight.add(cacheKey)) {
            TLRPC.TL_messages_getStickerSet req = new TLRPC.TL_messages_getStickerSet();
            TLRPC.TL_inputStickerSetShortName inputSet = new TLRPC.TL_inputStickerSetShortName();
            inputSet.short_name = shortName;
            req.stickerset = inputSet;
            ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
                stickerInFlight.remove(cacheKey);
                if (response instanceof TLRPC.TL_messages_stickerSet) {
                    TLRPC.TL_messages_stickerSet loadedSet = (TLRPC.TL_messages_stickerSet) response;
                    if (loadedSet.documents != null && !loadedSet.documents.isEmpty()) {
                        stickerSetCache.put(cacheKey, loadedSet);
                        AndroidUtilities.runOnUIThread(() -> {
                            Object tag = imageView.getTag(org.telegram.messenger.R.id.tag_lotus_sticker_spec);
                            if (trimmed.equals(tag)) {
                                applyStickerDocument(imageView, loadedSet, targetIndex, sizeDp);
                                if (onLoaded != null) {
                                    onLoaded.run();
                                }
                            }
                            notifyUpdated();
                        });
                    }
                }
            });
        } else {
            // Another request for the same pack is in flight; retry once shortly
            AndroidUtilities.runOnUIThread(() -> {
                TLRPC.TL_messages_stickerSet ready = stickerSetCache.get(cacheKey);
                Object tag = imageView.getTag(org.telegram.messenger.R.id.tag_lotus_sticker_spec);
                if (ready != null && ready.documents != null && !ready.documents.isEmpty() && trimmed.equals(tag)) {
                    applyStickerDocument(imageView, ready, targetIndex, sizeDp);
                    if (onLoaded != null) {
                        onLoaded.run();
                    }
                }
            }, 900);
        }
        return false;
    }

    private static void applyStickerDocument(
            @NonNull BackupImageView imageView,
            @NonNull TLRPC.TL_messages_stickerSet set,
            int index,
            int sizeDp
    ) {
        int clamped = Math.max(0, Math.min(index, set.documents.size() - 1));
        TLRPC.Document doc = set.documents.get(clamped);
        if (doc == null) {
            return;
        }
        String filter = sizeDp + "_" + sizeDp;
        TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(doc.thumbs, 90);
        SvgHelper.SvgDrawable svgThumb = DocumentObject.getSvgThumb(doc, Theme.key_windowBackgroundGray, 0.2f);
        imageView.setImage(
                ImageLocation.getForDocument(doc),
                filter,
                thumb != null ? ImageLocation.getForDocument(thumb, doc) : null,
                filter,
                svgThumb,
                set
        );
    }

    /**
     * Checks whether the icon spec is a short Unicode emoji string (e.g. "🐍", "⚡", "✨").
     */
    public static boolean isEmojiSpec(@Nullable String iconSpec) {
        if (TextUtils.isEmpty(iconSpec) || isImageSpec(iconSpec) || isStickerSpec(iconSpec)) {
            return false;
        }
        String trimmed = iconSpec.trim();
        if (trimmed.length() > 8) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '/' || c == '-') {
                return false;
            }
        }
        return true;
    }

    /**
     * Non-blocking lookup for UI rendering. Returns cached Bitmap immediately if ready,
     * otherwise triggers asynchronous decode/download and fires `lotusPluginsUpdated`.
     */
    @Nullable
    public Bitmap getIconBitmap(@NonNull String pluginId, @Nullable String iconSpec) {
        String customKey = "custom:" + safeId(pluginId);
        Bitmap customBmp = memoryCache.get(customKey);
        if (customBmp != null && !customBmp.isRecycled()) {
            return customBmp;
        }
        File customFile = getCustomOverrideFile(pluginId);
        if (customFile.isFile() && customFile.length() > 0) {
            enqueueLocalDecode(customKey, customFile);
            return null;
        }

        if (!isImageSpec(iconSpec)) {
            return null;
        }
        String spec = iconSpec.trim();
        Bitmap cached = memoryCache.get(spec);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        if (spec.startsWith("data:image/")) {
            enqueueBase64Decode(spec);
        } else {
            enqueueUrlLoad(spec);
        }
        return null;
    }

    public boolean saveCustomIconFromUri(@NonNull Context ctx, @NonNull String pluginId, @NonNull Uri uri) {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (is == null) return false;
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = is.read(buf)) != -1 && total < 4 * 1024 * 1024) {
                out.write(buf, 0, n);
                total += n;
            }
            byte[] raw = out.toByteArray();
            Bitmap bmp = decodeScaledBitmap(raw, MAX_ICON_PX);
            if (bmp == null) return false;

            File dst = getCustomOverrideFile(pluginId);
            try (FileOutputStream fos = new FileOutputStream(dst)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 92, fos);
            }
            memoryCache.put("custom:" + safeId(pluginId), bmp);
            notifyUpdated();
            return true;
        } catch (Throwable t) {
            FileLog.e("LotusPluginIconManager.saveCustomIconFromUri", t);
            return false;
        }
    }

    public void clearCustomIcon(@NonNull String pluginId) {
        String key = "custom:" + safeId(pluginId);
        memoryCache.remove(key);
        File f = getCustomOverrideFile(pluginId);
        if (f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        notifyUpdated();
    }

    private void enqueueLocalDecode(@NonNull String cacheKey, @NonNull File file) {
        if (!inFlight.add(cacheKey)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                Bitmap bmp = decodeScaledFile(file, MAX_ICON_PX);
                if (bmp != null) {
                    memoryCache.put(cacheKey, bmp);
                    notifyUpdated();
                }
            } catch (Throwable t) {
                FileLog.e("LotusPluginIconManager.enqueueLocalDecode", t);
            } finally {
                inFlight.remove(cacheKey);
            }
        });
    }

    private void enqueueBase64Decode(@NonNull String dataUri) {
        if (!inFlight.add(dataUri)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                int comma = dataUri.indexOf(',');
                if (comma > 0 && comma + 1 < dataUri.length()) {
                    byte[] bytes = Base64.decode(dataUri.substring(comma + 1), Base64.DEFAULT);
                    Bitmap bmp = decodeScaledBitmap(bytes, MAX_ICON_PX);
                    if (bmp != null) {
                        memoryCache.put(dataUri, bmp);
                        notifyUpdated();
                    }
                }
            } catch (Throwable t) {
                FileLog.e("LotusPluginIconManager.enqueueBase64Decode", t);
            } finally {
                inFlight.remove(dataUri);
            }
        });
    }

    private void enqueueUrlLoad(@NonNull String urlStr) {
        if (!inFlight.add(urlStr)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            try {
                File cacheFile = new File(getIconsDir(), "url_" + sha256Hex(urlStr) + ".png");
                if (cacheFile.isFile() && cacheFile.length() > 0) {
                    Bitmap diskBmp = decodeScaledFile(cacheFile, MAX_ICON_PX);
                    if (diskBmp != null) {
                        memoryCache.put(urlStr, diskBmp);
                        notifyUpdated();
                        return;
                    }
                }
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(HTTP_TIMEOUT_MS);
                conn.setReadTimeout(HTTP_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "LotusGram/Android");
                if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    byte[] raw;
                    try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                        byte[] buf = new byte[4096];
                        int n;
                        int total = 0;
                        while ((n = in.read(buf)) != -1) {
                            int take = Math.min(n, MAX_DOWNLOAD_BYTES - total);
                            if (take > 0) {
                                out.write(buf, 0, take);
                                total += take;
                            }
                            if (total >= MAX_DOWNLOAD_BYTES) break;
                        }
                        raw = out.toByteArray();
                    }
                    Bitmap bmp = decodeScaledBitmap(raw, MAX_ICON_PX);
                    if (bmp != null) {
                        try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
                            bmp.compress(Bitmap.CompressFormat.PNG, 90, fos);
                        }
                        memoryCache.put(urlStr, bmp);
                        notifyUpdated();
                    }
                }
            } catch (Throwable t) {
                FileLog.e("LotusPluginIconManager.enqueueUrlLoad", t);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
                inFlight.remove(urlStr);
            }
        });
    }

    @Nullable
    private static Bitmap decodeScaledFile(File file, int targetPx) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, targetPx);
        Bitmap raw = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        return centerCropSquare(raw, targetPx);
    }

    @Nullable
    private static Bitmap decodeScaledBitmap(byte[] data, int targetPx) {
        if (data == null || data.length == 0) return null;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, targetPx);
        Bitmap raw = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        return centerCropSquare(raw, targetPx);
    }

    private static int computeSampleSize(int w, int h, int targetPx) {
        int sample = 1;
        int minDim = Math.min(w, h);
        while (minDim / (sample * 2) >= targetPx) {
            sample *= 2;
        }
        return sample;
    }

    @Nullable
    private static Bitmap centerCropSquare(@Nullable Bitmap src, int maxPx) {
        if (src == null) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        int side = Math.min(w, h);
        if (side <= 0) return src;
        int x = (w - side) / 2;
        int y = (h - side) / 2;
        Bitmap cropped = (w == h) ? src : Bitmap.createBitmap(src, x, y, side, side);
        if (cropped != src) {
            src.recycle();
        }
        if (cropped.getWidth() > maxPx) {
            Bitmap scaled = Bitmap.createScaledBitmap(cropped, maxPx, maxPx, true);
            if (scaled != cropped) {
                cropped.recycle();
            }
            return scaled;
        }
        return cropped;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(Math.abs(input.hashCode()));
        }
    }

    private void notifyUpdated() {
        generation.incrementAndGet();
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusPluginsUpdated)
        );
    }
}
