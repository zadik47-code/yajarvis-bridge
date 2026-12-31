package com.zadik47.jarviswidget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class JarvisWidgetProvider extends AppWidgetProvider {
    static final String PREFS_NAME = "jarvis_widget";
    static final String ACTION_REFRESH = "com.zadik47.jarviswidget.REFRESH";

    private static final int COLOR_IDLE = 0xFF5BCB7A;
    private static final int COLOR_ACTIVE = 0xFFF47A2E;
    private static final int COLOR_BAD = 0xFFE05A5A;
    private static final Pattern LOG_PATTERN =
            Pattern.compile("^\\d{4}/\\d{2}/\\d{2} (\\d{2}:\\d{2}:\\d{2})(?:\\.\\d+)? (.*)$");

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (ACTION_REFRESH.equals(action) || AppWidgetManager.ACTION_APPWIDGET_UPDATE.equals(action)) {
            final PendingResult result = goAsync();
            new Thread(() -> {
                try {
                    refreshNow(context);
                } catch (Throwable ignored) {
                } finally {
                    result.finish();
                }
            }).start();
            return;
        }
        super.onReceive(context, intent);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager,
                                          int appWidgetId, Bundle newOptions) {
        requestRefresh(context);
    }

    static void requestRefresh(Context context) {
        Intent intent = new Intent(context, JarvisWidgetProvider.class).setAction(ACTION_REFRESH);
        context.sendBroadcast(intent);
    }

    private static class Turn {
        long ts;
        String text = "";
        String answer = "";
    }

    private static class WidgetData {
        List<Turn> turns = new ArrayList<>();
        String logs = "—";
        String status = "Ждёт фразу";
        int statusColor = COLOR_IDLE;
        String updated = "";
    }

    private static void refreshNow(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String base = prefs.getString("base_url", "");
        String user = prefs.getString("basic_user", "jarvis");
        String pass = prefs.getString("basic_pass", "");
        String cookie = prefs.getString("cookie", "");

        if (base.isEmpty() || cookie.isEmpty()) {
            WidgetData data = new WidgetData();
            data.status = "Настройте вход";
            data.statusColor = COLOR_BAD;
            data.logs = "Откройте Jarvis Widget и войдите";
            updateAll(context, data, base);
            return;
        }

        try {
            String journalJson = JarvisApi.get(base, user, pass, cookie, "/api/journal");
            String logsJson = JarvisApi.get(base, user, pass, cookie, "/api/logs?src=jarvis&n=20");
            WidgetData data = parseJournal(journalJson);
            data.logs = parseLogs(logsJson);
            data.updated = "обновлено " + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
            saveSnapshot(prefs, data);
            updateAll(context, data, base);
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
            WidgetData data = loadSnapshot(prefs);
            if (data == null) {
                data = new WidgetData();
                data.status = "Ошибка";
                data.statusColor = COLOR_BAD;
                data.logs = "Ошибка: " + message;
            } else if (message.contains("401")) {
                data.status = "Сессия истекла";
                data.statusColor = COLOR_BAD;
            }
            data.updated = "нет связи";
            updateAll(context, data, base);
        }
    }

    private static WidgetData parseJournal(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        WidgetData data = new WidgetData();

        JSONArray items = root.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String route = stringValue(item, "route");
                String text = stringValue(item, "text");
                String answer = stringValue(item, "answer");
                if ("ложное срабатывание".equals(route) && text.isEmpty()) continue;
                if (text.isEmpty() && answer.isEmpty()) continue;
                Turn turn = new Turn();
                turn.ts = item.optLong("ts", i);
                turn.text = text;
                turn.answer = answer;
                data.turns.add(turn);
            }
        }
        Collections.sort(data.turns, (a, b) -> Long.compare(a.ts, b.ts));

        boolean mic = root.optBoolean("mic", true);
        boolean muted = root.optBoolean("muted", false);
        boolean talking = root.optBoolean("talking", false);
        boolean chat = root.optBoolean("chat", false);
        String phase = root.optString("phase", "");
        if (!mic) {
            data.status = "Нет звука с колонки";
            data.statusColor = COLOR_BAD;
        } else if (muted) {
            data.status = "Микрофон выключен";
            data.statusColor = COLOR_BAD;
        } else if (talking && chat) {
            data.status = "Режим общения";
            data.statusColor = COLOR_ACTIVE;
        } else if (talking) {
            data.status = "Идёт разговор";
            data.statusColor = COLOR_ACTIVE;
        } else if ("listening".equals(phase)) {
            data.status = "Слушает";
            data.statusColor = COLOR_ACTIVE;
        } else if ("thinking".equals(phase)) {
            data.status = "Думает";
            data.statusColor = COLOR_ACTIVE;
        } else if ("speaking".equals(phase)) {
            data.status = "Говорит";
            data.statusColor = COLOR_ACTIVE;
        }
        return data;
    }

    private static String parseLogs(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONArray lines = root.optJSONArray("lines");
        if (lines == null) return "—";
        int start = Math.max(0, lines.length() - 5);
        StringBuilder out = new StringBuilder();
        for (int i = start; i < lines.length(); i++) {
            String line = lines.optString(i, "");
            Matcher matcher = LOG_PATTERN.matcher(line);
            if (matcher.find()) line = matcher.group(1) + " " + matcher.group(2);
            if (line.length() > 120) line = line.substring(0, 120) + "…";
            if (out.length() > 0) out.append('\n');
            out.append(line);
        }
        return out.length() == 0 ? "—" : out.toString();
    }

    private static void saveSnapshot(SharedPreferences prefs, WidgetData data) {
        try {
            JSONObject snapshot = new JSONObject();
            snapshot.put("status", data.status);
            snapshot.put("status_color", data.statusColor);
            JSONArray turns = new JSONArray();
            int start = Math.max(0, data.turns.size() - 2);
            for (int i = start; i < data.turns.size(); i++) {
                Turn turn = data.turns.get(i);
                turns.put(new JSONObject()
                        .put("ts", turn.ts)
                        .put("text", turn.text)
                        .put("answer", turn.answer));
            }
            snapshot.put("turns", turns);
            prefs.edit()
                    .putString("last_snapshot", snapshot.toString())
                    .putString("last_logs", data.logs)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    private static WidgetData loadSnapshot(SharedPreferences prefs) {
        String raw = prefs.getString("last_snapshot", "");
        if (raw.isEmpty()) return null;
        try {
            JSONObject snapshot = new JSONObject(raw);
            WidgetData data = new WidgetData();
            data.status = snapshot.optString("status", data.status);
            data.statusColor = snapshot.optInt("status_color", data.statusColor);
            data.logs = prefs.getString("last_logs", "—");
            JSONArray turns = snapshot.optJSONArray("turns");
            if (turns != null) {
                for (int i = 0; i < turns.length(); i++) {
                    JSONObject item = turns.optJSONObject(i);
                    if (item == null) continue;
                    Turn turn = new Turn();
                    turn.ts = item.optLong("ts", i);
                    turn.text = stringValue(item, "text");
                    turn.answer = stringValue(item, "answer");
                    data.turns.add(turn);
                }
            }
            return data;
        } catch (Exception e) {
            return null;
        }
    }

    private static String stringValue(JSONObject item, String key) {
        if (item.isNull(key)) return "";
        return item.optString(key, "");
    }

    private static String shorten(String value, int max) {
        if (value == null) return "";
        String clean = value.replaceAll("\\s+", " ").trim();
        if (clean.length() <= max) return clean;
        return clean.substring(0, max - 1) + "…";
    }

    private static void setBubble(RemoteViews views, int viewId, String text) {
        if (text == null || text.isEmpty()) {
            views.setViewVisibility(viewId, View.GONE);
        } else {
            views.setViewVisibility(viewId, View.VISIBLE);
            views.setTextViewText(viewId, shorten(text, 190));
        }
    }

    private static void updateAll(Context context, WidgetData data, String baseUrl) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName component = new ComponentName(context, JarvisWidgetProvider.class);
        int[] ids = manager.getAppWidgetIds(component);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        for (int id : ids) {
            Bundle options = manager.getAppWidgetOptions(id);
            int minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
            boolean showTwo = minHeight >= 250 && data.turns.size() >= 2;
            int first = showTwo ? data.turns.size() - 2 : Math.max(0, data.turns.size() - 1);
            int second = showTwo ? data.turns.size() - 1 : -1;

            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_jarvis);
            views.setTextViewText(R.id.widget_status, data.status);
            views.setTextColor(R.id.widget_status, data.statusColor);
            views.setTextColor(R.id.widget_status_dot, data.statusColor);
            views.setTextViewText(R.id.widget_updated, data.updated);
            views.setTextViewText(R.id.widget_logs, data.logs);

            if (data.turns.isEmpty()) {
                views.setViewVisibility(R.id.widget_user_1, View.GONE);
                views.setViewVisibility(R.id.widget_assistant_1, View.GONE);
                views.setViewVisibility(R.id.widget_user_2, View.GONE);
                views.setViewVisibility(R.id.widget_assistant_2, View.GONE);
            } else {
                Turn older = data.turns.get(first);
                setBubble(views, R.id.widget_user_1, older.text);
                setBubble(views, R.id.widget_assistant_1, older.answer);
                if (showTwo) {
                    Turn newer = data.turns.get(second);
                    setBubble(views, R.id.widget_user_2, newer.text);
                    setBubble(views, R.id.widget_assistant_2, newer.answer);
                } else {
                    views.setViewVisibility(R.id.widget_user_2, View.GONE);
                    views.setViewVisibility(R.id.widget_assistant_2, View.GONE);
                }
            }

            Intent refresh = new Intent(context, JarvisWidgetProvider.class).setAction(ACTION_REFRESH);
            views.setOnClickPendingIntent(R.id.widget_refresh,
                    PendingIntent.getBroadcast(context, 1, refresh, flags));

            Intent open;
            if (baseUrl != null && !baseUrl.isEmpty()) {
                open = new Intent(Intent.ACTION_VIEW, Uri.parse(baseUrl + "/"));
            } else {
                open = new Intent(context, MainActivity.class);
            }
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            views.setOnClickPendingIntent(R.id.widget_open,
                    PendingIntent.getActivity(context, 2, open, flags));

            manager.updateAppWidget(id, views);
        }
    }
}
