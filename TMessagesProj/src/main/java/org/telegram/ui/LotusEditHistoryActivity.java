package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeDescription;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import org.telegram.utils.lotus.SpyController;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen chat-style Message Edit History viewer for LotusGram.
 * Renders each archived revision and the current message text as native ChatMessageCell bubbles
 * over the active chat wallpaper, without date separators or bottom composer chrome.
 */
public class LotusEditHistoryActivity extends BaseFragment {

    private final MessageObject sourceMessage;
    private final Theme.ResourcesProvider customResourcesProvider;
    private final ArrayList<MessageObject> historyMessages = new ArrayList<>();

    private SizeNotifierFrameLayout contentView;
    private RecyclerListView listView;
    private HistoryAdapter adapter;

    public LotusEditHistoryActivity(MessageObject sourceMessage, Theme.ResourcesProvider resourcesProvider) {
        super();
        this.sourceMessage = sourceMessage;
        this.customResourcesProvider = resourcesProvider;
    }

    @Override
    public Theme.ResourcesProvider getResourceProvider() {
        return customResourcesProvider != null ? customResourcesProvider : super.getResourceProvider();
    }

    @Override
    public boolean onFragmentCreate() {
        if (sourceMessage == null || sourceMessage.messageOwner == null) {
            return false;
        }
        buildHistoryMessages();
        return super.onFragmentCreate();
    }

    private void buildHistoryMessages() {
        historyMessages.clear();
        long dialogId = sourceMessage.getDialogId();
        int msgId = sourceMessage.getId();
        List<SpyController.EditRecord> records = SpyController.getInstance().getEditHistory(currentAccount, dialogId, msgId);

        int syntheticId = -10000;
        String lastAddedText = null;
        if (records != null) {
            for (int i = 0; i < records.size(); i++) {
                SpyController.EditRecord rec = records.get(i);
                if (rec == null || TextUtils.isEmpty(rec.text)) {
                    continue;
                }
                int ts = rec.editedAt > 0 ? rec.editedAt : sourceMessage.messageOwner.date;
                historyMessages.add(createSyntheticMessage(rec.text, ts, syntheticId--, false));
                lastAddedText = rec.text;
            }
        }

        CharSequence currentCharSeq = !TextUtils.isEmpty(sourceMessage.messageOwner.message)
                ? sourceMessage.messageOwner.message
                : sourceMessage.caption;
        String currentText = currentCharSeq != null ? currentCharSeq.toString() : "";
        if (!TextUtils.isEmpty(currentText) && !TextUtils.equals(currentText, lastAddedText)) {
            int currentTs = sourceMessage.messageOwner.edit_date > 0
                    ? sourceMessage.messageOwner.edit_date
                    : sourceMessage.messageOwner.date;
            historyMessages.add(createSyntheticMessage(currentText, currentTs, syntheticId, true));
        }
    }

    private MessageObject createSyntheticMessage(String text, int timestampSec, int syntheticId, boolean isCurrent) {
        TLRPC.TL_message tl = new TLRPC.TL_message();
        tl.id = syntheticId;
        tl.dialog_id = sourceMessage.getDialogId();
        tl.peer_id = sourceMessage.messageOwner.peer_id;
        tl.from_id = sourceMessage.messageOwner.from_id;
        tl.out = sourceMessage.messageOwner.out;
        tl.unread = false;
        tl.date = timestampSec > 0 ? timestampSec : sourceMessage.messageOwner.date;
        tl.message = text != null ? text : "";
        tl.media = new TLRPC.TL_messageMediaEmpty();
        if (isCurrent && sourceMessage.messageOwner.edit_date > 0) {
            tl.edit_date = sourceMessage.messageOwner.edit_date;
            tl.flags |= TLRPC.MESSAGE_FLAG_EDITED;
        }
        MessageObject obj = new MessageObject(currentAccount, tl, false, true);
        obj.forceAvatar = false;
        return obj;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.LotusEditHistoryTitle));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        contentView = new SizeNotifierFrameLayout(context) {
            @Override
            protected boolean isActionBarVisible() {
                return true;
            }
        };
        Drawable wallpaper = Theme.getCachedWallpaper();
        if (wallpaper != null) {
            contentView.setBackgroundImage(wallpaper, Theme.isWallpaperMotion());
        } else {
            contentView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider()));
        }

        listView = new RecyclerListView(context, getResourceProvider());
        listView.setClipToPadding(false);
        listView.setPadding(0, dp(10), 0, dp(14));
        listView.setVerticalScrollBarEnabled(true);
        LinearLayoutManager lm = new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false);
        lm.setStackFromEnd(true);
        listView.setLayoutManager(lm);
        adapter = new HistoryAdapter(context);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> {
            if (position >= 0 && position < historyMessages.size()) {
                MessageObject msg = historyMessages.get(position);
                if (msg != null && msg.messageOwner != null && !TextUtils.isEmpty(msg.messageOwner.message)) {
                    AndroidUtilities.addToClipboard(msg.messageOwner.message);
                    BulletinFactory.of(LotusEditHistoryActivity.this)
                            .createCopyBulletin(LocaleController.getString(R.string.TextCopied))
                            .show();
                }
            }
        });

        contentView.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        fragmentView = contentView;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (contentView != null) {
            contentView.onResume();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (contentView != null) {
            contentView.onPause();
        }
    }

    @Override
    public ArrayList<ThemeDescription> getThemeDescriptions() {
        ArrayList<ThemeDescription> list = new ArrayList<>();
        list.add(new ThemeDescription(actionBar, ThemeDescription.FLAG_BACKGROUND, null, null, null, null, Theme.key_actionBarDefault));
        list.add(new ThemeDescription(actionBar, ThemeDescription.FLAG_AB_ITEMSCOLOR, null, null, null, null, Theme.key_actionBarDefaultIcon));
        list.add(new ThemeDescription(actionBar, ThemeDescription.FLAG_AB_TITLECOLOR, null, null, null, null, Theme.key_actionBarDefaultTitle));
        list.add(new ThemeDescription(actionBar, ThemeDescription.FLAG_AB_SELECTORCOLOR, null, null, null, null, Theme.key_actionBarDefaultSelector));
        list.add(new ThemeDescription(listView, 0, new Class[]{ChatMessageCell.class}, null, null, null, Theme.key_chat_inBubble));
        list.add(new ThemeDescription(listView, 0, new Class[]{ChatMessageCell.class}, null, null, null, Theme.key_chat_outBubble));
        return list;
    }

    private class HistoryAdapter extends RecyclerListView.SelectionAdapter {
        private final Context mContext;

        HistoryAdapter(Context context) {
            this.mContext = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return historyMessages.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ChatMessageCell cell = new ChatMessageCell(mContext, currentAccount, false, null, getResourceProvider());
            cell.setFullyDraw(true);
            cell.setDelegate(new ChatMessageCell.ChatMessageCellDelegate() {
                @Override
                public boolean canPerformActions() {
                    return true;
                }
            });
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ChatMessageCell cell = (ChatMessageCell) holder.itemView;
            MessageObject msg = historyMessages.get(position);
            boolean pinnedTop = position > 0;
            boolean pinnedBottom = position < historyMessages.size() - 1;
            cell.setMessageObject(msg, null, pinnedBottom, pinnedTop, false);
        }
    }
}
