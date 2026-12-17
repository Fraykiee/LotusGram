package org.telegram.ui.Components.lotus;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.AndroidUtilities.lerp;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.math.MathUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.audioinfo.AudioInfo;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.LineProgressView;
import org.telegram.ui.Components.MarqueeTextView;
import org.telegram.ui.Components.PlayPauseDrawable;
import org.telegram.utils.lotus.LotusBeatEngine;
import org.telegram.utils.lotus.LotusLyricsHelper;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen modern music player UI for LotusGram matching the rounded-card aesthetic
 * with ambient artwork glow, slim vertical-thumb scrubber, squircle transport controls,
 * speed pill, quote/lyrics drawer, and playlist toggle.
 */
public class LotusModernPlayerView extends FrameLayout {

    public interface Delegate {
        void onCloseClick();
        void onMoreClick(View anchor);
        void onQueueClick();
        void onLyricsClick();
        void onArtistClick(String artist);
        void onHeartClick();
        void onPlayPauseClick();
        void onPrevClick();
        void onNextClick();
        void onShuffleClick();
        void onRepeatClick();
        void onSpeedClick();
        void onSpeedLongClick(View anchor);
        void onSeekDrag(boolean stop, float progress);
    }

    private final Delegate delegate;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowTopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowBottomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int ambientColor = 0xFF282A34;
    private int targetAmbientColor = 0xFF282A34;
    private int ambientSecondaryColor = 0xFF3A2D46;
    private int targetSecondaryColor = 0xFF3A2D46;
    private int accentButtonColor = 0xFF4F78FF;
    private float glowPhase;
    private ValueAnimator ambientAnimator;
    private ValueAnimator glowPhaseAnimator;

    private final TextView playlistTitleView;
    private final TextView playlistSubView;
    private final GlyphButton moreBtn;

    private final FrameLayout artworkFrame;
    private final CoverPlaceholderView coverPlaceholder;
    private final BackupImageView coverImageView;

    private final FrameLayout inlineLyricsWrapper;
    private final ScrollView lyricsScrollView;
    private final LinearLayout lyricsLinesLayout;
    private final TextView lyricsStatusView;
    private ObjectAnimator lyricsScrollAnimator;

    private final LinearLayout body, timeRow, transportRow, bottomBar;
    private final FrameLayout artworkWrapper;
    private final ScrollView controlsPane;
    private final LinearLayout metaRow;
    private final FrameLayout miniCoverFrame;
    private final CoverPlaceholderView miniCoverPlaceholder;
    private final BackupImageView miniCoverImageView;
    private final MarqueeTextView trackTitleView;
    private final MarqueeTextView trackArtistView;
    private final HeartButton heartButton;

    private final SlimSeekBarView seekBarView;
    private final LineProgressView downloadProgressView;
    private final TextView timeLeftView;
    private final TextView timeRightView;

    private final ToggleIconButton shuffleButton;
    private final CircleTransportButton prevButton;
    private final PlayPauseSquircleButton playPauseButton;
    private final CircleTransportButton nextButton;
    private final ToggleIconButton repeatButton;

    private final TextView speedPillView;
    private final GlyphButton lyricsButton;
    private final GlyphButton queueButton;

    private int topInset;
    private int bottomInset;
    private Bitmap lastSampledBitmap;
    private LinearGradient staticGradient;
    private int staticGradientHeight, staticGradientColor;
    private boolean playingState = true;
    private float artworkBaseScale = 1.0f;
    private float animatedPlayCoverScale = 1.0f;
    private ValueAnimator playCoverScaleAnimator;
    private boolean coverDragging = false;
    private int pendingTrackDirection = 0;
    private boolean firstTrackBound = false;
    private String lastSpeedLabel = "1x";

    private boolean lyricsMode = false;
    private String loadedLyricsKey = "";
    private String activeTrackKey = "";
    private boolean lyricsLoading = false;
    private LotusLyricsHelper.LyricsResult loadedLyricsResult;
    private final List<LotusLyricLineView> lyricLineViews = new ArrayList<>();
    private int activeLyricIndex = -1;
    private long lastUserLyricsScrollMs = 0L;
    private int currentDurationSec = 0;

    private int currentAccount;
    private MessageObject currentMessageObject;
    private String currentRawTitle = "";
    private String currentRawArtist = "";

    public LotusModernPlayerView(@NonNull Context context, @NonNull Delegate delegate) {
        super(context);
        this.delegate = delegate;
        setWillNotDraw(false);
        setClickable(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // 1. Header bar
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), 0, dp(12), 0);
        root.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 56));

        GlyphButton closeBtn = new GlyphButton(context, GlyphButton.TYPE_CHEVRON_DOWN);
        closeBtn.setContentDescription(LocaleController.getString(R.string.Close));
        closeBtn.setOnClickListener(v -> delegate.onCloseClick());
        header.addView(closeBtn, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL));

        LinearLayout headerCenter = new LinearLayout(context);
        headerCenter.setOrientation(LinearLayout.VERTICAL);
        headerCenter.setGravity(Gravity.CENTER);
        header.addView(headerCenter, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 8, 0, 8, 0));

        playlistTitleView = new TextView(context);
        playlistTitleView.setTextColor(Color.WHITE);
        playlistTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        playlistTitleView.setTypeface(AndroidUtilities.bold());
        playlistTitleView.setGravity(Gravity.CENTER);
        playlistTitleView.setSingleLine(true);
        playlistTitleView.setEllipsize(TextUtils.TruncateAt.END);
        headerCenter.addView(playlistTitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        playlistSubView = new TextView(context);
        playlistSubView.setTextColor(0x9EFFFFFF);
        playlistSubView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
        playlistSubView.setGravity(Gravity.CENTER);
        playlistSubView.setSingleLine(true);
        playlistSubView.setEllipsize(TextUtils.TruncateAt.END);
        headerCenter.addView(playlistSubView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 1, 0, 0));

        moreBtn = new GlyphButton(context, GlyphButton.TYPE_DOTS);
        moreBtn.setContentDescription(LocaleController.getString(R.string.AccDescrMoreOptions));
        moreBtn.setOnClickListener(delegate::onMoreClick);
        header.addView(moreBtn, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL));

        // 2. Hero Album Cover Container
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setBaselineAligned(false);
        root.addView(body, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));
        artworkWrapper = new FrameLayout(context);
        body.addView(artworkWrapper, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f, Gravity.CENTER, 24, 8, 24, 12));

        artworkFrame = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int availW = MeasureSpec.getSize(widthMeasureSpec);
                int availH = MeasureSpec.getSize(heightMeasureSpec);
                int side = Math.min(availW, availH);
                int spec = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
                super.onMeasure(spec, spec);
            }
        };
        artworkFrame.setElevation(dp(14));
        artworkWrapper.addView(artworkFrame, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));

        coverPlaceholder = new CoverPlaceholderView(context);
        artworkFrame.addView(coverPlaceholder, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        coverImageView = new BackupImageView(context);
        coverImageView.setRoundRadius(dp(22));
        coverImageView.setAspectFit(false);
        coverImageView.getImageReceiver().setDelegate((imageReceiver, set, thumb, memCache) -> {
            Bitmap bmp = imageReceiver.getBitmap();
            if (bmp != null && !bmp.isRecycled()) {
                coverPlaceholder.setVisibility(INVISIBLE);
                if (bmp != lastSampledBitmap) {
                    lastSampledBitmap = bmp;
                    updateAmbientFromBitmap(bmp);
                }
            } else {
                coverPlaceholder.setVisibility(VISIBLE);
            }
        });
        artworkFrame.addView(coverImageView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        final int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        artworkFrame.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private boolean draggingHorizontal;
            private VelocityTracker velocityTracker;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (velocityTracker == null) {
                    velocityTracker = VelocityTracker.obtain();
                }
                velocityTracker.addMovement(event);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        draggingHorizontal = false;
                        artworkFrame.animate().cancel();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (!draggingHorizontal && Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                            draggingHorizontal = true;
                            coverDragging = true;
                            if (getParent() != null) {
                                getParent().requestDisallowInterceptTouchEvent(true);
                            }
                        }
                        if (draggingHorizontal) {
                            float dampDx = dx * 0.85f;
                            float frac = Math.min(1f, Math.abs(dampDx) / dp(150));
                            artworkFrame.setTranslationX(dampDx);
                            artworkFrame.setRotation(MathUtils.clamp(dampDx / dp(32), -7f, 7f));
                            float s = animatedPlayCoverScale * (1f - frac * 0.08f);
                            artworkFrame.setScaleX(s);
                            artworkFrame.setScaleY(s);
                            artworkFrame.setAlpha(1f - frac * 0.25f);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        if (draggingHorizontal) {
                            velocityTracker.computeCurrentVelocity(1000);
                            float vx = velocityTracker.getXVelocity();
                            float dx = artworkFrame.getTranslationX();
                            boolean trigger = event.getActionMasked() == MotionEvent.ACTION_UP
                                    && (Math.abs(dx) > dp(76) || Math.abs(vx) > dp(520));
                            if (trigger) {
                                final boolean next = dx < 0 || (Math.abs(dx) <= dp(24) && vx < 0);
                                pendingTrackDirection = next ? 1 : -1;
                                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                                float flyX = (next ? -1f : 1f) * dp(210);
                                artworkFrame.animate()
                                        .translationX(flyX)
                                        .rotation(next ? -8f : 8f)
                                        .alpha(0f)
                                        .scaleX(animatedPlayCoverScale * 0.85f)
                                        .scaleY(animatedPlayCoverScale * 0.85f)
                                        .setDuration(170)
                                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                                        .withEndAction(() -> {
                                            coverDragging = false;
                                            artworkFrame.setTranslationX(0f);
                                            artworkFrame.setRotation(0f);
                                            artworkFrame.setAlpha(1f);
                                            if (next) {
                                                delegate.onNextClick();
                                            } else {
                                                delegate.onPrevClick();
                                            }
                                        }).start();
                            } else {
                                artworkFrame.animate()
                                        .translationX(0f)
                                        .rotation(0f)
                                        .alpha(1f)
                                        .scaleX(animatedPlayCoverScale)
                                        .scaleY(animatedPlayCoverScale)
                                        .setDuration(290)
                                        .setInterpolator(new OvershootInterpolator(1.25f))
                                        .withEndAction(() -> coverDragging = false)
                                        .start();
                            }
                        } else {
                            coverDragging = false;
                        }
                        if (velocityTracker != null) {
                            velocityTracker.recycle();
                            velocityTracker = null;
                        }
                        return true;
                    }
                }
                return false;
            }
        });

        // Inline synced/plain lyrics stage sharing the flexible center region
        inlineLyricsWrapper = new FrameLayout(context);
        inlineLyricsWrapper.setVisibility(GONE);
        inlineLyricsWrapper.setAlpha(0f);
        GradientDrawable lyricsScrim = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x64000000, 0x30000000, 0x64000000}
        );
        lyricsScrim.setCornerRadius(dp(20));
        lyricsScrim.setStroke(1, 0x24FFFFFF);
        inlineLyricsWrapper.setBackground(lyricsScrim);
        artworkWrapper.addView(inlineLyricsWrapper, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        lyricsScrollView = new ScrollView(context) {
            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) {
                    lastUserLyricsScrollMs = SystemClock.uptimeMillis();
                }
                return super.onTouchEvent(ev);
            }
        };
        lyricsScrollView.setVerticalScrollBarEnabled(false);
        lyricsScrollView.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        lyricsScrollView.setVerticalFadingEdgeEnabled(true);
        lyricsScrollView.setFadingEdgeLength(dp(42));
        lyricsScrollView.setClipChildren(false);
        lyricsScrollView.setClipToPadding(false);
        inlineLyricsWrapper.addView(lyricsScrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        lyricsLinesLayout = new LinearLayout(context);
        lyricsLinesLayout.setOrientation(LinearLayout.VERTICAL);
        lyricsLinesLayout.setClipChildren(false);
        lyricsLinesLayout.setClipToPadding(false);
        lyricsLinesLayout.setPadding(dp(14), dp(42), dp(14), dp(52));
        lyricsScrollView.addView(lyricsLinesLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        lyricsStatusView = new TextView(context);
        lyricsStatusView.setTextColor(0x99FFFFFF);
        lyricsStatusView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        lyricsStatusView.setGravity(Gravity.CENTER);
        lyricsStatusView.setPadding(dp(16), dp(16), dp(16), dp(16));
        inlineLyricsWrapper.addView(lyricsStatusView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));

        // Keep a usable artwork/lyrics area even in a short split-screen window.
        controlsPane = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                if (body.getOrientation() == LinearLayout.VERTICAL) {
                    int available = MeasureSpec.getSize(heightSpec);
                    int reserve = Math.min(dp(140), available / 3);
                    heightSpec = MeasureSpec.makeMeasureSpec(available - reserve, MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        controlsPane.setFillViewport(true);
        controlsPane.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        body.addView(controlsPane, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controlsPane.addView(controls, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        // 3. Track Title / Artist + Heart Row (morphs to compact header when inline lyrics active)
        this.metaRow = new LinearLayout(context);
        this.metaRow.setOrientation(LinearLayout.HORIZONTAL);
        this.metaRow.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(this.metaRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 4, 18, 12));

        miniCoverFrame = new FrameLayout(context);
        miniCoverFrame.setVisibility(GONE);
        miniCoverFrame.setAlpha(0f);
        miniCoverFrame.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            setLyricsMode(false, true);
        });
        this.metaRow.addView(miniCoverFrame, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));

        miniCoverPlaceholder = new CoverPlaceholderView(context);
        miniCoverPlaceholder.setSmallMode(true);
        miniCoverFrame.addView(miniCoverPlaceholder, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        miniCoverImageView = new BackupImageView(context);
        miniCoverImageView.setRoundRadius(dp(9));
        miniCoverImageView.setAspectFit(false);
        miniCoverFrame.addView(miniCoverImageView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        LinearLayout metaTextCol = new LinearLayout(context);
        metaTextCol.setOrientation(LinearLayout.VERTICAL);
        this.metaRow.addView(metaTextCol, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL, 0, 0, 10, 0));

        trackTitleView = new MarqueeTextView(context);
        trackTitleView.setTextColor(Color.WHITE);
        trackTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20.5f);
        trackTitleView.setTypeface(AndroidUtilities.bold());
        trackTitleView.setSingleLine(true);
        trackTitleView.setEllipsize(TextUtils.TruncateAt.END);
        metaTextCol.addView(trackTitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        trackArtistView = new MarqueeTextView(context);
        trackArtistView.setTextColor(0xA6FFFFFF);
        trackArtistView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
        trackArtistView.setSingleLine(true);
        trackArtistView.setEllipsize(TextUtils.TruncateAt.END);
        trackArtistView.setOnClickListener(v -> {
            CharSequence txt = trackArtistView.getText();
            if (!TextUtils.isEmpty(txt)) {
                delegate.onArtistClick(txt.toString());
            }
        });
        metaTextCol.addView(trackArtistView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

        heartButton = new HeartButton(context);
        heartButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            delegate.onHeartClick();
        });
        this.metaRow.addView(heartButton, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL));

        // 4. Scrubber + Time Row
        FrameLayout scrubberContainer = new FrameLayout(context);
        controls.addView(scrubberContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 34, 18, 0, 18, 0));

        seekBarView = new SlimSeekBarView(context, delegate);
        lyricsScrollView.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (lyricsMode && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                syncActiveLyricLine((int) (seekBarView.getProgress() * currentDurationSec * 1000f), true);
            }
        });
        scrubberContainer.addView(seekBarView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        downloadProgressView = new LineProgressView(context);
        downloadProgressView.setProgressColor(Color.WHITE);
        downloadProgressView.setBackColor(0x2EFFFFFF);
        downloadProgressView.setVisibility(INVISIBLE);
        scrubberContainer.addView(downloadProgressView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 3, Gravity.CENTER_VERTICAL, 6, 0, 6, 0));

        timeRow = new LinearLayout(context);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        controls.addView(timeRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 0, 24, 14));

        timeLeftView = new TextView(context);
        timeLeftView.setTextColor(0x96FFFFFF);
        timeLeftView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        timeLeftView.setText("0:00");
        timeRow.addView(timeLeftView, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        timeRightView = new TextView(context);
        timeRightView.setTextColor(0x96FFFFFF);
        timeRightView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f);
        timeRightView.setText("-:--");
        timeRightView.setGravity(Gravity.RIGHT);
        timeRow.addView(timeRightView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        // 5. Transport Controls Row
        transportRow = new LinearLayout(context);
        transportRow.setOrientation(LinearLayout.HORIZONTAL);
        transportRow.setGravity(Gravity.CENTER);
        controls.addView(transportRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 74, 16, 4, 16, 18));

        shuffleButton = new ToggleIconButton(context, R.drawable.player_new_shuffle);
        shuffleButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            shuffleButton.playTapBounce();
            delegate.onShuffleClick();
        });
        transportRow.addView(shuffleButton, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL, 0, 0, 12, 0));

        prevButton = new CircleTransportButton(context, true);
        prevButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            pendingTrackDirection = -1;
            prevButton.playKickAnimation();
            delegate.onPrevClick();
        });
        transportRow.addView(prevButton, LayoutHelper.createLinear(54, 54, Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

        playPauseButton = new PlayPauseSquircleButton(context);
        playPauseButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            delegate.onPlayPauseClick();
        });
        transportRow.addView(playPauseButton, LayoutHelper.createLinear(76, 62, Gravity.CENTER_VERTICAL));

        nextButton = new CircleTransportButton(context, false);
        nextButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            pendingTrackDirection = 1;
            nextButton.playKickAnimation();
            delegate.onNextClick();
        });
        transportRow.addView(nextButton, LayoutHelper.createLinear(54, 54, Gravity.CENTER_VERTICAL, 14, 0, 0, 0));

        repeatButton = new ToggleIconButton(context, R.drawable.player_new_repeatall);
        repeatButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            repeatButton.playTapBounce();
            delegate.onRepeatClick();
        });
        transportRow.addView(repeatButton, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL, 12, 0, 0, 0));

        // 6. Bottom Utility Bar (Speed Pill left, Split Quote+Queue Pill right)
        bottomBar = new LinearLayout(context);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(bottomBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 24, 4, 24, 18));

        speedPillView = new TextView(context);
        speedPillView.setTextColor(Color.WHITE);
        speedPillView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        speedPillView.setTypeface(AndroidUtilities.bold());
        speedPillView.setGravity(Gravity.CENTER);
        speedPillView.setMinWidth(dp(48));
        speedPillView.setPadding(dp(12), 0, dp(12), 0);
        speedPillView.setText("1x");
        speedPillView.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(17), 0x12FFFFFF, 0x32FFFFFF));
        speedPillView.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            delegate.onSpeedClick();
        });
        speedPillView.setOnLongClickListener(v -> {
            delegate.onSpeedLongClick(v);
            return true;
        });

        FrameLayout speedOutlineFrame = new FrameLayout(context);
        speedOutlineFrame.setBackground(new PillStrokeDrawable(dp(17), dpf2(1.2f), 0x5EFFFFFF, 0x10FFFFFF));
        speedOutlineFrame.addView(speedPillView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 34));
        bottomBar.addView(speedOutlineFrame, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 34, Gravity.CENTER_VERTICAL));

        View spacer = new View(context);
        bottomBar.addView(spacer, LayoutHelper.createLinear(0, 1, 1f));

        LinearLayout splitGroup = new LinearLayout(context);
        splitGroup.setOrientation(LinearLayout.HORIZONTAL);
        splitGroup.setGravity(Gravity.CENTER_VERTICAL);
        splitGroup.setBackground(Theme.createRoundRectDrawable(dp(18), 0x22FFFFFF));
        bottomBar.addView(splitGroup, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 38, Gravity.CENTER_VERTICAL));

        lyricsButton = new GlyphButton(context, GlyphButton.TYPE_QUOTE);
        lyricsButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            delegate.onLyricsClick();
        });
        splitGroup.addView(lyricsButton, LayoutHelper.createLinear(48, 38));

        View splitDivider = new View(context);
        splitDivider.setBackgroundColor(0x24FFFFFF);
        splitGroup.addView(splitDivider, LayoutHelper.createLinear(1, 18, Gravity.CENTER_VERTICAL));

        queueButton = new GlyphButton(context, GlyphButton.TYPE_QUEUE);
        queueButton.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            delegate.onQueueClick();
        });
        splitGroup.addView(queueButton, LayoutHelper.createLinear(48, 38));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
        int height = MeasureSpec.getSize(heightMeasureSpec) - getPaddingTop() - getPaddingBottom();
        boolean wide = width > height && width >= dp(560);
        boolean compact = height < dp(500);
        body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        // Update the existing views before measuring so track, seek and lyrics state survive rotation.
        LinearLayout.LayoutParams art = (LinearLayout.LayoutParams) artworkWrapper.getLayoutParams();
        art.width = wide ? Math.min((int) (width * .44f), width - dp(340)) : LayoutHelper.MATCH_PARENT;
        art.height = wide ? LayoutHelper.MATCH_PARENT : 0;
        art.weight = wide ? 0f : 1f;
        art.setMargins(dp(wide ? 16 : 24), dp(8), dp(wide ? 4 : 24), dp(12));
        LinearLayout.LayoutParams pane = (LinearLayout.LayoutParams) controlsPane.getLayoutParams();
        pane.width = wide ? 0 : LayoutHelper.MATCH_PARENT;
        pane.height = wide ? LayoutHelper.MATCH_PARENT : LayoutHelper.WRAP_CONTENT;
        pane.weight = wide ? 1f : 0f;

        ((LinearLayout.LayoutParams) metaRow.getLayoutParams()).bottomMargin = dp(compact ? 2 : 12);
        ((LinearLayout.LayoutParams) timeRow.getLayoutParams()).bottomMargin = dp(compact ? 2 : 14);
        LinearLayout.LayoutParams transport = (LinearLayout.LayoutParams) transportRow.getLayoutParams();
        transport.height = dp(compact ? 64 : 74);
        transport.setMargins(0, dp(compact ? 0 : 4), 0, dp(compact ? 4 : 18));
        ((LinearLayout.LayoutParams) bottomBar.getLayoutParams()).bottomMargin = dp(compact ? 4 : 18);
        int paneWidth = wide ? width - art.width - art.leftMargin - art.rightMargin : width;
        int gap = Math.max(0, (paneWidth - dp(272) - 5) / 4);
        ((LinearLayout.LayoutParams) shuffleButton.getLayoutParams()).rightMargin = Math.min(dp(12), gap);
        ((LinearLayout.LayoutParams) prevButton.getLayoutParams()).rightMargin = Math.min(dp(14), gap);
        ((LinearLayout.LayoutParams) nextButton.getLayoutParams()).leftMargin = Math.min(dp(14), gap);
        ((LinearLayout.LayoutParams) repeatButton.getLayoutParams()).leftMargin = Math.min(dp(12), gap);
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    public void setSystemInsets(int top, int bottom) {
        if (this.topInset != top || this.bottomInset != bottom) {
            this.topInset = top;
            this.bottomInset = bottom;
            setPadding(0, top, 0, bottom);
        }
    }

    public void setHeader(CharSequence playlistTitle, int trackNum, int totalTracks) {
        playlistTitleView.setText(!TextUtils.isEmpty(playlistTitle) ? playlistTitle : LocaleController.getString(R.string.AttachMusic));
        if (totalTracks > 1 && trackNum >= 1) {
            playlistSubView.setVisibility(VISIBLE);
            playlistSubView.setText(LocaleController.formatString(R.string.LotusPlayerTrackOf, trackNum, totalTracks));
        } else {
            playlistSubView.setVisibility(GONE);
        }
    }

    private boolean coverTransitionRunning = false;

    public void setTrackInfo(String title, String author, boolean isPlaying, boolean canSaveProfile, boolean isSavedInProfile) {
        trackTitleView.setText(!TextUtils.isEmpty(title) ? title : LocaleController.getString(R.string.AudioUnknownTitle));
        trackArtistView.setText(!TextUtils.isEmpty(author) ? author : LocaleController.getString(R.string.AudioUnknownArtist));

        playPauseButton.setPlaying(isPlaying, true);
        seekBarView.setPlaying(isPlaying);
        updateGlowAnimationState(isPlaying);
        if (this.playingState != isPlaying) {
            this.playingState = isPlaying;
            artworkBaseScale = isPlaying ? 1.0f : 0.89f;
            if (playCoverScaleAnimator != null) {
                playCoverScaleAnimator.cancel();
            }
            if (isAttachedToWindow()) {
                playCoverScaleAnimator = ValueAnimator.ofFloat(animatedPlayCoverScale, artworkBaseScale);
                playCoverScaleAnimator.setDuration(320L);
                playCoverScaleAnimator.setInterpolator(isPlaying ? new OvershootInterpolator(1.25f) : CubicBezierInterpolator.EASE_OUT_QUINT);
                playCoverScaleAnimator.addUpdateListener(a -> {
                    animatedPlayCoverScale = (float) a.getAnimatedValue();
                    if (!lyricsMode && !coverDragging && !coverTransitionRunning) {
                        artworkFrame.setScaleX(animatedPlayCoverScale);
                        artworkFrame.setScaleY(animatedPlayCoverScale);
                    }
                });
                playCoverScaleAnimator.start();
            } else {
                animatedPlayCoverScale = artworkBaseScale;
            }
            artworkFrame.setElevation(isPlaying ? dp(18) : dp(6));
            invalidate();
        }

        heartButton.setVisibility(canSaveProfile ? VISIBLE : GONE);
        heartButton.setLiked(isSavedInProfile, true);
    }

    public void setTrackContext(int account, MessageObject messageObject, String title, String author, int durationSec) {
        this.currentAccount = account;
        this.currentMessageObject = messageObject;
        this.currentRawTitle = title != null ? title : "";
        this.currentRawArtist = author != null ? author : "";
        this.currentDurationSec = Math.max(0, durationSec);
        long msgId = messageObject != null ? messageObject.getId() : 0L;
        String key = account + ":" + msgId + ":" + currentRawTitle + ":" + currentRawArtist;
        if (!TextUtils.equals(activeTrackKey, key)) {
            activeTrackKey = key;
            loadedLyricsKey = "";
            loadedLyricsResult = null;
            activeLyricIndex = -1;
            lastUserLyricsScrollMs = 0L;
            if (lyricsScrollAnimator != null) {
                lyricsScrollAnimator.cancel();
            }
            lyricsScrollView.scrollTo(0, 0);
            if (firstTrackBound) {
                int dir = pendingTrackDirection;
                pendingTrackDirection = 0;
                animateTrackSwitch(dir);
            } else {
                firstTrackBound = true;
                pendingTrackDirection = 0;
            }
            if (lyricsMode) {
                ensureLyricsLoaded();
            }
        }
    }

    private void animateTrackSwitch(int dir) {
        if (!isAttachedToWindow()) {
            return;
        }
        float slideOffset = dir != 0 ? dir * dp(44) : 0f;
        float textSlideOffset = dir != 0 ? dir * dp(26) : 0f;

        if (!lyricsMode && artworkFrame.getVisibility() == VISIBLE) {
            coverTransitionRunning = true;
            artworkFrame.animate().cancel();
            artworkFrame.setAlpha(0f);
            artworkFrame.setTranslationX(slideOffset);
            artworkFrame.setRotation(dir != 0 ? dir * 2.5f : 0f);
            artworkFrame.setScaleX(animatedPlayCoverScale * 0.88f);
            artworkFrame.setScaleY(animatedPlayCoverScale * 0.88f);
            artworkFrame.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .rotation(0f)
                    .scaleX(animatedPlayCoverScale)
                    .scaleY(animatedPlayCoverScale)
                    .setDuration(340L)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .withEndAction(() -> coverTransitionRunning = false)
                    .start();
        } else if (miniCoverFrame.getVisibility() == VISIBLE) {
            miniCoverFrame.animate().cancel();
            miniCoverFrame.setRotation(0f);
            miniCoverFrame.setScaleX(0.76f);
            miniCoverFrame.setScaleY(0.76f);
            miniCoverFrame.setAlpha(0.3f);
            miniCoverFrame.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(280L)
                    .setInterpolator(new OvershootInterpolator(1.25f))
                    .start();
        }

        trackTitleView.animate().cancel();
        trackTitleView.setAlpha(0f);
        trackTitleView.setTranslationX(textSlideOffset);
        trackTitleView.setTranslationY(dir == 0 ? dp(8) : 0f);
        trackTitleView.animate()
                .alpha(1f)
                .translationX(0f)
                .translationY(0f)
                .setDuration(280L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start();

        trackArtistView.animate().cancel();
        trackArtistView.setAlpha(0f);
        trackArtistView.setTranslationX(textSlideOffset);
        trackArtistView.setTranslationY(dir == 0 ? dp(8) : 0f);
        trackArtistView.animate()
                .alpha(1f)
                .translationX(0f)
                .translationY(0f)
                .setStartDelay(45L)
                .setDuration(280L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                .start();
    }

    public boolean isLyricsMode() {
        return lyricsMode;
    }

    public void toggleLyricsMode() {
        setLyricsMode(!lyricsMode, true);
    }

    public void setLyricsMode(boolean enabled, boolean animated) {
        if (this.lyricsMode == enabled) {
            return;
        }
        this.lyricsMode = enabled;
        lyricsButton.setActiveAccent(enabled, accentButtonColor);

        if (enabled) {
            inlineLyricsWrapper.setVisibility(VISIBLE);
            miniCoverFrame.setVisibility(VISIBLE);
            ensureLyricsLoaded();
            trackTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f);
            trackArtistView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
            if (animated) {
                coverTransitionRunning = true;
                artworkFrame.animate().cancel();
                artworkFrame.animate().alpha(0f).scaleX(0.82f).scaleY(0.82f).translationY(dp(18)).setDuration(260)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .withEndAction(() -> {
                            coverTransitionRunning = false;
                            artworkFrame.setTranslationY(0f);
                            if (lyricsMode) artworkFrame.setVisibility(GONE);
                        }).start();
                inlineLyricsWrapper.animate().cancel();
                inlineLyricsWrapper.setAlpha(0f);
                inlineLyricsWrapper.setTranslationY(dp(24));
                inlineLyricsWrapper.animate().alpha(1f).translationY(0f).setDuration(320)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT).start();
                miniCoverFrame.animate().cancel();
                miniCoverFrame.setAlpha(0f);
                miniCoverFrame.setRotation(-12f);
                miniCoverFrame.setScaleX(0.68f);
                miniCoverFrame.setScaleY(0.68f);
                miniCoverFrame.animate().rotation(0f).alpha(1f).scaleX(1f).scaleY(1f).setDuration(420)
                        .setInterpolator(new OvershootInterpolator(1.25f)).start();
            } else {
                artworkFrame.setVisibility(GONE);
                artworkFrame.setAlpha(0f);
                inlineLyricsWrapper.setAlpha(1f);
                inlineLyricsWrapper.setTranslationY(0f);
                miniCoverFrame.setRotation(0f);
                miniCoverFrame.setAlpha(1f);
                miniCoverFrame.setScaleX(1f);
                miniCoverFrame.setScaleY(1f);
            }
        } else {
            artworkFrame.setVisibility(VISIBLE);
            trackTitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20.5f);
            trackArtistView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
            if (animated) {
                inlineLyricsWrapper.animate().cancel();
                inlineLyricsWrapper.animate().alpha(0f).translationY(dp(18)).setDuration(220)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .withEndAction(() -> {
                            if (!lyricsMode) inlineLyricsWrapper.setVisibility(GONE);
                        }).start();
                miniCoverFrame.animate().cancel();
                miniCoverFrame.animate().alpha(0f).scaleX(0.68f).scaleY(0.68f).setDuration(190)
                        .withEndAction(() -> {
                            if (!lyricsMode) miniCoverFrame.setVisibility(GONE);
                        }).start();
                coverTransitionRunning = true;
                artworkFrame.animate().cancel();
                artworkFrame.setAlpha(0f);
                artworkFrame.setTranslationX(0f);
                artworkFrame.setRotation(-4f);
                artworkFrame.setTranslationY(dp(14));
                artworkFrame.setScaleX(animatedPlayCoverScale * 0.85f);
                artworkFrame.setScaleY(animatedPlayCoverScale * 0.85f);
                artworkFrame.animate().rotation(0f).alpha(1f).translationY(0f).scaleX(animatedPlayCoverScale).scaleY(animatedPlayCoverScale).setDuration(410)
                        .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                        .withEndAction(() -> coverTransitionRunning = false)
                        .start();
            } else {
                inlineLyricsWrapper.setVisibility(GONE);
                inlineLyricsWrapper.setAlpha(0f);
                miniCoverFrame.setVisibility(GONE);
                artworkFrame.setAlpha(1f);
                artworkFrame.setTranslationY(0f);
                artworkFrame.setScaleX(animatedPlayCoverScale);
                artworkFrame.setScaleY(animatedPlayCoverScale);
            }
        }
    }

    private void ensureLyricsLoaded() {
        final String keySnapshot = activeTrackKey;
        if (TextUtils.equals(loadedLyricsKey, keySnapshot) && loadedLyricsResult != null) {
            renderLyricsResult(loadedLyricsResult);
            return;
        }
        lyricsLinesLayout.removeAllViews();
        lyricLineViews.clear();
        activeLyricIndex = -1;
        lyricsStatusView.setVisibility(VISIBLE);
        lyricsStatusView.setAlpha(0f);
        lyricsStatusView.setText(LocaleController.getString(R.string.LotusPlayerLyricsSearching));
        lyricsStatusView.animate().alpha(1f).setDuration(200).start();
        lyricsLoading = true;

        final int acc = currentAccount;
        final MessageObject msg = currentMessageObject;
        final String t = currentRawTitle;
        final String a = currentRawArtist;
        final int dur = currentDurationSec;

        Utilities.globalQueue.postRunnable(() -> {
            final LotusLyricsHelper.LyricsResult res = LotusLyricsHelper.resolveLyrics(acc, msg, t, a, dur);
            AndroidUtilities.runOnUIThread(() -> {
                if (!TextUtils.equals(keySnapshot, activeTrackKey)) {
                    return;
                }
                lyricsLoading = false;
                loadedLyricsKey = keySnapshot;
                loadedLyricsResult = res;
                renderLyricsResult(res);
            });
        });
    }

    private void renderLyricsResult(LotusLyricsHelper.LyricsResult res) {
        lyricsLinesLayout.removeAllViews();
        lyricLineViews.clear();
        activeLyricIndex = -1;

        if (res == null || ((res.syncedLines == null || res.syncedLines.isEmpty()) && TextUtils.isEmpty(res.plainText))) {
            lyricsStatusView.setVisibility(VISIBLE);
            lyricsStatusView.setTextColor(0xD8FFFFFF);
            lyricsStatusView.setText(LocaleController.getString(R.string.LotusPlayerLyricsNotFound));
            return;
        }

        lyricsStatusView.setVisibility(GONE);
        final Context ctx = getContext();
        if (res.syncedLines != null && !res.syncedLines.isEmpty()) {
            for (int i = 0; i < res.syncedLines.size(); i++) {
                final LotusLyricsHelper.LyricLine line = res.syncedLines.get(i);
                LotusLyricLineView tv = new LotusLyricLineView(ctx);
                tv.setText(line.text);
                tv.setAccent(accentButtonColor);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f);
                tv.setTypeface(AndroidUtilities.bold());
                tv.setLineSpacing(dp(2), 1.14f);
                tv.setPivotX(0f);
                tv.setPadding(dp(2), dp(10), dp(16), dp(10));
                tv.setClickable(true);
                tv.setState(false, false, false);
                tv.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    if (currentDurationSec > 0) {
                        lastUserLyricsScrollMs = 0L;
                        float p = Math.max(0f, Math.min(1f, line.timeMs / (currentDurationSec * 1000f)));
                        delegate.onSeekDrag(true, p);
                    }
                });
                lyricsLinesLayout.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                lyricLineViews.add(tv);
            }
        } else {
            String[] lines = res.plainText.split("\\r?\\n");
            for (int i = 0; i < lines.length; i++) {
                String s = lines[i];
                TextView tv = new TextView(ctx);
                tv.setText(s);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20.5f);
                tv.setTypeface(AndroidUtilities.bold());
                tv.setLineSpacing(dp(2), 1.16f);
                tv.setTextColor(0xF2FFFFFF);
                tv.setPadding(dp(2), TextUtils.isEmpty(s.trim()) ? dp(6) : dp(8), dp(12), TextUtils.isEmpty(s.trim()) ? dp(6) : dp(8));
                if (i < 14) {
                    tv.setAlpha(0f);
                    tv.setTranslationY(dp(12));
                    tv.animate().alpha(1f).translationY(0f)
                            .setStartDelay(i * 20L)
                            .setDuration(260L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .start();
                }
                lyricsLinesLayout.addView(tv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            }
        }

        if (!TextUtils.isEmpty(res.source)) {
            TextView srcView = new TextView(ctx);
            srcView.setText(LocaleController.formatString("LotusPlayerLyricsSource", R.string.LotusPlayerLyricsSource, res.source));
            srcView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f);
            srcView.setTextColor(0x8AFFFFFF);
            srcView.setPadding(dp(2), dp(18), 0, dp(8));
            lyricsLinesLayout.addView(srcView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }

        lyricsScrollView.post(() -> {
            if (!lyricsMode) return;
            syncActiveLyricLine((int) (seekBarView.getProgress() * Math.max(1, currentDurationSec) * 1000f), true);
            LotusLyricLineView.reveal(lyricLineViews, lyricsScrollView);
        });
    }

    private void syncActiveLyricLine(int positionMs, boolean forceScroll) {
        if (!lyricsMode || loadedLyricsResult == null || loadedLyricsResult.syncedLines == null || loadedLyricsResult.syncedLines.isEmpty() || lyricLineViews.isEmpty()) {
            return;
        }
        int targetIdx = -1;
        final List<LotusLyricsHelper.LyricLine> lines = loadedLyricsResult.syncedLines;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).timeMs <= positionMs + 220) {
                targetIdx = i;
            } else {
                break;
            }
        }
        if (targetIdx == activeLyricIndex && !forceScroll) {
            return;
        }
        activeLyricIndex = targetIdx;
        final boolean animateLines = !forceScroll && isAttachedToWindow();
        for (int i = 0; i < lyricLineViews.size(); i++) {
            LotusLyricLineView tv = lyricLineViews.get(i);
            boolean active = (i == activeLyricIndex);
            boolean past = (activeLyricIndex >= 0 && i < activeLyricIndex);
            tv.setState(active, past, animateLines);
        }
        if (activeLyricIndex >= 0 && activeLyricIndex < lyricLineViews.size()
                && (forceScroll || SystemClock.uptimeMillis() - lastUserLyricsScrollMs > 3200L)) {
            final View activeView = lyricLineViews.get(activeLyricIndex);
            int viewH = lyricsScrollView.getHeight();
            if (viewH > 0) {
                int targetY = Math.max(0, Math.min(lyricsLinesLayout.getHeight() - viewH,
                        activeView.getTop() - (int) (viewH * 0.34f)));
                if (lyricsScrollAnimator != null) {
                    lyricsScrollAnimator.cancel();
                }
                if (forceScroll) {
                    lyricsScrollView.scrollTo(0, targetY);
                } else {
                    lyricsScrollAnimator = ObjectAnimator.ofInt(lyricsScrollView, "scrollY", lyricsScrollView.getScrollY(), targetY);
                    lyricsScrollAnimator.setDuration(460L);
                    lyricsScrollAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                    lyricsScrollAnimator.start();
                }
            }
        }
    }

    public void setSavedInProfile(boolean saved, boolean animated) {
        heartButton.setLiked(saved, animated);
    }

    public void setCover(MessageObject messageObject, AudioInfo audioInfo, ImageLocation thumbImageLocation) {
        if (audioInfo != null && audioInfo.getCover() != null) {
            coverImageView.setImageBitmap(audioInfo.getCover());
            miniCoverImageView.setImageBitmap(audioInfo.getCover());
            if (lastSampledBitmap != audioInfo.getCover()) {
                lastSampledBitmap = audioInfo.getCover();
                updateAmbientFromBitmap(lastSampledBitmap);
            }
            coverPlaceholder.setVisibility(INVISIBLE);
            miniCoverPlaceholder.setVisibility(INVISIBLE);
        } else if (messageObject != null) {
            String artworkUrl = messageObject.getArtworkUrl(false);
            if (!TextUtils.isEmpty(artworkUrl)) {
                coverImageView.setImage(ImageLocation.getForPath(artworkUrl), null, thumbImageLocation, null, null, 0, 1, messageObject);
                miniCoverImageView.setImage(ImageLocation.getForPath(artworkUrl), null, thumbImageLocation, null, null, 0, 1, messageObject);
                miniCoverPlaceholder.setVisibility(INVISIBLE);
            } else if (thumbImageLocation != null) {
                coverImageView.setImage(null, null, thumbImageLocation, null, null, 0, 1, messageObject);
                miniCoverImageView.setImage(null, null, thumbImageLocation, null, null, 0, 1, messageObject);
                miniCoverPlaceholder.setVisibility(INVISIBLE);
            } else {
                coverImageView.setImageDrawable(null);
                miniCoverImageView.setImageDrawable(null);
                coverPlaceholder.setVisibility(VISIBLE);
                miniCoverPlaceholder.setVisibility(VISIBLE);
                lastSampledBitmap = null;
                animateAmbientColor(0xFF282A34);
            }
        }
    }

    public void setProgress(float progress, float bufferedProgress, int elapsedSec, int durationSec) {
        this.currentDurationSec = Math.max(0, durationSec);
        if (!seekBarView.isDragging()) {
            seekBarView.setProgress(progress);
        }
        seekBarView.setBufferedProgress(bufferedProgress);
        timeLeftView.setText(AndroidUtilities.formatShortDuration(Math.max(0, elapsedSec)));
        timeRightView.setText(durationSec > 0 ? AndroidUtilities.formatShortDuration(durationSec) : "-:--");
        syncActiveLyricLine((int) (Math.max(0f, progress) * Math.max(1, durationSec) * 1000f), false);
    }

    public boolean isDraggingSeekBar() {
        return seekBarView.isDragging();
    }

    public float getSeekBarProgress() {
        return seekBarView.getProgress();
    }

    public void setDownloading(boolean downloading, float progress) {
        downloadProgressView.setVisibility(downloading ? VISIBLE : INVISIBLE);
        seekBarView.setVisibility(downloading ? INVISIBLE : VISIBLE);
        if (downloading) {
            downloadProgressView.setProgress(progress, true);
        }
        playPauseButton.setEnabled(!downloading);
    }

    public void setPlaybackSpeed(float speed) {
        String label = (Math.abs(speed - Math.round(speed)) < 0.05f)
                ? (Math.round(speed) + "x")
                : String.format(java.util.Locale.US, "%.1fx", speed);
        boolean changed = !TextUtils.equals(lastSpeedLabel, label);
        lastSpeedLabel = label;
        speedPillView.setText(label);
        if (changed && isAttachedToWindow()) {
            speedPillView.animate().cancel();
            speedPillView.setScaleX(1.16f);
            speedPillView.setScaleY(1.16f);
            speedPillView.animate().scaleX(1f).scaleY(1f).setDuration(240L)
                    .setInterpolator(new OvershootInterpolator(1.6f)).start();
        }
    }

    public void setModes(boolean shuffle, int repeatMode) {
        shuffleButton.setActive(shuffle);
        if (repeatMode == 2) {
            repeatButton.setIcon(R.drawable.player_new_repeatone);
            repeatButton.setActive(true);
        } else if (repeatMode == 1) {
            repeatButton.setIcon(R.drawable.player_new_repeatall);
            repeatButton.setActive(true);
        } else {
            repeatButton.setIcon(R.drawable.player_new_repeatall);
            repeatButton.setActive(false);
        }
    }

    private void updateGlowAnimationState(boolean playing) {
        boolean shouldAnimate = playing && SharedSettings.playerAmbientGlow.get() && isAttachedToWindow();
        if (shouldAnimate) {
            if (glowPhaseAnimator == null) {
                glowPhaseAnimator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
                glowPhaseAnimator.setDuration(6800L);
                glowPhaseAnimator.setRepeatCount(ValueAnimator.INFINITE);
                glowPhaseAnimator.setRepeatMode(ValueAnimator.RESTART);
                glowPhaseAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
                glowPhaseAnimator.addUpdateListener(a -> {
                    glowPhase = (float) a.getAnimatedValue();
                    invalidate();
                });
                glowPhaseAnimator.start();
            } else if (!glowPhaseAnimator.isRunning()) {
                glowPhaseAnimator.resume();
            }
        } else if (glowPhaseAnimator != null && glowPhaseAnimator.isRunning()) {
            glowPhaseAnimator.pause();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateGlowAnimationState(playingState);
        seekBarView.setPlaying(playingState);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        seekBarView.stopWaveAnimator();
        if (glowPhaseAnimator != null) {
            glowPhaseAnimator.cancel();
            glowPhaseAnimator = null;
        }
        if (playCoverScaleAnimator != null) {
            playCoverScaleAnimator.cancel();
            playCoverScaleAnimator = null;
        }
        if (lyricsScrollAnimator != null) {
            lyricsScrollAnimator.cancel();
            lyricsScrollAnimator = null;
        }
    }

    private void updateAmbientFromBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) {
            animateAmbientColors(0xFF282A34, 0xFF3A2D46, 0xFF4F78FF);
            return;
        }
        int extracted = org.telegram.utils.lotus.LotusMusicPalette.accent(bmp, 0xFF4F78FF);
        float[] hsl = new float[3];
        ColorUtils.colorToHSL(extracted, hsl);
        hsl[1] = Math.min(0.68f, Math.max(0.22f, hsl[1]));
        hsl[2] = Math.min(0.32f, Math.max(0.14f, hsl[2]));
        int primary = ColorUtils.HSLToColor(hsl);

        float[] hsl2 = new float[]{(hsl[0] + 34f) % 360f, Math.min(0.72f, hsl[1] + 0.08f), Math.min(0.28f, hsl[2] * 0.90f)};
        int secondary = ColorUtils.HSLToColor(hsl2);

        animateAmbientColors(primary, secondary, extracted);
    }

    private void animateAmbientColor(int target) {
        animateAmbientColors(target, ColorUtils.blendARGB(target, 0xFF3A2D46, 0.35f), 0xFF4F78FF);
    }

    private void animateAmbientColors(int targetPrimary, int targetSecondary, int targetBtn) {
        accentButtonColor = targetBtn;
        playPauseButton.setAccentColor(targetBtn);
        seekBarView.setAccent(targetBtn);
        for (LotusLyricLineView line : lyricLineViews) line.setAccent(targetBtn);
        if (lyricsButton != null && lyricsMode) {
            lyricsButton.setActiveAccent(true, targetBtn);
        }
        if (this.targetAmbientColor == targetPrimary && this.targetSecondaryColor == targetSecondary) return;
        this.targetAmbientColor = targetPrimary;
        this.targetSecondaryColor = targetSecondary;
        final int start1 = this.ambientColor;
        final int start2 = this.ambientSecondaryColor;
        if (ambientAnimator != null) {
            ambientAnimator.cancel();
        }
        ambientAnimator = ValueAnimator.ofFloat(0f, 1f);
        ambientAnimator.setDuration(480);
        ambientAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        ambientAnimator.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            ambientColor = ColorUtils.blendARGB(start1, targetAmbientColor, t);
            ambientSecondaryColor = ColorUtils.blendARGB(start2, targetSecondaryColor, t);
            invalidate();
        });
        ambientAnimator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        int base = 0xFF0C0D10;
        if (SharedSettings.playerAmbientGlow.get()) {
            LotusBeatEngine.pingConsumer();
            float beat = LotusBeatEngine.sampleBeat(playingState);
            float energy = LotusBeatEngine.getSmoothedEnergy();
            float waveMix = playingState ? (0.5f + 0.5f * (float) Math.sin(glowPhase)) : 0.25f;
            float colorPulse = Math.min(1f, waveMix * 0.55f + beat * 0.45f);
            int accentHighlight = ColorUtils.blendARGB(ambientSecondaryColor, accentButtonColor, 0.38f + beat * 0.42f);
            int livePrimary = ColorUtils.blendARGB(ambientColor, accentHighlight, colorPulse * 0.72f);
            int liveSecondary = ColorUtils.blendARGB(ambientSecondaryColor, ambientColor, colorPulse * 0.65f);

            int topBlend = ColorUtils.blendARGB(base, livePrimary, 0.54f + energy * 0.24f);
            bgPaint.setShader(new LinearGradient(0, 0, 0, h, topBlend, base, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, bgPaint);

            float dx1 = playingState ? (float) Math.cos(glowPhase) * w * (0.12f + energy * 0.08f) : 0f;
            float dy1 = playingState ? (float) Math.sin(glowPhase) * h * (0.05f + beat * 0.04f) : 0f;
            int alphaTop = (int) Math.min(235, (playingState ? 115f : 95f) + beat * 110f + energy * 35f);
            float radTop = Math.max(w, h) * (0.56f + beat * 0.20f);
            glowTopPaint.setShader(new RadialGradient(w * 0.5f + dx1, h * 0.34f + dy1, radTop,
                    ColorUtils.setAlphaComponent(livePrimary, alphaTop),
                    ColorUtils.setAlphaComponent(livePrimary, 0),
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, glowTopPaint);

            float dx2 = playingState ? (float) Math.sin(glowPhase * 0.7f) * w * (0.14f + energy * 0.08f) : 0f;
            int alphaBot = (int) Math.min(185, (playingState ? 58f : 42f) + beat * 95f + energy * 28f);
            float radBot = w * (0.72f + beat * 0.22f);
            glowBottomPaint.setShader(new RadialGradient(w * 0.5f - dx2, h * 0.88f, radBot,
                    ColorUtils.setAlphaComponent(liveSecondary, alphaBot),
                    ColorUtils.setAlphaComponent(liveSecondary, 0),
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, glowBottomPaint);

            playPauseButton.setBeatPulse(playingState ? beat : 0f);

            if (!lyricsMode && !coverDragging && !coverTransitionRunning && artworkFrame.getVisibility() == VISIBLE && artworkFrame.getAlpha() > 0.9f) {
                float beatScale = animatedPlayCoverScale * (playingState ? (1f + beat * 0.028f) : 1f);
                artworkFrame.setScaleX(beatScale);
                artworkFrame.setScaleY(beatScale);
            }
            if (playingState || beat > 0.004f) {
                postInvalidateOnAnimation();
            }
        } else {
            playPauseButton.setBeatPulse(0f);
            // Static cover tint without a continuous redraw when ambient animation is off.
            int top = ColorUtils.blendARGB(base, ambientColor, 0.68f);
            if (staticGradient == null || staticGradientHeight != h || staticGradientColor != top) {
                staticGradientHeight = h;
                staticGradientColor = top;
                staticGradient = new LinearGradient(0, 0, 0, h * 0.88f, top, base, Shader.TileMode.CLAMP);
            }
            bgPaint.setShader(staticGradient);
            canvas.drawRect(0, 0, w, h, bgPaint);
        }
    }

    // =========================================================================================
    // Subcomponents
    // =========================================================================================

    private static class PillStrokeDrawable extends android.graphics.drawable.Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radius;
        private final float strokeW;

        PillStrokeDrawable(float radius, float strokeW, int strokeColor, int fillColor) {
            this.radius = radius;
            this.strokeW = strokeW;
            fillPaint.setColor(fillColor);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(strokeW);
            strokePaint.setColor(strokeColor);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            float half = strokeW / 2f;
            rect.set(getBounds().left + half, getBounds().top + half, getBounds().right - half, getBounds().bottom - half);
            canvas.drawRoundRect(rect, radius, radius, fillPaint);
            canvas.drawRoundRect(rect, radius, radius, strokePaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private static class CoverPlaceholderView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint notePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private boolean smallMode;

        CoverPlaceholderView(Context context) {
            super(context);
            notePaint.setColor(0x45FFFFFF);
        }

        void setSmallMode(boolean small) {
            this.smallMode = small;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;
            bgPaint.setShader(new LinearGradient(0, 0, w, h, 0xFF23262F, 0xFF14151A, Shader.TileMode.CLAMP));
            rect.set(0, 0, w, h);
            float rad = smallMode ? dp(9) : dp(22);
            canvas.drawRoundRect(rect, rad, rad, bgPaint);

            float cx = w / 2f;
            float cy = h / 2f;
            float s = Math.min(w, h) * (smallMode ? 0.28f : 0.18f);
            canvas.drawCircle(cx - s * 0.45f, cy + s * 0.45f, s * 0.34f, notePaint);
            canvas.drawRect(cx - s * 0.18f, cy - s * 0.7f, cx - s * 0.04f, cy + s * 0.45f, notePaint);
            canvas.drawRect(cx - s * 0.18f, cy - s * 0.7f, cx + s * 0.55f, cy - s * 0.46f, notePaint);
        }
    }

    private static class SlimSeekBarView extends View {
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bufferPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Delegate delegate;

        private float progress;
        private float bufferedProgress;
        private boolean dragging;
        private float dragFactor;
        private boolean playing = true;
        private float waveAmplitude = 1f;
        private float wavePhase;
        private long lastFrameTimeNs;
        private ValueAnimator waveAmpAnimator;

        SlimSeekBarView(Context context, Delegate delegate) {
            super(context);
            this.delegate = delegate;
            trackPaint.setColor(0x30FFFFFF);
            bufferPaint.setColor(0x55FFFFFF);
            fillPaint.setColor(Color.WHITE);
            thumbPaint.setColor(Color.WHITE);
            thumbGlowPaint.setColor(0x40FFFFFF);
        }

        void setPlaying(boolean playing) {
            if (this.playing == playing) return;
            this.playing = playing;
            if (waveAmpAnimator != null) waveAmpAnimator.cancel();
            waveAmpAnimator = ValueAnimator.ofFloat(waveAmplitude, playing ? 1f : 0f);
            waveAmpAnimator.setDuration(260L);
            waveAmpAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            waveAmpAnimator.addUpdateListener(a -> {
                waveAmplitude = (float) a.getAnimatedValue();
                invalidate();
            });
            waveAmpAnimator.start();
            invalidate();
        }

        void stopWaveAnimator() {
            if (waveAmpAnimator != null) {
                waveAmpAnimator.cancel();
                waveAmpAnimator = null;
                waveAmplitude = playing ? 1f : 0f;
            }
        }

        void setAccent(int color) {
            fillPaint.setColor(ColorUtils.blendARGB(color, Color.WHITE, 0.46f));
            thumbGlowPaint.setColor(color);
            invalidate();
        }

        void setProgress(float progress) {
            this.progress = Math.max(0f, Math.min(1f, progress));
            invalidate();
        }

        void setBufferedProgress(float buffered) {
            this.bufferedProgress = Math.max(0f, Math.min(1f, buffered));
            invalidate();
        }

        boolean isDragging() {
            return dragging;
        }

        float getProgress() {
            return progress;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            long nowNs = System.nanoTime();
            float dt = lastFrameTimeNs != 0L ? Math.min(0.05f, (nowNs - lastFrameTimeNs) / 1_000_000_000f) : 0.016f;
            if (playing && lastFrameTimeNs != 0L) {
                wavePhase = (wavePhase + dt * 4.4f) % (float) (Math.PI * 2.0);
            }
            lastFrameTimeNs = nowNs;

            float targetDrag = dragging ? 1f : 0f;
            if (Math.abs(dragFactor - targetDrag) > 0.005f) {
                float step = dt / 0.16f;
                dragFactor = dragging ? Math.min(1f, dragFactor + step) : Math.max(0f, dragFactor - step);
            } else {
                dragFactor = targetDrag;
            }

            float pad = dp(6);
            float trackW = Math.max(1f, w - pad * 2f);
            float trackH = lerp(dpf2(3.3f), dpf2(4.8f), dragFactor);
            float cy = h / 2f;

            float thumbX = pad + trackW * progress;
            if (thumbX < pad + trackW) {
                rect.set(thumbX, cy - trackH / 2f, pad + trackW, cy + trackH / 2f);
                canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackPaint);
            }

            if (bufferedProgress > progress) {
                rect.set(thumbX, cy - trackH / 2f, pad + trackW * bufferedProgress, cy + trackH / 2f);
                canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, bufferPaint);
            }

            if (thumbX > pad + dp(1)) {
                LotusExpressiveEffects.drawWavyLine(
                        canvas, pad, thumbX - dp(2), cy, trackH,
                        dpf2(2.6f) * waveAmplitude * (1f - dragFactor), dp(26), wavePhase, fillPaint
                );
            }

            float tw = lerp(dpf2(3.8f), dpf2(5.4f), dragFactor);
            float th = lerp(dp(15), dp(21), dragFactor);
            if (dragFactor > 0.02f) {
                thumbGlowPaint.setAlpha((int) (72 * dragFactor));
                rect.set(thumbX - tw * 1.15f, cy - th * 0.62f, thumbX + tw * 1.15f, cy + th * 0.62f);
                canvas.drawRoundRect(rect, tw, tw, thumbGlowPaint);
            }
            rect.set(thumbX - tw / 2f, cy - th / 2f, thumbX + tw / 2f, cy + th / 2f);
            canvas.drawRoundRect(rect, tw / 2f, tw / 2f, thumbPaint);

            if ((playing || waveAmplitude > 0.02f || Math.abs(dragFactor - targetDrag) > 0.005f) && isAttachedToWindow()) {
                postInvalidateOnAnimation();
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float pad = dp(6);
            float trackW = Math.max(1f, getWidth() - pad * 2f);
            float p = Math.max(0f, Math.min(1f, (event.getX() - pad) / trackW));
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    progress = p;
                    delegate.onSeekDrag(false, progress);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        progress = p;
                        delegate.onSeekDrag(false, progress);
                        invalidate();
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        progress = p;
                        dragging = false;
                        delegate.onSeekDrag(true, progress);
                        invalidate();
                        return true;
                    }
                    break;
            }
            return super.onTouchEvent(event);
        }
    }

    private static class HeartButton extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private boolean liked;
        private float burstProgress = 0f;
        private ValueAnimator burstAnimator;

        HeartButton(Context context) {
            super(context);
            setClickable(true);
            setBackground(Theme.createSelectorDrawable(0x28FFFFFF, 1, dp(22)));
            ringPaint.setStyle(Paint.Style.STROKE);
        }

        void setLiked(boolean liked, boolean animated) {
            if (this.liked == liked) return;
            this.liked = liked;
            if (animated && isAttachedToWindow()) {
                animate().cancel();
                setScaleX(0.76f);
                setScaleY(0.76f);
                animate().scaleX(1f).scaleY(1f).setDuration(340L)
                        .setInterpolator(new OvershootInterpolator(2.4f)).start();
                if (liked) {
                    if (burstAnimator != null) burstAnimator.cancel();
                    burstProgress = 0f;
                    burstAnimator = ValueAnimator.ofFloat(0f, 1f);
                    burstAnimator.setDuration(380L);
                    burstAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
                    burstAnimator.addUpdateListener(a -> {
                        burstProgress = (float) a.getAnimatedValue();
                        invalidate();
                    });
                    burstAnimator.start();
                }
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f + dp(1);
            float r = dp(10.5f);

            if (burstProgress > 0.01f && burstProgress < 0.99f) {
                ringPaint.setColor(ColorUtils.setAlphaComponent(0xFFFF4D6D, (int) (180 * (1f - burstProgress))));
                ringPaint.setStrokeWidth(dpf2(2.2f) * (1f - burstProgress * 0.6f));
                canvas.drawCircle(cx, cy - dp(1), lerp(dp(6), dp(19), burstProgress), ringPaint);
            }

            path.reset();
            path.moveTo(cx, cy + r * 0.78f);
            path.cubicTo(cx - r * 1.25f, cy + r * 0.05f, cx - r * 1.15f, cy - r * 0.85f, cx - r * 0.48f, cy - r * 0.85f);
            path.cubicTo(cx - r * 0.15f, cy - r * 0.85f, cx, cy - r * 0.5f, cx, cy - r * 0.42f);
            path.cubicTo(cx, cy - r * 0.5f, cx + r * 0.15f, cy - r * 0.85f, cx + r * 0.48f, cy - r * 0.85f);
            path.cubicTo(cx + r * 1.15f, cy - r * 0.85f, cx + r * 1.25f, cy + r * 0.05f, cx, cy + r * 0.78f);
            path.close();

            if (liked) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFF4D6D);
                canvas.drawPath(path, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dpf2(1.9f));
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(0xD6FFFFFF);
                canvas.drawPath(path, paint);
            }
        }
    }

    private static class CircleTransportButton extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path triPath = new Path();
        private final boolean prev;
        private float kickOffset;
        private ValueAnimator kickAnimator;

        CircleTransportButton(Context context, boolean prev) {
            super(context);
            this.prev = prev;
            bgPaint.setColor(0x26FFFFFF);
            glyphPaint.setColor(Color.WHITE);
            glyphPaint.setStrokeJoin(Paint.Join.ROUND);
            setClickable(true);
            setBackground(Theme.createSelectorDrawable(0x36FFFFFF, 1, dp(27)));
        }

        void playKickAnimation() {
            if (kickAnimator != null) kickAnimator.cancel();
            final float peak = (prev ? -1f : 1f) * dp(4.5f);
            kickAnimator = ValueAnimator.ofFloat(0f, 1f);
            kickAnimator.setDuration(260L);
            kickAnimator.setInterpolator(new OvershootInterpolator(1.6f));
            kickAnimator.addUpdateListener(a -> {
                float t = (float) a.getAnimatedValue();
                kickOffset = peak * (float) Math.sin(Math.min(1f, t) * Math.PI);
                invalidate();
            });
            kickAnimator.start();
        }

        @Override
        public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            animate().cancel();
            animate().scaleX(pressed ? 0.88f : 1f).scaleY(pressed ? 0.88f : 1f)
                    .setDuration(pressed ? 90L : 220L)
                    .setInterpolator(pressed ? CubicBezierInterpolator.EASE_OUT : new OvershootInterpolator(1.8f))
                    .start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float rad = Math.min(cx, cy) - dp(1);
            canvas.drawCircle(cx, cy, rad, bgPaint);

            float gcx = cx + kickOffset;
            float s = dp(8.5f);
            float dir = prev ? -1f : 1f;
            float barX = gcx + dir * s * 0.72f;
            RectF bar = new RectF(barX - dp(1.3f), cy - s * 0.85f, barX + dp(1.3f), cy + s * 0.85f);
            canvas.drawRoundRect(bar, dp(1.2f), dp(1.2f), glyphPaint);

            triPath.reset();
            if (prev) {
                triPath.moveTo(gcx - s * 0.52f, cy);
                triPath.lineTo(gcx + s * 0.62f, cy - s * 0.82f);
                triPath.lineTo(gcx + s * 0.62f, cy + s * 0.82f);
                triPath.close();
            } else {
                triPath.moveTo(gcx + s * 0.52f, cy);
                triPath.lineTo(gcx - s * 0.62f, cy - s * 0.82f);
                triPath.lineTo(gcx - s * 0.62f, cy + s * 0.82f);
                triPath.close();
            }
            canvas.drawPath(triPath, glyphPaint);
        }
    }

    private static class PlayPauseSquircleButton extends FrameLayout {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint auraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final PlayPauseDrawable drawable;
        private boolean playingState;
        private float morphProgress;
        private float beatPulse;
        private int accentColor = 0xFF4F78FF;
        private ValueAnimator morphAnimator;

        PlayPauseSquircleButton(Context context) {
            super(context);
            setWillNotDraw(false);
            setClipChildren(false);
            setClickable(true);
            bgPaint.setColor(0xE8101116);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dpf2(1f));
            strokePaint.setColor(0x28FFFFFF);

            ImageView iv = new ImageView(context);
            iv.setScaleType(ImageView.ScaleType.CENTER);
            drawable = new PlayPauseDrawable(28);
            drawable.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
            iv.setImageDrawable(drawable);
            addView(iv, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }

        void setAccentColor(int accentColor) {
            this.accentColor = accentColor;
            invalidate();
        }

        void setBeatPulse(float pulse) {
            if (Math.abs(this.beatPulse - pulse) > 0.01f) {
                this.beatPulse = pulse;
                invalidate();
            }
        }

        void setPlaying(boolean playing, boolean animated) {
            drawable.setPause(playing, animated);
            if (this.playingState == playing && animated) return;
            this.playingState = playing;
            float target = playing ? 1f : 0f;
            if (morphAnimator != null) morphAnimator.cancel();
            if (animated && isAttachedToWindow()) {
                morphAnimator = ValueAnimator.ofFloat(morphProgress, target);
                morphAnimator.setDuration(300L);
                morphAnimator.setInterpolator(new OvershootInterpolator(1.25f));
                morphAnimator.addUpdateListener(a -> {
                    morphProgress = Math.max(0f, Math.min(1f, (float) a.getAnimatedValue()));
                    invalidate();
                });
                morphAnimator.start();
            } else {
                morphProgress = target;
                invalidate();
            }
        }

        @Override
        public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            animate().cancel();
            animate().scaleX(pressed ? 0.89f : 1f).scaleY(pressed ? 0.89f : 1f)
                    .setDuration(pressed ? 95L : 240L)
                    .setInterpolator(pressed ? CubicBezierInterpolator.EASE_OUT : new OvershootInterpolator(1.8f))
                    .start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float insetX = lerp(dp(6), dp(1), morphProgress);
            float r = lerp(dp(30), dp(19), morphProgress);
            if (morphProgress > 0.05f && beatPulse > 0.01f) {
                auraPaint.setColor(ColorUtils.setAlphaComponent(accentColor, (int) (70 * morphProgress * beatPulse)));
                float pad = dp(3) * beatPulse;
                rect.set(insetX - pad, dp(1) - pad, getWidth() - insetX + pad, getHeight() - dp(1) + pad);
                canvas.drawRoundRect(rect, r + pad, r + pad, auraPaint);
            }
            int fill = ColorUtils.blendARGB(0x36FFFFFF, ColorUtils.setAlphaComponent(accentColor, 232), morphProgress);
            bgPaint.setColor(fill);
            rect.set(insetX, dp(1), getWidth() - insetX, getHeight() - dp(1));
            canvas.drawRoundRect(rect, r, r, bgPaint);
            canvas.drawRoundRect(rect, r, r, strokePaint);
        }
    }

    private static class ToggleIconButton extends FrameLayout {
        private final ImageView iconView;
        private final View dotView;
        private boolean isActive;
        private float activeProgress;
        private ValueAnimator activeAnimator;

        ToggleIconButton(Context context, int resId) {
            super(context);
            setBackground(Theme.createSelectorDrawable(0x28FFFFFF, 1, dp(22)));
            iconView = new ImageView(context);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            iconView.setImageResource(resId);
            addView(iconView, LayoutHelper.createFrame(22, 22, Gravity.CENTER));

            dotView = new View(context);
            dotView.setBackground(Theme.createCircleDrawable(dp(2), Color.WHITE));
            addView(dotView, LayoutHelper.createFrame(4, 4, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM, 0, 0, 0, 4));
            setActive(false);
        }

        void setIcon(int resId) {
            iconView.setImageResource(resId);
        }

        void playTapBounce() {
            animate().cancel();
            setScaleX(0.84f);
            setScaleY(0.84f);
            animate().scaleX(1f).scaleY(1f).setDuration(260L)
                    .setInterpolator(new OvershootInterpolator(2.0f)).start();
        }

        void setActive(boolean active) {
            boolean changed = this.isActive != active;
            this.isActive = active;
            float target = active ? 1f : 0f;
            if (!changed || !isAttachedToWindow()) {
                if (activeAnimator != null) activeAnimator.cancel();
                activeProgress = target;
                applyState();
                return;
            }
            if (activeAnimator != null) activeAnimator.cancel();
            activeAnimator = ValueAnimator.ofFloat(activeProgress, target);
            activeAnimator.setDuration(240L);
            activeAnimator.setInterpolator(active ? new OvershootInterpolator(1.6f) : CubicBezierInterpolator.EASE_OUT_QUINT);
            activeAnimator.addUpdateListener(a -> {
                activeProgress = (float) a.getAnimatedValue();
                applyState();
            });
            activeAnimator.start();
        }

        private void applyState() {
            float clamped = Math.max(0f, Math.min(1f, activeProgress));
            int tint = ColorUtils.blendARGB(0x7AFFFFFF, Color.WHITE, clamped);
            iconView.setColorFilter(new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN));
            dotView.setVisibility(activeProgress > 0.02f ? VISIBLE : INVISIBLE);
            dotView.setScaleX(Math.max(0f, activeProgress));
            dotView.setScaleY(Math.max(0f, activeProgress));
            dotView.setAlpha(clamped);
        }
    }

    private static class GlyphButton extends View {
        static final int TYPE_CHEVRON_DOWN = 1;
        static final int TYPE_DOTS = 2;
        static final int TYPE_QUOTE = 3;
        static final int TYPE_QUEUE = 4;

        private final int type;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint accentBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private boolean activeAccent = false;
        private float accentProgress = 0f;
        private int accentFillColor = 0xFF5473FA;
        private ValueAnimator accentAnimator;

        GlyphButton(Context context, int type) {
            super(context);
            this.type = type;
            setClickable(true);
            setBackground(Theme.createSelectorDrawable(0x28FFFFFF, 1, dp(18)));
        }

        @Override
        public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            animate().cancel();
            animate().scaleX(pressed ? 0.88f : 1f).scaleY(pressed ? 0.88f : 1f)
                    .setDuration(pressed ? 85L : 210L)
                    .setInterpolator(pressed ? CubicBezierInterpolator.EASE_OUT : new OvershootInterpolator(1.7f))
                    .start();
        }

        void setActiveAccent(boolean active, int accentColor) {
            boolean changed = this.activeAccent != active;
            this.activeAccent = active;
            this.accentFillColor = ColorUtils.setAlphaComponent(accentColor, 240);
            float target = active ? 1f : 0f;
            if (!changed || !isAttachedToWindow()) {
                if (accentAnimator != null) accentAnimator.cancel();
                accentProgress = target;
                invalidate();
                return;
            }
            if (accentAnimator != null) accentAnimator.cancel();
            accentAnimator = ValueAnimator.ofFloat(accentProgress, target);
            accentAnimator.setDuration(250L);
            accentAnimator.setInterpolator(active ? new OvershootInterpolator(1.4f) : CubicBezierInterpolator.EASE_OUT_QUINT);
            accentAnimator.addUpdateListener(a -> {
                accentProgress = Math.max(0f, (float) a.getAnimatedValue());
                invalidate();
            });
            accentAnimator.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            if (accentProgress > 0.01f) {
                float p = Math.min(1f, accentProgress);
                accentBgPaint.setColor(ColorUtils.setAlphaComponent(accentFillColor, (int) (240 * p)));
                float s = lerp(0.75f, 1f, accentProgress);
                canvas.save();
                canvas.scale(s, s, cx, cy);
                rect.set(dp(2), dp(2), getWidth() - dp(2), getHeight() - dp(2));
                canvas.drawRoundRect(rect, dp(17), dp(17), accentBgPaint);
                canvas.restore();
            }
            if (type == TYPE_CHEVRON_DOWN) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dpf2(2.1f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(0xEEFFFFFF);
                float r = dp(6.5f);
                canvas.drawLine(cx - r, cy - r * 0.42f, cx, cy + r * 0.45f, paint);
                canvas.drawLine(cx, cy + r * 0.45f, cx + r, cy - r * 0.42f, paint);
            } else if (type == TYPE_DOTS) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xEEFFFFFF);
                float r = dp(1.8f);
                float step = dp(5.5f);
                canvas.drawCircle(cx, cy - step, r, paint);
                canvas.drawCircle(cx, cy, r, paint);
                canvas.drawCircle(cx, cy + step, r, paint);
            } else if (type == TYPE_QUOTE) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xE8FFFFFF);
                float r = dp(3f);
                canvas.drawCircle(cx - dp(4.2f), cy - dp(1.5f), r, paint);
                canvas.drawCircle(cx + dp(4.2f), cy - dp(1.5f), r, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dpf2(2f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(cx - dp(2.2f), cy - dp(1f), cx - dp(4.2f), cy + dp(4.2f), paint);
                canvas.drawLine(cx + dp(6.2f), cy - dp(1f), cx + dp(4.2f), cy + dp(4.2f), paint);
            } else if (type == TYPE_QUEUE) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dpf2(2f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(0xE8FFFFFF);
                canvas.drawLine(cx - dp(8), cy - dp(5), cx + dp(8), cy - dp(5), paint);
                canvas.drawLine(cx - dp(8), cy, cx + dp(8), cy, paint);
                canvas.drawLine(cx - dp(8), cy + dp(5), cx + dp(1), cy + dp(5), paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(cx + dp(6), cy + dp(4.5f), dp(2.4f), paint);
            }
        }
    }
}
