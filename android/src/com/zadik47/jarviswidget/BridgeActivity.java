package com.zadik47.jarviswidget;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class BridgeActivity extends Activity {
    public static final String EXTRA_START_DICTATION = "start_dictation";
    public static final String EXTRA_NFC_COMMAND = "nfc_command";
    public static final String EXTRA_READ_CLIPBOARD = "read_clipboard";
    private static final int COLOR_IDLE = 0xFF5BCB7A;
    private static final int COLOR_ACTIVE = 0xFFF47A2E;
    private static final int COLOR_BAD = 0xFFE05A5A;
    private static final int REQ_AUDIO = 100;

    private TextView orb;
    private TextView statusText;
    private Button micButton;
    private EditText textInput;
    private CheckBox speakToggle;
    private CheckBox stationSpeakToggle;
    private LinearLayout transcript;
    private android.widget.ScrollView scroll;

    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private SpeechRecognizer speechRecognizer;
    private final Intent speechIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    private TextToSpeech tts;
    private Button voiceButton;
    private Button voiceNextButton;
    private Button elevenButton;
    private Button yandexButton;
    private Button restartButton;
    private final List<Voice> russianVoices = new ArrayList<>();
    private int voiceIndex = -1;
    private MediaPlayer mediaPlayer;
    private ValueAnimator orbAnim;
    private boolean recording = false;
    private boolean listening = false;
    private boolean finishing = false;
    private volatile boolean yandexRecording = false;
    private AudioRecord audioRecord;
    private Thread recordThread;
    private ByteArrayOutputStream pcmBuffer;
    private final Runnable yandexLimitRunnable = this::onYandexRecordLimit;
    private String dictation = "";
    private String lastPartial = "";
    private int emptyRetries = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String pendingContactsText = null;

    private String base = "";
    private String user = "jarvis";
    private String pass = "";
    private String cookie = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        handleIncomingIntent(getIntent());
        if (prefs.getString("cookie", "").isEmpty()) {
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        base = prefs.getString("base_url", "");
        user = prefs.getString("basic_user", "jarvis");
        pass = prefs.getString("basic_pass", "");
        cookie = prefs.getString("cookie", "");
        if (!prefs.contains("phone_voice_provider")) {
            String provider = prefs.getString("eleven_voice_id", "").isEmpty() ? "android" : "elevenlabs";
            prefs.edit().putString("phone_voice_provider", provider).apply();
        }

        setContentView(R.layout.activity_bridge);
        UiInsets.apply(this, R.id.bridge_root);
        scroll = findViewById(R.id.bridge_scroll);
        orb = findViewById(R.id.bridge_orb);
        statusText = findViewById(R.id.bridge_status);
        micButton = findViewById(R.id.mic_button);
        textInput = findViewById(R.id.bridge_input);
        speakToggle = findViewById(R.id.speak_toggle);
        stationSpeakToggle = findViewById(R.id.speak_station_toggle);
        transcript = findViewById(R.id.transcript);
        Button sendButton = findViewById(R.id.send_button);
        Button panelButton = findViewById(R.id.bridge_panel);
        Button loginButton = findViewById(R.id.bridge_login);
        voiceButton = findViewById(R.id.voice_button);
        voiceNextButton = findViewById(R.id.voice_next);
        elevenButton = findViewById(R.id.eleven_button);
        yandexButton = findViewById(R.id.yandex_button);
        restartButton = findViewById(R.id.restart_button);

        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        speechIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        speechIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        speechIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2000L);
        speechIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 8000L);
        speechIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L);

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speechRecognizer.setRecognitionListener(recognitionListener);

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(new Locale("ru", "RU"));
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    Toast.makeText(this, "Голос для озвучки недоступен", Toast.LENGTH_SHORT).show();
                    return;
                }
                loadRussianVoices();
            }
        });

        micButton.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                if (yandexRecording) {
                    finishYandexRecording();
                } else if (recording) {
                    finishDictation();
                } else {
                    startDictation();
                }
                return true;
            }
            return event.getActionMasked() == MotionEvent.ACTION_DOWN;
        });

        sendButton.setOnClickListener(v -> {
            if (yandexRecording) {
                finishYandexRecording();
                return;
            }
            if (recording || finishing) {
                finishDictation();
                return;
            }
            String text = textInput.getText().toString().trim();
            if (!text.isEmpty()) {
                textInput.setText("");
                send(text);
            }
        });

        panelButton.setOnClickListener(v -> startActivity(new Intent(this, LiveActivity.class)));
        loginButton.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
        voiceButton.setOnClickListener(v -> showVoicesDialog());
        voiceNextButton.setOnClickListener(v -> cycleVoice());
        elevenButton.setOnClickListener(v -> showElevenKeyDialog());
        yandexButton.setOnClickListener(v -> showYandexKeyDialog());
        restartButton.setOnClickListener(v -> confirmRestart());
        updateVoiceButtons();
        if (getIntent().getBooleanExtra(EXTRA_START_DICTATION, false)) {
            getIntent().removeExtra(EXTRA_START_DICTATION);
            handler.postDelayed(this::startDictation, 300);
        }
        maybeSendPendingShare();
        maybeSendNfcCommand();
        maybeReadClipboard();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
        maybeSendPendingShare();
        maybeSendNfcCommand();
        maybeReadClipboard();
        if (intent.getBooleanExtra(EXTRA_START_DICTATION, false)) {
            intent.removeExtra(EXTRA_START_DICTATION);
            handler.postDelayed(this::startDictation, 250);
        }
    }

    private String sharedText(Intent intent) {
        if (intent == null) return "";
        String action = intent.getAction();
        CharSequence value = null;
        if (Intent.ACTION_SEND.equals(action)) {
            String type = intent.getType();
            if (type != null && type.startsWith("text/")) value = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_PROCESS_TEXT.equals(action)) {
            value = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        }
        return value == null ? "" : value.toString().trim();
    }

    private void handleIncomingIntent(Intent intent) {
        String shared = sharedText(intent);
        if (!shared.isEmpty()) {
            prefs.edit().putString("pending_share_text", shared).apply();
        }
    }

    private void maybeSendPendingShare() {
        String pending = prefs.getString("pending_share_text", "");
        if (pending == null || pending.trim().isEmpty()) return;
        prefs.edit().remove("pending_share_text").apply();
        if (prefs.getString("cookie", "").isEmpty()) return;
        final String text = pending.trim();
        textInput.setText(text);
        Toast.makeText(this, "Отправляю Джарвису…", Toast.LENGTH_SHORT).show();
        send(text);
    }

    private void maybeReadClipboard() {
        Intent intent = getIntent();
        if (intent == null || !intent.getBooleanExtra(EXTRA_READ_CLIPBOARD, false)) return;
        intent.removeExtra(EXTRA_READ_CLIPBOARD);
        handler.postDelayed(() -> {
            String text = PhoneActions.readClipboard(this);
            if (text.isEmpty()) {
                Toast.makeText(this, "Буфер пуст", Toast.LENGTH_SHORT).show();
                return;
            }
            textInput.setText("прочитай буфер");
            send("прочитай буфер");
        }, 800);
    }

    private void maybeSendNfcCommand() {
        Intent intent = getIntent();
        String command = intent == null ? null : intent.getStringExtra(EXTRA_NFC_COMMAND);
        if (command == null || command.trim().isEmpty()) return;
        intent.removeExtra(EXTRA_NFC_COMMAND);
        if (prefs.getString("cookie", "").isEmpty()) return;
        final String text = command.trim();
        textInput.setText(text);
        Toast.makeText(this, "NFC: " + text, Toast.LENGTH_SHORT).show();
        send(text);
    }

    private void loadRussianVoices() {
        russianVoices.clear();
        Set<Voice> all = tts.getVoices();
        if (all != null) {
            for (Voice voice : all) {
                if (voice.getLocale() != null && "ru".equals(voice.getLocale().getLanguage())) {
                    russianVoices.add(voice);
                }
            }
        }
        Collections.sort(russianVoices, (a, b) -> Integer.compare(voiceScore(b), voiceScore(a)));
        String saved = prefs.getString("tts_voice", "");
        voiceIndex = -1;
        for (int i = 0; i < russianVoices.size(); i++) {
            if (saved.equals(russianVoices.get(i).getName())) {
                voiceIndex = i;
                break;
            }
        }
        if (voiceIndex < 0 && !russianVoices.isEmpty()) voiceIndex = 0;
        if (voiceIndex >= 0) {
            try {
                tts.setVoice(russianVoices.get(voiceIndex));
            } catch (Exception ignored) {
            }
        }
    }

    private int voiceScore(Voice voice) {
        int score = voice.getQuality();
        if (voice.isNetworkConnectionRequired()) score += 1000;
        return score;
    }

    private void cycleVoice() {
        if (tts == null || russianVoices.isEmpty()) {
            Toast.makeText(this, "Нет доступных русских голосов. Проверьте настройки TTS телефона.", Toast.LENGTH_LONG).show();
            return;
        }
        voiceIndex = (voiceIndex + 1) % russianVoices.size();
        Voice voice = russianVoices.get(voiceIndex);
        try {
            tts.setVoice(voice);
        } catch (Exception e) {
            Toast.makeText(this, "Не удалось выбрать голос", Toast.LENGTH_SHORT).show();
            return;
        }
        applyVoice(voice);
        tts.speak("Привет, я Джарвис. Это новый голос.", TextToSpeech.QUEUE_FLUSH, null, "voice_sample");
        String type = voice.isNetworkConnectionRequired() ? "сетевой" : "локальный";
        Toast.makeText(this, "Голос: " + voice.getName() + " (" + type + ")", Toast.LENGTH_SHORT).show();
    }

    private void showVoicesDialog() {
        if (tts == null || russianVoices.isEmpty()) {
            Toast.makeText(this, "Нет доступных русских голосов. Проверьте настройки TTS телефона.", Toast.LENGTH_LONG).show();
            return;
        }
        final String[] labels = new String[russianVoices.size()];
        for (int i = 0; i < russianVoices.size(); i++) {
            Voice v = russianVoices.get(i);
            String type = v.isNetworkConnectionRequired() ? "сетевой" : "локальный";
            labels[i] = v.getName() + " · " + type + " · " + qualityLabel(v.getQuality());
        }
        final int[] tempIndex = {voiceIndex};
        final int originalIndex = voiceIndex;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Голос телефона")
                .setSingleChoiceItems(labels, voiceIndex, (d, which) -> {
                    tempIndex[0] = which;
                    try {
                        tts.setVoice(russianVoices.get(which));
                    } catch (Exception ignored) {
                        return;
                    }
                    tts.speak("Привет, я Джарвис. Это голос " + (which + 1) + " из " + russianVoices.size() + ".",
                            TextToSpeech.QUEUE_FLUSH, null, "voice_preview");
                })
                .setPositiveButton("Выбрать", (d, which) -> {
                    voiceIndex = tempIndex[0];
                    Voice v = russianVoices.get(voiceIndex);
                    applyVoice(v);
                    Toast.makeText(this, "Выбран голос: " + v.getName(), Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Отмена", (d, which) -> restoreVoice(originalIndex))
                .setNeutralButton("Стоп", (d, which) -> {
                    if (tts != null) tts.stop();
                })
                .create();
        dialog.setOnCancelListener(d -> restoreVoice(originalIndex));
        dialog.show();
    }

    private void restoreVoice(int index) {
        if (tts != null && index >= 0 && index < russianVoices.size()) {
            try {
                tts.setVoice(russianVoices.get(index));
            } catch (Exception ignored) {
            }
        }
    }

    private void applyVoice(Voice voice) {
        try {
            tts.setVoice(voice);
        } catch (Exception ignored) {
        }
        prefs.edit()
                .putString("tts_voice", voice.getName())
                .putString("phone_voice_provider", "android")
                .apply();
        updateVoiceButtons();
    }

    private String qualityLabel(int quality) {
        if (quality >= 500) return "очень высокое";
        if (quality >= 400) return "высокое";
        if (quality >= 300) return "обычное";
        if (quality >= 200) return "низкое";
        return "очень низкое";
    }

    private void updateVoiceButtons() {
        if (voiceButton == null || elevenButton == null) return;
        String provider = prefs.getString("phone_voice_provider", "android");
        voiceButton.setText("android".equals(provider) ? "Все голоса ✓" : "Все голоса");
        elevenButton.setText("elevenlabs".equals(provider) ? "ElevenLabs ✓" : "ElevenLabs");
        if (yandexButton != null) {
            yandexButton.setText("yandex".equals(provider) ? "Yandex ✓" : "Yandex");
        }
    }

    private void sendElevenKeyToStation(String key) {
        Toast.makeText(this, "Отправляю ключ на Станцию…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String error = null;
            try {
                String base = prefs.getString("base_url", "");
                String cookie = prefs.getString("cookie", "");
                if (base.isEmpty() || cookie.isEmpty()) throw new Exception("Сначала войди в панель");
                JarvisApi.put(base, prefs.getString("basic_user", "jarvis"),
                        prefs.getString("basic_pass", ""), cookie, "/api/keys",
                        new JSONObject().put("elevenlabs", key));
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String err = error;
            runOnUiThread(() -> Toast.makeText(this,
                    err == null ? "Ключ ElevenLabs отправлен на Станцию." : "Не удалось: " + err,
                    Toast.LENGTH_LONG).show());
        }, "jarvis-eleven-upload").start();
    }

    private void showElevenKeyDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("xi-api-key");
        input.setText(prefs.getString("eleven_api_key", ""));
        int pad = dp(16);
        input.setPadding(pad, pad, pad, pad);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        Button copyButton = new Button(this);
        copyButton.setText("Скопировать ключ");
        copyButton.setAllCaps(false);
        box.addView(copyButton);
        copyButton.setOnClickListener(v -> {
            String key = input.getText().toString().trim();
            if (key.isEmpty()) {
                Toast.makeText(this, "Ключ пустой", Toast.LENGTH_SHORT).show();
                return;
            }
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("ElevenLabs API key", key));
                Toast.makeText(this, "Ключ скопирован.", Toast.LENGTH_SHORT).show();
            }
        });
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("ElevenLabs API-ключ")
                .setMessage("Ключ хранится только на этом телефоне. Вставь его из ElevenLabs → Profile → API Keys.")
                .setView(box)
                .setPositiveButton("Далее", (d, which) -> {
                    String key = input.getText().toString().trim();
                    if (key.isEmpty()) {
                        Toast.makeText(this, "Ключ пустой", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.edit().putString("eleven_api_key", key).apply();
                    fetchElevenVoices(key);
                })
                .setNeutralButton("На Станцию", (d, which) -> {
                    String key = input.getText().toString().trim();
                    if (key.isEmpty()) {
                        Toast.makeText(this, "Ключ пустой", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    sendElevenKeyToStation(key);
                })
                .setNegativeButton("Отмена", null)
                .create();
        dialog.show();
    }

    private void fetchElevenVoices(String apiKey) {
        setStatus("Загружаю голоса ElevenLabs…", COLOR_ACTIVE);
        executor.execute(() -> {
            try {
                List<ElevenApi.Voice> voices = ElevenApi.fetchVoices(apiKey);
                runOnUiThread(() -> {
                    setStatus("Готов", COLOR_IDLE);
                    showElevenVoices(voices);
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                final String error = message;
                runOnUiThread(() -> {
                    setStatus("Готов", COLOR_IDLE);
                    Toast.makeText(this, "ElevenLabs: " + error, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showElevenVoices(List<ElevenApi.Voice> voices) {
        if (voices == null || voices.isEmpty()) {
            Toast.makeText(this, "У этого ключа нет голосов ElevenLabs", Toast.LENGTH_LONG).show();
            return;
        }
        String saved = prefs.getString("eleven_voice_id", "");
        final String[] labels = new String[voices.size()];
        int initial = 0;
        for (int i = 0; i < voices.size(); i++) {
            ElevenApi.Voice v = voices.get(i);
            String desc = v.description == null ? "" : v.description.trim();
            if (desc.length() > 45) desc = desc.substring(0, 45) + "…";
            labels[i] = v.name + (desc.isEmpty() ? "" : " · " + desc);
            if (v.id.equals(saved)) initial = i;
        }
        final int[] selected = {initial};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Голоса ElevenLabs")
                .setSingleChoiceItems(labels, initial, (d, which) -> {
                    selected[0] = which;
                    previewElevenVoice(voices.get(which));
                })
                .setPositiveButton("Выбрать", (d, which) -> {
                    ElevenApi.Voice v = voices.get(selected[0]);
                    prefs.edit()
                            .putString("eleven_voice_id", v.id)
                            .putString("eleven_voice_name", v.name)
                            .putString("phone_voice_provider", "elevenlabs")
                            .apply();
                    updateVoiceButtons();
                    Toast.makeText(this, "ElevenLabs: " + v.name, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Отмена", null)
                .setNeutralButton("Стоп", (d, which) -> stopAudio())
                .create();
        dialog.show();
    }

    private void previewElevenVoice(ElevenApi.Voice voice) {
        String key = prefs.getString("eleven_api_key", "");
        if (key.isEmpty()) return;
        enqueueElevenSpeech(key, voice.id,
                "Привет, я Джарвис. Это голос " + voice.name + ".", false);
    }

    private boolean speakWithElevenLabs(String text) {
        String key = prefs.getString("eleven_api_key", "");
        String voiceId = prefs.getString("eleven_voice_id", "");
        if (key.isEmpty() || voiceId.isEmpty()) return false;
        enqueueElevenSpeech(key, voiceId, text, true);
        return true;
    }

    private void enqueueElevenSpeech(String apiKey, String voiceId, String text, boolean fallback) {
        executor.execute(() -> {
            try {
                byte[] audio = ElevenApi.synthesize(apiKey, voiceId, text);
                File file = File.createTempFile("eleven_", ".mp3", getCacheDir());
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(audio);
                }
                runOnUiThread(() -> playAudioFile(file, fallback, text));
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                final String error = message;
                runOnUiThread(() -> {
                    Toast.makeText(this, "ElevenLabs: " + error, Toast.LENGTH_LONG).show();
                    if (fallback && tts != null) {
                        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_fallback");
                    }
                });
            }
        });
    }

    private void playAudioFile(File file, boolean fallback, String text) {
        stopAudio();
        try {
            MediaPlayer player = new MediaPlayer();
            mediaPlayer = player;
            player.setDataSource(file.getAbsolutePath());
            player.setOnCompletionListener(mp -> {
                if (mediaPlayer == mp) mediaPlayer = null;
                mp.release();
                file.delete();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                if (mediaPlayer == mp) mediaPlayer = null;
                mp.release();
                file.delete();
                if (fallback && tts != null) {
                    tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_fallback");
                }
                return true;
            });
            player.prepare();
            player.start();
        } catch (Exception e) {
            file.delete();
            if (fallback && tts != null) {
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_fallback");
            }
            Toast.makeText(this, "Не удалось проиграть голос", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopAudio() {
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) {}
        }
    }

    private void clearEleven() {
        boolean wasActive = "elevenlabs".equals(prefs.getString("phone_voice_provider", "android"));
        prefs.edit()
                .remove("eleven_api_key")
                .remove("eleven_voice_id")
                .remove("eleven_voice_name")
                .apply();
        if (wasActive) prefs.edit().putString("phone_voice_provider", "android").apply();
        stopAudio();
        updateVoiceButtons();
        Toast.makeText(this, "ElevenLabs отключён", Toast.LENGTH_SHORT).show();
    }

    private void showYandexKeyDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Api-Key");
        input.setText(prefs.getString("yandex_api_key", ""));
        int pad = dp(16);
        input.setPadding(0, 0, 0, 0);
        final CheckBox sttBox = new CheckBox(this);
        sttBox.setText("Долгая диктовка через Yandex (до 5 мин)");
        sttBox.setChecked(prefs.getBoolean("yandex_stt_enabled", true));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        box.addView(input);
        box.addView(sttBox);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Yandex SpeechKit API-ключ")
                .setMessage("Нужен сервисный аккаунт Yandex Cloud с ролью ai.speechkit-tts.user. Для диктовки в области ключа должен быть yc.ai.speechkitStt.execute. Ключ хранится только на телефоне.")
                .setView(box)
                .setPositiveButton("Далее", (d, which) -> {
                    String key = input.getText().toString().trim();
                    if (key.isEmpty()) {
                        Toast.makeText(this, "Ключ пустой", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.edit()
                            .putString("yandex_api_key", key)
                            .putBoolean("yandex_stt_enabled", sttBox.isChecked())
                            .apply();
                    showYandexVoices();
                })
                .setNeutralButton("Очистить", (d, which) -> clearYandex())
                .setNegativeButton("Отмена", null)
                .create();
        dialog.show();
    }

    private void showYandexVoices() {
        final List<YandexApi.Voice> voices = YandexApi.voices();
        String saved = prefs.getString("yandex_voice", "");
        final String[] labels = new String[voices.size()];
        int initial = 0;
        for (int i = 0; i < voices.size(); i++) {
            YandexApi.Voice v = voices.get(i);
            labels[i] = v.name + " — " + v.description;
            if (v.id.equals(saved)) initial = i;
        }
        final int[] selected = {initial};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Голоса Yandex SpeechKit")
                .setSingleChoiceItems(labels, initial, (d, which) -> {
                    selected[0] = which;
                    previewYandexVoice(voices.get(which));
                })
                .setPositiveButton("Выбрать", (d, which) -> {
                    YandexApi.Voice v = voices.get(selected[0]);
                    prefs.edit()
                            .putString("yandex_voice", v.id)
                            .putString("yandex_voice_name", v.name)
                            .putString("phone_voice_provider", "yandex")
                            .apply();
                    updateVoiceButtons();
                    Toast.makeText(this, "Yandex: " + v.name, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Отмена", null)
                .setNeutralButton("Стоп", (d, which) -> stopAudio())
                .create();
        dialog.show();
    }

    private void previewYandexVoice(YandexApi.Voice voice) {
        String key = prefs.getString("yandex_api_key", "");
        if (key.isEmpty()) return;
        enqueueYandexSpeech(key, voice.id,
                "Привет, я Джарвис. Это голос Яндекса, " + voice.name + ".", false);
    }

    private boolean speakWithYandex(String text) {
        String key = prefs.getString("yandex_api_key", "");
        String voice = prefs.getString("yandex_voice", "");
        if (key.isEmpty() || voice.isEmpty()) return false;
        enqueueYandexSpeech(key, voice, text, true);
        return true;
    }

    private void enqueueYandexSpeech(String apiKey, String voice, String text, boolean fallback) {
        executor.execute(() -> {
            try {
                byte[] audio = YandexApi.synthesize(apiKey, voice, text);
                File file = File.createTempFile("yandex_", ".mp3", getCacheDir());
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(audio);
                }
                runOnUiThread(() -> playAudioFile(file, fallback, text));
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                final String error = message;
                runOnUiThread(() -> {
                    Toast.makeText(this, "Yandex: " + error, Toast.LENGTH_LONG).show();
                    if (fallback && tts != null) {
                        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_fallback");
                    }
                });
            }
        });
    }

    private void clearYandex() {
        boolean wasActive = "yandex".equals(prefs.getString("phone_voice_provider", "android"));
        prefs.edit()
                .remove("yandex_api_key")
                .remove("yandex_voice")
                .remove("yandex_voice_name")
                .remove("yandex_stt_enabled")
                .apply();
        if (wasActive) prefs.edit().putString("phone_voice_provider", "android").apply();
        stopAudio();
        updateVoiceButtons();
        Toast.makeText(this, "Yandex SpeechKit отключён", Toast.LENGTH_SHORT).show();
    }

    private void confirmRestart() {
        new AlertDialog.Builder(this)
                .setTitle("Перезагрузить колонку?")
                .setMessage("Станция уйдёт примерно на минуту. Это помогает, если завис звук. Tuna после перезагрузки поднимется сам.")
                .setPositiveButton("Перезагрузить", (d, which) -> restartStation())
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void restartStation() {
        if (restartButton != null) restartButton.setEnabled(false);
        setStatus("Перезагружаю…", COLOR_ACTIVE);
        executor.execute(() -> {
            try {
                JarvisApi.post(base, user, pass, cookie, "/api/standalone/reboot", new JSONObject());
                runOnUiThread(() -> {
                    setStatus("Колонка перезагружается…", COLOR_ACTIVE);
                    Toast.makeText(this, "Колонка перезагружается. Подожди ~1 минуту.", Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                final String error = message;
                runOnUiThread(() -> {
                    if (restartButton != null) restartButton.setEnabled(true);
                    setStatus("Ошибка", COLOR_BAD);
                    Toast.makeText(this, "Не удалось перезагрузить: " + error, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private final RecognitionListener recognitionListener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int eventType, Bundle params) { }

        @Override public void onPartialResults(Bundle partialResults) {
            ArrayList<String> partial = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (partial != null && !partial.isEmpty()) {
                final String p = partial.get(0);
                lastPartial = p;
                runOnUiThread(() -> textInput.setText(join(dictation, p)));
            }
        }

        @Override public void onError(int error) {
            listening = false;
            if (finishing) {
                completeFinish();
                return;
            }
            if (!recording) return;
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                if (!lastPartial.isEmpty()) {
                    dictation = join(dictation, lastPartial);
                    lastPartial = "";
                    final String shown = dictation;
                    runOnUiThread(() -> textInput.setText(shown));
                }
                emptyRetries++;
                if (emptyRetries > 20) {
                    recording = false;
                    runOnUiThread(() -> {
                        micButton.setText("🎤");
                        setStatus("Готов", COLOR_IDLE);
                    });
                } else {
                    handler.postDelayed(BridgeActivity.this::startSegment, 400);
                }
            } else {
                recording = false;
                finishing = false;
                runOnUiThread(() -> {
                    micButton.setText("🎤");
                    setStatus("Не расслышал", COLOR_BAD);
                    Toast.makeText(BridgeActivity.this, "Голосовой ввод прервался", Toast.LENGTH_SHORT).show();
                });
            }
        }

        @Override public void onResults(Bundle results) {
            listening = false;
            ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            String text = (matches != null && !matches.isEmpty()) ? matches.get(0) : "";
            if (text.isEmpty()) text = lastPartial;
            text = SpeechDictionary.applyHotwords(prefs, text);
            lastPartial = "";
            if (!text.isEmpty()) {
                dictation = join(dictation, text);
                emptyRetries = 0;
                final String shown = dictation;
                runOnUiThread(() -> textInput.setText(shown));
            }
            if (finishing) {
                completeFinish();
            } else if (recording) {
                handler.postDelayed(BridgeActivity.this::startSegment, 300);
            }
        }
    };

    private void startDictation() {
        if (recording || finishing || yandexRecording) return;
        if (prefs.getBoolean("yandex_stt_enabled", true) && !prefs.getString("yandex_api_key", "").isEmpty()) {
            startYandexRecording();
            return;
        }
        startAndroidDictation();
    }

    private void startYandexRecording() {
        if (yandexRecording || recording || finishing) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(min, 16000 * 2 * 2);
        try {
            audioRecord = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
        } catch (Exception e) {
            audioRecord = null;
        }
        if (audioRecord == null || audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            if (audioRecord != null) audioRecord.release();
            audioRecord = null;
            setStatus("Ошибка", COLOR_BAD);
            Toast.makeText(this, "Не удалось открыть микрофон", Toast.LENGTH_SHORT).show();
            return;
        }
        pcmBuffer = new ByteArrayOutputStream();
        yandexRecording = true;
        micButton.setText("⏹");
        setStatus("Слушаю… (Yandex)", COLOR_BAD);
        try {
            audioRecord.startRecording();
        } catch (Exception e) {
            yandexRecording = false;
            audioRecord.release();
            audioRecord = null;
            micButton.setText("🎤");
            setStatus("Ошибка", COLOR_BAD);
            Toast.makeText(this, "Не удалось начать запись", Toast.LENGTH_SHORT).show();
            return;
        }
        final AudioRecord rec = audioRecord;
        final ByteArrayOutputStream buffer = pcmBuffer;
        recordThread = new Thread(() -> {
            byte[] part = new byte[4096];
            while (yandexRecording) {
                int n = rec.read(part, 0, part.length);
                if (n < 0) break;
                if (n > 0) {
                    synchronized (buffer) {
                        buffer.write(part, 0, n);
                    }
                }
            }
        }, "yandex-stt-record");
        recordThread.start();
        handler.removeCallbacks(yandexLimitRunnable);
        handler.postDelayed(yandexLimitRunnable, 300000L);
    }

    private void onYandexRecordLimit() {
        if (!yandexRecording) return;
        Toast.makeText(this, "Лимит записи — 5 минут, отправляю.", Toast.LENGTH_SHORT).show();
        finishYandexRecording();
    }

    private void finishYandexRecording() {
        if (!yandexRecording) return;
        yandexRecording = false;
        handler.removeCallbacks(yandexLimitRunnable);
        micButton.setText("🎤");
        setStatus("Распознаю…", COLOR_ACTIVE);
        AudioRecord rec = audioRecord;
        audioRecord = null;
        if (rec != null) {
            try { rec.stop(); } catch (Exception ignored) {}
        }
        Thread thread = recordThread;
        recordThread = null;
        if (thread != null) {
            try { thread.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        byte[] pcm = new byte[0];
        ByteArrayOutputStream buffer = pcmBuffer;
        pcmBuffer = null;
        if (buffer != null) {
            synchronized (buffer) {
                pcm = buffer.toByteArray();
            }
        }
        if (rec != null) {
            try { rec.release(); } catch (Exception ignored) {}
        }
        if (pcm.length == 0) {
            setStatus("Не расслышал", COLOR_BAD);
            return;
        }
        final String key = prefs.getString("yandex_api_key", "");
        if (key.isEmpty()) {
            setStatus("Ошибка", COLOR_BAD);
            return;
        }
        final String prefix = textInput.getText().toString().trim();
        final byte[] audio = pcm;
        executor.execute(() -> {
            try {
                String text = YandexApi.recognize(key, audio);
                final String recognized = text == null ? "" : SpeechDictionary.applyHotwords(prefs, text.trim());
                runOnUiThread(() -> {
                    if (recognized.isEmpty()) {
                        setStatus("Не расслышал", COLOR_BAD);
                        return;
                    }
                    String full = prefix.isEmpty() ? recognized : prefix + " " + recognized;
                    textInput.setText(full);
                    send(full);
                    textInput.setText("");
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                final String error = message;
                runOnUiThread(() -> {
                    setStatus("Ошибка", COLOR_BAD);
                    Toast.makeText(BridgeActivity.this, "Yandex STT: " + error, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void startAndroidDictation() {
        if (recording || finishing || yandexRecording) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            return;
        }
        recording = true;
        listening = false;
        finishing = false;
        emptyRetries = 0;
        lastPartial = "";
        dictation = textInput.getText().toString().trim();
        micButton.setText("⏹");
        setStatus("Слушаю…", COLOR_BAD);
        startSegment();
    }

    private void startSegment() {
        if (!recording || listening || finishing) return;
        listening = true;
        lastPartial = "";
        try {
            speechRecognizer.startListening(speechIntent);
        } catch (Exception e) {
            listening = false;
            recording = false;
            micButton.setText("🎤");
            setStatus("Ошибка", COLOR_BAD);
            Toast.makeText(this, "Голосовой ввод недоступен — напиши текст", Toast.LENGTH_LONG).show();
        }
    }

    private void finishDictation() {
        if (!recording && !listening) return;
        recording = false;
        finishing = true;
        micButton.setText("🎤");
        setStatus("Обрабатываю…", COLOR_ACTIVE);
        if (listening) {
            try {
                speechRecognizer.stopListening();
            } catch (Exception ignored) {
            }
        }
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(this::completeFinish, 1200);
    }

    private void completeFinish() {
        if (!finishing) return;
        finishing = false;
        listening = false;
        handler.removeCallbacksAndMessages(null);
        String text = join(dictation, lastPartial);
        dictation = "";
        lastPartial = "";
        if (!text.isEmpty()) {
            textInput.setText(text);
            send(text);
            textInput.setText("");
        } else {
            setStatus("Готов", COLOR_IDLE);
        }
    }

    private String join(String base, String part) {
        String a = base == null ? "" : base.trim();
        String b = part == null ? "" : part.trim();
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + " " + b;
    }

    private String sendToJarvis(String text, boolean speakOnStation) throws Exception {
        JSONObject body = new JSONObject().put("text", text).put("speak", speakOnStation).put("wait", true);
        Exception lastError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return JarvisApi.postWait(base, user, pass, cookie, "/api/say", body);
            } catch (Exception e) {
                lastError = e;
                String message = e.getMessage() == null ? "" : e.getMessage();
                if (!message.contains("HTTP 503") || attempt == 2) throw e;
                runOnUiThread(() -> setStatus("Сервер занят, повторяю…", COLOR_ACTIVE));
                try {
                    Thread.sleep(1500L * (attempt + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw lastError == null ? new Exception("Пустой ответ") : lastError;
    }

    private boolean needsContacts(String text) {
        if (text == null) return false;
        String n = text.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е').trim();
        if (!n.startsWith("позвони ") && !n.startsWith("набери ")) return false;
        String arg = n.substring(n.indexOf(' ') + 1).trim();
        return !arg.matches(".*\\d{4,}.*");
    }

    private void send(String text) {
        String n = text == null ? "" : text.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е').trim();
        if ((n.startsWith("позвони ") || n.startsWith("набери ")) && !n.contains("на телефон")) {
            java.util.ArrayList<String> missing = new java.util.ArrayList<>();
            if (needsContacts(text)
                    && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.READ_CONTACTS);
            }
            if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.CALL_PHONE);
            }
            if (!missing.isEmpty()) {
                pendingContactsText = text;
                requestPermissions(missing.toArray(new String[0]), 54);
                return;
            }
        }
        String local = PhoneActions.handleLocal(this, text);
        if (local != null) {
            addBubble(true, text);
            addBubble(false, local);
            setStatus("Готово", COLOR_IDLE);
            if (speakToggle.isChecked()) speakPhone(local);
            if (stationSpeakToggle.isChecked()) {
                final String localResponse = local;
                executor.execute(() -> {
                    try {
                        sendToJarvis("произнеси: " + localResponse, true);
                    } catch (Exception ignored) {
                    }
                });
            }
            return;
        }
        addBubble(true, text);
        setStatus("Джарвис думает…", COLOR_ACTIVE);
        final boolean speakOnStation = stationSpeakToggle.isChecked();
        executor.execute(() -> {
            try {
                String response = sendToJarvis(text, speakOnStation);
                JSONObject obj = new JSONObject(response);
                String reply = obj.optString("reply", "");
                if (reply.isEmpty()) reply = obj.optString("answer", obj.optString("text", ""));
                final String answer = reply.isEmpty() ? "Готово." : reply;
                runOnUiThread(() -> {
                    addBubble(false, answer);
                    setStatus("Готово", COLOR_IDLE);
                    if (speakToggle.isChecked()) speakPhone(answer);
                });
            } catch (Exception e) {
                String message = e.getMessage();
                if (message == null || message.isEmpty()) message = e.getClass().getSimpleName();
                final String error = message;
                final String toast = error.contains("HTTP 503")
                        ? "Сервер временно занят (503). Попробуй ещё раз."
                        : "Ошибка: " + error;
                runOnUiThread(() -> {
                    setStatus("Ошибка", COLOR_BAD);
                    Toast.makeText(BridgeActivity.this, toast, Toast.LENGTH_LONG).show();
                    if (textInput.getText().toString().trim().isEmpty()) textInput.setText(text);
                });
            }
        });
    }

    private void speakPhone(String text) {
        String spoken = SpeechDictionary.applyPronunciations(prefs, text);
        String provider = prefs.getString("phone_voice_provider", "android");
        if ("elevenlabs".equals(provider) && speakWithElevenLabs(spoken)) return;
        if ("yandex".equals(provider) && speakWithYandex(spoken)) return;
        if (tts != null) tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "jarvis");
    }

    private void addBubble(boolean me, String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(14);
        view.setTextColor(me ? 0xFFFFE8D6 : 0xFFE8E8E8);
        view.setBackgroundResource(me ? R.drawable.bubble_user : R.drawable.bubble_assistant);
        int pad = dp(12);
        view.setPadding(pad, dp(8), pad, dp(8));
        view.setMaxWidth(dp(280));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = me ? Gravity.END : Gravity.START;
        lp.setMargins(0, dp(8), 0, 0);
        view.setLayoutParams(lp);
        transcript.addView(view);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void setStatus(String text, int color) {
        statusText.setText(text);
        orb.setTextColor(color);
        pulseOrb(color == COLOR_IDLE ? 2200 : 800);
    }

    private void pulseOrb(int speed) {
        if (orbAnim != null) orbAnim.cancel();
        orb.setScaleX(1f);
        orb.setScaleY(1f);
        orbAnim = ValueAnimator.ofFloat(1f, 1.22f);
        orbAnim.setDuration(speed);
        orbAnim.setRepeatCount(ValueAnimator.INFINITE);
        orbAnim.setRepeatMode(ValueAnimator.REVERSE);
        orbAnim.addUpdateListener(a -> {
            float value = (Float) a.getAnimatedValue();
            orb.setScaleX(value);
            orb.setScaleY(value);
        });
        orbAnim.start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_AUDIO && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startDictation();
        }
        if (requestCode == 54) {
            String pending = pendingContactsText;
            pendingContactsText = null;
            if (pending != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                send(pending);
            } else {
                Toast.makeText(this, "Без доступа к контактам звонок по имени невозможен", Toast.LENGTH_LONG).show();
            }
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    private int dp(int value) {
        return (int) (getResources().getDisplayMetrics().density * value);
    }

    @Override
    protected void onDestroy() {
        if (orbAnim != null) orbAnim.cancel();
        yandexRecording = false;
        handler.removeCallbacksAndMessages(null);
        if (audioRecord != null) {
            try { audioRecord.stop(); } catch (Exception ignored) {}
            try { audioRecord.release(); } catch (Exception ignored) {}
            audioRecord = null;
        }
        stopAudio();
        if (speechRecognizer != null) speechRecognizer.destroy();
        if (tts != null) tts.shutdown();
        executor.shutdownNow();
        super.onDestroy();
    }
}
