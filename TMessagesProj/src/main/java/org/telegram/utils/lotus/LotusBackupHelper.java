package org.telegram.utils.lotus;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Exports and imports LotusGram preferences (lotus_settings, ghost, filters) as portable JSON.
 */
public final class LotusBackupHelper {

    private static final String[] PREF_FILES = {
            "lotus_settings",
            "lotus_ghost_config",
            "lotus_filters_config",
            "lotus_spy_config"
    };

    private LotusBackupHelper() {
    }

    public static String exportSettingsToJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("format", "lotusgram_backup_v1");
            root.put("exportedAt", System.currentTimeMillis());
            JSONObject prefsRoot = new JSONObject();
            for (String prefName : PREF_FILES) {
                SharedPreferences sp = ApplicationLoader.applicationContext.getSharedPreferences(prefName, Activity.MODE_PRIVATE);
                Map<String, ?> all = sp.getAll();
                if (all == null || all.isEmpty()) continue;
                JSONObject fileObj = new JSONObject();
                for (Map.Entry<String, ?> entry : all.entrySet()) {
                    Object v = entry.getValue();
                    if (v == null) continue;
                    JSONObject item = new JSONObject();
                    if (v instanceof Boolean) {
                        item.put("t", "b");
                        item.put("v", v);
                    } else if (v instanceof Integer) {
                        item.put("t", "i");
                        item.put("v", v);
                    } else if (v instanceof Long) {
                        item.put("t", "l");
                        item.put("v", v);
                    } else if (v instanceof Float) {
                        item.put("t", "f");
                        item.put("v", ((Float) v).doubleValue());
                    } else if (v instanceof String) {
                        item.put("t", "s");
                        item.put("v", v);
                    } else if (v instanceof Set) {
                        item.put("t", "ss");
                        JSONArray arr = new JSONArray();
                        for (Object s : (Set<?>) v) {
                            if (s != null) arr.put(String.valueOf(s));
                        }
                        item.put("v", arr);
                    } else {
                        continue;
                    }
                    fileObj.put(entry.getKey(), item);
                }
                prefsRoot.put(prefName, fileObj);
            }
            root.put("prefs", prefsRoot);
            return root.toString(2);
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    public static void exportAndShare(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) return;
        Context ctx = fragment.getParentActivity();
        String json = exportSettingsToJson();
        if (TextUtils.isEmpty(json)) {
            BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.LotusBackupError)).show();
            return;
        }
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
            File outDir = new File(ctx.getExternalCacheDir() != null ? ctx.getExternalCacheDir() : ctx.getCacheDir(), "lotus_backup");
            if (!outDir.exists()) {
                outDir.mkdirs();
            }
            File outFile = new File(outDir, "lotusgram_backup_" + stamp + ".json");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(json.getBytes(StandardCharsets.UTF_8));
            }
            AndroidUtilities.addToClipboard(json);
            Uri uri = FileProvider.getUriForFile(ctx, ApplicationLoader.getApplicationId() + ".provider", outFile);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/json");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(Intent.createChooser(share, LocaleController.getString(R.string.LotusExportSettings)));
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, LocaleController.getString(R.string.LotusBackupExported)).show();
        } catch (Throwable e) {
            FileLog.e(e);
            AndroidUtilities.addToClipboard(json);
            BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.LotusBackupCopied)).show();
        }
    }

    public static boolean importSettingsFromJson(String json) {
        if (TextUtils.isEmpty(json)) return false;
        try {
            JSONObject root = new JSONObject(json.trim());
            if (!"lotusgram_backup_v1".equals(root.optString("format"))) {
                return false;
            }
            JSONObject prefsRoot = root.optJSONObject("prefs");
            if (prefsRoot == null) return false;
            Iterator<String> fileKeys = prefsRoot.keys();
            while (fileKeys.hasNext()) {
                String prefName = fileKeys.next();
                if (!isAllowedPrefFile(prefName)) continue;
                JSONObject fileObj = prefsRoot.optJSONObject(prefName);
                if (fileObj == null) continue;
                SharedPreferences sp = ApplicationLoader.applicationContext.getSharedPreferences(prefName, Activity.MODE_PRIVATE);
                SharedPreferences.Editor ed = sp.edit();
                Iterator<String> keys = fileObj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    JSONObject item = fileObj.optJSONObject(k);
                    if (item == null) continue;
                    String type = item.optString("t");
                    if ("b".equals(type)) {
                        ed.putBoolean(k, item.optBoolean("v"));
                    } else if ("i".equals(type)) {
                        ed.putInt(k, item.optInt("v"));
                    } else if ("l".equals(type)) {
                        ed.putLong(k, item.optLong("v"));
                    } else if ("f".equals(type)) {
                        ed.putFloat(k, (float) item.optDouble("v"));
                    } else if ("s".equals(type)) {
                        ed.putString(k, item.optString("v"));
                    } else if ("ss".equals(type)) {
                        JSONArray arr = item.optJSONArray("v");
                        Set<String> set = new HashSet<>();
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                set.add(arr.optString(i));
                            }
                        }
                        ed.putStringSet(k, set);
                    }
                }
                ed.apply();
            }
            org.telegram.utils.settings.SharedSettings.resetCachedBubbleRadius();
            if (SpyController.hasInstance()) {
                SpyController.getInstance().reloadSettingsFromPrefs();
            }
            if (GhostController.hasInstance()) {
                GhostController.getInstance().reloadSettingsFromPrefs();
            }
            if (FilterController.hasInstance()) {
                FilterController.getInstance().reloadSettingsFromPrefs();
            }
            AndroidUtilities.runOnUIThread(() -> {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusGhostUpdated);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusFiltersUpdated);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.lotusMessagesMarkedDeleted);
            });
            return true;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    private static boolean isAllowedPrefFile(String name) {
        for (String allowed : PREF_FILES) {
            if (allowed.equals(name)) return true;
        }
        return false;
    }
}
