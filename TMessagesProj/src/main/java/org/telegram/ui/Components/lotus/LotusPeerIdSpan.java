package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Color;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.URLSpanNoUnderline;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LotusPeerIdSpan extends URLSpanNoUnderline {
    // Plain numbers must occupy the message. In prose require an explicit ID label.
    private static final Pattern ID = Pattern.compile(
            "(?i)(?:^\\s*(-?[1-9][0-9]{6,9}|-100[1-9][0-9]{6,9})\\s*$|\\bid[ \\t]*(?:[:#=][ \\t]*)?(-?[1-9][0-9]{0,12})(?![\\w-]))");
    private final String number;

    private LotusPeerIdSpan(String number) {
        super("tg://user?id=" + number);
        this.number = number;
    }

    public static boolean apply(Spannable text) {
        if (text.length() == 0) return false;
        Matcher match = ID.matcher(text);
        boolean added = false;
        while (match.find()) {
            int group = match.start(1) >= 0 ? 1 : 2;
            int start = match.start(group), end = match.end(group);
            if (text.getSpans(start, end, ClickableSpan.class).length != 0) continue;
            text.setSpan(new LotusPeerIdSpan(match.group(group)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            added = true;
        }
        return added;
    }

    public void show(BaseFragment fragment, boolean allowCopy) {
        Context context = fragment.getParentActivity();
        if (context == null) return;
        Theme.ResourcesProvider colors = fragment.getResourceProvider();
        int accent = LotusSettingsUI.resolveAccent(colors);
        int primary = Theme.getColor(Theme.key_dialogTextBlack, colors);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(18), dp(14), dp(18), dp(18));
        BackupImageView avatar = new BackupImageView(context);
        avatar.setRoundRadius(dp(38));
        avatar.setImageResource(R.drawable.msg_contacts);
        content.addView(avatar, LayoutHelper.createLinear(76, 76));
        TextView name = new TextView(context);
        name.setGravity(Gravity.CENTER);
        name.setTextColor(primary);
        name.setTextSize(19);
        name.setTypeface(AndroidUtilities.bold());
        name.setText(getString(R.string.Loading));
        content.addView(name, LayoutHelper.createLinear(-1, -2, 0, 12, 0, 4));
        TextView id = new TextView(context);
        id.setText("ID  " + number);
        id.setTextColor(Theme.getColor(Theme.key_dialogTextGray3, colors));
        id.setTextSize(15);
        content.addView(id, LayoutHelper.createLinear(-2, -2, 0, 0, 0, 16));
        BottomSheet sheet = new BottomSheet.Builder(context, false, colors).setCustomView(content).create();
        TextView open = button(context, getString(R.string.StatisticOpenProfile), accent, Color.WHITE);
        open.setVisibility(android.view.View.GONE);
        content.addView(open, LayoutHelper.createLinear(-1, 50));
        if (allowCopy) {
            TextView copy = button(context, getString(R.string.Copy), ColorUtils.setAlphaComponent(accent, 38), primary);
            copy.setOnClickListener(v -> {
                if (AndroidUtilities.addToClipboard(number)) {
                    sheet.dismiss();
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.copy, getString(R.string.LotusIdCopied)).show();
                }
            });
            id.setOnClickListener(v -> copy.performClick());
            content.addView(copy, LayoutHelper.createLinear(-1, 48, 0, 8, 0, 0));
        }
        fragment.showDialog(sheet);
        boolean channel = number.startsWith("-100") && number.length() > 10;
        boolean isChat = number.startsWith("-");
        long peer = Long.parseLong(number.substring(channel ? 4 : isChat ? 1 : 0));
        MessagesController controller = fragment.getMessagesController();
        MessagesStorage storage = fragment.getMessagesStorage();
        class Resolver {
            void bind(TLRPC.User user, TLRPC.Chat chat) {
                if (!sheet.isShowing() || fragment.getParentActivity() == null) return;
                if (user instanceof TLRPC.TL_userEmpty || (user != null && user.deleted)
                        || (chat != null && channel != ChatObject.isChannel(chat))
                        || (user == null && chat == null)) {
                    name.setText(getString(R.string.LotusPeerUnavailable));
                    return;
                }
                AvatarDrawable placeholder = new AvatarDrawable();
                if (user != null) placeholder.setInfo(fragment.getCurrentAccount(), user);
                else placeholder.setInfo(fragment.getCurrentAccount(), chat);
                avatar.setForUserOrChat(user != null ? user : chat, placeholder);
                name.setText(DialogObject.getDialogTitle(user != null ? user : chat));
                open.setVisibility(android.view.View.VISIBLE);
                android.view.View.OnClickListener go = v -> {
                    sheet.dismiss();
                    controller.openChatOrProfileWith(user, chat, fragment, 0, false);
                };
                open.setOnClickListener(go);
                avatar.setOnClickListener(go);
                name.setOnClickListener(go);
                avatar.setScaleX(.84f);
                avatar.setScaleY(.84f);
                avatar.animate().scaleX(1).scaleY(1).setDuration(320)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.3f)).start();
            }

            void lookup() {
                storage.getStorageQueue().postRunnable(() -> {
                    TLRPC.User user = isChat ? null : storage.getUser(peer);
                    TLRPC.Chat chat = isChat ? storage.getChat(peer) : null;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (!sheet.isShowing() || fragment.getParentActivity() == null) return;
                        if (isChat || user != null) {
                            if (user != null) controller.putUser(user, true);
                            if (chat != null) controller.putChat(chat, true);
                            bind(user, chat);
                            return;
                        }
                        TLRPC.TL_users_getUsers request = new TLRPC.TL_users_getUsers();
                        TLRPC.TL_inputUser input = new TLRPC.TL_inputUser();
                        input.user_id = peer;
                        request.id.add(input);
                        int token = fragment.getConnectionsManager().sendRequest(request, (result, error) ->
                                AndroidUtilities.runOnUIThread(() -> {
                                    if (!sheet.isShowing()) return;
                                    if (result instanceof Vector) {
                                        for (Object item : ((Vector) result).objects) {
                                            if (item instanceof TLRPC.User && ((TLRPC.User) item).id == peer
                                                    && !(item instanceof TLRPC.TL_userEmpty)) {
                                                controller.putUser((TLRPC.User) item, false);
                                                bind((TLRPC.User) item, null);
                                                return;
                                            }
                                        }
                                    }
                                    bind(null, null);
                                }));
                        fragment.getConnectionsManager().bindRequestToGuid(token, fragment.getClassGuid());
                    });
                });
            }
        }
        Resolver resolver = new Resolver();
        TLRPC.User user = isChat ? null : controller.getUser(peer);
        TLRPC.Chat chat = isChat ? controller.getChat(peer) : null;
        if (user != null || chat != null) resolver.bind(user, chat);
        else resolver.lookup();
    }

    private static TextView button(Context context, String label, int fill, int color) {
        TextView button = new TextView(context);
        button.setGravity(Gravity.CENTER);
        button.setText(label);
        button.setTypeface(AndroidUtilities.bold());
        button.setTextColor(color);
        button.setTextSize(15);
        button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(25), fill,
                ColorUtils.blendARGB(fill, Color.BLACK, .12f)));
        ScaleStateListAnimator.apply(button, .04f, 1.4f);
        return button;
    }
}
