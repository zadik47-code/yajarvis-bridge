package com.zadik47.jarviswidget;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageView;

public class FloatingMicService extends Service {
    private static final String CHANNEL_ID = "jarvis_floating_mic";
    private static final int NOTIFICATION_ID = 4101;

    private WindowManager windowManager;
    private ImageView overlay;
    private WindowManager.LayoutParams params;
    private SharedPreferences prefs;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        if (!Settings.canDrawOverlays(this)) {
            prefs.edit().putBoolean("floating_mic_on", false).apply();
            stopSelf();
            return;
        }
        prefs.edit().putBoolean("floating_mic_on", true).apply();
        addOverlay();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (overlay == null && Settings.canDrawOverlays(this)) addOverlay();
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Jarvis Bridge", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Плавающий микрофон и служба поиска телефона");
            nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, BridgeActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 42, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("Jarvis Bridge")
                .setContentText("Плавающий микрофон включён")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void addOverlay() {
        if (overlay != null) return;
        overlay = new ImageView(this);
        overlay.setImageResource(R.drawable.ic_tile);
        overlay.setBackgroundResource(R.drawable.floating_mic_bg);
        overlay.setContentDescription("Голосовой ввод Джарвис");

        int size = dp(64);
        params = new WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        params.x = Math.max(0, screenWidth - size - dp(12));
        params.y = dp(300);

        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        overlay.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = params.x;
                        startY = params.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;
                        if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                        if (moved) {
                            params.x = startX + (int) dx;
                            params.y = startY + (int) dy;
                            clamp();
                            try {
                                windowManager.updateViewLayout(overlay, params);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) openBridge();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                }
                return false;
            }
        });
        try {
            windowManager.addView(overlay, params);
        } catch (Exception e) {
            overlay = null;
            prefs.edit().putBoolean("floating_mic_on", false).apply();
            stopSelf();
        }
    }

    private void clamp() {
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int size = dp(64);
        params.x = Math.max(0, Math.min(params.x, screenWidth - size));
        params.y = Math.max(dp(24), Math.min(params.y, screenHeight - size - dp(24)));
    }

    private void openBridge() {
        Intent intent = new Intent(this, BridgeActivity.class);
        intent.putExtra(BridgeActivity.EXTRA_START_DICTATION, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    private int dp(int value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }

    @Override
    public void onDestroy() {
        prefs.edit().putBoolean("floating_mic_on", false).apply();
        if (overlay != null) {
            try {
                windowManager.removeView(overlay);
            } catch (Exception ignored) {
            }
            overlay = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
