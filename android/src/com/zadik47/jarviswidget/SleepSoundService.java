package com.zadik47.jarviswidget;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.Random;

/** Local sleep sounds: rain or white noise, with a timer and gentle fade-out. */
public class SleepSoundService extends Service {
    static final String ACTION_START = "com.zadik47.jarviswidget.SLEEP_START";
    static final String ACTION_STOP = "com.zadik47.jarviswidget.SLEEP_STOP";
    static final String EXTRA_KIND = "kind";
    static final String EXTRA_MINUTES = "minutes";
    private static final int CHANNEL_ID = 7101;
    private static final int NOTIFICATION_ID = 7102;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private AudioTrack track;
    private Thread audioThread;
    private String kind = "rain";

    static void start(Context context, String kind, int minutes) {
        Intent intent = new Intent(context, SleepSoundService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_MINUTES, Math.max(1, minutes));
        context.startForegroundService(intent);
    }

    static void stop(Context context) {
        Intent intent = new Intent(context, SleepSoundService.class).setAction(ACTION_STOP);
        context.startForegroundService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel("jarvis_sleep",
                    "Jarvis: сон и белый шум", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Дождь или белый шум с таймером");
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSound();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            kind = intent.getStringExtra(EXTRA_KIND);
            if (!"white".equals(kind)) kind = "rain";
            int minutes = intent.getIntExtra(EXTRA_MINUTES, 30);
            startSound(minutes);
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    private void startSound(int minutes) {
        if (running) {
            stopAudioThread();
        }
        startForeground(NOTIFICATION_ID, notification(minutes));
        running = true;
        audioThread = new Thread(this::playLoop, "jarvis-sleep-audio");
        audioThread.start();
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(() -> new Thread(this::fadeAndStop, "jarvis-sleep-fade").start(), Math.max(1, minutes) * 60_000L);
    }

    private void playLoop() {
        int sampleRate = 48000;
        int minBuffer = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferSamples = Math.max(2048, minBuffer / 2);
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(minBuffer, bufferSamples * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        track.play();
        Random random = new Random();
        short[] buffer = new short[bufferSamples];
        double low = 0;
        while (running) {
            for (int i = 0; i < buffer.length; i++) {
                double white = random.nextDouble() * 2 - 1;
                double value;
                if ("white".equals(kind)) {
                    value = white * 0.22;
                } else {
                    low += 0.04 * (white - low);
                    value = low * 1.7;
                    if (random.nextDouble() < 0.0004) value += (random.nextDouble() * 2 - 1) * 0.5;
                }
                int sample = (int) Math.max(-1, Math.min(1, value)) * 32767;
                buffer[i] = (short) sample;
            }
            if (!running) break;
            track.write(buffer, 0, buffer.length);
        }
        releaseTrack();
    }

    private void fadeAndStop() {
        if (!running) return;
        // About 20 seconds of gentle fade before stopping.
        final int steps = 20;
        for (int i = 0; i < steps && running; i++) {
            try {
                track.setVolume(1f - (i + 1f) / steps);
                Thread.sleep(1000);
            } catch (Exception ignored) {
                break;
            }
        }
        stopSound();
    }

    private void stopAudioThread() {
        running = false;
        if (audioThread != null) {
            audioThread.interrupt();
            audioThread = null;
        }
        releaseTrack();
    }

    private void releaseTrack() {
        try {
            if (track != null) {
                track.stop();
                track.release();
            }
        } catch (Exception ignored) {
        }
        track = null;
    }

    private void stopSound() {
        handler.removeCallbacksAndMessages(null);
        stopAudioThread();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private Notification notification(int minutes) {
        Intent open = new Intent(this, BridgeActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 711, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stop = new Intent(this, SleepSoundService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 712, stop,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "jarvis_sleep")
                : new Notification.Builder(this);
        String title = "white".equals(kind) ? "Jarvis · Белый шум" : "Jarvis · Дождь";
        builder.setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(title)
                .setContentText("Таймер: " + minutes + " мин")
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Выключить", stopPi).build());
        return builder.build();
    }

    @Override
    public void onDestroy() {
        stopAudioThread();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
