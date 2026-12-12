package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.widget.LinearLayout;

import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.StoryEntry;
import org.telegram.utils.settings.SharedSettings;

/** Local samples only. All bubble, reply, time and check layouts belong to ChatMessageCell. */
public final class LotusChatPreview extends LinearLayout implements Theme.Colorable {
    private final int account;
    private final Theme.ResourcesProvider colors;
    private final boolean deleted;
    private final Bitmap sticker;
    private final long self;
    private int boundWidth;
    private boolean dirty = true;

    public LotusChatPreview(Context context, int account, Theme.ResourcesProvider colors, boolean deleted) {
        super(context);
        this.account = account;
        this.colors = colors;
        this.deleted = deleted;
        self = UserConfig.getInstance(account).getClientUserId();
        sticker = deleted ? null : BitmapFactory.decodeResource(getResources(), R.drawable.lotus_sticker_preview);
        setOrientation(VERTICAL);
        setPadding(0, dp(10), 0, dp(10));
        setWillNotDraw(false);
        setClipToOutline(true);
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(android.view.View view, android.graphics.Outline outline) {
                outline.setRoundRect(dp(4), dp(3), getWidth() - dp(4), getHeight() - dp(3), dp(18));
            }
        });
        for (int n = 0; n < (deleted ? 1 : 2); n++) {
            addView(new SampleCell(context, account, colors), LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
    }

    @Override public void updateColors() {
        refresh();
    }

    public void refresh() {
        dirty = true;
        requestLayout();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        Drawable wallpaper = Theme.getCachedWallpaperNonBlocking();
        if (wallpaper != null) StoryEntry.drawBackgroundDrawable(canvas, wallpaper, getWidth(), getHeight());
        else canvas.drawColor(Theme.getColor(Theme.key_windowBackgroundGray, colors));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        return false;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        if (width > 0 && (width != boundWidth || dirty)) {
            boundWidth = width;
            dirty = false;
            TLRPC.User user = UserConfig.getInstance(account).getCurrentUser();
            int date = (int) (System.currentTimeMillis() / 1000) - 120;
            // The question appears only inside the sticker's reply header.
            MessageObject previous = null;
            for (int n = 0; n < (deleted ? 1 : 3); n++) {
                boolean incoming = n != 1;
                TLRPC.TL_message msg = new TLRPC.TL_message();
                msg.id = n + 1;
                msg.date = date + n * 60;
                msg.dialog_id = -1;
                msg.from_id = new TLRPC.TL_peerUser();
                msg.from_id.user_id = self;
                msg.peer_id = new TLRPC.TL_peerChat();
                msg.peer_id.chat_id = 1;
                msg.out = !incoming;
                msg.unread = false;
                msg.flags = incoming ? 257 : 259;
                if (previous != null) {
                    msg.flags |= 8;
                    msg.reply_to = new TLRPC.TL_messageReplyHeader();
                    msg.reply_to.flags |= 16;
                    msg.reply_to.reply_to_msg_id = previous.getId();
                }
                msg.media = new TLRPC.TL_messageMediaEmpty();
                msg.message = getString(deleted ? R.string.LotusDeletedPreviewSample :
                        n == 0 ? R.string.LotusPreviewQuestion : R.string.LotusPreviewAnswer);
                if (n == 1) {
                    msg.message = "";
                    msg.flags |= 512;
                    msg.media = new TLRPC.TL_messageMediaDocument();
                    TLRPC.TL_document doc = new TLRPC.TL_document();
                    doc.mime_type = "image/webp";
                    TLRPC.TL_documentAttributeSticker attr = new TLRPC.TL_documentAttributeSticker();
                    attr.alt = "";
                    attr.stickerset = new TLRPC.TL_inputStickerSetEmpty();
                    doc.attributes.add(attr);
                    TLRPC.TL_documentAttributeImageSize size = new TLRPC.TL_documentAttributeImageSize();
                    size.w = size.h = 512;
                    doc.attributes.add(size);
                    msg.media.document = doc;
                }
                MessageObject sample = new MessageObject(account, msg, true, false);
                sample.eventId = 1;
                sample.forceAvatar = deleted;
                sample.forceUpdate = true;
                if (deleted) {
                    if (user != null) sample.customName = UserObject.getUserName(user);
                } else {
                    sample.replyMessageObject = previous;
                    sample.customReplyName = previous == null ? null : previous.customName;
                    sample.customName = incoming ? "awo" : "Fraykiee";
                    previous = sample;
                    if (n == 0) continue;
                }
                SampleCell cell = (SampleCell) getChildAt(deleted ? 0 : n - 1);
                sample.resetLayout();
                cell.setMessageObject(sample, null, false, false, false);
                if (deleted && user != null && cell.getAvatarImage() != null) {
                    AvatarDrawable avatar = new AvatarDrawable();
                    avatar.setInfo(account, user);
                    cell.getAvatarImage().setForUserOrChat(user, avatar);
                }
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    private final class SampleCell extends ChatMessageCell {
        SampleCell(Context context, int account, Theme.ResourcesProvider provider) {
            super(context, account, false, null, provider);
            isChat = LotusChatPreview.this.deleted;
            setFullyDraw(true);
            setDelegate(new ChatMessageCellDelegate() {
                @Override public boolean canPerformActions() { return false; }
            });
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            // The cell can rebind its media when the message layout changes.
            Bitmap local = LotusChatPreview.this.sticker;
            if (local != null && getMessageObject() != null && getMessageObject().isSticker()
                    && getPhotoImage().getBitmap() != local) {
                getPhotoImage().setImageBitmap(local);
            }
        }

        @Override protected Bitmap getLocalReplyThumbnail(MessageObject message) {
            return message.replyMessageObject != null && message.replyMessageObject.isSticker()
                    ? LotusChatPreview.this.sticker : null;
        }

        @Override public int getParentWidth() {
            return boundWidth > 0 ? boundWidth : super.getParentWidth();
        }

        @Override protected boolean isLotusDeletedMessage() {
            return deleted;
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            ImageReceiver avatar = getAvatarImage();
            if (deleted && avatar != null && getMessageObject() != null && !getMessageObject().isOutOwner()) {
                int side = dp(36);
                avatar.setImageCoords(dp(8), getHeight() - side - dp(4), side, side);
                avatar.setRoundRadius(Math.round(side * Math.min(28, SharedSettings.avatarCorners.get()) / 56f));
                avatar.draw(canvas);
            }
            super.dispatchDraw(canvas);
        }
    }
}
