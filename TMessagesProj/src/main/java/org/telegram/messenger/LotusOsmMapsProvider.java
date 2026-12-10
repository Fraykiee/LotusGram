package org.telegram.messenger;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.util.Consumer;

import org.telegram.ui.ActionBar.Theme;
import org.telegram.utils.settings.SharedSettings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Self-contained, API-key-free {@link IMapsProvider} implementation backed by
 * CartoDB Voyager / Dark Matter (@2x Retina), OpenStreetMap, and Esri World Imagery.
 * Works on every package name and signing certificate without Google Cloud billing.
 */
public class LotusOsmMapsProvider implements IMapsProvider {

    private static final float MIN_ZOOM = 2.0f;
    private static final float MAX_ZOOM = 21.0f;
    private static final int MAX_TILE_ZOOM = 19;
    private static final int MAX_SATELLITE_TILE_ZOOM = 18;
    private static final double MAX_LATITUDE = 85.05112878;
    private static final double WGS84_E = 0.0818191908426;
    private static final int MAX_TILE_BYTES = 1024 * 1024;
    private static final long FAILED_TILE_RETRY_MS = 3500L;

    private static final LruCache<String, Bitmap> TILE_MEM_CACHE =
            new LruCache<String, Bitmap>(20 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value != null ? value.getByteCount() : 1;
                }
            };

    private static final ConcurrentHashMap<String, Boolean> IN_FLIGHT_TILES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> FAILED_TILE_TIMESTAMPS = new ConcurrentHashMap<>();

    private static final ExecutorService TILE_EXECUTOR = new ThreadPoolExecutor(
            4,
            4,
            30L,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            new ThreadFactory() {
                private int count = 1;

                @Override
                public Thread newThread(@NonNull Runnable r) {
                    Thread t = new Thread(r, "LotusMapTile-" + (count++));
                    t.setDaemon(true);
                    t.setPriority(Thread.NORM_PRIORITY - 1);
                    return t;
                }
            }
    );

    public static void trimTileCache() {
        TILE_MEM_CACHE.evictAll();
        FAILED_TILE_TIMESTAMPS.clear();
    }

    @Override
    public void initializeMaps(Context context) {
        // No SDK or API key initialization required.
    }

    @Override
    public IMapView onCreateMapView(Context context) {
        return new LotusMapViewWrapper(context);
    }

    @Override
    public IMarkerOptions onCreateMarkerOptions() {
        return new LotusMarkerOptions();
    }

    @Override
    public ICircleOptions onCreateCircleOptions() {
        return new LotusCircleOptions();
    }

    @Override
    public ILatLngBoundsBuilder onCreateLatLngBoundsBuilder() {
        return new LotusLatLngBoundsBuilder();
    }

    @Override
    public ICameraUpdate newCameraUpdateLatLng(LatLng latLng) {
        return new LotusCameraUpdate(LotusCameraUpdate.TYPE_LATLNG, latLng, Float.NaN, null, 0);
    }

    @Override
    public ICameraUpdate newCameraUpdateLatLngZoom(LatLng latLng, float zoom) {
        return new LotusCameraUpdate(LotusCameraUpdate.TYPE_LATLNG_ZOOM, latLng, zoom, null, 0);
    }

    @Override
    public ICameraUpdate newCameraUpdateLatLngBounds(ILatLngBounds bounds, int padding) {
        return new LotusCameraUpdate(LotusCameraUpdate.TYPE_BOUNDS, null, Float.NaN, (LotusLatLngBounds) bounds, padding);
    }

    @Override
    public IMapStyleOptions loadRawResourceStyle(Context context, int resId) {
        boolean isDark = resId == R.raw.mapstyle_night || Theme.isCurrentThemeDark();
        return new LotusMapStyleOptions(resId, isDark);
    }

    @Override
    public String getMapsAppPackageName() {
        return "com.google.android.apps.maps";
    }

    @Override
    public int getInstallMapsString() {
        return R.string.InstallGoogleMaps;
    }

    private static double clampLat(double lat) {
        if (Double.isNaN(lat) || Double.isInfinite(lat)) {
            return 0.0;
        }
        return Math.max(-MAX_LATITUDE, Math.min(MAX_LATITUDE, lat));
    }

    private static double wrapLng(double lng) {
        if (Double.isNaN(lng) || Double.isInfinite(lng)) {
            return 0.0;
        }
        double wrapped = ((lng + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
        return wrapped == -180.0 && lng > 0 ? 180.0 : wrapped;
    }

    private static float clampZoom(float z) {
        if (Float.isNaN(z) || Float.isInfinite(z)) {
            return 15.0f;
        }
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z));
    }

    private static double getTileSizePx() {
        float d = AndroidUtilities.density;
        if (d <= 0f) {
            d = 2.0f;
        }
        return 256.0 * d;
    }

    private static double getWorldSizePx(double zoom) {
        return getTileSizePx() * Math.pow(2.0, zoom);
    }

    private static double lngToWorldX(double lng, double worldPx) {
        return ((wrapLng(lng) + 180.0) / 360.0) * worldPx;
    }

    private static boolean isYandexMapsEnabled() {
        try {
            return SharedSettings.lotusUseYandexMaps.get();
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static String resolveYandexLang() {
        try {
            Locale locale = LocaleController.getInstance().getCurrentLocale();
            String lang = locale != null ? locale.getLanguage() : null;
            if ("ru".equalsIgnoreCase(lang) || "be".equalsIgnoreCase(lang)
                    || "uk".equalsIgnoreCase(lang) || "kk".equalsIgnoreCase(lang)) {
                return "ru_RU";
            }
            if ("tr".equalsIgnoreCase(lang)) {
                return "tr_TR";
            }
        } catch (Throwable ignore) {
        }
        return "en_US";
    }

    private static double latToWorldY(double lat, double worldPx, boolean yandex) {
        double sinLat = Math.sin(Math.toRadians(clampLat(lat)));
        double y;
        if (yandex) {
            // Ellipsoidal Mercator (WGS84 / EPSG:3395) used by Yandex Maps tiles
            double eSin = WGS84_E * sinLat;
            y = 0.5 - (Math.log((1.0 + sinLat) / (1.0 - sinLat))
                    - WGS84_E * Math.log((1.0 + eSin) / (1.0 - eSin))) / (4.0 * Math.PI);
        } else {
            // Spherical Web Mercator (EPSG:3857) used by OpenStreetMap & Esri
            y = 0.5 - Math.log((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * Math.PI);
        }
        return Math.max(0.0, Math.min(1.0, y)) * worldPx;
    }

    private static double worldXToLng(double wx, double worldPx) {
        return wrapLng((wx / worldPx) * 360.0 - 180.0);
    }

    private static double worldYToLat(double wy, double worldPx, boolean yandex) {
        if (yandex) {
            double psi = Math.PI * (1.0 - 2.0 * (wy / worldPx));
            double phi = 2.0 * Math.atan(Math.exp(psi)) - Math.PI / 2.0;
            for (int i = 0; i < 6; i++) {
                double sinPhi = Math.sin(phi);
                double eSin = WGS84_E * sinPhi;
                double next = 2.0 * Math.atan(Math.exp(psi)
                        * Math.pow((1.0 + eSin) / (1.0 - eSin), WGS84_E * 0.5)) - Math.PI / 2.0;
                if (Math.abs(next - phi) < 1e-11) {
                    phi = next;
                    break;
                }
                phi = next;
            }
            return clampLat(Math.toDegrees(phi));
        }
        double n = Math.PI - (2.0 * Math.PI * (wy / worldPx));
        return clampLat(Math.toDegrees(Math.atan(Math.sinh(n))));
    }

    private static String styleKeyFor(boolean yandex, int mapType, boolean dark, boolean labelsOnly) {
        if (yandex) {
            String lang = resolveYandexLang();
            if (labelsOnly) {
                return "ya_skl_" + lang;
            }
            if (mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID) {
                return "ya_sat";
            }
            return (dark ? "ya_drk_" : "ya_lgt_") + lang;
        }
        if (labelsOnly) {
            return "esri_lbl";
        }
        if (mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID) {
            return "esri_sat";
        }
        // Light and dark normal mode share the same OSM tiles (dark uses a GPU ColorMatrix filter)
        return "osm";
    }

    private static String[] buildMirrorUrls(boolean yandex, int mapType, boolean dark, boolean labelsOnly, int x, int y, int zoom) {
        if (yandex) {
            String lang = resolveYandexLang();
            if (labelsOnly) {
                return new String[]{
                        String.format(Locale.US, "https://core-renderer-tiles.maps.yandex.net/tiles?l=skl&x=%d&y=%d&z=%d&scale=2&lang=%s", x, y, zoom, lang),
                        String.format(Locale.US, "https://core-renderer-tiles.maps.yandex.net/tiles?l=skl&x=%d&y=%d&z=%d&lang=%s", x, y, zoom, lang)
                };
            }
            if (mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID) {
                return new String[]{
                        String.format(Locale.US, "https://core-sat.maps.yandex.net/tiles?l=sat&x=%d&y=%d&z=%d&lang=%s", x, y, zoom, lang)
                };
            }
            if (dark) {
                return new String[]{
                        String.format(Locale.US, "https://core-renderer-tiles.maps.yandex.net/tiles?l=map&x=%d&y=%d&z=%d&scale=2&lang=%s&theme=dark", x, y, zoom, lang),
                        String.format(Locale.US, "https://core-renderer-tiles.maps.yandex.net/tiles?l=map&x=%d&y=%d&z=%d&lang=%s&theme=dark", x, y, zoom, lang)
                };
            }
            return new String[]{
                    String.format(Locale.US, "https://core-renderer-tiles.maps.yandex.net/tiles?l=map&x=%d&y=%d&z=%d&scale=2&lang=%s", x, y, zoom, lang),
                    String.format(Locale.US, "https://core-renderer-tiles.maps.yandex.net/tiles?l=map&x=%d&y=%d&z=%d&lang=%s", x, y, zoom, lang)
            };
        }
        char sub = (char) ('a' + ((x + y) % 3));
        if (labelsOnly) {
            return new String[]{
                    String.format(Locale.US, "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/%d/%d/%d", zoom, y, x),
                    String.format(Locale.US, "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/%d/%d/%d", zoom, y, x)
            };
        }
        if (mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID) {
            return new String[]{
                    String.format(Locale.US, "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/%d/%d/%d", zoom, y, x),
                    String.format(Locale.US, "https://tile.openstreetmap.org/%d/%d/%d.png", zoom, x, y)
            };
        }
        return new String[]{
                String.format(Locale.US, "https://tile.openstreetmap.org/%d/%d/%d.png", zoom, x, y),
                String.format(Locale.US, "https://%c.tile.openstreetmap.fr/osmfr/%d/%d/%d.png", sub, zoom, x, y)
        };
    }

    private static File getDiskCacheFile(String key) {
        try {
            Context ctx = ApplicationLoader.applicationContext;
            if (ctx == null) {
                return null;
            }
            File dir = new File(ctx.getCacheDir(), "lotus_map_tiles_v3");
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            return new File(dir, key + ".png");
        } catch (Throwable ignore) {
            return null;
        }
    }

    private static ColorMatrixColorFilter createDarkMapColorFilter() {
        // 1) Invert brightness into Telegram Night slate (#141C26..#DCE6F2)
        ColorMatrix invert = new ColorMatrix(new float[]{
                -0.86f, 0f, 0f, 0f, 236f,
                0f, -0.86f, 0f, 0f, 242f,
                0f, 0f, -0.86f, 0f, 252f,
                0f, 0f, 0f, 1f, 0f
        });
        // 2) Rotate hue 180 deg so parks stay dark green, water stays deep blue, roads stay natural
        ColorMatrix hue180 = new ColorMatrix(new float[]{
                -0.574f, 1.430f, 0.144f, 0f, 0f,
                0.426f, 0.430f, 0.144f, 0f, 0f,
                0.426f, 1.430f, -0.856f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
        });
        ColorMatrix sat = new ColorMatrix();
        sat.setSaturation(0.72f);

        ColorMatrix combined = new ColorMatrix();
        combined.postConcat(invert);
        combined.postConcat(hue180);
        combined.postConcat(sat);
        return new ColorMatrixColorFilter(combined);
    }

    private static byte[] readFileBytes(File file) {
        if (file == null || !file.isFile() || file.length() <= 64 || file.length() > MAX_TILE_BYTES) {
            return null;
        }
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream((int) file.length())) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (Throwable ignore) {
            return null;
        }
    }

    private static void writeFileBytesQuietly(File file, byte[] data) {
        if (file == null || data == null || data.length == 0) {
            return;
        }
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(data);
        } catch (Throwable ignore) {
        }
    }

    private static byte[] fetchTileBytes(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(5500);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "LotusGram/13.4.6 (Android; https://github.com/Fraykiee/LotusGram)");
            conn.setRequestProperty("Accept", "image/png,image/jpeg,image/*;q=0.8");
            if (conn.getResponseCode() != 200) {
                return null;
            }
            try (InputStream is = conn.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream(16384)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_TILE_BYTES) {
                        return null;
                    }
                }
                return out.toByteArray();
            }
        } catch (Throwable ignore) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static Bitmap decodeValidTileBitmap(byte[] data) {
        if (data == null || data.length <= 64 || data.length > MAX_TILE_BYTES) {
            return null;
        }
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
            if (bmp != null && bmp.getWidth() >= 128 && bmp.getHeight() >= 128) {
                return bmp;
            }
            if (bmp != null) {
                bmp.recycle();
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static final class LotusMapStyleOptions implements IMapStyleOptions {
        final int resId;
        final boolean dark;

        LotusMapStyleOptions(int resId, boolean dark) {
            this.resId = resId;
            this.dark = dark;
        }
    }

    private static final class LotusCameraUpdate implements ICameraUpdate {
        static final int TYPE_LATLNG = 0;
        static final int TYPE_LATLNG_ZOOM = 1;
        static final int TYPE_BOUNDS = 2;

        final int type;
        final LatLng target;
        final float zoom;
        final LotusLatLngBounds bounds;
        final int padding;

        LotusCameraUpdate(int type, LatLng target, float zoom, LotusLatLngBounds bounds, int padding) {
            this.type = type;
            this.target = target;
            this.zoom = zoom;
            this.bounds = bounds;
            this.padding = padding;
        }
    }

    private static final class LotusLatLngBoundsBuilder implements ILatLngBoundsBuilder {
        private double minLat = Double.POSITIVE_INFINITY;
        private double maxLat = Double.NEGATIVE_INFINITY;
        private double minLng = Double.POSITIVE_INFINITY;
        private double maxLng = Double.NEGATIVE_INFINITY;

        @Override
        public ILatLngBoundsBuilder include(LatLng latLng) {
            if (latLng != null) {
                minLat = Math.min(minLat, latLng.latitude);
                maxLat = Math.max(maxLat, latLng.latitude);
                minLng = Math.min(minLng, latLng.longitude);
                maxLng = Math.max(maxLng, latLng.longitude);
            }
            return this;
        }

        @Override
        public ILatLngBounds build() {
            if (Double.isInfinite(minLat)) {
                return new LotusLatLngBounds(0, 0, 0, 0);
            }
            return new LotusLatLngBounds(minLat, maxLat, minLng, maxLng);
        }
    }

    private static final class LotusLatLngBounds implements ILatLngBounds {
        final double minLat;
        final double maxLat;
        final double minLng;
        final double maxLng;

        LotusLatLngBounds(double minLat, double maxLat, double minLng, double maxLng) {
            this.minLat = minLat;
            this.maxLat = maxLat;
            this.minLng = minLng;
            this.maxLng = maxLng;
        }

        @Override
        public LatLng getCenter() {
            return new LatLng((minLat + maxLat) / 2.0, (minLng + maxLng) / 2.0);
        }
    }

    private static final class LotusMarkerOptions implements IMarkerOptions {
        LatLng position = new LatLng(0, 0);
        Bitmap iconBitmap;
        int iconResId;
        float anchorU = 0.5f;
        float anchorV = 1.0f;
        String title;
        String snippet;
        boolean flat;

        @Override
        public IMarkerOptions position(LatLng latLng) {
            if (latLng != null) {
                this.position = latLng;
            }
            return this;
        }

        @Override
        public IMarkerOptions icon(Bitmap bitmap) {
            this.iconBitmap = bitmap;
            this.iconResId = 0;
            return this;
        }

        @Override
        public IMarkerOptions icon(int resId) {
            this.iconResId = resId;
            this.iconBitmap = null;
            return this;
        }

        @Override
        public IMarkerOptions anchor(float lat, float lng) {
            this.anchorU = lat;
            this.anchorV = lng;
            return this;
        }

        @Override
        public IMarkerOptions title(String title) {
            this.title = title;
            return this;
        }

        @Override
        public IMarkerOptions snippet(String snippet) {
            this.snippet = snippet;
            return this;
        }

        @Override
        public IMarkerOptions flat(boolean flat) {
            this.flat = flat;
            return this;
        }
    }

    private static final class LotusCircleOptions implements ICircleOptions {
        LatLng center = new LatLng(0, 0);
        double radius;
        int strokeColor;
        int fillColor;
        List<PatternItem> strokePattern;
        int strokeWidth = 2;

        @Override
        public ICircleOptions center(LatLng latLng) {
            if (latLng != null) {
                this.center = latLng;
            }
            return this;
        }

        @Override
        public ICircleOptions radius(double radius) {
            this.radius = radius;
            return this;
        }

        @Override
        public ICircleOptions strokeColor(int color) {
            this.strokeColor = color;
            return this;
        }

        @Override
        public ICircleOptions fillColor(int color) {
            this.fillColor = color;
            return this;
        }

        @Override
        public ICircleOptions strokePattern(List<PatternItem> patternItems) {
            this.strokePattern = patternItems;
            return this;
        }

        @Override
        public ICircleOptions strokeWidth(int width) {
            this.strokeWidth = width;
            return this;
        }
    }

    private static final class LotusUISettings implements IUISettings {
        @Override
        public void setZoomControlsEnabled(boolean enabled) {
        }

        @Override
        public void setMyLocationButtonEnabled(boolean enabled) {
        }

        @Override
        public void setCompassEnabled(boolean enabled) {
        }
    }

    private static final class LotusMapCanvasView extends View {

        private ITouchInterceptor dispatchInterceptor;
        private ITouchInterceptor interceptInterceptor;
        private Runnable onLayoutListener;

        private final LotusMapImpl mapImpl;
        private final OverScroller scroller;
        private final GestureDetector gestureDetector;
        private final ScaleGestureDetector scaleDetector;

        private final Paint tilePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint darkTilePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint gridPaint = new Paint();
        private final Paint circleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint circleStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint myLocHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint myLocRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint myLocDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint attributionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint attributionBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect srcRect = new Rect();
        private final RectF dstRect = new RectF();
        private final Matrix markerMatrix = new Matrix();

        private double centerLat = 20.659322;
        private double centerLng = -11.406250;
        private float zoom = 15.0f;

        private int padLeft;
        private int padTop;
        private int padRight;
        private int padBottom;

        private int mapType = MAP_TYPE_NORMAL;
        private boolean darkTheme;

        private final List<LotusMarker> markers = new ArrayList<>();
        private final List<LotusCircle> circles = new ArrayList<>();

        private boolean myLocationEnabled;
        private Location lastMyLocation;
        private LocationManager locationManager;
        private LocationListener activeLocationListener;

        private OnCameraMoveStartedListener cameraMoveStartedListener;
        private Runnable cameraMoveListener;
        private Runnable cameraIdleListener;
        private Runnable mapLoadedCallback;
        private boolean mapLoadedFired;
        private Consumer<Location> myLocationChangeListener;
        private OnMarkerClickListener markerClickListener;

        private ValueAnimator cameraAnimator;
        private LotusCameraUpdate pendingCameraUpdate;
        private boolean pendingCameraAnimate;
        private int pendingCameraDuration;
        private ICancelableCallback pendingCameraCallback;

        private boolean isGestureActive;
        private boolean isScaling;
        private boolean isFlinging;
        private int lastFlingX;
        private int lastFlingY;
        private boolean resumed;
        private boolean destroyed;

        LotusMapCanvasView(Context context) {
            super(context);
            this.darkTheme = Theme.isCurrentThemeDark();
            this.mapImpl = new LotusMapImpl(this);
            this.scroller = new OverScroller(context);
            darkTilePaint.setColorFilter(createDarkMapColorFilter());

            circleFillPaint.setStyle(Paint.Style.FILL);
            circleStrokePaint.setStyle(Paint.Style.STROKE);

            myLocHaloPaint.setStyle(Paint.Style.FILL);
            myLocHaloPaint.setColor(0x302AABEE);
            myLocRingPaint.setStyle(Paint.Style.FILL);
            myLocRingPaint.setColor(Color.WHITE);
            myLocDotPaint.setStyle(Paint.Style.FILL);
            myLocDotPaint.setColor(0xFF2AABEE);

            attributionPaint.setTextSize(AndroidUtilities.dp(9.5f));
            attributionBgPaint.setStyle(Paint.Style.FILL);

            setClickable(true);
            setFocusable(true);

            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScaleBegin(@NonNull ScaleGestureDetector detector) {
                    isScaling = true;
                    cancelCameraAnimation();
                    stopFling();
                    notifyGestureStartIfNeeded();
                    return true;
                }

                @Override
                public boolean onScale(@NonNull ScaleGestureDetector detector) {
                    float scaleFactor = detector.getScaleFactor();
                    if (scaleFactor <= 0f || Float.isNaN(scaleFactor) || Float.isInfinite(scaleFactor)) {
                        return false;
                    }
                    float deltaZoom = (float) (Math.log(scaleFactor) / Math.log(2.0));
                    zoomAroundScreenPoint(zoom + deltaZoom, detector.getFocusX(), detector.getFocusY());
                    return true;
                }

                @Override
                public void onScaleEnd(@NonNull ScaleGestureDetector detector) {
                    isScaling = false;
                }
            });

            gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(@NonNull MotionEvent e) {
                    cancelCameraAnimation();
                    stopFling();
                    return true;
                }

                @Override
                public boolean onScroll(MotionEvent e1, @NonNull MotionEvent e2, float distanceX, float distanceY) {
                    if (isScaling) {
                        return false;
                    }
                    notifyGestureStartIfNeeded();
                    panByPixels(distanceX, distanceY);
                    return true;
                }

                @Override
                public boolean onFling(MotionEvent e1, @NonNull MotionEvent e2, float velocityX, float velocityY) {
                    if (isScaling) {
                        return false;
                    }
                    notifyGestureStartIfNeeded();
                    isFlinging = true;
                    lastFlingX = 0;
                    lastFlingY = 0;
                    scroller.fling(0, 0, Math.round(-velocityX), Math.round(-velocityY),
                            Integer.MIN_VALUE / 4, Integer.MAX_VALUE / 4,
                            Integer.MIN_VALUE / 4, Integer.MAX_VALUE / 4);
                    postInvalidateOnAnimation();
                    return true;
                }

                @Override
                public boolean onDoubleTap(@NonNull MotionEvent e) {
                    float targetZoom = clampZoom(zoom + 1.0f);
                    if (Math.abs(targetZoom - zoom) > 0.01f) {
                        LatLng tapLatLng = screenToLatLng(e.getX(), e.getY());
                        animateToTarget(tapLatLng.latitude, tapLatLng.longitude, targetZoom, 220,
                                OnCameraMoveStartedListener.REASON_GESTURE, null);
                    }
                    return true;
                }

                @Override
                public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                    return handleMarkerTap(e.getX(), e.getY());
                }
            });
        }

        LotusMapImpl getMapImpl() {
            return mapImpl;
        }

        private void notifyGestureStartIfNeeded() {
            if (!isGestureActive) {
                isGestureActive = true;
                if (cameraMoveStartedListener != null) {
                    cameraMoveStartedListener.onCameraMoveStarted(OnCameraMoveStartedListener.REASON_GESTURE);
                }
            }
        }

        private void notifyCameraMoved() {
            invalidate();
            if (cameraMoveListener != null) {
                cameraMoveListener.run();
            }
        }

        private void notifyCameraIdle() {
            if (cameraIdleListener != null) {
                cameraIdleListener.run();
            }
        }

        private void cancelCameraAnimation() {
            if (cameraAnimator != null) {
                ValueAnimator anim = cameraAnimator;
                cameraAnimator = null;
                anim.cancel();
            }
        }

        private void stopFling() {
            if (isFlinging) {
                isFlinging = false;
                scroller.forceFinished(true);
            }
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (dispatchInterceptor != null) {
                return dispatchInterceptor.onInterceptTouchEvent(ev, super::dispatchTouchEvent);
            }
            return super.dispatchTouchEvent(ev);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (interceptInterceptor != null) {
                return interceptInterceptor.onInterceptTouchEvent(event, this::handleTouchEventInternal);
            }
            return handleTouchEventInternal(event);
        }

        private boolean handleTouchEventInternal(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);

            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (isGestureActive && !isFlinging) {
                    isGestureActive = false;
                    notifyCameraIdle();
                }
            }
            return true;
        }

        @Override
        public void computeScroll() {
            if (isFlinging && scroller.computeScrollOffset()) {
                int curX = scroller.getCurrX();
                int curY = scroller.getCurrY();
                int dx = curX - lastFlingX;
                int dy = curY - lastFlingY;
                lastFlingX = curX;
                lastFlingY = curY;
                if (dx != 0 || dy != 0) {
                    panByPixels(dx, dy);
                }
                postInvalidateOnAnimation();
            } else if (isFlinging) {
                isFlinging = false;
                if (isGestureActive) {
                    isGestureActive = false;
                    notifyCameraIdle();
                }
            }
        }

        private double getViewportCenterX() {
            int w = getWidth();
            return padLeft + Math.max(0, w - padLeft - padRight) / 2.0;
        }

        private double getViewportCenterY() {
            int h = getHeight();
            return padTop + Math.max(0, h - padTop - padBottom) / 2.0;
        }

        private void panByPixels(float dx, float dy) {
            boolean yandex = isYandexMapsEnabled();
            double worldPx = getWorldSizePx(zoom);
            double wx = lngToWorldX(centerLng, worldPx) + dx;
            double wy = Math.max(0.0, Math.min(worldPx, latToWorldY(centerLat, worldPx, yandex) + dy));
            centerLng = worldXToLng(wx, worldPx);
            centerLat = worldYToLat(wy, worldPx, yandex);
            notifyCameraMoved();
        }

        private void zoomAroundScreenPoint(float newZoom, float focusX, float focusY) {
            float clamped = clampZoom(newZoom);
            if (Math.abs(clamped - zoom) < 0.0001f) {
                return;
            }
            boolean yandex = isYandexMapsEnabled();
            LatLng before = screenToLatLng(focusX, focusY);
            zoom = clamped;
            double worldPx = getWorldSizePx(zoom);
            double focusWorldX = lngToWorldX(before.longitude, worldPx);
            double focusWorldY = latToWorldY(before.latitude, worldPx, yandex);
            double centerWorldX = focusWorldX + (getViewportCenterX() - focusX);
            double centerWorldY = Math.max(0.0, Math.min(worldPx, focusWorldY + (getViewportCenterY() - focusY)));
            centerLng = worldXToLng(centerWorldX, worldPx);
            centerLat = worldYToLat(centerWorldY, worldPx, yandex);
            notifyCameraMoved();
        }

        Point latLngToScreen(LatLng latLng) {
            boolean yandex = isYandexMapsEnabled();
            double worldPx = getWorldSizePx(zoom);
            double centerWx = lngToWorldX(centerLng, worldPx);
            double centerWy = latToWorldY(centerLat, worldPx, yandex);
            double targetWx = lngToWorldX(latLng.longitude, worldPx);
            double targetWy = latToWorldY(latLng.latitude, worldPx, yandex);

            double dx = targetWx - centerWx;
            if (dx > worldPx / 2.0) {
                dx -= worldPx;
            } else if (dx < -worldPx / 2.0) {
                dx += worldPx;
            }
            double dy = targetWy - centerWy;
            return new Point(
                    (int) Math.round(getViewportCenterX() + dx),
                    (int) Math.round(getViewportCenterY() + dy)
            );
        }

        private LatLng screenToLatLng(float sx, float sy) {
            boolean yandex = isYandexMapsEnabled();
            double worldPx = getWorldSizePx(zoom);
            double wx = lngToWorldX(centerLng, worldPx) + (sx - getViewportCenterX());
            double wy = Math.max(0.0, Math.min(worldPx, latToWorldY(centerLat, worldPx, yandex) + (sy - getViewportCenterY())));
            return new LatLng(worldYToLat(wy, worldPx, yandex), worldXToLng(wx, worldPx));
        }

        private boolean handleMarkerTap(float tapX, float tapY) {
            if (markerClickListener == null || markers.isEmpty()) {
                return false;
            }
            float hitSlop = AndroidUtilities.dp(24);
            for (int i = markers.size() - 1; i >= 0; i--) {
                LotusMarker m = markers.get(i);
                Point pt = latLngToScreen(m.position);
                Bitmap bmp = m.resolveBitmap(getContext());
                float w = bmp != null ? bmp.getWidth() : AndroidUtilities.dp(28);
                float h = bmp != null ? bmp.getHeight() : AndroidUtilities.dp(40);
                float left = pt.x - w * m.anchorU - hitSlop * 0.5f;
                float top = pt.y - h * m.anchorV - hitSlop * 0.5f;
                if (tapX >= left && tapX <= left + w + hitSlop && tapY >= top && tapY <= top + h + hitSlop) {
                    if (markerClickListener.onClick(m)) {
                        return true;
                    }
                }
            }
            return false;
        }

        void applyCameraUpdate(LotusCameraUpdate update, boolean animate, int durationMs, ICancelableCallback callback) {
            if (update == null) {
                return;
            }
            if (update.type == LotusCameraUpdate.TYPE_BOUNDS && (getWidth() <= 0 || getHeight() <= 0)) {
                pendingCameraUpdate = update;
                pendingCameraAnimate = animate;
                pendingCameraDuration = durationMs;
                pendingCameraCallback = callback;
                return;
            }

            double targetLat = centerLat;
            double targetLng = centerLng;
            float targetZoom = zoom;

            if (update.type == LotusCameraUpdate.TYPE_LATLNG && update.target != null) {
                targetLat = clampLat(update.target.latitude);
                targetLng = wrapLng(update.target.longitude);
            } else if (update.type == LotusCameraUpdate.TYPE_LATLNG_ZOOM && update.target != null) {
                targetLat = clampLat(update.target.latitude);
                targetLng = wrapLng(update.target.longitude);
                targetZoom = clampZoom(update.zoom);
            } else if (update.type == LotusCameraUpdate.TYPE_BOUNDS && update.bounds != null) {
                LotusLatLngBounds b = update.bounds;
                LatLng c = b.getCenter();
                targetLat = clampLat(c.latitude);
                targetLng = wrapLng(c.longitude);
                int availW = Math.max(AndroidUtilities.dp(48), getWidth() - padLeft - padRight - update.padding * 2);
                int availH = Math.max(AndroidUtilities.dp(48), getHeight() - padTop - padBottom - update.padding * 2);
                boolean yandex = isYandexMapsEnabled();
                double world0 = getTileSizePx();
                double spanX = Math.abs(lngToWorldX(b.maxLng, world0) - lngToWorldX(b.minLng, world0));
                double spanY = Math.abs(latToWorldY(b.minLat, world0, yandex) - latToWorldY(b.maxLat, world0, yandex));
                float zoomX = spanX > 1e-6 ? (float) (Math.log(availW / spanX) / Math.log(2.0)) : MAX_ZOOM - 4f;
                float zoomY = spanY > 1e-6 ? (float) (Math.log(availH / spanY) / Math.log(2.0)) : MAX_ZOOM - 4f;
                targetZoom = clampZoom(Math.min(zoomX, zoomY));
            }

            if (animate) {
                animateToTarget(targetLat, targetLng, targetZoom, durationMs > 0 ? durationMs : 300,
                        OnCameraMoveStartedListener.REASON_DEVELOPER_ANIMATION, callback);
            } else {
                cancelCameraAnimation();
                stopFling();
                if (cameraMoveStartedListener != null) {
                    cameraMoveStartedListener.onCameraMoveStarted(OnCameraMoveStartedListener.REASON_DEVELOPER_ANIMATION);
                }
                centerLat = targetLat;
                centerLng = targetLng;
                zoom = targetZoom;
                notifyCameraMoved();
                notifyCameraIdle();
                if (callback != null) {
                    callback.onFinish();
                }
            }
        }

        private void animateToTarget(double endLat, double endLng, float endZoom, int durationMs,
                                     int reason, ICancelableCallback callback) {
            cancelCameraAnimation();
            stopFling();

            final double startLat = centerLat;
            final double startLng = centerLng;
            double deltaLng = endLng - startLng;
            if (deltaLng > 180.0) {
                deltaLng -= 360.0;
            } else if (deltaLng < -180.0) {
                deltaLng += 360.0;
            }
            final double dLng = deltaLng;
            final float startZoom = zoom;

            if (cameraMoveStartedListener != null) {
                cameraMoveStartedListener.onCameraMoveStarted(reason);
            }

            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(Math.max(80, durationMs));
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> {
                float t = (float) a.getAnimatedValue();
                centerLat = clampLat(startLat + (endLat - startLat) * t);
                centerLng = wrapLng(startLng + dLng * t);
                zoom = clampZoom(startZoom + (endZoom - startZoom) * t);
                notifyCameraMoved();
            });
            anim.addListener(new AnimatorListenerAdapter() {
                private boolean canceled;

                @Override
                public void onAnimationCancel(Animator animation) {
                    canceled = true;
                    if (callback != null) {
                        callback.onCancel();
                    }
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    if (cameraAnimator == anim) {
                        cameraAnimator = null;
                    }
                    if (!canceled) {
                        centerLat = clampLat(endLat);
                        centerLng = wrapLng(endLng);
                        zoom = clampZoom(endZoom);
                        notifyCameraMoved();
                        notifyCameraIdle();
                        if (callback != null) {
                            callback.onFinish();
                        }
                    }
                }
            });
            cameraAnimator = anim;
            anim.start();
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            if (pendingCameraUpdate != null && getWidth() > 0 && getHeight() > 0) {
                LotusCameraUpdate pending = pendingCameraUpdate;
                boolean anim = pendingCameraAnimate;
                int dur = pendingCameraDuration;
                ICancelableCallback cb = pendingCameraCallback;
                pendingCameraUpdate = null;
                pendingCameraCallback = null;
                applyCameraUpdate(pending, anim, dur, cb);
            }
            if (onLayoutListener != null) {
                onLayoutListener.run();
            }
            maybeFireMapLoaded();
        }

        private void maybeFireMapLoaded() {
            if (!mapLoadedFired && mapLoadedCallback != null && getWidth() > 0 && getHeight() > 0) {
                mapLoadedFired = true;
                Runnable cb = mapLoadedCallback;
                post(cb);
            }
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            super.onDraw(canvas);
            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }

            // 1. Background + subtle loading grid
            int bgColor;
            int gridColor;
            if (mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID) {
                bgColor = 0xFF0E141B;
                gridColor = 0x16FFFFFF;
            } else if (darkTheme) {
                bgColor = 0xFF191D24;
                gridColor = 0x14FFFFFF;
            } else {
                bgColor = 0xFFF2EFE9;
                gridColor = 0x12000000;
            }
            canvas.drawColor(bgColor);

            // 2. Render map tile layer (+ labels overlay for hybrid)
            drawTileLayer(canvas, width, height, false, gridColor);
            if (mapType == MAP_TYPE_HYBRID) {
                drawTileLayer(canvas, width, height, true, 0);
            }

            // 3. Circles (proximity alert rings, etc.)
            drawCircles(canvas);

            // 4. My location blue dot
            drawMyLocationDot(canvas);

            // 5. Markers
            drawMarkers(canvas);

            // 6. Subtle attribution badge
            drawAttribution(canvas, width, height);
        }

        private void drawTileLayer(Canvas canvas, int width, int height, boolean labelsOnly, int gridColor) {
            boolean yandex = isYandexMapsEnabled();
            int maxZ = (!labelsOnly && (mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID))
                    ? MAX_SATELLITE_TILE_ZOOM
                    : MAX_TILE_ZOOM;
            int tileZoom = Math.max(0, Math.min(maxZ, (int) Math.floor(zoom)));
            int tilesPerSide = 1 << tileZoom;

            double worldPx = getWorldSizePx(zoom);
            double tileSpanPx = worldPx / tilesPerSide;

            double centerWx = lngToWorldX(centerLng, worldPx);
            double centerWy = latToWorldY(centerLat, worldPx, yandex);
            double originWorldX = centerWx - getViewportCenterX();
            double originWorldY = centerWy - getViewportCenterY();

            int minTx = (int) Math.floor(originWorldX / tileSpanPx) - 1;
            int maxTx = (int) Math.floor((originWorldX + width) / tileSpanPx) + 1;
            int minTy = Math.max(0, (int) Math.floor(originWorldY / tileSpanPx) - 1);
            int maxTy = Math.min(tilesPerSide - 1, (int) Math.floor((originWorldY + height) / tileSpanPx) + 1);

            String styleKey = styleKeyFor(yandex, mapType, darkTheme, labelsOnly);
            // Yandex serves native dark tiles (&theme=dark); OSM uses the GPU dark ColorMatrix filter
            Paint activeTilePaint = (!yandex && !labelsOnly && mapType == MAP_TYPE_NORMAL && darkTheme) ? darkTilePaint : tilePaint;

            if (!labelsOnly && gridColor != 0) {
                gridPaint.setColor(gridColor);
                gridPaint.setStrokeWidth(1f);
            }

            for (int ty = minTy; ty <= maxTy; ty++) {
                float top = (float) (ty * tileSpanPx - originWorldY);
                float bottom = (float) ((ty + 1) * tileSpanPx - originWorldY);
                if (bottom < 0 || top > height) {
                    continue;
                }
                for (int tx = minTx; tx <= maxTx; tx++) {
                    float left = (float) (tx * tileSpanPx - originWorldX);
                    float right = (float) ((tx + 1) * tileSpanPx - originWorldX);
                    if (right < 0 || left > width) {
                        continue;
                    }
                    int wrappedTx = ((tx % tilesPerSide) + tilesPerSide) % tilesPerSide;
                    String cacheKey = styleKey + "_" + tileZoom + "_" + wrappedTx + "_" + ty;

                    // Overlap by 0.5px to prevent hairline seams on fractional zoom
                    dstRect.set(left - 0.5f, top - 0.5f, right + 0.5f, bottom + 0.5f);

                    Bitmap bmp = TILE_MEM_CACHE.get(cacheKey);
                    if (bmp != null && !bmp.isRecycled()) {
                        srcRect.set(0, 0, bmp.getWidth(), bmp.getHeight());
                        canvas.drawBitmap(bmp, srcRect, dstRect, activeTilePaint);
                    } else {
                        if (!labelsOnly) {
                            boolean drewFallback = drawParentFallbackTile(canvas, styleKey, tileZoom, wrappedTx, ty, dstRect, activeTilePaint);
                            if (!drewFallback && gridColor != 0) {
                                canvas.drawLine(left, top, left, bottom, gridPaint);
                                canvas.drawLine(left, top, right, top, gridPaint);
                            }
                        }
                        requestTileAsync(cacheKey, yandex, mapType, darkTheme, labelsOnly, wrappedTx, ty, tileZoom);
                    }
                }
            }
        }

        private boolean drawParentFallbackTile(Canvas canvas, String styleKey, int z, int x, int y, RectF dst, Paint paint) {
            for (int depth = 1; depth <= 3 && z - depth >= 0; depth++) {
                int pz = z - depth;
                int px = x >> depth;
                int py = y >> depth;
                String parentKey = styleKey + "_" + pz + "_" + px + "_" + py;
                Bitmap parentBmp = TILE_MEM_CACHE.get(parentKey);
                if (parentBmp != null && !parentBmp.isRecycled()) {
                    int scale = 1 << depth;
                    int subX = x - (px << depth);
                    int subY = y - (py << depth);
                    int bw = parentBmp.getWidth();
                    int bh = parentBmp.getHeight();
                    int sx0 = (subX * bw) / scale;
                    int sy0 = (subY * bh) / scale;
                    int sx1 = ((subX + 1) * bw) / scale;
                    int sy1 = ((subY + 1) * bh) / scale;
                    srcRect.set(sx0, sy0, sx1, sy1);
                    canvas.drawBitmap(parentBmp, srcRect, dst, paint);
                    return true;
                }
            }
            return false;
        }

        private void requestTileAsync(String cacheKey, boolean reqYandex, int reqMapType, boolean reqDark, boolean labelsOnly,
                                      int x, int y, int z) {
            if (destroyed) {
                return;
            }
            Long failedAt = FAILED_TILE_TIMESTAMPS.get(cacheKey);
            if (failedAt != null && SystemClock.elapsedRealtime() - failedAt < FAILED_TILE_RETRY_MS) {
                return;
            }
            if (IN_FLIGHT_TILES.putIfAbsent(cacheKey, Boolean.TRUE) != null) {
                return;
            }
            TILE_EXECUTOR.execute(() -> {
                try {
                    if (TILE_MEM_CACHE.get(cacheKey) != null) {
                        return;
                    }
                    File diskFile = getDiskCacheFile(cacheKey);
                    byte[] diskBytes = readFileBytes(diskFile);
                    Bitmap bmp = decodeValidTileBitmap(diskBytes);
                    if (bmp == null) {
                        for (String url : buildMirrorUrls(reqYandex, reqMapType, reqDark, labelsOnly, x, y, z)) {
                            byte[] netBytes = fetchTileBytes(url);
                            bmp = decodeValidTileBitmap(netBytes);
                            if (bmp != null) {
                                writeFileBytesQuietly(diskFile, netBytes);
                                break;
                            }
                        }
                    }
                    if (bmp != null) {
                        FAILED_TILE_TIMESTAMPS.remove(cacheKey);
                        TILE_MEM_CACHE.put(cacheKey, bmp);
                        if (!destroyed) {
                            postInvalidate();
                            if (!mapLoadedFired && mapLoadedCallback != null) {
                                post(this::maybeFireMapLoaded);
                            }
                        }
                    } else {
                        FAILED_TILE_TIMESTAMPS.put(cacheKey, SystemClock.elapsedRealtime());
                    }
                } finally {
                    IN_FLIGHT_TILES.remove(cacheKey);
                }
            });
        }

        private void drawCircles(Canvas canvas) {
            if (circles.isEmpty()) {
                return;
            }
            for (int i = 0; i < circles.size(); i++) {
                LotusCircle c = circles.get(i);
                if (c.radius <= 0) {
                    continue;
                }
                Point pt = latLngToScreen(c.center);
                double metersPerPx = (156543.03392 * Math.cos(Math.toRadians(c.center.latitude)))
                        / (Math.pow(2.0, zoom) * Math.max(1f, AndroidUtilities.density));
                if (metersPerPx <= 0) {
                    continue;
                }
                float radiusPx = (float) (c.radius / metersPerPx);
                if (c.fillColor != 0) {
                    circleFillPaint.setColor(c.fillColor);
                    canvas.drawCircle(pt.x, pt.y, radiusPx, circleFillPaint);
                }
                if (c.strokeColor != 0 && c.strokeWidth > 0) {
                    circleStrokePaint.setColor(c.strokeColor);
                    circleStrokePaint.setStrokeWidth(c.strokeWidth);
                    circleStrokePaint.setPathEffect(c.buildPathEffect());
                    canvas.drawCircle(pt.x, pt.y, radiusPx, circleStrokePaint);
                }
            }
        }

        private void drawMyLocationDot(Canvas canvas) {
            if (!myLocationEnabled || lastMyLocation == null) {
                return;
            }
            Point pt = latLngToScreen(new LatLng(lastMyLocation.getLatitude(), lastMyLocation.getLongitude()));
            float accuracy = lastMyLocation.getAccuracy();
            if (accuracy > 0 && accuracy < 5000) {
                double metersPerPx = (156543.03392 * Math.cos(Math.toRadians(lastMyLocation.getLatitude())))
                        / (Math.pow(2.0, zoom) * Math.max(1f, AndroidUtilities.density));
                if (metersPerPx > 0) {
                    float accPx = Math.min(AndroidUtilities.dp(96), Math.max(AndroidUtilities.dp(14), (float) (accuracy / metersPerPx)));
                    canvas.drawCircle(pt.x, pt.y, accPx, myLocHaloPaint);
                }
            }
            canvas.drawCircle(pt.x, pt.y, AndroidUtilities.dp(8.5f), myLocRingPaint);
            canvas.drawCircle(pt.x, pt.y, AndroidUtilities.dp(6.0f), myLocDotPaint);
        }

        private void drawMarkers(Canvas canvas) {
            if (markers.isEmpty()) {
                return;
            }
            Context ctx = getContext();
            for (int i = 0; i < markers.size(); i++) {
                LotusMarker m = markers.get(i);
                Bitmap bmp = m.resolveBitmap(ctx);
                if (bmp == null || bmp.isRecycled()) {
                    continue;
                }
                Point pt = latLngToScreen(m.position);
                float pivotX = bmp.getWidth() * m.anchorU;
                float pivotY = bmp.getHeight() * m.anchorV;
                markerMatrix.reset();
                markerMatrix.postTranslate(-pivotX, -pivotY);
                if (m.rotation != 0f) {
                    markerMatrix.postRotate(m.rotation);
                }
                markerMatrix.postTranslate(pt.x, pt.y);
                canvas.drawBitmap(bmp, markerMatrix, markerPaint);
            }
        }

        private void drawAttribution(Canvas canvas, int width, int height) {
            String label;
            if (isYandexMapsEnabled()) {
                label = "ru_RU".equals(resolveYandexLang()) ? "© Яндекс Карты" : "© Yandex Maps";
            } else {
                label = (mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID)
                        ? "© Esri · OpenStreetMap"
                        : "© OpenStreetMap";
            }
            float textW = attributionPaint.measureText(label);
            float padH = AndroidUtilities.dp(5);
            float padV = AndroidUtilities.dp(2.5f);
            float left = Math.max(AndroidUtilities.dp(10), padLeft + AndroidUtilities.dp(6));
            float right = left + textW + padH * 2f;
            float bottom = height - Math.max(AndroidUtilities.dp(10), padBottom + AndroidUtilities.dp(6));
            float top = bottom - AndroidUtilities.dp(14);
            if (top < padTop || right > width - padRight) {
                return;
            }
            boolean useDarkPill = darkTheme || mapType == MAP_TYPE_SATELLITE || mapType == MAP_TYPE_HYBRID;
            attributionBgPaint.setColor(useDarkPill ? 0x66000000 : 0x88FFFFFF);
            attributionPaint.setColor(useDarkPill ? 0xCCFFFFFF : 0xCC222222);
            dstRect.set(left, top, right, bottom);
            canvas.drawRoundRect(dstRect, AndroidUtilities.dp(4), AndroidUtilities.dp(4), attributionBgPaint);
            canvas.drawText(label, left + padH, bottom - padV - AndroidUtilities.dp(1), attributionPaint);
        }

        @SuppressLint("MissingPermission")
        void setMyLocationEnabledInternal(boolean enabled) {
            myLocationEnabled = enabled;
            if (enabled) {
                startMyLocationUpdates();
            } else {
                stopMyLocationUpdates();
            }
            invalidate();
        }

        @SuppressLint("MissingPermission")
        private void startMyLocationUpdates() {
            Context ctx = getContext();
            if (ctx == null || destroyed) {
                return;
            }
            boolean hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            boolean hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            if (!hasFine && !hasCoarse) {
                return;
            }
            try {
                if (locationManager == null) {
                    locationManager = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
                }
                if (locationManager == null) {
                    return;
                }
                Location best = null;
                for (String provider : locationManager.getProviders(true)) {
                    try {
                        Location l = locationManager.getLastKnownLocation(provider);
                        if (l != null && (best == null || l.getTime() > best.getTime())) {
                            best = l;
                        }
                    } catch (Throwable ignore) {
                    }
                }
                if (best != null) {
                    dispatchMyLocation(best);
                }
                if (activeLocationListener == null && resumed) {
                    activeLocationListener = new LocationListener() {
                        @Override
                        public void onLocationChanged(@NonNull Location location) {
                            dispatchMyLocation(location);
                        }

                        @Override
                        public void onStatusChanged(String provider, int status, Bundle extras) {
                        }

                        @Override
                        public void onProviderEnabled(@NonNull String provider) {
                        }

                        @Override
                        public void onProviderDisabled(@NonNull String provider) {
                        }
                    };
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && locationManager.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                        try {
                            locationManager.requestLocationUpdates(LocationManager.FUSED_PROVIDER, 4000L, 2f, activeLocationListener);
                        } catch (Throwable ignore) {
                        }
                    }
                    if (hasFine && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        try {
                            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 4000L, 2f, activeLocationListener);
                        } catch (Throwable ignore) {
                        }
                    }
                    if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        try {
                            locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 5f, activeLocationListener);
                        } catch (Throwable ignore) {
                        }
                    }
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }

        private void stopMyLocationUpdates() {
            if (locationManager != null && activeLocationListener != null) {
                try {
                    locationManager.removeUpdates(activeLocationListener);
                } catch (Throwable ignore) {
                }
                activeLocationListener = null;
            }
        }

        private void dispatchMyLocation(Location location) {
            if (location == null || destroyed) {
                return;
            }
            lastMyLocation = location;
            AndroidUtilities.runOnUIThread(() -> {
                if (destroyed) {
                    return;
                }
                invalidate();
                if (myLocationChangeListener != null) {
                    myLocationChangeListener.accept(location);
                }
            });
        }

        void onMapResume() {
            resumed = true;
            if (myLocationEnabled) {
                startMyLocationUpdates();
            }
            invalidate();
        }

        void onMapPause() {
            resumed = false;
            cancelCameraAnimation();
            stopFling();
            stopMyLocationUpdates();
        }

        void onMapDestroy() {
            destroyed = true;
            resumed = false;
            cancelCameraAnimation();
            stopFling();
            stopMyLocationUpdates();
            markers.clear();
            circles.clear();
        }
    }

    private static final class LotusMarker implements IMarker {
        private final LotusMapCanvasView host;
        private Object tag;
        LatLng position;
        private Bitmap iconBitmap;
        private int iconResId;
        private Bitmap cachedResBitmap;
        float anchorU;
        float anchorV;
        float rotation;

        LotusMarker(LotusMapCanvasView host, LotusMarkerOptions opts) {
            this.host = host;
            this.position = opts.position;
            this.iconBitmap = opts.iconBitmap;
            this.iconResId = opts.iconResId;
            this.anchorU = opts.anchorU;
            this.anchorV = opts.anchorV;
        }

        Bitmap resolveBitmap(Context ctx) {
            if (iconBitmap != null) {
                return iconBitmap;
            }
            if (iconResId != 0) {
                if (cachedResBitmap == null && ctx != null) {
                    try {
                        cachedResBitmap = BitmapFactory.decodeResource(ctx.getResources(), iconResId);
                    } catch (Throwable ignore) {
                    }
                    if (cachedResBitmap == null) {
                        try {
                            android.graphics.drawable.Drawable d = ContextCompat.getDrawable(ctx, iconResId);
                            if (d != null) {
                                int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : AndroidUtilities.dp(28);
                                int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : AndroidUtilities.dp(48);
                                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                                Canvas c = new Canvas(bmp);
                                d.setBounds(0, 0, w, h);
                                d.draw(c);
                                cachedResBitmap = bmp;
                            }
                        } catch (Throwable ignore) {
                        }
                    }
                }
                return cachedResBitmap;
            }
            return null;
        }

        @Override
        public Object getTag() {
            return tag;
        }

        @Override
        public void setTag(Object tag) {
            this.tag = tag;
        }

        @Override
        public LatLng getPosition() {
            return position;
        }

        @Override
        public void setPosition(LatLng latLng) {
            if (latLng != null) {
                this.position = latLng;
                host.invalidate();
            }
        }

        @Override
        public void setRotation(float rotation) {
            this.rotation = rotation;
            host.invalidate();
        }

        @Override
        public void setIcon(Bitmap bitmap) {
            this.iconBitmap = bitmap;
            this.iconResId = 0;
            this.cachedResBitmap = null;
            host.invalidate();
        }

        @Override
        public void setIcon(int resId) {
            this.iconResId = resId;
            this.iconBitmap = null;
            this.cachedResBitmap = null;
            host.invalidate();
        }

        @Override
        public void remove() {
            host.markers.remove(this);
            host.invalidate();
        }
    }

    private static final class LotusCircle implements ICircle {
        private final LotusMapCanvasView host;
        LatLng center;
        double radius;
        int strokeColor;
        int fillColor;
        int strokeWidth;
        List<PatternItem> patternItems;

        LotusCircle(LotusMapCanvasView host, LotusCircleOptions opts) {
            this.host = host;
            this.center = opts.center;
            this.radius = opts.radius;
            this.strokeColor = opts.strokeColor;
            this.fillColor = opts.fillColor;
            this.strokeWidth = opts.strokeWidth;
            this.patternItems = opts.strokePattern;
        }

        DashPathEffect buildPathEffect() {
            if (patternItems == null || patternItems.isEmpty()) {
                return null;
            }
            float[] intervals = new float[patternItems.size() % 2 == 0 ? patternItems.size() : patternItems.size() + 1];
            for (int i = 0; i < patternItems.size(); i++) {
                PatternItem item = patternItems.get(i);
                if (item instanceof PatternItem.Dash) {
                    intervals[i] = Math.max(1f, ((PatternItem.Dash) item).length);
                } else if (item instanceof PatternItem.Gap) {
                    intervals[i] = Math.max(1f, ((PatternItem.Gap) item).length);
                } else {
                    intervals[i] = AndroidUtilities.dp(4);
                }
            }
            if (patternItems.size() % 2 != 0) {
                intervals[intervals.length - 1] = intervals[0];
            }
            return new DashPathEffect(intervals, 0f);
        }

        @Override
        public void setStrokeColor(int color) {
            this.strokeColor = color;
            host.invalidate();
        }

        @Override
        public void setFillColor(int color) {
            this.fillColor = color;
            host.invalidate();
        }

        @Override
        public void setRadius(double radius) {
            this.radius = radius;
            host.invalidate();
        }

        @Override
        public double getRadius() {
            return radius;
        }

        @Override
        public void setCenter(LatLng latLng) {
            if (latLng != null) {
                this.center = latLng;
                host.invalidate();
            }
        }

        @Override
        public void remove() {
            host.circles.remove(this);
            host.invalidate();
        }
    }

    private static final class LotusMapImpl implements IMap {
        private final LotusMapCanvasView view;
        private final LotusUISettings uiSettings = new LotusUISettings();

        LotusMapImpl(LotusMapCanvasView view) {
            this.view = view;
        }

        @Override
        public void setMapType(int mapType) {
            if (view.mapType != mapType) {
                view.mapType = mapType;
                view.invalidate();
            }
        }

        @Override
        public void animateCamera(ICameraUpdate update) {
            view.applyCameraUpdate((LotusCameraUpdate) update, true, 300, null);
        }

        @Override
        public void animateCamera(ICameraUpdate update, ICancelableCallback callback) {
            view.applyCameraUpdate((LotusCameraUpdate) update, true, 300, callback);
        }

        @Override
        public void animateCamera(ICameraUpdate update, int duration, ICancelableCallback callback) {
            view.applyCameraUpdate((LotusCameraUpdate) update, true, duration, callback);
        }

        @Override
        public void moveCamera(ICameraUpdate update) {
            view.applyCameraUpdate((LotusCameraUpdate) update, false, 0, null);
        }

        @Override
        public float getMaxZoomLevel() {
            return MAX_ZOOM;
        }

        @Override
        public float getMinZoomLevel() {
            return MIN_ZOOM;
        }

        @Override
        public void setMyLocationEnabled(boolean enabled) {
            view.setMyLocationEnabledInternal(enabled);
        }

        @Override
        public IUISettings getUiSettings() {
            return uiSettings;
        }

        @Override
        public void setOnCameraIdleListener(Runnable callback) {
            view.cameraIdleListener = callback;
        }

        @Override
        public void setOnCameraMoveStartedListener(OnCameraMoveStartedListener listener) {
            view.cameraMoveStartedListener = listener;
        }

        @Override
        public CameraPosition getCameraPosition() {
            return new CameraPosition(new LatLng(view.centerLat, view.centerLng), view.zoom);
        }

        @Override
        public void setOnMapLoadedCallback(Runnable callback) {
            view.mapLoadedCallback = callback;
            view.mapLoadedFired = false;
            view.maybeFireMapLoaded();
        }

        @Override
        public IProjection getProjection() {
            return view::latLngToScreen;
        }

        @Override
        public void setPadding(int left, int top, int right, int bottom) {
            view.padLeft = left;
            view.padTop = top;
            view.padRight = right;
            view.padBottom = bottom;
            view.invalidate();
        }

        @Override
        public void setMapStyle(IMapStyleOptions style) {
            boolean wantDark = style instanceof LotusMapStyleOptions && ((LotusMapStyleOptions) style).dark;
            if (view.darkTheme != wantDark) {
                view.darkTheme = wantDark;
                view.invalidate();
            }
        }

        @Override
        public IMarker addMarker(IMarkerOptions markerOptions) {
            LotusMarker marker = new LotusMarker(view, (LotusMarkerOptions) markerOptions);
            view.markers.add(marker);
            view.invalidate();
            return marker;
        }

        @Override
        public void setOnMyLocationChangeListener(Consumer<Location> callback) {
            view.myLocationChangeListener = callback;
            if (callback != null && view.lastMyLocation != null) {
                Location loc = view.lastMyLocation;
                AndroidUtilities.runOnUIThread(() -> {
                    if (!view.destroyed && view.myLocationChangeListener != null) {
                        view.myLocationChangeListener.accept(loc);
                    }
                });
            }
        }

        @Override
        public void setOnMarkerClickListener(OnMarkerClickListener markerClickListener) {
            view.markerClickListener = markerClickListener;
        }

        @Override
        public void setOnCameraMoveListener(Runnable callback) {
            view.cameraMoveListener = callback;
        }

        @Override
        public ICircle addCircle(ICircleOptions circleOptions) {
            LotusCircle circle = new LotusCircle(view, (LotusCircleOptions) circleOptions);
            view.circles.add(circle);
            view.invalidate();
            return circle;
        }
    }

    private static final class LotusMapViewWrapper implements IMapView {
        private final LotusMapCanvasView canvasView;

        LotusMapViewWrapper(Context context) {
            this.canvasView = new LotusMapCanvasView(context);
        }

        @Override
        public View getView() {
            return canvasView;
        }

        @Override
        public void getMapAsync(Consumer<IMap> callback) {
            if (callback == null) {
                return;
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (!canvasView.destroyed) {
                    callback.accept(canvasView.getMapImpl());
                }
            });
        }

        @Override
        public void onResume() {
            canvasView.onMapResume();
        }

        @Override
        public void onPause() {
            canvasView.onMapPause();
        }

        @Override
        public void onCreate(Bundle savedInstance) {
        }

        @Override
        public void onDestroy() {
            canvasView.onMapDestroy();
        }

        @Override
        public void onLowMemory() {
            trimTileCache();
        }

        @Override
        public void setOnDispatchTouchEventInterceptor(ITouchInterceptor touchInterceptor) {
            canvasView.dispatchInterceptor = touchInterceptor;
        }

        @Override
        public void setOnInterceptTouchEventInterceptor(ITouchInterceptor touchInterceptor) {
            canvasView.interceptInterceptor = touchInterceptor;
        }

        @Override
        public void setOnLayoutListener(Runnable callback) {
            canvasView.onLayoutListener = callback;
        }
    }
}
