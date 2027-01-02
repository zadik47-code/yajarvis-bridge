package com.zadik47.jarviswidget;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.RadioButton;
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

/** Picks a photo/PDF, sends it to Gemini and shows the important part or the full text. */
public class DocumentActivity extends Activity {
    private static final int PICK_DOCUMENT = 801;
    private static final int TAKE_PHOTO = 802;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final String MODEL = "gemini-3.5-flash";
    private static final String API_URL = "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent";

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView fileNameView;
    private TextView statusView;
    private TextView resultView;
    private ProgressBar progress;
    private Button processButton;
    private RadioButton summaryMode;
    private RadioButton fullMode;
    private EditText questionInput;
    private Button followupButton;

    private String selectedName = "";
    private String selectedMime = "";
    private byte[] selectedBytes;
    private Uri cameraUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_document);
        UiInsets.apply(this, R.id.document_root);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, MODE_PRIVATE);
        fileNameView = findViewById(R.id.doc_file_name);
        statusView = findViewById(R.id.doc_status);
        resultView = findViewById(R.id.doc_result);
        progress = findViewById(R.id.doc_progress);
        processButton = findViewById(R.id.doc_process_button);
        summaryMode = findViewById(R.id.doc_mode_summary);
        fullMode = findViewById(R.id.doc_mode_full);
        questionInput = findViewById(R.id.doc_question);
        followupButton = findViewById(R.id.doc_followup_button);

        findViewById(R.id.doc_choose_button).setOnClickListener(v -> chooseFile());
        findViewById(R.id.doc_camera_button).setOnClickListener(v -> takePhoto());
        processButton.setOnClickListener(v -> startRecognition());
        followupButton.setOnClickListener(v -> askFollowUp());
        findViewById(R.id.doc_copy_button).setOnClickListener(v -> copyResult());
        findViewById(R.id.doc_share_button).setOnClickListener(v -> shareResult());
        findViewById(R.id.doc_key_button).setOnClickListener(v -> showKeyDialog());
        findViewById(R.id.doc_memory_button).setOnClickListener(v -> saveToMemory());
        statusView.setText(prefs.getString("gemini_api_key", "").isEmpty()
                ? "Сначала задай Gemini API-ключ кнопкой «Ключ»."
                : "Готово. Выбери файл.");
    }

    private void takePhoto() {
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Съёмка с камеры доступна на Android 10 и новее", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME,
                    "jarvis-doc-" + System.currentTimeMillis() + ".jpg");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/DSH-Go");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new Exception("не удалось создать файл");
            cameraUri = uri;
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(intent, TAKE_PHOTO);
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
            Toast.makeText(this, "Камера недоступна: " + message, Toast.LENGTH_LONG).show();
        }
    }

    private void chooseFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"});
        startActivityForResult(intent, PICK_DOCUMENT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        try {
            if (requestCode == PICK_DOCUMENT) {
                if (data == null || data.getData() == null) return;
                loadedFile(data.getData());
            } else if (requestCode == TAKE_PHOTO) {
                if (cameraUri == null) return;
                loadedFile(cameraUri);
            }
        } catch (Exception e) {
            statusView.setText("Ошибка файла: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private void loadedFile(Uri uri) throws Exception {
        ContentResolver resolver = getContentResolver();
        String name = "документ";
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
        if (mime == null || mime.isEmpty()) {
            String lower = name.toLowerCase();
            if (lower.endsWith(".pdf")) mime = "application/pdf";
            else if (lower.endsWith(".png")) mime = "image/png";
            else if (lower.endsWith(".webp")) mime = "image/webp";
            else mime = "image/jpeg";
        }
        if (!"application/pdf".equals(mime) && !mime.startsWith("image/")) {
            throw new Exception("поддерживаются только фото и PDF");
        }
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new Exception("не удалось открыть файл");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_BYTES) throw new Exception("файл больше 4 МБ");
                out.write(buffer, 0, count);
            }
            selectedBytes = out.toByteArray();
            selectedName = name;
            selectedMime = mime;
            fileNameView.setText(name + " · " + selectedBytes.length / 1024 + " КБ");
            resultView.setText("");
            statusView.setText("Файл выбран.");
        }
    }

    private void startRecognition() {
        if (selectedBytes == null) {
            Toast.makeText(this, "Сначала выбери файл", Toast.LENGTH_SHORT).show();
            return;
        }
        String key = prefs.getString("gemini_api_key", "").trim();
        if (key.isEmpty()) {
            showKeyDialog();
            return;
        }
        final boolean full = fullMode.isChecked();
        final String prompt = full
                ? "Распознай весь текст документа и верни его целиком, сохраняя структуру, абзацы, списки и таблицы насколько возможно. Не сокращай и не пересказывай. Если текст на другом языке, верни оригинал и при необходимости краткий перевод на русский."
                : "Распознай текст документа и верни по-русски только самое важное: 1) краткое резюме в 3–5 предложениях; 2) ключевые пункты; 3) даты, суммы, имена, адреса, номера и сроки, если они есть. Не пересказывай документ целиком и не придумывай.";
        setBusy(true, "Отправляю в Gemini…");
        executor.execute(() -> {
            try {
                String text = recognize(key, prompt);
                runOnUiThread(() -> {
                    resultView.setText(text);
                    statusView.setText(full ? "Готово: весь текст." : "Готово: важное.");
                    setBusy(false, null);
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

    private String recognize(String key, String prompt) throws Exception {
        JSONObject inline = new JSONObject()
                .put("mime_type", selectedMime)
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
        try (OutputStream out = conn.getOutputStream()) {
            out.write(body);
        }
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
            String msg = error == null ? ("HTTP " + code) : error.optString("message", "HTTP " + code);
            throw new Exception(msg);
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
        if (text.isEmpty()) throw new Exception("Gemini не вернул текст");
        return text;
    }

    private void askFollowUp() {
        if (selectedBytes == null) {
            Toast.makeText(this, "Сначала выбери или распознай документ", Toast.LENGTH_SHORT).show();
            return;
        }
        String question = questionInput.getText().toString().trim();
        if (question.isEmpty()) {
            Toast.makeText(this, "Введи вопрос по документу", Toast.LENGTH_SHORT).show();
            return;
        }
        String key = prefs.getString("gemini_api_key", "").trim();
        if (key.isEmpty()) {
            showKeyDialog();
            return;
        }
        final String prompt = "Ответь на вопрос пользователя по этому документу. Вопрос: " + question
                + "\nОпирайся только на содержимое документа; если ответа там нет, так и скажи. Ответь по-русски.";
        final String shownQuestion = question;
        final String before = resultView.getText().toString().trim();
        setBusy(true, "Ищу ответ…");
        executor.execute(() -> {
            try {
                String answer = recognize(key, prompt);
                runOnUiThread(() -> {
                    resultView.setText(before.isEmpty() ? answer : before + "\n\n— " + shownQuestion + "\n" + answer);
                    questionInput.setText("");
                    setBusy(false, "Готово.");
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

    private void setBusy(boolean busy, String status) {
        processButton.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (status != null) statusView.setText(status);
        if (!busy && status == null) statusView.setText(fullMode.isChecked() ? "Готово: весь текст." : "Готово: важное.");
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
        startActivity(Intent.createChooser(intent, "Отправить результат"));
    }

    private void saveToMemory() {
        String text = resultView.getText().toString().trim();
        if (text.isEmpty()) {
            statusView.setText("Сначала распознай документ.");
            return;
        }
        String base = prefs.getString("base_url", "");
        String cookie = prefs.getString("cookie", "");
        if (base.isEmpty() || cookie.isEmpty()) {
            statusView.setText("Нет входа в панель Станции.");
            return;
        }
        if (text.length() > 6000) text = text.substring(0, 6000);
        final String command = "запомни документ: " + text;
        statusView.setText("Сохраняю документ в память…");
        executor.execute(() -> {
            try {
                String raw = JarvisApi.postWait(base, prefs.getString("basic_user", "jarvis"),
                        prefs.getString("basic_pass", ""), cookie, "/api/say",
                        new JSONObject().put("text", command).put("speak", false).put("wait", true));
                JSONObject obj = new JSONObject(raw);
                String reply = obj.optString("reply", obj.optString("answer", ""));
                runOnUiThread(() -> statusView.setText(reply.isEmpty() ? "Документ сохранён в памяти." : reply));
            } catch (Exception e) {
                final String err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> statusView.setText("Ошибка памяти: " + err));
            }
        });
    }

    private void showKeyDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("AIza…");
        input.setText(prefs.getString("gemini_api_key", ""));
        new AlertDialog.Builder(this)
                .setTitle("Gemini API-ключ")
                .setMessage("Ключ хранится только на этом телефоне и нужен для распознавания фото/PDF. Взять можно в Google AI Studio → Get API key.")
                .setView(input)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    String key = input.getText().toString().trim();
                    prefs.edit().putString("gemini_api_key", key).apply();
                    statusView.setText(key.isEmpty() ? "Ключ не задан." : "Ключ сохранён. Выбери файл.");
                })
                .setNeutralButton("Открыть AI Studio", (dialog, which) -> {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")));
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
