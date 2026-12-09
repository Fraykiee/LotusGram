package org.telegram.utils.lotus;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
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

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener = controllers -> {
        bindControllers(controllers);
        inspectActiveSessions(controllers);
    };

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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        try {
            sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (sessionManager == null) return;
            ComponentName cn = new ComponentName(this, LotusMediaRpcService.class);
            sessionManager.addOnActiveSessionsChangedListener(sessionsListener, cn);
            List<MediaController> initial = sessionManager.getActiveSessions(cn);
            bindControllers(initial);
            inspectActiveSessions(initial);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        unbindAll();
        if (sessionManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(sessionsListener);
            } catch (Throwable ignore) {
            }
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        unbindAll();
        if (controllers == null) return;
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
                    inspectActiveSessions(activeControllers);
                }

                @Override
                public void onMetadataChanged(@Nullable MediaMetadata metadata) {
                    inspectActiveSessions(activeControllers);
                }
            };
            try {
                ctrl.registerCallback(cb);
                activeControllers.add(ctrl);
                registeredCallbacks.add(cb);
            } catch (Throwable ignore) {
            }
        }
    }

    private void inspectActiveSessions(@Nullable List<MediaController> controllers) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return;
        String ownPkg = ApplicationLoader.applicationContext != null
                ? ApplicationLoader.applicationContext.getPackageName()
                : getPackageName();
        if (controllers != null) {
            for (MediaController ctrl : controllers) {
                if (ctrl == null || TextUtils.equals(ownPkg, ctrl.getPackageName())) continue;
                PlaybackState state = ctrl.getPlaybackState();
                if (state == null || state.getState() != PlaybackState.STATE_PLAYING) continue;
                MediaMetadata meta = ctrl.getMetadata();
                if (meta == null) continue;
                String title = meta.getString(MediaMetadata.METADATA_KEY_TITLE);
                if (TextUtils.isEmpty(title)) continue;
                String artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST);
                if (TextUtils.isEmpty(artist)) {
                    artist = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
                }
                long duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
                long position = Math.max(0L, state.getPosition());
                Bitmap art = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) {
                    art = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
                }
                String source = mapPackageToSource(ctrl.getPackageName());
                LotusMusicRpcController.getInstance().onExternalPlaybackChanged(
                        title, artist != null ? artist : "", source, duration, position, true, art
                );
                return;
            }
        }
        LotusMusicRpcController.getInstance().onExternalPlaybackStopped();
    }

    public static String mapPackageToSource(@Nullable String pkg) {
        if (TextUtils.isEmpty(pkg)) return "music";
        String lower = pkg.toLowerCase();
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
