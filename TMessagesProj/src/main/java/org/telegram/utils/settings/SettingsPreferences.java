package org.telegram.utils.settings;

import android.app.Activity;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

import java.util.Map;
import java.util.Set;

final class SettingsPreferences {

    private static final String LOTUS_PREFS_NAME = "lotus_settings";
    private static final String LEGACY_PREFS_NAME = "mainconfig";
    private static final String MIGRATED_KEY = "__lotus_migrated_v1";

    private SettingsPreferences() {
    }

    static SharedPreferences get() {
        return Holder.INSTANCE;
    }

    private static boolean isLotusManagedKey(String key) {
        if (key == null) {
            return false;
        }
        return key.startsWith("lotus_")
                || key.startsWith("round_video_")
                || key.startsWith("audio_recorder_")
                || key.startsWith("header_done_button_")
                || "experimental_settings_allowed".equals(key);
    }

    @SuppressWarnings("unchecked")
    private static void copyEntry(SharedPreferences.Editor editor, String key, Object value) {
        if (value instanceof Boolean) {
            editor.putBoolean(key, (Boolean) value);
        } else if (value instanceof Integer) {
            editor.putInt(key, (Integer) value);
        } else if (value instanceof Long) {
            editor.putLong(key, (Long) value);
        } else if (value instanceof Float) {
            editor.putFloat(key, (Float) value);
        } else if (value instanceof String) {
            editor.putString(key, (String) value);
        } else if (value instanceof Set) {
            editor.putStringSet(key, (Set<String>) value);
        }
    }

    private static SharedPreferences initAndMigrate() {
        SharedPreferences lotusPrefs = ApplicationLoader.applicationContext.getSharedPreferences(
                LOTUS_PREFS_NAME,
                Activity.MODE_PRIVATE
        );
        if (!lotusPrefs.getBoolean(MIGRATED_KEY, false)) {
            try {
                SharedPreferences legacyPrefs = ApplicationLoader.applicationContext.getSharedPreferences(
                        LEGACY_PREFS_NAME,
                        Activity.MODE_PRIVATE
                );
                Map<String, ?> allLegacy = legacyPrefs.getAll();
                SharedPreferences.Editor editor = lotusPrefs.edit();
                if (allLegacy != null) {
                    for (Map.Entry<String, ?> entry : allLegacy.entrySet()) {
                        String key = entry.getKey();
                        if (isLotusManagedKey(key) && !lotusPrefs.contains(key)) {
                            copyEntry(editor, key, entry.getValue());
                        }
                    }
                    // Legacy renamed keys migration so updates preserve prior selections
                    if (!lotusPrefs.contains("lotus_bg_notif_style_v2") && !allLegacy.containsKey("lotus_bg_notif_style_v2")) {
                        Object oldStyle = allLegacy.get("lotus_bg_notif_style");
                        if (oldStyle instanceof String) {
                            editor.putString("lotus_bg_notif_style_v2", (String) oldStyle);
                        }
                    }
                    Object oldDoubleTap = allLegacy.get("lotus_double_tap_action");
                    if (oldDoubleTap instanceof String) {
                        if (!lotusPrefs.contains("lotus_dt_incoming") && !allLegacy.containsKey("lotus_dt_incoming")) {
                            editor.putString("lotus_dt_incoming", (String) oldDoubleTap);
                        }
                        if (!lotusPrefs.contains("lotus_dt_outgoing") && !allLegacy.containsKey("lotus_dt_outgoing")) {
                            editor.putString("lotus_dt_outgoing", (String) oldDoubleTap);
                        }
                    }
                }
                editor.putBoolean(MIGRATED_KEY, true);
                editor.apply();
            } catch (Throwable ignore) {
            }
        }
        return lotusPrefs;
    }

    private static final class Holder {
        private static final SharedPreferences INSTANCE = initAndMigrate();
    }
}
