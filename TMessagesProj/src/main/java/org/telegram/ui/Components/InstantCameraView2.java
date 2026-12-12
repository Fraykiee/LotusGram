package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.utils.settings.SharedSettings;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.messenger.utils.Choreographer60FpsContent;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;
import org.telegram.ui.Components.voip.CellFlickerDrawable;
import org.telegram.ui.Stories.recorder.FlashViews;
import org.telegram.utils.recorder.round.RoundVideoSession;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;

/** Telegram UI adapter for the standalone Camera2 round-video session. */
public final class InstantCameraView2 extends InstantCameraViewBase {

    private static final long MINIMUM_DURATION_MS = 800L;
    private static final float ZOOM_GESTURE_EFFORT = 1.5f;
    private static final int SWITCH_PREVIEW_BITMAP_SIZE = 180;
    private static final long UI_FRAME_FALLBACK_DELAY_NS = 70_000_000L;
    private static final long CAMERA_FLIP_MINIMUM_DURATION_MS = 220L;
    private static final long CAMERA_SWITCH_TIMEOUT_MS = 2500L;

    private final Delegate delegate;
    private final Theme.ResourcesProvider resourcesProvider;
    private final int currentAccount = UserConfig.selectedAccount;
    private final int recordingGuid;
    private final boolean secretChat;
    private final View parentView;
    private final CameraContainer cameraContainer;
    private final RoundVideoProgressView progressView;
    private final FrameLayout previewContainer;
    private final TextureView textureView;
    private final BackupImageView textureOverlayView;
    private final LinearLayout buttonsLayout;
    private final FlashViews.ImageViewInvertable switchCameraButton;
    private final FlashViews.ImageViewInvertable flashButton;
    private final ImageView muteImageView;
    private final FlashViews flashViews;
    private final int[] screenPosition = new int[2];
    private final Matrix previewBitmapMatrix = new Matrix();
    private final float[] previewBitmapMatrixValues = new float[9];
    private final Paint previewBitmapPaint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG
    );
    private final int buttonIconSize;

    private RoundVideoSession session;
    private RoundVideoSession.OutputResolution activeOutputResolution;
    private RoundVideoSession.StateInfo stateInfo;
    private RoundVideoSession.CameraCapabilities capabilities;
    private TelegramRoundVideoUpload upload;
    private VideoEditedInfo videoEditedInfo;
    private SendOptions pendingSend;
    private boolean finishRequested;
    /** The host destroyed the view while a send was finishing; the session completes detached. */
    private boolean sendDetached;
    private AnimatorSet visibilityAnimator;
    private ValueAnimator zoomResetAnimator;
    private ValueAnimator cameraFlipAnimator;
    private final LinearLayout zoomPresetsLayout;
    private final TextView[] zoomPresetViews = new TextView[3];
    private final float[] zoomPresetMultipliers = new float[]{1f, 2f, 5f};
    private final ZoomRulerView zoomRulerView;
    private final TextView zoomBadgeView;
    private boolean zoomRulerExpanded = false;
    private final Runnable collapseZoomRulerRunnable = () -> setZoomRulerExpanded(false, true);
    private int lastZoomHapticStep = -1;
    private int selectedZoomPresetIndex = 0;
    private float zoomPillAnimIndex = 0f;
    private float zoomPillScale = 1f;
    private ValueAnimator zoomPillAnimator;
    private final Paint zoomPillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF zoomPillRect = new RectF();
    private RLottieDrawable switchCameraDrawable;
    private RLottieDrawable flashOnDrawable;
    private RLottieDrawable flashOffDrawable;
    private boolean startedNotificationSent;
    private boolean resumeNotificationPending;
    private boolean stopNotificationSent;
    private boolean muted;
    private boolean sent;
    private boolean opened;
    private boolean setVisibilityFromPause;
    private boolean drawInitialPlaceholder;
    private boolean switchPlaceholderVisible;
    private boolean cameraFlipInProgress;
    private boolean cameraFlipSessionReady;
    private boolean cameraFlipFirstFrameReady;
    private boolean cameraFlipAnimationCompleted;
    private long cameraFlipStartedRealtimeMs;
    private int cameraFlipGeneration;
    private RoundVideoSession.CameraFacing targetFlipFacing;
    private final Runnable cameraFlipTimeoutRunnable = () -> {
        if (!cameraFlipInProgress) return;
        cancelCameraFlipAnimation();
        updateButtons();
    };
    private Bitmap lastBitmap;
    private long lastVisibleDurationMs;
    private float panTranslationY;
    private float animationTranslationY;
    private float pinchStartDistance;
    private float pinchStartZoomRatio = 1f;
    private float zoomProgress;
    private int zoomPointerId1 = -1;
    private int zoomPointerId2 = -1;

    private boolean pinchZoomActive;
    private boolean heavyOperationsStopped;
    private float previousWindowBrightness = Float.NaN;
    private int textureViewSize;
    private long lastPreviewUiFrameRealtimeNs;
    private boolean recordingUiFallbackRegistered;
    private boolean handlingPreviewTextureInvalidate;

    private final Runnable recordingUiFallback = () -> {
        if (!isRecordingState()) return;
        long nowNs = SystemClock.elapsedRealtimeNanos();
        if (lastPreviewUiFrameRealtimeNs == 0L
                || nowNs - lastPreviewUiFrameRealtimeNs >= UI_FRAME_FALLBACK_DELAY_NS) {
            updateRecordingUiFrame();
        }
    };

    public InstantCameraView2(
            Context context,
            Delegate delegate,
            Theme.ResourcesProvider resourcesProvider,
            boolean isNewDesign
    ) {
        super(context);
        this.delegate = delegate;
        this.resourcesProvider = resourcesProvider;
        recordingGuid = delegate.getClassGuid();
        secretChat = delegate.isSecretChat();
        parentView = delegate.getFragmentView();
        setWillNotDraw(false);

        flashViews = new FlashViews(context, null, this, null);
        flashViews.setWarmth(0.5f);
        addView(flashViews.backgroundView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));

        cameraContainer = new CameraContainer(context);
        progressView = new RoundVideoProgressView(context);
        previewContainer = new FrameLayout(context);
        textureView = createTextureView(context);
        previewContainer.addView(textureView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));
        Paint placeholderDimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        placeholderDimPaint.setColor(Color.argb(40, 0, 0, 0));
        textureOverlayView = new BackupImageView(context) {
            private final CellFlickerDrawable flickerDrawable = new CellFlickerDrawable();

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (!drawInitialPlaceholder) return;
                float radius = Math.min(getWidth(), getHeight()) * 0.5f;
                AndroidUtilities.rectTmp.set(0, 0, getWidth(), getHeight());
                canvas.drawRoundRect(AndroidUtilities.rectTmp, radius, radius, placeholderDimPaint);
                AndroidUtilities.rectTmp.inset(dp(1), dp(1));
                flickerDrawable.setParentWidth(getWidth());
                flickerDrawable.draw(canvas, AndroidUtilities.rectTmp, radius, null);
                invalidate();
            }
        };
        textureOverlayView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View target, Outline outline) {
                outline.setOval(0, 0, target.getWidth(), target.getHeight());
            }
        });
        textureOverlayView.setClipToOutline(true);
        previewContainer.addView(textureOverlayView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));
        progressView.addView(previewContainer, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL,
                4,
                4,
                4,
                4
        ));
        cameraContainer.addView(progressView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));
        int initialCircleSize = Math.round(AndroidUtilities.roundPlayingMessageSize * 0.86f);
        addView(cameraContainer, new LayoutParams(
                initialCircleSize,
                initialCircleSize,
                Gravity.CENTER
        ));
        addView(flashViews.foregroundView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                LayoutHelper.MATCH_PARENT,
                Gravity.FILL
        ));

        buttonsLayout = new LinearLayout(context);
        buttonsLayout.setOrientation(LinearLayout.HORIZONTAL);
        buttonsLayout.setPadding(dp(6), dp(6), dp(6), dp(6));
        addView(buttonsLayout, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT,
                56,
                Gravity.LEFT | Gravity.BOTTOM,
                1,
                0,
                0,
                0
        ));

        switchCameraButton = new FlashViews.ImageViewInvertable(context);
        switchCameraButton.setScaleType(ImageView.ScaleType.CENTER);
        switchCameraButton.setContentDescription(
                LocaleController.getString(R.string.AccDescrSwitchCamera)
        );
        buttonsLayout.addView(switchCameraButton, LayoutHelper.createLinear(44, 44));
        switchCameraButton.setOnClickListener(view -> switchCamera());

        flashButton = new FlashViews.ImageViewInvertable(context);
        flashButton.setScaleType(ImageView.ScaleType.CENTER);
        buttonsLayout.addView(flashButton, LayoutHelper.createLinear(44, 44));
        flashButton.setOnClickListener(view -> toggleFlash());

        FlashViews.ImageViewInvertable lotusEffectsButton = new FlashViews.ImageViewInvertable(context);
        lotusEffectsButton.setScaleType(ImageView.ScaleType.CENTER);
        lotusEffectsButton.setImageResource(R.drawable.msg_emoji_activities);
        lotusEffectsButton.setContentDescription("Effects");
        buttonsLayout.addView(lotusEffectsButton, LayoutHelper.createLinear(44, 44));

        // Live burst preview overlay inside camera circle
        View lotusBurstPreview = new View(context) {
            @Override
            protected void onDraw(Canvas canvas) {
                if (org.telegram.utils.lotus.LotusRoundBurstEngine.isActive()) {
                    org.telegram.utils.lotus.LotusRoundBurstEngine.renderToCanvas(canvas, getWidth(), getHeight());
                    postInvalidateOnAnimation();
                }
            }
        };
        lotusBurstPreview.setClickable(false);
        lotusBurstPreview.setFocusable(false);
        cameraContainer.addView(lotusBurstPreview, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // Floating horizontal emoji burst bar (⚙️ + 🎲 + 16 live effects with audio)
        android.widget.HorizontalScrollView lotusEffectsBar = new android.widget.HorizontalScrollView(context);
        lotusEffectsBar.setHorizontalScrollBarEnabled(false);
        lotusEffectsBar.setVisibility(GONE);
        android.graphics.drawable.GradientDrawable barBg = new android.graphics.drawable.GradientDrawable();
        barBg.setColor(0xD8141418);
        barBg.setCornerRadius(dp(22));
        lotusEffectsBar.setBackground(barBg);
        lotusEffectsBar.setPadding(dp(8), dp(4), dp(8), dp(4));

        LinearLayout effectsRow = new LinearLayout(context);
        effectsRow.setOrientation(LinearLayout.HORIZONTAL);
        effectsRow.setGravity(Gravity.CENTER_VERTICAL);

        android.widget.TextView settingsChip = new android.widget.TextView(context);
        settingsChip.setText("⚙️");
        settingsChip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 20);
        settingsChip.setGravity(Gravity.CENTER);
        settingsChip.setPadding(dp(8), dp(4), dp(8), dp(4));
        settingsChip.setOnClickListener(v -> showLotusBurstSettingsDialog(context));
        effectsRow.addView(settingsChip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 40));

        android.widget.TextView randomChip = new android.widget.TextView(context);
        randomChip.setText("🎲");
        randomChip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 21);
        randomChip.setGravity(Gravity.CENTER);
        randomChip.setPadding(dp(8), dp(4), dp(8), dp(4));
        randomChip.setOnClickListener(v -> {
            org.telegram.utils.lotus.LotusRoundBurstEngine.triggerRandom();
            lotusBurstPreview.invalidate();
            if (!org.telegram.utils.settings.SharedSettings.lotusRoundBurstComboMode.get()) {
                lotusEffectsBar.setVisibility(GONE);
            }
        });
        effectsRow.addView(randomChip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 40));

        for (org.telegram.utils.lotus.LotusRoundBurstEngine.Effect eff : org.telegram.utils.lotus.LotusRoundBurstEngine.Effect.values()) {
            if (eff == org.telegram.utils.lotus.LotusRoundBurstEngine.Effect.NONE) continue;
            android.widget.TextView chip = new android.widget.TextView(context);
            chip.setText(eff.emoji);
            chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 22);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(8), dp(4), dp(8), dp(4));
            chip.setOnClickListener(v -> {
                org.telegram.utils.lotus.LotusRoundBurstEngine.trigger(eff);
                lotusBurstPreview.invalidate();
                if (!org.telegram.utils.settings.SharedSettings.lotusRoundBurstComboMode.get()) {
                    lotusEffectsBar.setVisibility(GONE);
                }
            });
            effectsRow.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 40));
        }
        lotusEffectsBar.addView(effectsRow);
        addView(lotusEffectsBar, LayoutHelper.createFrame(
                LayoutHelper.WRAP_CONTENT,
                LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM,
                16, 0, 16, 68
        ));

        lotusEffectsButton.setOnClickListener(v -> {
            lotusEffectsBar.setVisibility(lotusEffectsBar.getVisibility() == VISIBLE ? GONE : VISIBLE);
        });

        buttonIconSize = dp(isNewDesign ? 24 : 28);
        switchCameraDrawable = new RLottieDrawable(
                R.raw.roundcamera_flip,
                buttonIconSize,
                buttonIconSize
        );
        switchCameraDrawable.setCallback(switchCameraButton);
        switchCameraDrawable.setCurrentFrame(switchCameraDrawable.getFramesCount() - 1);
        switchCameraButton.setImageDrawable(switchCameraDrawable);
        updateFlashIcon();

        if (!isNewDesign) {
            flashViews.add(switchCameraButton);
            flashViews.add(flashButton);
        } else if (resourcesProvider != null && !resourcesProvider.isDark()) {
            switchCameraButton.setInvert(0.6f);
            flashButton.setInvert(0.6f);
        }

        muteImageView = new ImageView(context);
        muteImageView.setScaleType(ImageView.ScaleType.CENTER);
        muteImageView.setImageResource(R.drawable.video_mute);
        muteImageView.setAlpha(0f);
        addView(muteImageView, LayoutHelper.createFrame(48, 48, Gravity.CENTER));

        textureView.setOnClickListener(v -> {
            if (stateInfo != null && stateInfo.getState() == RoundVideoSession.State.PREVIEWING) {
                togglePreviewMuted();
            }
        });

        zoomPillPaint.setColor(getZoomAccentColor());
        final int zoomTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        zoomPresetsLayout = new LinearLayout(context) {
            private float downX;
            private boolean draggingToRuler;

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (stateInfo != null && stateInfo.canControlCamera()) {
                    if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        downX = ev.getX();
                        draggingToRuler = false;
                    } else if (ev.getActionMasked() == MotionEvent.ACTION_MOVE && !draggingToRuler) {
                        if (Math.abs(ev.getX() - downX) > zoomTouchSlop) {
                            draggingToRuler = true;
                            setZoomRulerExpanded(true, true);
                            zoomRulerView.beginExternalDrag(ev.getRawX());
                            return true;
                        }
                    }
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent ev) {
                if (draggingToRuler) {
                    if (ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        zoomRulerView.updateExternalDrag(ev.getRawX());
                    } else if (ev.getActionMasked() == MotionEvent.ACTION_UP
                            || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        draggingToRuler = false;
                        zoomRulerView.endExternalDrag();
                    }
                    return true;
                }
                return super.onTouchEvent(ev);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                int count = zoomPresetViews.length;
                if (count == 0) return;
                zoomPillPaint.setColor(getZoomAccentColor());
                float clamped = Math.max(0f, Math.min(count - 1, zoomPillAnimIndex));
                int i0 = (int) Math.floor(clamped);
                int i1 = Math.min(count - 1, i0 + 1);
                float f = clamped - i0;
                TextView v0 = zoomPresetViews[i0];
                TextView v1 = zoomPresetViews[i1];
                if (v0 != null && v1 != null && v0.getWidth() > 0 && v1.getWidth() > 0) {
                    float left = v0.getLeft() + (v1.getLeft() - v0.getLeft()) * f;
                    float right = v0.getRight() + (v1.getRight() - v0.getRight()) * f;
                    float top = v0.getTop() + (v1.getTop() - v0.getTop()) * f;
                    float bottom = v0.getBottom() + (v1.getBottom() - v0.getBottom()) * f;
                    float cx = (left + right) * 0.5f;
                    float cy = (top + bottom) * 0.5f;
                    float hw = (right - left) * 0.5f * zoomPillScale;
                    float hh = (bottom - top) * 0.5f * zoomPillScale;
                    zoomPillRect.set(cx - hw, cy - hh, cx + hw, cy + hh);
                    canvas.drawRoundRect(zoomPillRect, hh, hh, zoomPillPaint);
                }
            }
        };
        zoomPresetsLayout.setWillNotDraw(false);
        zoomPresetsLayout.setOrientation(LinearLayout.HORIZONTAL);
        zoomPresetsLayout.setGravity(Gravity.CENTER_VERTICAL);
        zoomPresetsLayout.setPadding(dp(5), dp(4), dp(5), dp(4));
        zoomPresetsLayout.setBackground(Theme.createRoundRectDrawable(dp(22), 0xA8000000));
        zoomPresetsLayout.setAlpha(0f);
        for (int i = 0; i < zoomPresetMultipliers.length; i++) {
            final int idx = i;
            TextView tv = new TextView(context);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(13.5f);
            tv.setTypeface(AndroidUtilities.bold());
            tv.setIncludeFontPadding(false);
            tv.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                animateZoomButtonTap(idx);
                animateToZoomPreset(zoomPresetMultipliers[idx]);
            });
            zoomPresetViews[i] = tv;
            zoomPresetsLayout.addView(tv, LayoutHelper.createLinear(42, 36, i > 0 ? 4 : 0, 0, 0, 0));
        }
        zoomPresetsLayout.setVisibility(SharedSettings.roundVideoZoomPresets.get() ? View.VISIBLE : View.GONE);
        addView(zoomPresetsLayout, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 44, Gravity.CENTER));

        zoomRulerView = new ZoomRulerView(context);
        zoomRulerView.setAlpha(0f);
        zoomRulerView.setScaleX(0.86f);
        zoomRulerView.setScaleY(0.86f);
        zoomRulerView.setVisibility(View.GONE);
        addView(zoomRulerView, LayoutHelper.createFrame(244, 48, Gravity.CENTER));

        zoomBadgeView = new TextView(context);
        zoomBadgeView.setGravity(Gravity.CENTER);
        zoomBadgeView.setTextSize(13.5f);
        zoomBadgeView.setTypeface(AndroidUtilities.bold());
        zoomBadgeView.setTextColor(Color.WHITE);
        zoomBadgeView.setIncludeFontPadding(false);
        zoomBadgeView.setPadding(dp(12), dp(5), dp(12), dp(5));
        zoomBadgeView.setMinWidth(dp(46));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(15));
        badgeBg.setColor(getZoomAccentColor());
        zoomBadgeView.setBackground(badgeBg);
        zoomBadgeView.setText("1x");
        zoomBadgeView.setAlpha(0f);
        zoomBadgeView.setScaleX(0.8f);
        zoomBadgeView.setScaleY(0.8f);
        zoomBadgeView.setVisibility(View.GONE);
        addView(zoomBadgeView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 30, Gravity.CENTER));

        updateZoomPresetSelection();

        super.setVisibility(INVISIBLE);
    }

    @Override
    public void setButtonsBackground(
            BlurredBackgroundDrawableViewFactory factory,
            BlurredBackgroundColorProvider colorProvider
    ) {
        BlurredBackgroundDrawable drawable = factory.create(buttonsLayout, colorProvider);
        drawable.setPadding(dp(6));
        drawable.setRadius(dp(21));
        buttonsLayout.setBackground(drawable);
        if (factory != null && zoomPresetsLayout != null) {
            BlurredBackgroundDrawable zoomBg = factory.create(zoomPresetsLayout, colorProvider);
            zoomBg.setPadding(dp(4));
            zoomBg.setRadius(dp(22));
            zoomPresetsLayout.setBackground(zoomBg);
        }
    }

    @Override
    public void setInternalPadding(int padding) {
        setPadding(0, 0, 0, padding);
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        buttonsLayout.setAlpha(0f);
        if (zoomPresetsLayout != null) {
            boolean showZoom = SharedSettings.roundVideoZoomPresets.get();
            zoomPresetsLayout.setVisibility(showZoom ? View.VISIBLE : View.GONE);
            zoomPresetsLayout.setAlpha(0f);
            zoomPresetsLayout.setScaleX(1f);
            zoomPresetsLayout.setScaleY(1f);
        }
        removeCallbacks(collapseZoomRulerRunnable);
        zoomRulerExpanded = false;
        if (zoomRulerView != null) {
            zoomRulerView.animate().cancel();
            zoomRulerView.setAlpha(0f);
            zoomRulerView.setVisibility(View.GONE);
        }
        if (zoomBadgeView != null) {
            zoomBadgeView.animate().cancel();
            zoomBadgeView.setAlpha(0f);
            zoomBadgeView.setVisibility(View.GONE);
        }
        cameraContainer.setAlpha(0f);
        cameraContainer.setScaleX(setVisibilityFromPause ? 1f : 0.1f);
        cameraContainer.setScaleY(setVisibilityFromPause ? 1f : 0.1f);
        cameraContainer.setTranslationX(0f);
        muteImageView.setAlpha(0f);
        muteImageView.setScaleX(1f);
        muteImageView.setScaleY(1f);
        progressView.getPaint().setAlpha(0);
        try {
            Activity activity = (Activity) getContext();
            if (visibility == VISIBLE) {
                activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    @Override
    public void destroy(boolean async) {
        setRecordingUiFrameClockActive(false);
        cancelCameraFlipAnimation();
        if (zoomResetAnimator != null) zoomResetAnimator.cancel();
        if (session != null && isSendFinishing()) {
            // The output is still being produced: the session keeps finishing on its own and
            // the message is sent from onCompleted, so neither the session nor the upload goes.
            sendDetached = true;
            session.release();
        } else if (session != null) {
            session.release();
            session = null;
        }
        if (upload != null && !sendDetached) {
            upload.release(!sent);
            upload = null;
        }
        setScreenFlashEnabled(false);
        org.telegram.utils.lotus.LotusRoundBurstEngine.clear();
        MediaController.getInstance().requestRecordAudioFocus(false);
        startHeavyOperations();
    }

    @Override
    public void togglePause() {
        if (session == null || stateInfo == null) return;
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            pauseForPreview();
        } else if (stateInfo.getState() == RoundVideoSession.State.PREVIEWING) {
            // Refused at the duration limit: the host keeps showing the paused preview.
            if (!session.resumeRecording()) return;
            videoEditedInfo = null;
            resumeNotificationPending = true;
            stopNotificationSent = false;
        }
    }

    @Override
    public boolean isPaused() {
        return stateInfo != null && (
                stateInfo.getState() == RoundVideoSession.State.PAUSING
                        || stateInfo.getState() == RoundVideoSession.State.PREVIEWING
                        || stateInfo.getState() == RoundVideoSession.State.RESUMING
        );
    }

    public static volatile RoundVideoSession.CameraFacing pendingInitialFacing;

    @Override
    public void showCamera(boolean fromPaused) {
        if (session != null) return;
        setVisibilityFromPause = fromPaused;
        setVisibility(VISIBLE);
        progressView.getPaint().setAlpha(255);
        sent = false;
        muted = false;
        pendingSend = null;
        finishRequested = false;
        startedNotificationSent = false;
        stopNotificationSent = false;
        lastVisibleDurationMs = 0L;
        progressView.setProgress(0f);
        showInitialPlaceholder();
        upload = new TelegramRoundVideoUpload(currentAccount, secretChat);
        activeOutputResolution = SharedSettings.roundVideoOutputResolution.get();
        RoundVideoSession.CameraFacing forcedFacing = pendingInitialFacing;
        pendingInitialFacing = null;
        RoundVideoSession.CameraFacing initialFacing = forcedFacing != null
                ? forcedFacing
                : (fromPaused
                        ? SharedSettings.roundVideoLastCamera.get()
                        : (SharedSettings.roundVideoStartRear.get()
                                ? RoundVideoSession.CameraFacing.BACK
                                : RoundVideoSession.CameraFacing.FRONT));
        session = new RoundVideoSession.Builder(getContext(), textureView)
                .setOutputDirectory(new File(ApplicationLoader.getFilesDirFixed(), "cache"))
                .setInitialFacing(initialFacing)
                .setOutputResolution(activeOutputResolution)
                .setVideoBitrate(SharedSettings.roundVideoVideoBitrate.get())
                .setCameraResolution(SharedSettings.roundVideoCameraResolution.get())
                .setFrameRate(SharedSettings.roundVideoFrameRate.get())
                .setCompositionEnabled(SharedSettings.roundVideoComposition.get())
                .setAppendOnlyOutput(secretChat)
                .setListener(sessionListener)
                .setOutputListener(upload)
                .setScreenFlashController(this::setScreenFlashEnabled)
                .build();
        MediaController.getInstance().requestRecordAudioFocus(true);
        session.start();
        startAnimation(true, fromPaused);
    }

    @Override
    public void startAnimation(boolean open, boolean fromPaused) {
        dispatchAnimationState(open, fromPaused);
        if (visibilityAnimator != null) {
            visibilityAnimator.removeAllListeners();
            visibilityAnimator.cancel();
        }
        MediaController.getInstance().setRoundPipHidden(open);
        if (open && !opened) {
            cameraContainer.setTranslationX(0f);
            animationTranslationY = fromPaused ? 0f : getMeasuredHeight() * 0.5f;
            updateTranslationY();
        }
        opened = open;
        if (parentView != null) parentView.invalidate();
        float targetTranslationX = !open
                && Math.max(getCurrentDurationMs(), lastVisibleDurationMs) > 300L
                ? dp(24) - getMeasuredWidth() * 0.5f
                : 0f;
        ValueAnimator translationYAnimator = ValueAnimator.ofFloat(
                open ? 1f : 0f,
                open ? 0f : 1f
        );
        translationYAnimator.addUpdateListener(animation -> {
            animationTranslationY = fromPaused
                    ? 0f
                    : getMeasuredHeight() * 0.5f * (float) animation.getAnimatedValue();
            updateTranslationY();
        });
        visibilityAnimator = new AnimatorSet();
        if (!open) {
            setZoomRulerExpanded(false, false);
        }
        visibilityAnimator.playTogether(
                ObjectAnimator.ofFloat(buttonsLayout, View.ALPHA, open ? 1f : 0f),
                ObjectAnimator.ofFloat(zoomPresetsLayout, View.ALPHA, open && SharedSettings.roundVideoZoomPresets.get() && !zoomRulerExpanded ? 1f : 0f),
                ObjectAnimator.ofFloat(cameraContainer, View.ALPHA, open ? 1f : 0f),
                ObjectAnimator.ofFloat(cameraContainer, View.SCALE_X, open ? 1f : 0.1f),
                ObjectAnimator.ofFloat(cameraContainer, View.SCALE_Y, open ? 1f : 0.1f),
                ObjectAnimator.ofFloat(cameraContainer, View.TRANSLATION_X, targetTranslationX),
                ObjectAnimator.ofFloat(muteImageView, View.ALPHA, muted && open ? 1f : 0f),
                translationYAnimator
        );
        visibilityAnimator.setDuration(180L);
        visibilityAnimator.setInterpolator(new DecelerateInterpolator());
        if (!open) {
            visibilityAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (animation == visibilityAnimator) {
                        hideCamera(true);
                        setVisibilityFromPause = false;
                        setVisibility(INVISIBLE);
                    }
                }
            });
        } else {
            setTranslationX(0f);
        }
        visibilityAnimator.start();
    }

    @Override
    public RectF getCameraRect() {
        textureView.getLocationOnScreen(screenPosition);
        return new RectF(
                screenPosition[0],
                screenPosition[1],
                screenPosition[0] + textureView.getWidth(),
                screenPosition[1] + textureView.getHeight()
        );
    }

    @Override
    public void changeVideoPreviewState(int state, float progress) {
        if (session == null || stateInfo == null
                || stateInfo.getState() != RoundVideoSession.State.PREVIEWING) {
            return;
        }
        applyExternalTrim();
        if (state == 0) {
            session.playPreview();
        } else if (state == 1) {
            session.pausePreview();
        } else if (state == 2) {
            session.seekPreview((long) (progress * stateInfo.getRecordedDurationMs()));
        }
    }

    @Override
    public void send(
            int state,
            boolean notify,
            int scheduleDate,
            int scheduleRepeatPeriod,
            int ttl,
            long effectId,
            long stars
    ) {
        if (session == null || stateInfo == null) return;
        if (state == 3) {
            pauseForPreview();
            return;
        }
        if (state != 1 && state != 4 || pendingSend != null) return;
        long duration = getCurrentDurationMs();
        if (duration < MINIMUM_DURATION_MS) {
            NotificationCenter.getInstance(currentAccount).postNotificationName(
                    NotificationCenter.audioRecordTooShort,
                    recordingGuid,
                    true,
                    (int) duration
            );
            cancel(false);
            return;
        }
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            postRecordStopped(5);
        }
        // A resume in progress must not bring the host back into the recording state.
        resumeNotificationPending = false;
        pendingSend = new SendOptions(
                notify,
                scheduleDate,
                scheduleRepeatPeriod,
                ttl,
                effectId,
                stars
        );
        finishPendingSend();
    }

    private boolean isSendFinishing() {
        return pendingSend != null
                && finishRequested
                && session != null
                && session.getStateInfo().getState() == RoundVideoSession.State.FINISHING;
    }

    /** Finishes a requested send once the session can finish: PAUSING and RESUMING defer it. */
    private void finishPendingSend() {
        if (pendingSend == null || finishRequested || session == null || stateInfo == null) return;
        RoundVideoSession.State state = stateInfo.getState();
        if (state == RoundVideoSession.State.PREVIEWING) {
            applyExternalTrim();
        } else if (state != RoundVideoSession.State.RECORDING) {
            return;
        }
        finishRequested = session.finish(!muted);
    }

    @Override
    public void cancel(boolean byGesture) {
        // A send that is already finishing is not cancelled by a late back press or gesture.
        if (isSendFinishing()) return;
        // Refused once the result was delivered: the recording is being sent.
        if (session == null || !session.cancel()) return;
        pendingSend = null;
        postRecordStopped(byGesture ? 0 : 6);
        if (upload != null) upload.release(true);
        upload = null;
        org.telegram.utils.lotus.LotusRoundBurstEngine.clear();
        MediaController.getInstance().requestRecordAudioFocus(false);
        startAnimation(false, false);
    }

    @Override
    public View getButtonsLayout() {
        return buttonsLayout;
    }

    @Override
    public View getMuteImageView() {
        return muteImageView;
    }

    @Override
    public Paint getPaint() {
        return progressView.getPaint();
    }

    @Override
    public void hideCamera(boolean async) {
        destroy(async);
        cameraContainer.setTranslationX(0f);
        animationTranslationY = 0f;
        updateTranslationY();
        cameraContainer.setImageReceiver(null);
        MediaController.getInstance().resumeByRewind();
    }

    @Override
    public TextureView getTextureView() {
        return textureView;
    }

    @Override
    public InstantCameraViewBase.InstantViewCameraContainer getCameraContainer() {
        return cameraContainer;
    }

    @Override
    public void setIsMessageTransition(boolean messageTransition) {
        cameraContainer.messageTransition = messageTransition;
    }

    @Override
    public void resetCameraFile() {
    }

    @Override
    public void onPanTranslationUpdate(float translationY) {
        panTranslationY = translationY * 0.5f;
        updateTranslationY();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (session != null && stateInfo != null && stateInfo.canControlCamera()) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_POINTER_DOWN
                    && event.getPointerCount() >= 2
                    && !pinchZoomActive) {
                if (zoomResetAnimator != null) zoomResetAnimator.cancel();
                removeCallbacks(collapseZoomRulerRunnable);
                zoomPointerId1 = event.getPointerId(0);
                zoomPointerId2 = event.getPointerId(1);
                pinchStartDistance = Math.max(dp(16), pointerDistance(event, 0, 1));
                pinchStartZoomRatio = getCurrentZoomRatio();
                pinchZoomActive = true;
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                setZoomRulerExpanded(true, true);
                updateZoomBadgeText(pinchStartZoomRatio);
                return true;
            }
            if (pinchZoomActive) {
                if (action == MotionEvent.ACTION_MOVE) {
                    int index1 = event.findPointerIndex(zoomPointerId1);
                    int index2 = event.findPointerIndex(zoomPointerId2);
                    if (index1 < 0 || index2 < 0) {
                        finishZoomGesture();
                        return true;
                    }
                    float scale = pointerDistance(event, index1, index2) / pinchStartDistance;
                    float maxZoomRatio = getMaxZoomRatio();
                    float requestedZoomRatio = clamp(
                            pinchStartZoomRatio * (float) Math.pow(Math.max(0.05f, scale), 1.45f),
                            1f,
                            maxZoomRatio
                    );
                    applyZoomRatio(requestedZoomRatio, true);
                    return true;
                }
                if (action == MotionEvent.ACTION_POINTER_UP) {
                    int pointerId = event.getPointerId(event.getActionIndex());
                    if (pointerId == zoomPointerId1 || pointerId == zoomPointerId2) {
                        finishZoomGesture();
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    finishZoomGesture();
                    return true;
                }
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN
                && event.getY() > getMeasuredHeight() - getPaddingBottom()) {
            return false;
        }
        return true;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return super.onInterceptTouchEvent(event);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        setScreenFlashEnabled(false);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) pauseForHiddenWindow();
    }

    /**
     * The camera is evicted and the microphone silenced in the background, so an active recording
     * is kept as a paused preview, and preview playback stops.
     */
    private void pauseForHiddenWindow() {
        if (session == null || stateInfo == null) return;
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            pauseForPreview();
        } else if (stateInfo.isPreviewPlaying()) {
            session.pausePreview();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int newSize = MeasureSpec.getSize(heightMeasureSpec) - getPaddingBottom()
                > MeasureSpec.getSize(widthMeasureSpec) * 1.3f
                ? Math.round(AndroidUtilities.roundPlayingMessageSize * 0.86f)
                : Math.round(AndroidUtilities.roundMessageSize * 0.90f);
        if (textureViewSize != newSize) {
            textureViewSize = newSize;
            cameraContainer.getLayoutParams().width = newSize + dp(8);
            cameraContainer.getLayoutParams().height = newSize + dp(8);
            ((LayoutParams) muteImageView.getLayoutParams()).topMargin = newSize / 2 - dp(24);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int width = MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY);
        int height = MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY);
        flashViews.backgroundView.measure(width, height);
        flashViews.foregroundView.measure(width, height);
    }

    private boolean isRecordingState() {
        return stateInfo != null
                && stateInfo.getState() == RoundVideoSession.State.RECORDING;
    }

    private void setRecordingUiFrameClockActive(boolean active) {
        if (active == recordingUiFallbackRegistered) return;
        recordingUiFallbackRegistered = active;
        lastPreviewUiFrameRealtimeNs = 0L;
        if (active) {
            Choreographer60FpsContent.getInstance().addFrameCallback(
                    recordingUiFallback,
                    30
            );
        } else {
            Choreographer60FpsContent.getInstance().removeFrameCallback(recordingUiFallback);
        }
        dispatchRecordingUiFrameClockActive(active);
    }

    private void updateRecordingUiFrame() {
        RoundVideoSession.StateInfo info = stateInfo;
        if (info == null || info.getState() != RoundVideoSession.State.RECORDING) return;
        long duration = Math.min(
                info.getMaximumDurationMs(),
                info.getRecordedDurationMs()
                        + SystemClock.elapsedRealtime()
                        - info.getRecordingStartedAtRealtimeMs()
        );
        lastVisibleDurationMs = duration;
        progressView.setProgress(duration / (float) info.getMaximumDurationMs());
        dispatchRecordingUiFrame(duration);
    }

    private final RoundVideoSession.Listener sessionListener = new RoundVideoSession.Listener() {
        @Override
        public void onStateChanged(@NonNull RoundVideoSession.StateInfo info) {
            RoundVideoSession.State previous = stateInfo == null ? null : stateInfo.getState();
            stateInfo = info;
            if (previous == RoundVideoSession.State.RECORDING
                    && info.getState() != RoundVideoSession.State.RECORDING) {
                saveLastCameraBitmap(true);
            }
            lastVisibleDurationMs = Math.max(lastVisibleDurationMs, info.getRecordedDurationMs());
            if (info.getState() == RoundVideoSession.State.RECORDING) {
                stopHeavyOperations();
                hideInitialPlaceholder();
                setRecordingUiFrameClockActive(true);
                updateRecordingUiFrame();
                if (!startedNotificationSent) {
                    startedNotificationSent = true;
                    NotificationCenter.getInstance(currentAccount).postNotificationName(
                            NotificationCenter.recordStarted,
                            recordingGuid,
                            false
                    );
                } else if (resumeNotificationPending) {
                    resumeNotificationPending = false;
                    NotificationCenter.getInstance(currentAccount).postNotificationName(
                            NotificationCenter.recordResumed
                    );
                }
            } else {
                setRecordingUiFrameClockActive(false);
                progressView.setProgress(
                        info.getRecordedDurationMs() / (float) info.getMaximumDurationMs()
                );
            }
            if (info.getState() == RoundVideoSession.State.COMPLETED
                    || info.getState() == RoundVideoSession.State.ERROR
                    || info.getState() == RoundVideoSession.State.RELEASED) {
                cancelCameraFlipAnimation();
                startHeavyOperations();
            }
            if (previous == RoundVideoSession.State.RECORDING
                    && info.getState() == RoundVideoSession.State.PAUSING) {
                postRecordStopped(2);
            }
            updateButtons();
            if (pendingSend != null && !finishRequested) {
                AndroidUtilities.runOnUIThread(InstantCameraView2.this::finishPendingSend);
            }
            if (info.isPreviewPlaying() && getWindowVisibility() != VISIBLE) {
                AndroidUtilities.runOnUIThread(InstantCameraView2.this::pauseForHiddenWindow);
            }
        }

        @Override
        public void onCameraCapabilitiesChanged(
                @NonNull RoundVideoSession.CameraCapabilities cameraCapabilities
        ) {
            capabilities = cameraCapabilities;
            updateZoomPresetSelection();
            if (cameraCapabilities.getActiveFacing() != null) {
                SharedSettings.roundVideoLastCamera.set(cameraCapabilities.getActiveFacing());
            }
            updateButtons();
        }

        @Override
        public void onCameraSwitchStarted(@NonNull RoundVideoSession.CameraFacing facing) {
            if (zoomResetAnimator != null) zoomResetAnimator.cancel();
            zoomProgress = 0f;
            updateZoomBadgeText(1f);
            setZoomRulerExpanded(false, false);
            updateZoomPresetSelection();
            startCameraFlipAnimation(facing);
        }

        @Override
        public void onCameraSwitchCompleted(@NonNull RoundVideoSession.CameraFacing facing) {
            if (!cameraFlipInProgress || facing != targetFlipFacing) return;
            cameraFlipSessionReady = true;
            FileLog.d("RoundVideo camera flip session ready: facing=" + facing
                    + ", elapsedMs=" + getCameraFlipElapsedMs());
            maybeFinishCameraFlip();
        }

        @Override
        public void onCameraSwitchFirstFrame() {
            cameraFlipFirstFrameReady = true;
            FileLog.d("RoundVideo camera flip first frame: elapsedMs="
                    + getCameraFlipElapsedMs());
            hideCameraSwitchPlaceholder(true);
            maybeFinishCameraFlip();
        }

        @Override
        public void onPreviewReady(long durationMs, long trimStartMs, long trimEndMs) {
            progressView.setProgress(durationMs / 60_000f);
            muted = false;
            muteImageView.setAlpha(0f);
            // A send deferred while pausing finishes right away; the host already left the
            // recording UI and must not switch to the preview.
            if (pendingSend != null) return;
            File previewFile = session == null ? null : session.getPreviewFile();
            if (previewFile == null) return;
            videoEditedInfo = createVideoEditedInfo(previewFile, durationMs, null);
            videoEditedInfo.startTime = trimStartMs > 0 ? trimStartMs : -1;
            videoEditedInfo.endTime = trimEndMs < durationMs ? trimEndMs : -1;
            NotificationCenter.getInstance(currentAccount).postNotificationName(
                    NotificationCenter.audioDidSent,
                    recordingGuid,
                    videoEditedInfo,
                    previewFile.getAbsolutePath(),
                    new ArrayList<>()
            );
            float duration = Math.max(1L, durationMs);
            dispatchTrimRange(trimStartMs / duration, trimEndMs / duration);
        }

        @Override
        public void onPreviewFirstFrame() {
            hideInitialPlaceholder();
        }

        @Override
        public void onCompleted(@NonNull RoundVideoSession.Result result) {
            completeSend(result);
        }

        @Override
        public void onError(@NonNull Exception error) {
            startHeavyOperations();
            FileLog.e(error);
            if (upload != null) upload.release(true);
            upload = null;
            if (sendDetached) {
                // The session releases itself on failure; nothing is left for the host.
                sendDetached = false;
                session = null;
                return;
            }
            MediaController.getInstance().requestRecordAudioFocus(false);
            if (startedNotificationSent) {
                postRecordStopped(6);
            } else {
                NotificationCenter.getInstance(currentAccount).postNotificationName(
                    NotificationCenter.recordStartError,
                    recordingGuid
                );
            }
            startAnimation(false, false);
        }
    };

    private void stopHeavyOperations() {
        if (heavyOperationsStopped) return;
        heavyOperationsStopped = true;
        NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.stopAllHeavyOperations,
                512
        );
    }

    private void startHeavyOperations() {
        if (!heavyOperationsStopped) return;
        heavyOperationsStopped = false;
        NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.startAllHeavyOperations,
                512
        );
    }

    private void pauseForPreview() {
        if (session == null || stateInfo == null
                || stateInfo.getState() != RoundVideoSession.State.RECORDING) {
            return;
        }
        postRecordStopped(2);
        session.pauseRecording();
    }

    private void postRecordStopped(int reason) {
        if (stopNotificationSent && reason == 2) return;
        stopNotificationSent = true;
        NotificationCenter.getInstance(currentAccount).postNotificationName(
                NotificationCenter.recordStopped,
                recordingGuid,
                reason
        );
    }

    private long getCurrentDurationMs() {
        if (session == null || stateInfo == null) return 0L;
        if (stateInfo.getState() == RoundVideoSession.State.RECORDING) {
            return session.getRecordedDurationMs();
        }
        return stateInfo.getRecordedDurationMs();
    }

    private void applyExternalTrim() {
        if (session == null || stateInfo == null || videoEditedInfo == null) return;
        long duration = stateInfo.getRecordedDurationMs();
        long start = Math.max(0L, videoEditedInfo.startTime);
        long end = videoEditedInfo.endTime < 0
                ? duration
                : Math.min(duration, videoEditedInfo.endTime);
        session.setTrimRange(start, end);
    }

    private void completeSend(@NonNull RoundVideoSession.Result result) {
        SendOptions options = pendingSend;
        if (options == null) return;
        pendingSend = null;
        sent = true;
        TelegramRoundVideoUpload.UploadInfo uploadInfo = upload == null
                ? null
                : upload.getUploadInfo(result.getOutputId(), result.getFile());
        VideoEditedInfo info = createVideoEditedInfo(
                result.getFile(),
                result.getDurationMs(),
                uploadInfo
        );
        info.muted = !result.hasAudio();
        MediaController.PhotoEntry entry = new MediaController.PhotoEntry(
                0,
                0,
                0,
                result.getFile().getAbsolutePath(),
                0,
                true,
                0,
                0,
                0
        );
        entry.ttl = options.ttl;
        entry.effectId = options.effectId;
        delegate.sendMedia(
                entry,
                info,
                options.notify,
                options.scheduleDate,
                options.scheduleRepeatPeriod,
                false,
                options.stars
        );
        if (upload != null) upload.release(false);
        upload = null;
        MediaController.getInstance().requestRecordAudioFocus(false);
        if (sendDetached) {
            // Released by the session itself right after this completion callback.
            sendDetached = false;
            session = null;
        }
    }

    private VideoEditedInfo createVideoEditedInfo(
            @NonNull File file,
            long durationMs,
            TelegramRoundVideoUpload.UploadInfo uploadInfo
    ) {
        VideoEditedInfo info = new VideoEditedInfo();
        info.startTime = -1;
        info.endTime = -1;
        info.estimatedDuration = durationMs;
        info.estimatedSize = Math.max(1L, uploadInfo == null ? file.length() : uploadInfo.size);
        info.roundVideo = true;
        info.framerate = session == null || session.getActiveFrameRate() == null
                ? RoundVideoSession.FrameRate.FPS_30.getValue()
                : session.getActiveFrameRate().getValue();
        int outputSize = activeOutputResolution == null
                ? RoundVideoSession.OutputResolution.P480.getSize()
                : activeOutputResolution.getSize();
        info.resultWidth = info.originalWidth = outputSize;
        info.resultHeight = info.originalHeight = outputSize;
        info.originalPath = file.getAbsolutePath();
        if (uploadInfo != null) {
            info.file = uploadInfo.inputFile;
            info.encryptedFile = uploadInfo.encryptedFile;
            info.key = uploadInfo.key;
            info.iv = uploadInfo.iv;
        }
        return info;
    }

    private void switchCamera() {
        if (session == null || stateInfo == null || capabilities == null
                || !stateInfo.canControlCamera()) {
            return;
        }
        if (cameraFlipInProgress || stateInfo.isCameraSwitching()) return;
        RoundVideoSession.CameraFacing current = capabilities.getRequestedFacing();
        RoundVideoSession.CameraFacing facing =
                current == RoundVideoSession.CameraFacing.FRONT
                        ? RoundVideoSession.CameraFacing.BACK
                        : RoundVideoSession.CameraFacing.FRONT;
        if (session.setCameraFacing(facing)) {
            switchCameraDrawable.setCurrentFrame(0);
            switchCameraDrawable.start();
        }
    }

    private void toggleFlash() {
        if (session == null || stateInfo == null || capabilities == null) return;
        if (session.setFlashEnabled(!stateInfo.isFlashEnabled())) {
            updateFlashIcon();
        }
    }

    private void updateFlashIcon() {
        boolean enabled = stateInfo != null && stateInfo.isFlashEnabled();
        if (enabled) {
            if (flashOffDrawable == null) {
                flashOffDrawable = new RLottieDrawable(
                        R.raw.roundcamera_flash_off,
                        buttonIconSize,
                        buttonIconSize
                );
                flashOffDrawable.setCallback(flashButton);
            }
            flashButton.setImageDrawable(flashOffDrawable);
        } else {
            if (flashOnDrawable == null) {
                flashOnDrawable = new RLottieDrawable(
                        R.raw.roundcamera_flash_on,
                        buttonIconSize,
                        buttonIconSize
                );
                flashOnDrawable.setCallback(flashButton);
            }
            flashButton.setImageDrawable(flashOnDrawable);
        }
    }

    private void updateButtons() {
        boolean cameraControls = stateInfo != null
                && stateInfo.canControlCamera();
        cameraControls = cameraControls && !stateInfo.isCameraSwitching() && !cameraFlipInProgress;
        switchCameraButton.setEnabled(cameraControls);
        flashButton.setEnabled(cameraControls
                && capabilities != null
                && capabilities.getFlashType() != RoundVideoSession.FlashType.NONE);
        updateFlashIcon();
    }

    private void togglePreviewMuted() {
        if (session == null || stateInfo == null
                || stateInfo.getState() != RoundVideoSession.State.PREVIEWING) {
            return;
        }
        muted = !muted;
        session.setPreviewMuted(muted);
        if (videoEditedInfo != null) videoEditedInfo.muted = muted;
        muteImageView.animate().cancel();
        muteImageView.animate().alpha(muted ? 1f : 0f).setDuration(180L).start();
    }

    private int getZoomAccentColor() {
        int accent = SharedSettings.lotusAccentColor.get();
        if (accent != 0) {
            return accent;
        }
        return Theme.getColor(Theme.key_chats_actionBackground, resourcesProvider);
    }

    private float getMaxZoomRatio() {
        if (capabilities == null) {
            return 10f;
        }
        return Math.max(1f, capabilities.getMaximumZoomRatio());
    }

    private float getCurrentZoomRatio() {
        float maxZoomRatio = getMaxZoomRatio();
        return clamp(1f + zoomProgress * (maxZoomRatio - 1f), 1f, maxZoomRatio);
    }

    private static String formatZoomLabel(float ratio) {
        float rounded = Math.round(ratio * 10f) / 10f;
        if (Math.abs(rounded - Math.round(rounded)) < 0.05f) {
            return Math.round(rounded) + "x";
        }
        return String.format(java.util.Locale.getDefault(), "%.1fx", rounded);
    }

    private void updateZoomBadgeText(float ratio) {
        if (zoomBadgeView == null) return;
        zoomBadgeView.setText(formatZoomLabel(ratio));
        if (zoomBadgeView.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) zoomBadgeView.getBackground()).setColor(getZoomAccentColor());
        }
    }

    private void applyZoomRatio(float ratio, boolean withHaptic) {
        float maxZoomRatio = getMaxZoomRatio();
        float clampedRatio = clamp(ratio, 1f, maxZoomRatio);
        zoomProgress = maxZoomRatio <= 1f
                ? 0f
                : clamp((clampedRatio - 1f) / (maxZoomRatio - 1f), 0f, 1f);
        if (session != null) {
            session.setZoom(zoomProgress);
        }
        updateZoomBadgeText(clampedRatio);
        if (zoomRulerView != null) {
            zoomRulerView.setZoomRatio(clampedRatio, maxZoomRatio);
        }
        updateZoomPresetSelection();
        if (withHaptic) {
            int step = Math.round(ratioToRulerPos(clampedRatio) * 5f);
            if (step != lastZoomHapticStep) {
                lastZoomHapticStep = step;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        }
    }

    private void setZoomRulerExpanded(boolean expanded, boolean animated) {
        removeCallbacks(collapseZoomRulerRunnable);
        if (zoomRulerExpanded == expanded && animated) {
            return;
        }
        zoomRulerExpanded = expanded;
        boolean showPresets = SharedSettings.roundVideoZoomPresets.get();
        if (zoomRulerView != null) {
            zoomRulerView.animate().cancel();
            if (expanded) {
                zoomRulerView.setZoomRatio(getCurrentZoomRatio(), getMaxZoomRatio());
                zoomRulerView.setVisibility(View.VISIBLE);
                if (animated) {
                    zoomRulerView.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(200L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .start();
                } else {
                    zoomRulerView.setAlpha(1f);
                    zoomRulerView.setScaleX(1f);
                    zoomRulerView.setScaleY(1f);
                }
            } else {
                if (animated) {
                    zoomRulerView.animate()
                            .alpha(0f)
                            .scaleX(0.86f)
                            .scaleY(0.86f)
                            .setDuration(180L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .withEndAction(() -> {
                                if (!zoomRulerExpanded) {
                                    zoomRulerView.setVisibility(View.GONE);
                                }
                            })
                            .start();
                } else {
                    zoomRulerView.setAlpha(0f);
                    zoomRulerView.setScaleX(0.86f);
                    zoomRulerView.setScaleY(0.86f);
                    zoomRulerView.setVisibility(View.GONE);
                }
            }
        }
        if (zoomBadgeView != null) {
            zoomBadgeView.animate().cancel();
            if (expanded) {
                updateZoomBadgeText(getCurrentZoomRatio());
                zoomBadgeView.setVisibility(View.VISIBLE);
                if (animated) {
                    zoomBadgeView.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(200L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .start();
                } else {
                    zoomBadgeView.setAlpha(1f);
                    zoomBadgeView.setScaleX(1f);
                    zoomBadgeView.setScaleY(1f);
                }
            } else {
                if (animated) {
                    zoomBadgeView.animate()
                            .alpha(0f)
                            .scaleX(0.8f)
                            .scaleY(0.8f)
                            .setDuration(180L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .withEndAction(() -> {
                                if (!zoomRulerExpanded) {
                                    zoomBadgeView.setVisibility(View.GONE);
                                }
                            })
                            .start();
                } else {
                    zoomBadgeView.setAlpha(0f);
                    zoomBadgeView.setScaleX(0.8f);
                    zoomBadgeView.setScaleY(0.8f);
                    zoomBadgeView.setVisibility(View.GONE);
                }
            }
        }
        if (zoomPresetsLayout != null && showPresets) {
            zoomPresetsLayout.animate().cancel();
            if (expanded) {
                if (animated) {
                    zoomPresetsLayout.animate()
                            .alpha(0f)
                            .scaleX(0.86f)
                            .scaleY(0.86f)
                            .setDuration(160L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .start();
                } else {
                    zoomPresetsLayout.setAlpha(0f);
                }
            } else if (opened) {
                zoomPresetsLayout.setVisibility(View.VISIBLE);
                if (animated) {
                    zoomPresetsLayout.animate()
                            .alpha(1f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(200L)
                            .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                            .start();
                } else {
                    zoomPresetsLayout.setAlpha(1f);
                    zoomPresetsLayout.setScaleX(1f);
                    zoomPresetsLayout.setScaleY(1f);
                }
            }
        }
    }

    private void scheduleCollapseZoomRuler() {
        removeCallbacks(collapseZoomRulerRunnable);
        postDelayed(collapseZoomRulerRunnable, 1200L);
    }

    /** Maps a zoom ratio (1..10) onto a piecewise-linear ruler axis where 1->0, 2->1, 5->2, 10->3. */
    private static float ratioToRulerPos(float ratio) {
        if (ratio <= 1f) return 0f;
        if (ratio <= 2f) return (ratio - 1f);
        if (ratio <= 5f) return 1f + (ratio - 2f) / 3f;
        if (ratio <= 10f) return 2f + (ratio - 5f) / 5f;
        return 3f + (ratio - 10f) / 10f;
    }

    private static float rulerPosToRatio(float pos) {
        if (pos <= 0f) return 1f;
        if (pos <= 1f) return 1f + pos;
        if (pos <= 2f) return 2f + (pos - 1f) * 3f;
        if (pos <= 3f) return 5f + (pos - 2f) * 5f;
        return 10f + (pos - 3f) * 10f;
    }

    private static float pointerDistance(MotionEvent event, int index1, int index2) {
        return (float) Math.hypot(
                event.getX(index2) - event.getX(index1),
                event.getY(index2) - event.getY(index1)
        );
    }

    private void finishZoomGesture() {
        if (!pinchZoomActive) return;
        pinchZoomActive = false;
        zoomPointerId1 = -1;
        zoomPointerId2 = -1;
        lastZoomHapticStep = -1;
        if (!SharedSettings.roundVideoStaticZoom.get()) {
            animateZoomReset();
        } else {
            scheduleCollapseZoomRuler();
        }
    }

    private void animateZoomReset() {
        if (session == null) return;
        removeCallbacks(collapseZoomRulerRunnable);
        if (zoomResetAnimator != null) zoomResetAnimator.cancel();
        zoomResetAnimator = ValueAnimator.ofFloat(zoomProgress, 0f);
        zoomResetAnimator.setDuration(320L);
        zoomResetAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        zoomResetAnimator.addUpdateListener(animation -> {
            zoomProgress = (float) animation.getAnimatedValue();
            if (session != null) session.setZoom(zoomProgress);
            float ratio = getCurrentZoomRatio();
            updateZoomBadgeText(ratio);
            if (zoomRulerView != null) {
                zoomRulerView.setZoomRatio(ratio, getMaxZoomRatio());
            }
            updateZoomPresetSelection();
        });
        zoomResetAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation == zoomResetAnimator && !pinchZoomActive) {
                    scheduleCollapseZoomRuler();
                }
            }
        });
        zoomResetAnimator.start();
    }

    private void animateToZoomPreset(float targetMultiplier) {
        if (session == null || cameraFlipInProgress || stateInfo == null || !stateInfo.canControlCamera()) return;
        float maxZoomRatio = capabilities == null ? 5f : Math.max(1f, capabilities.getMaximumZoomRatio());
        float clampedTarget = Math.min(targetMultiplier, maxZoomRatio);
        float targetProgress = maxZoomRatio <= 1f ? 0f : clamp((clampedTarget - 1f) / (maxZoomRatio - 1f), 0f, 1f);
        if (zoomResetAnimator != null) zoomResetAnimator.cancel();
        zoomResetAnimator = ValueAnimator.ofFloat(zoomProgress, targetProgress);
        zoomResetAnimator.setDuration(220L);
        zoomResetAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        zoomResetAnimator.addUpdateListener(animation -> {
            zoomProgress = (float) animation.getAnimatedValue();
            if (session != null) session.setZoom(zoomProgress);
            updateZoomPresetSelection();
        });
        zoomResetAnimator.start();
    }

    private void animateZoomButtonTap(int idx) {
        if (idx < 0 || idx >= zoomPresetViews.length) return;
        TextView tv = zoomPresetViews[idx];
        if (tv == null) return;
        tv.animate().cancel();
        tv.animate()
                .scaleX(1.16f)
                .scaleY(1.16f)
                .setDuration(90L)
                .setInterpolator(CubicBezierInterpolator.EASE_OUT)
                .withEndAction(() -> tv.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .setInterpolator(new OvershootInterpolator(1.8f))
                        .start())
                .start();
    }

    private void animateZoomPillTo(int targetIndex, boolean animated) {
        if (zoomPillAnimator != null) {
            zoomPillAnimator.cancel();
            zoomPillAnimator = null;
        }
        if (!animated || zoomPresetsLayout == null || !zoomPresetsLayout.isAttachedToWindow()) {
            zoomPillAnimIndex = targetIndex;
            zoomPillScale = 1f;
            if (zoomPresetsLayout != null) {
                zoomPresetsLayout.invalidate();
            }
            applyZoomPresetColors();
            return;
        }
        final float startIndex = zoomPillAnimIndex;
        zoomPillAnimator = ValueAnimator.ofFloat(0f, 1f);
        zoomPillAnimator.setDuration(280L);
        zoomPillAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        zoomPillAnimator.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            zoomPillAnimIndex = startIndex + (targetIndex - startIndex) * t;
            zoomPillScale = 1f - 0.08f * (float) Math.sin(t * Math.PI);
            if (zoomPresetsLayout != null) {
                zoomPresetsLayout.invalidate();
            }
            applyZoomPresetColors();
        });
        zoomPillAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                zoomPillAnimIndex = targetIndex;
                zoomPillScale = 1f;
                if (zoomPresetsLayout != null) {
                    zoomPresetsLayout.invalidate();
                }
                applyZoomPresetColors();
            }
        });
        zoomPillAnimator.start();
    }

    private void applyZoomPresetColors() {
        for (int i = 0; i < zoomPresetViews.length; i++) {
            TextView tv = zoomPresetViews[i];
            if (tv == null) continue;
            float dist = Math.min(1f, Math.abs(zoomPillAnimIndex - i));
            tv.setTextColor(ColorUtils.blendARGB(Color.WHITE, 0xB8F0F0F0, dist));
        }
    }

    private void updateZoomPresetSelection() {
        if (zoomPresetsLayout == null) return;
        float maxZoomRatio = getMaxZoomRatio();
        float currentRatio = 1f + zoomProgress * (maxZoomRatio - 1f);
        int bestIndex = 0;
        float bestDiff = Float.MAX_VALUE;
        for (int i = 0; i < zoomPresetMultipliers.length; i++) {
            float effectivePreset = Math.min(zoomPresetMultipliers[i], maxZoomRatio);
            float diff = Math.abs(currentRatio - effectivePreset);
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIndex = i;
            }
        }
        boolean indexChanged = bestIndex != selectedZoomPresetIndex;
        selectedZoomPresetIndex = bestIndex;
        for (int i = 0; i < zoomPresetViews.length; i++) {
            TextView tv = zoomPresetViews[i];
            if (tv == null) continue;
            float mult = Math.min(maxZoomRatio, zoomPresetMultipliers[i]);
            boolean available = i == 0 || maxZoomRatio > zoomPresetMultipliers[i - 1];
            tv.setEnabled(available);
            tv.setAlpha(available ? 1f : .35f);
            boolean selected = (i == bestIndex);
            if (selected) {
                tv.setText(formatZoomLabel(currentRatio));
            } else {
                tv.setText(available ? formatZoomLabel(mult) : "—");
            }
            tv.setBackground(null);
            if (indexChanged && selected && zoomPresetsLayout.isAttachedToWindow()) {
                tv.animate().cancel();
                tv.animate()
                        .scaleX(1.10f)
                        .scaleY(1.10f)
                        .setDuration(90L)
                        .withEndAction(() -> tv.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(200L)
                                .setInterpolator(new OvershootInterpolator(1.6f))
                                .start())
                        .start();
            }
        }
        if (indexChanged) {
            animateZoomPillTo(bestIndex, zoomPresetsLayout.isAttachedToWindow());
        } else {
            applyZoomPresetColors();
            zoomPresetsLayout.invalidate();
        }
    }

    private void setScreenFlashEnabled(boolean enabled) {
        Activity activity = delegate.getParentActivity();
        if (activity == null) activity = AndroidUtilities.findActivity(getContext());
        if (activity == null) return;
        WindowManager.LayoutParams attributes = activity.getWindow().getAttributes();
        if (enabled) {
            if (Float.isNaN(previousWindowBrightness)) {
                previousWindowBrightness = attributes.screenBrightness;
            }
            attributes.screenBrightness = 1f;
            flashViews.flashIn(null);
        } else {
            if (!Float.isNaN(previousWindowBrightness)) {
                attributes.screenBrightness = previousWindowBrightness;
                previousWindowBrightness = Float.NaN;
            }
            flashViews.flashOut();
        }
        activity.getWindow().setAttributes(attributes);
    }

    private void updateTranslationY() {
        float baseY = animationTranslationY + panTranslationY;
        cameraContainer.setTranslationY(baseY);
        float circleSize = textureViewSize > 0
                ? textureViewSize
                : Math.round(AndroidUtilities.roundPlayingMessageSize * 0.86f);
        float controlsY = baseY + circleSize * 0.5f + dp(30);
        if (zoomPresetsLayout != null) {
            zoomPresetsLayout.setTranslationY(controlsY);
        }
        if (zoomRulerView != null) {
            zoomRulerView.setTranslationY(controlsY);
        }
        if (zoomBadgeView != null) {
            zoomBadgeView.setTranslationY(baseY + circleSize * 0.5f - dp(4));
        }
    }

    private void showInitialPlaceholder() {
        if (drawInitialPlaceholder) return;
        if (lastBitmap == null) {
            try {
                File file = new File(ApplicationLoader.getFilesDirFixed(), "icthumb.jpg");
                lastBitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
            } catch (Throwable ignore) {
            }
        }
        if (lastBitmap != null) {
            textureOverlayView.setImageBitmap(lastBitmap);
        } else {
            textureOverlayView.setImageResource(R.drawable.icplaceholder);
        }
        drawInitialPlaceholder = true;
        textureOverlayView.animate().cancel();
        textureOverlayView.setAlpha(1f);
        textureOverlayView.invalidate();
    }

    private void hideInitialPlaceholder() {
        if (!drawInitialPlaceholder) return;
        drawInitialPlaceholder = false;
        textureOverlayView.invalidate();
        textureOverlayView.animate().cancel();
        textureOverlayView.animate()
                .alpha(0f)
                .setDuration(120L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void showCameraSwitchPlaceholder() {
        saveLastCameraBitmap(false);
        if (lastBitmap == null) return;
        textureOverlayView.setImageBitmap(lastBitmap);
        switchPlaceholderVisible = true;
        textureOverlayView.animate().cancel();
        textureOverlayView.setAlpha(1f);
    }

    private void startCameraFlipAnimation(
            @NonNull RoundVideoSession.CameraFacing facing
    ) {
        cameraFlipGeneration++;
        if (cameraFlipAnimator != null) {
            cameraFlipAnimator.removeAllListeners();
            cameraFlipAnimator.cancel();
            cameraFlipAnimator = null;
        }
        long flipDuration = CAMERA_FLIP_MINIMUM_DURATION_MS;
        cameraFlipInProgress = true;
        cameraFlipSessionReady = false;
        cameraFlipFirstFrameReady = false;
        cameraFlipAnimationCompleted = false;
        cameraFlipStartedRealtimeMs = SystemClock.elapsedRealtime();
        targetFlipFacing = facing;
        previewContainer.animate().cancel();
        previewContainer.setRotationY(0f);
        AndroidUtilities.cancelRunOnUIThread(cameraFlipTimeoutRunnable);
        AndroidUtilities.runOnUIThread(cameraFlipTimeoutRunnable, CAMERA_SWITCH_TIMEOUT_MS);
        showCameraSwitchPlaceholder();
        previewContainer.setCameraDistance(previewContainer.getMeasuredHeight() * 8f);
        int generation = cameraFlipGeneration;
        cameraFlipAnimator = ValueAnimator.ofFloat(0f, 1f);
        cameraFlipAnimator.setDuration(flipDuration);
        cameraFlipAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        cameraFlipAnimator.addUpdateListener(animation -> {
            if (generation != cameraFlipGeneration) return;
            float progress = (float) animation.getAnimatedValue();
            float rotation = progress < 0.5f ? progress : progress - 1f;
            previewContainer.setRotationY(rotation * 180f);
        });
        cameraFlipAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (generation != cameraFlipGeneration) return;
                previewContainer.setRotationY(0f);
                cameraFlipAnimationCompleted = true;
                cameraFlipAnimator = null;
                FileLog.d("RoundVideo camera flip visual animation completed: elapsedMs="
                        + getCameraFlipElapsedMs());
                maybeFinishCameraFlip();
            }
        });
        cameraFlipAnimator.start();
        FileLog.d("RoundVideo camera flip started: facing=" + facing
                + ", minimumDurationMs=" + flipDuration);
        updateButtons();
    }

    private void maybeFinishCameraFlip() {
        if (!cameraFlipInProgress
                || !cameraFlipAnimationCompleted
                || !cameraFlipSessionReady
                || !cameraFlipFirstFrameReady) {
            return;
        }
        AndroidUtilities.cancelRunOnUIThread(cameraFlipTimeoutRunnable);
        cameraFlipInProgress = false;
        targetFlipFacing = null;
        FileLog.d("RoundVideo camera flip completed: elapsedMs="
                + getCameraFlipElapsedMs());
        updateButtons();
    }

    private void cancelCameraFlipAnimation() {
        AndroidUtilities.cancelRunOnUIThread(cameraFlipTimeoutRunnable);
        targetFlipFacing = null;
        if (!cameraFlipInProgress && cameraFlipAnimator == null) return;
        cameraFlipGeneration++;
        if (cameraFlipAnimator != null) {
            cameraFlipAnimator.removeAllListeners();
            cameraFlipAnimator.cancel();
            cameraFlipAnimator = null;
        }
        previewContainer.animate().cancel();
        previewContainer.animate().setListener(null);
        previewContainer.setRotationY(0f);
        cameraFlipInProgress = false;
        cameraFlipSessionReady = false;
        cameraFlipFirstFrameReady = false;
        cameraFlipAnimationCompleted = false;
        hideCameraSwitchPlaceholder(false);
    }

    private long getCameraFlipElapsedMs() {
        return cameraFlipStartedRealtimeMs == 0L
                ? 0L
                : Math.max(0L, SystemClock.elapsedRealtime() - cameraFlipStartedRealtimeMs);
    }

    private void hideCameraSwitchPlaceholder(boolean animated) {
        if (!switchPlaceholderVisible) return;
        switchPlaceholderVisible = false;
        textureOverlayView.animate().cancel();
        if (animated) {
            textureOverlayView.animate().alpha(0f).setDuration(120L)
                    .setInterpolator(new DecelerateInterpolator()).start();
        } else {
            textureOverlayView.setAlpha(0f);
        }
    }

    private void saveLastCameraBitmap(boolean persist) {
        if (!textureView.isAvailable()) return;
        Bitmap bitmap = textureView.getBitmap(
                SWITCH_PREVIEW_BITMAP_SIZE,
                SWITCH_PREVIEW_BITMAP_SIZE
        );
        if (bitmap == null) return;
        try {
            if (bitmap.getWidth() == 0
                    || bitmap.getHeight() == 0
                    || bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2) == 0) {
                return;
            }
            bitmap = applyPreviewBitmapTransform(bitmap);
            Utilities.stackBlurBitmap(bitmap, 15);
            Bitmap previous = lastBitmap;
            lastBitmap = bitmap;
            if (previous != null && previous != bitmap && !previous.isRecycled()) {
                previous.recycle();
            }
            if (persist) {
                try (FileOutputStream stream = new FileOutputStream(
                        new File(ApplicationLoader.getFilesDirFixed(), "icthumb.jpg")
                )) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 87, stream);
                } catch (Throwable ignore) {
                }
            }
        } finally {
            if (bitmap != lastBitmap) bitmap.recycle();
        }
    }

    private Bitmap applyPreviewBitmapTransform(@NonNull Bitmap source) {
        if (textureView.getWidth() <= 0 || textureView.getHeight() <= 0) return source;
        textureView.getTransform(previewBitmapMatrix);
        if (previewBitmapMatrix.isIdentity()) return source;

        previewBitmapMatrix.getValues(previewBitmapMatrixValues);
        float scaleX = source.getWidth() / (float) textureView.getWidth();
        float scaleY = source.getHeight() / (float) textureView.getHeight();
        previewBitmapMatrixValues[Matrix.MSKEW_X] *= scaleX / scaleY;
        previewBitmapMatrixValues[Matrix.MTRANS_X] *= scaleX;
        previewBitmapMatrixValues[Matrix.MSKEW_Y] *= scaleY / scaleX;
        previewBitmapMatrixValues[Matrix.MTRANS_Y] *= scaleY;
        previewBitmapMatrixValues[Matrix.MPERSP_0] /= scaleX;
        previewBitmapMatrixValues[Matrix.MPERSP_1] /= scaleY;
        previewBitmapMatrix.setValues(previewBitmapMatrixValues);

        Bitmap transformed = Bitmap.createBitmap(
                source.getWidth(),
                source.getHeight(),
                Bitmap.Config.ARGB_8888
        );
        Canvas canvas = new Canvas(transformed);
        canvas.drawBitmap(source, previewBitmapMatrix, previewBitmapPaint);
        source.recycle();
        return transformed;
    }

    private TextureView createTextureView(Context context) {
        TextureView view = new TextureView(context) {
            @Override
            public void invalidate() {
                onPreviewTextureInvalidated();
                super.invalidate();
            }
        };
        view.setOpaque(true);
        view.setClickable(true);
        view.setCameraDistance(dp(8000));
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View target, Outline outline) {
                outline.setOval(0, 0, target.getWidth(), target.getHeight());
            }
        });
        view.setClipToOutline(true);
        return view;
    }

    private void onPreviewTextureInvalidated() {
        if (handlingPreviewTextureInvalidate || !isRecordingState()) return;
        handlingPreviewTextureInvalidate = true;
        try {
            lastPreviewUiFrameRealtimeNs = SystemClock.elapsedRealtimeNanos();
            updateRecordingUiFrame();
        } finally {
            handlingPreviewTextureInvalidate = false;
        }
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private final class CameraContainer extends InstantCameraViewBase.InstantViewCameraContainer {
        private ImageReceiver imageReceiver;
        private float imageProgress;
        private boolean messageTransition;

        CameraContainer(Context context) {
            super(context);
            setWillNotDraw(false);
        }

        @Override
        public void setImageReceiver(ImageReceiver imageReceiver) {
            if (this.imageReceiver == null) imageProgress = 0f;
            this.imageReceiver = imageReceiver;
            invalidate();
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            if (imageReceiver == null) return;
            if (imageProgress < 1f) {
                imageProgress = Math.min(1f, imageProgress + 16f / 250f);
                invalidate();
            }
            canvas.save();
            canvas.translate(
                    progressView.getLeft() + previewContainer.getLeft() + textureView.getLeft(),
                    progressView.getTop() + previewContainer.getTop() + textureView.getTop()
            );
            if (imageReceiver.getImageWidth() != textureView.getWidth()) {
                float scale = textureView.getWidth() / imageReceiver.getImageWidth();
                canvas.scale(scale, scale);
            }
            canvas.translate(-imageReceiver.getImageX(), -imageReceiver.getImageY());
            float oldAlpha = imageReceiver.getAlpha();
            imageReceiver.setAlpha(imageProgress);
            imageReceiver.draw(canvas);
            imageReceiver.setAlpha(oldAlpha);
            canvas.restore();
        }
    }

    private static final class SendOptions {
        final boolean notify;
        final int scheduleDate;
        final int scheduleRepeatPeriod;
        final int ttl;
        final long effectId;
        final long stars;

        SendOptions(
                boolean notify,
                int scheduleDate,
                int scheduleRepeatPeriod,
                int ttl,
                long effectId,
                long stars
        ) {
            this.notify = notify;
            this.scheduleDate = scheduleDate;
            this.scheduleRepeatPeriod = scheduleRepeatPeriod;
            this.ttl = ttl;
            this.effectId = effectId;
            this.stars = stars;
        }
    }

    /**
     * Interactive horizontal zoom ruler (1 .. 2 .. 5 .. 10) matching the camera dial UX.
     * Supports both real-time synchronization during 2-finger pinch and direct 1-finger scrubbing.
     */
    private final class ZoomRulerView extends View {
        private static final float SEGMENT_PX_DP = 56f;
        private static final int SUBTICKS_PER_SEGMENT = 5;

        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint centerIndicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bgRect = new RectF();
        private final RectF indicatorRect = new RectF();

        private float currentRatio = 1f;
        private float maxRatio = 10f;
        private boolean scrubbing;
        private float dragStartRawX;
        private float dragStartRulerPos;

        ZoomRulerView(Context context) {
            super(context);
            bgPaint.setColor(0xB8000000);
            tickPaint.setStrokeCap(Paint.Cap.ROUND);
            centerIndicatorPaint.setStyle(Paint.Style.FILL);
            labelPaint.setTextSize(dp(11.5f));
            labelPaint.setTypeface(AndroidUtilities.bold());
            labelPaint.setTextAlign(Paint.Align.CENTER);
        }

        void setZoomRatio(float ratio, float max) {
            this.maxRatio = Math.max(1f, max);
            this.currentRatio = clamp(ratio, 1f, this.maxRatio);
            invalidate();
        }

        void beginExternalDrag(float rawX) {
            removeCallbacks(collapseZoomRulerRunnable);
            if (zoomResetAnimator != null) zoomResetAnimator.cancel();
            scrubbing = true;
            dragStartRawX = rawX;
            dragStartRulerPos = ratioToRulerPos(currentRatio);
        }

        void updateExternalDrag(float rawX) {
            if (!scrubbing) return;
            float segPx = dp(SEGMENT_PX_DP);
            float maxPos = ratioToRulerPos(getMaxZoomRatio());
            float newPos = clamp(dragStartRulerPos - (rawX - dragStartRawX) / segPx, 0f, maxPos);
            applyZoomRatio(rulerPosToRatio(newPos), true);
        }

        void endExternalDrag() {
            if (!scrubbing) return;
            scrubbing = false;
            lastZoomHapticStep = -1;
            scheduleCollapseZoomRuler();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (session == null || stateInfo == null || !stateInfo.canControlCamera()) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    beginExternalDrag(event.getRawX());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    updateExternalDrag(event.getRawX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    endExternalDrag();
                    return true;
            }
            return super.onTouchEvent(event);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            bgRect.set(0, 0, w, h);
            float rad = h * 0.5f;
            canvas.drawRoundRect(bgRect, rad, rad, bgPaint);

            float cx = w * 0.5f;
            float segPx = dp(SEGMENT_PX_DP);
            float currentPos = ratioToRulerPos(currentRatio);
            float maxPos = ratioToRulerPos(maxRatio);
            int totalSubTicks = Math.max(1, Math.round(maxPos * SUBTICKS_PER_SEGMENT));
            int accent = getZoomAccentColor();

            float tickTopMajor = dp(11);
            float tickBottomMajor = dp(24);
            float tickTopMinor = dp(14);
            float tickBottomMinor = dp(22);
            float labelY = dp(38);
            float fadeEdge = dp(26);

            for (int i = 0; i <= totalSubTicks; i++) {
                float pos = (float) i / SUBTICKS_PER_SEGMENT;
                if (pos > maxPos + 0.001f) break;
                float x = cx + (pos - currentPos) * segPx;
                if (x < dp(10) || x > w - dp(10)) continue;

                float edgeFactor = Math.min(
                        clamp((x - dp(10)) / fadeEdge, 0f, 1f),
                        clamp((w - dp(10) - x) / fadeEdge, 0f, 1f)
                );

                boolean isMajor = (i % SUBTICKS_PER_SEGMENT == 0);
                float distToCenter = Math.abs(x - cx);
                boolean nearCenter = distToCenter < dp(4.5f);

                if (isMajor) {
                    int baseAlpha = Math.round(235 * edgeFactor);
                    tickPaint.setColor(nearCenter ? ColorUtils.setAlphaComponent(accent, baseAlpha)
                            : Color.argb(baseAlpha, 255, 255, 255));
                    tickPaint.setStrokeWidth(dp(1.6f));
                    canvas.drawLine(x, tickTopMajor, x, tickBottomMajor, tickPaint);

                    int anchorIdx = i / SUBTICKS_PER_SEGMENT;
                    String label;
                    if (anchorIdx == 0) label = "1";
                    else if (anchorIdx == 1) label = "2";
                    else if (anchorIdx == 2) label = "5";
                    else if (anchorIdx == 3) label = "10";
                    else label = String.valueOf(Math.round(rulerPosToRatio(pos)));

                    boolean activeLabel = distToCenter < dp(16);
                    int labelColor = activeLabel ? accent : 0xB8FFFFFF;
                    labelPaint.setColor(ColorUtils.setAlphaComponent(labelColor, Math.round(Color.alpha(labelColor) * edgeFactor)));
                    canvas.drawText(label, x, labelY, labelPaint);
                } else {
                    int minorAlpha = Math.round(115 * edgeFactor);
                    tickPaint.setColor(Color.argb(minorAlpha, 255, 255, 255));
                    tickPaint.setStrokeWidth(dp(1.2f));
                    canvas.drawLine(x, tickTopMinor, x, tickBottomMinor, tickPaint);
                }
            }

            // Fixed center accent indicator needle
            centerIndicatorPaint.setColor(accent);
            float indHalfW = dp(1.4f);
            indicatorRect.set(cx - indHalfW, dp(7), cx + indHalfW, dp(26));
            canvas.drawRoundRect(indicatorRect, indHalfW, indHalfW, centerIndicatorPaint);
        }
    }

    private void showLotusBurstSettingsDialog(Context context) {
        if (context == null) return;
        final int[] durations = {1500, 2500, 3500, 5000, 7000};
        final String[] originLabels = {
                "Авто (по эффекту)",
                "Снизу вверх (фонтан)",
                "Сверху вниз (дождь)",
                "Из центра (взрыв)",
                "С краёв к центру",
                "Вихрь (спираль)",
                "Хаотично по экрану",
                "🎯 Бросок в экран (шмяк!)"
        };
        final String[] densityLabels = {"Мало (14)", "Средне (28)", "Много (46)", "Максимум (68)"};
        final String[] scaleLabels = {"Маленький", "Средний", "Большой"};
        final int[] volumes = {25, 50, 80, 100};

        int curDur = org.telegram.utils.settings.SharedSettings.lotusRoundBurstDurationMs.get();
        int curOrigin = Math.max(0, Math.min(originLabels.length - 1, org.telegram.utils.settings.SharedSettings.lotusRoundBurstOrigin.get()));
        int curDensity = Math.max(0, Math.min(densityLabels.length - 1, org.telegram.utils.settings.SharedSettings.lotusRoundBurstDensity.get()));
        int curScale = Math.max(0, Math.min(scaleLabels.length - 1, org.telegram.utils.settings.SharedSettings.lotusRoundBurstScale.get()));
        boolean curSound = org.telegram.utils.settings.SharedSettings.lotusRoundBurstSoundEnabled.get();
        int curVol = org.telegram.utils.settings.SharedSettings.lotusRoundBurstSoundVolume.get();
        boolean curCombo = org.telegram.utils.settings.SharedSettings.lotusRoundBurstComboMode.get();

        CharSequence[] items = new CharSequence[]{
                "⏱ Длительность: " + String.format(java.util.Locale.US, "%.1f сек", curDur / 1000f),
                "🎯 Откуда вылетают: " + originLabels[curOrigin],
                "✨ Количество частиц: " + densityLabels[curDensity],
                "🔍 Размер частиц: " + scaleLabels[curScale],
                "🔊 Звук в кружке: " + (curSound ? "Вкл" : "Выкл"),
                "🎚 Громкость звука: " + curVol + "%",
                "🔥 Комбо-режим (наложение): " + (curCombo ? "Вкл" : "Выкл")
        };

        org.telegram.ui.ActionBar.AlertDialog.Builder builder = new org.telegram.ui.ActionBar.AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle("Настройки эффектов кружков");
        builder.setItems(items, (dialog, which) -> {
            switch (which) {
                case 0: {
                    int next = durations[0];
                    for (int i = 0; i < durations.length; i++) {
                        if (durations[i] == curDur) {
                            next = durations[(i + 1) % durations.length];
                            break;
                        }
                    }
                    org.telegram.utils.settings.SharedSettings.lotusRoundBurstDurationMs.set(next);
                    break;
                }
                case 1:
                    org.telegram.utils.settings.SharedSettings.lotusRoundBurstOrigin.set((curOrigin + 1) % originLabels.length);
                    break;
                case 2:
                    org.telegram.utils.settings.SharedSettings.lotusRoundBurstDensity.set((curDensity + 1) % densityLabels.length);
                    break;
                case 3:
                    org.telegram.utils.settings.SharedSettings.lotusRoundBurstScale.set((curScale + 1) % scaleLabels.length);
                    break;
                case 4:
                    org.telegram.utils.settings.SharedSettings.lotusRoundBurstSoundEnabled.set(!curSound);
                    break;
                case 5: {
                    int next = volumes[0];
                    for (int i = 0; i < volumes.length; i++) {
                        if (volumes[i] == curVol) {
                            next = volumes[(i + 1) % volumes.length];
                            break;
                        }
                    }
                    org.telegram.utils.settings.SharedSettings.lotusRoundBurstSoundVolume.set(next);
                    break;
                }
                case 6:
                    org.telegram.utils.settings.SharedSettings.lotusRoundBurstComboMode.set(!curCombo);
                    break;
            }
            showLotusBurstSettingsDialog(context);
        });
        builder.setPositiveButton(LocaleController.getString(R.string.OK), null);
        builder.show();
    }
}
