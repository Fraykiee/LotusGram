package org.telegram.utils.lotus;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.LotusSettingsActivity;
import org.telegram.utils.settings.SharedSettings;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Chat utilities for LotusGram:
 * - Local Contact/Chat Notes (mini-CRM)
 * - Chat Statistics (message counts, peak hour, top words, date span)
 * - Auto-Burn delayed self-deletion of outgoing messages
 */
public final class LotusChatToolsHelper {

    private static final String PREFS_NOTES = "lotus_contact_notes";

    private static SharedPreferences getNotesPrefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NOTES, Activity.MODE_PRIVATE);
    }

    @NonNull
    public static String getContactNote(long dialogId) {
        if (dialogId == 0) return "";
        return getNotesPrefs().getString("note_" + dialogId, "");
    }

    public static void setContactNote(long dialogId, String note) {
        if (dialogId == 0) return;
        String trimmed = note != null ? note.trim() : "";
        if (trimmed.isEmpty()) {
            getNotesPrefs().edit().remove("note_" + dialogId).apply();
        } else {
            getNotesPrefs().edit().putString("note_" + dialogId, trimmed).apply();
        }
    }

    public static void showContactNoteDialog(@NonNull BaseFragment fragment, long dialogId, @NonNull String title) {
        if (fragment.getParentActivity() == null) return;
        Context ctx = fragment.getParentActivity();
        Theme.ResourcesProvider rp = fragment.getResourceProvider();

        EditText input = new EditText(ctx);
        input.setText(getContactNote(dialogId));
        input.setHint(LocaleController.getString(R.string.LotusContactNoteHint));
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
        input.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, rp));
        input.setSelection(input.getText().length());

        FrameLayout wrap = new FrameLayout(ctx);
        int pad = AndroidUtilities.dp(20);
        wrap.setPadding(pad, AndroidUtilities.dp(8), pad, AndroidUtilities.dp(4));
        wrap.addView(input);

        new AlertDialog.Builder(ctx, rp)
                .setTitle(LocaleController.getString(R.string.LotusContactNoteTitle) + " · " + title)
                .setView(wrap)
                .setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> {
                    String text = input.getText() != null ? input.getText().toString() : "";
                    setContactNote(dialogId, text);
                    BulletinFactory.of(fragment).createSimpleBulletin(
                            R.raw.contact_check,
                            LocaleController.getString(R.string.LotusContactNoteSaved)
                    ).show();
                })
                .setNeutralButton(LocaleController.getString(R.string.Delete), (d, w) -> {
                    setContactNote(dialogId, "");
                    BulletinFactory.of(fragment).createSimpleBulletin(
                            R.raw.ic_delete,
                            LocaleController.getString(R.string.LotusContactNoteDeleted)
                    ).show();
                })
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show();
    }

    public static void showAutoBurnPickerDialog(@NonNull BaseFragment fragment) {
        if (fragment.getParentActivity() == null) return;
        final int[] values = {0, 10, 30, 60, 300};
        CharSequence[] labels = {
                LocaleController.getString(R.string.LotusAutoBurnOff),
                "10 s",
                "30 s",
                "1 min",
                "5 min"
        };
        int cur = SharedSettings.lotusAutoBurnSeconds.get();
        int sel = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == cur) {
                sel = i;
                break;
            }
        }
        LotusSettingsActivity.showRadioChoiceDialog(
                fragment,
                LocaleController.getString(R.string.LotusAutoBurnTitle),
                labels,
                sel,
                idx -> {
                    if (idx >= 0 && idx < values.length) {
                        SharedSettings.lotusAutoBurnSeconds.set(values[idx]);
                        String msg = values[idx] == 0
                                ? LocaleController.getString(R.string.LotusAutoBurnOff)
                                : LocaleController.formatString(R.string.LotusAutoBurnActive, labels[idx]);
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.timer_3, msg).show();
                    }
                }
        );
    }

    public static void onOutgoingMessageConfirmed(int account, long dialogId, int serverMsgId) {
        int seconds = SharedSettings.lotusAutoBurnSeconds.get();
        if (seconds <= 0 || dialogId == 0 || serverMsgId <= 0) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            try {
                ArrayList<Integer> ids = new ArrayList<>(1);
                ids.add(serverMsgId);
                MessagesController.getInstance(account).deleteMessages(ids, null, null, dialogId, 0, true, 0);
            } catch (Throwable t) {
                FileLog.e("LotusChatToolsHelper.autoBurn", t);
            }
        }, seconds * 1000L);
    }

    public static void showChatStatsDialog(@NonNull BaseFragment fragment, int account, long dialogId, @NonNull String chatTitle) {
        if (fragment.getParentActivity() == null) return;
        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.LotusChatStatsLoading)).show();
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            int total = 0;
            int outCount = 0;
            int inCount = 0;
            int mediaCount = 0;
            int firstDate = Integer.MAX_VALUE;
            int lastDate = 0;
            int[] hours = new int[24];
            HashMap<String, Integer> words = new HashMap<>();
            Calendar cal = Calendar.getInstance();

            SQLiteDatabase db = MessagesStorage.getInstance(account).getDatabase();
            SQLiteCursor cursor = null;
            try {
                if (db != null) {
                    cursor = db.queryFinalized("SELECT date, data, out FROM messages_v2 WHERE uid = ? ORDER BY date ASC LIMIT 25000", dialogId);
                    while (cursor.next()) {
                        int date = cursor.intValue(0);
                        boolean out = cursor.intValue(2) != 0;
                        total++;
                        if (out) outCount++; else inCount++;
                        if (date > 0 && date < firstDate) firstDate = date;
                        if (date > lastDate) lastDate = date;
                        cal.setTimeInMillis(date * 1000L);
                        hours[cal.get(Calendar.HOUR_OF_DAY)]++;

                        NativeByteBuffer data = cursor.byteBufferValue(1);
                        if (data != null) {
                            try {
                                TLRPC.Message msg = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                                if (msg != null) {
                                    if (msg.media != null && !(msg.media instanceof TLRPC.TL_messageMediaEmpty)
                                            && !(msg.media instanceof TLRPC.TL_messageMediaWebPage)) {
                                        mediaCount++;
                                    }
                                    if (!TextUtils.isEmpty(msg.message)) {
                                        String[] toks = msg.message.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+");
                                        for (String tok : toks) {
                                            if (tok.length() >= 4 && tok.length() <= 24) {
                                                Integer c = words.get(tok);
                                                words.put(tok, c == null ? 1 : c + 1);
                                            }
                                        }
                                    }
                                }
                            } catch (Throwable ignore) {
                            } finally {
                                data.reuse();
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                FileLog.e("LotusChatToolsHelper.showChatStatsDialog", t);
            } finally {
                if (cursor != null) cursor.dispose();
            }

            int peakHour = 0;
            for (int h = 1; h < 24; h++) {
                if (hours[h] > hours[peakHour]) peakHour = h;
            }
            List<Map.Entry<String, Integer>> topWords = new ArrayList<>(words.entrySet());
            Collections.sort(topWords, (a, b) -> Integer.compare(b.getValue(), a.getValue()));

            SimpleDateFormat sdf = new SimpleDateFormat("dd.MM.yyyy", Locale.getDefault());
            StringBuilder sb = new StringBuilder();
            sb.append(chatTitle).append("\n\n");
            sb.append("• ").append(LocaleController.getString(R.string.LotusChatStatsTotal)).append(": ").append(total).append("\n");
            int outPct = total > 0 ? Math.round(outCount * 100f / total) : 0;
            int inPct = total > 0 ? (100 - outPct) : 0;
            sb.append("• ").append(LocaleController.getString(R.string.LotusChatStatsYou)).append(": ").append(outCount).append(" (").append(outPct).append("%)\n");
            sb.append("• ").append(LocaleController.getString(R.string.LotusChatStatsOthers)).append(": ").append(inCount).append(" (").append(inPct).append("%)\n");
            sb.append("• ").append(LocaleController.getString(R.string.LotusChatStatsMedia)).append(": ").append(mediaCount).append("\n");
            if (total > 0) {
                sb.append("• ").append(LocaleController.getString(R.string.LotusChatStatsPeakHour)).append(": ")
                        .append(String.format(Locale.US, "%02d:00 – %02d:59 (%d)", peakHour, peakHour, hours[peakHour])).append("\n");
                if (firstDate < Integer.MAX_VALUE && lastDate > 0) {
                    sb.append("• ").append(LocaleController.getString(R.string.LotusChatStatsPeriod)).append(": ")
                            .append(sdf.format(new Date(firstDate * 1000L))).append(" — ").append(sdf.format(new Date(lastDate * 1000L))).append("\n");
                }
            }
            if (!topWords.isEmpty()) {
                sb.append("\n").append(LocaleController.getString(R.string.LotusChatStatsTopWords)).append(":\n");
                int lim = Math.min(8, topWords.size());
                for (int i = 0; i < lim; i++) {
                    Map.Entry<String, Integer> e = topWords.get(i);
                    sb.append(i + 1).append(". ").append(e.getKey()).append(" — ").append(e.getValue()).append("\n");
                }
            }

            final String summary = sb.toString().trim();
            AndroidUtilities.runOnUIThread(() -> {
                if (fragment.getParentActivity() == null) return;
                new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider())
                        .setTitle(LocaleController.getString(R.string.LotusChatStatsTitle))
                        .setMessage(summary)
                        .setPositiveButton(LocaleController.getString(R.string.Copy), (d, w) -> {
                            AndroidUtilities.addToClipboard(summary);
                            BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                        })
                        .setNegativeButton(LocaleController.getString(R.string.OK), null)
                        .show();
            });
        });
    }
}
