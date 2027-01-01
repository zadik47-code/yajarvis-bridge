package com.zadik47.jarviswidget;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.speech.tts.TextToSpeech;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FindPhoneService extends Service {
    public static final int PORT = 8765;
    private static final String CHANNEL_ID = "jarvis_find_phone";
    private static final int NOTIFICATION_ID = 4102;
    private static final String PREFS = JarvisWidgetProvider.PREFS_NAME;

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread serverThread;
    private MediaPlayer ringPlayer;
    private Vibrator vibrator;
    private PowerManager.WakeLock wakeLock;
    private Thread journalThread;
    private long lastJournalId = -1;
    private TextToSpeech actionTts;
    private boolean actionTtsReady = false;
    private WindowManager actionWindowManager;
    private View actionOverlay;
    private final Handler handler = new Handler(Looper.getMainLooper());

    public static String ensureToken(SharedPreferences prefs) {
        String token = prefs.getString("find_token", "");
        if (token == null || token.trim().isEmpty()) {
            byte[] bytes = new byte[12];
            new SecureRandom().nextBytes(bytes);
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) sb.append(String.format("%02x", b));
            token = sb.toString();
            prefs.edit().putString("find_token", token).apply();
        }
        return token;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        SharedPreferences prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        ensureToken(prefs);
        createChannel();
        createActionChannel();
        actionTts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && actionTts != null) {
                try {
                    actionTts.setLanguage(new Locale("ru", "RU"));
                    actionTtsReady = true;
                } catch (Exception ignored) {
                }
            }
        });
        startForeground(NOTIFICATION_ID, buildNotification());
        prefs.edit().putBoolean("find_server_running", true).apply();
        addActionOverlay();
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:findphone");
                wakeLock.acquire();
            }
        } catch (Exception ignored) {
        }
        running = true;
        serverThread = new Thread(this::serve, "jarvis-find-server");
        serverThread.start();
        journalThread = new Thread(this::pollJournal, "jarvis-find-journal");
        journalThread.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Jarvis Bridge: поиск телефона", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Локальная служба, которая звонит на телефон по команде со Станции");
            nm.createNotificationChannel(channel);
        }
    }

    private void createActionChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel channel = new NotificationChannel("jarvis_phone_actions", "Jarvis: сообщения на телефон", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("Команды со Станции: сказать, показать уведомление, открыть ссылку");
            nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 44, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("Jarvis Bridge")
                .setContentText("Служба «Найди телефон» включена")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void addActionOverlay() {
        if (!Settings.canDrawOverlays(this) || actionOverlay != null) return;
        try {
            actionWindowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (actionWindowManager == null) return;
            actionOverlay = new View(this);
            actionOverlay.setBackgroundColor(0x01000000);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    2, 2,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            actionWindowManager.addView(actionOverlay, lp);
        } catch (Exception ignored) {
            actionOverlay = null;
        }
    }

    private boolean canLaunchFromBackground() {
        return Settings.canDrawOverlays(this) && actionOverlay != null;
    }

    private void serve() {
        try {
            serverSocket = new ServerSocket(PORT);
            serverSocket.setReuseAddress(true);
            while (running) {
                try {
                    Socket client = serverSocket.accept();
                    client.setSoTimeout(3000);
                    handle(client);
                } catch (Exception ignored) {
                    if (running) {
                        // A client that dropped off must not stop the listener.
                    }
                }
            }
        } catch (Exception e) {
            SharedPreferences prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            prefs.edit().putBoolean("find_server_running", false).apply();
            handler.post(this::stopSelf);
        }
    }

    private void handle(Socket client) {
        try (Socket socket = client) {
            String requestLine = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8)).readLine();
            if (requestLine == null) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2 || !"GET".equals(parts[0])) {
                respond(socket, 405, "{\"error\":\"method_not_allowed\"}");
                return;
            }
            String path = parts[1];
            if (path.startsWith("/health")) {
                respond(socket, 200, "{\"ok\":true,\"service\":\"jarvis-find-phone\"}");
                return;
            }
            if (!path.startsWith("/find") && !path.startsWith("/app")) {
                respond(socket, 404, "{\"error\":\"not_found\"}");
                return;
            }
            String token = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("find_token", "");
            String supplied = queryParam(path, "token");
            if (token == null || token.isEmpty() || !token.equals(supplied)) {
                respond(socket, 403, "{\"error\":\"forbidden\"}");
                return;
            }
            if (path.startsWith("/app")) {
                String name = queryParam(path, "name");
                boolean found = PhoneActions.canOpenApp(this, name);
                respond(socket, 200, "{\"ok\":true,\"app\":" + found + "}");
                return;
            }
            handler.post(this::ringPhone);
            respond(socket, 200, "{\"ok\":true}");
        } catch (Exception ignored) {
        }
    }

    private void pollJournal() {
        while (running) {
            boolean found = false;
            try {
                SharedPreferences prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                String base = prefs.getString("base_url", "");
                String cookie = prefs.getString("cookie", "");
                if (!base.isEmpty() && !cookie.isEmpty()) {
                    String body = JarvisApi.get(base,
                            prefs.getString("basic_user", "jarvis"),
                            prefs.getString("basic_pass", ""),
                            cookie, "/api/journal");
                    JSONObject root = new JSONObject(body);
                    JSONArray items = root.optJSONArray("items");
                    if (items != null) {
                        long maxId = 0L;
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject it = items.optJSONObject(i);
                            if (it != null) maxId = Math.max(maxId, it.optLong("id", -1));
                        }
                        // Journal IDs start from 1 again after a jarvisd restart.
                        if (lastJournalId > 0 && maxId < lastJournalId) {
                            lastJournalId = 0;
                        }
                        boolean baseline = lastJournalId < 0;
                        if (maxId < lastJournalId) maxId = lastJournalId;
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject item = items.optJSONObject(i);
                            if (item == null) continue;
                            long id = item.optLong("id", -1);
                            if (id < 0) continue;
                            if (!baseline && id > lastJournalId) {
                                String text = item.optString("text", "");
                                String answer = item.optString("answer", "");
                                if (answer.startsWith("JB|")) {
                                    processMarker(answer);
                                } else if (processUserAction(text)) {
                                    // handled directly; the plugin still answers for voice.
                                } else if (isFindCommand(text)
                                        || isFindCommand(answer)) {
                                    found = true;
                                }
                            }
                            if (id > maxId) maxId = id;
                        }
                        lastJournalId = maxId;
                    } else if (lastJournalId < 0) {
                        lastJournalId = 0;
                    }
                }
            } catch (Exception ignored) {
            }
            if (found) handler.post(this::ringPhone);
            try {
                Thread.sleep(3000L);
            } catch (InterruptedException interrupted) {
                break;
            }
        }
    }

    private boolean isFindCommand(String text) {
        if (text == null) return false;
        String n = text.toLowerCase(Locale.forLanguageTag("ru"))
                .replace('ё', 'е')
                .replaceAll("[^a-zа-я0-9 ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return n.contains("найди телефон")
                || n.contains("найди мой телефон")
                || n.contains("где телефон")
                || n.contains("поищи телефон");
    }

    private boolean processUserAction(String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        String text = raw.trim();
        String n = text.toLowerCase(Locale.forLanguageTag("ru"))
                .replace('ё', 'е')
                .replaceAll("[^a-zа-я0-9 ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (n.startsWith("включи дождь") || n.startsWith("включи белый шум")
                || n.equals("включи шум") || n.startsWith("включи шум ")) {
            boolean white = n.contains("белый");
            int minutes = PhoneActions.parseSleepMinutes(n);
            SleepSoundService.start(this, white ? "white" : "rain", minutes);
            return true;
        }
        if (n.startsWith("выключи дождь") || n.startsWith("выключи белый шум")
                || n.startsWith("выключи шум") || n.startsWith("останови дождь")
                || n.startsWith("останови шум")) {
            SleepSoundService.stop(this);
            return true;
        }
        if (n.equals("статус") || n.equals("статус телефона") || n.equals("мой статус")) {
            handler.post(this::sendPhoneStatus);
            return true;
        }
        if (n.contains("включи фонарик") || (n.contains("фонарик") && n.contains("включ"))) {
            handler.post(() -> {
                String result = PhoneActions.setTorch(this, true);
                if (result.startsWith("Нет ") || result.startsWith("Не ")) postActionNotification(result);
            });
            return true;
        }
        if (n.contains("выключи фонарик") || (n.contains("фонарик") && (n.contains("выключ") || n.contains("отключ")))) {
            handler.post(() -> {
                String result = PhoneActions.setTorch(this, false);
                if (result.startsWith("Нет ") || result.startsWith("Не ")) postActionNotification(result);
            });
            return true;
        }
        Matcher m = Pattern.compile("(?iu)(?:^|\\s)скажи\\s+(?:на|в)\\s+телефоне[\\s,.:;!?\\-—]+(.+)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty()) {
                handler.post(() -> sayOnPhone(arg));
                return true;
            }
        }
        m = Pattern.compile("(?iu)(?:^|\\s)покажи\\s+(?:на\\s+телефоне\\s+)?уведомление[\\s,.:;!?\\-—]+(.+)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty()) {
                handler.post(() -> postActionNotification(arg));
                return true;
            }
        }
        m = Pattern.compile("(?iu)(?:^|\\s)открой\\s+(?:(?:на|в)\\s+телефоне\\s+)?(?:канал|ютуб\\s+канал|youtube\\s+канал)[\\s,.:;!?\\-—]+(.+)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty()) {
                handler.post(() -> {
                    if (!canLaunchFromBackground()) {
                        postActionNotification("Разреши «Поверх других окон» — иначе Android не даёт открывать приложения со Станции.");
                        return;
                    }
                    String result = PhoneActions.openTarget(this, "канал " + arg);
                    if (result.startsWith("Не ")) postActionNotification(result);
                });
                return true;
            }
        }
        m = Pattern.compile("(?iu)(?:^|\\s)(?:позвони|набери)\\s+(?:на\\s+телефоне\\s+|в\\s+телефоне\\s+)?(.+)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty() && !arg.toLowerCase(Locale.forLanguageTag("ru")).contains("телефон")) {
                handler.post(() -> {
                    if (!canLaunchFromBackground()) {
                        postActionNotification("Разреши «Поверх других окон» — иначе Android не даёт звонить со Станции.");
                        return;
                    }
                    String result = PhoneActions.handleLocal(this, "позвони " + arg);
                    if (result != null && (result.startsWith("Нужно") || result.startsWith("Контакт не найден"))) {
                        postActionNotification(result);
                    }
                });
                return true;
            }
        }
        m = Pattern.compile("(?iu)(?:^|\\s)открой\\s+(?:youtube|ютуб)\\s+(?:с\\s+канал(?:а|ом)?|канал)[\\s,.:;!?\\-—]+(.+)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty()) {
                handler.post(() -> {
                    if (!canLaunchFromBackground()) {
                        postActionNotification("Разреши «Поверх других окон» — иначе Android не даёт открывать приложения со Станции.");
                        return;
                    }
                    String result = PhoneActions.openTarget(this, "канал " + arg);
                    if (result.startsWith("Не ")) postActionNotification(result);
                });
                return true;
            }
        }
        m = Pattern.compile("(?iu)(?:^|\\s)(?:открой|запусти)\\s+(?:приложение|app)\\s+[\\s,.:;!?\\-—]*([^\\s].*)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty()) {
                handler.post(() -> {
                    if (!canLaunchFromBackground()) {
                        postActionNotification("Разреши «Поверх других окон» — иначе Android не даёт открывать приложения со Станции.");
                        return;
                    }
                    String result = PhoneActions.openTarget(this, arg);
                    if (result.startsWith("Не ")) postActionNotification(result);
                });
                return true;
            }
        }
        m = Pattern.compile("(?iu)(?:^|\\s)открой\\s+(?:на|в)\\s+телефоне[\\s,.:;!?\\-—]+(.+)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty()) {
                handler.post(() -> {
                    if (!canLaunchFromBackground()) {
                        postActionNotification("Разреши «Поверх других окон» — иначе Android не даёт открывать приложения со Станции.");
                        return;
                    }
                    String result = PhoneActions.openTarget(this, arg);
                    if (result.startsWith("Не ")) postActionNotification(result);
                });
                return true;
            }
        }
        m = Pattern.compile("(?iu)(?:^|\\s)(?:открой|запусти)\\s+(.+)$").matcher(text);
        if (m.find()) {
            final String arg = m.group(1).trim();
            if (!arg.isEmpty()) {
                handler.post(() -> {
                    if (!canLaunchFromBackground()) {
                        postActionNotification("Разреши «Поверх других окон» — иначе Android не даёт открывать приложения со Станции.");
                        return;
                    }
                    PhoneActions.openInstalledApp(this, arg);
                });
                return true;
            }
        }
        return false;
    }

    private void sendPhoneStatus() {
        new Thread(() -> {
            try {
                SharedPreferences prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                String base = prefs.getString("base_url", "");
                String cookie = prefs.getString("cookie", "");
                if (base.isEmpty() || cookie.isEmpty()) return;
                String status = PhoneActions.phoneStatus(this);
                if (status.isEmpty()) return;
                JarvisApi.post(base, prefs.getString("basic_user", "jarvis"),
                        prefs.getString("basic_pass", ""), cookie, "/api/say",
                        new JSONObject().put("text", "скажи статус: " + status).put("speak", true));
            } catch (Exception ignored) {
            }
        }, "jarvis-status-upload").start();
    }

    private void processMarker(String marker) {
        String[] parts = marker.split("\\|", 3);
        if (parts.length < 2) return;
        String action = parts.length > 1 ? parts[1] : "";
        String arg = parts.length > 2 ? parts[2] : "";
        if ("find".equals(action)) {
            handler.post(this::ringPhone);
        } else if ("say".equals(action)) {
            handler.post(() -> sayOnPhone(arg));
        } else if ("notify".equals(action)) {
            handler.post(() -> postActionNotification(arg));
        } else if ("open".equals(action)) {
            handler.post(() -> {
                if (!canLaunchFromBackground()) {
                    postActionNotification("Разреши «Поверх других окон» — иначе Android не даёт открывать приложения со Станции.");
                    return;
                }
                String result = PhoneActions.openTarget(this, arg);
                if (result.startsWith("Не ")) postActionNotification(result);
            });
        } else if ("flash".equals(action)) {
            handler.post(() -> {
                String result = PhoneActions.setTorch(this, !"off".equals(arg));
                if (result.startsWith("Нет " ) || result.startsWith("Не ")) postActionNotification(result);
            });
        }
    }

    private void sayOnPhone(String text) {
        if (text == null || text.trim().isEmpty()) return;
        if (actionTtsReady && actionTts != null) {
            actionTts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, null, "jarvis_phone_say");
        } else {
            postActionNotification(text.trim());
        }
    }

    private void postActionNotification(String text) {
        if (text == null || text.trim().isEmpty()) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "jarvis_phone_actions")
                : new Notification.Builder(this);
        Intent open = new Intent(this, BridgeActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 45, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        builder.setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("Jarvis")
                .setContentText(text.trim())
                .setStyle(new Notification.BigTextStyle().bigText(text.trim()))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(Notification.PRIORITY_HIGH);
        try {
            nm.notify(4103, builder.build());
        } catch (Exception ignored) {
        }
    }

    private String queryParam(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return "";
        String[] pairs = path.substring(q + 1).split("&");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            if (key.equals(k)) {
                String value = eq < 0 ? "" : pair.substring(eq + 1);
                try {
                    return URLDecoder.decode(value, "UTF-8");
                } catch (Exception e) {
                    return value;
                }
            }
        }
        return "";
    }

    private void respond(Socket socket, int status, String body) {
        try {
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            String reason = status == 200 ? "OK" : status == 403 ? "Forbidden" : status == 404 ? "Not Found" : "Error";
            String headers = "HTTP/1.1 " + status + " " + reason + "\r\n"
                    + "Content-Type: application/json; charset=utf-8\r\n"
                    + "Content-Length: " + data.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(headers.getBytes(StandardCharsets.UTF_8));
            out.write(data);
            out.flush();
        } catch (Exception ignored) {
        }
    }

    private void ringPhone() {
        stopRinging();
        Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (uri != null) {
            try {
                ringPlayer = new MediaPlayer();
                ringPlayer.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
                ringPlayer.setDataSource(this, uri);
                ringPlayer.setLooping(true);
                ringPlayer.prepare();
                ringPlayer.start();
            } catch (Exception e) {
                if (ringPlayer != null) {
                    try { ringPlayer.release(); } catch (Exception ignored) {}
                    ringPlayer = null;
                }
            }
        }
        try {
            vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 600, 600}, 0));
                } else {
                    vibrator.vibrate(new long[]{0, 600, 600}, 0);
                }
            }
        } catch (Exception ignored) {
        }
        handler.postDelayed(this::stopRinging, 30000);
    }

    private void stopRinging() {
        if (ringPlayer != null) {
            try { ringPlayer.stop(); } catch (Exception ignored) {}
            try { ringPlayer.release(); } catch (Exception ignored) {}
            ringPlayer = null;
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) {}
            vibrator = null;
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        stopRinging();
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (Exception ignored) {}
            serverSocket = null;
        }
        if (serverThread != null) serverThread.interrupt();
        if (journalThread != null) journalThread.interrupt();
        if (wakeLock != null) {
            try { if (wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
            wakeLock = null;
        }
        if (actionTts != null) {
            try { actionTts.shutdown(); } catch (Exception ignored) {}
            actionTts = null;
        }
        if (actionOverlay != null && actionWindowManager != null) {
            try { actionWindowManager.removeView(actionOverlay); } catch (Exception ignored) {}
            actionOverlay = null;
        }
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("find_server_running", false).apply();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
