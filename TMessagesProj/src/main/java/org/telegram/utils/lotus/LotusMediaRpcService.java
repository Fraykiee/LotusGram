package org.telegram.utils.lotus;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.utils.settings.SharedSettings;
import org.telegram.messenger.FileLog;

import java.util.ArrayList;
import java.util.List;

/**
 * Listens to active Android MediaSessions (Spotify, Yandex Music, VK Music, YouTube Music,
 * SoundCloud, Apple Music, etc.) and forwards playback metadata to {@link LotusMusicRpcController}.
 */
public class LotusMediaRpcService extends NotificationListenerService {

    private MediaSessionManager sessionManager;
    private final List<MediaController> activeControllers = new ArrayList<>();
    private final List<MediaController.Callback> registeredCallbacks = new ArrayList<>();

    private static volatile LotusMediaRpcService connected;
    private static final long SESSION_CHECK_MS = 20_000L;
    private static final long STOP_GRACE_MS = 1_500L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable rescan = this::refreshSessions;
    private boolean stopPending;
    private final Runnable confirmPlaying = new Runnable() {
        @Override public void run() {
            if (connected != LotusMediaRpcService.this || !SharedSettings.musicRpcEnabled.get()) return;
            inspectActiveSessions();
        }
    };
    private final Runnable stop = () -> {
        stopPending = false;
        if (connected != this) return;
        if (readPlayingSession()) {
            main.removeCallbacks(confirmPlaying);
            main.postDelayed(confirmPlaying, SESSION_CHECK_MS);
        } else if (LotusMusicRpcController.hasInstance()) {
            LotusMusicRpcController.getInstance().onExternalPlaybackStopped();
        }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener = controllers -> {
        if (connected != this) return;
        main.removeCallbacks(rescan);
        bindControllers(controllers);
        inspectActiveSessions();
    };

    /** Re-read an already playing song when RPC is enabled or the app returns to the foreground. */
    public static void refresh(Context context) {
        LotusMediaRpcService service = connected;
        if (service != null) {
            service.main.removeCallbacks(service.rescan);
            service.main.post(service.rescan);
        } else if (SharedSettings.musicRpcEnabled.get() && isPermissionGranted(context)) {
            try {
                requestRebind(new ComponentName(context, LotusMediaRpcService.class));
            } catch (RuntimeException error) {
                FileLog.w("Lotus RPC rebind: " + error.getClass().getSimpleName());
            }
        }
    }

    public static boolean isPermissionGranted(Context context) {
        if (context == null) return false;
        try {
            String flat = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
            if (TextUtils.isEmpty(flat)) return false;
            String pkg = context.getPackageName();
            return flat.contains(pkg + "/" + LotusMediaRpcService.class.getName())
                    || flat.contains(pkg + "/.utils.lotus.LotusMediaRpcService")
                    || flat.contains(LotusMediaRpcService.class.getName());
        } catch (Throwable ignore) {
            return false;
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = this;
        sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        if (sessionManager == null) return;
        try {
            sessionManager.addOnActiveSessionsChangedListener(sessionsListener,
                    new ComponentName(this, LotusMediaRpcService.class), main);
        } catch (RuntimeException error) {
            FileLog.w("Lotus RPC listener: " + error.getClass().getSimpleName());
        }
        refreshSessions();
    }

    private void refreshSessions() {
        main.removeCallbacks(rescan);
        if (connected != this || sessionManager == null) return;
        if (!SharedSettings.musicRpcEnabled.get()) {
            cancelChecks();
            unbindAll();
            return;
        }
        try {
            List<MediaController> sessions = sessionManager.getActiveSessions(
                    new ComponentName(this, LotusMediaRpcService.class));
            bindControllers(sessions);
            inspectActiveSessions();
        } catch (RuntimeException error) {
            FileLog.w("Lotus RPC sessions: " + error.getClass().getSimpleName());
            if (error instanceof SecurityException) {
                unbindAll();
                if (LotusMusicRpcController.hasInstance()) LotusMusicRpcController.getInstance().onExternalPlaybackStopped();
                return;
            }
        }
        if (activeControllers.isEmpty() && connected == this) main.postDelayed(rescan, 60_000L);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        disconnect();
        refresh(this);
    }

    @Override
    public void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    private void disconnect() {
        main.removeCallbacks(rescan);
        cancelChecks();
        unbindAll();
        if (sessionManager != null) {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(sessionsListener);
            } catch (RuntimeException ignored) {
            }
            sessionManager = null;
        }
        if (connected == this) {
            connected = null;
            if (LotusMusicRpcController.hasInstance()) LotusMusicRpcController.getInstance().onExternalPlaybackStopped();
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        // Not reading notification text; MediaSessionManager callbacks handle playback metadata.
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
    }

    private void unbindAll() {
        for (int i = 0; i < activeControllers.size() && i < registeredCallbacks.size(); i++) {
            try {
                activeControllers.get(i).unregisterCallback(registeredCallbacks.get(i));
            } catch (Throwable ignore) {
            }
        }
        activeControllers.clear();
        registeredCallbacks.clear();
    }

    private void bindControllers(@Nullable List<MediaController> controllers) {
        unbindAll();
        if (controllers == null || !SharedSettings.musicRpcEnabled.get()) return;
        String ownPkg = getPackageName();
        for (MediaController ctrl : controllers) {
            if (ctrl == null) continue;
            if (TextUtils.equals(ownPkg, ctrl.getPackageName())) {
                // Own Telegram player is handled directly via MediaController notifications
                continue;
            }
            MediaController.Callback cb = new MediaController.Callback() {
                @Override
                public void onPlaybackStateChanged(@Nullable PlaybackState state) {
                    inspectActiveSessions();
                }

                @Override
                public void onSessionDestroyed() {
                    main.removeCallbacks(rescan);
                    main.post(rescan);
                }

                @Override
                public void onMetadataChanged(@Nullable MediaMetadata metadata) {
                    inspectActiveSessions();
                }
            };
            try {
                ctrl.registerCallback(cb, main);
                activeControllers.add(ctrl);
                registeredCallbacks.add(cb);
            } catch (Throwable ignore) {
            }
        }
    }

    private void cancelChecks() {
        main.removeCallbacks(confirmPlaying);
        main.removeCallbacks(stop);
        stopPending = false;
    }

    private void inspectActiveSessions() {
        if (connected != this || !SharedSettings.musicRpcEnabled.get()) return;
        if (readPlayingSession()) {
            cancelChecks();
            // Renew the track even if the player emits no callbacks for several minutes.
            main.postDelayed(confirmPlaying, SESSION_CHECK_MS);
        } else if (!stopPending) {
            main.removeCallbacks(confirmPlaying);
            stopPending = true;
            main.postDelayed(stop, STOP_GRACE_MS);
        }
    }

    private boolean readPlayingSession() {
        if (!SharedSettings.musicRpcEnabled.get()) return false;
        for (MediaController ctrl : activeControllers) {
            try {
                PlaybackState state = ctrl.getPlaybackState();
                if (state == null || state.getState() != PlaybackState.STATE_PLAYING) continue;
                MediaMetadata meta = ctrl.getMetadata();
                if (meta == null) continue;
                String title = firstText(meta, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                if (title.isEmpty()) continue;
                String artist = firstText(meta, MediaMetadata.METADATA_KEY_ARTIST,
                        MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                long duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
                long position = state.getPosition();
                long since = state.getLastPositionUpdateTime();
                if (since > 0 && state.getPosition() >= 0 && state.getPlaybackSpeed() > 0) {
                    position += Math.round(Math.max(0L, SystemClock.elapsedRealtime() - since)
                            * (double) state.getPlaybackSpeed());
                }
                if (duration > 0) position = Math.min(duration, position);
                Bitmap art = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) art = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (art == null) art = meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
                LotusMusicRpcController.getInstance().onExternalPlaybackChanged(title, artist,
                        mapPackageToSource(ctrl.getPackageName()), duration, position, true, art);
                return true;
            } catch (RuntimeException error) {
                FileLog.w("Lotus RPC player: " + error.getClass().getSimpleName());
            }
        }
        return false;
    }

    private static String firstText(MediaMetadata meta, String... keys) {
        for (String key : keys) {
            CharSequence value = meta.getText(key);
            if (value != null && !value.toString().trim().isEmpty()) return value.toString().trim();
        }
        return "";
    }

    public static String mapPackageToSource(@Nullable String pkg) {
        if (TextUtils.isEmpty(pkg)) return "music";
        String lower = pkg.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("spotify")) return "spotify";
        if (lower.contains("yandex.music")) return "yandex";
        if (lower.contains("youtube.music")) return "youtube_music";
        if (lower.contains("youtube")) return "youtube";
        if (lower.contains("soundcloud")) return "soundcloud";
        if (lower.contains("vk") || lower.contains("uma.music")) return "vk";
        if (lower.contains("apple.android.music")) return "apple_music";
        if (lower.contains("deezer")) return "deezer";
        if (lower.contains("mts.music") || lower.contains("zvuk")) return "zvuk";
        return "music";
    }
}
