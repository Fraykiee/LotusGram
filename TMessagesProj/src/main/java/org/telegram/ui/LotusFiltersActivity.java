package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.FilterController;

import java.util.ArrayList;
import java.util.List;

/**
 * Local message Filters & Shadowban management screen.
 */
public class LotusFiltersActivity extends UniversalFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_ENABLE = 1;
    private static final int ID_APPLY_CHATS = 2;
    private static final int ID_HIDE_BLOCKED = 3;
    private static final int ID_ADD_RULE = 4;
    private static final int ID_RULE_BASE = 100;
    private static final int ID_SHADOW_BASE = 1000;

    private List<FilterController.FilterRule> currentRules = new ArrayList<>();
    private List<Long> currentShadowbanned = new ArrayList<>();

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusFiltersUpdated);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusFiltersUpdated);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.lotusFiltersUpdated && listView != null && listView.adapter != null) {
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
        return getString(R.string.LotusFiltersTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        FilterController fc = FilterController.getInstance();
        currentRules = fc.getRules();
        currentShadowbanned = fc.getShadowbannedPeers();

        items.add(UItem.asHeader(getString(R.string.LotusFiltersTitle)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_ENABLE, R.drawable.ic_lotus_filter, 0xFFE66A4E,
                getString(R.string.LotusFiltersEnable),
                getString(R.string.LotusFiltersInfo),
                fc.isFiltersEnabled()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_APPLY_CHATS, 0, 0xFF2FA8E0,
                getString(R.string.LotusFiltersApplyInChats), null,
                fc.isApplyInChats()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_BLOCKED, 0, 0xFF9C5BFF,
                getString(R.string.LotusFiltersHideBlocked), null,
                fc.isHideBlockedMessages()));

        items.add(UItem.asHeader(getString(R.string.LotusFiltersRulesSection)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_ADD_RULE, R.drawable.ic_lotus_filter, 0xFFE66A4E,
                getString(R.string.LotusFiltersAddRule),
                getString(R.string.LotusFiltersRuleHint),
                null));
        for (int i = 0; i < currentRules.size(); i++) {
            FilterController.FilterRule r = currentRules.get(i);
            StringBuilder flags = new StringBuilder();
            if (r.regex) flags.append("RegEx");
            if (r.wholeWord) {
                if (flags.length() > 0) flags.append(" · ");
                flags.append(getString(R.string.LotusFilterWholeWord));
            }
            if (r.caseSensitive) {
                if (flags.length() > 0) flags.append(" · ");
                flags.append(getString(R.string.LotusFilterCaseSensitive));
            }
            items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                    ID_RULE_BASE + i, 0, 0xFFE66A4E,
                    r.query, flags.length() > 0 ? flags.toString() : null, r.enabled));
        }

        items.add(UItem.asHeader(getString(R.string.LotusShadowbanSection)));
        if (currentShadowbanned.isEmpty()) {
            items.add(UItem.asShadow(getString(R.string.LotusShadowbanEmpty)));
        } else {
            for (int i = 0; i < currentShadowbanned.size(); i++) {
                long peerId = currentShadowbanned.get(i);
                items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                        ID_SHADOW_BASE + i, R.drawable.msg_delete, 0xFFE66A4E,
                        resolvePeerName(peerId), getString(R.string.LotusShadowbanTapToRemove), null));
            }
            items.add(UItem.asShadow(getString(R.string.LotusShadowbanInfo)));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        FilterController fc = FilterController.getInstance();
        if (item.id == ID_ENABLE) {
            fc.setFiltersEnabled(!fc.isFiltersEnabled());
        } else if (item.id == ID_APPLY_CHATS) {
            fc.setApplyInChats(!fc.isApplyInChats());
        } else if (item.id == ID_HIDE_BLOCKED) {
            fc.setHideBlockedMessages(!fc.isHideBlockedMessages());
        } else if (item.id == ID_ADD_RULE) {
            showRuleDialog(null);
            return;
        } else if (item.id >= ID_RULE_BASE && item.id < ID_SHADOW_BASE) {
            int idx = item.id - ID_RULE_BASE;
            if (idx >= 0 && idx < currentRules.size()) {
                FilterController.FilterRule r = currentRules.get(idx);
                fc.setRuleEnabled(r.id, !r.enabled);
            }
        } else if (item.id >= ID_SHADOW_BASE) {
            int idx = item.id - ID_SHADOW_BASE;
            if (idx >= 0 && idx < currentShadowbanned.size()) {
                fc.setShadowbanned(currentShadowbanned.get(idx), false);
            }
        } else {
            return;
        }
        listView.adapter.update(true);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item.id >= ID_RULE_BASE && item.id < ID_SHADOW_BASE) {
            int idx = item.id - ID_RULE_BASE;
            if (idx >= 0 && idx < currentRules.size() && getParentActivity() != null) {
                FilterController.FilterRule r = currentRules.get(idx);
                AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
                builder.setTitle(r.query);
                builder.setItems(new CharSequence[]{
                        getString(R.string.Edit),
                        getString(R.string.Delete)
                }, (d, which) -> {
                    if (which == 0) {
                        showRuleDialog(r);
                    } else {
                        FilterController.getInstance().removeRule(r.id);
                        listView.adapter.update(true);
                    }
                });
                showDialog(builder.create());
                return true;
            }
        }
        return false;
    }

    private void showRuleDialog(FilterController.FilterRule existing) {
        if (getParentActivity() == null) {
            return;
        }
        Context ctx = getParentActivity();
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(8), dp(20), dp(4));

        EditTextBoldCursor editText = new EditTextBoldCursor(ctx);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setHint(getString(R.string.LotusFilterQueryHint));
        editText.setSingleLine(true);
        if (existing != null) {
            editText.setText(existing.query);
            editText.setSelection(editText.length());
        }
        ThemeBind.textColor(editText, Theme.key_dialogTextBlack, getResourceProvider());
        ThemeBind.hintTextColor(editText, Theme.key_dialogTextHint, getResourceProvider());
        container.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final boolean[] isRegex = {existing != null && existing.regex};
        final boolean[] isCase = {existing != null && existing.caseSensitive};
        final boolean[] isWord = {existing != null && existing.wholeWord};

        CheckBoxCell regexCheck = new CheckBoxCell(ctx, 1, getResourceProvider());
        regexCheck.setText("RegEx", "", isRegex[0], true);
        regexCheck.setOnClickListener(v -> {
            isRegex[0] = !isRegex[0];
            regexCheck.setChecked(isRegex[0], true);
        });
        container.addView(regexCheck, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        CheckBoxCell wordCheck = new CheckBoxCell(ctx, 1, getResourceProvider());
        wordCheck.setText(getString(R.string.LotusFilterWholeWord), "", isWord[0], true);
        wordCheck.setOnClickListener(v -> {
            isWord[0] = !isWord[0];
            wordCheck.setChecked(isWord[0], true);
        });
        container.addView(wordCheck, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        CheckBoxCell caseCheck = new CheckBoxCell(ctx, 1, getResourceProvider());
        caseCheck.setText(getString(R.string.LotusFilterCaseSensitive), "", isCase[0], false);
        caseCheck.setOnClickListener(v -> {
            isCase[0] = !isCase[0];
            caseCheck.setChecked(isCase[0], true);
        });
        container.addView(caseCheck, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        AlertDialog.Builder builder = new AlertDialog.Builder(ctx, getResourceProvider());
        builder.setTitle(existing == null ? getString(R.string.LotusFiltersAddRule) : getString(R.string.Edit));
        builder.setView(container);
        builder.setPositiveButton(getString(R.string.Save), (d, w) -> {
            String q = editText.getText() == null ? "" : editText.getText().toString().trim();
            if (TextUtils.isEmpty(q)) {
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusFilterEmptyError)).show();
                return;
            }
            FilterController.FilterRule rule = new FilterController.FilterRule(
                    existing != null ? existing.id : null,
                    q,
                    isRegex[0],
                    isCase[0],
                    isWord[0],
                    existing == null || existing.enabled
            );
            FilterController.getInstance().addOrUpdateRule(rule);
            listView.adapter.update(true);
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
        AndroidUtilities.runOnUIThread(() -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        }, 120);
    }

    private String resolvePeerName(long peerId) {
        MessagesController mc = MessagesController.getInstance(currentAccount);
        if (DialogObject.isUserDialog(peerId)) {
            TLRPC.User u = mc.getUser(peerId);
            return u != null ? UserObject.getUserName(u) : ("ID " + peerId);
        } else {
            TLRPC.Chat c = mc.getChat(-peerId);
            return c != null ? c.title : ("ID " + peerId);
        }
    }
}
