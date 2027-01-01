package com.zadik47.jarviswidget;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.Settings;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local phone commands and actions requested by the station. */
final class PhoneActions {
    private static final Pattern PHONE = Pattern.compile("(\\+?[0-9][0-9\\-() ]{4,})");
    private static final Pattern ALARM = Pattern.compile("(\\d{1,2})(?:[:. ](\\d{2}))?");
    private static final Pattern TIMER = Pattern.compile("(\\d+)\\s*(сек|секунд|сек\\.|мин|минут|час|часов)");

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
            if (!m.find()) return "Скажи номер телефона — по имени пока не умею.";
            String number = m.group(1).replaceAll("[^0-9+]", "");
            try {
                Intent i = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)));
                start(context, i);
                return "Набираю " + number + ".";
            } catch (Exception e) {
                return "Не удалось открыть набор номера.";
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
        if (n.startsWith("открой ") || n.startsWith("запусти ")) {
            return openTarget(context, n.substring(n.indexOf(' ') + 1).trim());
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
        Intent intent = null;
        String label = "ссылку";
        try {
            if (t.startsWith("http://") || t.startsWith("https://")) {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse(t));
            } else if (t.startsWith("www.") || (t.contains(".") && !t.contains(" "))) {
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + t));
            } else if (t.startsWith("канал ") || t.startsWith("видео ")) {
                String query = t.substring(t.indexOf(' ') + 1).trim();
                intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query)));
                label = "YouTube";
            } else if (t.contains("youtube") || t.contains("ютуб")) {
                intent = context.getPackageManager().getLaunchIntentForPackage("com.google.android.youtube");
                label = "YouTube";
                if (intent == null) intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com"));
            } else if (t.contains("telegram") || t.contains("телеграм")) {
                intent = context.getPackageManager().getLaunchIntentForPackage("org.telegram.messenger");
                label = "Telegram";
            } else if (t.contains("камер") || t.contains("camera")) {
                intent = new Intent("android.media.action.STILL_IMAGE_CAMERA");
                label = "камеру";
            } else if (t.contains("настрой") || t.contains("settings")) {
                intent = new Intent(Settings.ACTION_SETTINGS);
                label = "настройки";
            } else if (t.contains("телефон") || t.contains("dialer") || t.contains("звон")) {
                intent = new Intent(Intent.ACTION_DIAL);
                label = "набор номера";
            } else {
                return "Не знаю, что открыть: " + target;
            }
            if (intent == null) return "Приложение не найдено.";
            start(context, intent);
            return "Открываю " + label + ".";
        } catch (Exception e) {
            return "Не удалось открыть " + label + ".";
        }
    }

    private static void start(Context context, Intent intent) {
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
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
