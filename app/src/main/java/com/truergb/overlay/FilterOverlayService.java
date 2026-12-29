package com.truergb.overlay;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityWindowInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.List;

/**
 * Only provides a trusted, non-interactive accessibility overlay.
 * Window metadata (type and bounds) is used to keep system panels unobscured.
 * No accessibility nodes, element text, screenshots or gestures are accessed.
 */
public final class FilterOverlayService extends AccessibilityService {
    private static FilterOverlayService current;
    private TextureView texture;
    private View probe;
    private WindowManager manager;
    private WindowManager.LayoutParams layout;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean monitoring;
    private boolean panelVisible;
    private long systemUiHintUntil;
    private int screenW, screenH;

    private final Runnable panelCheck = new Runnable() {
        @Override public void run() {
            if (!monitoring) return;
            updatePanelState();
            ui.postDelayed(this, 120);
        }
    };

    static boolean connected() { return current != null; }
    static FilterOverlayService instance() { return current; }

    @Override protected void onServiceConnected() { super.onServiceConnected(); current = this; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (!monitoring || event == null) return;
        // A SystemUI window-state event can precede the window-list update.
        // Do not look at event text, source nodes, or application content.
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && "com.android.systemui".contentEquals(event.getPackageName() == null ? "" : event.getPackageName())) {
            systemUiHintUntil = SystemClock.uptimeMillis() + 550;
            setPanelVisible(true);
        }
        updatePanelState();
    }

    void startPanelMonitor() {
        WindowManager wm = getSystemService(WindowManager.class);
        Rect bounds = wm.getMaximumWindowMetrics().getBounds();
        screenW = bounds.width(); screenH = bounds.height();
        monitoring = true;
        panelVisible = false;
        systemUiHintUntil = 0;
        ui.removeCallbacks(panelCheck);
        updatePanelState();
        ui.postDelayed(panelCheck, 120);
    }

    void stopPanelMonitor() {
        monitoring = false;
        ui.removeCallbacks(panelCheck);
        panelVisible = false;
        systemUiHintUntil = 0;
    }

    boolean isPanelVisible() { return panelVisible; }

    private void updatePanelState() {
        if (!monitoring) return;
        boolean blocked = SystemClock.uptimeMillis() < systemUiHintUntil;
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows.isEmpty()) {
                // A missing window list means the service cannot reliably keep the shade clear.
                setPanelVisible(true);
                return;
            }
            int appLayer = Integer.MIN_VALUE;
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION)
                    appLayer = Math.max(appLayer, window.getLayer());
            }
            Rect r = new Rect();
            for (AccessibilityWindowInfo window : windows) {
                int type = window.getType();
                // The overlay itself has TYPE_ACCESSIBILITY_OVERLAY and is ignored.
                if (type != AccessibilityWindowInfo.TYPE_SYSTEM && type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                window.getBoundsInScreen(r);
                int w = r.width(), h = r.height();
                if (w >= screenW * .55 && h >= screenH * .20
                        && (window.getLayer() >= appLayer || window.isFocused() || window.isActive())) {
                    blocked = true;
                    break;
                }
            }
        } catch (RuntimeException ex) {
            // If window metadata is temporarily unavailable, do not obscure controls.
            blocked = true;
        }
        setPanelVisible(blocked);
    }

    private void setPanelVisible(boolean value) {
        if (panelVisible == value) return;
        panelVisible = value;
        ProjectionService.onSystemPanelChanged(value);
    }
    @Override public void onInterrupt() { ProjectionService.stopFrom(this); }
    @Override public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        disconnect();
        super.onDestroy();
    }
    private void disconnect() {
        if (current == this) current = null;
        stopPanelMonitor();
        ProjectionService.stopFrom(this);
        closeProbe();
        closeOverlay();
    }

    void openProbe(Runnable ready) {
        closeProbe();
        WindowManager wm = getSystemService(WindowManager.class);
        Rect screen = wm.getMaximumWindowMetrics().getBounds();
        int size = Math.max(60, Math.round(Math.min(screen.width(), screen.height()) * ProbePattern.SIZE_FRACTION));
        probe = new View(this) {
            private final Paint paint = new Paint();
            private boolean notified;
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float w = getWidth() / 3f, h = getHeight() / 3f;
                for (int i = 0; i < 9; i++) {
                    paint.setColor(ProbePattern.COLORS[i]);
                    canvas.drawRect((i % 3) * w, (i / 3) * h, (i % 3 + 1) * w, (i / 3 + 1) * h, paint);
                }
                if (!notified) { notified = true; postDelayed(ready, 450); }
            }
        };
        WindowManager.LayoutParams params = parameters(size, size);
        params.setTitle("TrueRGB capture safety check");
        wm.addView(probe, params);
    }

    void closeProbe() {
        View view = probe; probe = null;
        if (view != null && view.isAttachedToWindow()) {
            getSystemService(WindowManager.class).removeViewImmediate(view);
        }
    }

    private WindowManager.LayoutParams parameters(int width, int height) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(width, height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.CENTER;
        p.setFitInsetsTypes(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        return p;
    }

    void openOverlay(TextureView.SurfaceTextureListener listener) {
        closeOverlay();
        manager = getSystemService(WindowManager.class);
        texture = new TextureView(this);
        texture.setOpaque(true);
        texture.setAlpha(0.01f);
        texture.setSurfaceTextureListener(listener);
        Paint paint = new Paint();
        paint.setColorFilter(new ColorMatrixColorFilter(RgbFilter.MATRIX));
        texture.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
        texture.setLayerPaint(paint);

        layout = parameters(1, 1);
        layout.setTitle("TrueRGB visual filter");
        // Start as one nearly transparent pixel: TextureView needs to be drawn to create its surface.
        // The overlay expands only once app-only capture bounds have been validated.
        manager.addView(texture, layout);
    }
    void resizeToContent(int width, int height) {
        if (texture == null || manager == null || layout == null) return;
        WindowMetrics wm = manager.getMaximumWindowMetrics();
        Rect bounds = wm.getBounds();
        Insets inset = wm.getWindowInsets().getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        int usableW = Math.max(1, bounds.width() - inset.left - inset.right);
        int usableH = Math.max(1, bounds.height() - inset.top - inset.bottom);
        if (width <= 0 || height <= 0) { width = usableW; height = usableH; }
        boolean fillsDisplay = Math.abs(width - bounds.width()) <= 4 && Math.abs(height - bounds.height()) <= 4;
        if (fillsDisplay) {
            // The app's captured pixels use full display coordinates. Crop the system bars
            // instead of vertically compressing the underlying app.
            layout.width = usableW;
            layout.height = usableH;
        } else {
            double scale = Math.min((double) usableW / width, (double) usableH / height);
            layout.width = Math.max(1, (int) Math.round(width * scale));
            layout.height = Math.max(1, (int) Math.round(height * scale));
        }
        if (texture.isAttachedToWindow()) manager.updateViewLayout(texture, layout);
        TextureView target = texture;
        target.post(() -> {
            if (texture != target) return;
            Matrix m = new Matrix();
            if (fillsDisplay) {
                m.setScale((float)bounds.width() / usableW, (float)bounds.height() / usableH);
                m.postTranslate(-inset.left, -inset.top);
            }
            target.setTransform(m);
        });
    }
    void prepareFrame() {
        if (texture != null) texture.setAlpha(0.01f);
    }
    void showFrame(boolean visible) {
        if (texture != null) texture.setAlpha(visible ? 1f : 0f);
    }
    void closeOverlay() {
        TextureView view = texture;
        texture = null;
        if (view != null) {
            view.setAlpha(0f);
            view.setSurfaceTextureListener(null);
            if (manager != null && view.isAttachedToWindow()) {
                manager.removeViewImmediate(view);
            }
        }
        layout = null;
        manager = null;
    }
}
