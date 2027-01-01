package com.zadik47.jarviswidget;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/** Restarts the find-phone service after boot, or reminds that it is off. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        SharedPreferences prefs = context.getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.getBoolean("find_server_enabled", prefs.getBoolean("find_server_running", false))) {
            prefs.edit().putBoolean("find_server_enabled", true).apply();
            try {
                Intent service = new Intent(context, FindPhoneService.class);
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service);
                else context.startService(service);
                return;
            } catch (Exception ignored) {
            }
        }
        notifyDisabled(context);
    }

    private void notifyDisabled(Context context) {
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel("jarvis_find_boot",
                        "Jarvis Bridge: служба поиска", NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("Напоминание включить службу поиска телефона после перезагрузки");
                nm.createNotificationChannel(channel);
            }
            Intent open = new Intent(context, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(context, 46, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(context, "jarvis_find_boot")
                    : new Notification.Builder(context);
            builder.setSmallIcon(R.drawable.ic_tile)
                    .setContentTitle("Jarvis Bridge")
                    .setContentText("Служба поиска телефона выключена — нажми, чтобы включить")
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setPriority(Notification.PRIORITY_LOW);
            nm.notify(4104, builder.build());
        } catch (Exception ignored) {
        }
    }
}
