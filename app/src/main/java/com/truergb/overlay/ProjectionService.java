package com.truergb.overlay;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.view.WindowManager;
import android.widget.Toast;

public final class ProjectionService extends Service {
    static final String START = "com.truergb.overlay.START";
    static final String STOP = "com.truergb.overlay.STOP";
    static final String RESULT_CODE = "projectionResultCode";
    static final String RESULT_DATA = "projectionResultData";
    private static final String CHANNEL = "truergb_filter";
    private static final int NOTIFICATION_ID = 401;
    private static ProjectionService running;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay display;
    private Surface surface;
    private SurfaceTexture texture;
    private ImageReader probeReader;
    private int probeFrames;
    private FilterOverlayService overlay;
    private int fullW, fullH, density, contentW, contentH;
    private boolean stopping, probePassed, liveReady, visible = true, shown, frameReady;

    static boolean isRunning() { return running != null; }

    static void onSystemPanelChanged(boolean blocked) {
        ProjectionService instance = running;
        if (instance != null) instance.syncOverlay();
    }

    private boolean canShow() {
        return !stopping && liveReady && visible && overlay != null && !overlay.isPanelVisible();
    }

    private void syncOverlay() {
        if (overlay == null || !liveReady) return;
        if (!canShow()) {
            shown = false;
            overlay.showFrame(false);
        } else if (frameReady) {
            shown = true;
            overlay.showFrame(true);
        } else {
            shown = false;
            overlay.prepareFrame();
        }
    }
    static void stopFrom(Context context) {
        ProjectionService instance = running;
        if (instance != null) instance.ui.post(() -> instance.finishSession(null));
        else context.stopService(new Intent(context, ProjectionService.class));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            finishSession(null);
            return START_NOT_STICKY;
        }
        if (!START.equals(intent.getAction()) || running != null) return START_NOT_STICKY;

        // Foreground service must be started before calling getMediaProjection.
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "RGB-фильтр", NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        running = this;
        OverlayTileService.requestRefresh(this);
        try {
            overlay = FilterOverlayService.instance();
            if (overlay == null) throw new IllegalStateException("Accessibility overlay unavailable");
            Intent data = intent.getParcelableExtra(RESULT_DATA, Intent.class);
            int result = intent.getIntExtra(RESULT_CODE, Activity.RESULT_CANCELED);
            if (result != Activity.RESULT_OK || data == null) throw new IllegalArgumentException("No screen capture consent");
            MediaProjectionManager pm = getSystemService(MediaProjectionManager.class);
            projection = pm.getMediaProjection(result, data);
            if (projection == null) throw new IllegalStateException("No projection");
            projection.registerCallback(callback, ui);

            Rect screen = getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
            fullW = screen.width(); fullH = screen.height();
            density = getResources().getDisplayMetrics().densityDpi;
            contentW = fullW; contentH = fullH;
            overlay.openProbe(this::startProbe);
            ui.postDelayed(validationTimeout, 12000);
        } catch (RuntimeException ex) {
            android.util.Log.e("TrueRGB", "Cannot start filter", ex);
            finishSession("Не удалось запустить фильтр. Проверь разрешения.");
        }
        return START_NOT_STICKY;
    }

    private final Runnable validationTimeout = () -> {
        if (!liveReady && !stopping) finishSession("Не удалось проверить захват. Запусти фильтр снова.");
    };

    private void startProbe() {
        if (stopping || projection == null || display != null) return;
        try {
            int w = 360;
            int h = Math.max(1, Math.round((float)fullH * w / fullW));
            probeReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            probeReader.setOnImageAvailableListener(reader -> {
                if (stopping || probePassed) return;
                boolean marker = false;
                try (Image frame = reader.acquireLatestImage()) {
                    if (frame == null) return;
                    Image.Plane plane = frame.getPlanes()[0];
                    marker = ProbePattern.matches(plane.getBuffer(), frame.getWidth(), frame.getHeight(),
                        plane.getRowStride(), plane.getPixelStride());
                    probeFrames++;
                } catch (RuntimeException ex) {
                    android.util.Log.e("TrueRGB", "Capture probe failed", ex);
                    finishSession("Не удалось проверить изображение.");
                    return;
                }
                if (marker) {
                    finishSession("Фильтр попадает в захват. Выбери «Одно приложение», а не весь экран.");
                }
            }, ui);
            // Use the low-resolution surface only for the initial static marker probe.
            display = projection.createVirtualDisplay("TrueRGB safety check", w, h,
                Math.max(1, Math.round((float)density * w / fullW)),
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, probeReader.getSurface(), null, ui);
            if (display == null) throw new IllegalStateException("No virtual display");
            ui.postDelayed(this::finishProbe, 1800);
        } catch (RuntimeException ex) {
            android.util.Log.e("TrueRGB", "Cannot start probe", ex);
            finishSession("Android не разрешил захват выбранного приложения.");
        }
    }

    private void finishProbe() {
        if (stopping || display == null || overlay == null) return;
        if (probeFrames == 0 || !visible) {
            finishSession("Не удалось получить кадр выбранного приложения.");
            return;
        }
        try {
            probePassed = true;
            display.setSurface(null);
            closeProbeReader();
            overlay.closeProbe();
            overlay.openOverlay(listener);
        } catch (RuntimeException ex) {
            android.util.Log.e("TrueRGB", "Cannot switch to live capture", ex);
            finishSession("Не удалось включить фильтр.");
        }
    }

    private void closeProbeReader() {
        ImageReader reader = probeReader;
        probeReader = null;
        if (reader != null) {
            reader.setOnImageAvailableListener(null, null);
            reader.close();
        }
    }

    private final TextureView.SurfaceTextureListener listener = new TextureView.SurfaceTextureListener() {
        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            if (stopping || projection == null) return;
            try {
                texture = st;
                st.setDefaultBufferSize(contentW, contentH);
                surface = new Surface(st);
                if (!probePassed || display == null) throw new IllegalStateException("Probe not completed");
                display.resize(contentW, contentH, density);
                display.setSurface(surface);
                overlay.resizeToContent(contentW, contentH);
                liveReady = true;
                ui.removeCallbacks(validationTimeout);
                overlay.startPanelMonitor();
                syncOverlay();
            } catch (RuntimeException ex) {
                android.util.Log.e("TrueRGB", "Virtual display failed", ex);
                finishSession("Android не разрешил захват выбранного приложения.");
            }
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st,int w,int h) { /* Capture size is controlled by MediaProjection. */ }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            if (!stopping) ui.post(() -> finishSession(null));
            return true;
        }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
            if (!stopping && liveReady && overlay != null) {
                frameReady = true;
                if (!shown) syncOverlay();
            }
        }
    };

    private final MediaProjection.Callback callback = new MediaProjection.Callback() {
        @Override public void onStop() {
            finishSession(null);
        }
        @Override public void onCapturedContentResize(int width, int height) {
            if (stopping || width <= 0 || height <= 0 || overlay == null) return;
            // A single edge-to-edge app can report the same dimensions as the physical display.
            // The static overlay-marker check, not its size, tests for visual feedback.
            if (!liveReady && probeReader != null
                    && width == probeReader.getWidth() && height == probeReader.getHeight()) return;
            if (contentW == width && contentH == height) return;
            contentW = width; contentH = height;
            if (!liveReady) return;
            try {
                overlay.showFrame(false);
                shown = false;
                frameReady = false;
                if (texture != null) texture.setDefaultBufferSize(width, height);
                if (display != null) {
                    display.setSurface(null);
                    display.resize(width, height, density);
                    display.setSurface(surface);
                }
                overlay.resizeToContent(width, height);
                syncOverlay();
                ui.removeCallbacks(validationTimeout);
            } catch (RuntimeException ex) {
                android.util.Log.e("TrueRGB", "Resize failed", ex);
                finishSession("Не удалось настроить размер фильтра.");
            }
        }
        @Override public void onCapturedContentVisibilityChanged(boolean isVisible) {
            visible = isVisible;
            if (!isVisible) frameReady = false;
            // Keep the user-consented capture session alive. Hide the filter until
            // both the selected app and its unobscured area are visible again.
            syncOverlay();
        }
    };

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (running == this) finishSession("Ориентация изменилась. Запусти фильтр снова.");
    }

    private Notification notification() {
        PendingIntent stop = PendingIntent.getService(this, 1,
            new Intent(this, ProjectionService.class).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 2,
            new Intent(this, MainActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("TrueRGB: захват приложения")
            .setContentText("RGB-фильтр работает только во время сеанса")
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "Выключить", stop).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build();
    }

    private void finishSession(String message) {
        if (stopping) return;
        stopping = true;
        releaseAll();
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    private void releaseAll() {
        ui.removeCallbacksAndMessages(null);
        if (overlay != null) { overlay.stopPanelMonitor(); overlay.showFrame(false); }
        if (display != null) { display.release(); display = null; }
        closeProbeReader();
        if (surface != null) { surface.release(); surface = null; }
        texture = null;
        if (projection != null) {
            MediaProjection p = projection;
            projection = null;
            p.unregisterCallback(callback);
            p.stop();
        }
        if (overlay != null) { overlay.closeProbe(); overlay.closeOverlay(); overlay = null; }
        if (running == this) { running = null; OverlayTileService.requestRefresh(this); }
    }
    @Override public void onDestroy() {
        stopping = true;
        releaseAll();
        super.onDestroy();
    }
}
