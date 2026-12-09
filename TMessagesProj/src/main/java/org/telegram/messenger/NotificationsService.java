/*
 * This is the source code of Telegram for Android v. 1.3.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.text.TextUtils;

import androidx.core.app.NotificationCompat;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.LaunchActivity;
import org.telegram.utils.settings.SharedSettings;

public class NotificationsService extends Service implements NotificationCenter.NotificationCenterDelegate {

    public static final String ACTION_UPDATE_NOTIFICATION = "org.telegram.lotus.UPDATE_BG_NOTIF";
    public static final String ACTION_PAUSE_BACKGROUND = "org.telegram.lotus.PAUSE_BG_SERVICE";

    private static final String LOTUS_BG_CHANNEL_ID = "lotus_background_service_v1";
    private static final int LOTUS_BG_NOTIFICATION_ID = 70705;
    private static final long LIVE_STATUS_DEBOUNCE_MS = 1200L;

    public static final String[] KAOMOJI_PRESETS = new String[]{
            "┐(￣▽￣)┌",
            "❀ ( ˘︶˘ ).｡.:*♡",
            "✧ ૮ ˶ᵔ ᵕ ᵔ˶ ა ✧",
            "✿ (ﾉ◕ヮ◕)ﾉ*:･ﾟ✧",
            "(づ｡◕‿‿◕｡)づ"
    };

    private static volatile NotificationsService activeInstance;
    private static volatile boolean foregroundRunning;

    private boolean foregroundActive;
    private boolean stoppedByTimeout;
    private boolean channelConfigured;
    private String cachedChannelName;
    private String lastShownTitle;
    private String lastShownText;
    private PendingIntent cachedContentIntent;

    private int observedAccount = -1;
    private boolean observingScreenState;
    private boolean pendingLiveStatusUpdate;

    private final Runnable liveStatusUpdateRunnable = () -> {
        if (!SharedSettings.backgroundService.get()
                || SharedSettings.backgroundNotifStyle.get() != SharedSettings.BackgroundNotifStyle.LIVE_STATUS) {
            return;
        }
        if (!ApplicationLoader.isScreenOn) {
            pendingLiveStatusUpdate = true;
            return;
        }
        pendingLiveStatusUpdate = false;
        ensureForegroundState(false);
    };

    public static boolean isRunning() {
        return activeInstance != null;
    }

    public static boolean isRunningForMode(boolean expectForeground) {
        return activeInstance != null && foregroundRunning == expectForeground;
    }

    public static void refreshNotification() {
        if (ApplicationLoader.applicationContext == null) {
            return;
        }
        if (!SharedSettings.backgroundService.get()) {
            ApplicationLoader.startPushService();
            return;
        }
        NotificationsService instance = activeInstance;
        if (instance != null && foregroundRunning) {
            AndroidUtilities.runOnUIThread(instance::refreshFromSettings);
            return;
        }
        try {
            Intent intent = new Intent(ApplicationLoader.applicationContext, NotificationsService.class);
            intent.setAction(ACTION_UPDATE_NOTIFICATION);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ApplicationLoader.applicationContext.startForegroundService(intent);
            } else {
                ApplicationLoader.applicationContext.startService(intent);
            }
        } catch (Throwable ignore) {
            ApplicationLoader.startPushService();
        }
    }

    private static boolean isLegacyPushEnabled() {
        SharedPreferences preferences = MessagesController.getGlobalNotificationsSettings();
        if (preferences.contains("pushService")) {
            return preferences.getBoolean("pushService", true);
        }
        return MessagesController.getMainSettings(UserConfig.selectedAccount).getBoolean("keepAliveService", false);
    }

    private void refreshFromSettings() {
        if (activeInstance != this) {
            return;
        }
        if (!SharedSettings.backgroundService.get()) {
            stopForegroundCompat();
            if (!isLegacyPushEnabled()) {
                stopSelf();
            }
            return;
        }
        syncObservers();
        ensureForegroundState(!foregroundActive);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        stoppedByTimeout = false;
        ApplicationLoader.postInitApplication();
        syncObservers();
        if (SharedSettings.backgroundService.get()) {
            ensureForegroundState(true);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        final String action = intent != null ? intent.getAction() : null;
        if (ACTION_PAUSE_BACKGROUND.equals(action)) {
            SharedSettings.backgroundService.set(false);
            ConnectionsManager.syncPushConnectionsForBackgroundService();
            stopForegroundCompat();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean lotusBackground = SharedSettings.backgroundService.get();
        boolean legacyPush = isLegacyPushEnabled();
        if (!lotusBackground && !legacyPush) {
            stopForegroundCompat();
            stopSelf();
            return START_NOT_STICKY;
        }
        syncObservers();
        if (lotusBackground) {
            ensureForegroundState(!foregroundActive);
        } else {
            stopForegroundCompat();
        }
        return START_STICKY;
    }

    @Override
    public void onTimeout(int startId) {
        handleForegroundTimeout(startId);
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        handleForegroundTimeout(startId);
    }

    private void handleForegroundTimeout(int startId) {
        stoppedByTimeout = true;
        AndroidUtilities.cancelRunOnUIThread(liveStatusUpdateRunnable);
        unregisterObservers();
        stopForegroundCompat();
        stopSelf(startId);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        AndroidUtilities.cancelRunOnUIThread(liveStatusUpdateRunnable);
        unregisterObservers();
        if (activeInstance == this) {
            activeInstance = null;
        }
        foregroundRunning = false;
        foregroundActive = false;
        cachedContentIntent = null;
        lastShownTitle = null;
        lastShownText = null;
        if (!stoppedByTimeout && Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            if (SharedSettings.backgroundService.get() || isLegacyPushEnabled()) {
                Intent intent = new Intent("org.telegram.start");
                intent.setPackage(getPackageName());
                sendBroadcast(intent);
            }
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (!SharedSettings.backgroundService.get()
                || SharedSettings.backgroundNotifStyle.get() != SharedSettings.BackgroundNotifStyle.LIVE_STATUS) {
            return;
        }
        if (id == NotificationCenter.didUpdateConnectionState) {
            if (!ApplicationLoader.isScreenOn) {
                pendingLiveStatusUpdate = true;
                return;
            }
            AndroidUtilities.cancelRunOnUIThread(liveStatusUpdateRunnable);
            AndroidUtilities.runOnUIThread(liveStatusUpdateRunnable, LIVE_STATUS_DEBOUNCE_MS);
        } else if (id == NotificationCenter.screenStateChanged) {
            if (ApplicationLoader.isScreenOn && pendingLiveStatusUpdate) {
                pendingLiveStatusUpdate = false;
                AndroidUtilities.cancelRunOnUIThread(liveStatusUpdateRunnable);
                ensureForegroundState(false);
            }
        }
    }

    private void syncObservers() {
        boolean needLiveObservers = SharedSettings.backgroundService.get()
                && SharedSettings.backgroundNotifStyle.get() == SharedSettings.BackgroundNotifStyle.LIVE_STATUS;
        if (!needLiveObservers) {
            AndroidUtilities.cancelRunOnUIThread(liveStatusUpdateRunnable);
            pendingLiveStatusUpdate = false;
            unregisterObservers();
            return;
        }
        int targetAccount = UserConfig.selectedAccount;
        if (targetAccount < 0 || targetAccount >= UserConfig.MAX_ACCOUNT_COUNT) {
            targetAccount = 0;
        }
        if (observedAccount != targetAccount) {
            if (observedAccount >= 0) {
                NotificationCenter.getInstance(observedAccount).removeObserver(this, NotificationCenter.didUpdateConnectionState);
            }
            observedAccount = targetAccount;
            NotificationCenter.getInstance(observedAccount).addObserver(this, NotificationCenter.didUpdateConnectionState);
        }
        if (!observingScreenState) {
            NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.screenStateChanged);
            observingScreenState = true;
        }
    }

    private void unregisterObservers() {
        if (observedAccount >= 0) {
            NotificationCenter.getInstance(observedAccount).removeObserver(this, NotificationCenter.didUpdateConnectionState);
            observedAccount = -1;
        }
        if (observingScreenState) {
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.screenStateChanged);
            observingScreenState = false;
        }
    }

    private void ensureForegroundState(boolean requireStartForeground) {
        if (!SharedSettings.backgroundService.get()) {
            stopForegroundCompat();
            return;
        }
        ensureChannel();
        String title = LocaleController.getString(R.string.LotusBrandName);
        String text = resolveStatusText();
        if (foregroundActive && !requireStartForeground
                && TextUtils.equals(title, lastShownTitle)
                && TextUtils.equals(text, lastShownText)) {
            return;
        }

        Notification notification = buildNotification(title, text);
        if (!foregroundActive || requireStartForeground) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(LOTUS_BG_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                } else {
                    startForeground(LOTUS_BG_NOTIFICATION_ID, notification);
                }
                foregroundActive = true;
                foregroundRunning = true;
                lastShownTitle = title;
                lastShownText = text;
            } catch (Throwable e) {
                try {
                    startForeground(LOTUS_BG_NOTIFICATION_ID, notification);
                    foregroundActive = true;
                    foregroundRunning = true;
                    lastShownTitle = title;
                    lastShownText = text;
                } catch (Throwable ignored) {
                    FileLog.e(e);
                }
            }
        } else {
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                try {
                    manager.notify(LOTUS_BG_NOTIFICATION_ID, notification);
                    lastShownTitle = title;
                    lastShownText = text;
                } catch (Throwable ignore) {
                }
            }
        }
    }

    private void stopForegroundCompat() {
        if (foregroundActive) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                } else {
                    stopForeground(true);
                }
            } catch (Throwable ignore) {
            }
            foregroundActive = false;
        }
        foregroundRunning = false;
        lastShownTitle = null;
        lastShownText = null;
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            try {
                manager.cancel(LOTUS_BG_NOTIFICATION_ID);
            } catch (Throwable ignore) {
            }
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        String channelName = LocaleController.getString(R.string.LotusBackgroundChannelName);
        if (TextUtils.isEmpty(channelName)) {
            channelName = "LotusGram Background Service";
        }
        if (channelConfigured && TextUtils.equals(cachedChannelName, channelName)) {
            return;
        }
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        NotificationChannel existing = manager.getNotificationChannel(LOTUS_BG_CHANNEL_ID);
        if (existing == null) {
            NotificationChannel channel = new NotificationChannel(
                    LOTUS_BG_CHANNEL_ID,
                    channelName,
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription(LocaleController.getString(R.string.LotusBackgroundChannelDesc));
            channel.setShowBadge(false);
            channel.enableLights(false);
            channel.enableVibration(false);
            channel.setSound(null, null);
            try {
                manager.createNotificationChannel(channel);
                channelConfigured = true;
                cachedChannelName = channelName;
            } catch (Throwable ignore) {
            }
        } else {
            if (!TextUtils.equals(existing.getName(), channelName)) {
                existing.setName(channelName);
                try {
                    manager.createNotificationChannel(existing);
                } catch (Throwable ignore) {
                }
            }
            channelConfigured = true;
            cachedChannelName = channelName;
        }
    }

    private PendingIntent getContentIntent() {
        if (cachedContentIntent != null) {
            return cachedContentIntent;
        }
        int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pendingFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        Intent launchIntent = new Intent(this, LaunchActivity.class);
        launchIntent.setAction(Intent.ACTION_MAIN);
        launchIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        launchIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        cachedContentIntent = PendingIntent.getActivity(this, 70705, launchIntent, pendingFlags);
        return cachedContentIntent;
    }

    private Notification buildNotification(String title, String text) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, LOTUS_BG_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_lotus_bg_notif)
                .setColor(0xFFE996BF)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(getContentIntent())
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setLocalOnly(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC);

        return builder.build();
    }

    private String resolveStatusText() {
        SharedSettings.BackgroundNotifStyle style = SharedSettings.backgroundNotifStyle.get();
        if (style == SharedSettings.BackgroundNotifStyle.CUSTOM) {
            String custom = SharedSettings.backgroundNotifCustomText.get();
            if (!TextUtils.isEmpty(custom) && !TextUtils.isEmpty(custom.trim())) {
                return custom.trim();
            }
            return LocaleController.getString(R.string.LotusBgMinimalText);
        }
        if (style == SharedSettings.BackgroundNotifStyle.MINIMAL) {
            return LocaleController.getString(R.string.LotusBgMinimalText);
        }
        if (style == SharedSettings.BackgroundNotifStyle.LIVE_STATUS) {
            int acc = UserConfig.selectedAccount;
            if (acc < 0 || acc >= UserConfig.MAX_ACCOUNT_COUNT) {
                acc = 0;
            }
            int state = ConnectionsManager.getInstance(acc).getConnectionState();
            if (state == ConnectionsManager.ConnectionStateConnected) {
                return LocaleController.getString(R.string.LotusBgLiveConnected);
            } else if (state == ConnectionsManager.ConnectionStateUpdating) {
                return LocaleController.getString(R.string.LotusBgLiveUpdating);
            } else if (state == ConnectionsManager.ConnectionStateWaitingForNetwork) {
                return LocaleController.getString(R.string.LotusBgLiveWaiting);
            }
            return LocaleController.getString(R.string.LotusBgLiveConnecting);
        }
        int idx = SharedSettings.backgroundKaomojiIndex.get();
        if (idx < 0 || idx >= KAOMOJI_PRESETS.length) {
            idx = 0;
        }
        return KAOMOJI_PRESETS[idx];
    }
}
