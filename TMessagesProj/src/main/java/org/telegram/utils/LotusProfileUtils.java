package org.telegram.utils;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Helpers for displaying peer ID, datacenter location, and estimated user creation date.
 */
public final class LotusProfileUtils {

    private static final long[] ID_ANCHORS = {
        2768409L,
        7679610L,
        21552458L,
        57011220L,
        115644278L,
        186049823L,
        244950132L,
        318508190L,
        415800000L,
        518000000L,
        625000000L,
        760000000L,
        895000000L,
        1065000000L,
        1295000000L,
        1610000000L,
        1950000000L,
        5080000000L,
        5480000000L,
        5880000000L,
        6280000000L,
        6880000000L,
        7350000000L,
        7850000000L,
        8200000000L,
        8600000000L,
        8900000000L,
        9150000000L
    };

    private static final long[] TIME_ANCHORS = {
        1383264000L, // Nov 2013
        1388534400L, // Jan 2014
        1404172800L, // Jul 2014
        1420070400L, // Jan 2015
        1435708800L, // Jul 2015
        1451606400L, // Jan 2016
        1467331200L, // Jul 2016
        1483228800L, // Jan 2017
        1498867200L, // Jul 2017
        1514764800L, // Jan 2018
        1530403200L, // Jul 2018
        1546300800L, // Jan 2019
        1561939200L, // Jul 2019
        1577836800L, // Jan 2020
        1593561600L, // Jul 2020
        1609459200L, // Jan 2021
        1625097600L, // Jul 2021
        1640995200L, // Jan 2022
        1656633600L, // Jul 2022
        1672531200L, // Jan 2023
        1688169600L, // Jul 2023
        1704067200L, // Jan 2024
        1719792000L, // Jul 2024
        1735689600L, // Jan 2025
        1751328000L, // Jul 2025
        1767225600L, // Jan 2026
        1782864000L, // Jul 2026
        1793491200L  // Nov 2026
    };

    private LotusProfileUtils() {
    }

    public static String formatPeerId(long userId, TLRPC.Chat chat) {
        if (userId != 0) {
            return String.valueOf(userId);
        }
        if (chat != null) {
            return ChatObject.isChannel(chat) ? ("-100" + chat.id) : ("-" + chat.id);
        }
        return "";
    }

    public static int getUserDatacenterId(int currentAccount, TLRPC.User user, TLRPC.UserFull userInfo) {
        if (user != null) {
            if (user.photo != null) {
                if (user.photo.dc_id != 0) {
                    return user.photo.dc_id;
                }
                if (user.photo.photo_big != null && user.photo.photo_big.dc_id != 0) {
                    return user.photo.photo_big.dc_id;
                }
                if (user.photo.photo_small != null && user.photo.photo_small.dc_id != 0) {
                    return user.photo.photo_small.dc_id;
                }
            }
            if (userInfo != null) {
                if (userInfo.profile_photo != null && userInfo.profile_photo.dc_id != 0) {
                    return userInfo.profile_photo.dc_id;
                }
                if (userInfo.personal_photo != null && userInfo.personal_photo.dc_id != 0) {
                    return userInfo.personal_photo.dc_id;
                }
                if (userInfo.fallback_photo != null && userInfo.fallback_photo.dc_id != 0) {
                    return userInfo.fallback_photo.dc_id;
                }
                if (userInfo.bot_info != null) {
                    if (userInfo.bot_info.description_photo != null && userInfo.bot_info.description_photo.dc_id != 0) {
                        return userInfo.bot_info.description_photo.dc_id;
                    }
                    if (userInfo.bot_info.description_document != null && userInfo.bot_info.description_document.dc_id != 0) {
                        return userInfo.bot_info.description_document.dc_id;
                    }
                }
            }
            if (UserObject.isUserSelf(user)) {
                int currentDc = ConnectionsManager.getInstance(currentAccount).getCurrentDatacenterId();
                if (currentDc > 0) {
                    return currentDc;
                }
            }
        }
        return 0;
    }

    public static int getChatDatacenterId(TLRPC.Chat chat, TLRPC.ChatFull chatInfo) {
        if (chat != null && chat.photo != null) {
            if (chat.photo.dc_id != 0) {
                return chat.photo.dc_id;
            }
            if (chat.photo.photo_big != null && chat.photo.photo_big.dc_id != 0) {
                return chat.photo.photo_big.dc_id;
            }
            if (chat.photo.photo_small != null && chat.photo.photo_small.dc_id != 0) {
                return chat.photo.photo_small.dc_id;
            }
        }
        if (chatInfo != null && chatInfo.chat_photo != null && chatInfo.chat_photo.dc_id != 0) {
            return chatInfo.chat_photo.dc_id;
        }
        return 0;
    }

    public static String getDatacenterLocation(int dcId) {
        switch (dcId) {
            case 1:
            case 3:
                return "Miami, US";
            case 2:
            case 4:
                return "Amsterdam, NL";
            case 5:
                return "Singapore, SG";
            default:
                return null;
        }
    }

    public static String formatDcSubtitle(int dcId, boolean isUser) {
        if (dcId > 0) {
            String location = getDatacenterLocation(dcId);
            return location != null ? ("DC" + dcId + ", " + location) : ("DC" + dcId);
        }
        return getString(R.string.LotusDcUnknown);
    }

    public static String formatApproxRegistrationDate(long userId) {
        if (userId <= 0) {
            return null;
        }
        String formattedFirst = LocaleController.getInstance().getFormatterMonthYear().format(new Date(TIME_ANCHORS[0] * 1000L));
        if (userId <= ID_ANCHORS[0]) {
            return LocaleController.formatString(R.string.LotusRegDateBefore, formattedFirst);
        }
        int last = ID_ANCHORS.length - 1;
        String formattedLast = LocaleController.getInstance().getFormatterMonthYear().format(new Date(TIME_ANCHORS[last] * 1000L));
        if (userId >= ID_ANCHORS[last]) {
            return LocaleController.formatString(R.string.LotusRegDateAfter, formattedLast);
        }
        for (int i = 0; i < last; i++) {
            long idLow = ID_ANCHORS[i];
            long idHigh = ID_ANCHORS[i + 1];
            if (userId >= idLow && userId <= idHigh) {
                double ratio = (double) (userId - idLow) / (double) (idHigh - idLow);
                long estSec = TIME_ANCHORS[i] + Math.round(ratio * (TIME_ANCHORS[i + 1] - TIME_ANCHORS[i]));
                String monthYear = LocaleController.getInstance().getFormatterMonthYear().format(new Date(estSec * 1000L));
                return "~" + monthYear;
            }
        }
        return null;
    }

    public static String formatChatDate(int timestampSec) {
        if (timestampSec <= 0) {
            return null;
        }
        long millis = timestampSec * 1000L;
        Locale locale = LocaleController.getInstance().getCurrentLocale();
        if (locale == null) {
            locale = Locale.getDefault();
        }
        SimpleDateFormat fmt = new SimpleDateFormat("d MMMM yyyy", locale);
        return fmt.format(new Date(millis));
    }
}
