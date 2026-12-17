package org.telegram.utils.lotus;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fetches, caches (ETag + disk), and renders LotusGram server-side profile badges.
 */
public final class LotusBadgesController {

    public static final String BADGES_API_URL = "https://195-62-49-251.sslip.io/api/v1/badges";

    private static final String PREFS_NAME = "lotus_badges_cache";
    private static final String KEY_ETAG = "etag";
    private static final String KEY_JSON = "json";
    private static final String KEY_LAST_SYNC = "last_sync_ms";
    private static final long SYNC_INTERVAL_MS = 60 * 1000L; // 60s debounce (ETag 304 keeps traffic tiny)
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 8000;

    public static final class BadgeInfo {
        public final long peerId;
        @NonNull
        public final String iconUrl;
        @NonNull
        public final String iconName;
        @NonNull
        public final String title;
        @NonNull
        public final String description;
        public final long updatedAt;

        public BadgeInfo(
                long peerId,
                @NonNull String iconUrl,
                @NonNull String iconName,
                @NonNull String title,
                @NonNull String description,
                long updatedAt
        ) {
            this.peerId = peerId;
            this.iconUrl = iconUrl;
            this.iconName = iconName;
            this.title = title;
            this.description = description;
            this.updatedAt = updatedAt;
        }
    }

    private static volatile LotusBadgesController instance;

    private final ConcurrentHashMap<Long, BadgeInfo> badges = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Bitmap> iconBitmaps = new ConcurrentHashMap<>();
    private final Set<String> downloadingIcons = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private volatile long lastSyncMs;
    private volatile String cachedEtag;
    private volatile File cachedIconsDir;

    private LotusBadgesController() {
        Utilities.globalQueue.postRunnable(this::loadFromPrefsAsync);
    }

    public static LotusBadgesController getInstance() {
        if (instance == null) {
            synchronized (LotusBadgesController.class) {
                if (instance == null) {
                    instance = new LotusBadgesController();
                }
            }
        }
        return instance;
    }

    private SharedPreferences getPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private File getIconsDir() {
        File dir = cachedIconsDir;
        if (dir != null && dir.exists()) {
            return dir;
        }
        dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "lotus_badges_icons");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        cachedIconsDir = dir;
        return dir;
    }

    private void loadFromPrefsAsync() {
        try {
            SharedPreferences prefs = getPrefs();
            cachedEtag = prefs.getString(KEY_ETAG, null);
            lastSyncMs = prefs.getLong(KEY_LAST_SYNC, 0L);
            String json = prefs.getString(KEY_JSON, null);
            if (!TextUtils.isEmpty(json)) {
                parseBadgesJson(json);
                prewarmCachedIconsFromDisk();
                if (!badges.isEmpty()) {
                    notifyBadgesUpdated();
                }
            }
        } catch (Throwable t) {
            FileLog.e("LotusBadgesController.loadFromPrefsAsync", t);
        }
    }

    private void prewarmCachedIconsFromDisk() {
        if (badges.isEmpty()) {
            return;
        }
        int decodedCount = 0;
        for (BadgeInfo info : badges.values()) {
            if (info == null || TextUtils.isEmpty(info.iconUrl)) continue;
            if (iconBitmaps.containsKey(info.iconUrl)) continue;
            if (decodedCount >= 64) break;
            try {
                File file = getIconCacheFile(info.iconUrl);
                if (file.isFile() && file.length() > 0) {
                    Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
                    if (bmp != null) {
                        iconBitmaps.put(info.iconUrl, bmp);
                        decodedCount++;
                    }
                }
            } catch (Throwable ignore) {
            }
        }
    }

    private void parseBadgesJson(@NonNull String raw) throws Exception {
        JSONObject root = new JSONObject(raw);
        JSONObject map = root.optJSONObject("badges");
        ConcurrentHashMap<Long, BadgeInfo> parsed = new ConcurrentHashMap<>();
        if (map != null) {
            Iterator<String> it = map.keys();
            while (it.hasNext()) {
                String key = it.next();
                try {
                    long peerId = Long.parseLong(key);
                    JSONObject obj = map.optJSONObject(key);
                    if (obj == null) continue;
                    String iconUrl = obj.optString("icon", "");
                    if (TextUtils.isEmpty(iconUrl)) continue;
                    String iconName = obj.optString("icon_name", "");
                    String title = obj.optString("title", "LotusGram");
                    String description = obj.optString("description", "");
                    long updatedAt = obj.optLong("updated_at", 0L);
                    parsed.put(peerId, new BadgeInfo(peerId, iconUrl, iconName, title, description, updatedAt));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        for (Long existingKey : badges.keySet()) {
            if (!parsed.containsKey(existingKey)) {
                badges.remove(existingKey);
            }
        }
        badges.putAll(parsed);
    }

    public void syncIfNeeded(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && lastSyncMs > 0 && (now - lastSyncMs) < SYNC_INTERVAL_MS) {
            return;
        }
        if (!syncing.compareAndSet(false, true)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            try {
                if (!force && lastSyncMs > 0 && (System.currentTimeMillis() - lastSyncMs) < SYNC_INTERVAL_MS) {
                    return;
                }
                URL url = new URL(BADGES_API_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setUseCaches(false);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", "LotusGram/Android");
                if (!TextUtils.isEmpty(cachedEtag)) {
                    conn.setRequestProperty("If-None-Match", cachedEtag);
                }

                int code = conn.getResponseCode();
                long syncedAt = System.currentTimeMillis();
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    lastSyncMs = syncedAt;
                    getPrefs().edit().putLong(KEY_LAST_SYNC, syncedAt).apply();
                    return;
                }
                if (code == HttpURLConnection.HTTP_OK) {
                    String body = readStreamUtf8(conn.getInputStream());
                    String newEtag = conn.getHeaderField("ETag");
                    parseBadgesJson(body);
                    prewarmCachedIconsFromDisk();
                    cachedEtag = newEtag;
                    lastSyncMs = syncedAt;
                    getPrefs().edit()
                            .putString(KEY_JSON, body)
                            .putString(KEY_ETAG, newEtag)
                            .putLong(KEY_LAST_SYNC, syncedAt)
                            .apply();
                    notifyBadgesUpdated();
                }
            } catch (Throwable t) {
                FileLog.e("LotusBadgesController.syncIfNeeded", t);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
                syncing.set(false);
            }
        });
    }

    @Nullable
    public BadgeInfo getBadgeForUser(long userId) {
        if (userId == 0 || badges.isEmpty()) return null;
        return badges.get(userId);
    }

    @Nullable
    public BadgeInfo getBadgeForChat(long chatId) {
        if (chatId == 0 || badges.isEmpty()) return null;
        long abs = Math.abs(chatId);
        BadgeInfo info = badges.get(-abs);
        if (info != null) return info;
        // Support Telegram Bot API supergroup/channel IDs (-100xxxxxxxxxx)
        info = badges.get(-1000000000000L - abs);
        if (info != null) return info;
        return badges.get(abs);
    }

    @Nullable
    public Bitmap getSupporterPreview() {
        for (BadgeInfo info : badges.values()) {
            if (("sup".equalsIgnoreCase(info.iconName) || "supporter".equalsIgnoreCase(info.iconName))
                    && !TextUtils.isEmpty(info.iconUrl)) {
                return getBadgeBitmap(info);
            }
        }
        return null;
    }

    @Nullable
    public Bitmap getBadgeBitmap(@Nullable BadgeInfo badge) {
        if (badge == null || TextUtils.isEmpty(badge.iconUrl)) {
            return null;
        }
        Bitmap cached = iconBitmaps.get(badge.iconUrl);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        enqueueIconLoadOrDownload(badge.iconUrl);
        return null;
    }

    @Nullable
    public Drawable getBadgeDrawable(@Nullable BadgeInfo badge, int sizeDp) {
        Bitmap bmp = getBadgeBitmap(badge);
        if (bmp == null) {
            return null;
        }
        int px = AndroidUtilities.dp(sizeDp);
        return new SizedBadgeDrawable(bmp, px);
    }

    private void enqueueIconLoadOrDownload(@NonNull String iconUrl) {
        if (!downloadingIcons.add(iconUrl)) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            try {
                Bitmap already = iconBitmaps.get(iconUrl);
                if (already != null && !already.isRecycled()) {
                    return;
                }
                File cacheFile = getIconCacheFile(iconUrl);
                if (cacheFile.isFile() && cacheFile.length() > 0) {
                    Bitmap diskBmp = BitmapFactory.decodeFile(cacheFile.getAbsolutePath());
                    if (diskBmp != null) {
                        iconBitmaps.put(iconUrl, diskBmp);
                        notifyBadgesUpdated();
                        return;
                    }
                }
                URL url = new URL(iconUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setRequestProperty("User-Agent", "LotusGram/Android");
                if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    byte[] bytes = readStreamBytes(conn.getInputStream());
                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (bmp != null) {
                        try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
                            fos.write(bytes);
                        }
                        iconBitmaps.put(iconUrl, bmp);
                        notifyBadgesUpdated();
                    }
                }
            } catch (Throwable t) {
                FileLog.e("LotusBadgesController.loadOrDownloadIcon", t);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
                downloadingIcons.remove(iconUrl);
            }
        });
    }

    private File getIconCacheFile(@NonNull String iconUrl) {
        return new File(getIconsDir(), sha256Hex(iconUrl) + ".png");
    }

    private static void notifyBadgesUpdated() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusBadgesUpdated)
        );
    }

    private static boolean isRussianLocale() {
        try {
            String lang = LocaleController.getInstance().getCurrentLocale().getLanguage();
            return "ru".equalsIgnoreCase(lang) || "uk".equalsIgnoreCase(lang) || "be".equalsIgnoreCase(lang);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void showBadgeDialog(@Nullable BaseFragment fragment, @Nullable BadgeInfo badge) {
        if (fragment == null || badge == null || fragment.getParentActivity() == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        boolean ru = isRussianLocale();

        String roleKey = badge.iconName.toLowerCase();
        int accentStart;
        int accentEnd;
        int titleAccent;
        String rolePill;
        String titleRoleWord;
        String defaultSubtitle;
        String roleDetails;

        switch (roleKey) {
            case "dev":
                accentStart = 0xFFF472B6;
                accentEnd = 0xFF9C5BFF;
                titleAccent = 0xFFF472B6;
                rolePill = ru ? "✦  РАЗРАБОТЧИК" : "✦  DEVELOPER";
                titleRoleWord = ru ? "Разработчик" : "Developer";
                defaultSubtitle = ru ? "Создатель LotusGram" : "LotusGram Creator";
                roleDetails = ru
                        ? "Участник основной команды разработки LotusGram. Создаёт новые функции, оптимизирует клиент и поддерживает обновления."
                        : "Core member of the LotusGram development team. Builds new features, optimizes performance, and maintains releases.";
                break;
            case "test":
                accentStart = 0xFF2DD4BF;
                accentEnd = 0xFF2FA8E0;
                titleAccent = 0xFF34D399;
                rolePill = ru ? "✦  БЕТА-ТЕСТЕР" : "✦  BETA TESTER";
                titleRoleWord = ru ? "Бета-тестер" : "Beta Tester";
                defaultSubtitle = ru ? "Участник закрытого бета-тестирования LotusGram" : "LotusGram closed beta tester";
                roleDetails = ru
                        ? "Участник закрытого бета-тестирования LotusGram. Проверяет ранние сборки, ищет баги и помогает делать клиент стабильнее."
                        : "Member of the LotusGram closed beta program. Tests early builds, finds bugs, and helps make the client more stable.";
                break;
            case "supporter":
            case "sup":
                accentStart = 0xFFF9A8D4;
                accentEnd = 0xFFEC4899;
                titleAccent = 0xFFF472B6;
                rolePill = "✦  Supporter";
                titleRoleWord = "Supporter";
                defaultSubtitle = ru ? "Поддерживает развитие LotusGram" : "Supports LotusGram development";
                roleDetails = LocaleController.getString(R.string.LotusSupportBadgeDetails);
                break;
            default:
                accentStart = 0xFFE974B4;
                accentEnd = 0xFF9C5BFF;
                titleAccent = 0xFFE974B4;
                rolePill = "✦  LOTUSGRAM";
                titleRoleWord = null;
                defaultSubtitle = "";
                roleDetails = ru
                        ? "Официальная серверная метка сообщества LotusGram."
                        : "Official LotusGram community server badge.";
                break;
        }

        int sheetBg = Theme.getColor(Theme.key_dialogBackground, resourcesProvider);
        int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider);
        int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, resourcesProvider);
        boolean isDark = ColorUtils.calculateLuminance(sheetBg) < 0.45;
        int effectiveAccentText = isDark ? titleAccent : ColorUtils.blendARGB(accentEnd, Color.BLACK, 0.12f);

        BottomSheet.Builder builder = new BottomSheet.Builder(context, false, resourcesProvider);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(AndroidUtilities.dp(22), AndroidUtilities.dp(10), AndroidUtilities.dp(22), AndroidUtilities.dp(20));

        // Top drag handle
        View handle = new View(context);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setCornerRadius(AndroidUtilities.dp(2));
        handleBg.setColor(ColorUtils.setAlphaComponent(textSecondary, 85));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(AndroidUtilities.dp(38), AndroidUtilities.dp(4));
        handleLp.bottomMargin = AndroidUtilities.dp(20);
        root.addView(handle, handleLp);

        // Squircle hero medallion (rounded square matching mockup)
        FrameLayout heroFrame = new FrameLayout(context);
        GradientDrawable squircle = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{
                        ColorUtils.setAlphaComponent(accentStart, isDark ? 68 : 44),
                        ColorUtils.setAlphaComponent(accentEnd, isDark ? 48 : 28)
                }
        );
        squircle.setCornerRadius(AndroidUtilities.dp(24));
        squircle.setStroke(AndroidUtilities.dp(1.2f), ColorUtils.setAlphaComponent(accentStart, isDark ? 150 : 110));
        heroFrame.setBackground(squircle);

        Bitmap bmp = getInstance().getBadgeBitmap(badge);
        ImageView iconView = new ImageView(context);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (bmp != null) {
            iconView.setImageBitmap(bmp);
        }
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(AndroidUtilities.dp(58), AndroidUtilities.dp(58), Gravity.CENTER);
        heroFrame.addView(iconView, iconLp);

        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(AndroidUtilities.dp(96), AndroidUtilities.dp(96));
        heroLp.bottomMargin = AndroidUtilities.dp(16);
        root.addView(heroFrame, heroLp);

        heroFrame.setScaleX(0.84f);
        heroFrame.setScaleY(0.84f);
        heroFrame.setAlpha(0f);
        heroFrame.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(320)
                .setInterpolator(new OvershootInterpolator(1.4f))
                .start();

        // Role pill chip
        TextView pillView = new TextView(context);
        pillView.setText(rolePill);
        pillView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        pillView.setTypeface(AndroidUtilities.bold());
        pillView.setLetterSpacing(0.06f);
        pillView.setTextColor(effectiveAccentText);
        pillView.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(5), AndroidUtilities.dp(14), AndroidUtilities.dp(5));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(AndroidUtilities.dp(20));
        pillBg.setColor(ColorUtils.setAlphaComponent(accentStart, isDark ? 34 : 26));
        pillBg.setStroke(AndroidUtilities.dp(1), ColorUtils.setAlphaComponent(accentStart, isDark ? 115 : 85));
        pillView.setBackground(pillBg);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        pillLp.bottomMargin = AndroidUtilities.dp(12);
        root.addView(pillView, pillLp);

        // Two-tone Title ("LotusGram " + colored role)
        TextView titleView = new TextView(context);
        SpannableStringBuilder titleSpan = new SpannableStringBuilder();
        if (titleRoleWord != null) {
            titleSpan.append("LotusGram ");
            int start = titleSpan.length();
            titleSpan.append(titleRoleWord);
            titleSpan.setSpan(new ForegroundColorSpan(effectiveAccentText), start, titleSpan.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else {
            String customTitle = TextUtils.isEmpty(badge.title) ? "LotusGram" : badge.title;
            titleSpan.append(customTitle);
            int lastSpace = customTitle.lastIndexOf(' ');
            if (lastSpace > 0 && lastSpace + 1 < customTitle.length()) {
                titleSpan.setSpan(new ForegroundColorSpan(effectiveAccentText), lastSpace + 1, customTitle.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        titleView.setText(titleSpan);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextColor(textPrimary);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        String subtitleText = !TextUtils.isEmpty(badge.description) ? badge.description : defaultSubtitle;
        titleLp.bottomMargin = TextUtils.isEmpty(subtitleText) ? AndroidUtilities.dp(16) : AndroidUtilities.dp(6);
        root.addView(titleView, titleLp);

        // Subtitle
        if (!TextUtils.isEmpty(subtitleText)) {
            TextView descView = new TextView(context);
            descView.setText(subtitleText);
            descView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            descView.setGravity(Gravity.CENTER);
            descView.setLineSpacing(AndroidUtilities.dp(2), 1f);
            descView.setTextColor(textSecondary);
            LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            descLp.bottomMargin = AndroidUtilities.dp(16);
            root.addView(descView, descLp);
        }

        // Clean Info Card with subtle corner lotus watermark
        FrameLayout card = new FrameLayout(context);
        final float cardRadius = AndroidUtilities.dp(18);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(cardRadius);
        cardBg.setColor(ColorUtils.setAlphaComponent(accentStart, isDark ? 18 : 14));
        cardBg.setStroke(AndroidUtilities.dp(1f), ColorUtils.setAlphaComponent(accentStart, isDark ? 80 : 55));
        card.setBackground(cardBg);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cardRadius);
            }
        });

        if (bmp != null) {
            ImageView watermark = new ImageView(context);
            watermark.setImageBitmap(bmp);
            watermark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            watermark.setAlpha(isDark ? 0.10f : 0.12f);
            FrameLayout.LayoutParams wmLp = new FrameLayout.LayoutParams(
                    AndroidUtilities.dp(92),
                    AndroidUtilities.dp(92),
                    Gravity.BOTTOM | Gravity.END
            );
            wmLp.rightMargin = -AndroidUtilities.dp(12);
            wmLp.bottomMargin = -AndroidUtilities.dp(18);
            card.addView(watermark, wmLp);
        }

        TextView detailsView = new TextView(context);
        detailsView.setText(roleDetails);
        detailsView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        detailsView.setLineSpacing(AndroidUtilities.dp(3f), 1f);
        detailsView.setTextColor(ColorUtils.setAlphaComponent(textPrimary, 235));
        detailsView.setPadding(AndroidUtilities.dp(18), AndroidUtilities.dp(16), AndroidUtilities.dp(18), AndroidUtilities.dp(16));
        card.addView(detailsView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        ));

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        cardLp.bottomMargin = AndroidUtilities.dp(18);
        root.addView(card, cardLp);

        // Full-width pill gradient button
        TextView button = new TextView(context);
        button.setText(ru ? "Понятно" : LocaleController.getString(R.string.OK));
        button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        button.setTypeface(AndroidUtilities.bold());
        button.setGravity(Gravity.CENTER);
        button.setTextColor(Color.WHITE);
        GradientDrawable btnBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{accentStart, accentEnd}
        );
        btnBg.setCornerRadius(AndroidUtilities.dp(25));
        button.setBackground(btnBg);
        button.setClickable(true);

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                AndroidUtilities.dp(50)
        );
        root.addView(button, btnLp);

        builder.setCustomView(root);
        BottomSheet sheet = builder.create();
        button.setOnClickListener(v -> sheet.dismiss());
        fragment.showDialog(sheet);
    }

    private static byte[] readStreamBytes(InputStream is) throws Exception {
        try (InputStream in = is; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String readStreamUtf8(InputStream is) throws Exception {
        return new String(readStreamBytes(is), StandardCharsets.UTF_8);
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
            return String.valueOf(input.hashCode());
        }
    }

    private static final class SizedBadgeDrawable extends BitmapDrawable {
        private final int sizePx;

        SizedBadgeDrawable(@NonNull Bitmap bitmap, int sizePx) {
            super(ApplicationLoader.applicationContext.getResources(), bitmap);
            this.sizePx = sizePx;
            setFilterBitmap(true);
            setAntiAlias(true);
        }

        @Override
        public int getIntrinsicWidth() {
            return sizePx;
        }

        @Override
        public int getIntrinsicHeight() {
            return sizePx;
        }
    }
}
