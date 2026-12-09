package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.R;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.lotus.LotusSettingsUI;
import org.telegram.utils.recorder.audio.AudioRecordingSession;
import org.telegram.utils.recorder.round.RoundVideoSession;
import org.telegram.utils.settings.SharedSettings;

import java.util.ArrayList;

/**
 * Redesigned Camera and Round Video preferences screen with inline segmented controls
 * and smooth Lotus pill switches.
 */
public class LotusCameraActivity extends UniversalFragment {

    private static final int ID_CAMERA_ENGINE = 1;
    private static final int ID_SEAMLESS_SWITCH = 2;
    private static final int ID_STABILIZATION = 3;
    private static final int ID_MIRROR_FRONT = 4;
    private static final int ID_ZOOM_PRESETS = 5;
    private static final int ID_OUTPUT_RES = 6;
    private static final int ID_CAPTURE_RES = 7;
    private static final int ID_FPS = 8;
    private static final int ID_BITRATE = 9;
    private static final int ID_NOISE_SUPPRESSION = 10;
    private static final int ID_START_REAR = 11;
    private static final int ID_STATIC_ZOOM = 12;
    private static final int ID_ASK_CAMERA = 13;
    private static final int ID_ROUND_EFFECT = 14;

    private static final int[] BITRATE_VALUES = { 800_000, 1_200_000, 2_000_000, 3_000_000 };
    private static final String[] BITRATE_LABELS = { "0.8 Mbps", "1.2 Mbps", "2.0 Mbps", "3.0 Mbps" };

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
        return getString(R.string.LotusCameraTitle);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.LotusCameraEngineSection)));
        String[] engineLabels = { "Camera2", "CameraX", "Camera1" };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_CAMERA_ENGINE,
                getString(R.string.LotusCameraEngine),
                getString(R.string.LotusCameraEngineInfo),
                engineLabels,
                SharedSettings.cameraEngine.get().ordinal(),
                idx -> {
                    SharedSettings.CameraEngine[] vals = SharedSettings.CameraEngine.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.cameraEngine.set(vals[idx]);
                        SharedSettings.roundVideoCamera2Enabled.set(vals[idx] != SharedSettings.CameraEngine.CAMERA1);
                    }
                }));

        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_SEAMLESS_SWITCH, R.drawable.ic_lotus_camera, 0xFF2EB88B,
                getString(R.string.LotusSeamlessCameraSwitch),
                getString(R.string.LotusSeamlessCameraSwitchInfo),
                SharedSettings.seamlessCameraSwitch.get()));

        items.add(UItem.asHeader(getString(R.string.LotusRoundVideoBehavior)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_ASK_CAMERA, R.drawable.ic_lotus_camera, 0xFF5D7DF5,
                getString(R.string.LotusRoundAskCamera),
                getString(R.string.LotusRoundAskCameraInfo),
                SharedSettings.roundVideoAskCameraBeforeRecord.get()));
        items.add(LotusSettingsUI.LotusActionCell.Factory.of(
                ID_ROUND_EFFECT, R.drawable.ic_lotus_round_fx, 0,
                getString(R.string.LotusRoundEffectTitle),
                getString(R.string.LotusRoundEffectInfo),
                getRoundEffectLabel(SharedSettings.lotusRoundVideoEffect.get())));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_START_REAR, R.drawable.ic_lotus_camera, 0xFF2EB88B,
                getString(R.string.LotusRoundStartRear),
                getString(R.string.LotusRoundStartRearInfo),
                SharedSettings.roundVideoStartRear.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_ZOOM_PRESETS, 0, 0xFF2FA8E0,
                getString(R.string.LotusRoundZoomPresets), null,
                SharedSettings.roundVideoZoomPresets.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_STATIC_ZOOM, 0, 0xFF9C5BFF,
                getString(R.string.LotusRoundStaticZoom),
                getString(R.string.LotusRoundStaticZoomInfo),
                SharedSettings.roundVideoStaticZoom.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_STABILIZATION, 0, 0xFF5D7DF5,
                getString(R.string.LotusRoundStabilization), null,
                SharedSettings.roundVideoStabilization.get()));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_MIRROR_FRONT, 0, 0,
                getString(R.string.LotusRoundMirrorFront),
                getString(R.string.LotusRoundVideoBehaviorInfo),
                SharedSettings.roundVideoMirrorFront.get()));

        items.add(UItem.asHeader(getString(R.string.LotusRoundVideoQuality)));
        String[] outLabels = { "480p (HD)", "360p" };
        int outIdx = SharedSettings.roundVideoOutputResolution.get() == RoundVideoSession.OutputResolution.P360 ? 1 : 0;
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_OUTPUT_RES,
                getString(R.string.LotusRoundOutputResolution),
                null,
                outLabels,
                outIdx,
                idx -> SharedSettings.roundVideoOutputResolution.set(
                        idx == 1 ? RoundVideoSession.OutputResolution.P360 : RoundVideoSession.OutputResolution.P480)));

        String[] capLabels = {
                getString(R.string.LotusQualityHigh),
                getString(R.string.LotusQualityMedium),
                getString(R.string.LotusQualityLow)
        };
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_CAPTURE_RES,
                getString(R.string.LotusRoundCaptureResolution),
                null,
                capLabels,
                SharedSettings.roundVideoCameraResolution.get().ordinal(),
                idx -> {
                    RoundVideoSession.CameraResolution[] vals = RoundVideoSession.CameraResolution.values();
                    if (idx >= 0 && idx < vals.length) {
                        SharedSettings.roundVideoCameraResolution.set(vals[idx]);
                    }
                }));

        String[] fpsLabels = { "30 fps", "60 fps" };
        int fpsIdx = SharedSettings.roundVideoFrameRate.get() == RoundVideoSession.FrameRate.FPS_60 ? 1 : 0;
        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_FPS,
                getString(R.string.LotusRoundFps),
                null,
                fpsLabels,
                fpsIdx,
                idx -> SharedSettings.roundVideoFrameRate.set(
                        idx == 1 ? RoundVideoSession.FrameRate.FPS_60 : RoundVideoSession.FrameRate.FPS_30)));

        items.add(LotusSettingsUI.LotusSegmentedCell.Factory.of(
                ID_BITRATE,
                getString(R.string.LotusRoundBitrate),
                null,
                BITRATE_LABELS,
                getBitrateIndex(),
                idx -> {
                    if (idx >= 0 && idx < BITRATE_VALUES.length) {
                        SharedSettings.roundVideoVideoBitrate.set(BITRATE_VALUES[idx]);
                    }
                }));

        items.add(UItem.asHeader(getString(R.string.LotusRoundAudioSection)));
        items.add(LotusSettingsUI.LotusToggleCell.Factory.of(
                ID_NOISE_SUPPRESSION, 0, 0xFF9C5BFF,
                getString(R.string.LotusAudioRnnoise),
                getString(R.string.LotusAudioRnnoiseInfo),
                SharedSettings.audioRecorderNoiseSuppression.get() == AudioRecordingSession.NoiseSuppression.RNNOISE));
    }

    private int getBitrateIndex() {
        int current = SharedSettings.roundVideoVideoBitrate.get();
        int best = 1;
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < BITRATE_VALUES.length; i++) {
            int diff = Math.abs(BITRATE_VALUES[i] - current);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = i;
            }
        }
        return best;
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ID_SEAMLESS_SWITCH:
                SharedSettings.seamlessCameraSwitch.toggle();
                break;
            case ID_ASK_CAMERA:
                SharedSettings.roundVideoAskCameraBeforeRecord.toggle();
                break;
            case ID_ROUND_EFFECT: {
                CharSequence[] labels = {
                        getString(R.string.LotusRoundEffectNone),
                        getString(R.string.LotusRoundEffectNoir),
                        getString(R.string.LotusRoundEffectSepia),
                        getString(R.string.LotusRoundEffectFrost),
                        getString(R.string.LotusRoundEffectWarm),
                        getString(R.string.LotusRoundEffectNeon),
                        getString(R.string.LotusRoundEffectVignette)
                };
                LotusSettingsActivity.showRadioChoiceDialog(
                        this,
                        getString(R.string.LotusRoundEffectTitle),
                        labels,
                        Math.max(0, Math.min(labels.length - 1, SharedSettings.lotusRoundVideoEffect.get())),
                        idx -> {
                            SharedSettings.lotusRoundVideoEffect.set(idx);
                            if (listView != null && listView.adapter != null) {
                                listView.adapter.update(true);
                            }
                        }
                );
                return;
            }
            case ID_START_REAR:
                SharedSettings.roundVideoStartRear.toggle();
                break;
            case ID_ZOOM_PRESETS:
                SharedSettings.roundVideoZoomPresets.toggle();
                break;
            case ID_STATIC_ZOOM:
                SharedSettings.roundVideoStaticZoom.toggle();
                break;
            case ID_STABILIZATION:
                SharedSettings.roundVideoStabilization.toggle();
                break;
            case ID_MIRROR_FRONT:
                SharedSettings.roundVideoMirrorFront.toggle();
                break;
            case ID_NOISE_SUPPRESSION:
                SharedSettings.audioRecorderNoiseSuppression.set(
                        SharedSettings.audioRecorderNoiseSuppression.get() == AudioRecordingSession.NoiseSuppression.RNNOISE
                                ? AudioRecordingSession.NoiseSuppression.DISABLED
                                : AudioRecordingSession.NoiseSuppression.RNNOISE);
                break;
            default:
                return;
        }
        listView.adapter.update(true);
    }

    private String getRoundEffectLabel(int idx) {
        switch (idx) {
            case 1: return getString(R.string.LotusRoundEffectNoir);
            case 2: return getString(R.string.LotusRoundEffectSepia);
            case 3: return getString(R.string.LotusRoundEffectFrost);
            case 4: return getString(R.string.LotusRoundEffectWarm);
            case 5: return getString(R.string.LotusRoundEffectNeon);
            case 6: return getString(R.string.LotusRoundEffectVignette);
            default: return getString(R.string.LotusRoundEffectNone);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
