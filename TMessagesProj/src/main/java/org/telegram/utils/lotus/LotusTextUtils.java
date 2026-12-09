package org.telegram.utils.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.utils.settings.SharedSettings;

/**
 * Shared text, title, and avatar corner helpers for LotusGram customizations.
 */
public final class LotusTextUtils {

    private static int cachedDialogAvatarCorners = Integer.MIN_VALUE;
    private static float cachedDialogAvatarDensity = -1f;
    private static int cachedDialogAvatarRadiusPx;

    private LotusTextUtils() {
    }

    /**
     * Removes excessive Unicode combining diacritical marks (Zalgo text) while preserving
     * legitimate single/double combining accents (e.g. Cyrillic й/ё, Latin accents).
     */
    public static String filterZalgo(String text) {
        if (TextUtils.isEmpty(text) || !SharedSettings.filterZalgo.get()) {
            return text;
        }
        int len = text.length();
        boolean foundRun = false;
        int run = 0;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x0300) {
                int type = Character.getType(c);
                if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.COMBINING_SPACING_MARK) {
                    run++;
                    if (run >= 3) {
                        foundRun = true;
                        break;
                    }
                    continue;
                }
            }
            run = 0;
        }
        if (!foundRun) {
            return text;
        }
        StringBuilder sb = new StringBuilder(len);
        run = 0;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= 0x0300) {
                int type = Character.getType(c);
                if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.COMBINING_SPACING_MARK) {
                    run++;
                    if (run <= 1) {
                        sb.append(c);
                    }
                    continue;
                }
            }
            run = 0;
            sb.append(c);
        }
        return sb.toString();
    }

    public static String resolveDialogsTitle(int currentAccount) {
        SharedSettings.TitleTextMode mode = SharedSettings.titleTextMode.get();
        if (mode == SharedSettings.TitleTextMode.CUSTOM) {
            String custom = SharedSettings.customTitleText.get();
            if (!TextUtils.isEmpty(custom) && !TextUtils.isEmpty(custom.trim())) {
                return custom.trim();
            }
        } else if (mode == SharedSettings.TitleTextMode.NAME) {
            TLRPC.User self = UserConfig.getInstance(currentAccount).getCurrentUser();
            if (self != null) {
                String name = UserObject.getFirstName(self);
                if (!TextUtils.isEmpty(name)) {
                    return name;
                }
            }
        } else if (mode == SharedSettings.TitleTextMode.USERNAME) {
            TLRPC.User self = UserConfig.getInstance(currentAccount).getCurrentUser();
            if (self != null) {
                String uname = UserObject.getPublicUsername(self);
                if (!TextUtils.isEmpty(uname)) {
                    return "@" + uname;
                }
            }
        }
        return LocaleController.getString(R.string.LotusBrandName);
    }

    /**
     * Converts SharedSettings.avatarCorners (0..28) into a pixel radius scaled for any avatar diameter.
     */
    public static int getAvatarRadiusPx(int diameterPx) {
        int val = Math.max(0, Math.min(28, SharedSettings.avatarCorners.get()));
        if (val >= 28) {
            return Math.max(1, diameterPx / 2);
        }
        if (val <= 0) {
            return 0;
        }
        float ratio = val / 28f;
        return Math.round((diameterPx * 0.5f) * ratio);
    }

    public static int getDialogAvatarRadiusPx() {
        int val = SharedSettings.avatarCorners.get();
        float density = AndroidUtilities.density;
        if (val == cachedDialogAvatarCorners && density == cachedDialogAvatarDensity) {
            return cachedDialogAvatarRadiusPx;
        }
        int px = getAvatarRadiusPx(dp(56));
        cachedDialogAvatarCorners = val;
        cachedDialogAvatarDensity = density;
        cachedDialogAvatarRadiusPx = px;
        return px;
    }
}
