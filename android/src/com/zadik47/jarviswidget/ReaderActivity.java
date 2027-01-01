package com.zadik47.jarviswidget;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Reads shared text on the phone with pause/resume and progress. */
public class ReaderActivity extends Activity {
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private boolean playing = false;
    private boolean paused = false;
    private int index = 0;
    private List<String> chunks = new ArrayList<>();
    private SharedPreferences prefs;

    private TextView titleView;
    private TextView statusView;
    private TextView previewView;
    private ProgressBar progressBar;
    private Button playButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, MODE_PRIVATE);
        String text = incomingText(getIntent());
        if (text == null || text.trim().isEmpty()) {
            finish();
            return;
        }
        text = text.trim();
        setContentView(R.layout.activity_reader);
        UiInsets.apply(this, R.id.reader_root);
        titleView = findViewById(R.id.reader_title);
        statusView = findViewById(R.id.reader_status);
        previewView = findViewById(R.id.reader_preview);
        progressBar = findViewById(R.id.reader_progress);
        playButton = findViewById(R.id.reader_play);
        Button stopButton = findViewById(R.id.reader_stop);

        String oneLine = text.replaceAll("\\s+", " ");
        titleView.setText(oneLine.length() > 100 ? oneLine.substring(0, 100) + "…" : oneLine);
        previewView.setText(text);
        chunks = splitChunks(text);
        updateUi();
        playButton.setOnClickListener(v -> toggle());
        stopButton.setOnClickListener(v -> stopReading());

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                try {
                    tts.setLanguage(new Locale("ru", "RU"));
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) {
                            runOnUiThread(() -> updateUi());
                        }
                        @Override public void onDone(String id) {
                            runOnUiThread(() -> {
                                if (!playing) return;
                                index++;
                                if (index >= chunks.size()) {
                                    playing = false;
                                    paused = false;
                                    index = chunks.size();
                                    updateUi();
                                } else {
                                    speakCurrent();
                                }
                            });
                        }
                        @Override public void onError(String id) {
                            runOnUiThread(() -> {
                                playing = false;
                                paused = false;
                                updateUi();
                            });
                        }
                    });
                    ttsReady = true;
                    startReading();
                } catch (Exception ignored) {
                }
            }
        });
    }

    private String incomingText(Intent intent) {
        if (intent == null) return "";
        CharSequence value = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            value = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_PROCESS_TEXT.equals(intent.getAction())) {
            value = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        }
        return value == null ? "" : value.toString();
    }

    private List<String> splitChunks(String text) {
        List<String> out = new ArrayList<>();
        String[] paragraphs = text.split("\\n+");
        StringBuilder cur = new StringBuilder();
        for (String paragraph : paragraphs) {
            String[] sentences = paragraph.trim().split("(?<=[.!?…])\\s+");
            for (String sentence : sentences) {
                sentence = sentence.trim();
                if (sentence.isEmpty()) continue;
                if (cur.length() > 0 && cur.length() + sentence.length() + 1 > 350) {
                    out.add(cur.toString().trim());
                    cur.setLength(0);
                }
                if (sentence.length() > 350) {
                    if (cur.length() > 0) {
                        out.add(cur.toString().trim());
                        cur.setLength(0);
                    }
                    int start = 0;
                    while (start < sentence.length()) {
                        int end = Math.min(sentence.length(), start + 300);
                        if (end < sentence.length()) {
                            int space = sentence.lastIndexOf(' ', end);
                            if (space > start + 80) end = space;
                        }
                        out.add(sentence.substring(start, end).trim());
                        start = end;
                    }
                } else {
                    if (cur.length() > 0) cur.append(' ');
                    cur.append(sentence);
                }
            }
        }
        if (cur.length() > 0) out.add(cur.toString().trim());
        if (out.isEmpty()) out.add(text);
        return out;
    }

    private void toggle() {
        if (playing) {
            playing = false;
            paused = true;
            if (tts != null) tts.stop();
            updateUi();
        } else {
            startReading();
        }
    }

    private void startReading() {
        if (!ttsReady || chunks.isEmpty()) return;
        if (index >= chunks.size()) index = 0;
        playing = true;
        paused = false;
        speakCurrent();
    }

    private void speakCurrent() {
        if (!ttsReady || chunks.isEmpty() || index >= chunks.size()) return;
        String text = SpeechDictionary.applyPronunciations(prefs, chunks.get(index));
        try {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reader-" + index);
        } catch (Exception e) {
            playing = false;
            updateUi();
            return;
        }
        updateUi();
    }

    private void stopReading() {
        playing = false;
        paused = false;
        index = 0;
        if (tts != null) tts.stop();
        updateUi();
    }

    private void updateUi() {
        if (statusView == null) return;
        if (chunks.isEmpty()) {
            statusView.setText("Текст не найден");
            return;
        }
        int shown = Math.min(index, chunks.size());
        int pct = (int) Math.round(100.0 * shown / chunks.size());
        progressBar.setProgress(pct);
        statusView.setText(shown + " / " + chunks.size() + " · " + pct + "%");
        if (playButton != null) {
            playButton.setText(playing ? "⏸ Пауза" : (paused ? "▶ Продолжить" : "▶ Слушать"));
        }
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            try { tts.stop(); } catch (Exception ignored) {}
            try { tts.shutdown(); } catch (Exception ignored) {}
            tts = null;
        }
        super.onDestroy();
    }
}
