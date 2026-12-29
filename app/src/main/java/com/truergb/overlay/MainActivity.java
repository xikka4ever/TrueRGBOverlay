package com.truergb.overlay;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    static final String START_FROM_TILE = "startFromTile";
    private static final int CAPTURE = 101;
    private static final int NOTIFICATIONS = 102;
    private TextView status;
    private Button enable, start, stop;
    private boolean requesting, startFromTilePending;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refreshTask = new Runnable() {
        @Override public void run() { refresh(); handler.postDelayed(this, 800); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(28), dp(24), dp(24));
        scroll.addView(root);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return insets;
        });
        setContentView(scroll);

        TextView title = text("TrueRGB", 34, 0xfff0f4ff);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);
        root.addView(text("Overlay · 0.3", 15, 0xffa5b4cb));
        root.addView(text("RGB-инверсия выбранного приложения", 20, 0xffe9edf5), margin(24));
        status = text("", 15, 0xffb9dcff);
        root.addView(status, margin(16));

        enable = button("Настроить экранный фильтр", false);
        enable.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(enable, margin(16));

        start = button("Включить RGB", true);
        start.setOnClickListener(v -> startCapture());
        root.addView(start, margin(10));

        stop = button("Выключить", false);
        stop.setOnClickListener(v -> {
            ProjectionService.stopFrom(MainActivity.this);
            refresh();
        });
        root.addView(stop, margin(10));

        root.addView(text("При запуске захвата выбери «Одно приложение» и обычную галерею или браузер. Не выбирай весь экран.", 15, 0xffa5b4cb), margin(24));
        root.addView(text("Добавь плитку «RGB-инверсия» через редактирование быстрых настроек. Остановить фильтр можно также через уведомление или системный индикатор трансляции. Изображения обрабатываются в памяти, не сохраняются и не передаются по сети.", 14, 0xffa5b4cb), margin(16));
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refreshTask);
        handler.post(refreshTask);
        readTileIntent();
        maybeStartFromTile();
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readTileIntent();
        maybeStartFromTile();
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) maybeStartFromTile();
    }
    private void readTileIntent() {
        if (getIntent().getBooleanExtra(START_FROM_TILE, false)) {
            getIntent().removeExtra(START_FROM_TILE);
            startFromTilePending = true;
        }
    }
    private void maybeStartFromTile() {
        if (!startFromTilePending || !hasWindowFocus() || isFinishing()) return;
        startFromTilePending = false;
        if (FilterOverlayService.connected()) handler.post(this::startCapture);
    }
    @Override protected void onPause() { handler.removeCallbacks(refreshTask); super.onPause(); }

    private void refresh() {
        if (status == null) return;
        boolean ready = FilterOverlayService.connected();
        boolean running = ProjectionService.isRunning();
        status.setText(running ? "Фильтр активен" :
            ready ? "Готов к запуску" : "Нужно включить службу TrueRGB в специальных возможностях");
        enable.setText(ready ? "Настройки экранного фильтра" : "Настроить экранный фильтр");
        start.setEnabled(ready && !running && !requesting);
        stop.setEnabled(running);
        start.setAlpha(start.isEnabled() ? 1f : 0.45f);
        stop.setAlpha(stop.isEnabled() ? 1f : 0.45f);
    }

    private void startCapture() {
        if (!FilterOverlayService.connected() || requesting || ProjectionService.isRunning()) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requesting = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
        } else askForProjection();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == NOTIFICATIONS) {
            requesting = false;
            if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Разреши уведомления, чтобы кнопка остановки всегда была доступна.", Toast.LENGTH_LONG).show();
                refresh();
            } else askForProjection();
        }
    }
    private void askForProjection() {
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        requesting = true;
        refresh();
        startActivityForResult(manager.createScreenCaptureIntent(), CAPTURE);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != CAPTURE) return;
        requesting = false;
        if (resultCode == RESULT_OK && data != null && FilterOverlayService.connected()) {
            Intent session = new Intent(this, ProjectionService.class)
                .setAction(ProjectionService.START)
                .putExtra(ProjectionService.RESULT_CODE, resultCode)
                .putExtra(ProjectionService.RESULT_DATA, data);
            startForegroundService(session);
        }
        refresh();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        t.setLineSpacing(dp(3), 1f);
        return t;
    }
    private Button button(String title, boolean primary) {
        Button b = new Button(this);
        b.setText(title); b.setAllCaps(false); b.setTextSize(16);
        b.setMinHeight(dp(56)); b.setTextColor(primary ? 0xff14283c : 0xffe9edf5);
        b.setBackgroundTintList(null);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(primary ? 0xffb9dcff : 0xff29313c);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        return b;
    }
    private LinearLayout.LayoutParams margin(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top); return p;
    }
    private int dp(int v) { return Math.round(getResources().getDisplayMetrics().density * v); }
}
