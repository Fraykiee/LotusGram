package org.telegram.ui.Components.lotus;

import android.text.Spannable;
import android.text.Spanned;
import android.text.style.ClickableSpan;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.ui.ActionBar.BaseFragment;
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

    public String getNumber() {
        return number;
    }

    public void resolve(BaseFragment fragment, org.telegram.messenger.Utilities.Callback<org.telegram.tgnet.TLObject> callback) {
        boolean channel = number.startsWith("-100") && number.length() > 10;
        boolean isChat = number.startsWith("-");
        long peer = Long.parseLong(number.substring(channel ? 4 : isChat ? 1 : 0));
        MessagesController controller = fragment.getMessagesController();
        MessagesStorage storage = fragment.getMessagesStorage();
        class Resolver {
            void bind(TLRPC.User user, TLRPC.Chat chat) {
                if (fragment.getParentActivity() == null) return;
                if (user instanceof TLRPC.TL_userEmpty || (user != null && user.deleted)
                        || (chat != null && channel != ChatObject.isChannel(chat))
                        || (user == null && chat == null)) {
                    callback.run(null);
                    return;
                }
                callback.run(user != null ? user : chat);
            }

            void lookup() {
                storage.getStorageQueue().postRunnable(() -> {
                    TLRPC.User user = isChat ? null : storage.getUser(peer);
                    TLRPC.Chat chat = isChat ? storage.getChat(peer) : null;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (fragment.getParentActivity() == null) return;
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
                                    if (fragment.getParentActivity() == null) return;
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
}
