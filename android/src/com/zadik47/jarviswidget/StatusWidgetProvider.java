package com.zadik47.jarviswidget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Home-screen widget with phone battery, connection, VPN, service and free space. */
public class StatusWidgetProvider extends AppWidgetProvider {
    static final String ACTION_REFRESH = "com.zadik47.jarviswidget.STATUS_REFRESH";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        updateAll(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && ACTION_REFRESH.equals(intent.getAction())) {
            updateAll(context);
        } else {
            super.onReceive(context, intent);
        }
    }

    static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName component = new ComponentName(context, StatusWidgetProvider.class);
        int[] ids = manager.getAppWidgetIds(component);
        String status = PhoneActions.phoneStatus(context);
        for (int id : ids) {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_status);
            views.setTextViewText(R.id.widget_status_text, status);

            Intent refresh = new Intent(context, StatusWidgetProvider.class).setAction(ACTION_REFRESH);
            PendingIntent refreshPi = PendingIntent.getBroadcast(context, 501, refresh,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(R.id.widget_status_refresh, refreshPi);

            Intent open = new Intent(context, MainActivity.class);
            PendingIntent openPi = PendingIntent.getActivity(context, 502, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            views.setOnClickPendingIntent(R.id.widget_status_text, openPi);
            manager.updateAppWidget(id, views);
        }
    }
}
