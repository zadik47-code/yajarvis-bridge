package com.zadik47.jarviswidget;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LiveActivity extends Activity {
    private static final int COLOR_IDLE = 0xFF5BCB7A;
    private static final int COLOR_ACTIVE = 0xFFF47A2E;
    private static final int COLOR_BAD = 0xFFE05A5A;

    private TextView orb;
    private TextView statusText;
    private TextView detailText;
    private TextView nowPlaying;
    private TextView volumeText;
    private TextView lastMsg;
    private TextView updatedText;

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poller = new Runnable() {
        @Override public void run() {
            fetchState();
            handler.postDelayed(this, 3000);
        }
    };

    private int currentVolume = -1;
    private String base = "";
    private String user = "jarvis";
    private String pass = "";
    private String cookie = "";

    private static class State {
        String status = "Ждёт фразу";
        String detail = "";
        String nowPlaying = "—";
        String lastMsg = "—";
        int color = COLOR_IDLE;
        int volume = -1;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.getString("cookie", "").isEmpty()) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        base = prefs.getString("base_url", "");
        user = prefs.getString("basic_user", "jarvis");
        pass = prefs.getString("basic_pass", "");
        cookie = prefs.getString("cookie", "");

        setContentView(R.layout.activity_live);
        UiInsets.apply(this, R.id.live_root);
        orb = findViewById(R.id.orb);
        statusText = findViewById(R.id.status_text);
        detailText = findViewById(R.id.detail_text);
        nowPlaying = findViewById(R.id.now_playing);
        volumeText = findViewById(R.id.volume_text);
        lastMsg = findViewById(R.id.last_msg);
        updatedText = findViewById(R.id.updated_text);

        findViewById(R.id.vol_down).setOnClickListener(v -> changeVolume(-10));
        findViewById(R.id.vol_up).setOnClickListener(v -> changeVolume(10));
        findViewById(R.id.music_prev).setOnClickListener(v -> music("prev"));
        findViewById(R.id.music_pause).setOnClickListener(v -> music("pause"));
        findViewById(R.id.music_next).setOnClickListener(v -> music("next"));
        findViewById(R.id.music_stop).setOnClickListener(v -> music("stop"));
        findViewById(R.id.talk_btn).setOnClickListener(v -> finish());
        findViewById(R.id.stop_btn).setOnClickListener(v -> action("/api/stop", new JSONObject(), "Стоп"));
        findViewById(R.id.refresh_btn).setOnClickListener(v -> fetchState());
        findViewById(R.id.settings_btn).setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs.getString("cookie", "").isEmpty()) return;
        base = prefs.getString("base_url", "");
        user = prefs.getString("basic_user", "jarvis");
        pass = prefs.getString("basic_pass", "");
        cookie = prefs.getString("cookie", "");
        fetchState();
        handler.postDelayed(poller, 3000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poller);
    }

    private void fetchState() {
        if (base.isEmpty() || cookie.isEmpty()) return;
        executor.execute(() -> {
            try {
                String journal = JarvisApi.get(base, user, pass, cookie, "/api/journal");
                String music = null;
                try {
                    music = JarvisApi.get(base, user, pass, cookie, "/api/music");
                } catch (Exception ignored) {
                }
                State state = parse(journal, music);
                runOnUiThread(() -> apply(state));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    statusText.setText("Нет связи");
                    orb.setTextColor(COLOR_BAD);
                    pulseOrb(900);
                    updatedText.setText("нет связи");
                });
            }
        });
    }

    private State parse(String journal, String music) {
        State state = new State();
        try {
            JSONObject j = new JSONObject(journal);
            boolean mic = j.optBoolean("mic", true);
            boolean muted = j.optBoolean("muted", false);
            boolean talking = j.optBoolean("talking", false);
            boolean chat = j.optBoolean("chat", false);
            String phase = j.optString("phase", "");
            state.volume = j.optInt("volume_pct", -1);

            if (!mic) {
                state.status = "Нет звука с колонки";
                state.detail = j.optString("mic_why", "");
                state.color = COLOR_BAD;
            } else if (muted) {
                state.status = "Микрофон выключен";
                state.color = COLOR_BAD;
            } else if (talking && chat) {
                state.status = "Режим общения";
                state.color = COLOR_ACTIVE;
            } else if (talking) {
                state.status = "Идёт разговор";
                state.color = COLOR_ACTIVE;
            } else if ("listening".equals(phase)) {
                state.status = "Слушает";
                state.color = COLOR_ACTIVE;
            } else if ("thinking".equals(phase)) {
                state.status = "Думает";
                state.color = COLOR_ACTIVE;
            } else if ("speaking".equals(phase)) {
                state.status = "Говорит";
                state.color = COLOR_ACTIVE;
            } else {
                state.status = "Ждёт фразу";
                state.color = COLOR_IDLE;
            }

            state.lastMsg = lastMessage(j);
        } catch (Exception ignored) {
        }
        state.nowPlaying = nowPlaying(music);
        return state;
    }

    private String lastMessage(JSONObject journal) {
        try {
            JSONArray items = journal.optJSONArray("items");
            if (items == null) return "—";
            List<long[]> sorted = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String text = stringValue(item, "text");
                String answer = stringValue(item, "answer");
                if ("ложное срабатывание".equals(stringValue(item, "route")) && text.isEmpty()) continue;
                if (text.isEmpty() && answer.isEmpty()) continue;
                sorted.add(new long[]{item.optLong("ts", i), i});
            }
            Collections.sort(sorted, (a, b) -> Long.compare(a[0], b[0]));
            if (sorted.isEmpty()) return "—";
            JSONObject item = items.optJSONObject((int) sorted.get(sorted.size() - 1)[1]);
            String text = shorten(stringValue(item, "text"), 120);
            String answer = shorten(stringValue(item, "answer"), 160);
            if (!text.isEmpty() && !answer.isEmpty()) return "Ты: " + text + "\nДжарвис: " + answer;
            if (!text.isEmpty()) return "Ты: " + text;
            if (!answer.isEmpty()) return "Джарвис: " + answer;
            return "—";
        } catch (Exception e) {
            return "—";
        }
    }

    private String nowPlaying(String music) {
        if (music == null) return "—";
        try {
            JSONObject m = new JSONObject(music);
            JSONObject track = m.optJSONObject("track");
            if (track == null) track = m.optJSONObject("cur");
            if (track == null) track = m;

            String title = firstNonEmpty(track.optString("Title", ""), track.optString("title", ""));
            String author = firstNonEmpty(
                    track.optString("Author", ""),
                    track.optString("author", ""),
                    track.optString("artist", ""),
                    track.optString("artists", ""));

            String value = author.isEmpty() ? title : author + " — " + title;
            if (value.trim().isEmpty()) return "—";

            boolean playing = m.optBoolean("playing", true);
            boolean paused = m.optBoolean("paused", false);
            if (!playing || paused) value += " · пауза";
            return value;
        } catch (Exception e) {
            return "—";
        }
    }

    private String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    private String stringValue(JSONObject item, String key) {
        if (item.isNull(key)) return "";
        return item.optString(key, "");
    }

    private String shorten(String value, int max) {
        if (value == null) return "";
        String clean = value.replaceAll("\\s+", " ").trim();
        if (clean.length() <= max) return clean;
        return clean.substring(0, max - 1) + "…";
    }

    private void apply(State state) {
        statusText.setText(state.status);
        detailText.setText(state.detail);
        nowPlaying.setText(state.nowPlaying);
        if (state.volume >= 0) currentVolume = state.volume;
        volumeText.setText(currentVolume >= 0 ? currentVolume + "%" : "—");
        lastMsg.setText(state.lastMsg);
        updatedText.setText("обновлено " + new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
        orb.setTextColor(state.color);
        pulseOrb(state.color == COLOR_IDLE ? 2200 : 800);
    }

    private ValueAnimator orbAnim;

    private void pulseOrb(int speed) {
        if (orbAnim != null) orbAnim.cancel();
        orb.setScaleX(1f);
        orb.setScaleY(1f);
        orbAnim = ValueAnimator.ofFloat(1f, 1.22f);
        orbAnim.setDuration(speed);
        orbAnim.setRepeatCount(ValueAnimator.INFINITE);
        orbAnim.setRepeatMode(ValueAnimator.REVERSE);
        orbAnim.addUpdateListener(a -> {
            float value = (Float) a.getAnimatedValue();
            orb.setScaleX(value);
            orb.setScaleY(value);
        });
        orbAnim.start();
    }

    private void changeVolume(int delta) {
        if (currentVolume < 0) currentVolume = 40;
        int next = currentVolume + delta;
        next = Math.max(10, Math.min(100, (next / 10) * 10));
        final int value = next;
        executor.execute(() -> {
            try {
                JarvisApi.post(base, user, pass, cookie, "/api/speaker/volume",
                        new JSONObject().put("percent", value));
                currentVolume = value;
                runOnUiThread(() -> {
                    volumeText.setText(value + "%");
                    fetchState();
                });
            } catch (Exception e) {
                toastError(e);
            }
        });
    }

    private void music(String op) {
        try {
            action("/api/music", new JSONObject().put("action", op), null);
        } catch (Exception e) {
            toastError(e);
        }
    }

    private void action(String path, JSONObject body, String okMessage) {
        executor.execute(() -> {
            try {
                JarvisApi.post(base, user, pass, cookie, path, body);
                runOnUiThread(() -> {
                    if (okMessage != null) Toast.makeText(this, okMessage, Toast.LENGTH_SHORT).show();
                    fetchState();
                });
            } catch (Exception e) {
                toastError(e);
            }
        });
    }

    private void toastError(Exception e) {
        String message = e.getMessage();
        if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
        final String text = message;
        runOnUiThread(() -> Toast.makeText(this, "Ошибка: " + text, Toast.LENGTH_SHORT).show());
    }

    @Override
    protected void onDestroy() {
        if (orbAnim != null) orbAnim.cancel();
        executor.shutdownNow();
        super.onDestroy();
    }
}
