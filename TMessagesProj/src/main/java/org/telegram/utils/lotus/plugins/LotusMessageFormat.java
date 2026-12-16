package org.telegram.utils.lotus.plugins;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Telegram entity offsets are UTF-16 indices in the final, unmarked text. */
final class LotusMessageFormat {
    final String text;
    final ArrayList<TLRPC.MessageEntity> entities;
    private static final Pattern HTML = Pattern.compile(
            "(?i)<(blockquote|pre|code|b|strong|i|em|u|s|del|tg-spoiler|a)(?:\\s+href=[\"']([^\"']+)[\"'])?>");
    private static final String[] MARKS = {"**", "__", "~~", "||", "`"};
    private static final String[] TYPES = {"bold", "italic", "strike", "spoiler", "code"};

    LotusMessageFormat(String input, JSONObject options) {
        if (input.length() > 16384) throw new IllegalArgumentException("Plugin text too long");
        String mode = options.optString("parseMode", "").toLowerCase(Locale.US);
        JSONArray list = options.optJSONArray("entities");
        boolean quote = options.optBoolean("quote"), code = options.optBoolean("code");
        if (list == null && mode.isEmpty() && !quote && !code) {
            text = input;
            entities = null;
            return;
        }
        entities = new ArrayList<>();
        if (list != null || mode.isEmpty()) {
            text = input;
        } else if (mode.equals("markdown") || mode.equals("html")) {
            StringBuilder output = new StringBuilder();
            parse(input.replace("\r\n", "\n"), output, mode.equals("html"), 0);
            text = output.toString();
        } else throw new IllegalArgumentException("Unknown parseMode " + mode);
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                JSONObject e = list.optJSONObject(i);
                if (e == null) throw new IllegalArgumentException("Invalid entity");
                int a = e.optInt("offset", -1), n = e.optInt("length", -1);
                if (a < 0 || n < 1 || a > text.length() - n || splitPair(a) || splitPair(a+n))
                    throw new IllegalArgumentException("Invalid UTF-16 range at entity " + i);
                String type = e.optString("type").toLowerCase(Locale.US);
                add(type, a, n, e.optString("url", e.optString("language", "")), e);
            }
        }
        if (quote) add("blockquote", 0, text.length(), "", null);
        if (code) add("pre", 0, text.length(), options.optString("language"), null);
        Collections.sort(entities, (a, b) -> a.offset == b.offset ? b.length - a.length : a.offset - b.offset);
    }

    private boolean splitPair(int index) {
        return index > 0 && index < text.length() && Character.isLowSurrogate(text.charAt(index));
    }

    private void add(String type, int offset, int length, String value, JSONObject spec) {
        if (length == 0) return;
        if (entities.size() >= 100) throw new IllegalArgumentException("Too many entities");
        TLRPC.MessageEntity e;
        switch (type) {
            case "bold": case "b": case "strong": e = new TLRPC.TL_messageEntityBold(); break;
            case "italic": case "i": case "em": e = new TLRPC.TL_messageEntityItalic(); break;
            case "underline": case "u": e = new TLRPC.TL_messageEntityUnderline(); break;
            case "s": case "del": case "strike": case "strikethrough": e = new TLRPC.TL_messageEntityStrike(); break;
            case "spoiler": case "tg-spoiler": e = new TLRPC.TL_messageEntitySpoiler(); break;
            case "blockquote": case "quote":
                e = new TLRPC.TL_messageEntityBlockquote();
                e.collapsed = spec != null && spec.optBoolean("collapsed");
                break;
            case "code": e = new TLRPC.TL_messageEntityCode(); break;
            case "pre": e = new TLRPC.TL_messageEntityPre(); e.language = value; break;
            case "url": e = new TLRPC.TL_messageEntityUrl(); break;
            case "text_url": case "text_link": case "link": case "a":
                if (!value.matches("(?i)https?://[^\\s]+")) throw new IllegalArgumentException("Expected HTTP(S) link");
                e = new TLRPC.TL_messageEntityTextUrl();
                e.url = value;
                break;
            case "custom_emoji":
                long id = spec.optLong("document_id", spec.optLong("custom_emoji_id"));
                if (id == 0) throw new IllegalArgumentException("Missing emoji document_id");
                e = new TLRPC.TL_messageEntityCustomEmoji();
                ((TLRPC.TL_messageEntityCustomEmoji)e).document_id = id;
                break;
            default: throw new IllegalArgumentException("Unsupported entity " + type);
        }
        e.offset = offset;
        e.length = length;
        entities.add(e);
    }

    private static String decode(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&");
    }

    private void parse(String s, StringBuilder out, boolean html, int depth) {
        if (depth > 8) throw new IllegalArgumentException("Formatting nested too deeply");
        Matcher tag = HTML.matcher(s);
        for (int i = 0; i < s.length();) {
            int start = out.length();
            String type = null, value = "", close = null;
            int body = i;
            if (html) {
                if (tag.region(i, s.length()).lookingAt()) {
                    type = tag.group(1).toLowerCase(Locale.US);
                    if (tag.group(2) != null) value = decode(tag.group(2));
                    close = "</" + tag.group(1) + ">";
                    body = tag.end();
                } else if (s.startsWith("<br>", i)) {
                    out.append('\n');
                    i += 4;
                    continue;
                } else if (s.charAt(i) == '&') {
                    int end = s.indexOf(';', i);
                    if (end > i && end - i <= 5) {
                        out.append(decode(s.substring(i, end + 1)));
                        i = end + 1;
                        continue;
                    }
                }
            } else if ((i == 0 || s.charAt(i - 1) == '\n') && s.startsWith(">", i)) {
                do {
                    if (i != body) out.append('\n');
                    int end = s.indexOf('\n', i);
                    if (end < 0) end = s.length();
                    parse(s.substring(i + (s.startsWith("> ", i) ? 2 : 1), end), out, false, depth + 1);
                    i = end;
                    if (!s.startsWith("\n>", i)) break;
                    i++;
                } while (true);
                add("blockquote", start, out.length()-start, "", null);
                continue;
            } else if (s.startsWith("~~~", i) || s.startsWith("```", i)) {
                type = "pre";
                close = s.substring(i, i + 3);
                body += 3;
            } else if (s.charAt(i) == '[') {
                int mid = s.indexOf("](", i), end = mid < 0 ? -1 : s.indexOf(')', mid + 2);
                if (end > mid && mid > i) {
                    out.append(s, i+1, mid);
                    add("link", start, out.length()-start, s.substring(mid+2, end), null);
                    i = end + 1;
                    continue;
                }
            } else {
                for (int m = 0; m < MARKS.length; m++) {
                    if (!s.startsWith(MARKS[m], i)) continue;
                    type = TYPES[m];
                    close = MARKS[m];
                    body += close.length();
                    break;
                }
            }
            int end = close == null ? -1 : s.indexOf(close, body);
            if (end <= body) {
                out.append(s.charAt(i++));
                continue;
            }
            String inner = s.substring(body, end);
            if ("pre".equals(type) || "code".equals(type)) {
                if (!html && "pre".equals(type)) {
                    int nl = inner.indexOf('\n');
                    if (nl >= 0 && inner.substring(0,nl).matches("[\\w+#.-]{0,32}")) {
                        value = inner.substring(0,nl);
                        inner = inner.substring(nl+1);
                    }
                    if (inner.endsWith("\n")) inner = inner.substring(0, inner.length()-1);
                }
                out.append(html ? decode(inner) : inner);
            } else {
                parse(inner, out, html, depth+1);
            }
            add(type, start, out.length()-start, value, null);
            i = end + close.length();
        }
    }
}
