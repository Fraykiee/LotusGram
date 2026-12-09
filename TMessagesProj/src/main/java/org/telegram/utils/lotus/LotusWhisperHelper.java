package org.telegram.utils.lotus;

import android.text.TextUtils;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.utils.settings.SharedSettings;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Free Voice & Round-Video transcription without Telegram Premium
 * via Groq Whisper (whisper-large-v3-turbo) or any OpenAI-compatible Whisper endpoint.
 */
public final class LotusWhisperHelper {

    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 35_000;

    public static void transcribeMessage(@NonNull BaseFragment fragment, int account, @NonNull MessageObject msg) {
        if (fragment.getParentActivity() == null || msg.messageOwner == null) return;
        String apiKey = SharedSettings.lotusWhisperApiKey.get();
        if (TextUtils.isEmpty(apiKey)) {
            promptApiKeyAndTranscribe(fragment, account, msg);
            return;
        }
        File file = FileLoader.getInstance(account).getPathToMessage(msg.messageOwner);
        if (file == null || !file.exists() || file.length() == 0) {
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.LotusWhisperNotDownloaded)).show();
            return;
        }
        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.LotusWhisperTranscribing)).show();
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            try {
                String endpoint = SharedSettings.lotusWhisperEndpoint.get();
                if (TextUtils.isEmpty(endpoint)) {
                    endpoint = "https://api.groq.com/openai/v1/audio/transcriptions";
                }
                String model = endpoint.contains("groq.com") ? "whisper-large-v3-turbo" : "whisper-1";
                String boundary = "----LotusWhisper" + System.currentTimeMillis();
                String fileName = msg.isRoundVideo() ? "round.mp4" : "voice.ogg";
                String mime = msg.isRoundVideo() ? "video/mp4" : "audio/ogg";

                conn = (HttpURLConnection) new URL(endpoint.trim()).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setDoOutput(true);
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

                try (DataOutputStream out = new DataOutputStream(conn.getOutputStream())) {
                    // model field
                    out.writeBytes("--" + boundary + "\r\n");
                    out.writeBytes("Content-Disposition: form-data; name=\"model\"\r\n\r\n");
                    out.writeBytes(model + "\r\n");

                    // response_format field
                    out.writeBytes("--" + boundary + "\r\n");
                    out.writeBytes("Content-Disposition: form-data; name=\"response_format\"\r\n\r\n");
                    out.writeBytes("json\r\n");

                    // file field
                    out.writeBytes("--" + boundary + "\r\n");
                    out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n");
                    out.writeBytes("Content-Type: " + mime + "\r\n\r\n");
                    try (FileInputStream fis = new FileInputStream(file)) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = fis.read(buf)) != -1) {
                            out.write(buf, 0, n);
                        }
                    }
                    out.writeBytes("\r\n--" + boundary + "--\r\n");
                    out.flush();
                }

                int code = conn.getResponseCode();
                InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
                String body = "";
                if (stream != null) {
                    try (InputStream in = stream; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                        byte[] buf = new byte[4096];
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            bos.write(buf, 0, n);
                        }
                        body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                    }
                }

                if (code >= 200 && code < 300) {
                    JSONObject json = new JSONObject(body);
                    String text = json.optString("text", "").trim();
                    if (TextUtils.isEmpty(text)) {
                        text = LocaleController.getString(R.string.SpeechToTextNoText);
                    }
                    final String finalText = text;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (fragment.getParentActivity() == null) return;
                        new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider())
                                .setTitle(LocaleController.getString(R.string.LotusWhisperTitle))
                                .setMessage(finalText)
                                .setPositiveButton(LocaleController.getString(R.string.Copy), (d, w) -> {
                                    AndroidUtilities.addToClipboard(finalText);
                                    BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                                })
                                .setNegativeButton(LocaleController.getString(R.string.OK), null)
                                .show();
                    });
                } else {
                    final String err = "HTTP " + code + ": " + (body.length() > 140 ? body.substring(0, 140) : body);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (fragment.getFragmentView() != null) {
                            BulletinFactory.of(fragment).createErrorBulletin(err).show();
                        }
                    });
                }
            } catch (Throwable t) {
                FileLog.e("LotusWhisperHelper.transcribeMessage", t);
                AndroidUtilities.runOnUIThread(() -> {
                    if (fragment.getFragmentView() != null) {
                        BulletinFactory.of(fragment).createErrorBulletin(
                                LocaleController.getString(R.string.LotusWhisperError) + ": " + t.getMessage()
                        ).show();
                    }
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    public static void promptApiKey(@NonNull BaseFragment fragment, Runnable onSaved) {
        if (fragment.getParentActivity() == null) return;
        EditText input = new EditText(fragment.getParentActivity());
        input.setText(SharedSettings.lotusWhisperApiKey.get());
        input.setHint("gsk_... (console.groq.com)");
        FrameLayout wrap = new FrameLayout(fragment.getParentActivity());
        int pad = AndroidUtilities.dp(20);
        wrap.setPadding(pad, AndroidUtilities.dp(8), pad, 0);
        wrap.addView(input);

        new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider())
                .setTitle(LocaleController.getString(R.string.LotusWhisperApiKeyTitle))
                .setMessage(LocaleController.getString(R.string.LotusWhisperApiKeyInfo))
                .setView(wrap)
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.Save), (d, w) -> {
                    String val = input.getText() != null ? input.getText().toString().trim() : "";
                    SharedSettings.lotusWhisperApiKey.set(val);
                    if (onSaved != null) onSaved.run();
                })
                .show();
    }

    private static void promptApiKeyAndTranscribe(@NonNull BaseFragment fragment, int account, @NonNull MessageObject msg) {
        promptApiKey(fragment, () -> {
            if (!TextUtils.isEmpty(SharedSettings.lotusWhisperApiKey.get())) {
                transcribeMessage(fragment, account, msg);
            }
        });
    }
}
