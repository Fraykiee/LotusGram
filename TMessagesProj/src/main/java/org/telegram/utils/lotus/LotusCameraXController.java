package org.telegram.utils.lotus;

import android.content.Context;
import android.hardware.camera2.CaptureRequest;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.google.common.util.concurrent.ListenableFuture;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.utils.settings.SharedSettings;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * LotusGram CameraX engine bridge feeding RoundVideoGlProcessor / round-video encoding pipeline.
 */
public final class LotusCameraXController {

    public interface Callback {
        void onCameraOpened(boolean frontFacing, @NonNull Size boundSize, float maxZoomRatio, boolean torchAvailable);
        void onError(@NonNull Exception e);
    }

    private static final float MAX_UI_ZOOM_RATIO = 5f;

    private final Context context;
    private final Callback callback;
    private final Executor mainExecutor;
    private final ExecutorService cameraExecutor = Executors.newSingleThreadExecutor();
    private FallbackLifecycleOwner fallbackLifecycleOwner;

    private ProcessCameraProvider cameraProvider;
    private Camera boundCamera;
    private Surface targetSurface;
    private Size targetSize = new Size(720, 720);
    private int targetFps = 30;
    private volatile boolean frontFacing = true;
    private boolean torchEnabled;
    private volatile float zoomProgress;
    private float effectiveMaxZoomRatio = MAX_UI_ZOOM_RATIO;
    private volatile boolean released;
    private volatile int bindingGeneration;
    private final Runnable applyZoomRunnable = () -> {
        Camera current = boundCamera;
        if (current != null && !released) {
            applyZoomRatio(current);
        }
    };

    public LotusCameraXController(@NonNull Context context, @NonNull Callback callback) {
        this.context = context;
        this.callback = callback;
        this.mainExecutor = ContextCompat.getMainExecutor(context);
    }

    public void start(@NonNull Surface surface, @NonNull Size size, int fps, boolean front) {
        this.targetSurface = surface;
        this.targetSize = size;
        this.targetFps = Math.max(24, fps);
        this.frontFacing = front;
        this.zoomProgress = 0f;
        this.torchEnabled = false;
        this.released = false;
        AndroidUtilities.runOnUIThread(this::initAndBind);
    }

    public void switchFacing(boolean front) {
        this.frontFacing = front;
        this.torchEnabled = false;
        this.zoomProgress = 0f;
        if (!released) {
            AndroidUtilities.runOnUIThread(this::bindUseCases);
        }
    }

    public void setZoom(float progress) {
        this.zoomProgress = Math.max(0f, Math.min(1f, progress));
        if (boundCamera != null && !released) {
            AndroidUtilities.cancelRunOnUIThread(applyZoomRunnable);
            AndroidUtilities.runOnUIThread(applyZoomRunnable);
        }
    }

    private void applyZoomRatio(@NonNull Camera cam) {
        try {
            ZoomState zs = cam.getCameraInfo().getZoomState().getValue();
            float hwMin = zs != null ? zs.getMinZoomRatio() : 1f;
            float hwMax = zs != null ? Math.max(1f, zs.getMaxZoomRatio()) : effectiveMaxZoomRatio;
            float uiMax = Math.max(1f, Math.min(MAX_UI_ZOOM_RATIO, hwMax));
            effectiveMaxZoomRatio = uiMax;
            float targetRatio = 1f + this.zoomProgress * (uiMax - 1f);
            targetRatio = Math.max(hwMin, Math.min(hwMax, targetRatio));
            cam.getCameraControl().setZoomRatio(targetRatio);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    public void setTorch(boolean enabled) {
        boolean next = !frontFacing && enabled;
        if (this.torchEnabled == next) {
            return;
        }
        this.torchEnabled = next;
        if (boundCamera != null && !released) {
            AndroidUtilities.runOnUIThread(() -> {
                Camera current = boundCamera;
                if (current != null && !released) {
                    current.getCameraControl().enableTorch(this.torchEnabled);
                }
            });
        }
    }

    public void release() {
        released = true;
        AndroidUtilities.cancelRunOnUIThread(applyZoomRunnable);
        AndroidUtilities.runOnUIThread(() -> {
            if (cameraProvider != null) {
                try {
                    cameraProvider.unbindAll();
                } catch (Throwable ignore) {
                }
            }
            boundCamera = null;
            if (fallbackLifecycleOwner != null) {
                fallbackLifecycleOwner.stop();
                fallbackLifecycleOwner = null;
            }
        });
        cameraExecutor.shutdown();
    }

    private void initAndBind() {
        if (released) return;
        if (cameraProvider != null) {
            bindUseCases();
            return;
        }
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
        future.addListener(() -> {
            if (released) return;
            try {
                cameraProvider = future.get();
                bindUseCases();
            } catch (Exception e) {
                FileLog.e(e);
                callback.onError(e);
            }
        }, mainExecutor);
    }

    @OptIn(markerClass = ExperimentalCamera2Interop.class)
    private void bindUseCases() {
        if (released || cameraProvider == null || targetSurface == null) {
            return;
        }
        final int generation = ++bindingGeneration;
        final boolean selectedFront = frontFacing;
        try {
            cameraProvider.unbindAll();

            ResolutionSelector selector = new ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(new ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build();

            Preview.Builder previewBuilder = new Preview.Builder()
                    .setResolutionSelector(selector);

            Camera2Interop.Extender<Preview> extender = new Camera2Interop.Extender<>(previewBuilder);
            extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                    new Range<>(Math.min(targetFps, 30), targetFps)
            );
            if (SharedSettings.roundVideoStabilization.get()) {
                extender.setCaptureRequestOption(
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                );
            }

            Preview preview = previewBuilder.build();
            preview.setSurfaceProvider(cameraExecutor, request -> {
                Surface surface = targetSurface;
                if (released || generation != bindingGeneration || surface == null || !surface.isValid()) {
                    request.willNotProvideSurface();
                    return;
                }
                Size res = request.getResolution();
                request.provideSurface(surface, cameraExecutor, result -> {
                    // Surface lifetime managed by RoundVideoGlProcessor
                });
                AndroidUtilities.runOnUIThread(() -> {
                    if (released || generation != bindingGeneration || selectedFront != frontFacing) return;
                    Camera cam = boundCamera;
                    float maxZoom = MAX_UI_ZOOM_RATIO;
                    boolean hasFlash = false;
                    if (cam != null) {
                        CameraInfo info = cam.getCameraInfo();
                        hasFlash = info.hasFlashUnit();
                        ZoomState zs = info.getZoomState().getValue();
                        if (zs != null) {
                            maxZoom = Math.max(1f, Math.min(MAX_UI_ZOOM_RATIO, zs.getMaxZoomRatio()));
                        }
                        effectiveMaxZoomRatio = maxZoom;
                        applyZoomRatio(cam);
                    }
                    callback.onCameraOpened(selectedFront, res, maxZoom, hasFlash && !selectedFront);
                });
            });

            CameraSelector cameraSelector = selectedFront
                    ? CameraSelector.DEFAULT_FRONT_CAMERA
                    : CameraSelector.DEFAULT_BACK_CAMERA;

            LifecycleOwner owner;
            if (context instanceof LifecycleOwner) {
                owner = (LifecycleOwner) context;
            } else {
                if (fallbackLifecycleOwner == null || fallbackLifecycleOwner.isDestroyed()) {
                    fallbackLifecycleOwner = new FallbackLifecycleOwner();
                }
                fallbackLifecycleOwner.start();
                owner = fallbackLifecycleOwner;
            }

            boundCamera = cameraProvider.bindToLifecycle(owner, cameraSelector, preview);
            applyZoomRatio(boundCamera);
            if (!frontFacing && torchEnabled) {
                boundCamera.getCameraControl().enableTorch(true);
            }
        } catch (Exception e) {
            FileLog.e(e);
            callback.onError(e);
        }
    }

    private static final class FallbackLifecycleOwner implements LifecycleOwner {
        private final LifecycleRegistry registry = new LifecycleRegistry(this);
        private boolean destroyed;

        FallbackLifecycleOwner() {
            registry.setCurrentState(Lifecycle.State.INITIALIZED);
        }

        void start() {
            if (!destroyed) {
                registry.setCurrentState(Lifecycle.State.RESUMED);
            }
        }

        void stop() {
            if (!destroyed) {
                destroyed = true;
                registry.setCurrentState(Lifecycle.State.DESTROYED);
            }
        }

        boolean isDestroyed() {
            return destroyed;
        }

        @NonNull
        @Override
        public Lifecycle getLifecycle() {
            return registry;
        }
    }
}
