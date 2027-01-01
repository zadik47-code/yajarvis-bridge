package com.zadik47.jarviswidget;

import android.content.SharedPreferences;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** User replacement rules for STT (hotwords) and phone TTS (pronunciation). */
final class SpeechDictionary {
    static final String HOTWORDS = "speech_hotwords";
    static final String PRONUNCIATIONS = "speech_pronunciations";

    private SpeechDictionary() {}

    static String applyHotwords(SharedPreferences prefs, String text) {
        return apply(prefs.getString(HOTWORDS, ""), text);
    }

    static String applyPronunciations(SharedPreferences prefs, String text) {
        return apply(prefs.getString(PRONUNCIATIONS, ""), text);
    }

    static String apply(String rules, String text) {
        if (text == null || text.isEmpty() || rules == null || rules.trim().isEmpty()) return text;
        String out = text;
        for (String raw : rules.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String from = line.substring(0, eq).trim();
            String to = line.substring(eq + 1).trim();
            if (from.isEmpty()) continue;
            try {
                Pattern p = Pattern.compile(Pattern.quote(from), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                out = p.matcher(out).replaceAll(Matcher.quoteReplacement(to));
            } catch (Exception ignored) {
            }
        }
        return out;
    }
}
