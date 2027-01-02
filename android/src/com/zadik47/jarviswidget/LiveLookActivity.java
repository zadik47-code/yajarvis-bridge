package com.zadik47.jarviswidget;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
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

/** Live camera preview; capture current frame and send it to Gemini. */
public class LiveLookActivity extends Activity implements SurfaceHolder.Callback, Camera.PictureCallback {
    private static final String API_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent";
    private static final int REQ_CAMERA = 1001;

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private SurfaceView previewView;
    private SurfaceHolder holder;
    private Camera camera;
    private boolean surfaceReady;
    private boolean previewing;
    private boolean resumed;
    private boolean busy;

    private TextView statusView;
    private TextView answerView;
    private EditText questionInput;
    private CheckBox speakStation;
    private ProgressBar progress;
    private Button askButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_live_look);
        UiInsets.apply(this, R.id.live_root);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, MODE_PRIVATE);
        previewView = findViewById(R.id.live_preview);
        statusView = findViewById(R.id.live_status);
        answerView = findViewById(R.id.live_answer);
        questionInput = findViewById(R.id.live_question);
        speakStation = findViewById(R.id.live_speak_station);
        progress = findViewById(R.id.live_progress);
        askButton = findViewById(R.id.live_ask_button);
        holder = previewView.getHolder();
        holder.addCallback(this);

        askButton.setOnClickListener(v -> captureAndAsk());
        findViewById(R.id.live_copy_button).setOnClickListener(v -> copyResult());
        findViewById(R.id.live_share_button).setOnClickListener(v -> shareResult());
        findViewById(R.id.live_key_button).setOnClickListener(v -> showKeyDialog());
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        } else if (surfaceReady) {
            openCamera();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        closeCamera();
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (surfaceReady) openCamera();
        } else {
            statusView.setText("Нужно разрешение на камеру.");
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        if (resumed && camera == null && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (previewing && camera != null) {
            try { camera.startPreview(); } catch (Exception ignored) {}
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        closeCamera();
        previewing = false;
    }

    private void openCamera() {
        if (camera != null) return;
        try {
            camera = Camera.open();
            if (camera == null) throw new Exception("камера занята");
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(Camera.CameraInfo.CAMERA_FACING_BACK, info);
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = 0;
            switch (rotation) {
                case Surface.ROTATION_90: degrees = 90; break;
                case Surface.ROTATION_180: degrees = 180; break;
                case Surface.ROTATION_270: degrees = 270; break;
            }
            int displayOrientation = (info.orientation - degrees + 360) % 360;
            camera.setDisplayOrientation(displayOrientation);
            camera.setPreviewDisplay(holder);
            camera.startPreview();
            previewing = true;
            statusView.setText("Камера готова.");
        } catch (Exception e) {
            closeCamera();
            String message = e.getMessage();
            if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
            statusView.setText("Камера недоступна: " + message);
        }
    }

    private void closeCamera() {
        previewing = false;
        if (camera != null) {
            try { camera.stopPreview(); } catch (Exception ignored) {}
            try { camera.release(); } catch (Exception ignored) {}
            camera = null;
        }
    }

    private void captureAndAsk() {
        if (camera == null) {
            Toast.makeText(this, "Камера ещё не готова", Toast.LENGTH_SHORT).show();
            return;
        }
        if (busy) return;
        String key = prefs.getString("gemini_api_key", "").trim();
        if (key.isEmpty()) {
            showKeyDialog();
            return;
        }
        busy = true;
        askButton.setEnabled(false);
        progress.setVisibility(View.VISIBLE);
        statusView.setText("Снимаю кадр…");
        try {
            camera.takePicture(null, null, this);
        } catch (Exception e) {
            busy = false;
            askButton.setEnabled(true);
            progress.setVisibility(View.GONE);
            statusView.setText("Не удалось снять кадр: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public void onPictureTaken(byte[] data, Camera camera) {
        // Some devices stop preview here; resume it quickly.
        if (camera != null && surfaceReady) {
            try { camera.startPreview(); previewing = true; } catch (Exception ignored) {}
        }
        if (data == null || data.length == 0) {
            busy = false;
            askButton.setEnabled(true);
            progress.setVisibility(View.GONE);
            statusView.setText("Пустой кадр.");
            return;
        }
        final String key = prefs.getString("gemini_api_key", "").trim();
        final String question = questionInput.getText().toString().trim();
        final String prompt = question.isEmpty()
                ? "Опиши, что видно на фото, и выдели важное. Ответь по-русски кратко."
                : "Ответь на вопрос пользователя по изображению. Вопрос: " + question
                  + "\nОтветь по-русски, по делу; если на фото есть текст — можешь его процитировать.";
        statusView.setText("Джарвис смотрит…");
        executor.execute(() -> {
            try {
                String answer = askGemini(key, data, prompt);
                runOnUiThread(() -> {
                    answerView.setText(answer);
                    statusView.setText("Готово.");
                    busy = false;
                    askButton.setEnabled(true);
                    progress.setVisibility(View.GONE);
                    speakOnStation(answer);
                });
            } catch (Exception e) {
                final String err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    statusView.setText("Ошибка: " + err);
                    busy = false;
                    askButton.setEnabled(true);
                    progress.setVisibility(View.GONE);
                });
            }
        });
    }

    private String askGemini(String key, byte[] image, String prompt) throws Exception {
        JSONObject inline = new JSONObject().put("mime_type", "image/jpeg")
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
        String text = answerView.getText().toString().trim();
        if (text.isEmpty()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Jarvis", text));
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show();
    }

    private void shareResult() {
        String text = answerView.getText().toString().trim();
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

    @Override
    protected void onDestroy() {
        closeCamera();
        executor.shutdownNow();
        super.onDestroy();
    }
}
