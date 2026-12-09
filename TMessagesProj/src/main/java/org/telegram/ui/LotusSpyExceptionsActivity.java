package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.SpyController;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Dialog exceptions picker for Spy Mode.
 */
public class LotusSpyExceptionsActivity extends UniversalFragment {

    private static final int ID_SEARCH = 2;
    private static final int ID_CLEAR_ALL = 1;
    private static final int ID_DIALOG_OFFSET = 100;

    private final List<Long> displayedDialogIds = new ArrayList<>();
    private String searchQuery = "";

    @Override
    protected boolean useSimpleActionBar() {
        return false;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawingMode(RecyclerListView.SectionsDrawingMode.FULL_BACKGROUND);
        listView.setSectionsDrawBackground(true);

        ActionBarMenu menu = actionBar.createMenu();
        ActionBarMenuItem searchItem = menu.addItem(ID_SEARCH, R.drawable.outline_header_search)
                .setIsSearchField(true)
                .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    @Override
                    public void onSearchCollapse() {
                        searchQuery = "";
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                        }
                    }

                    @Override
                    public void onTextChanged(EditText editText) {
                        searchQuery = editText != null && editText.getText() != null
                                ? editText.getText().toString().trim().toLowerCase(Locale.ROOT)
                                : "";
                        if (listView != null && listView.adapter != null) {
                            listView.adapter.update(true);
                        }
                    }
                });
        searchItem.setSearchFieldHint(getString(R.string.Search));
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.LotusSpyExceptions);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        SpyController spy = SpyController.getInstance();
        List<Long> excluded = spy.getExcludedDialogs();
        Set<Long> seen = new HashSet<>();
        displayedDialogIds.clear();

        boolean hasQuery = !TextUtils.isEmpty(searchQuery);

        if (!excluded.isEmpty()) {
            ArrayList<Long> matchingExcluded = new ArrayList<>();
            for (Long did : excluded) {
                if (did == null || !seen.add(did)) continue;
                if (!hasQuery || matchesQuery(did, searchQuery)) {
                    matchingExcluded.add(did);
                }
            }
            if (!matchingExcluded.isEmpty()) {
                items.add(UItem.asHeader(getString(R.string.LotusSpyExceptionsExcluded)));
                for (Long did : matchingExcluded) {
                    int id = ID_DIALOG_OFFSET + displayedDialogIds.size();
                    displayedDialogIds.add(did);
                    items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(id, resolveDialogTitle(did), true, false));
                }
                if (!hasQuery) {
                    items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                            ID_CLEAR_ALL, R.drawable.msg_delete, 0,
                            getString(R.string.LotusSpyExceptionsClearAll), null, null).red());
                }
            }
        }

        items.add(UItem.asHeader(getString(R.string.LotusSpyExceptionsAllDialogs)));
        ArrayList<TLRPC.Dialog> dialogs = MessagesController.getInstance(currentAccount).getAllDialogs();
        int added = 0;
        int limit = hasQuery ? 250 : 80;
        for (int i = 0; i < dialogs.size() && added < limit; i++) {
            TLRPC.Dialog d = dialogs.get(i);
            if (d == null || d.id == 0 || !seen.add(d.id)) {
                continue;
            }
            if (hasQuery && !matchesQuery(d.id, searchQuery)) {
                continue;
            }
            int id = ID_DIALOG_OFFSET + displayedDialogIds.size();
            displayedDialogIds.add(d.id);
            items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(id, resolveDialogTitle(d.id), false, false));
            added++;
        }
        items.add(UItem.asShadow(getString(R.string.LotusSpyExceptionsInfo)));
    }

    private boolean matchesQuery(long dialogId, String q) {
        if (TextUtils.isEmpty(q)) {
            return true;
        }
        String title = resolveDialogTitle(dialogId);
        if (title != null && title.toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        if (String.valueOf(dialogId).contains(q) || String.valueOf(Math.abs(dialogId)).contains(q)) {
            return true;
        }
        MessagesController mc = MessagesController.getInstance(currentAccount);
        if (DialogObject.isUserDialog(dialogId)) {
            TLRPC.User user = mc.getUser(dialogId);
            if (user != null && !TextUtils.isEmpty(user.username)
                    && user.username.toLowerCase(Locale.ROOT).contains(q)) {
                return true;
            }
        } else {
            TLRPC.Chat chat = mc.getChat(-dialogId);
            if (chat != null && !TextUtils.isEmpty(chat.username)
                    && chat.username.toLowerCase(Locale.ROOT).contains(q)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        SpyController spy = SpyController.getInstance();
        if (item.id == ID_CLEAR_ALL) {
            for (Long did : spy.getExcludedDialogs()) {
                spy.setDialogExcluded(did, false);
            }
            listView.adapter.update(true);
            return;
        }
        int idx = item.id - ID_DIALOG_OFFSET;
        if (idx >= 0 && idx < displayedDialogIds.size()) {
            long did = displayedDialogIds.get(idx);
            spy.setDialogExcluded(did, !spy.isDialogExcluded(did));
            listView.adapter.update(true);
        }
    }

    private String resolveDialogTitle(long dialogId) {
        MessagesController mc = MessagesController.getInstance(currentAccount);
        if (DialogObject.isUserDialog(dialogId)) {
            TLRPC.User user = mc.getUser(dialogId);
            return user != null ? UserObject.getUserName(user) : ("User #" + dialogId);
        } else {
            TLRPC.Chat chat = mc.getChat(-dialogId);
            return chat != null ? chat.title : ("Chat #" + (-dialogId));
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
