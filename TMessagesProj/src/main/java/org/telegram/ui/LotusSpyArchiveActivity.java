package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.utils.lotus.SpyController;
import org.telegram.utils.settings.SharedSettings;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Full archive viewer for all locally preserved Spy Mode deleted messages, photos, videos,
 * voice notes, round videos, and documents.
 */
public class LotusSpyArchiveActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_SEARCH = 1;
    private static final int ID_CLEAR_ALL = 2;

    private static final int FILTER_ALL = 0;
    private static final int FILTER_MESSAGES = 1;
    private static final int FILTER_PHOTOS = 2;
    private static final int FILTER_VIDEOS = 3;
    private static final int FILTER_FILES = 4;

    private static final LruCache<String, Bitmap> thumbCache = new LruCache<>(40);

    private final List<SpyController.SavedDeletedItem> allItems = new ArrayList<>();
    private final List<SpyController.SavedDeletedItem> filteredItems = new ArrayList<>();
    private final HashMap<Long, String> dialogTitleCache = new HashMap<>();
    private final TextView[] chipViews = new TextView[5];

    private int activeFilter = FILTER_ALL;
    private String searchQuery = "";
    private boolean loading = true;
    private boolean clearingAll = false;

    private ActionBarMenuItem clearAllItem;
    private HorizontalScrollView chipScroll;
    private LinearLayout chipsRow;
    private float chipIndicatorPos = 0f;
    private ValueAnimator chipIndicatorAnimator;
    private final Paint chipIndicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF chipIndicatorRect = new RectF();
    private RecyclerListView listView;
    private ArchiveAdapter adapter;
    private LinearLayout emptyContainer;
    private TextView emptyTitleView;
    private TextView emptySubtitleView;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.lotusMessagesMarkedDeleted);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.lotusMessagesMarkedDeleted);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.lotusMessagesMarkedDeleted && !clearingAll) {
            reloadArchive();
        }
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(getString(R.string.LotusSpyArchiveTitle));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == ID_CLEAR_ALL) {
                    showClearAllDialog();
                }
            }
        });

        ActionBarMenu menu = actionBar.createMenu();
        ActionBarMenuItem searchItem = menu.addItem(ID_SEARCH, R.drawable.outline_header_search)
                .setIsSearchField(true)
                .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    @Override
                    public void onSearchCollapse() {
                        searchQuery = "";
                        updateClearAllVisibility();
                        applyFilterAndRefresh();
                    }

                    @Override
                    public void onTextChanged(EditText editText) {
                        searchQuery = editText != null && editText.getText() != null
                                ? editText.getText().toString().trim().toLowerCase(Locale.ROOT)
                                : "";
                        applyFilterAndRefresh();
                    }
                });
        searchItem.setSearchFieldHint(getString(R.string.Search));

        clearAllItem = menu.addItem(ID_CLEAR_ALL, R.drawable.msg_delete);
        clearAllItem.setContentDescription(getString(R.string.LotusSpyArchiveClearAllTitle));
        clearAllItem.setVisibility(View.GONE);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray, getResourceProvider()));

        // Horizontal filter chips strip with animated sliding pill indicator
        chipScroll = new HorizontalScrollView(context);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.setFillViewport(false);
        chipScroll.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, getResourceProvider()));
        chipScroll.setPadding(dp(12), dp(10), dp(12), dp(10));
        chipScroll.setClipToPadding(false);

        chipsRow = new LinearLayout(context) {
            @Override
            protected void dispatchDraw(Canvas canvas) {
                int count = chipViews.length;
                float clamped = Math.max(0f, Math.min(count - 1, chipIndicatorPos));
                int i0 = (int) Math.floor(clamped);
                int i1 = Math.min(count - 1, i0 + 1);
                float frac = clamped - i0;
                TextView v0 = chipViews[i0];
                TextView v1 = chipViews[i1];
                if (v0 != null && v1 != null && v0.getWidth() > 0 && v1.getWidth() > 0) {
                    float left = v0.getLeft() + (v1.getLeft() - v0.getLeft()) * frac;
                    float right = v0.getRight() + (v1.getRight() - v0.getRight()) * frac;
                    float top = v0.getTop() + (v1.getTop() - v0.getTop()) * frac;
                    float bottom = v0.getBottom() + (v1.getBottom() - v0.getBottom()) * frac;
                    int accent = SharedSettings.lotusAccentColor.get();
                    if (accent == 0) {
                        accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, getResourceProvider());
                    }
                    chipIndicatorPaint.setColor(accent);
                    chipIndicatorRect.set(left, top, right, bottom);
                    float rad = (bottom - top) * 0.5f;
                    canvas.drawRoundRect(chipIndicatorRect, rad, rad, chipIndicatorPaint);
                }
                super.dispatchDraw(canvas);
            }
        };
        chipsRow.setWillNotDraw(false);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < chipViews.length; i++) {
            final int filterIdx = i;
            TextView chip = new TextView(context);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            chip.setTypeface(AndroidUtilities.bold());
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(15), dp(8), dp(15), dp(8));
            chip.setSingleLine(true);
            chip.setOnClickListener(v -> {
                if (activeFilter != filterIdx) {
                    int dir = filterIdx > activeFilter ? 1 : -1;
                    switchFilter(filterIdx, dir);
                }
            });
            chipViews[i] = chip;
            LinearLayout.LayoutParams lp = LayoutHelper.createLinear(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, i < chipViews.length - 1 ? 8 : 0, 0);
            chipsRow.addView(chip, lp);
        }
        chipScroll.addView(chipsRow, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        root.addView(chipScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        View divider = new View(context);
        divider.setBackgroundColor(Theme.getColor(Theme.key_divider, getResourceProvider()));
        root.addView(divider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 1));

        // Swipeable content host supporting smooth one-finger left/right tab switching
        final int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        FrameLayout contentHost = new FrameLayout(context) {
            private float downX;
            private float downY;
            private boolean swiping;
            private VelocityTracker velocityTracker;

            private View activePage() {
                return emptyContainer.getVisibility() == View.VISIBLE ? emptyContainer : listView;
            }

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getX();
                        downY = ev.getY();
                        swiping = false;
                        if (velocityTracker != null) {
                            velocityTracker.recycle();
                        }
                        velocityTracker = VelocityTracker.obtain();
                        velocityTracker.addMovement(ev);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (velocityTracker != null) {
                            velocityTracker.addMovement(ev);
                        }
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        // Never block Telegram swipe-back when already on the first tab or near left edge
                        if (dx > 0 && activeFilter == 0) {
                            break;
                        }
                        if (!swiping && downX > dp(36) && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                            swiping = true;
                            if (getParent() != null) {
                                getParent().requestDisallowInterceptTouchEvent(true);
                            }
                            return true;
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        if (velocityTracker != null) {
                            velocityTracker.recycle();
                            velocityTracker = null;
                        }
                        break;
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (!swiping) {
                    return super.onTouchEvent(ev);
                }
                if (velocityTracker != null) {
                    velocityTracker.addMovement(ev);
                }
                View page = activePage();
                float dx = ev.getX() - downX;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_MOVE:
                        boolean atEdge = (dx > 0 && activeFilter == 0)
                                || (dx < 0 && activeFilter == chipViews.length - 1);
                        float visualDx = atEdge ? dx * 0.28f : dx * 0.65f;
                        page.setTranslationX(visualDx);
                        float w = Math.max(1f, getWidth());
                        page.setAlpha(Math.max(0.55f, 1f - Math.abs(visualDx) / (w * 1.4f)));
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        swiping = false;
                        float vx = 0f;
                        if (velocityTracker != null) {
                            velocityTracker.computeCurrentVelocity(1000);
                            vx = velocityTracker.getXVelocity();
                            velocityTracker.recycle();
                            velocityTracker = null;
                        }
                        boolean triggerNext = (dx < -dp(56) || vx < -dp(320)) && activeFilter < chipViews.length - 1;
                        boolean triggerPrev = (dx > dp(56) || vx > dp(320)) && activeFilter > 0;
                        if (triggerNext) {
                            switchFilter(activeFilter + 1, 1);
                        } else if (triggerPrev) {
                            switchFilter(activeFilter - 1, -1);
                        } else {
                            page.animate()
                                    .translationX(0f)
                                    .alpha(1f)
                                    .setDuration(220)
                                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                                    .start();
                        }
                        return true;
                }
                return super.onTouchEvent(ev);
            }
        };
        listView = new RecyclerListView(context, getResourceProvider());
        listView.setClipToPadding(false);
        listView.setPadding(dp(12), dp(10), dp(12), dp(20));
        listView.setVerticalScrollBarEnabled(true);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        adapter = new ArchiveAdapter(context);
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> {
            if (position >= 0 && position < filteredItems.size()) {
                handleItemClick(filteredItems.get(position));
            }
        });
        listView.setOnItemLongClickListener((view, position) -> {
            if (position >= 0 && position < filteredItems.size()) {
                showItemDetailsDialog(filteredItems.get(position));
                return true;
            }
            return false;
        });
        contentHost.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        emptyContainer = new LinearLayout(context);
        emptyContainer.setOrientation(LinearLayout.VERTICAL);
        emptyContainer.setGravity(Gravity.CENTER);
        emptyContainer.setPadding(dp(32), dp(32), dp(32), dp(32));

        ImageView emptyIcon = new ImageView(context);
        emptyIcon.setImageResource(R.drawable.msg_archive);
        emptyIcon.setColorFilter(new PorterDuffColorFilter(
                Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider()),
                PorterDuff.Mode.SRC_IN));
        emptyContainer.addView(emptyIcon, LayoutHelper.createLinear(48, 48, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

        emptyTitleView = new TextView(context);
        emptyTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        emptyTitleView.setTypeface(AndroidUtilities.bold());
        emptyTitleView.setGravity(Gravity.CENTER);
        emptyTitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider()));
        emptyTitleView.setText(getString(R.string.LotusSpyArchiveEmpty));
        emptyContainer.addView(emptyTitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 6));

        emptySubtitleView = new TextView(context);
        emptySubtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        emptySubtitleView.setGravity(Gravity.CENTER);
        emptySubtitleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider()));
        emptySubtitleView.setText(getString(R.string.LotusSpyArchiveEmptyHint));
        emptyContainer.addView(emptySubtitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));

        emptyContainer.setVisibility(View.GONE);
        contentHost.addView(emptyContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        root.addView(contentHost, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));

        updateChipLabelsAndStyles();
        reloadArchive();

        fragmentView = root;
        return fragmentView;
    }

    private void reloadArchive() {
        loading = true;
        SpyController.getInstance().loadSavedDeletedArchiveAsync(currentAccount, items -> {
            if (fragmentView == null) {
                return;
            }
            loading = false;
            allItems.clear();
            if (items != null) {
                allItems.addAll(items);
            }
            dialogTitleCache.clear();
            updateSubtitle();
            updateChipLabelsAndStyles();
            updateClearAllVisibility();
            applyFilterAndRefresh();
        });
    }

    private void updateClearAllVisibility() {
        if (clearAllItem != null) {
            clearAllItem.setVisibility(!loading && !allItems.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void updateSubtitle() {
        if (actionBar == null) {
            return;
        }
        int total = allItems.size();
        long bytes = SpyController.getInstance().getAttachmentsUsageBytes();
        if (total == 0 && bytes <= 0) {
            actionBar.setSubtitle(null);
        } else if (bytes > 0) {
            actionBar.setSubtitle(total + " • " + AndroidUtilities.formatFileSize(bytes));
        } else {
            actionBar.setSubtitle(String.valueOf(total));
        }
    }

    private boolean matchesCategory(SpyController.SavedDeletedItem item, int filter) {
        if (item == null) return false;
        if (filter == FILTER_ALL) return true;
        String type = item.mediaType;
        if (filter == FILTER_MESSAGES) {
            return SpyController.MEDIA_TEXT.equals(type);
        }
        if (filter == FILTER_PHOTOS) {
            return SpyController.MEDIA_PHOTO.equals(type) || SpyController.MEDIA_STICKER.equals(type);
        }
        if (filter == FILTER_VIDEOS) {
            return SpyController.MEDIA_VIDEO.equals(type)
                    || SpyController.MEDIA_ROUND_VIDEO.equals(type)
                    || SpyController.MEDIA_GIF.equals(type);
        }
        if (filter == FILTER_FILES) {
            return SpyController.MEDIA_DOCUMENT.equals(type)
                    || SpyController.MEDIA_VOICE.equals(type)
                    || SpyController.MEDIA_AUDIO.equals(type);
        }
        return true;
    }

    private void updateChipLabelsAndStyles() {
        int[] counts = new int[5];
        counts[FILTER_ALL] = allItems.size();
        for (int i = 0; i < allItems.size(); i++) {
            SpyController.SavedDeletedItem item = allItems.get(i);
            if (matchesCategory(item, FILTER_MESSAGES)) counts[FILTER_MESSAGES]++;
            else if (matchesCategory(item, FILTER_PHOTOS)) counts[FILTER_PHOTOS]++;
            else if (matchesCategory(item, FILTER_VIDEOS)) counts[FILTER_VIDEOS]++;
            else if (matchesCategory(item, FILTER_FILES)) counts[FILTER_FILES]++;
        }
        String[] baseLabels = new String[]{
                getString(R.string.LotusSpyArchiveTabAll),
                getString(R.string.LotusSpyArchiveTabMessages),
                getString(R.string.LotusSpyArchiveTabPhotos),
                getString(R.string.LotusSpyArchiveTabVideos),
                getString(R.string.LotusSpyArchiveTabFiles)
        };
        for (int i = 0; i < chipViews.length; i++) {
            if (chipViews[i] == null) continue;
            chipViews[i].setText(counts[i] > 0 ? baseLabels[i] + " (" + counts[i] + ")" : baseLabels[i]);
        }
        updateChipStyles();
    }

    private void switchFilter(int newFilter, int direction) {
        if (newFilter < 0 || newFilter >= chipViews.length || newFilter == activeFilter) {
            return;
        }
        activeFilter = newFilter;
        updateChipStyles();
        scrollChipIntoView(newFilter);
        applyFilterAndRefresh();

        View target = emptyContainer.getVisibility() == View.VISIBLE ? emptyContainer : listView;
        listView.animate().cancel();
        emptyContainer.animate().cancel();
        listView.setTranslationX(0f);
        listView.setAlpha(1f);
        emptyContainer.setTranslationX(0f);
        emptyContainer.setAlpha(1f);

        float startX = direction * dp(44);
        target.setTranslationX(startX);
        target.setAlpha(0f);
        target.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(240)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start();
    }

    private void scrollChipIntoView(int index) {
        if (chipScroll == null || index < 0 || index >= chipViews.length || chipViews[index] == null) {
            return;
        }
        TextView chip = chipViews[index];
        chip.post(() -> {
            if (chipScroll == null) return;
            int targetX = chip.getLeft() - (chipScroll.getWidth() - chip.getWidth()) / 2;
            chipScroll.smoothScrollTo(Math.max(0, targetX), 0);
        });
    }

    private void updateChipStyles() {
        int inactiveBg = ColorUtils.setAlphaComponent(
                Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider()), 18);
        int inactiveText = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider());

        for (int i = 0; i < chipViews.length; i++) {
            TextView chip = chipViews[i];
            if (chip == null) continue;
            boolean selected = (i == activeFilter);
            if (selected) {
                chip.setBackground(null);
                chip.setTextColor(Color.WHITE);
            } else {
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(18));
                bg.setColor(inactiveBg);
                chip.setBackground(bg);
                chip.setTextColor(inactiveText);
            }
        }

        if (chipIndicatorAnimator != null) {
            chipIndicatorAnimator.cancel();
        }
        if (chipsRow != null && chipsRow.isAttachedToWindow()) {
            chipIndicatorAnimator = ValueAnimator.ofFloat(chipIndicatorPos, activeFilter);
            chipIndicatorAnimator.setDuration(260);
            chipIndicatorAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            chipIndicatorAnimator.addUpdateListener(anim -> {
                chipIndicatorPos = (float) anim.getAnimatedValue();
                if (chipsRow != null) {
                    chipsRow.invalidate();
                }
            });
            chipIndicatorAnimator.start();
        } else {
            chipIndicatorPos = activeFilter;
            if (chipsRow != null) {
                chipsRow.invalidate();
            }
        }
    }

    private void applyFilterAndRefresh() {
        filteredItems.clear();
        for (int i = 0; i < allItems.size(); i++) {
            SpyController.SavedDeletedItem item = allItems.get(i);
            if (!matchesCategory(item, activeFilter)) {
                continue;
            }
            if (!TextUtils.isEmpty(searchQuery)) {
                String title = resolveDialogTitle(item.dialogId).toLowerCase(Locale.ROOT);
                String text = item.text != null ? item.text.toLowerCase(Locale.ROOT) : "";
                String fileName = item.fileName != null ? item.fileName.toLowerCase(Locale.ROOT) : "";
                String typeLabel = getMediaTypeLabel(item.mediaType).toLowerCase(Locale.ROOT);
                if (!title.contains(searchQuery)
                        && !text.contains(searchQuery)
                        && !fileName.contains(searchQuery)
                        && !typeLabel.contains(searchQuery)) {
                    continue;
                }
            }
            filteredItems.add(item);
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        if (emptyContainer != null) {
            emptyContainer.setVisibility(!loading && filteredItems.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void handleItemClick(SpyController.SavedDeletedItem item) {
        if (item == null) return;
        if (item.hasLocalFile()) {
            if (SpyController.MEDIA_PHOTO.equals(item.mediaType)
                    || SpyController.MEDIA_STICKER.equals(item.mediaType)) {
                showImagePreviewDialog(item);
                return;
            }
            if (openLocalFileExternally(item)) {
                return;
            }
        }
        showItemDetailsDialog(item);
    }

    private boolean openLocalFileExternally(SpyController.SavedDeletedItem item) {
        Context context = getParentActivity();
        if (context == null || !item.hasLocalFile()) {
            return false;
        }
        try {
            File file = new File(item.attachmentPath);
            Uri uri = FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file);
            String mime = !TextUtils.isEmpty(item.mimeType) ? item.mimeType : SpyController.inferMimeFromName(file.getName());
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(Intent.createChooser(intent, getString(R.string.LotusSpyArchiveOpenFile)));
            return true;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    private void shareItem(SpyController.SavedDeletedItem item) {
        Context context = getParentActivity();
        if (context == null || item == null) {
            return;
        }
        try {
            if (item.hasLocalFile()) {
                File file = new File(item.attachmentPath);
                Uri uri = FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file);
                String mime = !TextUtils.isEmpty(item.mimeType) ? item.mimeType : SpyController.inferMimeFromName(file.getName());
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType(mime);
                intent.putExtra(Intent.EXTRA_STREAM, uri);
                if (!TextUtils.isEmpty(item.text)) {
                    intent.putExtra(Intent.EXTRA_TEXT, item.text);
                }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                context.startActivity(Intent.createChooser(intent, getString(R.string.ShareFile)));
            } else if (!TextUtils.isEmpty(item.text)) {
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("text/plain");
                intent.putExtra(Intent.EXTRA_TEXT, item.text);
                context.startActivity(Intent.createChooser(intent, getString(R.string.ShareFile)));
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private void openInChat(SpyController.SavedDeletedItem item) {
        if (item == null || item.dialogId == 0) {
            return;
        }
        if (DialogObject.isEncryptedDialog(item.dialogId)) {
            Bundle bundle = new Bundle();
            bundle.putInt("enc_id", DialogObject.getEncryptedChatId(item.dialogId));
            if (item.msgId != 0) {
                bundle.putInt("message_id", item.msgId);
            }
            presentFragment(new ChatActivity(bundle));
        } else {
            presentFragment(ChatActivity.of(item.dialogId, item.msgId));
        }
    }

    private void showImagePreviewDialog(SpyController.SavedDeletedItem item) {
        Context context = getParentActivity();
        if (context == null || !item.hasLocalFile()) {
            showItemDetailsDialog(item);
            return;
        }
        Dialog dialog = new Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout container = new FrameLayout(context);
        container.setBackgroundColor(0xF0000000);

        ImageView imageView = new ImageView(context);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imageView.setOnClickListener(v -> dialog.dismiss());
        container.addView(imageView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 0, 56, 0, 88));

        // Decode preview bitmap off the UI thread so large images never freeze
        final String path = item.attachmentPath;
        Utilities.globalQueue.postRunnable(() -> {
            Bitmap decoded = decodeScaledBitmap(path, 1600, 1600);
            AndroidUtilities.runOnUIThread(() -> {
                if (decoded != null && dialog.isShowing()) {
                    imageView.setImageBitmap(decoded);
                }
            });
        });

        // Top bar
        LinearLayout topBar = new LinearLayout(context);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(12), dp(12), dp(12));
        topBar.setBackgroundColor(0x99000000);

        ImageView closeBtn = new ImageView(context);
        closeBtn.setImageResource(R.drawable.ic_ab_back);
        closeBtn.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        closeBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        topBar.addView(closeBtn, LayoutHelper.createLinear(40, 40));

        LinearLayout titleCol = new LinearLayout(context);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = new TextView(context);
        titleTv.setText(resolveDialogTitle(item.dialogId));
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        titleTv.setTypeface(AndroidUtilities.bold());
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleTv);

        TextView subTv = new TextView(context);
        subTv.setText(formatDeletedMeta(item));
        subTv.setTextColor(0xB3FFFFFF);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        subTv.setSingleLine(true);
        titleCol.addView(subTv);

        topBar.addView(titleCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 8, 0, 8, 0));
        container.addView(topBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));

        // Bottom bar (caption + quick actions)
        LinearLayout bottomBar = new LinearLayout(context);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(0xB0000000);
        bottomBar.setPadding(dp(16), dp(10), dp(16), dp(16));

        if (!TextUtils.isEmpty(item.text)) {
            TextView capTv = new TextView(context);
            capTv.setText(item.text);
            capTv.setTextColor(Color.WHITE);
            capTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            capTv.setMaxLines(3);
            capTv.setEllipsize(TextUtils.TruncateAt.END);
            bottomBar.addView(capTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 10));
        }

        LinearLayout actionsRow = new LinearLayout(context);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(Gravity.CENTER);

        actionsRow.addView(createOverlayActionButton(context, getString(R.string.LotusSpyArchiveShare), v -> {
            dialog.dismiss();
            shareItem(item);
        }), LayoutHelper.createLinear(0, dp(38), 1f, 0, 0, 6, 0));

        if (item.dialogId != 0) {
            actionsRow.addView(createOverlayActionButton(context, getString(R.string.LotusSpyArchiveOpenChat), v -> {
                dialog.dismiss();
                openInChat(item);
            }), LayoutHelper.createLinear(0, dp(38), 1f, 6, 0, 6, 0));
        }

        actionsRow.addView(createOverlayActionButton(context, getString(R.string.Delete), v -> {
            dialog.dismiss();
            deleteSingleItem(item);
        }), LayoutHelper.createLinear(0, dp(38), 1f, 6, 0, 0, 0));

        bottomBar.addView(actionsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(bottomBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM));

        dialog.setContentView(container);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }
        dialog.show();
    }

    private TextView createOverlayActionButton(Context context, String label, View.OnClickListener click) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(0x33FFFFFF);
        tv.setBackground(bg);
        tv.setOnClickListener(click);
        return tv;
    }

    private void showItemDetailsDialog(SpyController.SavedDeletedItem item) {
        Context context = getParentActivity();
        if (context == null || item == null) {
            return;
        }
        StringBuilder details = new StringBuilder();
        details.append(getMediaTypeLabel(item.mediaType));
        if (item.fileSize > 0) {
            details.append(" • ").append(AndroidUtilities.formatFileSize(item.fileSize));
        }
        if (item.deletedAt > 0) {
            details.append("\n").append(getString(R.string.LotusSpyArchiveDeletedAt)).append(": ")
                    .append(LocaleController.formatDateTime(item.deletedAt, true));
        }
        if (item.msgDate > 0 && item.msgDate != item.deletedAt) {
            details.append("\n").append(getString(R.string.LotusSpyArchiveSentAt)).append(": ")
                    .append(LocaleController.formatDateTime(item.msgDate, true));
        }
        if (!TextUtils.isEmpty(item.fileName)) {
            details.append("\n").append(item.fileName);
        }
        if (!TextUtils.isEmpty(item.text)) {
            details.append("\n\n").append(item.text);
        } else if (!item.hasLocalFile() && !SpyController.MEDIA_TEXT.equals(item.mediaType)) {
            details.append("\n\n").append(getString(R.string.LotusSpyArchiveNoLocalFile));
        }

        ArrayList<CharSequence> actionLabels = new ArrayList<>();
        ArrayList<Runnable> actionRunners = new ArrayList<>();

        if (item.hasLocalFile()) {
            actionLabels.add(getString(R.string.LotusSpyArchiveOpenFile));
            actionRunners.add(() -> {
                if (SpyController.MEDIA_PHOTO.equals(item.mediaType) || SpyController.MEDIA_STICKER.equals(item.mediaType)) {
                    showImagePreviewDialog(item);
                } else if (!openLocalFileExternally(item)) {
                    BulletinFactory.of(this).createErrorBulletin(getString(R.string.LotusSpyArchiveOpenError)).show();
                }
            });
            actionLabels.add(getString(R.string.LotusSpyArchiveShare));
            actionRunners.add(() -> shareItem(item));
        }
        if (!TextUtils.isEmpty(item.text)) {
            actionLabels.add(getString(R.string.Copy));
            actionRunners.add(() -> {
                AndroidUtilities.addToClipboard(item.text);
                BulletinFactory.of(this).createCopyBulletin(getString(R.string.TextCopied)).show();
            });
        }
        if (item.dialogId != 0) {
            actionLabels.add(getString(R.string.LotusSpyArchiveOpenChat));
            actionRunners.add(() -> openInChat(item));
        }
        actionLabels.add(getString(R.string.LotusSpyArchiveDeleteItem));
        actionRunners.add(() -> deleteSingleItem(item));

        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider());
        builder.setTitle(resolveDialogTitle(item.dialogId));
        builder.setMessage(details.toString());

        CharSequence[] itemsArr = actionLabels.toArray(new CharSequence[0]);
        builder.setItems(itemsArr, (d, which) -> {
            if (which >= 0 && which < actionRunners.size()) {
                actionRunners.get(which).run();
            }
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void deleteSingleItem(SpyController.SavedDeletedItem item) {
        if (item == null) return;
        SpyController.getInstance().deleteArchiveItem(
                item.account, item.dialogId, item.msgId, item.attachmentPath,
                () -> {
                    allItems.remove(item);
                    updateSubtitle();
                    updateChipLabelsAndStyles();
                    updateClearAllVisibility();
                    applyFilterAndRefresh();
                });
    }

    private void showClearAllDialog() {
        Context context = getParentActivity();
        if (context == null || allItems.isEmpty() || clearingAll) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context, getResourceProvider());
        builder.setTitle(getString(R.string.LotusSpyArchiveClearAllTitle));
        builder.setMessage(getString(R.string.LotusSpyArchiveClearAllMessage));
        CharSequence[] options = new CharSequence[]{
                getString(R.string.LotusSpyArchiveClearAllListOnly),
                getString(R.string.LotusSpyArchiveClearAllWithChats)
        };
        int[] icons = new int[]{
                R.drawable.ic_lotus_deleted_trash,
                R.drawable.msg_delete
        };
        builder.setItems(options, icons, (d, which) -> performClearAll(which == 1));
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void performClearAll(boolean alsoPurgeFromChats) {
        if (clearingAll) {
            return;
        }
        clearingAll = true;
        SpyController.getInstance().clearSavedDeletedArchive(currentAccount, alsoPurgeFromChats, () -> {
            clearingAll = false;
            if (fragmentView == null) {
                return;
            }
            allItems.clear();
            filteredItems.clear();
            dialogTitleCache.clear();
            thumbCache.evictAll();
            updateSubtitle();
            updateChipLabelsAndStyles();
            updateClearAllVisibility();
            applyFilterAndRefresh();
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.info,
                    getString(alsoPurgeFromChats ? R.string.LotusSpyArchiveClearedWithChats : R.string.LotusSpyArchiveCleared)
            ).show();
        });
    }

    private String resolveDialogTitle(long dialogId) {
        if (dialogId == 0L) {
            return getString(R.string.LotusSpyArchiveUnknownChat);
        }
        String cached = dialogTitleCache.get(dialogId);
        if (cached != null) {
            return cached;
        }
        MessagesController mc = MessagesController.getInstance(currentAccount);
        String resolved;
        if (DialogObject.isUserDialog(dialogId)) {
            TLRPC.User user = mc.getUser(dialogId);
            resolved = user != null ? UserObject.getUserName(user) : ("User #" + dialogId);
        } else if (DialogObject.isEncryptedDialog(dialogId)) {
            resolved = getString(R.string.SecretChatName);
        } else {
            TLRPC.Chat chat = mc.getChat(-dialogId);
            resolved = chat != null && !TextUtils.isEmpty(chat.title) ? chat.title : ("Chat #" + (-dialogId));
        }
        dialogTitleCache.put(dialogId, resolved);
        return resolved;
    }

    private String getMediaTypeLabel(String mediaType) {
        if (SpyController.MEDIA_PHOTO.equals(mediaType)) return getString(R.string.LotusSpyTypePhoto);
        if (SpyController.MEDIA_VIDEO.equals(mediaType)) return getString(R.string.LotusSpyTypeVideo);
        if (SpyController.MEDIA_ROUND_VIDEO.equals(mediaType)) return getString(R.string.LotusSpyTypeRoundVideo);
        if (SpyController.MEDIA_VOICE.equals(mediaType)) return getString(R.string.LotusSpyTypeVoice);
        if (SpyController.MEDIA_AUDIO.equals(mediaType)) return getString(R.string.LotusSpyTypeAudio);
        if (SpyController.MEDIA_GIF.equals(mediaType)) return "GIF";
        if (SpyController.MEDIA_STICKER.equals(mediaType)) return getString(R.string.LotusSpyTypeSticker);
        if (SpyController.MEDIA_DOCUMENT.equals(mediaType)) return getString(R.string.LotusSpyTypeFile);
        return getString(R.string.LotusSpyTypeMessage);
    }

    private int getMediaTypeColor(String mediaType) {
        if (SpyController.MEDIA_PHOTO.equals(mediaType)) return 0xFF2EB88B;
        if (SpyController.MEDIA_VIDEO.equals(mediaType) || SpyController.MEDIA_ROUND_VIDEO.equals(mediaType)) return 0xFF9C5BFF;
        if (SpyController.MEDIA_VOICE.equals(mediaType) || SpyController.MEDIA_AUDIO.equals(mediaType)) return 0xFF5D7DF5;
        if (SpyController.MEDIA_DOCUMENT.equals(mediaType)) return 0xFF2FA8E0;
        if (SpyController.MEDIA_GIF.equals(mediaType) || SpyController.MEDIA_STICKER.equals(mediaType)) return 0xFFF2A93B;
        return 0xFF5D7DF5;
    }

    private int getMediaTypeIcon(String mediaType) {
        if (SpyController.MEDIA_PHOTO.equals(mediaType)) return R.drawable.msg_photos;
        if (SpyController.MEDIA_VIDEO.equals(mediaType) || SpyController.MEDIA_ROUND_VIDEO.equals(mediaType)) return R.drawable.msg_video;
        if (SpyController.MEDIA_VOICE.equals(mediaType) || SpyController.MEDIA_AUDIO.equals(mediaType)) return R.drawable.msg_voice_unmuted;
        if (SpyController.MEDIA_DOCUMENT.equals(mediaType)) return R.drawable.msg_download;
        if (SpyController.MEDIA_GIF.equals(mediaType) || SpyController.MEDIA_STICKER.equals(mediaType)) return R.drawable.msg_media;
        return R.drawable.msg_msgbubble;
    }

    private String formatDeletedMeta(SpyController.SavedDeletedItem item) {
        StringBuilder sb = new StringBuilder();
        sb.append(getMediaTypeLabel(item.mediaType));
        if (item.fileSize > 0) {
            sb.append(" • ").append(AndroidUtilities.formatFileSize(item.fileSize));
        }
        if (item.deletedAt > 0) {
            sb.append(" • ").append(LocaleController.formatDateTime(item.deletedAt, true));
        }
        return sb.toString();
    }

    private static Bitmap decodeScaledBitmap(String path, int reqW, int reqH) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            int w = opts.outWidth;
            int h = opts.outHeight;
            if (w <= 0 || h <= 0) {
                return null;
            }
            int sample = 1;
            while ((w / sample) > reqW * 2 || (h / sample) > reqH * 2) {
                sample *= 2;
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable ignore) {
            return null;
        }
    }

    private static Bitmap decodeThumbnail(String path, boolean isVideo) {
        try {
            if (isVideo) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    return ThumbnailUtils.createVideoThumbnail(new File(path), new Size(160, 160), null);
                } else {
                    //noinspection deprecation
                    return ThumbnailUtils.createVideoThumbnail(path, MediaStore.Images.Thumbnails.MINI_KIND);
                }
            }
            return decodeScaledBitmap(path, 144, 144);
        } catch (Throwable ignore) {
            return null;
        }
    }

    private class ArchiveAdapter extends RecyclerListView.SelectionAdapter {
        private final Context mContext;

        ArchiveAdapter(Context context) {
            this.mContext = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return filteredItems.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ArchiveCardCell cell = new ArchiveCardCell(mContext);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ArchiveCardCell cell = (ArchiveCardCell) holder.itemView;
            cell.bind(filteredItems.get(position));
        }
    }

    private class ArchiveCardCell extends FrameLayout {
        private final FrameLayout card;
        private final FrameLayout previewBox;
        private final ImageView thumbView;
        private final ImageView iconView;
        private final ImageView playOverlay;
        private final TextView titleView;
        private final TextView timeView;
        private final TextView bodyView;
        private final TextView typePillView;
        private final TextView metaView;
        private String boundThumbKey;

        ArchiveCardCell(Context context) {
            super(context);
            setPadding(0, dp(4), 0, dp(4));

            card = new FrameLayout(context);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setCornerRadius(dp(14));
            cardBg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, getResourceProvider()));
            card.setBackground(cardBg);
            card.setPadding(dp(12), dp(11), dp(12), dp(11));
            addView(card, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            card.addView(row, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            previewBox = new FrameLayout(context);
            previewBox.setClipToOutline(true);
            row.addView(previewBox, LayoutHelper.createLinear(54, 54, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));

            thumbView = new ImageView(context);
            thumbView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            previewBox.addView(thumbView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

            iconView = new ImageView(context);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            previewBox.addView(iconView, LayoutHelper.createFrame(26, 26, Gravity.CENTER));

            playOverlay = new ImageView(context);
            playOverlay.setImageResource(R.drawable.msg_round_play_m);
            playOverlay.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            GradientDrawable playBg = new GradientDrawable();
            playBg.setShape(GradientDrawable.OVAL);
            playBg.setColor(0x88000000);
            playOverlay.setBackground(playBg);
            playOverlay.setPadding(dp(4), dp(4), dp(4), dp(4));
            playOverlay.setVisibility(GONE);
            previewBox.addView(playOverlay, LayoutHelper.createFrame(26, 26, Gravity.CENTER));

            LinearLayout textCol = new LinearLayout(context);
            textCol.setOrientation(LinearLayout.VERTICAL);
            row.addView(textCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

            LinearLayout headerRow = new LinearLayout(context);
            headerRow.setOrientation(LinearLayout.HORIZONTAL);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            titleView.setTypeface(AndroidUtilities.bold());
            titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider()));
            titleView.setSingleLine(true);
            titleView.setEllipsize(TextUtils.TruncateAt.END);
            headerRow.addView(titleView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 0, 0, 8, 0));

            timeView = new TextView(context);
            timeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            timeView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider()));
            timeView.setSingleLine(true);
            headerRow.addView(timeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
            textCol.addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            bodyView = new TextView(context);
            bodyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            bodyView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, getResourceProvider()));
            bodyView.setMaxLines(2);
            bodyView.setEllipsize(TextUtils.TruncateAt.END);
            textCol.addView(bodyView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 3, 0, 5));

            LinearLayout metaRow = new LinearLayout(context);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);

            typePillView = new TextView(context);
            typePillView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            typePillView.setTypeface(AndroidUtilities.bold());
            typePillView.setPadding(dp(7), dp(2), dp(7), dp(2));
            typePillView.setSingleLine(true);
            metaRow.addView(typePillView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));

            metaView = new TextView(context);
            metaView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            metaView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider()));
            metaView.setSingleLine(true);
            metaView.setEllipsize(TextUtils.TruncateAt.END);
            metaRow.addView(metaView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

            textCol.addView(metaRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        void bind(SpyController.SavedDeletedItem item) {
            int typeColor = getMediaTypeColor(item.mediaType);
            GradientDrawable previewBg = new GradientDrawable();
            previewBg.setCornerRadius(dp(12));
            previewBg.setColor(ColorUtils.setAlphaComponent(typeColor, 34));
            previewBox.setBackground(previewBg);

            titleView.setText(resolveDialogTitle(item.dialogId));
            timeView.setText(item.deletedAt > 0 ? LocaleController.formatDateTime(item.deletedAt, true) : "");

            String bodyText;
            if (!TextUtils.isEmpty(item.text)) {
                bodyText = item.text;
            } else if (!TextUtils.isEmpty(item.fileName)) {
                bodyText = item.fileName;
            } else {
                bodyText = getMediaTypeLabel(item.mediaType);
            }
            bodyView.setText(bodyText);

            typePillView.setText(getMediaTypeLabel(item.mediaType));
            typePillView.setTextColor(typeColor);
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setCornerRadius(dp(7));
            pillBg.setColor(ColorUtils.setAlphaComponent(typeColor, 32));
            typePillView.setBackground(pillBg);

            StringBuilder metaSb = new StringBuilder();
            if (item.fileSize > 0) {
                metaSb.append(AndroidUtilities.formatFileSize(item.fileSize));
            }
            if (item.hasLocalFile()) {
                if (metaSb.length() > 0) metaSb.append(" • ");
                metaSb.append(getString(R.string.LotusSpyArchiveSavedBadge));
            }
            metaView.setText(metaSb.toString());

            boolean isVisualMedia = item.hasLocalFile() && (
                    SpyController.MEDIA_PHOTO.equals(item.mediaType)
                            || SpyController.MEDIA_VIDEO.equals(item.mediaType)
                            || SpyController.MEDIA_ROUND_VIDEO.equals(item.mediaType)
                            || SpyController.MEDIA_GIF.equals(item.mediaType)
                            || SpyController.MEDIA_STICKER.equals(item.mediaType)
            );
            boolean isVideo = SpyController.MEDIA_VIDEO.equals(item.mediaType)
                    || SpyController.MEDIA_ROUND_VIDEO.equals(item.mediaType);

            playOverlay.setVisibility(isVisualMedia && isVideo ? VISIBLE : GONE);
            iconView.setImageResource(getMediaTypeIcon(item.mediaType));
            iconView.setColorFilter(new PorterDuffColorFilter(typeColor, PorterDuff.Mode.SRC_IN));

            if (!isVisualMedia) {
                boundThumbKey = null;
                thumbView.setImageDrawable(null);
                thumbView.setVisibility(GONE);
                iconView.setVisibility(VISIBLE);
                return;
            }

            final String key = item.attachmentPath;
            boundThumbKey = key;
            Bitmap cached = thumbCache.get(key);
            if (cached != null && !cached.isRecycled()) {
                thumbView.setImageBitmap(cached);
                thumbView.setVisibility(VISIBLE);
                iconView.setVisibility(GONE);
                return;
            }

            thumbView.setImageDrawable(null);
            thumbView.setVisibility(GONE);
            iconView.setVisibility(VISIBLE);
            Utilities.globalQueue.postRunnable(() -> {
                Bitmap bmp = decodeThumbnail(key, isVideo);
                if (bmp != null) {
                    thumbCache.put(key, bmp);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (TextUtils.equals(boundThumbKey, key)) {
                            thumbView.setImageBitmap(bmp);
                            thumbView.setVisibility(VISIBLE);
                            iconView.setVisibility(GONE);
                        }
                    });
                }
            });
        }
    }
}
