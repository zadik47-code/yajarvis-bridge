package com.zadik47.jarviswidget;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.StatFs;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.ContactsContract;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local phone commands and actions requested by the station. */
final class PhoneActions {
    private static final Pattern PHONE = Pattern.compile("(\\+?[0-9][0-9\\-() ]{4,})");
    private static final Pattern ALARM = Pattern.compile("(\\d{1,2})(?:[:. ](\\d{2}))?");
    private static final Pattern TIMER = Pattern.compile("(\\d+)\\s*(сек|секунд|сек\\.|мин|минут|час|часов)");
    private static final Pattern CHANNEL_RESULT = Pattern.compile(
            "\"channelRenderer\":\\{\"channelId\":\"([^\"]+)\".*?\"title\":\\{\"simpleText\":\"([^\"]+)\"",
            Pattern.DOTALL);

    private PhoneActions() {}

    static String handleLocal(Context context, String raw) {
        if (raw == null) return null;
        String n = raw.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е')
                .replaceAll("[,!?;]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (n.startsWith("джарвис ")) n = n.substring(8).trim();

        if (n.startsWith("позвони ") || n.startsWith("набери ")) {
            String arg = n.substring(n.indexOf(' ') + 1).trim();
            if (arg.contains("на телефон")) return null; // this is a station action, not a local dial
            Matcher m = PHONE.matcher(arg);
            String number;
            String shownName;
            if (m.find()) {
                number = m.group(1).replaceAll("[^0-9+]", "");
                shownName = number;
            } else {
                if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                    return "Нужно разрешение на контакты. Нажми «Разрешить контакты» в настройках.";
                }
                Contact contact = resolveContact(context, arg);
                if (contact == null) return "Контакт не найден: " + arg;
                number = contact.number;
                shownName = contact.name;
            }
            try {
                boolean direct = context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
                Intent i = new Intent(direct ? Intent.ACTION_CALL : Intent.ACTION_DIAL,
                        Uri.parse("tel:" + Uri.encode(number)));
                start(context, i);
                return direct ? "Звоню " + shownName + "." : "Нет разрешения на звонки — открываю набор номера.";
            } catch (Exception e) {
                return "Не удалось позвонить.";
            }
        }
        if (n.startsWith("будильник ") || n.startsWith("поставь будильник ")) {
            Matcher m = ALARM.matcher(n);
            if (!m.find()) return "Скажи время будильника, например «на 7:30».";
            int hour = Integer.parseInt(m.group(1));
            int minute = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (hour > 23 || minute > 59) return "Проверь время будильника.";
            try {
                Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, hour)
                        .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                start(context, i);
                return String.format(Locale.ROOT, "Будильник на %02d:%02d.", hour, minute);
            } catch (Exception e) {
                return "На телефоне нет приложения часов.";
            }
        }
        if (n.startsWith("таймер ") || n.startsWith("поставь таймер ")) {
            Matcher m = TIMER.matcher(n);
            if (!m.find()) return "Скажи, например, «таймер на 5 минут».";
            int value = Integer.parseInt(m.group(1));
            String unit = m.group(2);
            int seconds = unit.startsWith("час") ? value * 3600 : unit.startsWith("мин") ? value * 60 : value;
            if (seconds <= 0) return "Проверь длительность таймера.";
            try {
                Intent i = new Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis")
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
                start(context, i);
                return "Таймер на " + value + " " + unit + ".";
            } catch (Exception e) {
                return "На телефоне нет приложения часов.";
            }
        }
        if (n.equals("прочитай буфер") || n.equals("прочитай что я скопировал")
                || n.equals("что я скопировал") || n.equals("прочитай что скопировал")) {
            String text = readClipboard(context);
            return text.isEmpty() ? "Буфер пуст." : "В буфере: " + text;
        }
        String clipboardText = clipboardWriteArg(raw);
        if (clipboardText != null) {
            if (clipboardText.isEmpty()) return "Скажи, что положить в буфер.";
            setClipboard(context, clipboardText);
            return "Скопировал в буфер.";
        }
        if (n.equals("статус") || n.equals("статус телефона") || n.equals("мой статус")) {
            return phoneStatus(context);
        }
        if (n.startsWith("открой ") || n.startsWith("запусти ")) {
            String target = n.substring(n.indexOf(' ') + 1).trim();
            target = target.replaceFirst("^(на|в)\\s+телефоне\\s+", "");
            target = target.replaceFirst("^(?:приложение|app)\\s+", "");
            return openTarget(context, target);
        }
        if (n.contains("фонарик") || n.contains("вспышк")) {
            boolean on = !(n.startsWith("выключ") || n.startsWith("отключ") || n.startsWith("погас"));
            return setTorch(context, on);
        }
        return null;
    }

    static String openTarget(Context context, String target) {
        if (target == null) target = "";
        String t = target.trim().toLowerCase(Locale.forLanguageTag("ru"));
        t = t.replaceFirst("^(на|в)\\s+телефоне\\s+", "");
        t = t.replaceFirst("^(?:приложение|app)\\s+", "");
        Matcher ytChannel = Pattern.compile("(?iu)^(?:youtube|ютуб)\\s+(?:с\\s+канал(?:а|ом)?|канал)\\s+(.+)$").matcher(t);
        if (ytChannel.find()) {
            return openTarget(context, "канал " + ytChannel.group(1).trim());
        }
        if (t.startsWith("канал ") || t.startsWith("@")) {
            String query = t.startsWith("@") ? t.substring(1).trim() : t.substring(t.indexOf(' ') + 1).trim();
            if (query.isEmpty()) return "Не знаю, какой канал открыть.";
            if (t.startsWith("@")) {
                openYouTubeUrl(context, "https://www.youtube.com/" + t);
                return "Открываю канал.";
            }
            if (query.matches(".*(shimor|shumor|шимор|шимора|шиморо).*")) {
                openYouTubeUrl(context, "https://www.youtube.com/channel/UCOynRdpGiTCNFhCgD0RTe1w");
                return "Открываю канал SHIMOROSHOW.";
            }
            resolveChannelAndOpen(context, query);
            return "Ищу канал на YouTube…";
        }
        if (t.startsWith("видео ")) {
            String query = t.substring(t.indexOf(' ') + 1).trim();
            if (query.isEmpty()) return "Не знаю, какое видео открыть.";
            openYouTubeSearch(context, query);
            return "Ищу видео на YouTube…";
        }
        Intent intent = null;
        String label = "ссылку";
        try {
            if (t.startsWith("http://") || t.startsWith("https://")) {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(t));
            } else if (t.startsWith("www.") || (t.contains(".") && !t.contains(" "))) {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + t));
            } else if (t.contains("youtube") || t.contains("ютуб")) {
                intent = firstLaunch(context, "com.google.android.youtube", "com.google.android.youtube.tv");
                label = "YouTube";
                if (intent == null) intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com"));
            } else if (t.contains("telegram") || t.contains("телеграм")) {
                intent = firstLaunch(context, "org.telegram.messenger", "org.telegram.messenger.web",
                        "org.telegram.messenger.beta");
                label = "Telegram";
            } else if (t.contains("вконтакте") || t.equals("вк") || t.equals("vk")) {
                intent = firstLaunch(context, "com.vkontakte.android", "com.vk.android");
                label = "VK";
            } else if (t.contains("камер") || t.contains("camera")) {
                intent = new Intent("android.media.action.STILL_IMAGE_CAMERA");
                label = "камеру";
            } else if (t.contains("настрой") || t.contains("settings")) {
                intent = new Intent(Settings.ACTION_SETTINGS);
                label = "настройки";
            } else if (t.replace(" ", "").contains("госуслуг")) {
                intent = context.getPackageManager().getLaunchIntentForPackage("ru.rostel");
                label = "Госуслуги";
            } else if (t.contains("телефон") || t.contains("dialer") || t.contains("звон")) {
                intent = new Intent(Intent.ACTION_DIAL);
                label = "набор номера";
            } else {
                intent = findAppByLabel(context, t);
                label = "приложение";
                if (intent == null) return "Не знаю, что открыть: " + target;
            }
            if (intent == null) {
                intent = findAppByLabel(context, t);
                label = "приложение";
            }
            if (intent == null) return "Приложение не найдено.";
            start(context, intent);
            return "Открываю " + label + ".";
        } catch (Exception e) {
            return "Не удалось открыть " + label + ".";
        }
    }

    private static Intent firstLaunch(Context context, String... packages) {
        for (String pkg : packages) {
            try {
                Intent i = context.getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) return i;
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static Intent findAppByLabel(Context context, String query) {
        String q = normalizeName(query);
        if (q.length() < 2) return null;
        try {
            Intent main = new Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = context.getPackageManager().queryIntentActivities(main, 0);
            Intent fallback = null;
            for (ResolveInfo ri : apps) {
                if (ri.activityInfo == null) continue;
                String label = String.valueOf(ri.loadLabel(context.getPackageManager()));
                String n = normalizeName(label).replace(" ", "");
                String nt = translit(n);
                String qq = q.replace(" ", "");
                String qt = translit(qq);
                Intent launch = context.getPackageManager().getLaunchIntentForPackage(ri.activityInfo.packageName);
                if (launch == null) continue;
                if (n.equals(qq) || stem(n).equals(stem(qq)) || nt.equals(qt)) return launch;
                if (fallback == null && (n.contains(qq) || qq.contains(n)
                        || nt.contains(qt) || qt.contains(nt))) fallback = launch;
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    private static String translit(String s) {
        String n = normalizeName(s);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            switch (c) {
                case 'а': b.append("a"); break;
                case 'б': b.append("b"); break;
                case 'в': b.append("v"); break;
                case 'г': b.append("g"); break;
                case 'д': b.append("d"); break;
                case 'е': case 'ё': b.append("e"); break;
                case 'ж': b.append("zh"); break;
                case 'з': b.append("z"); break;
                case 'и': b.append("i"); break;
                case 'й': b.append("y"); break;
                case 'к': b.append("k"); break;
                case 'л': b.append("l"); break;
                case 'м': b.append("m"); break;
                case 'н': b.append("n"); break;
                case 'о': b.append("o"); break;
                case 'п': b.append("p"); break;
                case 'р': b.append("r"); break;
                case 'с': b.append("s"); break;
                case 'т': b.append("t"); break;
                case 'у': b.append("u"); break;
                case 'ф': b.append("f"); break;
                case 'х': b.append("kh"); break;
                case 'ц': b.append("ts"); break;
                case 'ч': b.append("ch"); break;
                case 'ш': b.append("sh"); break;
                case 'щ': b.append("shch"); break;
                case 'ы': b.append("y"); break;
                case 'э': b.append("e"); break;
                case 'ю': b.append("yu"); break;
                case 'я': b.append("ya"); break;
                case 'ъ': case 'ь': break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    private static Intent resolveInstalledApp(Context context, String target) {
        if (target == null) return null;
        String t = target.trim().toLowerCase(Locale.forLanguageTag("ru"));
        t = t.replaceFirst("^(на|в)\\s+телефоне\\s+", "");
        t = t.replaceFirst("^(?:приложение|app)\\s+", "");
        if (t.isEmpty()) return null;
        if (t.contains("youtube") || t.contains("ютуб")) {
            return firstLaunch(context, "com.google.android.youtube", "com.google.android.youtube.tv");
        }
        if (t.contains("telegram") || t.contains("телеграм")) {
            return firstLaunch(context, "org.telegram.messenger", "org.telegram.messenger.web",
                    "org.telegram.messenger.beta");
        }
        if (t.contains("госуслуг")) return firstLaunch(context, "ru.rostel");
        if (t.contains("вконтакте") || t.equals("вк") || t.equals("vk")) {
            return firstLaunch(context, "com.vkontakte.android", "com.vk.android");
        }
        return findAppByLabel(context, t);
    }

    static String readClipboard(Context context) {
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return "";
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence text = clip.getItemAt(0).coerceToText(context);
            return text == null ? "" : text.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    static boolean setClipboard(Context context, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            cm.setPrimaryClip(ClipData.newPlainText("Jarvis", text));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static String clipboardWriteArg(String raw) {
        if (raw == null) return null;
        String lower = raw.toLowerCase(new java.util.Locale("ru"));
        for (String prefix : new String[]{"положи в буфер", "скопируй в буфер", "отправь на телефон"}) {
            int idx = lower.indexOf(prefix);
            if (idx >= 0) {
                String rest = raw.substring(idx + prefix.length()).replaceFirst("^[\\s:—-]+", "").trim();
                return rest;
            }
        }
        return null;
    }

    static int parseSleepMinutes(String n) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)\\s*(?:мин|минут|м\\b)").matcher(n);
        if (m.find()) {
            try { return Math.max(1, Math.min(600, Integer.parseInt(m.group(1)))); } catch (Exception ignored) {}
        }
        m = java.util.regex.Pattern.compile("(\\d+)\\s*(?:час|часа|часов)").matcher(n);
        if (m.find()) {
            try { return Math.max(1, Math.min(600, Integer.parseInt(m.group(1)) * 60)); } catch (Exception ignored) {}
        }
        if (n.contains("полчаса")) return 30;
        if (n.contains("час")) return 60;
        if (n.contains("ночь") || n.contains("ночи")) return 480;
        return 30;
    }

    static String phoneStatus(Context context) {
        StringBuilder sb = new StringBuilder();
        try {
            BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) {
                int level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (level >= 0) {
                    sb.append("Заряд ").append(level).append("%");
                    if (bm.isCharging()) sb.append(", заряжается");
                    sb.append(". ");
                }
            }
        } catch (Exception ignored) {
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities caps = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (caps != null) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) sb.append("VPN включён. ");
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) sb.append("Wi-Fi. ");
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) sb.append("Мобильный интернет. ");
                sb.append(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ? "Интернет есть. " : "Интернета нет. ");
            } else {
                sb.append("Сети нет. ");
            }
        } catch (Exception ignored) {
        }
        try {
            boolean on = context.getSharedPreferences(JarvisWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean("find_server_running", false);
            sb.append("Служба поиска ").append(on ? "включена. " : "выключена. ");
        } catch (Exception ignored) {
        }
        try {
            StatFs st = new StatFs(Environment.getDataDirectory().getPath());
            long gb = st.getAvailableBytes() / 1_000_000_000L;
            sb.append("Свободно ").append(gb).append(" ГБ.");
        } catch (Exception ignored) {
        }
        return sb.toString().trim();
    }

    static boolean canOpenApp(Context context, String target) {
        return resolveInstalledApp(context, target) != null;
    }

    /** Open only an installed app by spoken name; does not dial or browse. */
    static boolean openInstalledApp(Context context, String target) {
        Intent intent = resolveInstalledApp(context, target);
        if (intent == null) return false;
        try {
            start(context, intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void openYouTubeUrl(Context context, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            if (context.getPackageManager().getLaunchIntentForPackage("com.google.android.youtube") != null) {
                intent.setPackage("com.google.android.youtube");
            }
            start(context, intent);
        } catch (Exception ignored) {
        }
    }

    private static void openYouTubeSearch(Context context, String query) {
        openYouTubeUrl(context, "https://www.youtube.com/results?search_query=" + Uri.encode(query));
    }

    private static void resolveChannelAndOpen(Context context, String query) {
        new Thread(() -> {
            String channelUrl = null;
            try {
                String url = "https://www.youtube.com/results?search_query="
                        + URLEncoder.encode(query, "UTF-8")
                        + "&sp=EgIQAg%3D%3D&hl=ru&gl=RU";
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(7000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/124 Safari/537.36");
                conn.setRequestProperty("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8");
                conn.setRequestProperty("Cookie", "CONSENT=YES+cb.20210328-17-p0.en+FX+678; SOCS=CAI");
                if (conn.getResponseCode() == 200) {
                    String html = readAll(conn.getInputStream());
                    Matcher m = CHANNEL_RESULT.matcher(html);
                    if (m.find()) {
                        channelUrl = "https://www.youtube.com/channel/" + m.group(1);
                    }
                }
                conn.disconnect();
            } catch (Exception ignored) {
            }
            final String opened = channelUrl;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (opened != null) openYouTubeUrl(context, opened);
                else openYouTubeSearch(context, query);
            });
        }, "jarvis-youtube-channel").start();
    }

    private static String readAll(InputStream input) throws Exception {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > 3 * 1024 * 1024) break;
                out.write(buffer, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static void start(Context context, Intent intent) {
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    private static class Contact {
        String name;
        String number;
    }

    private static Contact resolveContact(Context context, String query) {
        String q = normalizeName(query);
        String qStem = stem(q);
        if (q.isEmpty()) return null;
        Contact best = null;
        int bestScore = 0;
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, null);
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String name = cursor.getString(0);
                    String number = cursor.getString(1);
                    if (name == null || number == null || number.trim().isEmpty()) continue;
                    String n = normalizeName(name);
                    String nStem = stem(n);
                    int score = 0;
                    if (n.equals(q)) score = 100;
                    else if (!qStem.isEmpty() && nStem.equals(qStem)) score = 90;
                    else if (n.contains(q) || q.contains(n)) score = 70;
                    else if (qStem.length() >= 3 && (nStem.contains(qStem) || qStem.contains(nStem))) score = 60;
                    if (score > bestScore) {
                        bestScore = score;
                        best = new Contact();
                        best.name = name;
                        best.number = number.replaceAll("[^0-9+]", "");
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) try { cursor.close(); } catch (Exception ignored) {}
        }
        return best;
    }

    private static String normalizeName(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.forLanguageTag("ru")).replace('ё', 'е')
                .replaceAll("[^a-zа-я0-9 ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String stem(String s) {
        String n = normalizeName(s);
        return n.replaceAll("(?:а|я|у|ю|е|ы|и|ой|ей|ом|ем|ам|ям|ах|ях|ов|ев|ого|его|ому|ему)$", "");
    }

    static String setTorch(Context context, boolean on) {
        try {
            CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return "Фонарик недоступен.";
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer lens = cc.get(CameraCharacteristics.LENS_FACING);
                if (Boolean.TRUE.equals(flash) && lens != null && lens == CameraCharacteristics.LENS_FACING_BACK) {
                    cm.setTorchMode(id, on);
                    return on ? "Фонарик включён." : "Фонарик выключен.";
                }
            }
            return "На телефоне нет фонарика.";
        } catch (SecurityException e) {
            return "Нет разрешения камеры для фонарика.";
        } catch (Exception e) {
            return "Не удалось переключить фонарик.";
        }
    }
}
