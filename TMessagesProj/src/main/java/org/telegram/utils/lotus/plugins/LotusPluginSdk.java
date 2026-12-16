package org.telegram.utils.lotus.plugins;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.LaunchActivity;
import org.telegram.utils.lotus.plugins.LotusPluginModels.DynamicMenuItem;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginMeta;
import org.telegram.utils.lotus.plugins.LotusPluginModels.PluginRecord;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Sandboxed Java API bridge exposed to each Lotus plugin as the global `lotus` object.
 * Every sensitive capability is strictly gated by the plugin's declared permissions.
 */
public final class LotusPluginSdk {

    private static final int MAX_HTTP_BYTES = 512 * 1024;
    private static final int HTTP_TIMEOUT_MS = 12000;

    private final LotusPluginEngine engine;
    private final PluginRecord record;
    private final SharedPreferences settingsPrefs;
    private final SharedPreferences storagePrefs;

    public LotusPluginSdk(@NonNull LotusPluginEngine engine, @NonNull PluginRecord record) {
        this.engine = engine;
        this.record = record;
        Context ctx = ApplicationLoader.applicationContext;
        String safeId = sanitizePrefsId(record.meta.id);
        this.settingsPrefs = ctx.getSharedPreferences("lotus_plugin_cfg_" + safeId, Activity.MODE_PRIVATE);
        this.storagePrefs = ctx.getSharedPreferences("lotus_plugin_kv_" + safeId, Activity.MODE_PRIVATE);
    }

    private static String sanitizePrefsId(String id) {
        return id.replaceAll("[^a-zA-Z0-9_\\-]", "_");
    }

    private void requirePermission(@NonNull String perm) {
        if (!record.meta.hasPermission(perm)) {
            throw new SecurityException("Permission '" + perm + "' is not declared in @permissions");
        }
    }

    // --- Logging ---

    public void log(Object msg) {
        record.addLog("INFO", String.valueOf(msg));
    }

    public void warn(Object msg) {
        record.addLog("WARN", String.valueOf(msg));
    }

    public void errorLog(Object msg) {
        record.addLog("ERROR", String.valueOf(msg));
    }

    // --- Settings & Storage ---

    public String getSetting(String key, Object defaultValue) {
        if (TextUtils.isEmpty(key)) {
            return defaultValue != null ? String.valueOf(defaultValue) : "";
        }
        if (!settingsPrefs.contains(key)) {
            return defaultValue != null ? String.valueOf(defaultValue) : "";
        }
        return settingsPrefs.getString(key, defaultValue != null ? String.valueOf(defaultValue) : "");
    }

    public boolean getBoolSetting(String key, boolean defaultValue) {
        if (TextUtils.isEmpty(key) || !settingsPrefs.contains(key)) {
            return defaultValue;
        }
        String val = settingsPrefs.getString(key, null);
        if (val == null) {
            return defaultValue;
        }
        return "true".equalsIgnoreCase(val) || "1".equals(val);
    }

    public int getIntSetting(String key, int defaultValue) {
        if (TextUtils.isEmpty(key) || !settingsPrefs.contains(key)) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(settingsPrefs.getString(key, String.valueOf(defaultValue)));
        } catch (Throwable ignore) {
            return defaultValue;
        }
    }

    public void setSetting(String key, Object value) {
        if (TextUtils.isEmpty(key)) {
            return;
        }
        settingsPrefs.edit().putString(key, value != null ? String.valueOf(value) : "").apply();
    }

    public void reloadPluginSettings() {
        engine.reloadPluginSettings(record.meta.id);
    }

    public String registerMethodHook(String className, String methodName, @Nullable String beforeCbId, @Nullable String afterCbId) {
        return engine.registerMethodHook(record.meta.id, className, methodName, beforeCbId, afterCbId);
    }

    public void unregisterMethodHook(String hookId) {
        engine.unregisterMethodHook(record.meta.id, hookId);
    }

    public String getStorage(String key, Object defaultValue) {
        requirePermission(LotusPluginModels.PERM_STORAGE);
        if (TextUtils.isEmpty(key)) {
            return defaultValue != null ? String.valueOf(defaultValue) : "";
        }
        return storagePrefs.getString(key, defaultValue != null ? String.valueOf(defaultValue) : "");
    }

    public void setStorage(String key, Object value) {
        requirePermission(LotusPluginModels.PERM_STORAGE);
        if (TextUtils.isEmpty(key)) {
            return;
        }
        storagePrefs.edit().putString(key, value != null ? String.valueOf(value) : "").apply();
    }

    public void removeStorage(String key) {
        requirePermission(LotusPluginModels.PERM_STORAGE);
        if (!TextUtils.isEmpty(key)) {
            storagePrefs.edit().remove(key).apply();
        }
    }

    public String getStorageKeysJson() {
        requirePermission(LotusPluginModels.PERM_STORAGE);
        JSONArray arr = new JSONArray();
        Map<String, ?> all = storagePrefs.getAll();
        if (all != null) {
            for (String k : all.keySet()) {
                arr.put(k);
            }
        }
        return arr.toString();
    }

    public void clearStorage() {
        requirePermission(LotusPluginModels.PERM_STORAGE);
        storagePrefs.edit().clear().apply();
    }

    // --- UI Feedback ---

    public void toast(String text) {
        if (TextUtils.isEmpty(text)) {
            return;
        }
        if (!record.meta.hasPermission(LotusPluginModels.PERM_TOAST)
                && !record.meta.hasPermission(LotusPluginModels.PERM_COMMANDS)
                && !record.meta.hasPermission(LotusPluginModels.PERM_MESSAGE_MENU)
                && !record.meta.hasPermission(LotusPluginModels.PERM_UI)) {
            throw new SecurityException("Permission 'toast' is required");
        }
        final String msg = text.length() > 300 ? text.substring(0, 300) : text;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag != null && frag.getFragmentView() != null) {
                BulletinFactory.of(frag).createSimpleBulletin(
                        R.raw.contact_check,
                        msg
                ).show();
            } else {
                Toast.makeText(ApplicationLoader.applicationContext, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    public void error(String text) {
        if (TextUtils.isEmpty(text)) {
            return;
        }
        final String msg = text.length() > 300 ? text.substring(0, 300) : text;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag != null && frag.getFragmentView() != null) {
                BulletinFactory.of(frag).createErrorBulletin(msg).show();
            } else {
                Toast.makeText(ApplicationLoader.applicationContext, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    public void bulletinInfo(String text) {
        if (TextUtils.isEmpty(text)) return;
        final String msg = text.length() > 300 ? text.substring(0, 300) : text;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag != null && frag.getFragmentView() != null) {
                BulletinFactory.of(frag).createSimpleBulletin(R.raw.info, msg).show();
            } else {
                Toast.makeText(ApplicationLoader.applicationContext, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    public void bulletinSuccess(String text) {
        toast(text);
    }

    public void bulletinError(String text) {
        error(text);
    }

    private void requireUiCap() {
        if (!record.meta.hasPermission(LotusPluginModels.PERM_UI)
                && !record.meta.hasPermission(LotusPluginModels.PERM_MESSAGE_MENU)
                && !record.meta.hasPermission(LotusPluginModels.PERM_COMMANDS)) {
            throw new SecurityException("Permission 'ui' is required");
        }
    }

    public void showAlert(String title, String message, @Nullable String okText, @Nullable String cancelText, @Nullable String onOkCallbackId) {
        requireUiCap();
        final String safeTitle = TextUtils.isEmpty(title) ? record.meta.name : title;
        final String safeMsg = message != null ? message : "";
        final String okLabel = TextUtils.isEmpty(okText) ? LocaleController.getString(R.string.OK) : okText;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag == null || frag.getParentActivity() == null) return;
            AlertDialog.Builder b = new AlertDialog.Builder(frag.getParentActivity(), frag.getResourceProvider());
            b.setTitle(safeTitle);
            b.setMessage(safeMsg);
            b.setPositiveButton(okLabel, (d, w) -> {
                if (!TextUtils.isEmpty(onOkCallbackId)) {
                    engine.invokePluginCallback(record.meta.id, onOkCallbackId, Boolean.TRUE);
                }
            });
            if (!TextUtils.isEmpty(cancelText)) {
                b.setNegativeButton(cancelText, null);
            }
            frag.showDialog(b.create());
        });
    }

    public void showPrompt(String title, @Nullable String hint, @Nullable String defaultValue, @Nullable String onSubmitCallbackId) {
        requireUiCap();
        final String safeTitle = TextUtils.isEmpty(title) ? record.meta.name : title;
        final String safeHint = hint != null ? hint : "";
        final String safeDef = defaultValue != null ? defaultValue : "";
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag == null || frag.getParentActivity() == null) return;
            Context ctx = frag.getParentActivity();
            Theme.ResourcesProvider rp = frag.getResourceProvider();
            EditText input = new EditText(ctx);
            input.setText(safeDef);
            input.setHint(safeHint);
            input.setSelection(input.getText().length());
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp));
            input.setHintTextColor(Theme.getColor(Theme.key_dialogTextGray3, rp));
            FrameLayout wrap = new FrameLayout(ctx);
            wrap.setPadding(dp(22), dp(8), dp(22), dp(4));
            wrap.addView(input);

            AlertDialog.Builder b = new AlertDialog.Builder(ctx, rp);
            b.setTitle(safeTitle);
            b.setView(wrap);
            b.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
            b.setPositiveButton(LocaleController.getString(R.string.OK), (d, w) -> {
                String typed = input.getText() != null ? input.getText().toString() : "";
                if (!TextUtils.isEmpty(onSubmitCallbackId)) {
                    engine.invokePluginCallback(record.meta.id, onSubmitCallbackId, typed);
                }
            });
            frag.showDialog(b.create());
        });
    }

    public void showActionSheet(String title, String body, @Nullable String actionsJson) {
        requireUiCap();
        final String safeTitle = TextUtils.isEmpty(title) ? record.meta.name : title;
        final String safeBody = body != null ? body : "";
        final PluginMeta meta = record.meta;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag == null || frag.getParentActivity() == null) return;
            Context ctx = frag.getParentActivity();
            Theme.ResourcesProvider rp = frag.getResourceProvider();
            int bgColor = Theme.getColor(Theme.key_dialogBackground, rp);
            int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, rp);
            int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, rp);
            int accent = meta.accentColor != 0 ? meta.accentColor : Theme.getColor(Theme.key_featuredStickers_addButton, rp);
            boolean isDark = ColorUtils.calculateLuminance(bgColor) < 0.45;

            BottomSheet.Builder builder = new BottomSheet.Builder(ctx, false, rp);
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(20), dp(10), dp(20), dp(18));

            View handle = new View(ctx);
            GradientDrawable handleBg = new GradientDrawable();
            handleBg.setCornerRadius(dp(2));
            handleBg.setColor(ColorUtils.setAlphaComponent(textSecondary, 90));
            handle.setBackground(handleBg);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(38), dp(4));
            hLp.gravity = Gravity.CENTER_HORIZONTAL;
            hLp.bottomMargin = dp(14);
            root.addView(handle, hLp);

            TextView badge = new TextView(ctx);
            badge.setText(meta.name + " · v" + meta.version);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            badge.setTypeface(AndroidUtilities.bold());
            badge.setTextColor(accent);
            root.addView(badge);

            TextView titleView = new TextView(ctx);
            titleView.setText(safeTitle);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setTextColor(textPrimary);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = dp(4);
            tLp.bottomMargin = dp(12);
            root.addView(titleView, tLp);

            if (!TextUtils.isEmpty(safeBody)) {
                ScrollView scroll = new ScrollView(ctx);
                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(14), dp(12), dp(14), dp(12));
                GradientDrawable cardBg = new GradientDrawable();
                cardBg.setCornerRadius(dp(14));
                cardBg.setColor(ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 16 : 10));
                card.setBackground(cardBg);

                TextView bodyView = new TextView(ctx);
                bodyView.setText(safeBody);
                bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
                bodyView.setTextColor(textPrimary);
                bodyView.setLineSpacing(dp(3), 1f);
                bodyView.setTextIsSelectable(true);
                card.addView(bodyView);
                scroll.addView(card);
                LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                sLp.bottomMargin = dp(12);
                root.addView(scroll, sLp);
            }

            builder.setCustomView(root);
            BottomSheet sheet = builder.create();

            boolean addedCustomBtn = false;
            if (!TextUtils.isEmpty(actionsJson)) {
                try {
                    JSONArray arr = new JSONArray(actionsJson);
                    for (int i = 0; i < arr.length() && i < 6; i++) {
                        JSONObject act = arr.optJSONObject(i);
                        if (act == null) continue;
                        String label = act.optString("text", "");
                        if (TextUtils.isEmpty(label)) continue;
                        String cbId = act.optString("callbackId", "");
                        String copyText = act.optString("copy", "");
                        boolean primary = act.optBoolean("primary", i == 0);
                        int btnBg = primary ? accent : ColorUtils.setAlphaComponent(accent, isDark ? 42 : 28);
                        int btnFg = primary ? Color.WHITE : accent;
                        TextView btn = makeSheetButton(ctx, label, btnBg, btnFg);
                        btn.setOnClickListener(v -> {
                            sheet.dismiss();
                            if (!TextUtils.isEmpty(copyText) && meta.hasPermission(LotusPluginModels.PERM_CLIPBOARD)) {
                                AndroidUtilities.addToClipboard(copyText);
                                BulletinFactory.of(frag).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                            }
                            if (!TextUtils.isEmpty(cbId)) {
                                engine.invokePluginCallback(meta.id, cbId, label);
                            }
                        });
                        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
                        bLp.bottomMargin = dp(8);
                        root.addView(btn, bLp);
                        addedCustomBtn = true;
                    }
                } catch (Throwable ignore) {
                }
            }
            if (!addedCustomBtn) {
                TextView okBtn = makeSheetButton(ctx, LocaleController.getString(R.string.OK), accent, Color.WHITE);
                okBtn.setOnClickListener(v -> sheet.dismiss());
                root.addView(okBtn, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
            }
            frag.showDialog(sheet);
        });
    }

    public void openUrl(String url) {
        if (TextUtils.isEmpty(url)) return;
        final String trimmed = url.trim();
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://") && !trimmed.startsWith("tg://")) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag != null && frag.getParentActivity() != null) {
                Browser.openUrl(frag.getParentActivity(), trimmed);
            }
        });
    }

    // --- Client UI Menu & Button Hooks (exteraGram MenuItemData + Lotus Chat Buttons) ---

    public String addMenuItem(
            String menuType,
            @Nullable String itemId,
            String text,
            @Nullable String icon,
            @Nullable String subtext,
            @Nullable String colorHex,
            String callbackId
    ) {
        if (TextUtils.isEmpty(text) || TextUtils.isEmpty(callbackId)) {
            return "";
        }
        if (!record.meta.hasPermission(LotusPluginModels.PERM_MESSAGE_MENU)
                && !record.meta.hasPermission(LotusPluginModels.PERM_UI)) {
            throw new SecurityException("Permission 'message_menu' or 'ui' is required");
        }
        String finalId = TextUtils.isEmpty(itemId)
                ? (record.meta.id + "_" + Math.abs((text + callbackId).hashCode() % 100000))
                : itemId;
        int accent = record.meta.accentColor != 0 ? record.meta.accentColor : 0xFF9C5BFF;
        if (!TextUtils.isEmpty(colorHex)) {
            try {
                String c = colorHex.trim();
                accent = Color.parseColor(c.startsWith("#") ? c : "#" + c);
            } catch (Throwable ignore) {
            }
        }
        DynamicMenuItem item = new DynamicMenuItem(
                record.meta.id,
                finalId,
                menuType,
                text.trim(),
                subtext != null ? subtext.trim() : "",
                !TextUtils.isEmpty(icon) ? icon : record.meta.icon,
                accent,
                callbackId
        );
        engine.registerDynamicMenuItem(record.meta.id, item);
        return finalId;
    }

    public void removeMenuItem(String itemId) {
        if (!TextUtils.isEmpty(itemId)) {
            engine.removeDynamicMenuItem(record.meta.id, itemId);
        }
    }

    public String addChatButton(
            @Nullable String itemId,
            String text,
            @Nullable String icon,
            @Nullable String colorHex,
            String callbackId
    ) {
        return addMenuItem(LotusPluginModels.MENU_CHAT_BUTTON, itemId, text, icon, "", colorHex, callbackId);
    }

    // --- Active Chat & Draft Interaction ---

    public String getCurrentChatJson() {
        try {
            JSONObject obj = new JSONObject();
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag instanceof ChatActivity) {
                ChatActivity chat = (ChatActivity) frag;
                obj.put("dialogId", chat.getDialogId());
                obj.put("dialog_id", chat.getDialogId());
                obj.put("title", chat.getLotusChatTitle());
                obj.put("chat_title", chat.getLotusChatTitle());
                obj.put("draft", chat.getLotusDraftText());
                TLRPC.User cu = chat.getCurrentUser();
                TLRPC.Chat cc = chat.getCurrentChat();
                obj.put("isUser", cu != null);
                obj.put("isGroup", cc != null && !org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(cc));
                obj.put("isChannel", cc != null && org.telegram.messenger.ChatObject.isChannelAndNotMegaGroup(cc));
                String uname = "";
                if (cu != null && !TextUtils.isEmpty(cu.username)) uname = cu.username;
                else if (cc != null && !TextUtils.isEmpty(cc.username)) uname = cc.username;
                obj.put("username", uname);
                obj.put("isOpen", true);
            } else {
                obj.put("dialogId", 0);
                obj.put("dialog_id", 0);
                obj.put("title", "");
                obj.put("draft", "");
                obj.put("isUser", false);
                obj.put("isGroup", false);
                obj.put("isChannel", false);
                obj.put("username", "");
                obj.put("isOpen", false);
            }
            return obj.toString();
        } catch (Throwable t) {
            return "{\"dialogId\":0,\"isOpen\":false}";
        }
    }

    public String getMeJson() {
        try {
            JSONObject obj = new JSONObject();
            TLRPC.User me = UserConfig.getInstance(UserConfig.selectedAccount).getCurrentUser();
            if (me != null) {
                obj.put("id", me.id);
                obj.put("firstName", me.first_name != null ? me.first_name : "");
                obj.put("lastName", me.last_name != null ? me.last_name : "");
                obj.put("username", me.username != null ? me.username : "");
                obj.put("isPremium", me.premium);
            } else {
                obj.put("id", 0);
                obj.put("firstName", "");
                obj.put("lastName", "");
                obj.put("username", "");
                obj.put("isPremium", false);
            }
            return obj.toString();
        } catch (Throwable t) {
            return "{\"id\":0}";
        }
    }

    public void openChat(double dialogIdNum) {
        requireUiCap();
        final long did = (long) dialogIdNum;
        if (did == 0) return;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag != null) {
                android.os.Bundle args = new android.os.Bundle();
                if (did > 0) {
                    args.putLong("user_id", did);
                } else {
                    args.putLong("chat_id", -did);
                }
                frag.presentFragment(new ChatActivity(args));
            }
        });
    }

    public void openUsername(String username) {
        requireUiCap();
        if (TextUtils.isEmpty(username)) return;
        final String clean = username.trim().startsWith("@") ? username.trim().substring(1) : username.trim();
        if (TextUtils.isEmpty(clean)) return;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag != null) {
                MessagesController.getInstance(UserConfig.selectedAccount).openByUserName(clean, frag, 0);
            }
        });
    }

    public String getClipboard() {
        requirePermission(LotusPluginModels.PERM_CLIPBOARD);
        try {
            ClipboardManager cm = (ClipboardManager) ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence text = clip.getItemAt(0).coerceToText(ApplicationLoader.applicationContext);
                    return text != null ? text.toString() : "";
                }
            }
        } catch (Throwable ignore) {
        }
        return "";
    }

    public String getDraft() {
        try {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag instanceof ChatActivity) {
                return ((ChatActivity) frag).getLotusDraftText();
            }
        } catch (Throwable ignore) {
        }
        return "";
    }

    public void setDraft(String text) {
        requireUiCap();
        final String safe = text != null ? text : "";
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag instanceof ChatActivity) {
                ((ChatActivity) frag).setLotusDraftText(safe);
            }
        });
    }

    public void appendDraft(String text) {
        requireUiCap();
        if (TextUtils.isEmpty(text)) return;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag instanceof ChatActivity) {
                ((ChatActivity) frag).appendLotusDraftText(text);
            }
        });
    }

    public void copy(String text) {
        requirePermission(LotusPluginModels.PERM_CLIPBOARD);
        if (text == null) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            AndroidUtilities.addToClipboard(text);
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag != null && frag.getFragmentView() != null) {
                BulletinFactory.of(frag).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
            }
        });
    }

    public void showSheet(String title, String body) {
        showSheetWithCopy(title, body, null);
    }

    public void showSheetWithCopy(String title, String body, @Nullable String copyPayload) {
        if (!record.meta.hasPermission(LotusPluginModels.PERM_UI)
                && !record.meta.hasPermission(LotusPluginModels.PERM_MESSAGE_MENU)
                && !record.meta.hasPermission(LotusPluginModels.PERM_COMMANDS)) {
            throw new SecurityException("Permission 'ui' is required");
        }
        final String safeTitle = TextUtils.isEmpty(title) ? record.meta.name : title;
        final String safeBody = body != null ? body : "";
        final PluginMeta meta = record.meta;
        AndroidUtilities.runOnUIThread(() -> {
            BaseFragment frag = LaunchActivity.getSafeLastFragment();
            if (frag == null || frag.getParentActivity() == null) {
                return;
            }
            Context ctx = frag.getParentActivity();
            Theme.ResourcesProvider rp = frag.getResourceProvider();
            int bgColor = Theme.getColor(Theme.key_dialogBackground, rp);
            int textPrimary = Theme.getColor(Theme.key_dialogTextBlack, rp);
            int textSecondary = Theme.getColor(Theme.key_dialogTextGray3, rp);
            int accent = meta.accentColor != 0 ? meta.accentColor : Theme.getColor(Theme.key_featuredStickers_addButton, rp);
            boolean isDark = ColorUtils.calculateLuminance(bgColor) < 0.45;

            BottomSheet.Builder builder = new BottomSheet.Builder(ctx, false, rp);
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(20), dp(10), dp(20), dp(18));

            View handle = new View(ctx);
            GradientDrawable handleBg = new GradientDrawable();
            handleBg.setCornerRadius(dp(2));
            handleBg.setColor(ColorUtils.setAlphaComponent(textSecondary, 90));
            handle.setBackground(handleBg);
            LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(38), dp(4));
            hLp.gravity = Gravity.CENTER_HORIZONTAL;
            hLp.bottomMargin = dp(14);
            root.addView(handle, hLp);

            TextView badge = new TextView(ctx);
            badge.setText(meta.name + " · v" + meta.version);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            badge.setTypeface(AndroidUtilities.bold());
            badge.setTextColor(accent);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            bLp.bottomMargin = dp(4);
            root.addView(badge, bLp);

            TextView titleView = new TextView(ctx);
            titleView.setText(safeTitle);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setTextColor(textPrimary);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tLp.bottomMargin = dp(12);
            root.addView(titleView, tLp);

            ScrollView scroll = new ScrollView(ctx);
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setCornerRadius(dp(14));
            cardBg.setColor(ColorUtils.setAlphaComponent(isDark ? Color.WHITE : Color.BLACK, isDark ? 16 : 10));
            card.setBackground(cardBg);

            TextView bodyView = new TextView(ctx);
            bodyView.setText(safeBody);
            bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            bodyView.setTextColor(textPrimary);
            bodyView.setLineSpacing(dp(3), 1f);
            bodyView.setTextIsSelectable(true);
            card.addView(bodyView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            scroll.addView(card);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sLp.bottomMargin = dp(14);
            root.addView(scroll, sLp);

            LinearLayout btnRow = new LinearLayout(ctx);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.END);

            builder.setCustomView(root);
            BottomSheet sheet = builder.create();

            if (!TextUtils.isEmpty(copyPayload) && meta.hasPermission(LotusPluginModels.PERM_CLIPBOARD)) {
                TextView copyBtn = makeSheetButton(ctx, LocaleController.getString(R.string.Copy),
                        ColorUtils.setAlphaComponent(accent, 34), accent);
                copyBtn.setOnClickListener(v -> {
                    AndroidUtilities.addToClipboard(copyPayload);
                    sheet.dismiss();
                    BulletinFactory.of(frag).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show();
                });
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
                cLp.rightMargin = dp(10);
                btnRow.addView(copyBtn, cLp);
            }

            TextView okBtn = makeSheetButton(ctx, LocaleController.getString(R.string.OK), accent, Color.WHITE);
            okBtn.setOnClickListener(v -> sheet.dismiss());
            LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
            btnRow.addView(okBtn, okLp);

            root.addView(btnRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            frag.showDialog(sheet);
        });
    }

    private static TextView makeSheetButton(Context ctx, String text, int bgColor, int textColor) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        btn.setTypeface(AndroidUtilities.bold());
        btn.setGravity(Gravity.CENTER);
        btn.setTextColor(textColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(14));
        bg.setColor(bgColor);
        btn.setBackground(bg);
        btn.setClickable(true);
        return btn;
    }

    // --- Messaging ---

    public void sendMessage(double dialogIdNum, String text) {
        sendMessageEx(dialogIdNum, text, false);
    }

    public String getDeviceInfo() {
        requirePermission(LotusPluginModels.PERM_DEVICE_INFO);
        Context ctx = ApplicationLoader.applicationContext;
        android.app.ActivityManager.MemoryInfo mem = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager)ctx.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(mem);
        android.os.StatFs disk = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
        android.content.Intent battery = ctx.registerReceiver(null,
                new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        int level = battery == null ? -1 : battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? 0 : battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 0);
        int status = battery == null ? -1 : battery.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
        try {
            return new JSONObject().put("manufacturer", android.os.Build.MANUFACTURER)
                    .put("model", android.os.Build.MODEL).put("androidVersion", android.os.Build.VERSION.RELEASE)
                    .put("kernel", System.getProperty("os.version", ""))
                    .put("abi", android.os.Build.SUPPORTED_ABIS.length == 0 ? "" : android.os.Build.SUPPORTED_ABIS[0])
                    .put("ramUsedMb", (mem.totalMem - mem.availMem) >> 20).put("ramTotalMb", mem.totalMem >> 20)
                    .put("storageFreeGb", disk.getAvailableBytes() / 1073741824.0)
                    .put("storageTotalGb", disk.getTotalBytes() / 1073741824.0)
                    .put("batteryLevel", scale > 0 && level >= 0 ? Math.round(100f * level / scale) : -1)
                    .put("isCharging", status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == android.os.BatteryManager.BATTERY_STATUS_FULL)
                    .put("uptimeSec", android.os.SystemClock.elapsedRealtime() / 1000).toString();
        } catch (org.json.JSONException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public String getNetworkInfo() {
        requirePermission(LotusPluginModels.PERM_NETWORK_INFO);
        int account = UserConfig.selectedAccount;
        ConnectionsManager cm = ConnectionsManager.getInstance(account);
        try {
            return new JSONObject().put("online", ApplicationLoader.isNetworkOnline())
                    .put("networkType", ApplicationLoader.getCurrentNetworkType())
                    .put("dcId", cm.getCurrentDatacenterId()).put("state", cm.getConnectionState())
                    .put("pingMs", ConnectionsManager.native_getCurrentPingTime(account)).toString();
        } catch (org.json.JSONException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static JSONObject options(String json) {
        try {
            return new JSONObject(json);
        } catch (org.json.JSONException ex) {
            throw new IllegalArgumentException("Expected a message options object", ex);
        }
    }

    private interface MessageAction {
        void run(MessageObject message);
    }

    private void withMessage(int account, long did, int id, MessageAction action) {
        if (did == 0 || id <= 0 || org.telegram.messenger.DialogObject.isEncryptedDialog(did)) {
            throw new IllegalArgumentException("Expected a cloud chat and positive message ID");
        }
        // getMessage waits on storageQueue, so never call it on that queue or on the UI thread.
        Utilities.globalQueue.postRunnable(() -> {
            TLRPC.Message raw = MessagesStorage.getInstance(account).getMessage(did, id);
            AndroidUtilities.runOnUIThread(() -> {
                if (!record.enabled || !record.loaded || account != UserConfig.selectedAccount) return;
                if (raw == null || raw.id != id || MessageObject.getDialogId(raw) != did) {
                    record.addLog("ERROR", "Message unavailable in local storage: " + id);
                    return;
                }
                try {
                    action.run(new MessageObject(account, raw, false, false));
                } catch (RuntimeException error) {
                    record.addLog("ERROR", error.toString());
                }
            });
        });
    }

    public void sendMessageEx(double dialogIdNum, String text, boolean silent) {
        sendMessageEx(dialogIdNum, text, silent, "{}");
    }

    public void sendMessageEx(double dialogIdNum, String text, boolean silent, String json) {
        requirePermission(LotusPluginModels.PERM_SEND_MESSAGES);
        JSONObject opts = options(json);
        LotusMessageFormat body = new LotusMessageFormat(text, opts);
        if (body.text.isEmpty() || body.text.length() > 4096) throw new IllegalArgumentException("Expected 1–4096 characters");
        int reply = opts.optInt("replyToMsgId");
        int account = UserConfig.selectedAccount;
        AndroidUtilities.runOnUIThread(() -> {
            if (account != UserConfig.selectedAccount || !record.enabled) return;
            BaseFragment fragment = LaunchActivity.getSafeLastFragment();
            long did = dialogIdNum != 0 ? (long)dialogIdNum :
                    fragment instanceof ChatActivity && fragment.getCurrentAccount() == account ? ((ChatActivity)fragment).getDialogId() : 0;
            if (did == 0) return;
            MessageAction send = target -> engine.runBypassingOutgoingHooks(() -> {
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                        body.text, did, target, null, null, true, body.entities, null, null, !silent, 0, 0, null, false);
                SendMessagesHelper.getInstance(account).sendMessage(params);
            });
            if (reply > 0) {
                if (org.telegram.messenger.DialogObject.isEncryptedDialog(did)) {
                    record.addLog("ERROR", "Reply by ID requires a cloud chat");
                    return;
                }
                withMessage(account, did, reply, send);
            } else send.run(null);
        });
    }

    public void editMessage(long did, int id, String text, String json) {
        requirePermission(LotusPluginModels.PERM_MANAGE_MESSAGES);
        int account = UserConfig.selectedAccount;
        LotusMessageFormat body = new LotusMessageFormat(text, options(json));
        if (body.text.isEmpty() || body.text.length() > 4096) throw new IllegalArgumentException("Invalid edit length");
        withMessage(account, did, id, msg -> {
            TLRPC.Chat chat = did < 0 ? MessagesController.getInstance(account).getChat(-did) : null;
            if (!msg.isOutOwner() || !MessageObject.canEditMessage(account, msg.messageOwner, chat, false))
                throw new IllegalArgumentException("Cannot edit this message");
            SendMessagesHelper.getInstance(account).editMessage(msg, body.text, true,
                    LaunchActivity.getSafeLastFragment(), body.entities, 0, 0);
        });
    }

    public void deleteMessage(long did, int id, boolean revoke) {
        requirePermission(LotusPluginModels.PERM_MANAGE_MESSAGES);
        int account = UserConfig.selectedAccount;
        withMessage(account, did, id, msg -> {
            MessagesController controller = MessagesController.getInstance(account);
            if (!msg.isOutOwner() || !msg.canDeleteMessage(false, did < 0 ? controller.getChat(-did) : null))
                throw new IllegalArgumentException("Cannot delete this message");
            controller.deleteMessages(new java.util.ArrayList<>(java.util.Collections.singletonList(id)),
                    null, null, did, 0, revoke, 0);
        });
    }

    public void forwardMessage(long from, int id, long to, boolean copyMedia) {
        requirePermission(LotusPluginModels.PERM_READ_MESSAGES);
        requirePermission(LotusPluginModels.PERM_SEND_MESSAGES);
        if (to == 0 || org.telegram.messenger.DialogObject.isEncryptedDialog(to))
            throw new IllegalArgumentException("Expected a cloud destination");
        int account = UserConfig.selectedAccount;
        withMessage(account, from, id, msg -> {
            MessagesController controller = MessagesController.getInstance(account);
            if (!msg.canForwardMessage() || msg.isSecretMedia() || controller.isPeerNoForwards(from) ||
                    (from < 0 ? controller.getChat(-from) == null : controller.getUser(from) == null))
                throw new IllegalArgumentException("Forwarding not available");
            if (copyMedia && !(msg.messageOwner.media instanceof TLRPC.TL_messageMediaPhoto ||
                    msg.messageOwner.media instanceof TLRPC.TL_messageMediaDocument))
                throw new IllegalArgumentException("Expected photo, file or sticker");
            engine.runBypassingOutgoingHooks(() -> SendMessagesHelper.getInstance(account).sendMessage(
                    new java.util.ArrayList<>(java.util.Collections.singletonList(msg)), to, copyMedia, false, true, 0, 0L));
        });
    }

    // --- Timers & Inter-Plugin Event Bus (API v2) ---

    public int scheduleTimer(String callbackId, double delayMs, boolean repeat) {
        return engine.schedulePluginTimer(record.meta.id, callbackId, (long) delayMs, repeat);
    }

    public void cancelTimer(int timerId) {
        engine.cancelPluginTimer(record.meta.id, timerId);
    }

    public void subscribeEvent(String eventName, String callbackId) {
        engine.subscribePluginEvent(record.meta.id, eventName, callbackId);
    }

    public void unsubscribeEvent(String eventName) {
        engine.unsubscribePluginEvent(record.meta.id, eventName);
    }

    public void emitEvent(String eventName, @Nullable String payloadJson) {
        engine.emitPluginEvent(record.meta.id, eventName, payloadJson != null ? payloadJson : "null");
    }

    // --- Network (Async, Sandboxed, Permission-Gated) ---

    public void httpGetAsync(String urlStr, @Nullable String headersJson, @NonNull String callbackMethodName) {
        httpRequestAsync("GET", urlStr, headersJson, null, callbackMethodName);
    }

    public void httpRequestAsync(
            @Nullable String methodRaw,
            String urlStr,
            @Nullable String headersJson,
            @Nullable String requestBody,
            @NonNull String callbackMethodOrId
    ) {
        requirePermission(LotusPluginModels.PERM_NETWORK);
        if (TextUtils.isEmpty(urlStr) || TextUtils.isEmpty(callbackMethodOrId)) {
            return;
        }
        final String trimmedUrl = urlStr.trim();
        if (!trimmedUrl.startsWith("https://") && !trimmedUrl.startsWith("http://")) {
            throw new SecurityException("Only http:// and https:// URLs are permitted");
        }
        String m = TextUtils.isEmpty(methodRaw) ? "GET" : methodRaw.trim().toUpperCase(Locale.US);
        if (!m.equals("GET") && !m.equals("POST") && !m.equals("PUT") && !m.equals("PATCH") && !m.equals("DELETE")) {
            m = "GET";
        }
        final String method = m;
        Utilities.globalQueue.postRunnable(() -> {
            HttpURLConnection conn = null;
            int statusCode = 0;
            String responseBody = "";
            String errorMsg = "";
            try {
                URL url = new URL(trimmedUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod(method);
                conn.setConnectTimeout(HTTP_TIMEOUT_MS);
                conn.setReadTimeout(HTTP_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "LotusGram/" + BuildVars.BUILD_VERSION_STRING + " LotusPlugin/" + record.meta.id);
                boolean hasContentType = false;
                if (!TextUtils.isEmpty(headersJson)) {
                    JSONObject hdrs = new JSONObject(headersJson);
                    Iterator<String> it = hdrs.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        String v = hdrs.optString(k, null);
                        if (!TextUtils.isEmpty(k) && v != null) {
                            if ("content-type".equalsIgnoreCase(k)) {
                                hasContentType = true;
                            }
                            conn.setRequestProperty(k, v);
                        }
                    }
                }
                if (requestBody != null && (method.equals("POST") || method.equals("PUT") || method.equals("PATCH") || method.equals("DELETE"))) {
                    if (!hasContentType) {
                        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                    }
                    conn.setDoOutput(true);
                    byte[] payload = requestBody.getBytes(StandardCharsets.UTF_8);
                    conn.setFixedLengthStreamingMode(payload.length);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(payload);
                        os.flush();
                    }
                }
                statusCode = conn.getResponseCode();
                InputStream stream = statusCode >= 400 ? conn.getErrorStream() : conn.getInputStream();
                if (stream != null) {
                    try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                        byte[] buf = new byte[4096];
                        int n;
                        int total = 0;
                        while ((n = in.read(buf)) != -1) {
                            int toWrite = Math.min(n, MAX_HTTP_BYTES - total);
                            if (toWrite > 0) {
                                out.write(buf, 0, toWrite);
                                total += toWrite;
                            }
                            if (total >= MAX_HTTP_BYTES) {
                                break;
                            }
                        }
                        responseBody = new String(out.toByteArray(), StandardCharsets.UTF_8);
                    }
                }
            } catch (Throwable t) {
                errorMsg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                FileLog.e("LotusPluginSdk.httpRequestAsync[" + record.meta.id + "]", t);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
            engine.invokeAsyncCallback(record.meta.id, callbackMethodOrId, statusCode, responseBody, errorMsg);
        });
    }

    // --- Utilities ---

    public String getAppInfoJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("name", "LotusGram");
            obj.put("version", BuildVars.BUILD_VERSION_STRING);
            obj.put("apiVersion", LotusPluginModels.CURRENT_API_VERSION);
            obj.put("lang", LocaleController.getInstance().getCurrentLocale().getLanguage());
            return obj.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    public String formatDate(double unixSeconds) {
        try {
            long ms = ((long) unixSeconds) * 1000L;
            SimpleDateFormat sdf = new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault());
            return sdf.format(new Date(ms));
        } catch (Throwable t) {
            return String.valueOf((long) unixSeconds);
        }
    }

    public String urlEncode(String s) {
        if (s == null) return "";
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable t) {
            return s;
        }
    }

    public String base64Encode(String s) {
        if (s == null) return "";
        return Base64.encodeToString(s.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    public String base64Decode(String s) {
        if (s == null) return "";
        try {
            return new String(Base64.decode(s, Base64.DEFAULT), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    public String sha256(String s) {
        return hashHex("SHA-256", s);
    }

    public String md5(String s) {
        return hashHex("MD5", s);
    }

    public String uuid() {
        return UUID.randomUUID().toString();
    }

    private static String hashHex(String algo, @Nullable String input) {
        if (input == null) input = "";
        try {
            MessageDigest md = MessageDigest.getInstance(algo);
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
