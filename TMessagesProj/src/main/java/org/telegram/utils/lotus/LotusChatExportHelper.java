package org.telegram.utils.lotus;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Exports cached messages of any Telegram chat to a standalone HTML archive or structured JSON file.
 */
public final class LotusChatExportHelper {

    public enum Format {
        HTML(".html", "text/html"),
        JSON(".json", "application/json");

        public final String ext;
        public final String mime;

        Format(String ext, String mime) {
            this.ext = ext;
            this.mime = mime;
        }
    }

    private static final class ExportMessage {
        final int id;
        final int date;
        final boolean out;
        final String senderName;
        final long senderId;
        final String text;
        final String mediaLabel;
        final int replyToMsgId;

        ExportMessage(int id, int date, boolean out, String senderName, long senderId, String text, String mediaLabel, int replyToMsgId) {
            this.id = id;
            this.date = date;
            this.out = out;
            this.senderName = senderName;
            this.senderId = senderId;
            this.text = text;
            this.mediaLabel = mediaLabel;
            this.replyToMsgId = replyToMsgId;
        }
    }

    public static void showExportDialog(@NonNull BaseFragment fragment, int account, long dialogId, @NonNull String chatTitle) {
        if (fragment.getParentActivity() == null) return;
        CharSequence[] options = new CharSequence[]{
                LocaleController.getString(R.string.LotusChatExportHtml),
                LocaleController.getString(R.string.LotusChatExportJson)
        };
        new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider())
                .setTitle(LocaleController.getString(R.string.LotusChatExportTitle))
                .setItems(options, (d, which) -> exportChatAsync(fragment, account, dialogId, chatTitle, which == 0 ? Format.HTML : Format.JSON))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show();
    }

    public static void exportChatAsync(@NonNull BaseFragment fragment, int account, long dialogId, @NonNull String chatTitle, @NonNull Format format) {
        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.LotusChatExportProgress)).show();
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            try {
                List<ExportMessage> messages = readMessagesFromDb(account, dialogId);
                File dir = ApplicationLoader.applicationContext.getExternalFilesDir("exports");
                if (dir == null) {
                    dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "exports");
                }
                if (!dir.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dir.mkdirs();
                }
                String safeName = chatTitle.replaceAll("[^a-zA-Z0-9\\u0400-\\u04FF_\\-]", "_");
                if (safeName.length() > 36) safeName = safeName.substring(0, 36);
                if (TextUtils.isEmpty(safeName)) safeName = "chat_" + Math.abs(dialogId);
                String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
                File outFile = new File(dir, safeName + "_" + stamp + format.ext);

                String content = format == Format.HTML
                        ? buildHtml(chatTitle, dialogId, messages)
                        : buildJson(chatTitle, dialogId, messages);

                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    fos.write(content.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                }

                final int count = messages.size();
                AndroidUtilities.runOnUIThread(() -> {
                    if (fragment.getParentActivity() == null) return;
                    String msg = LocaleController.formatString(R.string.LotusChatExportDone, count, outFile.getName());
                    new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider())
                            .setTitle(LocaleController.getString(R.string.LotusChatExportTitle))
                            .setMessage(msg + "\n\n" + outFile.getAbsolutePath())
                            .setPositiveButton(LocaleController.getString(R.string.ShareFile), (d, w) -> shareFile(fragment.getParentActivity(), outFile, format.mime))
                            .setNegativeButton(LocaleController.getString(R.string.OK), null)
                            .show();
                });
            } catch (Throwable t) {
                FileLog.e("LotusChatExportHelper.exportChatAsync", t);
                AndroidUtilities.runOnUIThread(() -> {
                    if (fragment.getFragmentView() != null) {
                        BulletinFactory.of(fragment).createErrorBulletin(
                                LocaleController.getString(R.string.LotusChatExportError) + ": " + t.getMessage()
                        ).show();
                    }
                });
            }
        });
    }

    private static List<ExportMessage> readMessagesFromDb(int account, long dialogId) {
        ArrayList<ExportMessage> result = new ArrayList<>();
        SQLiteDatabase db = MessagesStorage.getInstance(account).getDatabase();
        if (db == null) return result;
        MessagesController mc = MessagesController.getInstance(account);
        SQLiteCursor cursor = null;
        try {
            cursor = db.queryFinalized("SELECT mid, date, data, out FROM messages_v2 WHERE uid = ? ORDER BY date ASC, mid ASC LIMIT 20000", dialogId);
            while (cursor.next()) {
                int mid = cursor.intValue(0);
                int date = cursor.intValue(1);
                boolean out = cursor.intValue(3) != 0;
                NativeByteBuffer data = cursor.byteBufferValue(2);
                if (data == null) continue;
                try {
                    TLRPC.Message msg = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (msg == null) continue;
                    String text = msg.message != null ? msg.message : "";
                    String media = describeMedia(msg.media);
                    if (TextUtils.isEmpty(text) && TextUtils.isEmpty(media)) continue;
                    long fromId = 0;
                    if (msg.from_id instanceof TLRPC.TL_peerUser) fromId = msg.from_id.user_id;
                    else if (msg.from_id instanceof TLRPC.TL_peerChat) fromId = -msg.from_id.chat_id;
                    else if (msg.from_id instanceof TLRPC.TL_peerChannel) fromId = -msg.from_id.channel_id;
                    String sender = resolveSenderName(mc, fromId, out);
                    int replyId = (msg.reply_to != null) ? msg.reply_to.reply_to_msg_id : 0;
                    result.add(new ExportMessage(mid, date, out, sender, fromId, text, media, replyId));
                } catch (Throwable ignore) {
                } finally {
                    data.reuse();
                }
            }
        } catch (Throwable t) {
            FileLog.e("LotusChatExportHelper.readMessagesFromDb", t);
        } finally {
            if (cursor != null) {
                cursor.dispose();
            }
        }
        return result;
    }

    private static String resolveSenderName(MessagesController mc, long fromId, boolean out) {
        if (fromId > 0) {
            TLRPC.User u = mc.getUser(fromId);
            if (u != null) return UserObject.getUserName(u);
        } else if (fromId < 0) {
            TLRPC.Chat c = mc.getChat(-fromId);
            if (c != null && !TextUtils.isEmpty(c.title)) return c.title;
        }
        return out ? "You" : ("ID " + fromId);
    }

    private static String describeMedia(TLRPC.MessageMedia media) {
        if (media == null || media instanceof TLRPC.TL_messageMediaEmpty) return "";
        if (media instanceof TLRPC.TL_messageMediaPhoto) return "[Photo]";
        if (media instanceof TLRPC.TL_messageMediaDocument) return "[Media / File]";
        if (media instanceof TLRPC.TL_messageMediaGeo || media instanceof TLRPC.TL_messageMediaGeoLive) return "[Location]";
        if (media instanceof TLRPC.TL_messageMediaContact) return "[Contact]";
        if (media instanceof TLRPC.TL_messageMediaPoll) return "[Poll]";
        if (media instanceof TLRPC.TL_messageMediaWebPage) return "";
        return "[Attachment]";
    }

    private static String buildJson(String chatTitle, long dialogId, List<ExportMessage> messages) throws Exception {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        JSONObject root = new JSONObject();
        root.put("name", chatTitle);
        root.put("id", dialogId);
        root.put("exported_by", "LotusGram");
        root.put("exported_at", iso.format(new Date()));
        root.put("message_count", messages.size());

        JSONArray arr = new JSONArray();
        for (int i = 0; i < messages.size(); i++) {
            ExportMessage m = messages.get(i);
            JSONObject o = new JSONObject();
            o.put("id", m.id);
            o.put("type", "message");
            o.put("date", iso.format(new Date(m.date * 1000L)));
            o.put("date_unixtime", String.valueOf(m.date));
            o.put("from", m.senderName);
            o.put("from_id", m.senderId);
            o.put("is_out", m.out);
            if (m.replyToMsgId > 0) o.put("reply_to_message_id", m.replyToMsgId);
            if (!TextUtils.isEmpty(m.mediaLabel)) o.put("media", m.mediaLabel);
            o.put("text", m.text);
            arr.put(o);
        }
        root.put("messages", arr);
        return root.toString(2);
    }

    private static String buildHtml(String chatTitle, long dialogId, List<ExportMessage> messages) {
        SimpleDateFormat fmt = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());
        StringBuilder sb = new StringBuilder(Math.max(4096, messages.size() * 180));
        sb.append("<!DOCTYPE html><html lang=\"ru\"><head><meta charset=\"UTF-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
                .append("<title>").append(escHtml(chatTitle)).append(" — LotusGram Backup</title>")
                .append("<style>")
                .append("body{margin:0;background:#0f172a;color:#e2e8f0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;}")
                .append(".top{position:sticky;top:0;background:rgba(15,23,42,.92);backdrop-filter:blur(12px);padding:14px 18px;border-bottom:1px solid #1e293b;display:flex;gap:12px;align-items:center;justify-content:space-between;flex-wrap:wrap;}")
                .append(".title{font-size:18px;font-weight:700;}.meta{font-size:12px;color:#94a3b8;}")
                .append("#q{background:#1e293b;border:1px solid #334155;color:#f8fafc;border-radius:10px;padding:8px 12px;min-width:220px;outline:none;}")
                .append(".wrap{max-width:860px;margin:0 auto;padding:18px 14px;display:flex;flex-direction:column;gap:10px;}")
                .append(".msg{max-width:78%;padding:10px 13px;border-radius:16px;line-height:1.45;word-wrap:break-word;white-space:pre-wrap;}")
                .append(".in{align-self:flex-start;background:#1e293b;border-bottom-left-radius:4px;}")
                .append(".out{align-self:flex-end;background:#4c1d95;border-bottom-right-radius:4px;}")
                .append(".from{font-size:12px;font-weight:700;color:#c084fc;margin-bottom:3px;}")
                .append(".media{font-size:12px;color:#38bdf8;margin-bottom:4px;}")
                .append(".ts{font-size:11px;color:#94a3b8;text-align:right;margin-top:4px;}")
                .append("</style></head><body>")
                .append("<div class=\"top\"><div><div class=\"title\">").append(escHtml(chatTitle))
                .append("</div><div class=\"meta\">ID: ").append(dialogId)
                .append(" · ").append(messages.size()).append(" msgs · LotusGram Export</div></div>")
                .append("<input id=\"q\" placeholder=\"Поиск по сообщениям...\" oninput=\"filterMsgs()\"></div>")
                .append("<div class=\"wrap\" id=\"list\">");

        for (int i = 0; i < messages.size(); i++) {
            ExportMessage m = messages.get(i);
            sb.append("<div class=\"msg ").append(m.out ? "out" : "in").append("\">");
            if (!m.out) {
                sb.append("<div class=\"from\">").append(escHtml(m.senderName)).append("</div>");
            }
            if (!TextUtils.isEmpty(m.mediaLabel)) {
                sb.append("<div class=\"media\">").append(escHtml(m.mediaLabel)).append("</div>");
            }
            if (!TextUtils.isEmpty(m.text)) {
                sb.append("<div class=\"txt\">").append(escHtml(m.text)).append("</div>");
            }
            sb.append("<div class=\"ts\">#").append(m.id).append(" · ").append(fmt.format(new Date(m.date * 1000L))).append("</div></div>");
        }
        sb.append("</div><script>function filterMsgs(){var v=document.getElementById('q').value.toLowerCase();")
                .append("var items=document.querySelectorAll('.msg');for(var i=0;i<items.length;i++){")
                .append("items[i].style.display=items[i].textContent.toLowerCase().indexOf(v)>=0?'':'none';}}</script></body></html>");
        return sb.toString();
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static void shareFile(Context ctx, File file, String mime) {
        try {
            Uri uri = FileProvider.getUriForFile(ctx, ApplicationLoader.getApplicationId() + ".provider", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(mime);
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(Intent.createChooser(intent, LocaleController.getString(R.string.ShareFile)));
        } catch (Throwable t) {
            FileLog.e("LotusChatExportHelper.shareFile", t);
        }
    }
}
