package com.zadik47.jarviswidget;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String DEFAULT_URL = "";

    private EditText urlInput;
    private EditText basicUserInput;
    private EditText basicPassInput;
    private EditText panelPassInput;
    private Button loginButton;
    private TextView statusText;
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
