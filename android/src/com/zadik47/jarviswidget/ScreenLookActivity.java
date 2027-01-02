package com.zadik47.jarviswidget;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.ContentResolver;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** "What is on my screen?" using AccessibilityService screenshot/text and Gemini. */
public class ScreenLookActivity extends Activity {
    private static final String API_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent";

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView statusView;
    private TextView resultView;
    private EditText questionInput;
    private EditText clickInput;
    private CheckBox speakStation;
    private ProgressBar progress;
    private Button askButton;
    private Bitmap lastScreenshot;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_screen);
        UiInsets.apply(this, R.id.screen_root);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, MODE_PRIVATE);
        statusView = findViewById(R.id.screen_status);
        resultView = findViewById(R.id.screen_result);
        questionInput = findViewById(R.id.screen_question);
        clickInput = findViewById(R.id.screen_click_text);
        speakStation = findViewById(R.id.screen_speak_station);
        progress = findViewById(R.id.screen_progress);
        askButton = findViewById(R.id.screen_ask_button);

        findViewById(R.id.screen_access_button).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        askButton.setOnClickListener(v -> askScreen());
        findViewById(R.id.screen_click_button).setOnClickListener(v -> clickOnScreen());
        findViewById(R.id.screen_copy_button).setOnClickListener(v -> copyResult());
        findViewById(R.id.screen_share_button).setOnClickListener(v -> shareResult());
        findViewById(R.id.screen_key_button).setOnClickListener(v -> showKeyDialog());
    }

    @Override
    protected void onResume() {
        super.onResume();
        statusView.setText(JarvisA11yService.getInstance() != null
                ? "Доступ к экрану включён."
                : "Нужно включить доступ: нажми «Включить доступ к экрану» и выбери Jarvis: экран." + "\n" +
                  (prefs.getString("gemini_api_key", "").isEmpty() ? " Gemini-ключ пока не задан." : ""));
    }

    private void askScreen() {
        final JarvisA11yService service = JarvisA11yService.getInstance();
        if (service == null) {
            Toast.makeText(this, "Сначала включи доступ к экрану", Toast.LENGTH_SHORT).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        String key = prefs.getString("gemini_api_key", "").trim();
        if (key.isEmpty()) { showKeyDialog(); return; }
        final String screenText = service.readScreenText();
        setBusy(true, "Смотрю экран…");
        service.captureScreen(bitmap -> {
            if (bitmap == null && screenText.isEmpty()) {
                runOnUiThread(() -> { statusView.setText("Не удалось прочитать экран."); setBusy(false, null); });
                return;
            }
            executor.execute(() -> {
                try {
                    String question = questionInput.getText().toString().trim();
                    if (question.isEmpty()) question = "Что на экране и что тут можно сделать?";
                    String prompt = "Ты помогаешь пользователю Android. Ниже текст с его экрана.\n" + screenText
                            + "\n\nВопрос пользователя: " + question
                            + "\nОтветь по-русски кратко. Если нужно действие, скажи, какую кнопку нажать. Не выдумывай того, чего нет на экране.";
                    String answer = askGemini(key, bitmap, prompt);
                    runOnUiThread(() -> {
                        if (lastScreenshot != null) lastScreenshot.recycle();
                        lastScreenshot = bitmap;
                        resultView.setText(answer);
                        statusView.setText("Готово.");
                        setBusy(false, null);
                        speakOnStation(answer);
                    });
                } catch (Exception e) {
                    if (bitmap != null) {
                        try { bitmap.recycle(); } catch (Exception ignored) {}
                    }
                    final String err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    runOnUiThread(() -> { statusView.setText("Ошибка: " + err); setBusy(false, null); });
                }
            });
        });
    }

    private void clickOnScreen() {
        JarvisA11yService service = JarvisA11yService.getInstance();
        if (service == null) {
            Toast.makeText(this, "Доступ к экрану не включён", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = clickInput.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, "Введи текст кнопки", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean ok = service.clickByText(text);
        statusView.setText(ok ? "Нажал: " + text : "Не нашёл кнопку: " + text);
        if (ok) clickInput.setText("");
    }

    private String askGemini(String key, Bitmap bitmap, String prompt) throws Exception {
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", prompt));
        if (bitmap != null) {
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, png);
            parts.put(new JSONObject().put("inline_data", new JSONObject()
                    .put("mime_type", "image/jpeg")
                    .put("data", android.util.Base64.encodeToString(png.toByteArray(), android.util.Base64.NO_WRAP))));
        }
        JSONObject payload = new JSONObject().put("contents", new JSONArray()
                .put(new JSONObject().put("parts", parts)));
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(API_URL).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(120000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("x-goog-api-key", key);
        conn.setFixedLengthStreamingMode(body.length);
        try (OutputStream out = conn.getOutputStream()) { out.write(body); }
        int code = conn.getResponseCode();
        InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        if (stream != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = stream.read(buf)) != -1) response.write(buf, 0, n);
            stream.close();
        }
        String raw = new String(response.toByteArray(), StandardCharsets.UTF_8);
        conn.disconnect();
        JSONObject root;
        try {
            root = new JSONObject(raw);
        } catch (Exception e) {
            throw new Exception("Gemini вернул не JSON (HTTP " + code + ")");
        }
        if (code != 200) {
            JSONObject error = root.optJSONObject("error");
            throw new Exception(error == null ? ("HTTP " + code) : error.optString("message", "HTTP " + code));
        }
        StringBuilder answer = new StringBuilder();
        JSONArray candidates = root.optJSONArray("candidates");
        if (candidates != null) {
            for (int i = 0; i < candidates.length(); i++) {
                JSONObject content = candidates.optJSONObject(i).optJSONObject("content");
                if (content == null) continue;
                JSONArray resultParts = content.optJSONArray("parts");
                if (resultParts == null) continue;
                for (int j = 0; j < resultParts.length(); j++) {
                    String text = resultParts.optJSONObject(j).optString("text", "");
                    if (!text.isEmpty()) answer.append(text).append("\n");
                }
            }
        }
        String text = answer.toString().trim();
        if (text.isEmpty()) throw new Exception("Gemini не вернул ответ");
        return text;
    }

    private void speakOnStation(String answer) {
        if (!speakStation.isChecked()) return;
        String text = answer.trim();
        if (text.isEmpty()) return;
        if (text.length() > 12000) text = text.substring(0, 12000);
        final String speech = text;
        executor.execute(() -> {
            try {
                String base = prefs.getString("base_url", "");
                String cookie = prefs.getString("cookie", "");
                if (base.isEmpty() || cookie.isEmpty()) return;
                JarvisApi.post(base, prefs.getString("basic_user", "jarvis"),
                        prefs.getString("basic_pass", ""), cookie, "/api/say",
                        new JSONObject().put("text", "произнеси: " + speech).put("speak", true));
            } catch (Exception ignored) {
            }
        });
    }

    private void copyResult() {
        String text = resultView.getText().toString().trim();
        if (text.isEmpty()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Jarvis", text));
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show();
    }

    private void shareResult() {
        String text = resultView.getText().toString().trim();
        if (text.isEmpty()) return;
        if (lastScreenshot != null) {
            try {
                Uri uri = saveScreenshot(lastScreenshot);
                Intent intent = new Intent(Intent.ACTION_SEND).setType("image/jpeg");
                intent.putExtra(Intent.EXTRA_STREAM, uri);
                intent.putExtra(Intent.EXTRA_TEXT, text);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(intent, "Отправить скриншот"));
                return;
            } catch (Exception ignored) {
            }
        }
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Отправить ответ"));
    }

    private Uri saveScreenshot(Bitmap bitmap) throws Exception {
        String name = "jarvis-screen-" + System.currentTimeMillis() + ".jpg";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DSH-Go");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("не удалось создать файл");
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new Exception("не удалось открыть файл");
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out);
            }
            return uri;
        }
        String saved = MediaStore.Images.Media.insertImage(getContentResolver(), bitmap, name, "Jarvis screen");
        if (saved == null) throw new Exception("не удалось сохранить");
        return Uri.parse(saved);
    }

    private void showKeyDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("AIza…");
        input.setText(prefs.getString("gemini_api_key", ""));
        new AlertDialog.Builder(this)
                .setTitle("Gemini API-ключ")
                .setMessage("Ключ хранится только на телефоне. Взять можно в Google AI Studio → Get API key.")
                .setView(input)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String key = input.getText().toString().trim();
                    prefs.edit().putString("gemini_api_key", key).apply();
                    statusView.setText(key.isEmpty() ? "Ключ не задан." : "Ключ сохранён.");
                })
                .setNeutralButton("Открыть AI Studio", (dialog, which) ->
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void setBusy(boolean busy, String status) {
        askButton.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (status != null) statusView.setText(status);
    }

    @Override
    protected void onDestroy() {
        if (lastScreenshot != null) {
            try { lastScreenshot.recycle(); } catch (Exception ignored) {}
            lastScreenshot = null;
        }
        executor.shutdownNow();
        super.onDestroy();
    }
}
