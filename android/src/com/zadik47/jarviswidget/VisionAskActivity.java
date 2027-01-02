package com.zadik47.jarviswidget;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.speech.RecognizerIntent;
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
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Camera/photo question answering: "Jarvis, look at this and..." */
public class VisionAskActivity extends Activity {
    public static final String EXTRA_OPEN_CAMERA = "open_camera";
    private static final int REQ_PICK = 901;
    private static final int REQ_CAMERA = 902;
    private static final int REQ_SPEECH = 903;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final String API_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent";

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView fileView;
    private TextView statusView;
    private TextView resultView;
    private EditText questionInput;
    private CheckBox speakStation;
    private ProgressBar progress;
    private Button askButton;

    private String selectedName = "";
    private String selectedMime = "";
    private byte[] selectedBytes;
    private Uri cameraUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vision_ask);
        UiInsets.apply(this, R.id.vision_root);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, MODE_PRIVATE);
        fileView = findViewById(R.id.vision_file_name);
        statusView = findViewById(R.id.vision_status);
        resultView = findViewById(R.id.vision_result);
        questionInput = findViewById(R.id.vision_question);
        speakStation = findViewById(R.id.vision_speak_station);
        progress = findViewById(R.id.vision_progress);
        askButton = findViewById(R.id.vision_ask_button);

        findViewById(R.id.vision_camera_button).setOnClickListener(v -> takePhoto());
        findViewById(R.id.vision_choose_button).setOnClickListener(v -> choosePhoto());
        findViewById(R.id.vision_voice_button).setOnClickListener(v -> askByVoice());
        askButton.setOnClickListener(v -> askVision());
        findViewById(R.id.vision_copy_button).setOnClickListener(v -> copyResult());
        findViewById(R.id.vision_share_button).setOnClickListener(v -> shareResult());
        findViewById(R.id.vision_key_button).setOnClickListener(v -> showKeyDialog());
        statusView.setText(prefs.getString("gemini_api_key", "").isEmpty()
                ? "Сначала задай Gemini API-ключ кнопкой «Ключ»."
                : "Сделай фото, задай вопрос и нажми «Спросить».");
        if (getIntent().getBooleanExtra(EXTRA_OPEN_CAMERA, false)) {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::takePhoto, 500);
        }
    }

    private void choosePhoto() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, REQ_PICK);
    }

    private void takePhoto() {
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Съёмка с камеры доступна на Android 10 и новее", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, "jarvis-look-" + System.currentTimeMillis() + ".jpg");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DSH-Go");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("не удалось создать файл");
            cameraUri = uri;
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(intent, REQ_CAMERA);
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
            Toast.makeText(this, "Камера недоступна: " + message, Toast.LENGTH_LONG).show();
        }
    }

    private void askByVoice() {
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Что спросить у Джарвиса?");
            startActivityForResult(intent, REQ_SPEECH);
        } catch (Exception e) {
            Toast.makeText(this, "Распознавание речи недоступно", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SPEECH) {
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (results != null && !results.isEmpty()) {
                    questionInput.setText(results.get(0));
                    askVision();
                }
            }
            return;
        }
        if (resultCode != RESULT_OK) return;
        try {
            if (requestCode == REQ_PICK) {
                if (data == null || data.getData() == null) return;
                loadImage(data.getData());
            } else if (requestCode == REQ_CAMERA) {
                if (cameraUri != null) loadImage(cameraUri);
            }
        } catch (Exception e) {
            statusView.setText("Ошибка файла: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private void loadImage(Uri uri) throws Exception {
        ContentResolver resolver = getContentResolver();
        String name = "фото";
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String value = cursor.getString(index);
                    if (value != null && !value.trim().isEmpty()) name = value;
                }
            }
        }
        String mime = resolver.getType(uri);
        if (mime == null || mime.isEmpty() || !mime.startsWith("image/")) {
            String lower = name.toLowerCase();
            if (lower.endsWith(".png")) mime = "image/png";
            else if (lower.endsWith(".webp")) mime = "image/webp";
            else mime = "image/jpeg";
        }
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new Exception("не удалось открыть файл");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0, count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_BYTES) throw new Exception("файл больше 4 МБ");
                out.write(buffer, 0, count);
            }
            selectedBytes = out.toByteArray();
            selectedName = name;
            selectedMime = mime;
            fileView.setText(name + " · " + selectedBytes.length / 1024 + " КБ");
            resultView.setText("");
            statusView.setText("Фото выбрано.");
        }
    }

    private void askVision() {
        if (selectedBytes == null) {
            Toast.makeText(this, "Сначала сфотографируй или выбери фото", Toast.LENGTH_SHORT).show();
            return;
        }
        final String key = prefs.getString("gemini_api_key", "").trim();
        if (key.isEmpty()) {
            showKeyDialog();
            return;
        }
        final String question = questionInput.getText().toString().trim();
        final String prompt = question.isEmpty()
                ? "Опиши, что изображено на фото, и выдели самое важное. Ответь по-русски кратко."
                : "Ответь на вопрос пользователя по изображению. Вопрос: " + question + "\nОтветь по-русски, по делу; если на фото есть текст — можешь его процитировать.";
        setBusy(true, "Джарвис смотрит…");
        executor.execute(() -> {
            try {
                String answer = askGemini(key, prompt);
                runOnUiThread(() -> {
                    resultView.setText(answer);
                    statusView.setText("Готово.");
                    setBusy(false, null);
                    speakOnStation(answer);
                });
            } catch (Exception e) {
                final String err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    statusView.setText("Ошибка: " + err);
                    setBusy(false, null);
                });
            }
        });
    }

    private String askGemini(String key, String prompt) throws Exception {
        JSONObject inline = new JSONObject().put("mime_type", selectedMime)
                .put("data", android.util.Base64.encodeToString(selectedBytes, android.util.Base64.NO_WRAP));
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("text", prompt))
                .put(new JSONObject().put("inline_data", inline));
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

    private void setBusy(boolean busy, String status) {
        askButton.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (status != null) statusView.setText(status);
        if (!busy && status == null) statusView.setText("Готово.");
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
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(intent, "Отправить ответ"));
    }

    private void showKeyDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("AIza…");
        input.setText(prefs.getString("gemini_api_key", ""));
        new AlertDialog.Builder(this)
                .setTitle("Gemini API-ключ")
                .setMessage("Ключ хранится только на телефоне и нужен для распознавания фото. Взять можно в Google AI Studio → Get API key.")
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

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
