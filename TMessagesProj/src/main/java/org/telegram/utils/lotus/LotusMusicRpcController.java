package org.telegram.utils.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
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
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.ImageReceiver;
import org.telegram.tgnet.TLRPC;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.lotus.LotusExpressiveEffects;
import org.telegram.ui.Components.lotus.LotusLyricLineView;
import org.telegram.ui.Components.lotus.LotusFlowerView;
import org.telegram.utils.settings.SharedSettings;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LotusGram Music RPC ("Now Playing"): tracks both in-app Telegram playback and external
 * Android MediaSessions, syncs live playback state with the LotusGram server, and renders
 * an interactive bottom sheet when tapping a user's Now Playing pill in their profile.
 */
public final class LotusMusicRpcController implements NotificationCenter.NotificationCenterDelegate {

    public static final String RPC_BASE_URL = "https://195-62-49-251.sslip.io/api/v1/rpc";

    private static final String PREFS_NAME = "lotus_music_rpc";
    private static final String KEY_CLIENT_TOKEN = "client_token";
    private static final long CACHE_TTL_MS = 10_000L;
    private static final long TRACK_ACTIVE_TTL_MS = 120_000L;
    private static final long HEARTBEAT_INTERVAL_MS = 40_000L;

    public static final class TrackInfo {
        public final long userId;
        public final String title;
        public final String artist;
        public final String source;
        public final long durationMs;
        public final long positionMs;
        public final boolean playing;
        public final long fetchedElapsedMs;
        @Nullable public final String coverUrl;
        @Nullable public final String previewUrl;
        @Nullable public final Bitmap localArtwork;

        public TrackInfo(
                long userId,
                String title,
                String artist,
                String source,
                long durationMs,
                long positionMs,
                boolean playing,
                long fetchedElapsedMs,
                @Nullable String coverUrl,
                @Nullable String previewUrl,
                @Nullable Bitmap localArtwork
        ) {
            this.userId = userId;
            this.title = title != null ? title : "";
            this.artist = artist != null ? artist : "";
            this.source = !TextUtils.isEmpty(source) ? source : "telegram";
            this.durationMs = Math.max(0L, durationMs);
            this.positionMs = Math.max(0L, positionMs);
            this.playing = playing;
            this.fetchedElapsedMs = fetchedElapsedMs;
            this.coverUrl = coverUrl;
            this.previewUrl = previewUrl;
            this.localArtwork = localArtwork;
        }

        public boolean isActive() {
            if (!playing || TextUtils.isEmpty(title)) {
                return false;
            }
            return (SystemClock.elapsedRealtime() - fetchedElapsedMs) < TRACK_ACTIVE_TTL_MS;
        }

        public long getLivePositionMs() {
            if ("telegram".equals(source) && userId == getInstance().getCurrentSelfUserId()) {
                try {
                    MediaController mc = MediaController.getInstance();
                    MessageObject obj = mc.getPlayingMessageObject();
                    if (obj != null && obj.isMusic()
                            && TextUtils.equals(artist, obj.getMusicAuthor() != null ? obj.getMusicAuthor().trim() : "")
                            && TextUtils.equals(title, obj.getMusicTitle() != null ? obj.getMusicTitle().trim() : "")) {
                        double durSec = obj.getDuration();
                        if (durSec > 0 && obj.audioProgress >= 0f) {
                            long exact = Math.round(obj.audioProgress * durSec * 1000.0);
                            return durationMs > 0 ? Math.min(durationMs, exact) : exact;
                        }
                        long secMs = Math.max(0L, obj.audioProgressSec * 1000L);
                        return durationMs > 0 ? Math.min(durationMs, secMs) : secMs;
                    }
                } catch (Throwable ignore) {
                }
            }
            if (!playing) {
                return positionMs;
            }
            long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - fetchedElapsedMs);
            long live = positionMs + elapsed;
            return durationMs > 0 ? Math.min(durationMs, live) : live;
        }

        public String getDisplayLabel() {
            if (!TextUtils.isEmpty(artist)) {
                return artist + " — " + title;
            }
            return title;
        }

        public String getSourceDisplayName() {
            switch (source) {
                case "spotify": return "Spotify";
                case "yandex": return "Яндекс Музыка";
                case "youtube_music": return "YouTube Music";
                case "youtube": return "YouTube";
                case "soundcloud": return "SoundCloud";
                case "vk": return "VK Музыка";
                case "apple_music": return "Apple Music";
                case "deezer": return "Deezer";
                case "zvuk": return "Звук";
                case "telegram": return "LotusGram";
                default: return "Music";
            }
        }
    }

    private static final class CacheEntry {
        @Nullable final TrackInfo track;
        final long fetchedAtElapsedMs;

        CacheEntry(@Nullable TrackInfo track, long fetchedAtElapsedMs) {
            this.track = track;
            this.fetchedAtElapsedMs = fetchedAtElapsedMs;
        }
    }

    private static volatile LotusMusicRpcController instance;

    // Keep /update and /clear ordered even when a skip or pause races a slow request.
    private final org.telegram.messenger.DispatchQueue writes = new org.telegram.messenger.DispatchQueue("LotusRpcWrites");
    private final ConcurrentHashMap<Long, Boolean> fetching = new ConcurrentHashMap<>();
    private volatile long publishGeneration;
    private int retryAttempt;
    private final Runnable retryPublish = () -> {
        TrackInfo current = resolveActiveSelfTrack();
        if (current != null && current.userId == getCurrentSelfUserId() && shouldPublishSelfTrack()) {
            publishTrackAsync(current, true);
        }
    };

    private final ConcurrentHashMap<Long, CacheEntry> remoteCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Bitmap> coverMemoryCache = new ConcurrentHashMap<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private volatile boolean initialized;
    private String clientToken;
    @Nullable private TrackInfo selfTelegramTrack;
    @Nullable private TrackInfo selfExternalTrack;
    @Nullable private TrackInfo lastPublishedTrack;
    private long lastPublishedAtElapsedMs;

    private final Runnable heartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            // Refresh the local position and TTL even for songs longer than two minutes.
            if (selfTelegramTrack != null && shouldPublishSelfTrack()) {
                syncFromTelegramPlayer(true);
                return;
            }
            TrackInfo active = resolveActiveSelfTrack();
            if (active != null && active.isActive() && shouldPublishSelfTrack()) {
                publishTrackAsync(active, true);
                uiHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS);
            }
        }
    };

    public static boolean hasInstance() {
        return instance != null;
    }

    public static LotusMusicRpcController getInstance() {
        if (instance == null) {
            synchronized (LotusMusicRpcController.class) {
                if (instance == null) {
                    instance = new LotusMusicRpcController();
                }
            }
        }
        return instance;
    }

    private LotusMusicRpcController() {
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void init() {
        if (initialized) return;
        synchronized (this) {
            if (initialized) return;
            initialized = true;
            clientToken = loadOrCreateClientToken();
            NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusGhostUpdated);
            for (int a : UserConfig.getKnownActiveSlots()) {
                NotificationCenter nc = NotificationCenter.getInstance(a);
                nc.addObserver(this, NotificationCenter.messagePlayingDidStart);
                nc.addObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
                nc.addObserver(this, NotificationCenter.messagePlayingDidReset);
                nc.addObserver(this, NotificationCenter.messagePlayingDidSeek);
            }
            syncFromTelegramPlayer();
        }
    }

    private String loadOrCreateClientToken() {
        try {
            SharedPreferences prefs = ApplicationLoader.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String token = prefs.getString(KEY_CLIENT_TOKEN, null);
            if (TextUtils.isEmpty(token)) {
                token = UUID.randomUUID().toString().replace("-", "");
                prefs.edit().putString(KEY_CLIENT_TOKEN, token).apply();
            }
            return token;
        } catch (Throwable ignore) {
            return UUID.randomUUID().toString().replace("-", "");
        }
    }

    private long getCurrentSelfUserId() {
        int account = UserConfig.selectedAccount;
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            account = 0;
        }
        return UserConfig.getInstance(account).getClientUserId();
    }

    private boolean shouldPublishSelfTrack() {
        if (!SharedSettings.musicRpcEnabled.get()) {
            return false;
        }
        if (SharedSettings.musicRpcHideInGhost.get()) {
            int account = UserConfig.selectedAccount;
            if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
                account = 0;
            }
            GhostController gc = GhostController.getInstance();
            int scope = gc.resolveEffectiveScope(account);
            if (gc.isGhostMasterEnabled(scope) || gc.getActiveCount(scope) > 0) {
                return false;
            }
        }
        return getCurrentSelfUserId() > 0;
    }

    public void onSettingsChanged() {
        init();
        LotusMediaRpcService.refresh(ApplicationLoader.applicationContext);
        if (!shouldPublishSelfTrack()) {
            if (!SharedSettings.musicRpcEnabled.get()) selfExternalTrack = null;
            clearPublishedTrackAsync();
        } else {
            syncFromTelegramPlayer();
            if (selfTelegramTrack == null) refreshSelfBroadcast(true);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.lotusGhostUpdated) {
            onSettingsChanged();
            return;
        }
        if (id == NotificationCenter.messagePlayingDidSeek) {
            syncFromTelegramPlayer(true);
        } else if (id == NotificationCenter.messagePlayingDidStart
                || id == NotificationCenter.messagePlayingPlayStateChanged
                || id == NotificationCenter.messagePlayingDidReset) {
            syncFromTelegramPlayer(false);
        }
    }

    public void syncFromTelegramPlayer() {
        syncFromTelegramPlayer(false);
    }

    public void syncFromTelegramPlayer(boolean forceNetwork) {
        MediaController mc = MediaController.getInstance();
        MessageObject playingObj = mc.getPlayingMessageObject();
        long selfId = getCurrentSelfUserId();
        if (playingObj != null && playingObj.isMusic() && !mc.isMessagePaused() && selfId > 0) {
            String title = playingObj.getMusicTitle();
            String artist = playingObj.getMusicAuthor();
            long durationMs = Math.max(0L, (long) (playingObj.getDuration() * 1000.0));
            long positionMs = durationMs > 0 && playingObj.audioProgress > 0f
                    ? Math.round(playingObj.audioProgress * durationMs)
                    : Math.max(0L, playingObj.audioProgressSec * 1000L);
            Bitmap tgCover = null;
            try {
                org.telegram.messenger.audioinfo.AudioInfo audioInfo = mc.getAudioInfo();
                if (audioInfo != null) {
                    tgCover = audioInfo.getCover();
                    if (tgCover == null) {
                        tgCover = audioInfo.getSmallCover();
                    }
                }
            } catch (Throwable ignore) {
            }
            if (!TextUtils.isEmpty(title)) {
                selfTelegramTrack = new TrackInfo(
                        selfId,
                        title.trim(),
                        artist != null ? artist.trim() : "",
                        "telegram",
                        durationMs,
                        positionMs,
                        true,
                        SystemClock.elapsedRealtime(),
                        null,
                        null,
                        tgCover
                );
                refreshSelfBroadcast(forceNetwork);
                return;
            }
        }
        if (selfTelegramTrack != null) {
            selfTelegramTrack = null;
            refreshSelfBroadcast(false);
        }
    }

    public void onExternalPlaybackChanged(
            String title,
            String artist,
            String source,
            long durationMs,
            long positionMs,
            boolean playing,
            @Nullable Bitmap artwork
    ) {
        init();
        long selfId = getCurrentSelfUserId();
        if (selfId <= 0 || !playing || TextUtils.isEmpty(title)) {
            onExternalPlaybackStopped();
            return;
        }
        // A stale Telegram session must not mask a newly active external player.
        if (selfTelegramTrack != null) {
            MediaController media = MediaController.getInstance();
            MessageObject current = media.getPlayingMessageObject();
            if (current == null || !current.isMusic() || media.isMessagePaused()) selfTelegramTrack = null;
        }
        TrackInfo previous = selfExternalTrack;
        if (positionMs < 0 && previous != null && previous.userId == selfId
                && previous.title.equals(title.trim()) && TextUtils.equals(previous.source, source)
                && TextUtils.equals(previous.artist, artist == null ? "" : artist.trim())) {
            positionMs = previous.getLivePositionMs();
        }
        positionMs = Math.max(0L, positionMs);
        selfExternalTrack = new TrackInfo(
                selfId,
                title.trim(),
                artist != null ? artist.trim() : "",
                source,
                durationMs,
                positionMs,
                true,
                SystemClock.elapsedRealtime(),
                null,
                null,
                artwork
        );
        // A periodic confirmation renews the local TTL without postponing the network heartbeat.
        if (sameTrack(previous, selfExternalTrack) && previous.isActive()
                && (previous.localArtwork != null || artwork == null)
                && Math.abs(previous.getLivePositionMs() - positionMs) < 2500L
                && lastPublishedTrack != null && sameTrack(lastPublishedTrack, selfExternalTrack)) {
            if (artwork == null && previous.localArtwork != null) {
                selfExternalTrack = new TrackInfo(selfId, title.trim(), previous.artist, source, durationMs,
                        positionMs, true, SystemClock.elapsedRealtime(), null, null, previous.localArtwork);
            }
            return;
        }
        refreshSelfBroadcast(false);
    }

    public void onExternalPlaybackStopped() {
        if (selfExternalTrack != null) {
            selfExternalTrack = null;
            refreshSelfBroadcast(false);
        }
    }

    @Nullable
    private TrackInfo resolveActiveSelfTrack() {
        if (selfTelegramTrack != null && selfTelegramTrack.isActive()) {
            return selfTelegramTrack;
        }
        if (selfExternalTrack != null && selfExternalTrack.userId == getCurrentSelfUserId() && selfExternalTrack.isActive()) {
            return selfExternalTrack;
        }
        return null;
    }

    private void refreshSelfBroadcast(boolean forceNetwork) {
        long selfId = getCurrentSelfUserId();
        TrackInfo active = shouldPublishSelfTrack() ? resolveActiveSelfTrack() : null;
        uiHandler.removeCallbacks(heartbeatRunnable);

        if (active != null && selfId > 0) {
            // Position updates should not discard cover/preview links already resolved by RPC.
            remoteCache.put(selfId, new CacheEntry(withCachedLinks(active), SystemClock.elapsedRealtime()));
            final long notifyId = selfId;
            AndroidUtilities.runOnUIThread(() ->
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusMusicRpcUpdated, notifyId));

            boolean changed = forceNetwork
                    || (lastPublishedTrack != null && lastPublishedTrack.userId != selfId)
                    || lastPublishedTrack == null
                    || !TextUtils.equals(lastPublishedTrack.title, active.title)
                    || !TextUtils.equals(lastPublishedTrack.artist, active.artist)
                    || !TextUtils.equals(lastPublishedTrack.source, active.source)
                    || Math.abs(active.positionMs - lastPublishedTrack.getLivePositionMs()) > 2500L
                    || (SystemClock.elapsedRealtime() - lastPublishedAtElapsedMs) > HEARTBEAT_INTERVAL_MS;
            if (changed) {
                publishTrackAsync(active, false);
            }
            uiHandler.postDelayed(heartbeatRunnable, HEARTBEAT_INTERVAL_MS);
        } else {
            if (selfId > 0) {
                remoteCache.put(selfId, new CacheEntry(null, SystemClock.elapsedRealtime()));
                final long notifyId = selfId;
                AndroidUtilities.runOnUIThread(() ->
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusMusicRpcUpdated, notifyId));
            }
            if (lastPublishedTrack != null || forceNetwork) {
                clearPublishedTrackAsync();
            }
        }
    }

    private void publishTrackAsync(@NonNull TrackInfo track, boolean isHeartbeat) {
        if (track.userId != getCurrentSelfUserId() || !shouldPublishSelfTrack()) return;
        uiHandler.removeCallbacks(retryPublish);
        if (!sameTrack(lastPublishedTrack, track)) retryAttempt = 0;
        lastPublishedTrack = track;
        lastPublishedAtElapsedMs = SystemClock.elapsedRealtime();
        final long generation = ++publishGeneration;
        final long livePos = isHeartbeat || track == selfExternalTrack ? track.getLivePositionMs() : track.positionMs;
        writes.postRunnable(() -> {
            if (generation != publishGeneration) return;
            HttpURLConnection conn = null;
            try {
                URL url = new URL(RPC_BASE_URL + "/update");
                conn = (HttpURLConnection) url.openConnection();
                conn.setUseCaches(false);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", "LotusGram/Android");
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");

                JSONObject body = new JSONObject();
                body.put("user_id", track.userId);
                body.put("client_token", clientToken != null ? clientToken : "");
                body.put("title", track.title);
                body.put("artist", track.artist);
                body.put("source", track.source);
                body.put("client_platform", "android");
                body.put("duration_ms", track.durationMs);
                body.put("position_ms", livePos);
                body.put("playing", true);

                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    publishFailed(generation, "HTTP " + code, code == 408 || code == 429 || code >= 500);
                    return;
                }
                if (code != 204) {
                    String respStr = readStream(conn.getInputStream());
                    JSONObject resp = TextUtils.isEmpty(respStr) ? new JSONObject() : new JSONObject(respStr);
                    if (!resp.optBoolean("ok", true) || !resp.optBoolean("success", true)) {
                        publishFailed(generation, "update rejected", false);
                        return;
                    }
                    String coverUrl = resp.isNull("cover_url") ? null : resp.optString("cover_url", null);
                    String previewUrl = resp.isNull("preview_url") ? null : resp.optString("preview_url", null);
                    if ((!TextUtils.isEmpty(coverUrl) && !"null".equals(coverUrl))
                            || (!TextUtils.isEmpty(previewUrl) && !"null".equals(previewUrl))) {
                        TrackInfo enriched = new TrackInfo(
                                track.userId, track.title, track.artist, track.source,
                                track.durationMs, livePos, true, SystemClock.elapsedRealtime(),
                                coverUrl, previewUrl, track.localArtwork
                        );
                        AndroidUtilities.runOnUIThread(() -> {
                            if (generation != publishGeneration || track.userId != getCurrentSelfUserId() || !shouldPublishSelfTrack()
                                    || !sameTrack(track, resolveActiveSelfTrack())) return;
                            remoteCache.put(track.userId, new CacheEntry(enriched, SystemClock.elapsedRealtime()));
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusMusicRpcUpdated, track.userId);
                        });
                    }
                }
                uiHandler.post(() -> {
                    if (generation == publishGeneration) retryAttempt = 0;
                });
            } catch (Exception error) {
                publishFailed(generation, error.getClass().getSimpleName(), true);
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private void publishFailed(long generation, String reason, boolean transientError) {
        FileLog.w("Lotus RPC update: " + reason);
        uiHandler.post(() -> {
            if (generation != publishGeneration || !transientError || retryAttempt >= 3) return;
            uiHandler.removeCallbacks(retryPublish);
            uiHandler.postDelayed(retryPublish, 2000L << retryAttempt++);
        });
    }

    private void clearPublishedTrackAsync() {
        ++publishGeneration;
        uiHandler.removeCallbacks(retryPublish);
        uiHandler.removeCallbacks(heartbeatRunnable);
        retryAttempt = 0;
        final long selfId = getCurrentSelfUserId();
        lastPublishedTrack = null;
        if (selfId <= 0) return;
        remoteCache.remove(selfId);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusMusicRpcUpdated, selfId));
        writes.postRunnable(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(RPC_BASE_URL + "/clear");
                conn = (HttpURLConnection) url.openConnection();
                conn.setUseCaches(false);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", "LotusGram/Android");
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");

                JSONObject body = new JSONObject();
                body.put("user_id", selfId);
                body.put("client_token", clientToken != null ? clientToken : "");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int status = conn.getResponseCode();
                if (status < 200 || status >= 300) FileLog.w("Lotus RPC clear: HTTP " + status);
            } catch (Exception error) {
                FileLog.w("Lotus RPC clear: " + error.getClass().getSimpleName());
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static boolean sameTrack(TrackInfo a, TrackInfo b) {
        return a != null && b != null && a.userId == b.userId && a.title.equals(b.title)
                && a.artist.equals(b.artist) && a.source.equals(b.source)
                && (a.durationMs == 0 || b.durationMs == 0 || a.durationMs == b.durationMs);
    }

    private TrackInfo withCachedLinks(TrackInfo local) {
        CacheEntry entry = remoteCache.get(local.userId);
        TrackInfo cached = entry != null ? entry.track : null;
        if (!sameTrack(local, cached) || (TextUtils.isEmpty(cached.coverUrl) && TextUtils.isEmpty(cached.previewUrl))) return local;
        return new TrackInfo(local.userId, local.title, local.artist, local.source, local.durationMs,
                local.positionMs, local.playing, local.fetchedElapsedMs, cached.coverUrl, cached.previewUrl, local.localArtwork);
    }

    @Nullable
    public TrackInfo getCachedTrack(long userId) {
        init();
        if (userId <= 0) return null;
        if (userId == getCurrentSelfUserId()) {
            TrackInfo local = shouldPublishSelfTrack() ? resolveActiveSelfTrack() : null;
            return local == null ? null : withCachedLinks(local);
        }
        CacheEntry entry = remoteCache.get(userId);
        if (entry != null && entry.track != null && entry.track.isActive()) {
            return entry.track;
        }
        return null;
    }

    public void fetchTrack(long userId) {
        fetchTrack(userId, false);
    }

    public void fetchTrack(long userId, boolean force) {
        init();
        if (userId <= 0) return;
        if (userId == getCurrentSelfUserId()) {
            syncFromTelegramPlayer();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        CacheEntry existing = remoteCache.get(userId);
        if (!force && existing != null && (now - existing.fetchedAtElapsedMs) < CACHE_TTL_MS) {
            return;
        }
        if (fetching.putIfAbsent(userId, Boolean.TRUE) != null) return;
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            TrackInfo parsed = null;
            boolean received = false;
            try {
                URL url = new URL(RPC_BASE_URL + "/" + userId);
                conn = (HttpURLConnection) url.openConnection();
                conn.setUseCaches(false);
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("User-Agent", "LotusGram/Android");
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(5000);
                int status = conn.getResponseCode();
                if (status == 200) {
                    String raw = readStream(conn.getInputStream());
                    JSONObject obj = new JSONObject(raw);
                    if (!obj.has("active") || obj.optLong("user_id", userId) != userId) {
                        throw new org.json.JSONException("Invalid RPC response");
                    }
                    if (obj.optBoolean("active", false)) {
                        String title = obj.optString("title", "");
                        String artist = obj.optString("artist", "");
                        String source = obj.optString("source", "telegram");
                        long durationMs = obj.optLong("duration_ms", 0L);
                        long positionMs = obj.optLong("position_ms", 0L);
                        long updatedAt = obj.optLong("updated_at", 0L);
                        long serverNow = obj.optLong("server_now", updatedAt);
                        long driftMs = Math.max(0L, serverNow - updatedAt);
                        boolean playing = obj.optBoolean("playing", true);
                        long adjPos = playing ? positionMs + driftMs : positionMs;
                        if (durationMs > 0) {
                            adjPos = Math.min(durationMs, adjPos);
                        }
                        String cover = obj.isNull("cover_url") ? null : obj.optString("cover_url", null);
                        String preview = obj.isNull("preview_url") ? null : obj.optString("preview_url", null);
                        if (!TextUtils.isEmpty(title)) {
                            parsed = new TrackInfo(
                                    userId, title, artist, source, durationMs, adjPos,
                                    playing, SystemClock.elapsedRealtime(), cover, preview, null
                            );
                        }
                    }
                    received = !obj.getBoolean("active") || parsed != null;
                } else {
                    FileLog.w("Lotus RPC fetch: HTTP " + status);
                }
            } catch (Exception error) {
                FileLog.w("Lotus RPC fetch: " + error.getClass().getSimpleName());
            } finally {
                if (conn != null) conn.disconnect();
                final TrackInfo result = parsed;
                final boolean valid = received;
                uiHandler.post(() -> {
                    fetching.remove(userId);
                    if (userId == getCurrentSelfUserId()) return;
                    // A transport error says nothing about playback. Keep good data until it expires.
                    if (valid) remoteCache.put(userId, new CacheEntry(result, SystemClock.elapsedRealtime()));
                    if (valid || (existing != null && existing.track != null && !existing.track.isActive())) {
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusMusicRpcUpdated, userId);
                    }
                });
            }
        });
    }

    private void loadCoverAsync(@NonNull String urlStr, @NonNull Utilities.Callback<Bitmap> callback) {
        Bitmap cached = coverMemoryCache.get(urlStr);
        if (cached != null && !cached.isRecycled()) {
            callback.run(cached);
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            Bitmap bmp = null;
            try {
                URL url = new URL(urlStr);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                if (conn.getResponseCode() == 200) {
                    try (InputStream is = conn.getInputStream()) {
                        bmp = BitmapFactory.decodeStream(is);
                    }
                }
            } catch (Throwable ignore) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            if (bmp != null) {
                if (coverMemoryCache.size() > 30) {
                    coverMemoryCache.clear();
                }
                coverMemoryCache.put(urlStr, bmp);
            }
            final Bitmap finalBmp = bmp;
            AndroidUtilities.runOnUIThread(() -> callback.run(finalBmp));
        });
    }

    private static String readStream(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return bos.toString("UTF-8");
    }

    private static String formatMs(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long min = totalSec / 60L;
        long sec = totalSec % 60L;
        return String.format(Locale.US, "%d:%02d", min, sec);
    }

    /** Material 3 listening activity with optional preview and synced lyrics. */
    public static void showTrackSheet(@Nullable BaseFragment fragment, long userId, @Nullable TrackInfo track) {
        if (fragment == null || fragment.getParentActivity() == null || track == null || !track.isActive()) {
            return;
        }
        Context context = fragment.getParentActivity();
        Theme.ResourcesProvider rp = fragment.getResourceProvider();

        FrameLayout host = new FrameLayout(context);
        BottomSheet.Builder builder = new BottomSheet.Builder(context, false, rp);
        builder.setApplyTopPadding(false);
        builder.setApplyBottomPadding(false);
        builder.setCustomView(host);
        BottomSheet sheet = builder.create();
        sheet.setBackgroundColor(Color.TRANSPARENT);
        sheet.fixNavigationBar(0xFF09090F);

        class LiveSheet implements NotificationCenter.NotificationCenterDelegate {
            TrackBinding current;
            final Runnable dismissIfStopped = () -> {
                if (sheet.isShowing() && getInstance().getCachedTrack(userId) == null) sheet.dismiss();
            };

            void bind(TrackInfo next) {
                host.removeCallbacks(dismissIfStopped);
                if (next == null) {
                    // Players may briefly clear metadata between songs.
                    host.postDelayed(dismissIfStopped, 1800);
                    return;
                }
                boolean lyrics = false;
                if (current != null) {
                    TrackInfo old = current.track;
                    if (old.title.equals(next.title) && old.artist.equals(next.artist)
                            && old.source.equals(next.source) && old.durationMs == next.durationMs
                            && (userId == getInstance().getCurrentSelfUserId() || TextUtils.equals(old.previewUrl, next.previewUrl))) {
                        current.track = next;
                        current.refresh.run();
                        return;
                    }
                    lyrics = current.lyrics;
                    current.dispose.run();
                    host.removeAllViews();
                }
                current = new TrackBinding(next, lyrics);
                bindTrackContent(fragment, context, rp, userId, host, sheet, current);
            }

            @Override public void didReceivedNotification(int id, int account, Object... args) {
                if (sheet.isShowing() && (args.length == 0 || Long.valueOf(userId).equals(args[0]))) {
                    bind(getInstance().getCachedTrack(userId));
                }
            }

            void close() {
                NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusMusicRpcUpdated);
                host.removeCallbacks(dismissIfStopped);
                current.dispose.run();
            }
        }
        LiveSheet live = new LiveSheet();
        live.bind(track);
        if (fragment.showDialog(sheet, d -> live.close()) != null) {
            NotificationCenter.getGlobalInstance().addObserver(live, NotificationCenter.lotusMusicRpcUpdated);
        } else {
            live.close();
        }
    }

    private static final class TrackBinding {
        TrackInfo track;
        boolean lyrics, disposed;
        Runnable refresh, dispose;

        TrackBinding(TrackInfo track, boolean lyrics) {
            this.track = track;
            this.lyrics = lyrics;
        }
    }

    private static void bindTrackContent(BaseFragment fragment, Context context, Theme.ResourcesProvider rp, long userId,
                                         FrameLayout host, BottomSheet sheet, TrackBinding binding) {
        final TrackInfo track = binding.track;
        int defaultAccent = SharedSettings.lotusAccentColor.get();
        if (defaultAccent == 0) {
            defaultAccent = Theme.getColor(Theme.key_featuredStickers_addButton, rp);
        }
        final int[] activeAccent = new int[]{defaultAccent};

        // Compact clipped rounded top container: measures strictly to content height (never fullscreen!)
        final LinearLayout[] rootRef = new LinearLayout[1];
        FrameLayout outer = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int w = MeasureSpec.getSize(widthMeasureSpec);
                LinearLayout content = rootRef[0];
                if (content == null) {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                    return;
                }
                content.measure(
                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                );
                int h = content.getMeasuredHeight();
                int exactW = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
                int exactH = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    if (child != content) {
                        child.measure(exactW, exactH);
                    }
                }
                setMeasuredDimension(w, h);
            }
        };
        outer.setBackgroundColor(0xFF0E0E14);
        outer.setClipToOutline(true);
        outer.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                int r = dp(32);
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight() + r, r);
            }
        });

        // Layer 1: Live blurred album artwork backdrop
        ImageView backdropView = new ImageView(context);
        backdropView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropView.setAlpha(0f);
        outer.addView(backdropView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // Layer 2: Ambient gradient + readability vignette
        View vignetteView = new View(context);
        Runnable applyVignette = () -> {
            int c = activeAccent[0];
            GradientDrawable vig = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{
                            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(c, 0xFF0B0B12, 0.52f), 160),
                            ColorUtils.setAlphaComponent(0xFF0B0B12, 198),
                            ColorUtils.setAlphaComponent(0xFF08080D, 236)
                    }
            );
            vignetteView.setBackground(vig);
        };
        applyVignette.run();
        outer.addView(vignetteView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(10), dp(20), dp(20));
        rootRef[0] = root;
        outer.addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Drag handle
        View handle = new View(context);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setCornerRadius(dp(2.5f));
        handleBg.setColor(0x5AFFFFFF);
        handle.setBackground(handleBg);
        root.addView(handle, LayoutHelper.createLinear(38, 4, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

        final boolean isOwnTrack = (userId > 0 && userId == getInstance().getCurrentSelfUserId());
        final boolean hasPreview = !isOwnTrack && !TextUtils.isEmpty(track.previewUrl);

        // Header row: [Live equalizer pill] <--- spacer ---> [Circular glass copy button (only if preview button replaces bottom copy)]
        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout liveRow = new LinearLayout(context);
        liveRow.setOrientation(LinearLayout.HORIZONTAL);
        liveRow.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable liveBg = new GradientDrawable();
        liveBg.setCornerRadius(dp(16));
        liveBg.setColor(0x22FFFFFF);
        liveBg.setStroke(dp(1), 0x34FFFFFF);
        liveRow.setBackground(liveBg);
        liveRow.setPadding(dp(11), dp(6), dp(13), dp(6));

        MiniEqualizerView eqView = new MiniEqualizerView(context, activeAccent[0]);
        liveRow.addView(eqView, LayoutHelper.createLinear(14, 13, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

        TextView liveLabel = new TextView(context);
        liveLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        liveLabel.setTypeface(AndroidUtilities.bold());
        liveLabel.setTextColor(Color.WHITE);
        liveLabel.setSingleLine(true);
        liveLabel.setEllipsize(TextUtils.TruncateAt.END);
        liveLabel.setText(formatString(isOwnTrack ? R.string.LotusMusicRpcOwnListening
                : R.string.LotusMusicRpcListeningIn, track.getSourceDisplayName()));
        liveRow.addView(liveLabel, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        headerRow.addView(liveRow, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 1f));

        if (hasPreview) {
            headerRow.addView(new View(context), LayoutHelper.createLinear(10, 1));

            FrameLayout miniCopyBtn = new FrameLayout(context);
            GradientDrawable miniCopyBg = new GradientDrawable();
            miniCopyBg.setShape(GradientDrawable.OVAL);
            miniCopyBg.setColor(0x1EFFFFFF);
            miniCopyBg.setStroke(dp(1), 0x30FFFFFF);
            miniCopyBtn.setBackground(miniCopyBg);
            ImageView miniCopyIcon = new ImageView(context);
            miniCopyIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            miniCopyIcon.setImageResource(R.drawable.msg_copy);
            miniCopyIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            miniCopyBtn.addView(miniCopyIcon, LayoutHelper.createFrame(18, 18, Gravity.CENTER));
            miniCopyBtn.setOnClickListener(v -> {
                AndroidUtilities.addToClipboard(track.getDisplayLabel());
                sheet.dismiss();
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.copy, getString(R.string.LotusMusicRpcCopied)).show();
            });
            headerRow.addView(miniCopyBtn, LayoutHelper.createLinear(36, 36, Gravity.CENTER_VERTICAL));
        }

        root.addView(headerRow, LayoutHelper.createLinear(
                hasPreview ? LayoutHelper.MATCH_PARENT : LayoutHelper.WRAP_CONTENT,
                LayoutHelper.WRAP_CONTENT,
                hasPreview ? Gravity.NO_GRAVITY : Gravity.CENTER_HORIZONTAL,
                0, 0, 0, 8));

        // Shared Hero Stage (Artwork <-> Synced Lyrics with LotusModernPlayerView transition)
        FrameLayout heroStage = new FrameLayout(context);

        // Keep the artwork upright while the flower behind it rotates.
        FrameLayout heroWrap = new FrameLayout(context);

        LotusFlowerView flower = new LotusFlowerView(context);
        flower.setTint(activeAccent[0]);
        heroWrap.addView(flower, LayoutHelper.createFrame(200, 200, Gravity.CENTER));

        FrameLayout artWrap = new FrameLayout(context);
        GradientDrawable artPlaceholder = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{ColorUtils.setAlphaComponent(activeAccent[0], 110), ColorUtils.setAlphaComponent(activeAccent[0], 40)}
        );
        artPlaceholder.setCornerRadius(dp(36));
        artWrap.setBackground(artPlaceholder);
        artWrap.setClipToOutline(true);
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            artWrap.setElevation(dp(10));
        }
        artWrap.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(36));
            }
        });

        ImageView artView = new ImageView(context);
        artWrap.addView(artView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        View artBorder = new View(context);
        GradientDrawable borderDr = new GradientDrawable();
        borderDr.setCornerRadius(dp(36));
        borderDr.setColor(Color.TRANSPARENT);
        borderDr.setStroke(dp(1.2f), 0x42FFFFFF);
        artBorder.setBackground(borderDr);
        artWrap.addView(artBorder, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        artWrap.setRotation(-7f);
        artWrap.setScaleX(0.76f);
        artWrap.setScaleY(0.76f);
        artWrap.setAlpha(0f);
        artWrap.animate()
                .rotation(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(520)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.25f))
                .start();

        heroWrap.addView(artWrap, LayoutHelper.createFrame(146, 146, Gravity.CENTER));
        heroStage.addView(heroWrap, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // Inline synced lyrics overlay (hidden by default; swaps smoothly with artwork)
        FrameLayout inlineLyricsWrapper = new FrameLayout(context);
        GradientDrawable lyricSurface = new GradientDrawable();
        lyricSurface.setCornerRadius(dp(28));
        lyricSurface.setColor(0x43000000);
        inlineLyricsWrapper.setBackground(lyricSurface);
        inlineLyricsWrapper.setVisibility(View.GONE);
        inlineLyricsWrapper.setAlpha(0f);

        final long[] lastUserLyricsScrollMs = new long[]{0L};
        android.widget.ScrollView lyricsScrollView = new android.widget.ScrollView(context) {
            @Override
            public boolean onTouchEvent(android.view.MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == android.view.MotionEvent.ACTION_DOWN || act == android.view.MotionEvent.ACTION_MOVE) {
                    lastUserLyricsScrollMs[0] = SystemClock.uptimeMillis();
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
                return super.onTouchEvent(ev);
            }
        };
        lyricsScrollView.setVerticalScrollBarEnabled(false);
        lyricsScrollView.setVerticalFadingEdgeEnabled(true);
        lyricsScrollView.setFadingEdgeLength(dp(26));
        lyricsScrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout lyricsLinesLayout = new LinearLayout(context);
        lyricsLinesLayout.setOrientation(LinearLayout.VERTICAL);
        lyricsLinesLayout.setPadding(dp(10), dp(60), dp(10), dp(104));
        lyricsScrollView.addView(lyricsLinesLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        inlineLyricsWrapper.addView(lyricsScrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        TextView lyricsStatusView = new TextView(context);
        lyricsStatusView.setGravity(Gravity.CENTER);
        lyricsStatusView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        lyricsStatusView.setTextColor(0xB8FFFFFF);
        lyricsStatusView.setPadding(dp(16), 0, dp(16), 0);
        lyricsStatusView.setVisibility(View.GONE);
        inlineLyricsWrapper.addView(lyricsStatusView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));

        heroStage.addView(inlineLyricsWrapper, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        root.addView(heroStage, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 204, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 10));

        // Centered Hero Typography (marquee for long track names)
        TextView titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24);
        titleView.setLetterSpacing(-0.025f);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(Color.WHITE);
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        titleView.setMarqueeRepeatLimit(-1);
        titleView.setSelected(true);
        enter(titleView, 60);
        titleView.setText(track.title);
        root.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 8, 0, 8, 4));

        if (!TextUtils.isEmpty(track.artist)) {
            TextView artistView = new TextView(context);
            artistView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
            artistView.setTextColor(0xC8FFFFFF);
            artistView.setGravity(Gravity.CENTER);
            artistView.setSingleLine(true);
            artistView.setEllipsize(TextUtils.TruncateAt.END);
            artistView.setText(track.artist);
            enter(artistView, 105);
            root.addView(artistView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 12, 0, 12, 18));
        } else {
            root.addView(new View(context), LayoutHelper.createLinear(1, 12));
        }

        // The time belongs to the profile owner, independent of preview playback.
        final Handler ticker = new Handler(Looper.getMainLooper());
        Runnable tickRunnable = null;
        final WaveProgressView[] progressBarRef = new WaveProgressView[1];
        if (track.durationMs > 0) {
            WaveProgressView progressBar = new WaveProgressView(context, activeAccent[0]);
            progressBarRef[0] = progressBar;
            root.addView(progressBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 14, 0, 0, 0, 5));

            LinearLayout timeRow = new LinearLayout(context);
            timeRow.setOrientation(LinearLayout.HORIZONTAL);
            TextView elapsedTv = new TextView(context);
            elapsedTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            elapsedTv.setTypeface(AndroidUtilities.bold());
            elapsedTv.setTextColor(0xB8FFFFFF);
            TextView totalTv = new TextView(context);
            totalTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            totalTv.setTypeface(AndroidUtilities.bold());
            totalTv.setTextColor(0xB8FFFFFF);
            totalTv.setGravity(Gravity.END);
            totalTv.setText(formatMs(track.durationMs));
            timeRow.addView(elapsedTv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            timeRow.addView(totalTv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
            root.addView(timeRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 20));

            tickRunnable = new Runnable() {
                @Override
                public void run() {
                    if (binding.disposed) return;
                    long pos = binding.track.getLivePositionMs();
                    elapsedTv.setText(formatMs(pos));
                    float frac = Math.min(1f, (float) pos / (float) track.durationMs);
                    progressBar.setProgress(frac);
                    if (track.playing && pos < track.durationMs) {
                        ticker.postDelayed(this, 1000L);
                    }
                }
            };

        }

        // Connected Material buttons with a tonal secondary action.
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        final android.media.MediaPlayer[] previewPlayer = new android.media.MediaPlayer[1];
        final boolean[] previewPlaying = new boolean[]{false};
        final boolean[] previewPreparing = new boolean[]{false};

        if (hasPreview) {
            LinearLayout previewBtn = new LinearLayout(context);
            previewBtn.setOrientation(LinearLayout.HORIZONTAL);
            previewBtn.setGravity(Gravity.CENTER);
            GradientDrawable previewBg = actionShape(true);
            previewBg.setColor(0x28FFFFFF);
            setRipple(previewBtn, previewBg);

            PlayPauseIconView ppIcon = new PlayPauseIconView(context);
            previewBtn.addView(ppIcon, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

            TextView previewTv = new TextView(context);
            previewTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            previewTv.setTypeface(AndroidUtilities.bold());
            previewTv.setTextColor(Color.WHITE);
            previewTv.setText(getString(R.string.LotusMusicRpcPreview));
            previewBtn.addView(previewTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

            previewBtn.setOnClickListener(v -> {
                if (previewPreparing[0]) return;
                if (previewPlaying[0] && previewPlayer[0] != null) {
                    try {
                        previewPlayer[0].pause();
                    } catch (Throwable ignore) {
                    }
                    previewPlaying[0] = false;
                    ppIcon.setPlaying(false);
                    previewTv.setText(getString(R.string.LotusMusicRpcPreview));
                    return;
                }
                if (previewPlayer[0] != null) {
                    try {
                        previewPlayer[0].start();
                        previewPlaying[0] = true;
                        ppIcon.setPlaying(true);
                        previewTv.setText(getString(R.string.LotusMusicRpcPause));
                        return;
                    } catch (Throwable ignore) {
                    }
                }
                previewPreparing[0] = true;
                previewTv.setText("...");
                try {
                    android.media.MediaPlayer mp = new android.media.MediaPlayer();
                    mp.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC);
                    mp.setDataSource(track.previewUrl);
                    mp.setOnPreparedListener(player -> {
                        previewPreparing[0] = false;
                        if (binding.disposed || !sheet.isShowing()) {
                            try { player.release(); } catch (Throwable ignore) {}
                            return;
                        }
                        player.start();
                        previewPlaying[0] = true;
                        ppIcon.setPlaying(true);
                        previewTv.setText(getString(R.string.LotusMusicRpcPause));
                    });
                    mp.setOnCompletionListener(player -> {
                        previewPlaying[0] = false;
                        ppIcon.setPlaying(false);
                        previewTv.setText(getString(R.string.LotusMusicRpcPreview));
                    });
                    mp.setOnErrorListener((player, what, extra) -> {
                        previewPreparing[0] = false;
                        previewPlaying[0] = false;
                        ppIcon.setPlaying(false);
                        previewTv.setText(getString(R.string.LotusMusicRpcPreview));
                        return true;
                    });
                    previewPlayer[0] = mp;
                    mp.prepareAsync();
                } catch (Throwable e) {
                    previewPreparing[0] = false;
                    previewTv.setText(getString(R.string.LotusMusicRpcPreview));
                    FileLog.e(e);
                }
            });
            actions.addView(previewBtn, LayoutHelper.createLinear(0, 52, 1f, 0, 0, 2, 0));
        } else {
            LinearLayout copyBtn = new LinearLayout(context);
            copyBtn.setOrientation(LinearLayout.HORIZONTAL);
            copyBtn.setGravity(Gravity.CENTER);
            GradientDrawable copyBg = actionShape(true);
            copyBg.setColor(0x28FFFFFF);
            setRipple(copyBtn, copyBg);
            ImageView copyIcon = new ImageView(context);
            copyIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            copyIcon.setImageResource(R.drawable.msg_copy);
            copyIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            copyBtn.addView(copyIcon, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
            TextView copyTv = new TextView(context);
            copyTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            copyTv.setTypeface(AndroidUtilities.bold());
            copyTv.setTextColor(Color.WHITE);
            copyTv.setText(getString(R.string.LotusMusicRpcCopyTrack));
            copyBtn.addView(copyTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            copyBtn.setOnClickListener(v -> {
                AndroidUtilities.addToClipboard(track.getDisplayLabel());
                sheet.dismiss();
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.copy, getString(R.string.LotusMusicRpcCopied)).show();
            });
            actions.addView(copyBtn, LayoutHelper.createLinear(0, 52, 1f, 0, 0, 2, 0));
        }

        // Find track button with vibrant accent gradient + subtle glass rim
        LinearLayout findBtn = new LinearLayout(context);
        findBtn.setOrientation(LinearLayout.HORIZONTAL);
        findBtn.setGravity(Gravity.CENTER);
        Runnable applyFindBg = () -> {
            int c1 = activeAccent[0];
            GradientDrawable findBg = actionShape(false);
            findBg.setColor(c1);
            setRipple(findBtn, findBg);
        };
        applyFindBg.run();
        ImageView findIcon = new ImageView(context);
        findIcon.setImageResource(R.drawable.msg_search);
        findIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        findBtn.addView(findIcon, LayoutHelper.createLinear(18, 18, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));
        TextView findTv = new TextView(context);
        findTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        findTv.setTypeface(AndroidUtilities.bold());
        findTv.setTextColor(Color.WHITE);
        findTv.setText(getString(R.string.LotusMusicRpcFindTrack));
        findBtn.addView(findTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        findBtn.setOnClickListener(v -> {
            sheet.dismiss();
            try {
                String q = URLEncoder.encode(track.getDisplayLabel(), "UTF-8");
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=" + q));
                context.startActivity(intent);
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
        actions.addView(findBtn, LayoutHelper.createLinear(0, 52, 1f, 2, 0, 0, 0));

        enter(actions, 145);
        root.addView(actions, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // Bottom Lyrics toggle pill (matches LotusModernPlayerView smooth transition!)
        final boolean[] lyricsMode = new boolean[]{false};
        final boolean[] lyricsRequested = new boolean[]{false};
        final LotusLyricsHelper.LyricsResult[] lyricsResultRef = new LotusLyricsHelper.LyricsResult[1];
        final java.util.List<LotusLyricLineView> lyricLineViews = new java.util.ArrayList<>();
        final int[] activeLyricIdx = new int[]{-1};
        final android.animation.ObjectAnimator[] lyricsScrollAnim = new android.animation.ObjectAnimator[1];

        LinearLayout lyricsBtn = new LinearLayout(context);
        lyricsBtn.setOrientation(LinearLayout.HORIZONTAL);
        lyricsBtn.setGravity(Gravity.CENTER);
        lyricsBtn.setPadding(dp(16), 0, dp(16), 0);

        LyricsLinesIconView lyricsIcon = new LyricsLinesIconView(context);
        lyricsBtn.addView(lyricsIcon, LayoutHelper.createLinear(18, 16, Gravity.CENTER_VERTICAL, 0, 0, 8, 0));

        TextView lyricsBtnTv = new TextView(context);
        lyricsBtnTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        lyricsBtnTv.setTypeface(AndroidUtilities.bold());
        lyricsBtnTv.setTextColor(0xE6FFFFFF);
        lyricsBtnTv.setText(getString(R.string.LotusPlayerLyrics));
        lyricsBtn.addView(lyricsBtnTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        Runnable updateLyricsBtnStyle = () -> {
            GradientDrawable lb = new GradientDrawable();
            lb.setCornerRadius(dp(24));
            if (lyricsMode[0]) {
                lb.setColor(ColorUtils.setAlphaComponent(activeAccent[0], 78));
                lb.setStroke(dp(1), ColorUtils.setAlphaComponent(activeAccent[0], 175));
                lyricsBtnTv.setTextColor(Color.WHITE);
            } else {
                lb.setColor(0x1CFFFFFF);
                lb.setStroke(dp(1), 0x2CFFFFFF);
                lyricsBtnTv.setTextColor(0xE0FFFFFF);
            }
            setRipple(lyricsBtn, lb);
        };
        updateLyricsBtnStyle.run();

        final Runnable syncLyricsPosition = () -> {
            LotusLyricsHelper.LyricsResult res = lyricsResultRef[0];
            if (!lyricsMode[0] || res == null || !res.hasSynced() || lyricLineViews.isEmpty()) {
                return;
            }
            long posMs = binding.track.getLivePositionMs();
            int targetIdx = -1;
            java.util.List<LotusLyricsHelper.LyricLine> lines = res.syncedLines;
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).timeMs <= posMs + 150L) {
                    targetIdx = i;
                } else {
                    break;
                }
            }
            if (targetIdx != activeLyricIdx[0]) {
                boolean entering = activeLyricIdx[0] < 0;
                activeLyricIdx[0] = targetIdx;
                for (int i = 0; i < lyricLineViews.size(); i++) {
                    lyricLineViews.get(i).setState(i == targetIdx, i < targetIdx, true);
                }
                if (targetIdx >= 0 && targetIdx < lyricLineViews.size()
                        && (SystemClock.uptimeMillis() - lastUserLyricsScrollMs[0] > 3200L)) {
                    View activeView = lyricLineViews.get(targetIdx);
                    int viewH = lyricsScrollView.getHeight();
                    if (viewH > 0) {
                        int targetY = Math.max(0, Math.min(lyricsLinesLayout.getHeight() - viewH,
                                activeView.getTop() - (int) (viewH * 0.34f)));
                        if (lyricsScrollAnim[0] != null) {
                            lyricsScrollAnim[0].cancel();
                        }
                        if (entering) {
                            lyricsScrollView.scrollTo(0, targetY);
                            return;
                        }
                        lyricsScrollAnim[0] = android.animation.ObjectAnimator.ofInt(
                                lyricsScrollView, "scrollY", lyricsScrollView.getScrollY(), targetY);
                        lyricsScrollAnim[0].setDuration(460L);
                        lyricsScrollAnim[0].setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT);
                        lyricsScrollAnim[0].start();
                    }
                }
            }
        };

        Runnable revealLyrics = () -> {
            if (!lyricsMode[0] || lyricLineViews.isEmpty()) return;
            activeLyricIdx[0] = -1;
            syncLyricsPosition.run();
            LotusLyricLineView.reveal(lyricLineViews, lyricsScrollView);
        };

        final Runnable lyricsTicker = new Runnable() {
            @Override
            public void run() {
                if (binding.disposed || !sheet.isShowing()) return;
                if (lyricsMode[0]) {
                    syncLyricsPosition.run();
                }
                ticker.postDelayed(this, 250L);
            }
        };

        Runnable loadLyricsIfNeeded = () -> {
            if (lyricsRequested[0]) return;
            lyricsRequested[0] = true;
            lyricsLinesLayout.removeAllViews();
            lyricLineViews.clear();
            activeLyricIdx[0] = -1;
            lyricsStatusView.setVisibility(View.VISIBLE);
            lyricsStatusView.setAlpha(0f);
            lyricsStatusView.setText(getString(R.string.LotusPlayerLyricsSearching));
            lyricsStatusView.animate().alpha(1f).setDuration(200).start();

            MessageObject currentMsg = null;
            if ("telegram".equals(track.source)) {
                MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
                if (playing != null && TextUtils.equals(playing.getMusicTitle(), track.title)) {
                    currentMsg = playing;
                }
            }
            final MessageObject msgFinal = currentMsg;
            final int durSec = (int) Math.max(0L, track.durationMs / 1000L);
            final int acc = UserConfig.selectedAccount;
            Utilities.globalQueue.postRunnable(() -> {
                LotusLyricsHelper.LyricsResult res = LotusLyricsHelper.resolveLyrics(
                        acc, msgFinal, track.title, track.artist, durSec);
                AndroidUtilities.runOnUIThread(() -> {
                    if (binding.disposed || !sheet.isShowing()) return;
                    lyricsResultRef[0] = res;
                    lyricsLinesLayout.removeAllViews();
                    lyricLineViews.clear();
                    activeLyricIdx[0] = -1;
                    if (res == null || (!res.hasSynced() && TextUtils.isEmpty(res.plainText))) {
                        lyricsStatusView.setVisibility(View.VISIBLE);
                        lyricsStatusView.setText(getString(R.string.LotusPlayerLyricsNotFound));
                        return;
                    }
                    lyricsStatusView.setVisibility(View.GONE);
                    if (res.hasSynced()) {
                        for (int i = 0; i < res.syncedLines.size(); i++) {
                            LotusLyricsHelper.LyricLine line = res.syncedLines.get(i);
                            LotusLyricLineView tv = new LotusLyricLineView(context);
                            tv.setText(line.text);
                            tv.setAccent(activeAccent[0]);
                            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19.5f);
                            tv.setTypeface(AndroidUtilities.bold());
                            tv.setGravity(Gravity.CENTER_HORIZONTAL);
                            tv.setLineSpacing(dp(2), 1.08f);
                            tv.setPadding(dp(8), dp(9), dp(8), dp(9));
                            lyricsLinesLayout.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                            lyricLineViews.add(tv);
                        }
                        lyricsScrollView.post(revealLyrics);
                    } else {
                        String[] lines = res.plainText.split("\\r?\\n");
                        for (int i = 0; i < lines.length; i++) {
                            TextView tv = new TextView(context);
                            tv.setText(lines[i]);
                            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16.5f);
                            tv.setTypeface(AndroidUtilities.bold());
                            tv.setTextColor(0xE8FFFFFF);
                            tv.setGravity(Gravity.CENTER_HORIZONTAL);
                            tv.setLineSpacing(dp(2), 1.16f);
                            tv.setPadding(dp(6), dp(5), dp(6), dp(5));
                            if (i < 12) {
                                tv.setAlpha(0f);
                                tv.setTranslationY(dp(12));
                                tv.animate().alpha(1f).translationY(0f)
                                        .setStartDelay(i * 22L)
                                        .setDuration(280L)
                                        .setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT)
                                        .start();
                            }
                            lyricsLinesLayout.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                        }
                    }
                });
            });
        };

        View.OnClickListener toggleLyrics = v -> {
            if (v != null) v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            binding.lyrics = lyricsMode[0] = !lyricsMode[0];
            updateLyricsBtnStyle.run();
            lyricsBtn.setSelected(lyricsMode[0]);
            lyricsIcon.animate().rotation(lyricsMode[0] ? 180f : 0f).setDuration(320).start();
            if (lyricsMode[0]) {
                loadLyricsIfNeeded.run();
                inlineLyricsWrapper.setVisibility(View.VISIBLE);
                lyricsScrollView.post(revealLyrics);
                heroWrap.animate().cancel();
                heroWrap.animate()
                        .alpha(0f)
                        .rotation(7f)
                        .scaleX(0.72f)
                        .scaleY(0.72f)
                        .translationY(dp(14))
                        .setDuration(240L)
                        .setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT)
                        .withEndAction(() -> {
                            if (lyricsMode[0]) {
                                heroWrap.setVisibility(View.GONE);
                                heroWrap.setTranslationY(0f);
                            }
                        })
                        .start();
                inlineLyricsWrapper.animate().cancel();
                inlineLyricsWrapper.setAlpha(0f);
                inlineLyricsWrapper.setScaleX(0.93f);
                inlineLyricsWrapper.setScaleY(0.93f);
                inlineLyricsWrapper.setTranslationY(dp(24));
                inlineLyricsWrapper.animate()
                        .scaleX(1f).scaleY(1f)
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(320L)
                        .setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT)
                        .start();
                ticker.removeCallbacks(lyricsTicker);
                ticker.postDelayed(lyricsTicker, 250L);
            } else {
                ticker.removeCallbacks(lyricsTicker);
                heroWrap.setVisibility(View.VISIBLE);
                inlineLyricsWrapper.animate().cancel();
                inlineLyricsWrapper.animate()
                        .alpha(0f)
                        .translationY(dp(18))
                        .setDuration(220L)
                        .setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT)
                        .withEndAction(() -> {
                            if (!lyricsMode[0]) {
                                inlineLyricsWrapper.setVisibility(View.GONE);
                            }
                        })
                        .start();
                heroWrap.animate().cancel();
                heroWrap.setAlpha(0f);
                heroWrap.setTranslationY(dp(14));
                heroWrap.setRotation(-6f);
                heroWrap.setScaleX(0.85f);
                heroWrap.setScaleY(0.85f);
                heroWrap.animate()
                        .rotation(0f)
                        .alpha(1f)
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(310L)
                        .setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT)
                        .start();
            }
        };
        lyricsBtn.setOnClickListener(toggleLyrics);
        enter(lyricsBtn, 185);
        root.addView(lyricsBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 8, 0, 0));

        // Bind artwork, create native stack-blurred backdrop, and tint accents
        Utilities.Callback<Bitmap> bindBitmap = bmp -> {
            if (binding.disposed || bmp == null || bmp.isRecycled()) return;
            artView.clearColorFilter();
            artView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artView.setImageBitmap(bmp);
            int sampled = LotusMusicPalette.accent(bmp, activeAccent[0]);
            activeAccent[0] = sampled;
            applyVignette.run();
            flower.setTint(sampled);
            for (LotusLyricLineView line : lyricLineViews) line.setAccent(sampled);
            applyFindBg.run();
            updateLyricsBtnStyle.run();
            int highlight = ColorUtils.blendARGB(sampled, Color.WHITE, 0.48f);
            eqView.setBarColor(highlight);
            liveBg.setColor(ColorUtils.setAlphaComponent(sampled, 62));
            liveBg.setStroke(dp(1), ColorUtils.setAlphaComponent(highlight, 100));
            if (progressBarRef[0] != null) {
                progressBarRef[0].setAccentColor(sampled);
            }
            try {
                Bitmap small = Bitmap.createScaledBitmap(bmp, 72, 72, true);
                Bitmap blurred = small.copy(Bitmap.Config.ARGB_8888, true);
                if (small != bmp) {
                    small.recycle();
                }
                if (blurred != null) {
                    Utilities.stackBlurBitmap(blurred, 16);
                    backdropView.setImageBitmap(blurred);
                    backdropView.animate().alpha(0.88f).setDuration(320).start();
                }
            } catch (Throwable ignore) {
            }
        };

        artView.setScaleType(ImageView.ScaleType.CENTER);
        artView.setImageResource(R.drawable.files_music);
        artView.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        final Runnable tickToCancel = tickRunnable;
        final Bitmap[] artwork = {null};
        final String[] requestedCover = {null};
        // Reuse the player's artwork loader. Keep the receiver alive until the
        // binding is disposed so its bitmap cannot be recycled under the view.
        ImageReceiver fallback = new ImageReceiver();
        fallback.setCurrentAccount(fragment.getCurrentAccount());
        final boolean[] fallbackStarted = {false};
        Runnable loadFallback = () -> {
            if (binding.disposed || artwork[0] != null || fallbackStarted[0]) return;
            fallbackStarted[0] = true;
            ImageLocation thumb = null;
            MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
            if (isOwnTrack && "telegram".equals(track.source) && playing != null && playing.isMusic()
                    && TextUtils.equals(track.title, playing.getMusicTitle() == null ? "" : playing.getMusicTitle().trim())
                    && TextUtils.equals(track.artist, playing.getMusicAuthor() == null ? "" : playing.getMusicAuthor().trim())) {
                TLRPC.Document document = playing.getDocument();
                TLRPC.PhotoSize size = document == null ? null : FileLoader.getClosestPhotoSizeWithSize(document.thumbs, 360);
                if (size instanceof TLRPC.TL_photoSize || size instanceof TLRPC.TL_photoSizeProgressive) {
                    thumb = ImageLocation.getForDocument(size, document);
                }
            } else {
                playing = null;
            }
            fallback.setDelegate((receiver, set, small, cached) -> {
                if (!binding.disposed && set && artwork[0] == null) bindBitmap.run(receiver.getBitmap());
            });
            String path = playing == null ? null : playing.getArtworkUrl(false);
            if (TextUtils.isEmpty(path) && !TextUtils.isEmpty(track.artist) && !TextUtils.isEmpty(track.title)) {
                path = "athumb://itunes.apple.com/search?term=" + Uri.encode(track.artist + " - " + track.title)
                        + "&entity=song&limit=4";
            }
            if (path != null || thumb != null) {
                fallback.setImage(path == null ? null : ImageLocation.getForPath(path), null,
                        thumb, null, null, 0, null, playing, 1);
            }
        };
        binding.refresh = () -> {
            if (tickToCancel != null) {
                ticker.removeCallbacks(tickToCancel);
                tickToCancel.run();
            }
            TrackInfo latest = binding.track;
            if (latest.localArtwork != null && !latest.localArtwork.isRecycled()) {
                if (latest.localArtwork != artwork[0]) {
                    artwork[0] = latest.localArtwork;
                    bindBitmap.run(artwork[0]);
                }
                return;
            }
            if (TextUtils.isEmpty(latest.coverUrl) || "null".equalsIgnoreCase(latest.coverUrl)) {
                loadFallback.run();
            } else if (!TextUtils.equals(requestedCover[0], latest.coverUrl)) {
                requestedCover[0] = latest.coverUrl;
                getInstance().loadCoverAsync(latest.coverUrl, bmp -> {
                    if (binding.disposed || !TextUtils.equals(requestedCover[0], latest.coverUrl)
                            || binding.track.localArtwork != null && !binding.track.localArtwork.isRecycled()) return;
                    if (bmp == null || bmp.isRecycled()) {
                        loadFallback.run();
                    } else {
                        artwork[0] = bmp;
                        bindBitmap.run(bmp);
                    }
                });
            }
        };
        binding.dispose = () -> {
            binding.disposed = true;
            fallback.setDelegate(null);
            fallback.clearImage();
            eqView.stop();
            ticker.removeCallbacks(lyricsTicker);
            if (lyricsScrollAnim[0] != null) {
                lyricsScrollAnim[0].cancel();
            }
            if (tickToCancel != null) {
                ticker.removeCallbacks(tickToCancel);
            }
            if (previewPlayer[0] != null) {
                try {
                    if (previewPlayer[0].isPlaying()) {
                        previewPlayer[0].stop();
                    }
                    previewPlayer[0].release();
                } catch (Throwable ignore) {
                }
                previewPlayer[0] = null;
            }
        };
        host.addView(outer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        binding.refresh.run();
        if (binding.lyrics) toggleLyrics.onClick(null);
    }

    private static void enter(View view, long delay) {
        view.setAlpha(0f);
        view.setTranslationY(dp(14));
        view.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(380)
                .setInterpolator(org.telegram.ui.Components.CubicBezierInterpolator.EASE_OUT_QUINT).start();
    }

    private static GradientDrawable actionShape(boolean left) {
        float outer = dp(26), inner = dp(8);
        float start = left ? outer : inner, end = left ? inner : outer;
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadii(new float[]{start, start, end, end, end, end, start, start});
        return shape;
    }

    private static void setRipple(View view, GradientDrawable shape) {
        view.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x36FFFFFF), shape, null));
        if (view.getStateListAnimator() == null) ScaleStateListAnimator.apply(view, .045f, 1.8f);
    }

    /** Read-only progress uses the player wave without a draggable handle. */
    private static final class WaveProgressView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float progress;
        private int accent;

        WaveProgressView(Context context, int color) {
            super(context);
            setAccentColor(color);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(4));
        }

        void setAccentColor(int color) {
            accent = ColorUtils.blendARGB(color, Color.WHITE, .48f);
            invalidate();
        }

        void setProgress(float fraction) {
            progress = Math.max(0f, Math.min(1f, fraction));
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            float inset = dp(2), end = getWidth() - inset, y = getHeight() * .5f;
            float x = inset + (end - inset) * progress;
            float rest = progress > 0 ? x + dp(8) : inset;
            paint.setColor(0x45FFFFFF);
            if (rest < end) canvas.drawLine(rest, y, end, y, paint);
            paint.setColor(accent);
            float phase = (SystemClock.uptimeMillis() % 1600L) * (float) (Math.PI / 800);
            LotusExpressiveEffects.drawWavyLine(canvas, inset, x, y, dp(4), dp(2.5f), dp(28), phase, paint);
            if (progress > 0 && progress < 1 && isShown()) postInvalidateOnAnimation();
        }
    }

    /** Crisp vector Play / Pause icon for the built-in 30s preview button. */
    private static final class PlayPauseIconView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path playPath = new android.graphics.Path();
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private boolean playing;

        PlayPauseIconView(Context context) {
            super(context);
            paint.setColor(Color.WHITE);
            paint.setStyle(android.graphics.Paint.Style.FILL);
        }

        void setPlaying(boolean playing) {
            if (this.playing != playing) {
                this.playing = playing;
                invalidate();
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (playing) {
                float bw = w * 0.28f;
                float gap = w * 0.20f;
                float startX = (w - (bw * 2f + gap)) * 0.5f;
                float top = h * 0.14f;
                float bottom = h * 0.86f;
                float rad = dp(1.5f);
                rect.set(startX, top, startX + bw, bottom);
                canvas.drawRoundRect(rect, rad, rad, paint);
                rect.set(startX + bw + gap, top, startX + bw * 2f + gap, bottom);
                canvas.drawRoundRect(rect, rad, rad, paint);
            } else {
                playPath.reset();
                playPath.moveTo(w * 0.24f, h * 0.14f);
                playPath.lineTo(w * 0.86f, h * 0.50f);
                playPath.lineTo(w * 0.24f, h * 0.86f);
                playPath.close();
                canvas.drawPath(playPath, paint);
            }
        }
    }

    /** Lightweight 3-bar animated live audio equalizer indicator. */
    private static final class MiniEqualizerView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final long startMs = SystemClock.elapsedRealtime();
        private boolean running = true;

        MiniEqualizerView(Context context, int color) {
            super(context);
            paint.setColor(color);
        }

        void setBarColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        void stop() {
            running = false;
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float t = (SystemClock.elapsedRealtime() - startMs) * 0.0065f;
            float barW = dp(2.6f);
            float gap = (w - barW * 3f) * 0.5f;
            float[] heights = new float[]{
                    0.35f + 0.65f * Math.abs((float) Math.sin(t)),
                    0.30f + 0.70f * Math.abs((float) Math.sin(t * 1.35f + 1.1f)),
                    0.35f + 0.65f * Math.abs((float) Math.sin(t * 0.9f + 2.3f))
            };
            float rad = barW * 0.5f;
            for (int i = 0; i < 3; i++) {
                float left = i * (barW + gap);
                float bh = Math.max(barW, h * heights[i]);
                rect.set(left, h - bh, left + barW, h);
                canvas.drawRoundRect(rect, rad, rad, paint);
            }
            if (running && isAttachedToWindow()) {
                postInvalidateOnAnimation();
            }
        }
    }

    /** Crisp 3-line lyrics quote icon for the bottom Lyrics toggle button. */
    private static final class LyricsLinesIconView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();

        LyricsLinesIconView(Context context) {
            super(context);
            paint.setColor(0xE6FFFFFF);
            paint.setStyle(android.graphics.Paint.Style.FILL);
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            float lineH = dp(2.1f);
            float rad = lineH * 0.5f;
            float y0 = h * 0.16f;
            float y1 = h * 0.50f - lineH * 0.5f;
            float y2 = h * 0.84f - lineH;
            rect.set(0, y0, w, y0 + lineH);
            canvas.drawRoundRect(rect, rad, rad, paint);
            rect.set(0, y1, w * 0.82f, y1 + lineH);
            canvas.drawRoundRect(rect, rad, rad, paint);
            rect.set(0, y2, w * 0.58f, y2 + lineH);
            canvas.drawRoundRect(rect, rad, rad, paint);
        }
    }
}
