package com.zadik47.jarviswidget;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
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
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Camera2 live preview; capture current frame and ask Gemini. */
public class LiveLookActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final String API_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent";
    private static final int REQ_CAMERA = 1001;

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextureView textureView;
    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private CaptureRequest.Builder previewRequest;
    private String cameraId;
    private Size previewSize = new Size(1280, 720);
    private boolean resumed;
    private boolean previewing;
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
        textureView = findViewById(R.id.live_preview);
        statusView = findViewById(R.id.live_status);
        answerView = findViewById(R.id.live_answer);
        questionInput = findViewById(R.id.live_question);
        speakStation = findViewById(R.id.live_speak_station);
        progress = findViewById(R.id.live_progress);
        askButton = findViewById(R.id.live_ask_button);
        textureView.setSurfaceTextureListener(this);
        cameraManager = (CameraManager) getSystemService(CAMERA_SERVICE);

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
        } else if (textureView.isAvailable()) {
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
            if (textureView.isAvailable()) openCamera();
        } else {
            statusView.setText("Нужно разрешение на камеру.");
        }
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        openCamera();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        configureTransform(width, height);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        closeCamera();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) {
    }

    private void openCamera() {
        if (!resumed || cameraDevice != null) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            if (cameraId == null) {
                for (String id : cameraManager.getCameraIdList()) {
                    CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(id);
                    Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        cameraId = id;
                        StreamConfigurationMap map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                        if (map != null) {
                            Size[] sizes = map.getOutputSizes(android.graphics.ImageFormat.JPEG);
                            if (sizes != null && sizes.length > 0) {
                                previewSize = chooseSize(sizes, 1280, 720);
                            }
                        }
                        break;
                    }
                }
                if (cameraId == null) {
                    String[] ids = cameraManager.getCameraIdList();
                    if (ids.length == 0) throw new Exception("камеры не найдены");
                    cameraId = ids[0];
                }
            }
            cameraManager.openCamera(cameraId, stateCallback, handler);
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
            statusView.setText("Камера недоступна: " + message);
        }
    }

    private Size chooseSize(Size[] sizes, int targetWidth, int targetHeight) {
        Size best = sizes[0];
        long bestDiff = Long.MAX_VALUE;
        for (Size size : sizes) {
            long diff = Math.abs((long) size.getWidth() * targetHeight - (long) size.getHeight() * targetWidth);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = size;
            }
        }
        return best;
    }

    private final CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice camera) {
            cameraDevice = camera;
            startPreview();
        }

        @Override
        public void onDisconnected(CameraDevice camera) {
            cameraDevice = camera;
            closeCamera();
        }

        @Override
        public void onError(CameraDevice camera, int error) {
            cameraDevice = camera;
            closeCamera();
            statusView.setText("Ошибка камеры: " + error);
        }
    };

    private void startPreview() {
        try {
            SurfaceTexture surfaceTexture = textureView.getSurfaceTexture();
            if (surfaceTexture == null || cameraDevice == null) return;
            surfaceTexture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            Surface surface = new Surface(surfaceTexture);
            imageReader = ImageReader.newInstance(previewSize.getWidth(), previewSize.getHeight(), android.graphics.ImageFormat.JPEG, 2);
            imageReader.setOnImageAvailableListener(this::onImageAvailable, handler);

            previewRequest = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewRequest.addTarget(surface);
            cameraDevice.createCaptureSession(Arrays.asList(surface, imageReader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            if (cameraDevice == null) return;
                            captureSession = session;
                            try {
                                session.setRepeatingRequest(previewRequest.build(), null, handler);
                                previewing = true;
                                configureTransform(textureView.getWidth(), textureView.getHeight());
                                statusView.setText("Камера готова · v" + versionName());
                            } catch (Exception e) {
                                statusView.setText("Ошибка запуска камеры: " + e.getClass().getSimpleName());
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            statusView.setText("Не удалось настроить камеру.");
                        }
                    }, handler);
        } catch (Exception e) {
            String message = e.getMessage();
            if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
            statusView.setText("Ошибка камеры: " + message);
        }
    }

    private void configureTransform(int viewWidth, int viewHeight) {
        if (textureView == null || previewSize == null || viewWidth == 0 || viewHeight == 0) return;
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        Matrix matrix = new Matrix();
        RectF viewRect = new RectF(0, 0, viewWidth, viewHeight);
        RectF bufferRect = new RectF(0, 0, previewSize.getHeight(), previewSize.getWidth());
        float centerX = viewRect.centerX();
        float centerY = viewRect.centerY();
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY());
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL);
            float scale = Math.max((float) viewHeight / previewSize.getHeight(), (float) viewWidth / previewSize.getWidth());
            matrix.postScale(scale, scale, centerX, centerY);
            matrix.postRotate(90 * (rotation - 2), centerX, centerY);
        } else if (rotation == Surface.ROTATION_180) {
            matrix.postRotate(180, centerX, centerY);
        }
        textureView.setTransform(matrix);
    }

    private void closeCamera() {
        previewing = false;
        try {
            if (captureSession != null) captureSession.close();
        } catch (Exception ignored) {}
        captureSession = null;
        try {
            if (cameraDevice != null) cameraDevice.close();
        } catch (Exception ignored) {}
        cameraDevice = null;
        try {
            if (imageReader != null) imageReader.close();
        } catch (Exception ignored) {}
        imageReader = null;
        previewRequest = null;
    }

    private void captureAndAsk() {
        if (!previewing || captureSession == null || imageReader == null) {
            Toast.makeText(this, "Камера ещё не готова", Toast.LENGTH_SHORT).show();
            return;
        }
        if (busy) return;
        if (prefs.getString("gemini_api_key", "").trim().isEmpty()) { showKeyDialog(); return; }
        busy = true;
        askButton.setEnabled(false);
        progress.setVisibility(View.VISIBLE);
        statusView.setText("Снимаю кадр…");
        try {
            CaptureRequest.Builder builder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            builder.addTarget(imageReader.getSurface());
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            captureSession.capture(builder.build(), null, handler);
        } catch (Exception e) {
            busy = false;
            askButton.setEnabled(true);
            progress.setVisibility(View.GONE);
            statusView.setText("Не удалось снять кадр: " + e.getClass().getSimpleName());
        }
    }

    private void onImageAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) return;
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            image.close();
            image = null;
            if (bytes.length == 0) {
                busy = false;
                askButton.setEnabled(true);
                progress.setVisibility(View.GONE);
                statusView.setText("Пустой кадр.");
                return;
            }
            final String answerQuestion = questionInput.getText().toString().trim();
            final String prompt = answerQuestion.isEmpty()
                    ? "Опиши, что видно на фото, и выдели важное. Ответь по-русски кратко."
                    : "Ответь на вопрос пользователя по изображению. Вопрос: " + answerQuestion
                      + "\nОтветь по-русски, по делу; если на фото есть текст — можешь его процитировать.";
            final String key = prefs.getString("gemini_api_key", "").trim();
            statusView.setText("Джарвис смотрит…");
            executor.execute(() -> {
                try {
                    String answer = askGemini(key, bytes, prompt);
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
        } catch (Exception e) {
            if (image != null) image.close();
            runOnUiThread(() -> {
                busy = false;
                askButton.setEnabled(true);
                progress.setVisibility(View.GONE);
                statusView.setText("Ошибка кадра: " + e.getClass().getSimpleName());
            });
        }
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

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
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
