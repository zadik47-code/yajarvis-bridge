package com.zadik47.jarviswidget;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

public class FloatingMicTileService extends TileService {
    private SharedPreferences prefs;

    @Override
    public void onStartListening() {
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        updateTile();
    }

    private void updateTile() {
        if (prefs == null) return;
        boolean on = prefs.getBoolean("floating_mic_on", false);
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setLabel(on ? "Микрофон вкл" : "Микрофон");
            tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
            tile.updateTile();
        }
    }

    @Override
    public void onClick() {
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.getBoolean("floating_mic_on", false)) {
            stopService(new Intent(this, FloatingMicService.class));
            prefs.edit().putBoolean("floating_mic_on", false).apply();
            updateTile();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разреши «Поверх других приложений» для Jarvis Widget, затем нажми плитку снова", Toast.LENGTH_LONG).show();
            Intent settings = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (Build.VERSION.SDK_INT >= 34) {
                PendingIntent pi = PendingIntent.getActivity(this, 43, settings,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                startActivityAndCollapse(pi);
            } else {
                startActivityAndCollapse(settings);
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(new Intent(this, FloatingMicService.class));
        else startService(new Intent(this, FloatingMicService.class));
        prefs.edit().putBoolean("floating_mic_on", true).apply();
        updateTile();
    }
}
