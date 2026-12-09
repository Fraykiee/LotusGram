package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.LocaleController.getString;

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
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;

/**
 * Rich profile music card displaying album cover artwork, extracted adaptive gradient backdrop,
 * track metadata, live playback progress, and a direct play/pause control.
 */
public class ProfileMusicCardCell extends View implements NotificationCenter.NotificationCenterDelegate, Theme.Colorable {

    private final int currentAccount;
    private final Theme.ResourcesProvider resourcesProvider;

    private final ImageReceiver coverReceiver = new ImageReceiver(this);
    private final Drawable fallbackNoteIcon;
    private final PlayPauseDrawable playPauseDrawable;
    private final ButtonBounce bounce = new ButtonBounce(this);

    private final RectF cardRect = new RectF();
    private final RectF coverRect = new RectF();
    private final RectF playRect = new RectF();
    private final RectF playTouchRect = new RectF();
    private final RectF progressTrackRect = new RectF();
    private final RectF progressFillRect = new RectF();
    private final Path cardClipPath = new Path();

    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverPlaceholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playButtonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint playButtonBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private TLRPC.Document document;
    private MessagesController.PeerColor peerColor;
    private int durationSeconds;

    private Text titleText;
    private Text artistText;
    private Text metaText;

    private int currentColorStart;
    private int currentColorEnd;
    private int fromColorStart;
    private int fromColorEnd;
    private int targetColorStart;
    private int targetColorEnd;
    private boolean hasCoverColor;
    private ValueAnimator colorAnimator;

    private float lastGradientWidth;
    private float lastGradientHeight;

    private boolean isCurrentTrack;
    private boolean isPlaying;
    private float playProgress;
    private int playSec;
    private float wavePhase;
    private boolean pressedPlayButton;

    private Runnable onCardClickListener;
    private Runnable onPlayPauseClickListener;

    public ProfileMusicCardCell(Context context, int currentAccount, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.currentAccount = currentAccount;
        this.resourcesProvider = resourcesProvider;
        setTag(RecyclerListView.TAG_NOT_SECTION);

        coverReceiver.setRoundRadius(dp(12));
        coverReceiver.setCrossfadeWithOldImage(true);
        coverReceiver.setDelegate((imageReceiver, set, thumb, memCache) -> {
            if (!set || thumb || this.peerColor != null) {
                return;
            }
            Bitmap bitmap = imageReceiver.getBitmap();
            if (bitmap != null && !bitmap.isRecycled()) {
                applyExtractedCoverColors(bitmap);
            }
        });

        fallbackNoteIcon = ContextCompat.getDrawable(context, R.drawable.files_music).mutate();
        fallbackNoteIcon.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));

        playPauseDrawable = new PlayPauseDrawable(16);
        playPauseDrawable.setParent(this);
        playPauseDrawable.setColor(Color.WHITE);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dpf2(1f));
        borderPaint.setColor(0x28FFFFFF);

        coverPlaceholderPaint.setColor(0x2BFFFFFF);
        playButtonPaint.setColor(0x2DFFFFFF);
        playButtonBorderPaint.setStyle(Paint.Style.STROKE);
        playButtonBorderPaint.setStrokeWidth(dpf2(1f));
        playButtonBorderPaint.setColor(0x38FFFFFF);

        wavePaint.setColor(0x16FFFFFF);
        progressTrackPaint.setColor(0x2EFFFFFF);
        progressFillPaint.setColor(0xEBFFFFFF);

        applyFallbackColors(false);
    }

    public void setOnCardClickListener(Runnable listener) {
        this.onCardClickListener = listener;
    }

    public void setOnPlayPauseClickListener(Runnable listener) {
        this.onPlayPauseClickListener = listener;
    }

    public void set(TLRPC.Document document, MessagesController.PeerColor peerColor) {
        final boolean documentChanged = (this.document == null) != (document == null)
                || (this.document != null && document != null && this.document.id != document.id);
        final int oldColorId = this.peerColor != null ? this.peerColor.id : -1;
        final int newColorId = peerColor != null ? peerColor.id : -1;
        final boolean peerColorChanged = (this.peerColor == null) != (peerColor == null) || oldColorId != newColorId;
        this.document = document;
        this.peerColor = peerColor;

        if (document == null) {
            coverReceiver.clearImage();
            titleText = null;
            artistText = null;
            metaText = null;
            durationSeconds = 0;
            invalidate();
            return;
        }

        if (documentChanged || titleText == null) {
            hasCoverColor = false;
            applyFallbackColors(false);

            CharSequence title = ProfileMusicView.getTitle(document);
            CharSequence artist = ProfileMusicView.getAuthor(document);
            if (TextUtils.isEmpty(title)) {
                title = getString(R.string.AudioUnknownTitle);
            }
            if (TextUtils.isEmpty(artist)) {
                artist = getString(R.string.AudioUnknownArtist);
            }
            durationSeconds = extractDuration(document);

            titleText = new Text(title, 15.5f, AndroidUtilities.bold());
            artistText = new Text(artist, 13.5f);

            TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(document.thumbs, 360);
            if (!(thumb instanceof TLRPC.TL_photoSize) && !(thumb instanceof TLRPC.TL_photoSizeProgressive)) {
                thumb = null;
            }
            final ImageLocation docThumbLocation = thumb != null ? ImageLocation.getForDocument(thumb, document) : null;
            final String artworkUrl = MessageObject.getArtworkUrl(document, false);
            final String smallArtworkUrl = MessageObject.getArtworkUrl(document, true);
            final ImageLocation smallLocation = docThumbLocation != null
                    ? docThumbLocation
                    : (!TextUtils.isEmpty(smallArtworkUrl) ? ImageLocation.getForPath(smallArtworkUrl) : null);

            if (!TextUtils.isEmpty(artworkUrl)) {
                coverReceiver.setImage(ImageLocation.getForPath(artworkUrl), "120_120", smallLocation, "120_120", null, 0, null, document, 1);
            } else if (smallLocation != null) {
                coverReceiver.setImage(smallLocation, "120_120", null, null, document, 1);
            } else {
                coverReceiver.clearImage();
            }

            setContentDescription(getString(R.string.AccDescrProfileMusic) + " " + artist + " — " + title);
        } else if (this.peerColor != null) {
            hasCoverColor = false;
            applyFallbackColors(peerColorChanged);
        } else if (peerColorChanged) {
            Bitmap bitmap = coverReceiver.getBitmap();
            if (bitmap != null && !bitmap.isRecycled()) {
                applyExtractedCoverColors(bitmap);
            } else {
                hasCoverColor = false;
                applyFallbackColors(true);
            }
        } else if (!hasCoverColor) {
            applyFallbackColors(false);
        }

        syncPlaybackState(false);
        updateMetaText();
        invalidate();
    }

    private static int extractDuration(TLRPC.Document document) {
        if (document == null) {
            return 0;
        }
        for (int i = 0; i < document.attributes.size(); i++) {
            TLRPC.DocumentAttribute attr = document.attributes.get(i);
            if (attr instanceof TLRPC.TL_documentAttributeAudio) {
                return Math.max(0, (int) Math.round(attr.duration));
            }
        }
        return 0;
    }

    private void applyFallbackColors(boolean animated) {
        final boolean isDark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
        int bg1 = 0;
        int bg2 = 0;
        if (peerColor != null) {
            bg1 = peerColor.getBgColor1(isDark);
            bg2 = peerColor.getBgColor2(isDark);
            if (bg1 == 0) {
                bg1 = peerColor.getColor(0, resourcesProvider);
            }
        }
        if (bg1 == 0) {
            bg1 = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        }
        if (bg1 == 0) {
            bg1 = 0xFF8E3B5F;
        }
        int[] pair = deriveCardGradientColors(bg1);
        if (bg2 != 0 && bg2 != bg1) {
            pair[1] = deriveCardGradientColors(bg2)[1];
        }
        setTargetColors(pair[0], pair[1], animated);
    }

    private void applyExtractedCoverColors(Bitmap bitmap) {
        if (peerColor != null) {
            hasCoverColor = false;
            applyFallbackColors(false);
            return;
        }
        hasCoverColor = true;
        int dominant = AndroidUtilities.calcBitmapColor(bitmap);
        int[] pair = deriveCardGradientColors(dominant);
        setTargetColors(pair[0], pair[1], true);
    }

    private static int[] deriveCardGradientColors(int seedColor) {
        float[] hsv = new float[3];
        Color.colorToHSV(seedColor, hsv);
        // Preserve hue while ensuring high white-text contrast and rich saturation.
        if (hsv[1] < 0.25f) {
            hsv[1] = 0.28f;
        } else {
            hsv[1] = Math.min(0.86f, hsv[1] * 1.1f);
        }
        float startVal = Math.max(0.36f, Math.min(0.56f, hsv[2] < 0.22f ? 0.44f : hsv[2]));
        float[] startHsv = new float[]{hsv[0], hsv[1], startVal};
        float[] endHsv = new float[]{
                (hsv[0] + 12f) % 360f,
                Math.min(0.92f, hsv[1] * 1.08f),
                Math.max(0.16f, Math.min(0.29f, startVal * 0.50f))
        };
        return new int[]{Color.HSVToColor(startHsv), Color.HSVToColor(endHsv)};
    }

    private void setTargetColors(int start, int end, boolean animated) {
        if (targetColorStart == start && targetColorEnd == end && (currentColorStart != 0 || currentColorEnd != 0)) {
            return;
        }
        targetColorStart = start;
        targetColorEnd = end;
        if (!animated || currentColorStart == 0) {
            currentColorStart = start;
            currentColorEnd = end;
            lastGradientWidth = 0;
            invalidate();
            return;
        }
        if (colorAnimator != null) {
            colorAnimator.cancel();
        }
        fromColorStart = currentColorStart;
        fromColorEnd = currentColorEnd;
        colorAnimator = ValueAnimator.ofFloat(0f, 1f);
        colorAnimator.setDuration(320);
        colorAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        colorAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            currentColorStart = ColorUtils.blendARGB(fromColorStart, targetColorStart, t);
            currentColorEnd = ColorUtils.blendARGB(fromColorEnd, targetColorEnd, t);
            lastGradientWidth = 0;
            invalidate();
        });
        colorAnimator.start();
    }

    private void syncPlaybackState(boolean animated) {
        MessageObject playingObj = MediaController.getInstance().getPlayingMessageObject();
        TLRPC.Document playingDoc = playingObj != null ? playingObj.getDocument() : null;
        isCurrentTrack = document != null && playingDoc != null && playingDoc.id == document.id;
        isPlaying = isCurrentTrack && !MediaController.getInstance().isMessagePaused();
        if (isCurrentTrack && playingObj != null) {
            playProgress = Math.max(0f, Math.min(1f, playingObj.audioProgress));
            playSec = Math.max(0, playingObj.audioProgressSec);
        } else {
            playProgress = 0f;
            playSec = 0;
        }
        playPauseDrawable.setPause(isPlaying, animated);
        updateMetaText();
    }

    private void updateMetaText() {
        String tag = getString(R.string.LotusProfileMusicTag);
        String text;
        if (isCurrentTrack && durationSeconds > 0) {
            text = AndroidUtilities.formatShortDuration(playSec) + " / " + AndroidUtilities.formatShortDuration(durationSeconds) + " · " + tag;
        } else if (durationSeconds > 0) {
            text = AndroidUtilities.formatShortDuration(durationSeconds) + " · " + tag;
        } else {
            text = tag;
        }
        metaText = new Text(text, 12);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        coverReceiver.onAttachedToWindow();
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.messagePlayingDidStart);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.messagePlayingDidReset);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.messagePlayingProgressDidChanged);
        syncPlaybackState(false);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        coverReceiver.onDetachedFromWindow();
        if (colorAnimator != null) {
            colorAnimator.cancel();
            colorAnimator = null;
        }
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.messagePlayingDidStart);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.messagePlayingDidReset);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.messagePlayingProgressDidChanged);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.messagePlayingPlayStateChanged
                || id == NotificationCenter.messagePlayingDidStart
                || id == NotificationCenter.messagePlayingDidReset) {
            syncPlaybackState(true);
            invalidate();
        } else if (id == NotificationCenter.messagePlayingProgressDidChanged) {
            if (isCurrentTrack) {
                MessageObject playingObj = MediaController.getInstance().getPlayingMessageObject();
                if (playingObj != null) {
                    playProgress = Math.max(0f, Math.min(1f, playingObj.audioProgress));
                    int newSec = Math.max(0, playingObj.audioProgressSec);
                    if (newSec != playSec) {
                        playSec = newSec;
                        updateMetaText();
                    }
                    invalidate();
                }
            }
        }
    }

    @Override
    public void updateColors() {
        if (peerColor != null || !hasCoverColor) {
            applyFallbackColors(false);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(dp(86), MeasureSpec.EXACTLY)
        );
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                if (cardRect.contains(x, y)) {
                    pressedPlayButton = playTouchRect.contains(x, y);
                    bounce.setPressed(true);
                    return true;
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (bounce.isPressed() && !cardRect.contains(x, y)) {
                    bounce.setPressed(false);
                    pressedPlayButton = false;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                bounce.setPressed(false);
                pressedPlayButton = false;
                break;
            case MotionEvent.ACTION_UP:
                if (bounce.isPressed()) {
                    if (pressedPlayButton && playTouchRect.contains(x, y)) {
                        if (onPlayPauseClickListener != null) {
                            onPlayPauseClickListener.run();
                        } else if (onCardClickListener != null) {
                            onCardClickListener.run();
                        }
                    } else if (onCardClickListener != null) {
                        onCardClickListener.run();
                    }
                }
                bounce.setPressed(false);
                pressedPlayButton = false;
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (document == null) {
            return;
        }
        final int w = getWidth();
        final int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        final float horizontalMargin = dp(12);
        final float radius = dp(16);
        cardRect.set(horizontalMargin, 0, w - horizontalMargin, h);

        if (lastGradientWidth != cardRect.width() || lastGradientHeight != cardRect.height()) {
            lastGradientWidth = cardRect.width();
            lastGradientHeight = cardRect.height();
            cardPaint.setShader(new LinearGradient(
                    cardRect.left, cardRect.top,
                    cardRect.right, cardRect.bottom,
                    currentColorStart, currentColorEnd,
                    Shader.TileMode.CLAMP
            ));
            glowPaint.setShader(new RadialGradient(
                    cardRect.left + dp(50), cardRect.centerY(),
                    cardRect.width() * 0.55f,
                    ColorUtils.setAlphaComponent(currentColorStart, 0x70), Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
            ));
        }

        final float scale = bounce.getScale(0.015f);
        canvas.save();
        canvas.scale(scale, scale, cardRect.centerX(), cardRect.centerY());

        canvas.drawRoundRect(cardRect, radius, radius, cardPaint);

        cardClipPath.rewind();
        cardClipPath.addRoundRect(cardRect, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(cardClipPath);

        canvas.drawRoundRect(cardRect, radius, radius, glowPaint);

        // Play/Pause pill bounds on the right (computed before bars so bars anchor cleanly to its left).
        final float playSize = dp(40);
        final float playX = cardRect.right - dp(14) - playSize;
        final float playY = (h - playSize) / 2f;
        playRect.set(playX, playY, playX + playSize, playY + playSize);
        playTouchRect.set(playX - dp(8), 0, cardRect.right, h);

        // Acoustic spectrum motif anchored cleanly to the left of the Play/Pause control.
        final float[] baseRatios = new float[]{0.32f, 0.62f, 0.42f, 0.80f, 0.50f};
        final float barW = dpf2(2.8f);
        final float barGap = dpf2(3.6f);
        final float maxBarH = dp(26);
        final float barsTotalWidth = baseRatios.length * barW + (baseRatios.length - 1) * barGap;
        final float barsStartX = playRect.left - dp(12) - barsTotalWidth;
        wavePaint.setColor(isPlaying ? 0x26FFFFFF : 0x16FFFFFF);
        if (isPlaying) {
            wavePhase += 0.08f;
            postInvalidateOnAnimation();
        }
        for (int i = 0; i < baseRatios.length; i++) {
            float ratio = baseRatios[i];
            if (isPlaying) {
                ratio = 0.28f + 0.62f * (0.5f + 0.5f * (float) Math.sin(wavePhase + i * 0.85f));
            }
            float bh = maxBarH * ratio;
            float bx = barsStartX + i * (barW + barGap);
            float by = cardRect.centerY() - bh / 2f;
            AndroidUtilities.rectTmp.set(bx, by, bx + barW, by + bh);
            canvas.drawRoundRect(AndroidUtilities.rectTmp, barW / 2f, barW / 2f, wavePaint);
        }

        // Cover art on the left.
        final float coverSize = dp(60);
        final float coverX = cardRect.left + dp(13);
        final float coverY = (h - coverSize) / 2f;
        coverRect.set(coverX, coverY, coverX + coverSize, coverY + coverSize);

        canvas.drawRoundRect(coverRect, dp(12), dp(12), coverPlaceholderPaint);
        if (coverReceiver.hasImageSet() && coverReceiver.getBitmap() != null) {
            coverReceiver.setImageCoords(coverRect.left, coverRect.top, coverRect.width(), coverRect.height());
            coverReceiver.draw(canvas);
        } else {
            final int noteSize = dp(26);
            int cx = (int) coverRect.centerX();
            int cy = (int) coverRect.centerY();
            fallbackNoteIcon.setBounds(cx - noteSize / 2, cy - noteSize / 2, cx + noteSize / 2, cy + noteSize / 2);
            fallbackNoteIcon.draw(canvas);
        }
        canvas.drawRoundRect(coverRect, dp(12), dp(12), borderPaint);

        // Draw Play/Pause button on top.
        canvas.drawCircle(playRect.centerX(), playRect.centerY(), playSize / 2f, playButtonPaint);
        canvas.drawCircle(playRect.centerX(), playRect.centerY(), playSize / 2f - dpf2(0.5f), playButtonBorderPaint);
        final int iconSz = dp(18);
        playPauseDrawable.setBounds(
                (int) playRect.centerX() - iconSz / 2,
                (int) playRect.centerY() - iconSz / 2,
                (int) playRect.centerX() + iconSz / 2,
                (int) playRect.centerY() + iconSz / 2
        );
        playPauseDrawable.draw(canvas);

        // Text metadata column.
        final float textLeft = coverRect.right + dp(13);
        final float textRight = Math.max(textLeft, barsStartX - dp(10));
        final float maxTextWidth = Math.max(0, textRight - textLeft);
        if (titleText != null && maxTextWidth > 0) {
            titleText.ellipsize(maxTextWidth);
            titleText.draw(canvas, textLeft, coverRect.top + dp(13), Color.WHITE, 1f);
        }
        if (artistText != null && maxTextWidth > 0) {
            artistText.ellipsize(maxTextWidth);
            artistText.draw(canvas, textLeft, coverRect.top + dp(32), Color.WHITE, 0.88f);
        }
        if (metaText != null && maxTextWidth > 0) {
            metaText.ellipsize(maxTextWidth);
            metaText.draw(canvas, textLeft, coverRect.top + dp(49.5f), Color.WHITE, 0.68f);
        }

        // Bottom live progress bar when this profile track is active.
        if (isCurrentTrack && playProgress > 0f) {
            final float barLeft = cardRect.left + dp(14);
            final float barRight = cardRect.right - dp(14);
            final float barBottom = cardRect.bottom - dp(4.5f);
            final float barTop = barBottom - dpf2(2.5f);
            progressTrackRect.set(barLeft, barTop, barRight, barBottom);
            canvas.drawRoundRect(progressTrackRect, dpf2(1.25f), dpf2(1.25f), progressTrackPaint);
            progressFillRect.set(barLeft, barTop, barLeft + progressTrackRect.width() * playProgress, barBottom);
            canvas.drawRoundRect(progressFillRect, dpf2(1.25f), dpf2(1.25f), progressFillPaint);
        }

        // Crisp card hairline border.
        AndroidUtilities.rectTmp.set(
                cardRect.left + dpf2(0.5f), cardRect.top + dpf2(0.5f),
                cardRect.right - dpf2(0.5f), cardRect.bottom - dpf2(0.5f)
        );
        canvas.drawRoundRect(AndroidUtilities.rectTmp, radius, radius, borderPaint);

        canvas.restore();
        canvas.restore();
    }
}
