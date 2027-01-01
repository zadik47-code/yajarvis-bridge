package com.zadik47.jarviswidget;

import android.Manifest;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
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
    private TextView statusText;
    private TextView backgroundInfo;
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
            prefs.edit().putBoolean("find_server_running", false).apply();
        } else {
            FindPhoneService.ensureToken(prefs);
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
        sb.append("IP телефона: ").append(ip.isEmpty() ? "не найден — телефон не в Wi-Fi" : ip).append('\n');
        if (!token.isEmpty()) sb.append("Токен поиска: ").append(token).append('\n');
        sb.append("Чтобы станция нашла телефон, включи службу поиска, установи плагин find-phone и укажи в нём IP и токен.");
        backgroundInfo.setText(sb.toString());
        floatingButton.setText(floating ? "Выключить плавающий микрофон" : "Плавающий микрофон");
        findButton.setText(find ? "Выключить службу поиска телефона" : "Включить службу поиска телефона");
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
