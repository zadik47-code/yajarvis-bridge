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
import android.text.InputType;
import android.view.View;
import android.widget.Button;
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

/** Photo of food -> Gemini KBJU estimate -> add to the station's kbju-state plugin. */
public class FoodActivity extends Activity {
    private static final int PICK_PHOTO = 1101;
    private static final int TAKE_PHOTO = 1102;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final String API_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent";

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView fileView;
    private TextView statusView;
    private TextView resultView;
    private ProgressBar progress;
    private Button estimateButton;
    private Button addButton;

    private String selectedName = "";
    private String selectedMime = "";
    private byte[] selectedBytes;
    private Uri cameraUri;
    private String dish = "";
    private double kcal = -1, protein = 0, fat = 0, carbs = 0;
    private String note = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_food);
        UiInsets.apply(this, R.id.food_root);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, MODE_PRIVATE);
        fileView = findViewById(R.id.food_file_name);
        statusView = findViewById(R.id.food_status);
        resultView = findViewById(R.id.food_result);
        progress = findViewById(R.id.food_progress);
        estimateButton = findViewById(R.id.food_estimate_button);
        addButton = findViewById(R.id.food_add_button);

        findViewById(R.id.food_camera_button).setOnClickListener(v -> takePhoto());
        findViewById(R.id.food_gallery_button).setOnClickListener(v -> choosePhoto());
        estimateButton.setOnClickListener(v -> estimate());
        addButton.setOnClickListener(v -> addToKbju());
        findViewById(R.id.food_copy_button).setOnClickListener(v -> copyResult());
        findViewById(R.id.food_key_button).setOnClickListener(v -> showKeyDialog());
        statusView.setText(prefs.getString("gemini_api_key", "").isEmpty()
                ? "Сначала задай Gemini API-ключ кнопкой «Ключ»."
                : "Выбери фото еды.");
    }

    private void choosePhoto() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, PICK_PHOTO);
    }

    private void takePhoto() {
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Съёмка с камеры доступна на Android 10 и новее", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, "jarvis-food-" + System.currentTimeMillis() + ".jpg");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DSH-Go");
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        try {
            if (requestCode == PICK_PHOTO) {
                if (data == null || data.getData() == null) return;
                loadImage(data.getData());
            } else if (requestCode == TAKE_PHOTO) {
                if (cameraUri == null) return;
                loadImage(cameraUri);
            }
        } catch (Exception e) {
            statusView.setText("Ошибка файла: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private void loadImage(Uri uri) throws Exception {
        ContentResolver resolver = getContentResolver();
        String name = "еда";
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
            dish = "";
            kcal = -1;
            protein = fat = carbs = 0;
            addButton.setEnabled(false);
            resultView.setText("");
            fileView.setText(name + " · " + selectedBytes.length / 1024 + " КБ");
            statusView.setText("Фото выбрано. Нажми «Оценить КБЖУ».");
        }
    }

    private void estimate() {
        if (selectedBytes == null) {
            Toast.makeText(this, "Сначала выбери или сфотографируй еду", Toast.LENGTH_SHORT).show();
            return;
        }
        final String key = prefs.getString("gemini_api_key", "").trim();
        if (key.isEmpty()) { showKeyDialog(); return; }
        String prompt = "Оцени блюдо на фото. Верни ТОЛЬКО валидный JSON без Markdown и без пояснений: "
                + "{\"dish\":\"краткое название\",\"kcal\":число,\"p\":число,\"f\":число,\"c\":число,\"note\":\"краткое примечание\"}. "
                + "Ккал — общая калорийность порции, p/f/c — белки/жиры/углеводы в граммах. "
                + "Если на фото несколько блюд, дай общую оценку.";
        setBusy(true, "Оцениваю блюдо…");
        executor.execute(() -> {
            try {
                String raw = askGemini(key, selectedBytes, prompt);
                Food food = parseFood(raw);
                runOnUiThread(() -> {
                    dish = food.dish;
                    kcal = food.kcal;
                    protein = food.p;
                    fat = food.f;
                    carbs = food.c;
                    note = food.note;
                    resultView.setText("Блюдо: " + dish
                            + "\n\nКалории: " + Math.round(kcal) + " ккал"
                            + "\nБелки: " + fmt(protein) + " г"
                            + "\nЖиры: " + fmt(fat) + " г"
                            + "\nУглеводы: " + fmt(carbs) + " г"
                            + (note.isEmpty() ? "" : "\n\n" + note));
                    addButton.setEnabled(true);
                    setBusy(false, "Оценка готова. Можно добавить в дневник.");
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

    private Food parseFood(String text) throws Exception {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) throw new Exception("Gemini не вернул JSON");
        JSONObject obj = new JSONObject(text.substring(start, end + 1));
        Food food = new Food();
        food.dish = obj.optString("dish", "Блюдо");
        food.kcal = obj.optDouble("kcal", -1);
        food.p = obj.optDouble("p", 0);
        food.f = obj.optDouble("f", 0);
        food.c = obj.optDouble("c", 0);
        food.note = obj.optString("note", "");
        if (food.kcal < 0) throw new Exception("нет калорийности в ответе");
        return food;
    }

    private String askGemini(String key, byte[] image, String prompt) throws Exception {
        JSONObject inline = new JSONObject().put("mime_type", selectedMime)
                .put("data", android.util.Base64.encodeToString(image, android.util.Base64.NO_WRAP));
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

    private void addToKbju() {
        if (kcal < 0) return;
        String base = prefs.getString("base_url", "");
        String cookie = prefs.getString("cookie", "");
        if (base.isEmpty() || cookie.isEmpty()) {
            statusView.setText("Нет входа в панель Станции.");
            return;
        }
        final String command = "кбжу: " + Math.round(kcal) + "," + Math.round(protein) + ","
                + Math.round(fat) + "," + Math.round(carbs);
        addButton.setEnabled(false);
        statusView.setText("Отправляю в КБЖУ…");
        executor.execute(() -> {
            try {
                String raw = JarvisApi.postWait(base, prefs.getString("basic_user", "jarvis"),
                        prefs.getString("basic_pass", ""), cookie, "/api/say",
                        new JSONObject().put("text", command).put("speak", true).put("wait", true));
                JSONObject obj = new JSONObject(raw);
                String reply = obj.optString("reply", obj.optString("answer", ""));
                runOnUiThread(() -> {
                    statusView.setText(reply.isEmpty() ? "Добавлено." : reply);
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

    private static String fmt(double value) {
        if (Math.abs(value - Math.round(value)) < 0.05) return String.valueOf(Math.round(value));
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private void copyResult() {
        String text = resultView.getText().toString().trim();
        if (text.isEmpty()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Jarvis", text));
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show();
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
        estimateButton.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (status != null) statusView.setText(status);
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private static class Food {
        String dish, note;
        double kcal, p, f, c;
    }
}
