package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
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
 * Navigation and transition preferences screen (tablet mode, bottom bar, swipe sensitivity, animations).
 */
public class LotusNavigationActivity extends UniversalFragment {

    private static final int ID_TABLET_MODE = 1;
    private static final int ID_HIDE_BOTTOM_NAV = 2;
    private static final int ID_HIDE_NAV_LABELS = 3;
    private static final int ID_TRANSITION_STYLE = 4;
    private static final int ID_EASY_SWIPE_BACK = 5;
    private static final int ID_HEADER_BUTTON_STYLE = 6;
    private static final int ID_HIDE_CONTACTS_TAB = 7;
    private static final int ID_PREDICTIVE_SWIPE_BACK = 8;
    private static final int ID_HIDE_NEWS_TAB = 9;

    private static final float[] SWIPE_AMPLITUDES = { 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f };
    private static final String[] SWIPE_LABELS = { "0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x" };

    private SwipeSensitivitySliderView swipeSliderView;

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
        return getString(R.string.LotusNavigationTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.LotusNavigationLayoutSection)));

        String[] tabletLabels = {
                getString(R.string.LotusTabletAuto),
                getString(R.string.LotusTabletAlways),
                getString(R.string.LotusTabletNever)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_TABLET_MODE,
                getString(R.string.LotusTabletMode),
                getString(R.string.LotusTabletModeInfo),
                tabletLabels,
                SharedSettings.tabletMode.get().ordinal(),
                idx -> {
                    SharedSettings.TabletMode[] vals = SharedSettings.TabletMode.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.tabletMode.set(vals[idx]);
                        AndroidUtilities.resetTabletFlag();
                        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                    }
                }));

        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_BOTTOM_NAV, 0, 0xFF5D7DF5,
                getString(R.string.LotusHideBottomNav), null,
                SharedSettings.hideBottomNavBar.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_NAV_LABELS, 0, 0xFF2FA8E0,
                getString(R.string.LotusHideNavLabels),
                getString(R.string.LotusNavigationBarsInfo),
                SharedSettings.hideNavLabels.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_CONTACTS_TAB, 0, 0xFF2EB88B,
                getString(R.string.LotusHideContactsTab), null,
                SharedSettings.hideContactsTab.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_HIDE_NEWS_TAB, 0, 0xFF5D7DF5,
                getString(R.string.LotusHideNewsTab), null,
                SharedSettings.hideNewsTab.get()));

        items.add(UItem.asHeader(getString(R.string.LotusAnimations)));
        String[] animLabels = {
                getString(R.string.LotusTransitionSpring),
                getString(R.string.LotusTransitionSilky),
                getString(R.string.LotusTransitionDefault)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_TRANSITION_STYLE,
                getString(R.string.LotusTransitionStyle),
                null,
                animLabels,
                SharedSettings.animationStyle.get().ordinal(),
                idx -> {
                    SharedSettings.AnimationStyle[] vals = SharedSettings.AnimationStyle.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.animationStyle.set(vals[idx]);
                    }
                }));

        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_PREDICTIVE_SWIPE_BACK, 0, 0xFF9C5BFF,
                getString(R.string.LotusPredictiveSwipeBack),
                getString(R.string.LotusPredictiveSwipeBackInfo),
                SharedSettings.predictiveSwipeBack.get()));

        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_EASY_SWIPE_BACK, 0, 0,
                getString(R.string.LotusEasySwipeBack),
                getString(R.string.LotusEasySwipeBackInfo),
                SharedSettings.easySwipeBack.get()));

        if (swipeSliderView == null && getContext() != null) {
            swipeSliderView = new SwipeSensitivitySliderView(getContext());
        }
        if (swipeSliderView != null) {
            swipeSliderView.syncFromSettings();
            items.add(UItem.asCustom(swipeSliderView));
        }
        items.add(UItem.asShadow(getString(R.string.LotusSwipeAmplitudeInfo)));

        items.add(UItem.asHeader(getString(R.string.LotusInterfaceSection)));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_HEADER_BUTTON_STYLE, R.drawable.msg_settings, 0xFF9C5BFF,
                getString(R.string.LotusHeaderButtonStyle), null, null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ID_HIDE_BOTTOM_NAV:
                SharedSettings.hideBottomNavBar.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_NAV_LABELS:
                SharedSettings.hideNavLabels.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_CONTACTS_TAB:
                SharedSettings.hideContactsTab.toggle();
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_HIDE_NEWS_TAB:
                SharedSettings.hideNewsTab.toggle();
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.appConfigUpdated);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;
            case ID_PREDICTIVE_SWIPE_BACK:
                SharedSettings.predictiveSwipeBack.toggle();
                break;
            case ID_EASY_SWIPE_BACK:
                SharedSettings.easySwipeBack.toggle();
                break;
            case ID_HEADER_BUTTON_STYLE:
                presentFragment(new HeaderSettingsActivity());
                return;
            default:
                return;
        }
        listView.adapter.update(true);
    }

    private int getClosestAmplitudeIndex() {
        float current = SharedSettings.swipeBackAmplitude.get();
        int bestIndex = 2;
        float bestDiff = Float.MAX_VALUE;
        for (int i = 0; i < SWIPE_AMPLITUDES.length; i++) {
            float diff = Math.abs(SWIPE_AMPLITUDES[i] - current);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIndex = i;
            }
        }
        return bestIndex;
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    private class SwipeSensitivitySliderView extends View implements Theme.Colorable {
        private final TextPaint headerPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint trackActivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int currentIndex;
        private boolean dragging;

        SwipeSensitivitySliderView(Context context) {
            super(context);
            currentIndex = getClosestAmplitudeIndex();
            headerPaint.setTextSize(dp(14.5f));
            headerPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextSize(dp(12f));
            badgeTextPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextAlign(Paint.Align.CENTER);
            labelPaint.setTextSize(dp(12f));
            setClickable(true);
        }

        void syncFromSettings() {
            currentIndex = getClosestAmplitudeIndex();
            invalidate();
        }

        @Override
        public void updateColors() {
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int w = MeasureSpec.getSize(widthMeasureSpec);
            int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : dp(86);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            if (w <= 0) return;

            int accent = LotusSettingsUI.resolveAccent(getResourceProvider());
            int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider());
            int grayColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, getResourceProvider());
            float padX = dp(18);

            String title = getString(R.string.LotusSwipeAmplitude);
            headerPaint.setColor(accent);
            canvas.drawText(title, padX, dp(22), headerPaint);

            float titleW = headerPaint.measureText(title);
            String valStr = SWIPE_LABELS[Math.max(0, Math.min(SWIPE_LABELS.length - 1, currentIndex))];
            float pillW = Math.max(dp(36), badgeTextPaint.measureText(valStr) + dp(14));
            float pillLeft = padX + titleW + dp(8);
            rect.set(pillLeft, dp(8), pillLeft + pillW, dp(26));
            badgeBgPaint.setColor(ColorUtils.setAlphaComponent(accent, 30));
            canvas.drawRoundRect(rect, dp(6), dp(6), badgeBgPaint);
            badgeTextPaint.setColor(accent);
            Paint.FontMetrics fm = badgeTextPaint.getFontMetrics();
            canvas.drawText(valStr, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, badgeTextPaint);

            labelPaint.setColor(grayColor);
            labelPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(SWIPE_LABELS[0], padX, dp(47), labelPaint);
            labelPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(SWIPE_LABELS[SWIPE_LABELS.length - 1], w - padX, dp(47), labelPaint);

            float trackLeft = padX;
            float trackRight = w - padX;
            float trackCy = dp(67);
            float trackH = dp(6f);
            float usable = Math.max(1f, trackRight - trackLeft);
            float progress = currentIndex / (float) (SWIPE_AMPLITUDES.length - 1);
            float thumbX = trackLeft + progress * usable;

            trackBgPaint.setColor(ColorUtils.setAlphaComponent(grayColor, 55));
            rect.set(trackLeft, trackCy - trackH / 2f, trackRight, trackCy + trackH / 2f);
            canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackBgPaint);

            trackActivePaint.setColor(accent);
            float activeRight = Math.max(trackLeft, thumbX - dp(6));
            if (activeRight > trackLeft) {
                rect.set(trackLeft, trackCy - trackH / 2f, activeRight, trackCy + trackH / 2f);
                canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackActivePaint);
            }

            // MD3 stop dots
            for (int i = 0; i < SWIPE_AMPLITUDES.length; i++) {
                float sx = trackLeft + (i / (float) (SWIPE_AMPLITUDES.length - 1)) * usable;
                if (Math.abs(sx - thumbX) < dp(8)) continue;
                tickPaint.setColor(i < currentIndex
                        ? ColorUtils.setAlphaComponent(0xFFFFFFFF, 170)
                        : ColorUtils.setAlphaComponent(accent, 110));
                canvas.drawCircle(sx, trackCy, dp(1.8f), tickPaint);
            }

            thumbPaint.setColor(accent);
            float thumbW = dp(dragging ? 5.5f : 4f);
            float thumbH = dp(dragging ? 24f : 20f);
            rect.set(thumbX - thumbW / 2f, trackCy - thumbH / 2f, thumbX + thumbW / 2f, trackCy + thumbH / 2f);
            canvas.drawRoundRect(rect, thumbW / 2f, thumbW / 2f, thumbPaint);
        }

        private void updateFromX(float x) {
            float padX = dp(18);
            float usable = Math.max(1f, getWidth() - padX * 2f);
            float t = Math.max(0f, Math.min(1f, (x - padX) / usable));
            int nextIndex = Math.round(t * (SWIPE_AMPLITUDES.length - 1));
            nextIndex = Math.max(0, Math.min(SWIPE_AMPLITUDES.length - 1, nextIndex));
            if (nextIndex != currentIndex) {
                currentIndex = nextIndex;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                SharedSettings.swipeBackAmplitude.set(SWIPE_AMPLITUDES[currentIndex]);
                invalidate();
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                dragging = true;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                updateFromX(event.getX());
                invalidate();
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (dragging) {
                    updateFromX(event.getX());
                    return true;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (dragging) {
                    dragging = false;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    updateFromX(event.getX());
                    invalidate();
                    return true;
                }
            }
            return super.onTouchEvent(event);
        }
    }
}
