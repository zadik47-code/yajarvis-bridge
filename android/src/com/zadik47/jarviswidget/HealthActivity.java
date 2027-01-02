package com.zadik47.jarviswidget;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.ReadRecordsRequestUsingFilters;
import android.health.connect.ReadRecordsResponse;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.WeightRecord;
import android.os.Build;
import android.os.Bundle;
import android.os.OutcomeReceiver;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Reads the latest weight from Health Connect and sends it to the station's health diary. */
public class HealthActivity extends Activity {
    private static final int REQ_HEALTH = 1301;
    private static final String READ_WEIGHT = "android.permission.health.READ_WEIGHT";

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView statusView;
    private TextView weightView;
    private Button addButton;
    private double latestWeight = -1;
    private String latestDate = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_health);
        UiInsets.apply(this, R.id.health_root);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, MODE_PRIVATE);
        statusView = findViewById(R.id.health_status);
        weightView = findViewById(R.id.health_weight);
        addButton = findViewById(R.id.health_add_button);

        findViewById(R.id.health_permission_button).setOnClickListener(v -> requestHealthPermission());
        findViewById(R.id.health_read_button).setOnClickListener(v -> readLatest());
        addButton.setOnClickListener(v -> addToDiary());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updatePermissionStatus();
    }

    private void updatePermissionStatus() {
        if (Build.VERSION.SDK_INT < 34) {
            statusView.setText("Health Connect доступен на Android 14 и новее.");
            return;
        }
        boolean granted = checkSelfPermission(READ_WEIGHT) == PackageManager.PERMISSION_GRANTED;
        statusView.setText(granted
                ? "Доступ к весу в Health Connect разрешён."
                : "Нужно разрешить доступ к весу в Health Connect.");
    }

    private void requestHealthPermission() {
        if (Build.VERSION.SDK_INT < 34) {
            statusView.setText("Health Connect доступен на Android 14 и новее.");
            return;
        }
        if (checkSelfPermission(READ_WEIGHT) == PackageManager.PERMISSION_GRANTED) {
            updatePermissionStatus();
            return;
        }
        requestPermissions(new String[]{READ_WEIGHT}, REQ_HEALTH);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        updatePermissionStatus();
    }

    private void readLatest() {
        if (Build.VERSION.SDK_INT < 34) {
            statusView.setText("Health Connect доступен на Android 14 и новее.");
            return;
        }
        if (checkSelfPermission(READ_WEIGHT) != PackageManager.PERMISSION_GRANTED) {
            requestHealthPermission();
            return;
        }
        statusView.setText("Читаю Health Connect…");
        try {
            HealthConnectManager manager = getSystemService(HealthConnectManager.class);
            if (manager == null) throw new Exception("сервис Health Connect недоступен");
            Instant end = Instant.now();
            Instant start = end.minus(60, ChronoUnit.DAYS);
            TimeInstantRangeFilter filter = new TimeInstantRangeFilter.Builder()
                    .setStartTime(start).setEndTime(end).build();
            ReadRecordsRequestUsingFilters<WeightRecord> request =
                    new ReadRecordsRequestUsingFilters.Builder<>(WeightRecord.class)
                            .setTimeRangeFilter(filter)
                            .setAscending(false)
                            .setPageSize(10)
                            .build();
            manager.readRecords(request, executor,
                    new OutcomeReceiver<ReadRecordsResponse<WeightRecord>, HealthConnectException>() {
                        @Override
                        public void onResult(ReadRecordsResponse<WeightRecord> response) {
                            List<WeightRecord> records = response.getRecords();
                            if (records == null || records.isEmpty()) {
                                runOnUiThread(() -> statusView.setText("В Health Connect нет записей веса за 60 дней."));
                                return;
                            }
                            WeightRecord record = records.get(0);
                            double weight = record.getWeight().getInGrams() / 1000.0;
                            Instant time = record.getTime();
                            LocalDate date = time.atZone(ZoneId.systemDefault()).toLocalDate();
                            String when = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                                    .withZone(ZoneId.systemDefault()).format(time);
                            runOnUiThread(() -> {
                                latestWeight = weight;
                                latestDate = date.toString();
                                weightView.setText(String.format(java.util.Locale.ROOT, "%.1f кг\n%s", weight, when));
                                statusView.setText("Вес прочитан. Можно записать в дневник.");
                                addButton.setEnabled(true);
                            });
                        }

                        @Override
                        public void onError(HealthConnectException error) {
                            runOnUiThread(() -> {
                                statusView.setText("Ошибка Health Connect: " + error.getMessage());
                                addButton.setEnabled(false);
                            });
                        }
                    });
        } catch (Exception e) {
            statusView.setText("Ошибка: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private void addToDiary() {
        if (latestWeight <= 0) return;
        String base = prefs.getString("base_url", "");
        String cookie = prefs.getString("cookie", "");
        if (base.isEmpty() || cookie.isEmpty()) {
            statusView.setText("Нет входа в панель Станции.");
            return;
        }
        addButton.setEnabled(false);
        statusView.setText("Отправляю в дневник…");
        final String command = "вес: " + String.format(java.util.Locale.ROOT, "%.1f", latestWeight)
                + ", дата: " + latestDate;
        executor.execute(() -> {
            try {
                String raw = JarvisApi.postWait(base, prefs.getString("basic_user", "jarvis"),
                        prefs.getString("basic_pass", ""), cookie, "/api/say",
                        new JSONObject().put("text", command).put("speak", true).put("wait", true));
                JSONObject obj = new JSONObject(raw);
                String reply = obj.optString("reply", obj.optString("answer", ""));
                runOnUiThread(() -> {
                    statusView.setText(reply.isEmpty() ? "Записано в дневник." : reply);
                    addButton.setEnabled(true);
                });
            } catch (Exception e) {
                final String err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    statusView.setText("Ошибка: " + err);
                    addButton.setEnabled(true);
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
