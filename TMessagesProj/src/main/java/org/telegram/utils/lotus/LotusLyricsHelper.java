package org.telegram.utils.lotus;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts lyrics from local audio metadata (ID3v2 USLT/TXXX, MP4 ©lyr, .lrc sidecar)
 * or message caption, and falls back to online LRCLIB lookup with LRC time-sync parsing.
 */
public final class LotusLyricsHelper {

    public static final class LyricLine {
        public final int timeMs;
        public final String text;

        public LyricLine(int timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    public static final class LyricsResult {
        public final String source;
        public final String plainText;
        public final List<LyricLine> syncedLines;

        public LyricsResult(String source, String plainText, List<LyricLine> syncedLines) {
            this.source = source;
            this.plainText = plainText;
            this.syncedLines = syncedLines;
        }

        public boolean hasSynced() {
            return syncedLines != null && !syncedLines.isEmpty();
        }
    }

    private LotusLyricsHelper() {
    }

    public static LyricsResult resolveLyrics(int currentAccount, MessageObject messageObject, String title, String artist, int durationSec) {
        if (messageObject != null) {
            File file = FileLoader.getInstance(currentAccount).getPathToMessage(messageObject.messageOwner);
            if (file != null && file.exists()) {
                String embedded = extractEmbeddedLyrics(file);
                if (!TextUtils.isEmpty(embedded)) {
                    List<LyricLine> synced = parseLrc(embedded);
                    return new LyricsResult("ID3", stripLrcTimestamps(embedded), synced);
                }
            }
            if (messageObject.caption != null && !TextUtils.isEmpty(messageObject.caption.toString().trim())) {
                String cap = messageObject.caption.toString().trim();
                if (cap.split("\n").length >= 4 || cap.length() > 120) {
                    List<LyricLine> synced = parseLrc(cap);
                    return new LyricsResult("Caption", stripLrcTimestamps(cap), synced);
                }
            }
        }
        return fetchOnlineLyrics(title, artist, durationSec);
    }

    public static String extractEmbeddedLyrics(File file) {
        if (file == null || !file.exists() || !file.isFile()) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] header = new byte[10];
            if (fis.read(header) == 10 && header[0] == 'I' && header[1] == 'D' && header[2] == '3') {
                int majorVersion = header[3] & 0xFF;
                int tagSize = ((header[6] & 0x7F) << 21)
                        | ((header[7] & 0x7F) << 14)
                        | ((header[8] & 0x7F) << 7)
                        | (header[9] & 0x7F);
                int readLimit = Math.min(tagSize, 512 * 1024);
                byte[] tagBytes = readExact(fis, readLimit);
                String id3Lyrics = parseId3Frames(tagBytes, majorVersion);
                if (!TextUtils.isEmpty(id3Lyrics)) {
                    return id3Lyrics.trim();
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }

        // Fallback: check MP4/M4A ©lyr atom or embedded LRC text anywhere inside small header/tail blocks
        String name = file.getName().toLowerCase();
        if (name.endsWith(".m4a") || name.endsWith(".mp4") || name.endsWith(".flac") || name.endsWith(".ogg")) {
            String mp4 = extractMp4LyricsAtom(file);
            if (!TextUtils.isEmpty(mp4)) {
                return mp4.trim();
            }
        }
        return null;
    }

    private static String parseId3Frames(byte[] data, int version) {
        if (data == null || data.length < 10 || version < 3 || version > 4) {
            return null;
        }
        int pos = 0;
        while (pos + 10 <= data.length) {
            if (data[pos] == 0) {
                break;
            }
            String frameId = new String(data, pos, 4, StandardCharsets.ISO_8859_1);
            int frameSize;
            if (version == 4) {
                frameSize = ((data[pos + 4] & 0x7F) << 21)
                        | ((data[pos + 5] & 0x7F) << 14)
                        | ((data[pos + 6] & 0x7F) << 7)
                        | (data[pos + 7] & 0x7F);
            } else {
                frameSize = ((data[pos + 4] & 0xFF) << 24)
                        | ((data[pos + 5] & 0xFF) << 16)
                        | ((data[pos + 6] & 0xFF) << 8)
                        | (data[pos + 7] & 0xFF);
            }
            pos += 10;
            if (frameSize <= 0 || pos + frameSize > data.length) {
                break;
            }
            if ("USLT".equals(frameId)) {
                String lyrics = decodeUsltFrame(data, pos, frameSize);
                if (!TextUtils.isEmpty(lyrics)) {
                    return lyrics;
                }
            } else if ("TXXX".equals(frameId)) {
                String lyrics = decodeTxxxLyrics(data, pos, frameSize);
                if (!TextUtils.isEmpty(lyrics)) {
                    return lyrics;
                }
            }
            pos += frameSize;
        }
        return null;
    }

    private static String decodeUsltFrame(byte[] data, int offset, int len) {
        if (len < 5) {
            return null;
        }
        int encoding = data[offset] & 0xFF;
        // Skip 1 byte encoding + 3 bytes language
        int p = offset + 4;
        int end = offset + len;
        boolean twoByteTerm = (encoding == 1 || encoding == 2);
        p = skipNullTerminated(data, p, end, twoByteTerm);
        if (p < 0 || p >= end) {
            return null;
        }
        return decodeText(data, p, end - p, encoding);
    }

    private static String decodeTxxxLyrics(byte[] data, int offset, int len) {
        if (len < 3) {
            return null;
        }
        int encoding = data[offset] & 0xFF;
        int p = offset + 1;
        int end = offset + len;
        boolean twoByteTerm = (encoding == 1 || encoding == 2);
        int term = findNullTerminator(data, p, end, twoByteTerm);
        if (term < 0) {
            return null;
        }
        String desc = decodeText(data, p, term - p, encoding);
        if (desc == null) {
            return null;
        }
        String upper = desc.trim().toUpperCase();
        if (!upper.contains("LYRICS")) {
            return null;
        }
        int valueStart = term + (twoByteTerm ? 2 : 1);
        if (valueStart >= end) {
            return null;
        }
        return decodeText(data, valueStart, end - valueStart, encoding);
    }

    private static int findNullTerminator(byte[] data, int start, int end, boolean twoBytes) {
        if (twoBytes) {
            for (int i = start; i + 1 < end; i += 2) {
                if (data[i] == 0 && data[i + 1] == 0) {
                    return i;
                }
            }
        } else {
            for (int i = start; i < end; i++) {
                if (data[i] == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static int skipNullTerminated(byte[] data, int start, int end, boolean twoBytes) {
        int idx = findNullTerminator(data, start, end, twoBytes);
        return idx < 0 ? -1 : idx + (twoBytes ? 2 : 1);
    }

    private static String decodeText(byte[] data, int offset, int len, int encoding) {
        if (len <= 0) {
            return "";
        }
        Charset charset;
        if (encoding == 1) {
            charset = StandardCharsets.UTF_16;
        } else if (encoding == 2) {
            charset = StandardCharsets.UTF_16BE;
        } else if (encoding == 3) {
            charset = StandardCharsets.UTF_8;
        } else {
            charset = StandardCharsets.ISO_8859_1;
        }
        String s = new String(data, offset, len, charset);
        int nul = s.indexOf('\0');
        return nul >= 0 ? s.substring(0, nul) : s;
    }

    private static String extractMp4LyricsAtom(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            long size = Math.min(file.length(), 768L * 1024L);
            byte[] buf = readExact(fis, (int) size);
            byte[] marker = new byte[]{(byte) 0xA9, 'l', 'y', 'r'};
            for (int i = 0; i + 24 < buf.length; i++) {
                if (buf[i] == marker[0] && buf[i + 1] == marker[1] && buf[i + 2] == marker[2] && buf[i + 3] == marker[3]) {
                    if (i + 16 < buf.length && buf[i + 8] == 'd' && buf[i + 9] == 'a' && buf[i + 10] == 't' && buf[i + 11] == 'a') {
                        int atomSize = ByteBuffer.wrap(buf, i + 4, 4).getInt();
                        int textStart = i + 20;
                        int textLen = Math.min(atomSize - 16, buf.length - textStart);
                        if (textLen > 0) {
                            return new String(buf, textStart, textLen, StandardCharsets.UTF_8);
                        }
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static byte[] readExact(FileInputStream fis, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(maxBytes, 65536));
        byte[] chunk = new byte[8192];
        int remaining = maxBytes;
        while (remaining > 0) {
            int n = fis.read(chunk, 0, Math.min(chunk.length, remaining));
            if (n <= 0) break;
            bos.write(chunk, 0, n);
            remaining -= n;
        }
        return bos.toByteArray();
    }

    public static LyricsResult fetchOnlineLyrics(String rawTitle, String rawArtist, int durationSec) {
        String title = cleanMetadata(rawTitle);
        String artist = cleanMetadata(rawArtist);
        if (TextUtils.isEmpty(title)) {
            return null;
        }
        try {
            StringBuilder urlSb = new StringBuilder("https://lrclib.net/api/get?track_name=")
                    .append(URLEncoder.encode(title, "UTF-8"));
            if (!TextUtils.isEmpty(artist)) {
                urlSb.append("&artist_name=").append(URLEncoder.encode(artist, "UTF-8"));
            }
            if (durationSec > 0) {
                urlSb.append("&duration=").append(durationSec);
            }
            String jsonStr = httpGet(urlSb.toString());
            if (!TextUtils.isEmpty(jsonStr)) {
                LyricsResult parsed = parseLrclibObject(new JSONObject(jsonStr));
                if (parsed != null) {
                    return parsed;
                }
            }
        } catch (Throwable ignore) {
        }

        try {
            String query = !TextUtils.isEmpty(artist) ? (artist + " " + title) : title;
            String searchUrl = "https://lrclib.net/api/search?q=" + URLEncoder.encode(query, "UTF-8");
            String arrStr = httpGet(searchUrl);
            if (!TextUtils.isEmpty(arrStr)) {
                JSONArray arr = new JSONArray(arrStr);
                for (int i = 0; i < arr.length(); i++) {
                    LyricsResult parsed = parseLrclibObject(arr.getJSONObject(i));
                    if (parsed != null) {
                        return parsed;
                    }
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return null;
    }

    private static LyricsResult parseLrclibObject(JSONObject obj) {
        if (obj == null) return null;
        String synced = obj.optString("syncedLyrics", "");
        String plain = obj.optString("plainLyrics", "");
        if (TextUtils.isEmpty(synced) && TextUtils.isEmpty(plain)) {
            return null;
        }
        List<LyricLine> lines = !TextUtils.isEmpty(synced) ? parseLrc(synced) : Collections.emptyList();
        String text = !TextUtils.isEmpty(plain) ? plain.trim() : stripLrcTimestamps(synced);
        return new LyricsResult("LRCLIB", text, lines);
    }

    private static String httpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(7000);
            conn.setRequestProperty("User-Agent", "LotusGram/13.2.1 (Android)");
            int code = conn.getResponseCode();
            if (code >= 200 && code < 300) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line).append('\n');
                    }
                    return sb.toString();
                }
            }
        } catch (Throwable ignore) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return null;
    }

    private static String cleanMetadata(String text) {
        if (TextUtils.isEmpty(text)) return "";
        String cleaned = text
                .replaceAll("(?i)\\s*\\((?:official|audio|video|lyrics|visualizer|slowed|reverb|feat\\.?[^)]*)\\)", "")
                .replaceAll("(?i)\\s*\\[(?:official|audio|video|lyrics|visualizer|explicit)[^\\]]*\\]", "")
                .trim();
        return TextUtils.isEmpty(cleaned) ? text.trim() : cleaned;
    }

    private static final Pattern LRC_TAG_PATTERN = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:\\.(\\d{1,3}))?]");

    public static List<LyricLine> parseLrc(String raw) {
        ArrayList<LyricLine> lines = new ArrayList<>();
        if (TextUtils.isEmpty(raw)) return lines;
        for (String row : raw.split("\\r?\\n")) {
            String trimmed = row.trim();
            Matcher m = LRC_TAG_PATTERN.matcher(trimmed);
            ArrayList<Integer> timestamps = null;
            int lastEnd = 0;
            while (m.find()) {
                if (m.start() != lastEnd && lastEnd == 0) {
                    break;
                }
                int min = Integer.parseInt(m.group(1));
                int sec = Integer.parseInt(m.group(2));
                String msStr = m.group(3);
                int ms = 0;
                if (!TextUtils.isEmpty(msStr)) {
                    if (msStr.length() == 1) ms = Integer.parseInt(msStr) * 100;
                    else if (msStr.length() == 2) ms = Integer.parseInt(msStr) * 10;
                    else ms = Integer.parseInt(msStr.substring(0, 3));
                }
                if (timestamps == null) timestamps = new ArrayList<>(2);
                timestamps.add((min * 60 + sec) * 1000 + ms);
                lastEnd = m.end();
            }
            if (timestamps != null && !timestamps.isEmpty()) {
                String txt = trimmed.substring(lastEnd).trim();
                if (!TextUtils.isEmpty(txt)) {
                    for (int ts : timestamps) {
                        lines.add(new LyricLine(ts, txt));
                    }
                }
            }
        }
        Collections.sort(lines, (a, b) -> Integer.compare(a.timeMs, b.timeMs));
        return lines;
    }

    private static String stripLrcTimestamps(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        StringBuilder sb = new StringBuilder();
        for (String row : raw.split("\\r?\\n")) {
            String trimmed = row.replaceAll("\\[\\d{1,3}:\\d{2}(?:\\.\\d{1,3})?]", "").trim();
            if (!TextUtils.isEmpty(trimmed)) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(trimmed);
            }
        }
        return sb.toString();
    }
}
