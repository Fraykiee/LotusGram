package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.lotus.SpyController;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Spy Mode preferences screen for LotusGram (deleted messages, edit history,
 * attachment preservation + quota, dialog exceptions, read dates, last seen fallback).
 */
public class LotusSpyActivity extends UniversalFragment {

    private static final int ID_SAVE_DELETED = 1;
    private static final int ID_SAVE_EDITS = 2;
    private static final int ID_SAVE_ATTACHMENTS = 3;
    private static final int ID_EXCEPTIONS = 4;
    private static final int ID_SAVE_READ_DATE = 5;
    private static final int ID_SAVE_LAST_SEEN = 6;
    private static final int ID_ATTACHMENTS_LIMIT = 7;
    private static final int ID_CLEAR_ATTACHMENTS = 8;
    private static final int ID_CLEAR_SPY_DB = 9;
    private static final int ID_VIEW_ARCHIVE = 10;
    private static final int ID_TRANSLUCENT_DELETED = 11;
    private static final int ID_DELETED_MARK_SEG = 12;
    private static final int ID_BYPASS_NOFORWARDS = 13;
    private static final int ID_SAVE_TTL_MEDIA = 14;

    private static final int[] DELETED_SWATCH_COLORS = {
            0xFFE95770, 0xFF5D7DF5, 0xFF9C5BFF, 0xFF5D7DF5,
            0xFF2FA8E0, 0xFF2EB88B, 0xFFF5A623, 0xFF9BA5B4
    };

    private DeletedMessagePreviewView deletedPreviewView;
    private LotusSettingsUI.LotusColorSwatchesView deletedSwatchesView;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        deletedPreviewView = new DeletedMessagePreviewView(context);
        deletedSwatchesView = new LotusSettingsUI.LotusColorSwatchesView(
                context, DELETED_SWATCH_COLORS, SharedSettings.deletedMarkColor.get(), color -> {
                    SharedSettings.deletedMarkColor.set(color);
                    if (deletedPreviewView != null) {
                        deletedPreviewView.invalidate();
                    }
                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                });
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
    public void onResume() {
        super.onResume();
        if (listView != null && listView.adapter != null) {
            listView.adapter.update(true);
        }
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.LotusSpyTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        SpyController spy = SpyController.getInstance();

        items.add(UItem.asHeader(getString(R.string.LotusSpySectionMessages)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SAVE_DELETED, R.drawable.ic_lotus_spy, 0xFF5D7DF5,
                getString(R.string.LotusSpySaveDeleted), null,
                spy.isSaveDeletedMessages()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SAVE_EDITS, R.drawable.msg_msgbubble, 0xFF9C5BFF,
                getString(R.string.LotusSpySaveEdits), null,
                spy.isSaveEditHistory()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SAVE_ATTACHMENTS, R.drawable.ic_lotus_camera, 0xFF2EB88B,
                getString(R.string.LotusSpySaveAttachments),
                getString(R.string.LotusSpySaveAttachmentsInfo),
                spy.isSaveAttachments()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SAVE_TTL_MEDIA, R.drawable.ic_lotus_ttl_save, 0xFF2FA8E0,
                getString(R.string.LotusSpySaveTtlTitle),
                getString(R.string.LotusSpySaveTtlInfo),
                SharedSettings.lotusSaveTtlMedia.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_BYPASS_NOFORWARDS, R.drawable.ic_lotus_bypass_forward, 0xFFE66A4E,
                getString(R.string.LotusBypassNoForwardsTitle),
                getString(R.string.LotusBypassNoForwardsInfo),
                SharedSettings.lotusBypassNoForwards.get()));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_EXCEPTIONS, R.drawable.msg_groups, 0xFF5D7DF5,
                getString(R.string.LotusSpyExceptions),
                getString(R.string.LotusSpyExceptionsInfo),
                String.valueOf(spy.getExcludedDialogs().size())));

        items.add(UItem.asHeader(getString(R.string.LotusSpySectionActivity)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SAVE_READ_DATE, 0, 0xFF2FA8E0,
                getString(R.string.LotusSpySaveReadDate),
                getString(R.string.LotusSpySaveReadDateInfo),
                spy.isSaveReadDate()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SAVE_LAST_SEEN, 0, 0xFF5D7DF5,
                getString(R.string.LotusSpySaveLastSeen),
                getString(R.string.LotusSpySaveLastSeenInfo),
                spy.isSaveLastSeen()));

        items.add(UItem.asHeader(getString(R.string.LotusSpySectionStorage)));
        int savedCount = spy.getSavedDeletedCount(currentAccount);
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_VIEW_ARCHIVE, R.drawable.msg_archive, 0xFF9C5BFF,
                getString(R.string.LotusSpyViewArchive),
                getString(R.string.LotusSpyViewArchiveInfo),
                savedCount > 0 ? String.valueOf(savedCount) : null));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_ATTACHMENTS_LIMIT, R.drawable.msg_settings, 0xFF5D7DF5,
                getString(R.string.LotusSpyAttachmentsLimit), null,
                formatQuotaMb(spy.getAttachmentsQuotaMb())));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CLEAR_ATTACHMENTS, R.drawable.ic_lotus_deleted_trash, 0xFFE66A4E,
                getString(R.string.LotusSpyClearAttachments), null,
                AndroidUtilities.formatFileSize(spy.getAttachmentsUsageBytes())));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_CLEAR_SPY_DB, R.drawable.msg_delete, 0,
                getString(R.string.LotusSpyClearHistory), null, null).red());

        items.add(UItem.asHeader(getString(R.string.LotusDeletedMarkStyle)));
        if (deletedPreviewView != null) {
            items.add(UItem.asCustom(deletedPreviewView, 128));
        }
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_TRANSLUCENT_DELETED, 0, 0,
                getString(R.string.LotusTranslucentDeleted), null,
                SharedSettings.translucentDeleted.get()));
        String[] markLabels = {
                getString(R.string.LotusDeletedMarkTrash),
                getString(R.string.LotusDeletedMarkGhost),
                getString(R.string.LotusDeletedMarkLotus),
                getString(R.string.LotusDeletedMarkText)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_DELETED_MARK_SEG,
                getString(R.string.LotusDeletedMarkStyle),
                null,
                markLabels,
                SharedSettings.deletedMarkStyle.get().ordinal(),
                idx -> {
                    SharedSettings.DeletedMarkStyle[] vals = SharedSettings.DeletedMarkStyle.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.deletedMarkStyle.set(vals[idx]);
                        if (deletedPreviewView != null) {
                            deletedPreviewView.invalidate();
                        }
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                    }
                }));
        if (deletedSwatchesView != null) {
            items.add(UItem.asCustom(deletedSwatchesView, 54));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        SpyController spy = SpyController.getInstance();
        switch (item.id) {
            case ID_SAVE_DELETED:
                spy.setSaveDeletedMessages(!spy.isSaveDeletedMessages());
                break;
            case ID_SAVE_EDITS:
                spy.setSaveEditHistory(!spy.isSaveEditHistory());
                break;
            case ID_SAVE_ATTACHMENTS:
                spy.setSaveAttachments(!spy.isSaveAttachments());
                break;
            case ID_SAVE_TTL_MEDIA:
                SharedSettings.lotusSaveTtlMedia.toggle();
                break;
            case ID_BYPASS_NOFORWARDS:
                SharedSettings.lotusBypassNoForwards.toggle();
                break;
            case ID_EXCEPTIONS:
                presentFragment(new LotusSpyExceptionsActivity());
                return;
            case ID_SAVE_READ_DATE:
                spy.setSaveReadDate(!spy.isSaveReadDate());
                break;
            case ID_SAVE_LAST_SEEN:
                spy.setSaveLastSeen(!spy.isSaveLastSeen());
                break;
            case ID_VIEW_ARCHIVE:
                presentFragment(new LotusSpyArchiveActivity());
                return;
            case ID_ATTACHMENTS_LIMIT:
                showQuotaPicker();
                return;
            case ID_CLEAR_ATTACHMENTS:
                spy.clearAttachments(() -> {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.info, getString(R.string.LotusSpyCleared)).show();
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                });
                return;
            case ID_CLEAR_SPY_DB:
                confirmClearAll();
                return;
            case ID_TRANSLUCENT_DELETED:
                SharedSettings.translucentDeleted.toggle();
                if (deletedPreviewView != null) {
                    deletedPreviewView.invalidate();
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            default:
                return;
        }
        listView.adapter.update(true);
    }

    private void showQuotaPicker() {
        int[] presets = SpyController.QUOTA_PRESETS_MB;
        CharSequence[] labels = new CharSequence[presets.length];
        for (int i = 0; i < presets.length; i++) {
            labels[i] = formatQuotaMb(presets[i]);
        }
        LotusSettingsActivity.showRadioChoiceDialog(this, getString(R.string.LotusSpyAttachmentsLimit), labels,
                SpyController.getInstance().getAttachmentsQuotaIndex(), idx -> {
                    SpyController.getInstance().setAttachmentsQuotaIndex(idx);
                    listView.adapter.update(true);
                });
    }

    private void confirmClearAll() {
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        builder.setTitle(getString(R.string.LotusSpyClearHistory));
        builder.setMessage(getString(R.string.LotusSpyClearHistoryConfirm));
        builder.setPositiveButton(getString(R.string.Clear), (d, w) -> {
            SpyController.getInstance().clearAllSpyData(() -> {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.info, getString(R.string.LotusSpyCleared)).show();
                if (listView != null && listView.adapter != null) {
                    listView.adapter.update(true);
                }
            });
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private String formatQuotaMb(int mb) {
        if (mb <= 0) {
            return getString(R.string.LotusSpyQuotaUnlimited);
        }
        if (mb >= 1024) {
            return String.format(Locale.US, "%d GB", mb / 1024);
        }
        return String.format(Locale.US, "%d MB", mb);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private class DeletedMessagePreviewView extends View implements Theme.Colorable {
        @Override
        public void updateColors() {
            invalidate();
        }
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint avatarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint timePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint initialPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bgRect = new RectF();
        private final RectF bubbleRect = new RectF();

        DeletedMessagePreviewView(Context context) {
            super(context);
            namePaint.setTypeface(AndroidUtilities.bold());
            namePaint.setTextSize(dp(13));
            bodyPaint.setTextSize(dp(14));
            timePaint.setTextSize(dp(11));
            initialPaint.setTypeface(AndroidUtilities.bold());
            initialPaint.setTextSize(dp(15));
            initialPaint.setColor(Color.WHITE);
            initialPaint.setTextAlign(Paint.Align.CENTER);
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
            int wallDarker = ColorUtils.blendARGB(wall, Color.BLACK, 0.14f);
            bgPaint.setShader(new LinearGradient(0, 0, w, h, wall, wallDarker, Shader.TileMode.CLAMP));
            bgRect.set(dp(12), dp(8), w - dp(12), h - dp(8));
            canvas.drawRoundRect(bgRect, dp(14), dp(14), bgPaint);

            float avatarCx = bgRect.left + dp(28);
            float avatarCy = bgRect.bottom - dp(26);
            avatarPaint.setColor(Theme.getColor(Theme.key_avatar_nameInMessageBlue, getResourceProvider()));
            canvas.drawCircle(avatarCx, avatarCy, dp(16), avatarPaint);

            String senderName = "LotusGram";
            TLRPC.User self = UserConfig.getInstance(currentAccount).getCurrentUser();
            if (self != null && !TextUtils.isEmpty(UserObject.getUserName(self))) {
                senderName = UserObject.getUserName(self);
            }
            String initial = senderName.substring(0, 1).toUpperCase();
            canvas.drawText(initial, avatarCx, avatarCy + dp(5), initialPaint);

            int markColor = SharedSettings.deletedMarkColor.get();
            float bubbleAlpha = SharedSettings.translucentDeleted.get() ? 0.58f : 1.0f;
            int inBubbleColor = Theme.getColor(Theme.key_chat_inBubble, getResourceProvider());
            bubblePaint.setColor(ColorUtils.setAlphaComponent(inBubbleColor, Math.round(Color.alpha(inBubbleColor) * bubbleAlpha)));

            float bubbleLeft = avatarCx + dp(24);
            float bubbleRight = bgRect.right - dp(20);
            float rad = dp(Math.max(4, SharedSettings.getBubbleRadius()));
            bubbleRect.set(bubbleLeft, bgRect.top + dp(12), bubbleRight, bgRect.bottom - dp(12));
            canvas.drawRoundRect(bubbleRect, rad, rad, bubblePaint);

            namePaint.setColor(ColorUtils.setAlphaComponent(
                    Theme.getColor(Theme.key_avatar_nameInMessageBlue, getResourceProvider()),
                    Math.round(255 * (SharedSettings.translucentDeleted.get() ? 0.78f : 1f))));
            canvas.drawText(TextUtils.ellipsize(senderName, namePaint, bubbleRect.width() - dp(28), TextUtils.TruncateAt.END).toString(),
                    bubbleRect.left + dp(12), bubbleRect.top + dp(21), namePaint);

            int textColor = Theme.getColor(Theme.key_chat_messageTextIn, getResourceProvider());
            bodyPaint.setColor(ColorUtils.setAlphaComponent(textColor, Math.round(255 * (SharedSettings.translucentDeleted.get() ? 0.72f : 1f))));
            float bodyWidth = Math.max(dp(80), bubbleRect.width() - dp(24));
            StaticLayout bodyLayout = StaticLayout.Builder.obtain(
                    getString(R.string.LotusDeletedPreviewSample), 0, getString(R.string.LotusDeletedPreviewSample).length(), bodyPaint, (int) bodyWidth)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .build();
            canvas.save();
            canvas.translate(bubbleRect.left + dp(12), bubbleRect.top + dp(27));
            bodyLayout.draw(canvas);
            canvas.restore();

            String timeStr = SharedSettings.formatTimeWithSeconds.get() ? "00:48:13" : "00:48";
            timePaint.setColor(Theme.getColor(Theme.key_chat_inTimeText, getResourceProvider()));
            float timeW = timePaint.measureText(timeStr);
            float timeX = bubbleRect.right - dp(12) - timeW;
            float timeY = bubbleRect.bottom - dp(10);
            canvas.drawText(timeStr, timeX, timeY, timePaint);

            SharedSettings.DeletedMarkStyle style = SharedSettings.deletedMarkStyle.get();
            if (style == SharedSettings.DeletedMarkStyle.TEXT) {
                timePaint.setColor(markColor);
                String markText = getString(R.string.LotusDeletedTextMark);
                float mw = timePaint.measureText(markText);
                canvas.drawText(markText, timeX - mw - dp(5), timeY, timePaint);
            } else {
                int resId = R.drawable.ic_lotus_deleted_trash;
                if (style == SharedSettings.DeletedMarkStyle.GHOST) {
                    resId = R.drawable.ic_lotus_ghost;
                } else if (style == SharedSettings.DeletedMarkStyle.LOTUS) {
                    resId = R.drawable.ic_lotus_bg_notif;
                }
                Drawable d = ContextCompat.getDrawable(getContext(), resId);
                if (d != null) {
                    d = d.mutate();
                    d.setColorFilter(new PorterDuffColorFilter(markColor, PorterDuff.Mode.SRC_IN));
                    int size = dp(13);
                    int left = (int) (timeX - size - dp(4));
                    int top = (int) (timeY - size + dp(2));
                    d.setBounds(left, top, left + size, top + size);
                    d.draw(canvas);
                }
            }
        }
    }
}
