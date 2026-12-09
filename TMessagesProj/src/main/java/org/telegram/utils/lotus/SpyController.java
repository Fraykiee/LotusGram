package org.telegram.utils.lotus;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Spy Mode controller backed by an isolated SQLite database (lotus_spy.db)
 * plus lock-free/concurrent memory caches for fast message cell rendering.
 */
public final class SpyController implements NotificationCenter.NotificationCenterDelegate {

    public static final String MEDIA_TEXT = "TEXT";
    public static final String MEDIA_PHOTO = "PHOTO";
    public static final String MEDIA_VIDEO = "VIDEO";
    public static final String MEDIA_ROUND_VIDEO = "ROUND_VIDEO";
    public static final String MEDIA_VOICE = "VOICE";
    public static final String MEDIA_AUDIO = "AUDIO";
    public static final String MEDIA_DOCUMENT = "DOCUMENT";
    public static final String MEDIA_STICKER = "STICKER";
    public static final String MEDIA_GIF = "GIF";

    public static final class EditRecord {
        public final String text;
        public final int editedAt;

        public EditRecord(String text, int editedAt) {
            this.text = text;
            this.editedAt = editedAt;
        }
    }

    public static final class SavedDeletedItem {
        public final int account;
        public final long dialogId;
        public final int msgId;
        public final long senderId;
        public final int msgDate;
        public final int deletedAt;
        public final String text;
        public final String mediaType;
        public final String fileName;
        public final String mimeType;
        public final long fileSize;
        public final String attachmentPath;
        public final boolean orphanFile;

        public SavedDeletedItem(
                int account,
                long dialogId,
                int msgId,
                long senderId,
                int msgDate,
                int deletedAt,
                String text,
                String mediaType,
                String fileName,
                String mimeType,
                long fileSize,
                String attachmentPath,
                boolean orphanFile
        ) {
            this.account = account;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.senderId = senderId;
            this.msgDate = msgDate;
            this.deletedAt = deletedAt;
            this.text = text;
            this.mediaType = TextUtils.isEmpty(mediaType) ? MEDIA_TEXT : mediaType;
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.fileSize = fileSize;
            this.attachmentPath = attachmentPath;
            this.orphanFile = orphanFile;
        }

        public boolean hasLocalFile() {
            return !TextUtils.isEmpty(attachmentPath) && new File(attachmentPath).isFile();
        }
    }

    public static final int[] QUOTA_PRESETS_MB = {300, 1024, 2048, 5120, 16384, -1};

    private static final String PREFS_NAME = "lotus_spy_config";
    private static final String DB_NAME = "lotus_spy.db";
    private static final int DB_VERSION = 3;
    private static final String ATTACHMENTS_FOLDER_NAME = "lotus_saved_attachments";

    private static final long MAX_BG_PREFETCH_BYTES_WIFI = 15L * 1024L * 1024L;
    private static final long MAX_BG_PREFETCH_BYTES_MOBILE = 5L * 1024L * 1024L;
    private static final long MAX_BG_PREFETCH_PHOTO_BYTES = 10L * 1024L * 1024L;
    private static final long PENDING_MEDIA_TTL_MS = 10 * 60_000L;
    private static final int MAX_PENDING_MEDIA = 64;

    private static volatile SpyController instance;

    private final SharedPreferences prefs;
    private final DispatchQueue queue = new DispatchQueue("LotusSpyQueue");
    private final SpyDatabaseHelper dbHelper;

    private static final int DELETED_BITSET_WORDS = 64; // 4096-bit (512B) lock-free pre-filter
    private static final int DELETED_BITSET_MASK = (DELETED_BITSET_WORDS << 6) - 1;
    private volatile AtomicLongArray deletedMsgIdBits = new AtomicLongArray(DELETED_BITSET_WORDS);
    private final Set<String> deletedKeys = ConcurrentHashMap.newKeySet();
    private final Set<Long> exceptionDialogIds = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Integer> lastSeenCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> persistedLastSeenCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> readDateExactCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> recentSelfDeleted = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PendingLastSeen> pendingLastSeenWrites = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PendingReadDate> pendingReadDateWrites = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PendingMediaSave> pendingDeletedMedia = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, Integer> savedArchiveCounts = new ConcurrentHashMap<>();
    private final boolean[] observingFileAccounts = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static final long SELF_DELETE_TTL_MS = 60_000L;
    private static final long BATCH_FLUSH_DELAY_MS = 5_000L;
    private static final int ONLINE_LAST_SEEN_DB_MIN_DELTA_SEC = 60;
    private final Runnable flushBatchRunnable = this::flushPendingWritesOnQueue;
    private final AtomicBoolean flushScheduled = new AtomicBoolean(false);
    private volatile boolean cachesLoaded;
    private volatile boolean saveDeletedMessages;
    private volatile boolean saveEditHistory;
    private volatile boolean saveAttachments;
    private volatile boolean saveReadDate;
    private volatile boolean saveLastSeen;
    private volatile int attachmentsQuotaIndex;
    private volatile File cachedAttachmentsDir;

    private static final class PendingMediaSave {
        final int account;
        final long dialogId;
        final int msgId;
        final String preferredFileName;
        final long expiresAtMs;

        PendingMediaSave(int account, long dialogId, int msgId, String preferredFileName, long expiresAtMs) {
            this.account = account;
            this.dialogId = dialogId;
            this.msgId = msgId;
            this.preferredFileName = preferredFileName;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final class PendingLastSeen {
        final int account;
        final long userId;
        final int lastSeen;
        final int recordedAt;

        PendingLastSeen(int account, long userId, int lastSeen, int recordedAt) {
            this.account = account;
            this.userId = userId;
            this.lastSeen = lastSeen;
            this.recordedAt = recordedAt;
        }
    }

    private static final class PendingReadDate {
        final int account;
        final long dialogId;
        final int maxId;
        final int readAt;

        PendingReadDate(int account, long dialogId, int maxId, int readAt) {
            this.account = account;
            this.dialogId = dialogId;
            this.maxId = maxId;
            this.readAt = readAt;
        }
    }

    private SpyController() {
        Context context = ApplicationLoader.applicationContext;
        prefs = context.getSharedPreferences(PREFS_NAME, Activity.MODE_PRIVATE);
        reloadSettingsFromPrefs();
        dbHelper = new SpyDatabaseHelper(context);
        loadCachesAsync();
    }

    public void reloadSettingsFromPrefs() {
        saveDeletedMessages = prefs.getBoolean("save_deleted_messages", true);
        saveEditHistory = prefs.getBoolean("save_edit_history", true);
        saveAttachments = prefs.getBoolean("save_attachments", true);
        saveReadDate = prefs.getBoolean("save_read_date", true);
        saveLastSeen = prefs.getBoolean("save_last_seen", true);
        int defaultIdx = QUOTA_PRESETS_MB.length - 1;
        int idx = prefs.getInt("attachments_quota_idx", defaultIdx);
        attachmentsQuotaIndex = (idx < 0 || idx >= QUOTA_PRESETS_MB.length) ? defaultIdx : idx;
    }

    public static boolean hasInstance() {
        return instance != null;
    }

    public static SpyController getInstance() {
        if (instance == null) {
            synchronized (SpyController.class) {
                if (instance == null) {
                    instance = new SpyController();
                }
            }
        }
        return instance;
    }

    // --- Settings ---

    public boolean isSaveDeletedMessages() {
        return saveDeletedMessages;
    }

    public void setSaveDeletedMessages(boolean value) {
        saveDeletedMessages = value;
        prefs.edit().putBoolean("save_deleted_messages", value).apply();
        notifyMessagesRefreshed();
    }

    public boolean isSaveEditHistory() {
        return saveEditHistory;
    }

    public void setSaveEditHistory(boolean value) {
        saveEditHistory = value;
        prefs.edit().putBoolean("save_edit_history", value).apply();
    }

    public boolean isSaveAttachments() {
        return saveAttachments;
    }

    public void setSaveAttachments(boolean value) {
        saveAttachments = value;
        prefs.edit().putBoolean("save_attachments", value).apply();
    }

    public int getAttachmentsQuotaIndex() {
        return attachmentsQuotaIndex;
    }

    public void setAttachmentsQuotaIndex(int index) {
        int clamped = Math.max(0, Math.min(QUOTA_PRESETS_MB.length - 1, index));
        attachmentsQuotaIndex = clamped;
        prefs.edit().putInt("attachments_quota_idx", clamped).apply();
        queue.postRunnable(this::trimAttachmentsIfNeeded);
    }

    public int getAttachmentsQuotaMb() {
        return QUOTA_PRESETS_MB[attachmentsQuotaIndex];
    }

    public boolean isSaveReadDate() {
        return saveReadDate;
    }

    public void setSaveReadDate(boolean value) {
        saveReadDate = value;
        prefs.edit().putBoolean("save_read_date", value).apply();
    }

    public boolean isSaveLastSeen() {
        return saveLastSeen;
    }

    public void setSaveLastSeen(boolean value) {
        saveLastSeen = value;
        prefs.edit().putBoolean("save_last_seen", value).apply();
    }

    // --- Exceptions ---

    public boolean isDialogExcluded(long dialogId) {
        ensureCachesLoadedSync();
        return exceptionDialogIds.contains(dialogId);
    }

    public List<Long> getExcludedDialogs() {
        ensureCachesLoadedSync();
        return new ArrayList<>(exceptionDialogIds);
    }

    public void setDialogExcluded(long dialogId, boolean excluded) {
        ensureCachesLoadedSync();
        if (excluded) {
            exceptionDialogIds.add(dialogId);
        } else {
            exceptionDialogIds.remove(dialogId);
        }
        queue.postRunnable(() -> {
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                if (excluded) {
                    ContentValues cv = new ContentValues();
                    cv.put("dialog_id", dialogId);
                    db.insertWithOnConflict("spy_exceptions", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                } else {
                    db.delete("spy_exceptions", "dialog_id = ?", new String[]{String.valueOf(dialogId)});
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    // --- Deleted Messages ---

    public void recordSelfDeleted(int account, long dialogId, List<Integer> msgIds) {
        if (msgIds == null || msgIds.isEmpty()) {
            return;
        }
        long expires = android.os.SystemClock.elapsedRealtime() + SELF_DELETE_TTL_MS;
        List<Integer> copy = new ArrayList<>(msgIds);
        for (int i = 0; i < copy.size(); i++) {
            int mid = copy.get(i);
            recentSelfDeleted.put(msgKey(account, dialogId, mid), expires);
            if (dialogId != 0) {
                recentSelfDeleted.put(msgKey(account, 0L, mid), expires);
            }
            deletedKeys.remove(msgKey(account, dialogId, mid));
            deletedKeys.remove(msgKey(account, 0L, mid));
        }
        queue.postRunnable(() -> {
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                db.beginTransaction();
                try {
                    for (int i = 0; i < copy.size(); i++) {
                        String midStr = String.valueOf(copy.get(i));
                        if (dialogId != 0) {
                            db.delete("deleted_messages", "account = ? AND (dialog_id = ? OR dialog_id = 0) AND msg_id = ?",
                                    new String[]{String.valueOf(account), String.valueOf(dialogId), midStr});
                        } else {
                            db.delete("deleted_messages", "account = ? AND msg_id = ?",
                                    new String[]{String.valueOf(account), midStr});
                        }
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    public boolean isRecentlySelfDeleted(int account, long dialogId, int msgId) {
        if (recentSelfDeleted.isEmpty() || msgId == 0) {
            return false;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        String exactKey = msgKey(account, dialogId, msgId);
        Long exact = recentSelfDeleted.get(exactKey);
        if (exact != null) {
            if (now <= exact) {
                return true;
            }
            recentSelfDeleted.remove(exactKey);
        }
        if (dialogId != 0) {
            String zeroKey = msgKey(account, 0L, msgId);
            Long zero = recentSelfDeleted.get(zeroKey);
            if (zero != null) {
                if (now <= zero) {
                    return true;
                }
                recentSelfDeleted.remove(zeroKey);
            }
        }
        return false;
    }

    private static int deletedBitIndex(int msgId) {
        return (msgId ^ (msgId >>> 12)) & DELETED_BITSET_MASK;
    }

    private static void setDeletedBit(AtomicLongArray bits, int msgId) {
        int bit = deletedBitIndex(msgId);
        int word = bit >>> 6;
        long mask = 1L << (bit & 63);
        long prev;
        do {
            prev = bits.get(word);
            if ((prev & mask) != 0L) {
                return;
            }
        } while (!bits.compareAndSet(word, prev, prev | mask));
    }

    private void markDeletedBit(int msgId) {
        setDeletedBit(deletedMsgIdBits, msgId);
    }

    private boolean mayHaveDeletedMsgId(int msgId) {
        int bit = deletedBitIndex(msgId);
        return (deletedMsgIdBits.get(bit >>> 6) & (1L << (bit & 63))) != 0L;
    }

    private void populateBitsetFromKeys(AtomicLongArray target) {
        for (String key : deletedKeys) {
            if (key == null) continue;
            int lastColon = key.lastIndexOf(':');
            if (lastColon >= 0 && lastColon + 1 < key.length()) {
                try {
                    setDeletedBit(target, Integer.parseInt(key.substring(lastColon + 1)));
                } catch (NumberFormatException ignore) {
                }
            }
        }
    }

    private void rebuildDeletedBitset() {
        AtomicLongArray fresh = new AtomicLongArray(DELETED_BITSET_WORDS);
        populateBitsetFromKeys(fresh);
        deletedMsgIdBits = fresh;
        // Second pass guarantees zero false negatives for keys added concurrently during swap.
        populateBitsetFromKeys(fresh);
    }

    public boolean isMessageDeleted(int account, long dialogId, int msgId) {
        if (!saveDeletedMessages || msgId == 0 || !cachesLoaded || deletedKeys.isEmpty()) {
            return false;
        }
        if (!mayHaveDeletedMsgId(msgId)) {
            return false;
        }
        if (deletedKeys.contains(msgKey(account, dialogId, msgId))) {
            return true;
        }
        return dialogId != 0 && deletedKeys.contains(msgKey(account, 0L, msgId));
    }

    /**
     * Immediately marks a private/basic-group deleted message ID in memory so open chats
     * update translucency and the deleted badge on the very next frame without waiting for
     * MessagesStorage SQLite resolution. Skipped if user has excluded dialogs configured.
     */
    public boolean markTransientDeletedInMemory(int account, int msgId) {
        if (!saveDeletedMessages || msgId == 0 || !cachesLoaded || !exceptionDialogIds.isEmpty()) {
            return false;
        }
        if (isRecentlySelfDeleted(account, 0L, msgId)) {
            return false;
        }
        boolean added = deletedKeys.add(msgKey(account, 0L, msgId));
        if (added) {
            markDeletedBit(msgId);
        }
        return added;
    }

    public boolean clearTransientZeroKey(int account, int msgId) {
        if (msgId == 0) {
            return false;
        }
        return deletedKeys.remove(msgKey(account, 0L, msgId));
    }

    public void markMessagesDeleted(int account, long dialogId, List<Integer> msgIds) {
        if (msgIds == null || msgIds.isEmpty()) {
            return;
        }
        ensureCachesLoadedSync();
        if (dialogId != 0 && exceptionDialogIds.contains(dialogId)) {
            return;
        }
        int now = (int) (System.currentTimeMillis() / 1000L);
        List<Integer> copyIds = new ArrayList<>(msgIds);
        for (int i = 0; i < copyIds.size(); i++) {
            int mid = copyIds.get(i);
            deletedKeys.add(msgKey(account, dialogId, mid));
            markDeletedBit(mid);
        }
        queue.postRunnable(() -> {
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                db.beginTransaction();
                try {
                    for (int i = 0; i < copyIds.size(); i++) {
                        ContentValues cv = new ContentValues();
                        cv.put("account", account);
                        cv.put("dialog_id", dialogId);
                        cv.put("msg_id", copyIds.get(i));
                        cv.put("deleted_at", now);
                        db.insertWithOnConflict("deleted_messages", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
        notifyMessagesRefreshed();
    }

    public void preserveAttachmentsForDeleted(int account, long dialogId, List<MessageObject> messages) {
        if (!isSaveAttachments() || messages == null || messages.isEmpty()) {
            return;
        }
        for (int i = 0; i < messages.size(); i++) {
            MessageObject obj = messages.get(i);
            if (obj == null || obj.messageOwner == null) continue;
            long realDialogId = obj.getDialogId() != 0 ? obj.getDialogId() : dialogId;
            if (realDialogId != 0 && isDialogExcluded(realDialogId)) {
                continue;
            }
            preserveSingleDeletedAttachment(account, realDialogId, obj);
        }
    }

    /**
     * Event-driven, zero-polling background media prefetch so incoming photos, videos, voice notes,
     * round videos, and small files are cached locally before a sender can delete them in background.
     * Respects Power Save Mode, roaming, channel exclusions, and strict file-size caps.
     */
    public void onIncomingMessageForSpy(int account, MessageObject obj, TLRPC.Chat chat) {
        if (obj == null || obj.messageOwner == null || obj.isOut()) {
            return;
        }
        if (!isSaveDeletedMessages() || !isSaveAttachments()) {
            return;
        }
        TLRPC.Message msg = obj.messageOwner;
        if (msg.media == null
                || msg.media instanceof TLRPC.TL_messageMediaEmpty
                || msg.media instanceof TLRPC.TL_messageMediaWebPage
                || msg.media instanceof TLRPC.TL_messageMediaGeo
                || msg.media instanceof TLRPC.TL_messageMediaGeoLive
                || msg.media instanceof TLRPC.TL_messageMediaContact
                || msg.media instanceof TLRPC.TL_messageMediaPoll
                || msg.media instanceof TLRPC.TL_messageMediaDice) {
            return;
        }
        if (chat != null && ChatObject.isChannel(chat) && !chat.megagroup) {
            return;
        }
        long dialogId = obj.getDialogId();
        if (dialogId == 0 || isDialogExcluded(dialogId)) {
            return;
        }
        if (isPowerSaveOrRoaming()) {
            return;
        }
        final MessageObject finalObj = obj;
        queue.postRunnable(() -> {
            try {
                if (!isSaveDeletedMessages() || !isSaveAttachments() || isPowerSaveOrRoaming()) {
                    return;
                }
                File existing = FileLoader.getInstance(account).getPathToMessage(finalObj.messageOwner);
                if (existing != null && existing.exists() && existing.isFile() && existing.length() > 0) {
                    return;
                }
                enqueueLowPriorityMediaFetch(account, finalObj);
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    public void recordDeletedArchiveMessages(int account, List<MessageObject> messages, boolean preserveAttachments) {
        if (messages == null || messages.isEmpty()) {
            return;
        }
        final int deletedAt = (int) (System.currentTimeMillis() / 1000L);
        final List<MessageObject> copy = new ArrayList<>(messages);
        queue.postRunnable(() -> {
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                db.beginTransaction();
                try {
                    for (int i = 0; i < copy.size(); i++) {
                        MessageObject obj = copy.get(i);
                        if (obj == null || obj.messageOwner == null || obj.getId() == 0) {
                            continue;
                        }
                        long dialogId = obj.getDialogId();
                        if (dialogId != 0 && exceptionDialogIds.contains(dialogId)) {
                            continue;
                        }
                        upsertDeletedArchiveRow(db, account, dialogId, obj, deletedAt, null);
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                refreshArchiveCountLocked(db, account);
            } catch (Throwable e) {
                FileLog.e(e);
            }
            if (preserveAttachments && isSaveAttachments()) {
                for (int i = 0; i < copy.size(); i++) {
                    MessageObject obj = copy.get(i);
                    if (obj == null || obj.messageOwner == null) continue;
                    long dialogId = obj.getDialogId();
                    if (dialogId != 0 && exceptionDialogIds.contains(dialogId)) continue;
                    preserveSingleDeletedAttachment(account, dialogId, obj);
                }
            }
        });
    }

    private void upsertDeletedArchiveRow(SQLiteDatabase db, int account, long dialogId, MessageObject obj, int deletedAt, String knownAttachmentPath) {
        TLRPC.Message msg = obj.messageOwner;
        long senderId = 0L;
        if (msg.from_id != null) {
            senderId = DialogObject.getPeerDialogId(msg.from_id);
        }
        if (senderId == 0L && DialogObject.isUserDialog(dialogId) && !msg.out) {
            senderId = dialogId;
        }
        String text = extractTextOrCaption(obj);
        String mediaType = classifyMediaType(obj);
        String fileName = extractFileName(obj);
        String mimeType = extractMimeType(obj);
        long fileSize = extractFileSize(obj);

        String existingAttachment = knownAttachmentPath;
        if (TextUtils.isEmpty(existingAttachment)) {
            try (Cursor c = db.rawQuery(
                    "SELECT attachment_path FROM saved_deleted_archive WHERE account = ? AND dialog_id = ? AND msg_id = ? LIMIT 1",
                    new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(msg.id)})) {
                if (c.moveToFirst()) {
                    existingAttachment = c.getString(0);
                }
            }
        }

        ContentValues cv = new ContentValues(13);
        cv.put("account", account);
        cv.put("dialog_id", dialogId);
        cv.put("msg_id", msg.id);
        cv.put("sender_id", senderId);
        cv.put("msg_date", msg.date);
        cv.put("deleted_at", deletedAt);
        cv.put("text", text != null ? text : "");
        cv.put("media_type", mediaType);
        cv.put("file_name", fileName != null ? fileName : "");
        cv.put("mime_type", mimeType != null ? mimeType : "");
        cv.put("file_size", fileSize);
        if (!TextUtils.isEmpty(existingAttachment)) {
            cv.put("attachment_path", existingAttachment);
        }
        cv.put("hidden", 0);
        db.insertWithOnConflict("saved_deleted_archive", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private void preserveSingleDeletedAttachment(int account, long dialogId, MessageObject obj) {
        TLRPC.Message msg = obj.messageOwner;
        if (msg == null || msg.media == null
                || msg.media instanceof TLRPC.TL_messageMediaEmpty
                || msg.media instanceof TLRPC.TL_messageMediaWebPage) {
            return;
        }
        final long realDialogId = dialogId != 0 ? dialogId : obj.getDialogId();
        final int msgId = obj.getId();
        final String preferredName = extractFileName(obj);

        File path = FileLoader.getInstance(account).getPathToMessage(msg);
        if (path != null && path.exists() && path.isFile() && path.length() > 0) {
            copyAttachmentAsync(account, path, realDialogId, msgId, preferredName);
            return;
        }

        // Photo fallback: grab best already-cached PhotoSize on disk immediately if full size isn't ready
        if (msg.media.photo instanceof TLRPC.TL_photo && msg.media.photo.sizes != null) {
            File bestThumb = findBestCachedPhotoFile(account, msg.media.photo);
            if (bestThumb != null) {
                copyAttachmentAsync(account, bestThumb, realDialogId, msgId, preferredName);
            }
        }

        // Watch for in-flight or low-priority download completion so background deletes don't lose media
        String attachName = resolveTargetAttachFileName(obj);
        if (!TextUtils.isEmpty(attachName) && !isPowerSaveOrRoaming()) {
            pruneExpiredPendingMedia();
            if (pendingDeletedMedia.size() < MAX_PENDING_MEDIA) {
                String pendingKey = account + ":" + attachName;
                pendingDeletedMedia.put(pendingKey, new PendingMediaSave(
                        account, realDialogId, msgId, preferredName,
                        SystemClock.elapsedRealtime() + PENDING_MEDIA_TTL_MS
                ));
                ensureFileObserverRegistered(account);
                enqueueLowPriorityMediaFetch(account, obj);
            }
        }
    }

    private File findBestCachedPhotoFile(int account, TLRPC.Photo photo) {
        if (photo == null || photo.sizes == null || photo.sizes.isEmpty()) {
            return null;
        }
        FileLoader loader = FileLoader.getInstance(account);
        File best = null;
        long bestLen = 0L;
        for (int i = 0; i < photo.sizes.size(); i++) {
            TLRPC.PhotoSize ps = photo.sizes.get(i);
            if (ps == null || ps instanceof TLRPC.TL_photoStrippedSize || ps instanceof TLRPC.TL_photoPathSize) {
                continue;
            }
            File f = loader.getPathToAttach(ps, true);
            if (f != null && f.exists() && f.isFile() && f.length() > bestLen) {
                best = f;
                bestLen = f.length();
            }
        }
        return best;
    }

    private String resolveTargetAttachFileName(MessageObject obj) {
        if (obj == null || obj.messageOwner == null || obj.messageOwner.media == null) {
            return null;
        }
        TLRPC.MessageMedia media = obj.messageOwner.media;
        if (media.document != null) {
            return FileLoader.getAttachFileName(media.document);
        }
        if (media.photo != null && media.photo.sizes != null) {
            TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, AndroidUtilities.getPhotoSize());
            if (size != null) {
                return FileLoader.getAttachFileName(size);
            }
        }
        return null;
    }

    private void enqueueLowPriorityMediaFetch(int account, MessageObject obj) {
        if (obj == null || obj.messageOwner == null || obj.messageOwner.media == null) {
            return;
        }
        TLRPC.MessageMedia media = obj.messageOwner.media;
        boolean onWifi = ApplicationLoader.isConnectedOrConnectingToWiFi();
        long maxDocBytes = onWifi ? MAX_BG_PREFETCH_BYTES_WIFI : MAX_BG_PREFETCH_BYTES_MOBILE;
        int quotaMb = getAttachmentsQuotaMb();
        if (quotaMb > 0) {
            long quotaCap = Math.max(2L * 1024L * 1024L, ((long) quotaMb * 1024L * 1024L) / 10L);
            maxDocBytes = Math.min(maxDocBytes, quotaCap);
        }

        if (media.photo instanceof TLRPC.TL_photo && media.photo.sizes != null) {
            TLRPC.PhotoSize photoSize = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, AndroidUtilities.getPhotoSize());
            if (photoSize != null && (photoSize.size <= 0 || photoSize.size <= MAX_BG_PREFETCH_PHOTO_BYTES)) {
                FileLoader.getInstance(account).loadFile(
                        ImageLocation.getForPhoto(photoSize, media.photo),
                        obj,
                        null,
                        FileLoader.PRIORITY_LOW,
                        0
                );
            }
            return;
        }

        if (media.document != null) {
            TLRPC.Document doc = media.document;
            if (doc.size > 0 && doc.size > maxDocBytes) {
                return;
            }
            if (obj.isSticker() || obj.isAnimatedSticker()) {
                return;
            }
            FileLoader.getInstance(account).loadFile(doc, obj, FileLoader.PRIORITY_LOW, 0);
        }
    }

    private boolean isPowerSaveOrRoaming() {
        try {
            if (ApplicationLoader.isRoaming()) {
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && ApplicationLoader.applicationContext != null) {
                PowerManager pm = (PowerManager) ApplicationLoader.applicationContext.getSystemService(Context.POWER_SERVICE);
                if (pm != null && pm.isPowerSaveMode()) {
                    return true;
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    private void ensureFileObserverRegistered(int account) {
        if (account < 0 || account >= observingFileAccounts.length) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (!observingFileAccounts[account]) {
                observingFileAccounts[account] = true;
                NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.fileLoaded);
                NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.fileLoadFailed);
            }
        });
    }

    private void maybeUnregisterFileObserver(int account) {
        if (account < 0 || account >= observingFileAccounts.length) {
            return;
        }
        String prefix = account + ":";
        for (String key : pendingDeletedMedia.keySet()) {
            if (key.startsWith(prefix)) {
                return;
            }
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (observingFileAccounts[account]) {
                for (String key : pendingDeletedMedia.keySet()) {
                    if (key.startsWith(prefix)) {
                        return;
                    }
                }
                observingFileAccounts[account] = false;
                NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.fileLoaded);
                NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.fileLoadFailed);
            }
        });
    }

    private void pruneExpiredPendingMedia() {
        if (pendingDeletedMedia.isEmpty()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        Iterator<Map.Entry<String, PendingMediaSave>> it = pendingDeletedMedia.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PendingMediaSave> e = it.next();
            if (e.getValue() == null || now > e.getValue().expiresAtMs) {
                int acc = e.getValue() != null ? e.getValue().account : -1;
                it.remove();
                if (acc >= 0) {
                    maybeUnregisterFileObserver(acc);
                }
            }
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (args == null || args.length == 0 || !(args[0] instanceof String)) {
            return;
        }
        String fileName = (String) args[0];
        String key = account + ":" + fileName;
        PendingMediaSave pending = pendingDeletedMedia.remove(key);
        if (pending == null) {
            return;
        }
        maybeUnregisterFileObserver(account);
        if (id == NotificationCenter.fileLoaded && isSaveAttachments()) {
            File loadedFile = args.length > 1 && args[1] instanceof File ? (File) args[1] : null;
            if (loadedFile != null && loadedFile.exists() && loadedFile.isFile() && loadedFile.length() > 0) {
                copyAttachmentAsync(account, loadedFile, pending.dialogId, pending.msgId, pending.preferredFileName);
            }
        }
    }

    public int getSavedDeletedCount(int account) {
        Integer count = savedArchiveCounts.get(account);
        return count != null ? count : 0;
    }

    private int getArchiveClearedAt(int account) {
        return prefs.getInt("archive_cleared_at_" + account, 0);
    }

    private void setArchiveClearedAt(int account, int timestampSec) {
        prefs.edit().putInt("archive_cleared_at_" + account, timestampSec).apply();
    }

    public void loadSavedDeletedArchiveAsync(int account, Utilities.Callback<List<SavedDeletedItem>> callback) {
        if (callback == null) {
            return;
        }
        queue.postRunnable(() -> {
            ensureCachesLoadedSync();
            int clearedAt = getArchiveClearedAt(account);
            ArrayList<long[]> missingMeta = new ArrayList<>();
            try {
                SQLiteDatabase db = dbHelper.getReadableDatabase();
                try (Cursor c = db.rawQuery(
                        "SELECT dm.dialog_id, dm.msg_id, dm.deleted_at FROM deleted_messages dm " +
                                "LEFT JOIN saved_deleted_archive a ON a.account = dm.account AND a.dialog_id = dm.dialog_id AND a.msg_id = dm.msg_id " +
                                "WHERE dm.account = ? AND dm.deleted_at > ? AND a.msg_id IS NULL ORDER BY dm.deleted_at DESC LIMIT 400",
                        new String[]{String.valueOf(account), String.valueOf(clearedAt)})) {
                    while (c.moveToNext()) {
                        missingMeta.add(new long[]{c.getLong(0), c.getInt(1), c.getInt(2)});
                    }
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }

            if (!missingMeta.isEmpty()) {
                MessagesStorage storage = MessagesStorage.getInstance(account);
                if (storage != null) {
                    storage.getStorageQueue().postRunnable(() -> {
                        ArrayList<Object[]> hydrated = storage.lotusLoadMessagesForSpyArchive(missingMeta);
                        queue.postRunnable(() -> {
                            if (hydrated != null && !hydrated.isEmpty()) {
                                try {
                                    SQLiteDatabase db = dbHelper.getWritableDatabase();
                                    db.beginTransaction();
                                    try {
                                        for (int i = 0; i < hydrated.size(); i++) {
                                            Object[] row = hydrated.get(i);
                                            long did = (Long) row[0];
                                            int deletedAt = (Integer) row[1];
                                            MessageObject mo = (MessageObject) row[2];
                                            if (mo != null && mo.messageOwner != null) {
                                                upsertDeletedArchiveRow(db, account, did, mo, deletedAt, null);
                                            }
                                        }
                                        db.setTransactionSuccessful();
                                    } finally {
                                        db.endTransaction();
                                    }
                                } catch (Throwable e) {
                                    FileLog.e(e);
                                }
                            }
                            finishLoadSavedDeletedArchive(account, callback);
                        });
                    });
                    return;
                }
            }
            finishLoadSavedDeletedArchive(account, callback);
        });
    }

    private void finishLoadSavedDeletedArchive(int account, Utilities.Callback<List<SavedDeletedItem>> callback) {
        ArrayList<SavedDeletedItem> result = new ArrayList<>();
        Set<String> referencedFiles = new HashSet<>();
        File attachDir = getAttachmentsDir();
        File[] diskFiles = attachDir.listFiles();
        Map<String, File> byDialogMsg = new HashMap<>();
        Map<Integer, File> byZeroMsg = new HashMap<>();
        if (diskFiles != null) {
            for (File f : diskFiles) {
                if (f == null || !f.isFile() || f.length() <= 0) continue;
                String name = f.getName();
                int p1 = name.indexOf('_');
                int p2 = p1 > 0 ? name.indexOf('_', p1 + 1) : -1;
                if (p1 > 0 && p2 > p1 + 1) {
                    try {
                        long did = Long.parseLong(name.substring(0, p1));
                        int mid = Integer.parseInt(name.substring(p1 + 1, p2));
                        if (did == 0L) {
                            byZeroMsg.put(mid, f);
                        } else {
                            byDialogMsg.put(did + ":" + mid, f);
                        }
                    } catch (NumberFormatException ignore) {
                    }
                }
            }
        }

        try {
            SQLiteDatabase db = dbHelper.getWritableDatabase();
            try (Cursor other = db.rawQuery(
                    "SELECT attachment_path FROM saved_deleted_archive WHERE account != ? AND attachment_path IS NOT NULL AND attachment_path != ''",
                    new String[]{String.valueOf(account)})) {
                while (other.moveToNext()) {
                    String p = other.getString(0);
                    if (!TextUtils.isEmpty(p)) {
                        referencedFiles.add(p);
                    }
                }
            }
            try (Cursor c = db.rawQuery(
                    "SELECT dialog_id, msg_id, sender_id, msg_date, deleted_at, text, media_type, file_name, mime_type, file_size, attachment_path " +
                            "FROM saved_deleted_archive WHERE account = ? AND hidden = 0 ORDER BY deleted_at DESC, msg_id DESC",
                    new String[]{String.valueOf(account)})) {
                while (c.moveToNext()) {
                    long dialogId = c.getLong(0);
                    int msgId = c.getInt(1);
                    long senderId = c.getLong(2);
                    int msgDate = c.getInt(3);
                    int deletedAt = c.getInt(4);
                    String text = c.getString(5);
                    String mediaType = c.getString(6);
                    String fileName = c.getString(7);
                    String mimeType = c.getString(8);
                    long fileSize = c.getLong(9);
                    String attachmentPath = c.getString(10);

                    File resolvedFile = null;
                    if (!TextUtils.isEmpty(attachmentPath)) {
                        File f = new File(attachmentPath);
                        if (f.isFile() && f.length() > 0) {
                            resolvedFile = f;
                        } else {
                            attachmentPath = null;
                        }
                    }
                    if (resolvedFile == null) {
                        File matched = byDialogMsg.get(dialogId + ":" + msgId);
                        if (matched == null) {
                            matched = byZeroMsg.get(msgId);
                        }
                        if (matched != null && matched.isFile() && matched.length() > 0) {
                            resolvedFile = matched;
                            attachmentPath = matched.getAbsolutePath();
                            if (fileSize <= 0) {
                                fileSize = matched.length();
                            }
                            updateArchiveAttachmentPath(db, account, dialogId, msgId, attachmentPath, fileSize);
                        }
                    }
                    if (resolvedFile != null) {
                        referencedFiles.add(resolvedFile.getAbsolutePath());
                        if (fileSize <= 0) {
                            fileSize = resolvedFile.length();
                        }
                    }

                    result.add(new SavedDeletedItem(
                            account, dialogId, msgId, senderId, msgDate, deletedAt,
                            text, mediaType, fileName, mimeType, fileSize, attachmentPath, false
                    ));
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }

        // Include any unindexed files still present in lotus_saved_attachments
        if (diskFiles != null && diskFiles.length > 0) {
            Arrays.sort(diskFiles, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File f : diskFiles) {
                if (f == null || !f.isFile() || f.length() <= 0) continue;
                if (referencedFiles.contains(f.getAbsolutePath())) continue;
                String rawName = f.getName();
                long parsedDialogId = 0L;
                int parsedMsgId = 0;
                String displayName = rawName;
                int p1 = rawName.indexOf('_');
                int p2 = p1 > 0 ? rawName.indexOf('_', p1 + 1) : -1;
                if (p1 > 0 && p2 > p1 + 1) {
                    try {
                        parsedDialogId = Long.parseLong(rawName.substring(0, p1));
                        parsedMsgId = Integer.parseInt(rawName.substring(p1 + 1, p2));
                        if (p2 + 1 < rawName.length()) {
                            displayName = rawName.substring(p2 + 1);
                        }
                    } catch (NumberFormatException ignore) {
                    }
                }
                String inferredType = inferMediaTypeFromName(displayName);
                String inferredMime = inferMimeFromName(displayName);
                int ts = (int) (f.lastModified() / 1000L);
                result.add(new SavedDeletedItem(
                        account, parsedDialogId, parsedMsgId, 0L, ts, ts,
                        "", inferredType, displayName, inferredMime, f.length(),
                        f.getAbsolutePath(), true
                ));
            }
        }

        Collections.sort(result, (a, b) -> Integer.compare(b.deletedAt, a.deletedAt));
        savedArchiveCounts.put(account, result.size());
        AndroidUtilities.runOnUIThread(() -> callback.run(result));
    }

    public void deleteArchiveItem(int account, long dialogId, int msgId, String attachmentPath, Runnable onComplete) {
        queue.postRunnable(() -> {
            try {
                if (!TextUtils.isEmpty(attachmentPath)) {
                    File f = new File(attachmentPath);
                    File attachDir = getAttachmentsDir();
                    if (f.exists() && f.getAbsolutePath().startsWith(attachDir.getAbsolutePath())) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
                if (msgId != 0) {
                    SQLiteDatabase db = dbHelper.getWritableDatabase();
                    ContentValues cv = new ContentValues(2);
                    cv.put("hidden", 1);
                    cv.putNull("attachment_path");
                    int updated = db.update("saved_deleted_archive", cv,
                            "account = ? AND dialog_id = ? AND msg_id = ?",
                            new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(msgId)});
                    if (updated == 0) {
                        ContentValues tombstone = new ContentValues(5);
                        tombstone.put("account", account);
                        tombstone.put("dialog_id", dialogId);
                        tombstone.put("msg_id", msgId);
                        tombstone.put("media_type", MEDIA_TEXT);
                        tombstone.put("hidden", 1);
                        db.insertWithOnConflict("saved_deleted_archive", null, tombstone, SQLiteDatabase.CONFLICT_REPLACE);
                    }
                    refreshArchiveCountLocked(db, account);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
        });
    }

    public void clearSavedDeletedArchive(int account, boolean alsoPurgeFromChats, Runnable onComplete) {
        String pendingPrefix = account + ":";
        Iterator<String> pendingIt = pendingDeletedMedia.keySet().iterator();
        while (pendingIt.hasNext()) {
            if (pendingIt.next().startsWith(pendingPrefix)) {
                pendingIt.remove();
            }
        }
        maybeUnregisterFileObserver(account);

        queue.postRunnable(() -> {
            int nowSec = (int) (System.currentTimeMillis() / 1000L);
            setArchiveClearedAt(account, nowSec);
            Map<Integer, Map<Long, ArrayList<Integer>>> toPurge = alsoPurgeFromChats ? new HashMap<>() : null;
            Set<String> keepFiles = new HashSet<>();
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                if (alsoPurgeFromChats) {
                    collectPurgeRows(db, "SELECT account, dialog_id, msg_id FROM deleted_messages WHERE account = ?",
                            new String[]{String.valueOf(account)}, toPurge);
                    collectPurgeRows(db, "SELECT account, dialog_id, msg_id FROM saved_deleted_archive WHERE account = ?",
                            new String[]{String.valueOf(account)}, toPurge);
                }
                try (Cursor other = db.rawQuery(
                        "SELECT attachment_path FROM saved_deleted_archive WHERE account != ? AND hidden = 0 AND attachment_path IS NOT NULL AND attachment_path != ''",
                        new String[]{String.valueOf(account)})) {
                    while (other.moveToNext()) {
                        String p = other.getString(0);
                        if (!TextUtils.isEmpty(p)) {
                            keepFiles.add(p);
                        }
                    }
                }
                db.beginTransaction();
                try {
                    db.delete("saved_deleted_archive", "account = ?", new String[]{String.valueOf(account)});
                    if (alsoPurgeFromChats) {
                        db.delete("deleted_messages", "account = ?", new String[]{String.valueOf(account)});
                    }
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }

            if (keepFiles.isEmpty()) {
                deleteDirectoryContents(getAttachmentsDir());
            } else {
                File[] files = getAttachmentsDir().listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f != null && f.isFile() && !keepFiles.contains(f.getAbsolutePath())) {
                            //noinspection ResultOfMethodCallIgnored
                            f.delete();
                        }
                    }
                }
            }

            savedArchiveCounts.put(account, 0);
            if (alsoPurgeFromChats) {
                String keyPrefix = account + ":";
                Iterator<String> keyIt = deletedKeys.iterator();
                while (keyIt.hasNext()) {
                    String k = keyIt.next();
                    if (k != null && k.startsWith(keyPrefix)) {
                        keyIt.remove();
                    }
                }
                rebuildDeletedBitset();
                purgeDeletedMessagesInStorage(toPurge, onComplete);
            } else if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
        });
    }

    private void updateArchiveAttachmentPath(SQLiteDatabase db, int account, long dialogId, int msgId, String attachmentPath, long fileSize) {
        try {
            ContentValues cv = new ContentValues(2);
            cv.put("attachment_path", attachmentPath);
            if (fileSize > 0) {
                cv.put("file_size", fileSize);
            }
            db.update("saved_deleted_archive", cv,
                    "account = ? AND (dialog_id = ? OR dialog_id = 0) AND msg_id = ?",
                    new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(msgId)});
        } catch (Throwable ignore) {
        }
    }

    private void refreshArchiveCountLocked(SQLiteDatabase db, int account) {
        int clearedAt = getArchiveClearedAt(account);
        int count = 0;
        try (Cursor c = db.rawQuery(
                "SELECT COUNT(*) FROM saved_deleted_archive WHERE account = ? AND hidden = 0",
                new String[]{String.valueOf(account)})) {
            if (c.moveToFirst()) {
                count = c.getInt(0);
            }
        } catch (Throwable ignore) {
        }
        try (Cursor c = db.rawQuery(
                "SELECT COUNT(*) FROM deleted_messages dm " +
                        "LEFT JOIN saved_deleted_archive a ON a.account = dm.account AND a.dialog_id = dm.dialog_id AND a.msg_id = dm.msg_id " +
                        "WHERE dm.account = ? AND dm.deleted_at > ? AND a.msg_id IS NULL",
                new String[]{String.valueOf(account), String.valueOf(clearedAt)})) {
            if (c.moveToFirst()) {
                count += c.getInt(0);
            }
        } catch (Throwable ignore) {
        }
        savedArchiveCounts.put(account, count);
    }

    private static String extractTextOrCaption(MessageObject obj) {
        if (obj == null || obj.messageOwner == null) {
            return "";
        }
        if (!TextUtils.isEmpty(obj.messageOwner.message)) {
            return obj.messageOwner.message;
        }
        if (!TextUtils.isEmpty(obj.caption)) {
            return obj.caption.toString();
        }
        return "";
    }

    private static String classifyMediaType(MessageObject obj) {
        if (obj == null || obj.messageOwner == null || obj.messageOwner.media == null
                || obj.messageOwner.media instanceof TLRPC.TL_messageMediaEmpty
                || obj.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage) {
            return MEDIA_TEXT;
        }
        if (obj.isRoundVideo()) {
            return MEDIA_ROUND_VIDEO;
        }
        if (obj.isVoice()) {
            return MEDIA_VOICE;
        }
        if (obj.isGif()) {
            return MEDIA_GIF;
        }
        if (obj.isSticker() || obj.isAnimatedSticker()) {
            return MEDIA_STICKER;
        }
        if (obj.isVideo()) {
            return MEDIA_VIDEO;
        }
        if (obj.isMusic()) {
            return MEDIA_AUDIO;
        }
        if (obj.messageOwner.media.photo != null) {
            return MEDIA_PHOTO;
        }
        if (obj.messageOwner.media.document != null) {
            String mime = obj.messageOwner.media.document.mime_type;
            if (!TextUtils.isEmpty(mime)) {
                if (mime.startsWith("image/")) return MEDIA_PHOTO;
                if (mime.startsWith("video/")) return MEDIA_VIDEO;
                if (mime.startsWith("audio/")) return MEDIA_AUDIO;
            }
            return MEDIA_DOCUMENT;
        }
        return MEDIA_TEXT;
    }

    private static String extractFileName(MessageObject obj) {
        if (obj == null || obj.messageOwner == null || obj.messageOwner.media == null) {
            return "";
        }
        TLRPC.MessageMedia media = obj.messageOwner.media;
        if (media.document != null) {
            String name = FileLoader.getDocumentFileName(media.document);
            if (!TextUtils.isEmpty(name)) {
                return name;
            }
            return FileLoader.getAttachFileName(media.document);
        }
        if (media.photo != null) {
            return "photo_" + media.photo.id + ".jpg";
        }
        return "";
    }

    private static String extractMimeType(MessageObject obj) {
        if (obj == null || obj.messageOwner == null || obj.messageOwner.media == null) {
            return "";
        }
        TLRPC.MessageMedia media = obj.messageOwner.media;
        if (media.document != null && !TextUtils.isEmpty(media.document.mime_type)) {
            return media.document.mime_type;
        }
        if (media.photo != null) {
            return "image/jpeg";
        }
        return "";
    }

    private static long extractFileSize(MessageObject obj) {
        if (obj == null || obj.messageOwner == null || obj.messageOwner.media == null) {
            return 0L;
        }
        TLRPC.MessageMedia media = obj.messageOwner.media;
        if (media.document != null && media.document.size > 0) {
            return media.document.size;
        }
        if (media.photo != null && media.photo.sizes != null) {
            TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, AndroidUtilities.getPhotoSize());
            if (size != null && size.size > 0) {
                return size.size;
            }
        }
        return 0L;
    }

    private static String inferMediaTypeFromName(String name) {
        if (TextUtils.isEmpty(name)) return MEDIA_DOCUMENT;
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".heic")) {
            return MEDIA_PHOTO;
        }
        if (lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv") || lower.endsWith(".webm")) {
            return MEDIA_VIDEO;
        }
        if (lower.endsWith(".ogg") || lower.endsWith(".opus")) {
            return MEDIA_VOICE;
        }
        if (lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".flac") || lower.endsWith(".wav")) {
            return MEDIA_AUDIO;
        }
        if (lower.endsWith(".gif")) {
            return MEDIA_GIF;
        }
        return MEDIA_DOCUMENT;
    }

    public static String inferMimeFromName(String name) {
        if (TextUtils.isEmpty(name)) return "*/*";
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".ogg") || lower.endsWith(".opus")) return "audio/ogg";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".m4a")) return "audio/mp4";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".txt")) return "text/plain";
        if (lower.endsWith(".zip")) return "application/zip";
        return "*/*";
    }

    // --- Edit History ---

    public void recordEdit(int account, long dialogId, int msgId, String oldText, int editedAt) {
        if (!isSaveEditHistory() || TextUtils.isEmpty(oldText) || msgId == 0) {
            return;
        }
        if (dialogId != 0 && isDialogExcluded(dialogId)) {
            return;
        }
        int ts = editedAt > 0 ? editedAt : (int) (System.currentTimeMillis() / 1000L);
        queue.postRunnable(() -> {
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                ContentValues cv = new ContentValues();
                cv.put("account", account);
                cv.put("dialog_id", dialogId);
                cv.put("msg_id", msgId);
                cv.put("old_text", oldText);
                cv.put("edited_at", ts);
                db.insert("edit_history", null, cv);
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    public List<EditRecord> getEditHistory(int account, long dialogId, int msgId) {
        List<EditRecord> list = new ArrayList<>();
        try {
            SQLiteDatabase db = dbHelper.getReadableDatabase();
            Cursor c = db.rawQuery(
                    "SELECT old_text, edited_at FROM edit_history WHERE account = ? AND (dialog_id = ? OR dialog_id = 0) AND msg_id = ? ORDER BY edited_at ASC, id ASC",
                    new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(msgId)}
            );
            try {
                while (c.moveToNext()) {
                    list.add(new EditRecord(c.getString(0), c.getInt(1)));
                }
            } finally {
                c.close();
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return list;
    }

    // --- Read Date ---

    public void recordReadDate(int account, long dialogId, int maxId, int readAt) {
        if (!isSaveReadDate() || maxId <= 0 || dialogId == 0 || isDialogExcluded(dialogId)) {
            return;
        }
        int ts = readAt > 0 ? readAt : (int) (System.currentTimeMillis() / 1000L);
        String key = msgKey(account, dialogId, maxId);
        if (readDateExactCache.putIfAbsent(key, ts) != null) {
            return;
        }
        pendingReadDateWrites.put(key, new PendingReadDate(account, dialogId, maxId, ts));
        scheduleBatchFlush();
    }

    public int getReadDate(int account, long dialogId, int msgId) {
        if (!isSaveReadDate() || dialogId == 0 || msgId <= 0) {
            return 0;
        }
        Integer exact = readDateExactCache.get(msgKey(account, dialogId, msgId));
        if (exact != null && exact > 0) {
            return exact;
        }
        try {
            SQLiteDatabase db = dbHelper.getReadableDatabase();
            Cursor c = db.rawQuery(
                    "SELECT MIN(read_at) FROM read_dates WHERE account = ? AND dialog_id = ? AND max_id >= ?",
                    new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(msgId)}
            );
            try {
                if (c.moveToFirst()) {
                    int val = c.getInt(0);
                    if (val > 0) {
                        readDateExactCache.put(msgKey(account, dialogId, msgId), val);
                        return val;
                    }
                }
            } finally {
                c.close();
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return 0;
    }

    // --- Last Seen ---

    public void recordLastSeen(int account, long userId, TLRPC.UserStatus status) {
        if (!isSaveLastSeen() || userId <= 0 || status == null) {
            return;
        }
        boolean isOnline = status instanceof TLRPC.TL_userStatusOnline;
        int seen = 0;
        if (isOnline) {
            seen = status.expires > 0 ? status.expires : (int) (System.currentTimeMillis() / 1000L);
        } else if (status instanceof TLRPC.TL_userStatusOffline && status.expires > 0) {
            seen = status.expires;
        }
        if (seen <= 0) {
            return;
        }
        String key = account + ":" + userId;
        Integer existing = lastSeenCache.get(key);
        if (existing != null && existing >= seen) {
            return;
        }
        lastSeenCache.put(key, seen);
        Integer persisted = persistedLastSeenCache.get(key);
        if (isOnline && persisted != null && seen - persisted < ONLINE_LAST_SEEN_DB_MIN_DELTA_SEC) {
            return;
        }
        int recordedAt = (int) (System.currentTimeMillis() / 1000L);
        pendingLastSeenWrites.put(key, new PendingLastSeen(account, userId, seen, recordedAt));
        scheduleBatchFlush();
    }

    private void scheduleBatchFlush() {
        if (flushScheduled.compareAndSet(false, true)) {
            queue.postRunnable(flushBatchRunnable, BATCH_FLUSH_DELAY_MS);
        }
    }

    public void flushPendingWrites() {
        if (pendingLastSeenWrites.isEmpty() && pendingReadDateWrites.isEmpty()) {
            return;
        }
        queue.cancelRunnable(flushBatchRunnable);
        flushScheduled.set(false);
        queue.postRunnable(this::flushPendingWritesOnQueue);
    }

    private void flushPendingWritesOnQueue() {
        flushScheduled.set(false);
        if (pendingLastSeenWrites.isEmpty() && pendingReadDateWrites.isEmpty()) {
            return;
        }
        ArrayList<Map.Entry<String, PendingLastSeen>> lastSeenBatch = new ArrayList<>();
        for (Map.Entry<String, PendingLastSeen> entry : pendingLastSeenWrites.entrySet()) {
            PendingLastSeen value = entry.getValue();
            if (value != null && pendingLastSeenWrites.remove(entry.getKey(), value)) {
                lastSeenBatch.add(entry);
            }
        }
        ArrayList<PendingReadDate> readDateBatch = new ArrayList<>();
        for (Map.Entry<String, PendingReadDate> entry : pendingReadDateWrites.entrySet()) {
            PendingReadDate value = entry.getValue();
            if (value != null && pendingReadDateWrites.remove(entry.getKey(), value)) {
                readDateBatch.add(value);
            }
        }
        if (lastSeenBatch.isEmpty() && readDateBatch.isEmpty()) {
            return;
        }
        try {
            SQLiteDatabase db = dbHelper.getWritableDatabase();
            db.beginTransaction();
            try {
                ContentValues cv = new ContentValues(4);
                for (int i = 0; i < lastSeenBatch.size(); i++) {
                    Map.Entry<String, PendingLastSeen> entry = lastSeenBatch.get(i);
                    PendingLastSeen item = entry.getValue();
                    cv.clear();
                    cv.put("account", item.account);
                    cv.put("user_id", item.userId);
                    cv.put("last_seen", item.lastSeen);
                    cv.put("recorded_at", item.recordedAt);
                    db.insertWithOnConflict("last_seen", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                    persistedLastSeenCache.put(entry.getKey(), item.lastSeen);
                }
                for (int i = 0; i < readDateBatch.size(); i++) {
                    PendingReadDate item = readDateBatch.get(i);
                    cv.clear();
                    cv.put("account", item.account);
                    cv.put("dialog_id", item.dialogId);
                    cv.put("max_id", item.maxId);
                    cv.put("read_at", item.readAt);
                    db.insertWithOnConflict("read_dates", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            if (!pendingLastSeenWrites.isEmpty() || !pendingReadDateWrites.isEmpty()) {
                scheduleBatchFlush();
            }
        }
    }

    public int getLastSeen(int account, long userId) {
        if (!saveLastSeen || userId <= 0 || !cachesLoaded || lastSeenCache.isEmpty()) {
            return 0;
        }
        Integer val = lastSeenCache.get(account + ":" + userId);
        return val != null ? val : 0;
    }

    // --- Attachments Folder & Cleanup ---

    public File getAttachmentsDir() {
        File dir = cachedAttachmentsDir;
        if (dir != null && dir.exists()) {
            return dir;
        }
        dir = new File(ApplicationLoader.applicationContext.getFilesDir(), ATTACHMENTS_FOLDER_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        cachedAttachmentsDir = dir;
        return dir;
    }

    public String getAttachmentsDirDisplayPath() {
        return getAttachmentsDir().getAbsolutePath();
    }

    public long getAttachmentsUsageBytes() {
        File dir = getAttachmentsDir();
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long total = 0L;
        for (File f : files) {
            if (f != null && f.isFile()) {
                total += f.length();
            }
        }
        return total;
    }

    public void clearAttachments() {
        clearAttachments(null);
    }

    public void clearAttachments(Runnable onComplete) {
        pendingDeletedMedia.clear();
        for (int a = 0; a < observingFileAccounts.length; a++) {
            maybeUnregisterFileObserver(a);
        }
        queue.postRunnable(() -> {
            deleteDirectoryContents(getAttachmentsDir());
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                db.beginTransaction();
                try {
                    db.execSQL("UPDATE saved_deleted_archive SET attachment_path = NULL");
                    db.execSQL("UPDATE saved_deleted_archive SET hidden = 1 WHERE media_type != 'TEXT' AND (text IS NULL OR text = '')");
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    refreshArchiveCountLocked(db, a);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
        });
    }

    private void deleteDirectoryContents(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f == null) continue;
            if (f.isDirectory()) {
                deleteDirectoryContents(f);
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    public void clearAllSpyData() {
        clearAllSpyData(null);
    }

    public void clearAllSpyData(Runnable onComplete) {
        queue.cancelRunnable(flushBatchRunnable);
        flushScheduled.set(false);
        pendingLastSeenWrites.clear();
        pendingReadDateWrites.clear();
        pendingDeletedMedia.clear();
        for (int a = 0; a < observingFileAccounts.length; a++) {
            maybeUnregisterFileObserver(a);
        }
        queue.postRunnable(() -> {
            int nowSec = (int) (System.currentTimeMillis() / 1000L);
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                setArchiveClearedAt(a, nowSec);
            }
            // Snapshot UNION of all previously intercepted deleted messages from both tables
            // BEFORE wiping lotus_spy.db so every message is purged from cache4.db & live chats.
            Map<Integer, Map<Long, ArrayList<Integer>>> toPurge = new HashMap<>();
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                collectPurgeRows(db, "SELECT account, dialog_id, msg_id FROM deleted_messages", null, toPurge);
                collectPurgeRows(db, "SELECT account, dialog_id, msg_id FROM saved_deleted_archive", null, toPurge);
                db.beginTransaction();
                try {
                    db.delete("deleted_messages", null, null);
                    db.delete("saved_deleted_archive", null, null);
                    db.delete("edit_history", null, null);
                    db.delete("read_dates", null, null);
                    db.delete("last_seen", null, null);
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }

            savedArchiveCounts.clear();
            deletedKeys.clear();
            rebuildDeletedBitset();
            lastSeenCache.clear();
            persistedLastSeenCache.clear();
            readDateExactCache.clear();
            recentSelfDeleted.clear();

            deleteDirectoryContents(getAttachmentsDir());
            purgeDeletedMessagesInStorage(toPurge, onComplete);
        });
    }

    private void collectPurgeRows(SQLiteDatabase db, String sql, String[] args, Map<Integer, Map<Long, ArrayList<Integer>>> out) {
        if (out == null) {
            return;
        }
        try (Cursor c = db.rawQuery(sql, args)) {
            while (c.moveToNext()) {
                int acc = c.getInt(0);
                long did = c.getLong(1);
                int mid = c.getInt(2);
                if (mid == 0) continue;
                Map<Long, ArrayList<Integer>> byDialog = out.get(acc);
                if (byDialog == null) {
                    byDialog = new HashMap<>();
                    out.put(acc, byDialog);
                }
                ArrayList<Integer> list = byDialog.get(did);
                if (list == null) {
                    list = new ArrayList<>();
                    byDialog.put(did, list);
                }
                list.add(mid);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private void purgeDeletedMessagesInStorage(Map<Integer, Map<Long, ArrayList<Integer>>> toPurge, Runnable onComplete) {
        ArrayList<Map.Entry<Integer, Map<Long, ArrayList<Integer>>>> jobs = new ArrayList<>();
        if (toPurge != null && !toPurge.isEmpty()) {
            for (Map.Entry<Integer, Map<Long, ArrayList<Integer>>> accEntry : toPurge.entrySet()) {
                int acc = accEntry.getKey();
                Map<Long, ArrayList<Integer>> byDialog = accEntry.getValue();
                if (byDialog == null || byDialog.isEmpty()) continue;
                if (acc < 0 || acc >= UserConfig.MAX_ACCOUNT_COUNT) continue;
                MessagesStorage storage = MessagesStorage.getInstance(acc);
                if (storage != null) {
                    jobs.add(accEntry);
                }
            }
        }
        if (jobs.isEmpty()) {
            notifyMessagesRefreshed();
            if (onComplete != null) {
                AndroidUtilities.runOnUIThread(onComplete);
            }
            return;
        }
        AtomicInteger remaining = new AtomicInteger(jobs.size());
        for (int i = 0; i < jobs.size(); i++) {
            Map.Entry<Integer, Map<Long, ArrayList<Integer>>> accEntry = jobs.get(i);
            MessagesStorage storage = MessagesStorage.getInstance(accEntry.getKey());
            storage.lotusPurgeDeletedMessages(accEntry.getValue(), () -> {
                if (remaining.decrementAndGet() == 0) {
                    notifyMessagesRefreshed();
                    if (onComplete != null) {
                        onComplete.run();
                    }
                }
            });
        }
    }

    private void copyAttachmentAsync(int account, File source, long dialogId, int msgId, String preferredFileName) {
        queue.postRunnable(() -> {
            try {
                if (source == null || !source.exists() || !source.isFile() || source.length() <= 0) return;
                String baseName = !TextUtils.isEmpty(preferredFileName) ? preferredFileName : source.getName();
                baseName = baseName.replaceAll("[^a-zA-Z0-9._\\-а-яА-ЯёЁ]", "_");
                if (baseName.length() > 64) {
                    baseName = baseName.substring(baseName.length() - 64);
                }
                if (TextUtils.isEmpty(baseName)) {
                    baseName = source.getName();
                }
                String safeName = dialogId + "_" + msgId + "_" + baseName;
                File dst = new File(getAttachmentsDir(), safeName);
                if (!dst.exists() || dst.length() != source.length()) {
                    byte[] buf = new byte[16 * 1024];
                    try (FileInputStream in = new FileInputStream(source);
                         FileOutputStream out = new FileOutputStream(dst)) {
                        int read;
                        while ((read = in.read(buf)) > 0) {
                            out.write(buf, 0, read);
                        }
                    }
                }
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                updateArchiveAttachmentPath(db, account, dialogId, msgId, dst.getAbsolutePath(), dst.length());
                trimAttachmentsIfNeeded();
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }

    private void trimAttachmentsIfNeeded() {
        int limitMb = getAttachmentsQuotaMb();
        if (limitMb <= 0) {
            return;
        }
        long limitBytes = (long) limitMb * 1024L * 1024L;
        File dir = getAttachmentsDir();
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            return;
        }
        long total = 0L;
        for (File f : files) {
            if (f != null && f.isFile()) total += f.length();
        }
        if (total <= limitBytes) {
            return;
        }
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        ArrayList<String> removedPaths = new ArrayList<>();
        for (File f : files) {
            if (total <= limitBytes) break;
            if (f != null && f.isFile()) {
                long len = f.length();
                String abs = f.getAbsolutePath();
                if (f.delete()) {
                    total -= len;
                    removedPaths.add(abs);
                }
            }
        }
        if (!removedPaths.isEmpty()) {
            try {
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                for (int i = 0; i < removedPaths.size(); i++) {
                    db.execSQL("UPDATE saved_deleted_archive SET attachment_path = NULL WHERE attachment_path = ?",
                            new Object[]{removedPaths.get(i)});
                }
            } catch (Throwable ignore) {
            }
        }
    }

    private void loadCachesAsync() {
        queue.postRunnable(this::loadCachesInternal);
    }

    private synchronized void ensureCachesLoadedSync() {
        if (!cachesLoaded) {
            loadCachesInternal();
        }
    }

    private synchronized void loadCachesInternal() {
        if (cachesLoaded) {
            return;
        }
        try {
            SQLiteDatabase db = dbHelper.getReadableDatabase();
            try (Cursor c = db.rawQuery("SELECT account, dialog_id, msg_id FROM deleted_messages", null)) {
                while (c.moveToNext()) {
                    int mid = c.getInt(2);
                    deletedKeys.add(msgKey(c.getInt(0), c.getLong(1), mid));
                    markDeletedBit(mid);
                }
            }
            try (Cursor c = db.rawQuery("SELECT dialog_id FROM spy_exceptions", null)) {
                while (c.moveToNext()) {
                    exceptionDialogIds.add(c.getLong(0));
                }
            }
            try (Cursor c = db.rawQuery("SELECT account, user_id, last_seen FROM last_seen", null)) {
                while (c.moveToNext()) {
                    String k = c.getInt(0) + ":" + c.getLong(1);
                    int seenVal = c.getInt(2);
                    lastSeenCache.put(k, seenVal);
                    persistedLastSeenCache.put(k, seenVal);
                }
            }
            for (int acc = 0; acc < UserConfig.MAX_ACCOUNT_COUNT; acc++) {
                refreshArchiveCountLocked(db, acc);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        } finally {
            cachesLoaded = true;
        }
    }

    private void notifyMessagesRefreshed() {
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusMessagesMarkedDeleted));
    }

    private static String msgKey(int account, long dialogId, int msgId) {
        return account + ":" + dialogId + ":" + msgId;
    }

    private static final class SpyDatabaseHelper extends SQLiteOpenHelper {

        SpyDatabaseHelper(Context context) {
            super(context, DB_NAME, null, DB_VERSION);
            setWriteAheadLoggingEnabled(true);
        }

        @Override
        public void onConfigure(SQLiteDatabase db) {
            super.onConfigure(db);
            try {
                db.enableWriteAheadLogging();
            } catch (Throwable ignore) {
            }
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS deleted_messages (" +
                    "account INTEGER NOT NULL, " +
                    "dialog_id INTEGER NOT NULL, " +
                    "msg_id INTEGER NOT NULL, " +
                    "deleted_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(account, dialog_id, msg_id))");
            db.execSQL("CREATE TABLE IF NOT EXISTS edit_history (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "account INTEGER NOT NULL, " +
                    "dialog_id INTEGER NOT NULL, " +
                    "msg_id INTEGER NOT NULL, " +
                    "old_text TEXT NOT NULL, " +
                    "edited_at INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_edit_history_msg ON edit_history(account, dialog_id, msg_id)");
            db.execSQL("CREATE TABLE IF NOT EXISTS read_dates (" +
                    "account INTEGER NOT NULL, " +
                    "dialog_id INTEGER NOT NULL, " +
                    "max_id INTEGER NOT NULL, " +
                    "read_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(account, dialog_id, max_id))");
            db.execSQL("CREATE TABLE IF NOT EXISTS last_seen (" +
                    "account INTEGER NOT NULL, " +
                    "user_id INTEGER NOT NULL, " +
                    "last_seen INTEGER NOT NULL, " +
                    "recorded_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(account, user_id))");
            db.execSQL("CREATE TABLE IF NOT EXISTS spy_exceptions (" +
                    "dialog_id INTEGER PRIMARY KEY)");
            createArchiveTable(db);
        }

        private static void createArchiveTable(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS saved_deleted_archive (" +
                    "account INTEGER NOT NULL, " +
                    "dialog_id INTEGER NOT NULL, " +
                    "msg_id INTEGER NOT NULL, " +
                    "sender_id INTEGER NOT NULL DEFAULT 0, " +
                    "msg_date INTEGER NOT NULL DEFAULT 0, " +
                    "deleted_at INTEGER NOT NULL DEFAULT 0, " +
                    "text TEXT, " +
                    "media_type TEXT NOT NULL DEFAULT 'TEXT', " +
                    "file_name TEXT, " +
                    "mime_type TEXT, " +
                    "file_size INTEGER NOT NULL DEFAULT 0, " +
                    "attachment_path TEXT, " +
                    "hidden INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(account, dialog_id, msg_id))");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_saved_deleted_archive_time ON saved_deleted_archive(account, deleted_at DESC)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            if (oldVersion < 2) {
                createArchiveTable(db);
            }
            if (oldVersion < 3) {
                try {
                    db.execSQL("ALTER TABLE saved_deleted_archive ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0");
                } catch (Throwable ignore) {
                }
            }
        }
    }
}
