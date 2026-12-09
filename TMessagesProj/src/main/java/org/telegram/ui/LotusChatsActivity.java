package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;

/**
 * Chats & Gestures preferences screen (live gesture preview, separate incoming/outgoing double-tap,
 * swipe action, channel post width, greeting sticker, scroll keyboard hide, call confirm, formatting, HD).
 */
public class LotusChatsActivity extends UniversalFragment {

    private static final int ID_DOUBLE_TAP_IN = 1;
    private static final int ID_DOUBLE_TAP_OUT = 2;
    private static final int ID_SWIPE_ACTION = 3;
    private static final int ID_WIDE_CHANNEL_POSTS = 4;
    private static final int ID_HIDE_GREETING_STICKER = 5;
    private static final int ID_CHANNEL_BOTTOM_BTN = 6;
    private static final int ID_HIDE_KB_SCROLL = 7;
    private static final int ID_CONFIRM_CALLS = 8;
    private static final int ID_ROUND_NUMBERS = 9;
    private static final int ID_FORMAT_TIME_WITH_SECONDS = 10;
    private static final int ID_AUTO_SEND_HD = 11;
    private static final int ID_UNLIMITED_RECENT_STICKERS = 12;
    private static final int ID_REPLACE_EDITED_ICON = 13;
    private static final int ID_HIDE_SHARE_BTN = 14;
    private static final int ID_COMMA_AFTER_MENTION = 15;
    private static final int ID_HIDE_SEND_AS = 16;
    private static final int ID_DOUBLE_TAP_SEEK = 17;
    private static final int ID_UNMUTE_VOLUME = 18;

    private static final int[] SEEK_SECONDS = { 5, 10, 15, 30 };
    private static final String[] SEEK_LABELS = { "5s", "10s", "15s", "30s" };

    private GesturePreviewView gesturePreviewView;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        gesturePreviewView = new GesturePreviewView(context, isOutgoing -> showDoubleTapPicker(isOutgoing));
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
        return getString(R.string.LotusChatsAndGestures);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.LotusGesturesTitle)));
        if (gesturePreviewView != null) {
            items.add(UItem.asCustom(gesturePreviewView, 132));
        }
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_DOUBLE_TAP_IN, 0, 0xFF2FA8E0,
                getString(R.string.LotusDoubleTapIncoming), null,
                getDoubleTapLabel(SharedSettings.doubleTapIncomingAction.get())));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_DOUBLE_TAP_OUT, 0, 0,
                getString(R.string.LotusDoubleTapOutgoing), null,
                getDoubleTapLabel(SharedSettings.doubleTapOutgoingAction.get())));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_SWIPE_ACTION, 0, 0xFF9C5BFF,
                getString(R.string.LotusSwipeAction),
                getString(R.string.LotusGesturesInfo),
                getSwipeLabel(SharedSettings.swipeMessageAction.get())));

        items.add(UItem.asHeader(getString(R.string.LotusChatSettings)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_WIDE_CHANNEL_POSTS, 0, 0xFF5D7DF5,
                getString(R.string.LotusWideChannelPosts), null,
                SharedSettings.wideChannelPosts.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_GREETING_STICKER, 0, 0xFFE66A4E,
                getString(R.string.LotusHideGreetingSticker), null,
                SharedSettings.hideGreetingSticker.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_KB_SCROLL, 0, 0xFF2FA8E0,
                getString(R.string.LotusHideKeyboardOnScroll),
                getString(R.string.LotusHideKeyboardOnScrollInfo),
                SharedSettings.hideKeyboardOnScroll.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_CONFIRM_CALLS, 0, 0xFF2EB88B,
                getString(R.string.LotusConfirmCalls),
                getString(R.string.LotusConfirmCallsInfo),
                SharedSettings.confirmCalls.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_UNLIMITED_RECENT_STICKERS, 0, 0,
                getString(R.string.LotusUnlimitedRecentStickers), null,
                SharedSettings.unlimitedRecentStickers.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_REPLACE_EDITED_ICON, 0, 0xFF9C5BFF,
                getString(R.string.LotusReplaceEditedWithIcon), null,
                SharedSettings.replaceEditedWithIcon.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_SHARE_BTN, 0, 0xFF5D7DF5,
                getString(R.string.LotusHideShareButton), null,
                SharedSettings.hideShareButton.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_COMMA_AFTER_MENTION, 0, 0xFF2FA8E0,
                getString(R.string.LotusCommaAfterMention), null,
                SharedSettings.commaAfterMention.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_SEND_AS, 0, 0xFFF2A93B,
                getString(R.string.LotusHideSendAsButton), null,
                SharedSettings.hideSendAsButton.get()));

        String[] bottomLabels = {
                getString(R.string.LotusChannelBottomDefault),
                getString(R.string.LotusChannelBottomDiscuss),
                getString(R.string.LotusChannelBottomHide)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_CHANNEL_BOTTOM_BTN,
                getString(R.string.LotusChannelBottomButton),
                getString(R.string.LotusChannelSettingsInfo),
                bottomLabels,
                SharedSettings.channelBottomButton.get().ordinal(),
                idx -> {
                    SharedSettings.ChannelBottomButton[] vals = SharedSettings.ChannelBottomButton.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.channelBottomButton.set(vals[idx]);
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                    }
                }));

        items.add(UItem.asHeader(getString(R.string.LotusFormattingAndMedia)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_ROUND_NUMBERS, 0, 0xFF5D7DF5,
                getString(R.string.LotusRoundNumbers),
                getString(R.string.LotusRoundNumbersInfo),
                SharedSettings.roundNumbers.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_FORMAT_TIME_WITH_SECONDS, 0, 0xFF9C5BFF,
                getString(R.string.LotusFormatTimeWithSeconds),
                getString(R.string.LotusFormatTimeWithSecondsInfo),
                SharedSettings.formatTimeWithSeconds.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_AUTO_SEND_HD, 0, 0xFF2EB88B,
                getString(R.string.LotusAutoSendHd),
                getString(R.string.LotusAutoSendHdInfo),
                SharedSettings.autoSendHighQuality.get()));

        items.add(UItem.asHeader(getString(R.string.LotusVideoSection)));
        int seekIdx = 1;
        int curSeek = SharedSettings.doubleTapSeekDuration.get();
        for (int i = 0; i < SEEK_SECONDS.length; i++) {
            if (SEEK_SECONDS[i] == curSeek) {
                seekIdx = i;
                break;
            }
        }
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_DOUBLE_TAP_SEEK,
                getString(R.string.LotusDoubleTapSeek),
                null,
                SEEK_LABELS,
                seekIdx,
                idx -> {
                    if (idx >= 0 && idx < SEEK_SECONDS.length) {
                        SharedSettings.doubleTapSeekDuration.set(SEEK_SECONDS[idx]);
                    }
                }));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_UNMUTE_VOLUME, 0, 0xFF5D7DF5,
                getString(R.string.LotusUnmuteWithVolume), null,
                SharedSettings.unmuteVideoWithVolume.get()));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ID_DOUBLE_TAP_IN:
                showDoubleTapPicker(false);
                return;
            case ID_DOUBLE_TAP_OUT:
                showDoubleTapPicker(true);
                return;
            case ID_SWIPE_ACTION:
                showSwipeActionPicker();
                return;
            case ID_WIDE_CHANNEL_POSTS:
                SharedSettings.wideChannelPosts.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_GREETING_STICKER:
                SharedSettings.hideGreetingSticker.toggle();
                break;
            case ID_HIDE_KB_SCROLL:
                SharedSettings.hideKeyboardOnScroll.toggle();
                break;
            case ID_CONFIRM_CALLS:
                SharedSettings.confirmCalls.toggle();
                break;
            case ID_ROUND_NUMBERS:
                SharedSettings.roundNumbers.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_FORMAT_TIME_WITH_SECONDS:
                SharedSettings.formatTimeWithSeconds.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_AUTO_SEND_HD:
                SharedSettings.toggleAutoSendHighQuality();
                break;
            case ID_UNLIMITED_RECENT_STICKERS:
                SharedSettings.unlimitedRecentStickers.toggle();
                break;
            case ID_REPLACE_EDITED_ICON:
                SharedSettings.replaceEditedWithIcon.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_SHARE_BTN:
                SharedSettings.hideShareButton.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_COMMA_AFTER_MENTION:
                SharedSettings.commaAfterMention.toggle();
                break;
            case ID_HIDE_SEND_AS:
                SharedSettings.hideSendAsButton.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_UNMUTE_VOLUME:
                SharedSettings.unmuteVideoWithVolume.toggle();
                break;
            default:
                return;
        }
        listView.adapter.update(true);
    }

    private void showDoubleTapPicker(boolean outgoing) {
        final SharedSettings.DoubleTapAction[] values = SharedSettings.DoubleTapAction.values();
        CharSequence[] labels = new CharSequence[values.length];
        int currentIndex = 0;
        SharedSettings.DoubleTapAction current = outgoing
                ? SharedSettings.doubleTapOutgoingAction.get()
                : SharedSettings.doubleTapIncomingAction.get();
        for (int i = 0; i < values.length; i++) {
            labels[i] = getDoubleTapLabel(values[i]);
            if (values[i] == current) {
                currentIndex = i;
            }
        }
        LotusSettingsActivity.showRadioChoiceDialog(
                this,
                getString(outgoing ? R.string.LotusDoubleTapOutgoing : R.string.LotusDoubleTapIncoming),
                labels,
                currentIndex,
                index -> {
                    if (outgoing) {
                        SharedSettings.doubleTapOutgoingAction.set(values[index]);
                    } else {
                        SharedSettings.doubleTapIncomingAction.set(values[index]);
                    }
                    if (gesturePreviewView != null) {
                        gesturePreviewView.invalidate();
                    }
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }
        );
    }

    private void showSwipeActionPicker() {
        final SharedSettings.SwipeMessageAction[] values = SharedSettings.SwipeMessageAction.values();
        CharSequence[] labels = new CharSequence[values.length];
        int currentIndex = 0;
        SharedSettings.SwipeMessageAction current = SharedSettings.swipeMessageAction.get();
        for (int i = 0; i < values.length; i++) {
            labels[i] = getSwipeLabel(values[i]);
            if (values[i] == current) {
                currentIndex = i;
            }
        }
        LotusSettingsActivity.showRadioChoiceDialog(
                this,
                getString(R.string.LotusSwipeAction),
                labels,
                currentIndex,
                index -> {
                    SharedSettings.swipeMessageAction.set(values[index]);
                    if (gesturePreviewView != null) {
                        gesturePreviewView.invalidate();
                    }
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                }
        );
    }

    private static String getDoubleTapLabel(SharedSettings.DoubleTapAction action) {
        if (action == SharedSettings.DoubleTapAction.REPLY) {
            return getString(R.string.LotusDoubleTapReply);
        } else if (action == SharedSettings.DoubleTapAction.COPY) {
            return getString(R.string.LotusDoubleTapCopy);
        } else if (action == SharedSettings.DoubleTapAction.FORWARD) {
            return getString(R.string.LotusDoubleTapForward);
        } else if (action == SharedSettings.DoubleTapAction.EDIT) {
            return getString(R.string.LotusDoubleTapEdit);
        } else if (action == SharedSettings.DoubleTapAction.DELETE) {
            return getString(R.string.LotusQuickMenuDelete);
        } else if (action == SharedSettings.DoubleTapAction.NONE) {
            return getString(R.string.LotusDoubleTapNone);
        }
        return getString(R.string.LotusDoubleTapReaction);
    }

    private static String getSwipeLabel(SharedSettings.SwipeMessageAction action) {
        if (action == SharedSettings.SwipeMessageAction.FORWARD) {
            return getString(R.string.LotusDoubleTapForward);
        } else if (action == SharedSettings.SwipeMessageAction.COPY) {
            return getString(R.string.LotusDoubleTapCopy);
        } else if (action == SharedSettings.SwipeMessageAction.EDIT) {
            return getString(R.string.LotusDoubleTapEdit);
        } else if (action == SharedSettings.SwipeMessageAction.DELETE) {
            return getString(R.string.LotusQuickMenuDelete);
        } else if (action == SharedSettings.SwipeMessageAction.NONE) {
            return getString(R.string.LotusDoubleTapNone);
        }
        return getString(R.string.LotusDoubleTapReply);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private interface OnBubbleTap {
        void onTap(boolean outgoing);
    }

    private class GesturePreviewView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint inPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint outPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint inTitlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint inSubPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint outTitlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint outSubPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bgRect = new RectF();
        private final RectF inRect = new RectF();
        private final RectF outRect = new RectF();
        private final OnBubbleTap onBubbleTap;

        GesturePreviewView(Context context, OnBubbleTap onBubbleTap) {
            super(context);
            this.onBubbleTap = onBubbleTap;
            inTitlePaint.setTypeface(AndroidUtilities.bold());
            inTitlePaint.setTextSize(dp(13));
            inSubPaint.setTextSize(dp(11.5f));
            outTitlePaint.setTypeface(AndroidUtilities.bold());
            outTitlePaint.setTextSize(dp(13));
            outSubPaint.setTextSize(dp(11.5f));
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            int wall = Theme.getColor(Theme.key_chat_wallpaper, getResourceProvider());
            if (wall == 0) {
                wall = Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider());
            }
            bgPaint.setShader(new LinearGradient(0, 0, w, h, wall, ColorUtils.blendARGB(wall, Color.BLACK, 0.14f), Shader.TileMode.CLAMP));
            bgRect.set(dp(12), dp(8), w - dp(12), h - dp(8));
            canvas.drawRoundRect(bgRect, dp(14), dp(14), bgPaint);

            float rad = dp(Math.max(4, SharedSettings.getBubbleRadius()));
            float maxBubbleW = (bgRect.width() - dp(32)) * 0.68f;
            inPaint.setColor(Theme.getColor(Theme.key_chat_inBubble, getResourceProvider()));
            inRect.set(bgRect.left + dp(12), bgRect.top + dp(12), bgRect.left + dp(12) + maxBubbleW, bgRect.top + dp(56));
            canvas.drawRoundRect(inRect, rad, rad, inPaint);

            inTitlePaint.setColor(Theme.getColor(Theme.key_chat_messageTextIn, getResourceProvider()));
            inSubPaint.setColor(Theme.getColor(Theme.key_chat_inTimeText, getResourceProvider()));
            canvas.drawText(getString(R.string.LotusGestureInSample), inRect.left + dp(12), inRect.top + dp(20), inTitlePaint);
            canvas.drawText("2x: " + getDoubleTapLabel(SharedSettings.doubleTapIncomingAction.get()),
                    inRect.left + dp(12), inRect.top + dp(36), inSubPaint);

            outPaint.setColor(Theme.getColor(Theme.key_chat_outBubble, getResourceProvider()));
            outRect.set(bgRect.right - dp(12) - maxBubbleW, bgRect.bottom - dp(56), bgRect.right - dp(12), bgRect.bottom - dp(12));
            canvas.drawRoundRect(outRect, rad, rad, outPaint);

            int outText = Theme.getColor(Theme.key_chat_messageTextOut, getResourceProvider());
            outTitlePaint.setColor(outText);
            outSubPaint.setColor(ColorUtils.setAlphaComponent(outText, 195));
            canvas.drawText(getString(R.string.LotusGestureOutSample), outRect.left + dp(12), outRect.top + dp(20), outTitlePaint);
            canvas.drawText("2x: " + getDoubleTapLabel(SharedSettings.doubleTapOutgoingAction.get())
                            + "  •  ↩ " + getSwipeLabel(SharedSettings.swipeMessageAction.get()),
                    outRect.left + dp(12), outRect.top + dp(36), outSubPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_UP && onBubbleTap != null) {
                playSoundEffect(SoundEffectConstants.CLICK);
                onBubbleTap.onTap(event.getY() > getHeight() / 2f);
                return true;
            }
            return event.getAction() == MotionEvent.ACTION_DOWN || super.onTouchEvent(event);
        }
    }
}
