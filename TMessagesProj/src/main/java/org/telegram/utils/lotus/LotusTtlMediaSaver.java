package org.telegram.utils.lotus;

import android.content.Context;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.secretmedia.EncryptedFileInputStream;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Decrypts and permanently saves self-destructing (TTL / view-once) photos, videos,
 * voice messages, and round videos for LotusGram Spy Mode.
 */
public final class LotusTtlMediaSaver {

    private LotusTtlMediaSaver() {
    }

    public static void saveMessageMediaAsync(
            @Nullable Context context,
            int account,
            @Nullable MessageObject messageObject,
            boolean saveToPublicGallery,
            boolean showFeedback
    ) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return;
        }
        saveRawMessageMediaAsync(context, account, messageObject.messageOwner, messageObject, saveToPublicGallery, showFeedback);
    }

    public static void saveRawMessageMediaAsync(
            @Nullable Context context,
            int account,
            @Nullable TLRPC.Message message,
            @Nullable MessageObject messageObject,
            boolean saveToPublicGallery,
            boolean showFeedback
    ) {
        if (message == null || message.media == null) {
            return;
        }
        final Context appCtx = context != null ? context : ApplicationLoader.applicationContext;
        if (appCtx == null) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File source = resolveSourceFile(account, message, messageObject);
                if (source == null || !source.exists() || source.length() <= 0) {
                    if (showFeedback) {
                        AndroidUtilities.runOnUIThread(() ->
                                Toast.makeText(appCtx, LocaleController.getString(R.string.LotusSpyTtlNotReady), Toast.LENGTH_SHORT).show());
                    }
                    return;
                }

                boolean isVoice = false;
                boolean isRound = false;
                boolean isVideo = false;
                boolean isPhoto = false;
                String ext = ".bin";
                String mime = "application/octet-stream";
                int mediaControllerType = 2;

                TLRPC.Document doc = message.media.document;
                if (doc != null) {
                    if (MessageObject.isVoiceDocument(doc)) {
                        isVoice = true;
                        ext = ".ogg";
                        mime = "audio/ogg";
                        mediaControllerType = 2;
                    } else if (MessageObject.isRoundVideoDocument(doc)) {
                        isRound = true;
                        ext = ".mp4";
                        mime = "video/mp4";
                        mediaControllerType = 1;
                    } else if (MessageObject.isVideoDocument(doc) || (doc.mime_type != null && doc.mime_type.startsWith("video/"))) {
                        isVideo = true;
                        ext = ".mp4";
                        mime = !TextUtils.isEmpty(doc.mime_type) ? doc.mime_type : "video/mp4";
                        mediaControllerType = 1;
                    } else {
                        String docName = FileLoader.getDocumentFileName(doc);
                        if (!TextUtils.isEmpty(docName) && docName.contains(".")) {
                            ext = docName.substring(docName.lastIndexOf('.'));
                        }
                        if (!TextUtils.isEmpty(doc.mime_type)) {
                            mime = doc.mime_type;
                        }
                        mediaControllerType = 2;
                    }
                } else if (message.media.photo != null) {
                    isPhoto = true;
                    ext = ".jpg";
                    mime = "image/jpeg";
                    mediaControllerType = 0;
                }

                String prefix = isVoice ? "TTL_Voice_" : (isRound ? "TTL_Round_" : (isVideo ? "TTL_Video_" : (isPhoto ? "TTL_Photo_" : "TTL_Media_")));
                String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(message.date > 0 ? message.date * 1000L : System.currentTimeMillis()));
                String fileName = prefix + stamp + "_" + Math.abs(message.id) + ext;

                File outDir = new File(appCtx.getExternalFilesDir("lotus_spy_ttl"), "");
                if (!outDir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    outDir.mkdirs();
                }
                File decryptedFile = new File(outDir, fileName);
                boolean ok = decryptOrCopy(source, decryptedFile);
                if (!ok) {
                    if (showFeedback) {
                        AndroidUtilities.runOnUIThread(() ->
                                Toast.makeText(appCtx, LocaleController.getString(R.string.ErrorOccurred), Toast.LENGTH_SHORT).show());
                    }
                    return;
                }

                if (saveToPublicGallery) {
                    final int finalType = mediaControllerType;
                    final String finalName = fileName;
                    final String finalMime = mime;
                    AndroidUtilities.runOnUIThread(() -> {
                        try {
                            MediaController.saveFile(decryptedFile.getAbsolutePath(), appCtx, finalType, finalName, finalMime, uri -> {
                                if (showFeedback) {
                                    Toast.makeText(appCtx, LocaleController.getString(R.string.LotusSpyTtlSaved), Toast.LENGTH_SHORT).show();
                                }
                            }, false);
                        } catch (Throwable t) {
                            FileLog.e("LotusTtlMediaSaver.saveFile", t);
                            if (showFeedback) {
                                Toast.makeText(appCtx, LocaleController.getString(R.string.LotusSpyTtlSaved), Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } else if (showFeedback) {
                    AndroidUtilities.runOnUIThread(() ->
                            Toast.makeText(appCtx, LocaleController.getString(R.string.LotusSpyTtlSaved), Toast.LENGTH_SHORT).show());
                }
            } catch (Throwable t) {
                FileLog.e("LotusTtlMediaSaver.saveRawMessageMediaAsync", t);
            }
        });
    }

    @Nullable
    public static File resolveSourceFile(int account, @NonNull TLRPC.Message message, @Nullable MessageObject messageObject) {
        FileLoader loader = FileLoader.getInstance(account);
        if (!TextUtils.isEmpty(message.attachPath)) {
            File f = new File(message.attachPath);
            if (f.exists() && f.length() > 0) return f;
            File enc = new File(message.attachPath + ".enc");
            if (enc.exists() && enc.length() > 0) return enc;
        }
        if (message.media != null && message.media.document != null) {
            File f = loader.getPathToAttach(message.media.document, true);
            File found = pickExistingOrEnc(f);
            if (found != null) return found;
            File f2 = loader.getPathToAttach(message.media.document, false);
            found = pickExistingOrEnc(f2);
            if (found != null) return found;
        }
        if (message.media != null && message.media.photo != null && message.media.photo.sizes != null) {
            TLRPC.PhotoSize sizeFull = FileLoader.getClosestPhotoSizeWithSize(message.media.photo.sizes, AndroidUtilities.getPhotoSize());
            if (sizeFull != null) {
                File f = loader.getPathToAttach(sizeFull, true);
                File found = pickExistingOrEnc(f);
                if (found != null) return found;
                File f2 = loader.getPathToAttach(sizeFull, false);
                found = pickExistingOrEnc(f2);
                if (found != null) return found;
            }
            for (int i = message.media.photo.sizes.size() - 1; i >= 0; i--) {
                TLRPC.PhotoSize ps = message.media.photo.sizes.get(i);
                if (ps instanceof TLRPC.TL_photoStrippedSize || ps instanceof TLRPC.TL_photoPathSize) continue;
                File found = pickExistingOrEnc(loader.getPathToAttach(ps, true));
                if (found != null) return found;
            }
        }
        File byMsg = loader.getPathToMessage(message);
        File found = pickExistingOrEnc(byMsg);
        if (found != null) return found;
        return null;
    }

    @Nullable
    private static File pickExistingOrEnc(@Nullable File base) {
        if (base == null) return null;
        if (base.exists() && base.length() > 0) return base;
        File enc = new File(base.getAbsolutePath() + ".enc");
        if (enc.exists() && enc.length() > 0) return enc;
        return null;
    }

    private static boolean decryptOrCopy(@NonNull File source, @NonNull File dest) {
        InputStream in = null;
        FileOutputStream out = null;
        try {
            if (source.getName().endsWith(".enc")) {
                File keyFile = new File(FileLoader.getInternalCacheDir(), source.getName() + ".key");
                if (keyFile.exists()) {
                    in = new EncryptedFileInputStream(source, keyFile);
                } else {
                    in = new FileInputStream(source);
                }
            } else {
                in = new FileInputStream(source);
            }
            out = new FileOutputStream(dest);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
            return dest.exists() && dest.length() > 0;
        } catch (Throwable t) {
            FileLog.e("LotusTtlMediaSaver.decryptOrCopy", t);
            return false;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignore) {
            }
            try {
                if (out != null) out.close();
            } catch (Throwable ignore) {
            }
        }
    }
}
