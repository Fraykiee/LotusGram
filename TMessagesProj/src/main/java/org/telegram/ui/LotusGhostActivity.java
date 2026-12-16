package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.GhostController;

import java.util.ArrayList;

/**
 * Ghost Mode settings screen for LotusGram with global/per-account configuration,
 * expandable 5/5 core card with long-press locking, read-on-actions, delayed send,
 * and inline silent-send segmented selector.
 */
public class LotusGhostActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int MENU_SCOPE = 100;

    private static final int ID_ACCOUNT_CUSTOM = 1;
    private static final int ID_GHOST_MASTER = 2;
    private static final int ID_OPT_BASE = 10;
    private static final int ID_READ_ON_ACTIONS = 20;
    private static final int ID_SCHEDULED_SEND = 21;
    private static final int ID_SILENT_MODE = 22;
    private static final int ID_SUGGEST_STORIES = 23;

    private int selectedScope = GhostController.SCOPE_GLOBAL;
    private boolean ghostExpanded = true;
    private SimpleActionBarMenuItem scopeItem;

    @Override
    public boolean onFragmentCreate() {
        selectedScope = GhostController.getInstance().resolveEffectiveScope(currentAccount);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusGhostUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusGhostUpdated);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.lotusGhostUpdated && listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawingMode(RecyclerListView.SectionsDrawingMode.FULL_BACKGROUND);
        listView.setSectionsDrawBackground(true);

        if (simpleActionBar != null) {
            scopeItem = simpleActionBar.createMenu().addItem(MENU_SCOPE, R.drawable.msg_groups);
            simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
                @Override
                public void onItemClick(int id) {
                    if (id == -1) {
                        finishFragment();
                    } else if (id == MENU_SCOPE) {
                        showScopePicker();
                    }
                }
            });
            updateSubtitle();
        }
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
        return getString(R.string.LotusGhostTitle);
    }

    private void updateSubtitle() {
        if (simpleActionBar == null) {
            return;
        }
        if (selectedScope == GhostController.SCOPE_GLOBAL) {
            simpleActionBar.setSubtitle(getString(R.string.LotusGhostScopeGlobal));
        } else {
            TLRPC.User user = UserConfig.getInstance(selectedScope).getCurrentUser();
            simpleActionBar.setSubtitle(user != null ? UserObject.getUserName(user) : ("Account " + (selectedScope + 1)));
        }
    }

    private void showScopePicker() {
        if (scopeItem == null) {
            return;
        }
        ItemOptions options = ItemOptions.makeOptions(this, scopeItem);
        options.add(R.drawable.msg_groups, getString(R.string.LotusGhostScopeGlobal), getString(R.string.LotusGhostScopeGlobalInfo), () -> {
            selectedScope = GhostController.SCOPE_GLOBAL;
            updateSubtitle();
            if (listView != null && listView.adapter != null) {
                listView.adapter.update(true);
            }
        });
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) {
                continue;
            }
            final int account = a;
            TLRPC.User user = UserConfig.getInstance(a).getCurrentUser();
            String name = user != null ? UserObject.getUserName(user) : ("Account " + (a + 1));
            options.add(R.drawable.ic_lotus_ghost, name, GhostController.getInstance().isAccountCustom(account)
                    ? getString(R.string.LotusGhostCustomActive)
                    : getString(R.string.LotusGhostInherited), () -> {
                selectedScope = account;
                updateSubtitle();
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
            });
        }
        options.show();
    }

    private int getEffectiveWriteScope() {
        return selectedScope == GhostController.SCOPE_GLOBAL ? GhostController.SCOPE_GLOBAL : selectedScope;
    }

    private int getEffectiveReadScope() {
        return selectedScope == GhostController.SCOPE_GLOBAL
                ? GhostController.SCOPE_GLOBAL
                : GhostController.getInstance().resolveEffectiveScope(selectedScope);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        GhostController gc = GhostController.getInstance();
        int readScope = getEffectiveReadScope();

        if (selectedScope != GhostController.SCOPE_GLOBAL) {
            boolean custom = gc.isAccountCustom(selectedScope);
            items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                    ID_ACCOUNT_CUSTOM, R.drawable.msg_groups, 0xFF9C5BFF,
                    getString(R.string.LotusGhostUseCustomAccount),
                    getString(R.string.LotusGhostUseCustomAccountInfo),
                    custom));
        }

        items.add(UItem.asHeader(getString(R.string.LotusGhostTitle)));

        int activeCount = gc.getActiveCount(readScope);
        items.add(LotusSettingsUI.LotusGhostMasterCell.Factory.of(
                ID_GHOST_MASTER,
                getString(R.string.LotusGhostTitle),
                activeCount + "/5",
                gc.isGhostMasterEnabled(readScope),
                ghostExpanded,
                v -> {
                    ghostExpanded = !ghostExpanded;
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }));

        if (ghostExpanded) {
            GhostController.Option[] options = GhostController.Option.values();
            for (int i = 0; i < options.length; i++) {
                GhostController.Option opt = options[i];
                boolean enabled = gc.getOptionRaw(readScope, opt);
                boolean locked = gc.isOptionLocked(readScope, opt);
                items.add(LotusSettingsUI.LotusSubOptionCell.Factory.of(
                        ID_OPT_BASE + i, getOptionTitle(opt), enabled, locked));
            }
        }
        items.add(UItem.asShadow(getString(R.string.LotusGhostLockHint)));

        items.add(UItem.asHeader(getString(R.string.LotusGhostBehaviorSection)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_READ_ON_ACTIONS, 0, 0xFF2FA8E0,
                getString(R.string.LotusGhostReadOnActions),
                getString(R.string.LotusGhostReadOnActionsInfo),
                gc.getReadOnActions(readScope)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SCHEDULED_SEND, 0, 0xFF5D7DF5,
                getString(R.string.LotusGhostUseScheduled),
                getString(R.string.LotusGhostUseScheduledInfo),
                gc.getUseScheduledSend(readScope)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SUGGEST_STORIES, 0, 0,
                getString(R.string.LotusGhostSuggestStories),
                getString(R.string.LotusGhostSuggestStoriesInfo),
                gc.getSuggestGhostForStories(readScope)));

        String[] silentLabels = {
                getString(R.string.LotusGhostSilentNever),
                getString(R.string.LotusGhostSilentAlways),
                getString(R.string.LotusGhostSilentGroups)
        };
        GhostController.SilentMode silentCurrent = gc.getSendSilentMode(readScope);
        int silentIdx = silentCurrent == GhostController.SilentMode.ALWAYS ? 1
                : (silentCurrent == GhostController.SilentMode.GROUPS_ONLY ? 2 : 0);
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_SILENT_MODE,
                getString(R.string.LotusGhostSendSilent),
                getString(R.string.LotusGhostSendSilentInfo),
                silentLabels,
                silentIdx,
                idx -> {
                    ensureWritableScope();
                    GhostController.SilentMode[] modes = {
                            GhostController.SilentMode.NEVER,
                            GhostController.SilentMode.ALWAYS,
                            GhostController.SilentMode.GROUPS_ONLY
                    };
                    gc.setSendSilentMode(getEffectiveWriteScope(), modes[idx]);
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }));
    }

    private void ensureWritableScope() {
        if (selectedScope != GhostController.SCOPE_GLOBAL && !GhostController.getInstance().isAccountCustom(selectedScope)) {
            GhostController.getInstance().setAccountCustom(selectedScope, true);
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        GhostController gc = GhostController.getInstance();
        int scope = getEffectiveWriteScope();

        if (item.id == ID_ACCOUNT_CUSTOM && selectedScope != GhostController.SCOPE_GLOBAL) {
            gc.setAccountCustom(selectedScope, !gc.isAccountCustom(selectedScope));
            listView.adapter.update(true);
            return;
        }
        if (item.id == ID_GHOST_MASTER) {
            boolean tappedSwitch = view instanceof LotusSettingsUI.LotusGhostMasterCell
                    && ((LotusSettingsUI.LotusGhostMasterCell) view).isTouchOnSwitch(x);
            if (!tappedSwitch) {
                ghostExpanded = !ghostExpanded;
                listView.adapter.update(true);
                return;
            }
            ensureWritableScope();
            boolean enable = !gc.isGhostMasterEnabled(scope);
            gc.setGhostMasterEnabled(scope, enable);
            listView.adapter.update(true);
            return;
        }
        GhostController.Option[] options = GhostController.Option.values();
        if (item.id >= ID_OPT_BASE && item.id < ID_OPT_BASE + options.length) {
            ensureWritableScope();
            gc.toggleOption(scope, options[item.id - ID_OPT_BASE]);
            listView.adapter.update(true);
            return;
        }
        switch (item.id) {
            case ID_READ_ON_ACTIONS:
                ensureWritableScope();
                gc.setReadOnActions(scope, !gc.getReadOnActions(scope));
                break;
            case ID_SCHEDULED_SEND:
                ensureWritableScope();
                gc.setUseScheduledSend(scope, !gc.getUseScheduledSend(scope));
                break;
            case ID_SUGGEST_STORIES:
                ensureWritableScope();
                gc.setSuggestGhostForStories(scope, !gc.getSuggestGhostForStories(scope));
                break;
            default:
                return;
        }
        listView.adapter.update(true);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        GhostController.Option[] options = GhostController.Option.values();
        if (item.id >= ID_OPT_BASE && item.id < ID_OPT_BASE + options.length) {
            ensureWritableScope();
            GhostController.Option opt = options[item.id - ID_OPT_BASE];
            boolean locked = GhostController.getInstance().toggleOptionLocked(getEffectiveWriteScope(), opt);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info,
                    getString(locked ? R.string.LotusGhostOptionLocked : R.string.LotusGhostOptionUnlocked)).show();
            listView.adapter.update(true);
            return true;
        }
        return false;
    }

    private String getOptionTitle(GhostController.Option opt) {
        switch (opt) {
            case DONT_READ_MESSAGES:
                return getString(R.string.LotusGhostDontReadMessages);
            case DONT_READ_STORIES:
                return getString(R.string.LotusGhostDontReadStories);
            case DONT_SEND_ONLINE:
                return getString(R.string.LotusGhostDontSendOnline);
            case DONT_SEND_TYPING:
                return getString(R.string.LotusGhostDontSendTyping);
            case AUTO_OFFLINE:
                return getString(R.string.LotusGhostAutoOffline);
            default:
                return opt.name();
        }
    }
}
