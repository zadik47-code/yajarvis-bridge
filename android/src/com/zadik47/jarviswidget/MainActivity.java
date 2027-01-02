package com.zadik47.jarviswidget;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.io.OutputStream;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String DEFAULT_URL = "";

    private EditText urlInput;
    private EditText basicUserInput;
    private EditText basicPassInput;
    private EditText panelPassInput;
    private Button loginButton;
    private Button floatingButton;
    private Button findButton;
    private Button diagnosticsButton;
    private Button dictionaryButton;
    private Button cameraButton;
    private Button contactsButton;
    private Button overlayButton;
    private Button backupButton;
    private Button pinStatusButton;
    private Button writeNfcButton;
    private Button documentButton;
    private Button visionButton;
    private Button foodButton;
    private Button screenButton;
    private Button healthButton;
    private TextView statusText;
    private TextView backgroundInfo;
    private TextView diagnosticsInfo;
    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        UiInsets.apply(this, R.id.main_root);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);

        urlInput = findViewById(R.id.url_input);
        basicUserInput = findViewById(R.id.basic_user_input);
        basicPassInput = findViewById(R.id.basic_pass_input);
        panelPassInput = findViewById(R.id.panel_pass_input);
        loginButton = findViewById(R.id.login_button);
        statusText = findViewById(R.id.status_text);
        Button pinButton = findViewById(R.id.pin_button);
        floatingButton = findViewById(R.id.floating_button);
        findButton = findViewById(R.id.find_button);
        backgroundInfo = findViewById(R.id.background_info);
        diagnosticsButton = findViewById(R.id.diagnostics_button);
        dictionaryButton = findViewById(R.id.dictionary_button);
        cameraButton = findViewById(R.id.camera_button);
        contactsButton = findViewById(R.id.contacts_button);
        overlayButton = findViewById(R.id.overlay_button);
        backupButton = findViewById(R.id.backup_button);
        pinStatusButton = findViewById(R.id.pin_status_button);
        writeNfcButton = findViewById(R.id.write_nfc_button);
        documentButton = findViewById(R.id.document_button);
        visionButton = findViewById(R.id.vision_button);
        foodButton = findViewById(R.id.food_button);
        screenButton = findViewById(R.id.screen_button);
        healthButton = findViewById(R.id.health_button);
        diagnosticsInfo = findViewById(R.id.diagnostics_info);

        urlInput.setText(prefs.getString("base_url", DEFAULT_URL));
        basicUserInput.setText(prefs.getString("basic_user", "jarvis"));
        basicPassInput.setText(prefs.getString("basic_pass", ""));
        if (prefs.getString("cookie", "").isEmpty()) {
            statusText.setText("Введите адрес панели и пароль YaJarvis. Для Tuna также нужен Basic Auth.");
        } else {
            statusText.setText("Подключение сохранено. Если сессия истекла — введите пароль панели снова.");
        }

        loginButton.setOnClickListener(v -> login());
        pinButton.setOnClickListener(v -> pinWidget());
        floatingButton.setOnClickListener(v -> toggleFloatingMic());
        findButton.setOnClickListener(v -> toggleFindPhone());
        diagnosticsButton.setOnClickListener(v -> runDiagnostics());
        dictionaryButton.setOnClickListener(v -> showDictionaryDialog());
        cameraButton.setOnClickListener(v -> requestCamera());
        contactsButton.setOnClickListener(v -> requestContacts());
        overlayButton.setOnClickListener(v -> requestOverlay());
        backupButton.setOnClickListener(v -> downloadBackup());
        pinStatusButton.setOnClickListener(v -> pinStatusWidget());
        writeNfcButton.setOnClickListener(v -> startActivity(new Intent(this, NfcWriteActivity.class)));
        documentButton.setOnClickListener(v -> startActivity(new Intent(this, DocumentActivity.class)));
        visionButton.setOnClickListener(v -> startActivity(new Intent(this, VisionAskActivity.class)));
        foodButton.setOnClickListener(v -> startActivity(new Intent(this, FoodActivity.class)));
        screenButton.setOnClickListener(v -> startActivity(new Intent(this, ScreenLookActivity.class)));
        healthButton.setOnClickListener(v -> startActivity(new Intent(this, HealthActivity.class)));
        updateBackgroundInfo();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (prefs != null) updateBackgroundInfo();
    }

    private void toggleFloatingMic() {
        boolean on = prefs.getBoolean("floating_mic_on", false);
        if (on) {
            stopService(new Intent(this, FloatingMicService.class));
            prefs.edit().putBoolean("floating_mic_on", false).apply();
        } else {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Разреши «Поверх других приложений» для Jarvis Widget", Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                return;
            }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 51);
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(new Intent(this, FloatingMicService.class));
            else startService(new Intent(this, FloatingMicService.class));
        }
        updateBackgroundInfo();
    }

    private void toggleFindPhone() {
        boolean on = prefs.getBoolean("find_server_running", false);
        if (on) {
            stopService(new Intent(this, FindPhoneService.class));
            prefs.edit().putBoolean("find_server_running", false).putBoolean("find_server_enabled", false).apply();
        } else {
            FindPhoneService.ensureToken(prefs);
            prefs.edit().putBoolean("find_server_enabled", true).apply();
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 52);
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(new Intent(this, FindPhoneService.class));
            else startService(new Intent(this, FindPhoneService.class));
        }
        updateBackgroundInfo();
    }

    private void updateBackgroundInfo() {
        if (backgroundInfo == null || prefs == null) return;
        boolean floating = prefs.getBoolean("floating_mic_on", false);
        boolean find = prefs.getBoolean("find_server_running", false);
        String ip = localIp();
        String token = prefs.getString("find_token", "");
        StringBuilder sb = new StringBuilder();
        sb.append("Плавающий микрофон: ").append(floating ? "включён" : "выключен").append('\n');
        sb.append("Служба поиска: ").append(find ? "включена" : "выключена").append('\n');
        sb.append("Автозапуск после перезагрузки: ").append(prefs.getBoolean("find_server_enabled", false) ? "включён" : "выключен").append('\n');
        sb.append("Поверх других окон: ").append(Settings.canDrawOverlays(this) ? "разрешено" : "не разрешено").append('\n');
        sb.append("IP телефона: ").append(ip.isEmpty() ? "не найден — телефон не в Wi-Fi" : ip).append('\n');
        if (!token.isEmpty()) sb.append("Токен поиска: ").append(token).append('\n');
        sb.append("Чтобы станция нашла телефон, включи службу поиска, установи плагин find-phone и укажи в нём IP и токен.");
        backgroundInfo.setText(sb.toString());
        floatingButton.setText(floating ? "Выключить плавающий микрофон" : "Плавающий микрофон");
        findButton.setText(find ? "Выключить службу поиска телефона" : "Включить службу поиска телефона");
    }

    private void downloadBackup() {
        if (prefs.getString("cookie", "").isEmpty()) {
            Toast.makeText(this, "Сначала войди в панель", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, "Готовлю безопасный бэкап…", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                String base = prefs.getString("base_url", "");
                String user = prefs.getString("basic_user", "jarvis");
                String pass = prefs.getString("basic_pass", "");
                String cookie = prefs.getString("cookie", "");
                // Never put API keys/tokens into this backup.
                JarvisApi.put(base, user, pass, cookie, "/api/settings",
                        new org.json.JSONObject().put("backup_include_sensitive", false));
                byte[] data = JarvisApi.getBytes(base, user, pass, cookie, "/api/backup");
                String name = "yajarvis-backup-" + new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()) + ".zip";
                String where;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    values.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
                    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/DSH-Go");
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) throw new Exception("Не удалось создать файл");
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new Exception("Не удалось открыть файл");
                        out.write(data);
                    }
                    where = "Загрузки/DSH-Go/" + name;
                } else {
                    java.io.File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                    if (dir == null) dir = getCacheDir();
                    java.io.File file = new java.io.File(dir, name);
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) { out.write(data); }
                    where = file.getAbsolutePath();
                }
                final String saved = where;
                runOnUiThread(() -> Toast.makeText(this, "Бэкап сохранён: " + saved, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                final String err = e.getMessage();
                runOnUiThread(() -> Toast.makeText(this, "Ошибка бэкапа: " + err, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void requestOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else {
            Toast.makeText(this, "Разрешение «Поверх других окон» уже есть.", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestContacts() {
        if (Build.VERSION.SDK_INT >= 23
                && (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE}, 54);
        } else {
            Toast.makeText(this, "Доступ к контактам и звонкам уже есть.", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestCamera() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 53);
        } else {
            Toast.makeText(this, "Разрешение на камеру уже есть.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showDictionaryDialog() {
        final EditText hot = new EditText(this);
        hot.setText(prefs.getString(SpeechDictionary.HOTWORDS, ""));
        hot.setHint("я джарвис=Я Джарвис");
        hot.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        hot.setMinLines(4);
        hot.setPadding(dp(12), dp(12), dp(12), dp(12));
        final EditText pron = new EditText(this);
        pron.setText(prefs.getString(SpeechDictionary.PRONUNCIATIONS, ""));
        pron.setHint("Джарвис=Джарвис");
        pron.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        pron.setMinLines(4);
        pron.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));
        TextView hotLabel = new TextView(this);
        hotLabel.setText("Hotwords для распознавания (что=на что)");
        box.addView(hotLabel);
        box.addView(hot);
        TextView pronLabel = new TextView(this);
        pronLabel.setText("Произношение для озвучки (что=на что)");
        box.addView(pronLabel);
        box.addView(pron);
        new AlertDialog.Builder(this)
                .setTitle("Словарь и произношения")
                .setMessage("Одна замена в строке: что=на что. Строки с # игнорируются.")
                .setView(box)
                .setPositiveButton("Сохранить", (d, w) -> {
                    prefs.edit()
                            .putString(SpeechDictionary.HOTWORDS, hot.getText().toString())
                            .putString(SpeechDictionary.PRONUNCIATIONS, pron.getText().toString())
                            .apply();
                    Toast.makeText(this, "Словарь сохранён", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private int dp(int value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }

    private void runDiagnostics() {
        diagnosticsInfo.setText("Проверяю…");
        final String base = prefs.getString("base_url", "");
        final String cookie = prefs.getString("cookie", "");
        final String user = prefs.getString("basic_user", "jarvis");
        final String pass = prefs.getString("basic_pass", "");
        final String yandexKey = prefs.getString("yandex_api_key", "");
        final String elevenKey = prefs.getString("eleven_api_key", "");
        final boolean findRunning = prefs.getBoolean("find_server_running", false);
        executor.execute(() -> {
            StringBuilder sb = new StringBuilder();
            try {
                sb.append("Версия: ")
                        .append(getPackageManager().getPackageInfo(getPackageName(), 0).versionName)
                        .append('\n');
            } catch (Exception ignored) {
            }
            if (base.isEmpty() || cookie.isEmpty()) {
                sb.append("Панель: не настроена\n");
            } else {
                try {
                    JarvisApi.get(base, user, pass, cookie, "/api/journal");
                    sb.append("Панель: OK\n");
                } catch (Exception e) {
                    sb.append("Панель: ").append(message(e)).append('\n');
                }
            }
            sb.append("Служба поиска: ").append(findRunning ? "включена" : "выключена").append('\n');
            if (yandexKey.isEmpty()) {
                sb.append("Yandex SpeechKit: ключ не задан\n");
            } else {
                try {
                    byte[] audio = YandexApi.synthesize(yandexKey,
                            prefs.getString("yandex_voice", "alena"), "Проверка связи.");
                    sb.append(audio != null && audio.length > 0 ? "Yandex SpeechKit: OK\n" : "Yandex: пустой ответ\n");
                } catch (Exception e) {
                    sb.append("Yandex SpeechKit: ").append(message(e)).append('\n');
                }
            }
            if (elevenKey.isEmpty()) {
                sb.append("ElevenLabs: ключ не задан\n");
            } else {
                try {
                    List<ElevenApi.Voice> voices = ElevenApi.fetchVoices(elevenKey);
                    sb.append("ElevenLabs: OK, голосов ").append(voices == null ? 0 : voices.size()).append('\n');
                } catch (Exception e) {
                    sb.append("ElevenLabs: ").append(message(e)).append('\n');
                }
            }
            String result = sb.toString().trim();
            runOnUiThread(() -> diagnosticsInfo.setText(result));
        });
    }

    private String message(Exception e) {
        String m = e.getMessage();
        return (m == null || m.isEmpty()) ? e.getClass().getSimpleName() : m;
    }

    private String localIp() {
        String other = "";
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (ni.isLoopback() || !ni.isUp()) continue;
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase();
                if (name.startsWith("tun") || name.startsWith("rmnet") || name.startsWith("ccmni")) continue;
                for (InetAddress address : Collections.list(ni.getInetAddresses())) {
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                        if (name.startsWith("wlan") || name.startsWith("swlan") || name.startsWith("eth") || name.startsWith("ap")) {
                            return address.getHostAddress();
                        }
                        if (other.isEmpty()) other = address.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return other;
    }

    private void login() {
        final String base = urlInput.getText().toString().trim().replaceAll("/+$", "");
        final String basicUser = basicUserInput.getText().toString().trim();
        final String basicPass = basicPassInput.getText().toString();
        final String panelPass = panelPassInput.getText().toString();

        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            statusText.setText("Адрес должен начинаться с http:// или https://");
            return;
        }
        if (panelPass.isEmpty()) {
            statusText.setText("Введите пароль панели YaJarvis.");
            return;
        }

        loginButton.setEnabled(false);
        statusText.setText("Проверяю вход…");
        executor.execute(() -> {
            try {
                String cookie = JarvisApi.login(base, basicUser, basicPass, panelPass);
                JarvisApi.get(base, basicUser, basicPass, cookie, "/api/journal");
                prefs.edit()
                        .putString("base_url", base)
                        .putString("basic_user", basicUser)
                        .putString("basic_pass", basicPass)
                        .putString("cookie", cookie)
                        .remove("last_journal")
                        .remove("last_logs_json")
                        .apply();
                runOnUiThread(() -> {
                    panelPassInput.setText("");
                    statusText.setText("Готово. Теперь нажмите «Добавить виджет на главный экран» и выберите Jarvis Widget.");
                    loginButton.setEnabled(true);
                    JarvisWidgetProvider.requestRefresh(MainActivity.this);
                });
            } catch (Exception e) {
                String message = e.getMessage();
                if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
                final String error = message;
                runOnUiThread(() -> {
                    statusText.setText("Ошибка: " + error);
                    loginButton.setEnabled(true);
                });
            }
        });
    }

    private void pinStatusWidget() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        ComponentName provider = new ComponentName(this, StatusWidgetProvider.class);
        boolean requested = manager.requestPinAppWidget(provider, null, null);
        Toast.makeText(this, requested
                ? "Если окно добавления не появилось: удерживай главный экран → Виджеты → Jarvis · Статус"
                : "Лаунчер не поддерживает добавление. Удерживай главный экран → Виджеты → Jarvis · Статус",
                Toast.LENGTH_LONG).show();
    }

    private void pinWidget() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        ComponentName provider = new ComponentName(this, JarvisWidgetProvider.class);
        boolean requested = manager.requestPinAppWidget(provider, null, null);
        if (!requested) {
            Toast.makeText(this, "Лаунчер не поддерживает добавление виджета. Добавьте его вручную.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
