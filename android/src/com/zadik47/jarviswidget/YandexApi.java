package com.zadik47.jarviswidget;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class YandexApi {
    static class Voice {
        String id;
        String name;
        String description;
    }

    private YandexApi() {}

    static List<Voice> voices() {
        List<Voice> list = new ArrayList<>();
        list.add(voice("alena", "Alena", "женский · нейтральный / радостный"));
        list.add(voice("filipp", "Filipp", "мужской"));
        list.add(voice("ermil", "Ermil", "мужской · нейтральный / радостный"));
        list.add(voice("jane", "Jane", "женский · нейтральный / радостный"));
        list.add(voice("omazh", "Omazh", "женский · нейтральный / раздражённый"));
        list.add(voice("zahar", "Zahar", "мужской · нейтральный / радостный"));
        list.add(voice("marina", "Marina", "женский · нейтральный / дружелюбный / шёпот"));
        list.add(voice("madi_ru", "Madi", "мужской"));
        return list;
    }

    private static Voice voice(String id, String name, String description) {
        Voice v = new Voice();
        v.id = id;
        v.name = name;
        v.description = description;
        return v;
    }

    static byte[] synthesize(String apiKey, String voice, String text) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://tts.api.cloud.yandex.net/speech/v1/tts:synthesize").openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Api-Key " + apiKey);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setRequestProperty("User-Agent", "JarvisWidget/1.0");
            String body = "text=" + URLEncoder.encode(text, "UTF-8")
                    + "&lang=" + URLEncoder.encode("ru-RU", "UTF-8")
                    + "&voice=" + URLEncoder.encode(voice, "UTF-8")
                    + "&format=mp3"
                    + "&speed=1.0";
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(payload);
            }
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException(errorText(conn, code));
            return readAll(conn.getInputStream());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String recognize(String apiKey, byte[] pcm) throws Exception {
        if (pcm == null || pcm.length == 0) return "";
        final int bytesPerSecond = 16000 * 2;
        final int maxChunkBytes = 29 * bytesPerSecond;
        if (pcm.length <= maxChunkBytes) return recognizeChunk(apiKey, pcm);
        StringBuilder result = new StringBuilder();
        int start = 0;
        while (start < pcm.length) {
            int end = Math.min(pcm.length, start + maxChunkBytes);
            if (end < pcm.length) {
                int searchFrom = Math.max(start + 10 * bytesPerSecond, end - 5 * bytesPerSecond);
                int window = (bytesPerSecond / 5) & ~1;
                int bestPos = end;
                long bestEnergy = Long.MAX_VALUE;
                for (int pos = searchFrom; pos + window <= end; pos += 320) {
                    long energy = 0;
                    for (int i = pos; i < pos + window; i += 2) {
                        int sample = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
                        energy += Math.abs(sample);
                    }
                    if (energy < bestEnergy) {
                        bestEnergy = energy;
                        bestPos = pos + window / 2;
                    }
                }
                if (bestPos > start + bytesPerSecond && bestPos < end) {
                    end = bestPos & ~1;
                }
            }
            end &= ~1;
            if (end <= start) end = Math.min(pcm.length, start + maxChunkBytes) & ~1;
            String part = recognizeChunk(apiKey, Arrays.copyOfRange(pcm, start, end));
            if (!part.isEmpty()) {
                if (result.length() > 0) result.append(' ');
                result.append(part);
            }
            start = end;
        }
        return result.toString();
    }

    private static String recognizeChunk(String apiKey, byte[] pcm) throws Exception {
        if (pcm == null || pcm.length == 0) return "";
        if (pcm.length > 1_000_000) throw new IOException("Слишком длинный фрагмент записи");
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(
                    "https://stt.api.cloud.yandex.net/speech/v1/stt:recognize"
                            + "?lang=ru-RU&format=lpcm&sampleRateHertz=16000").openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Api-Key " + apiKey);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("User-Agent", "JarvisWidget/1.0");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(pcm);
            }
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException(errorText(conn, code));
            String body = new String(readAll(conn.getInputStream()), StandardCharsets.UTF_8);
            return new org.json.JSONObject(body).optString("result", "");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String errorText(HttpURLConnection conn, int code) {
        String body = "";
        try {
            InputStream err = conn.getErrorStream();
            if (err != null) body = new String(readAll(err), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        if (code == 401) return "Неверный API-ключ Yandex SpeechKit";
        if (code == 403) return "Нет доступа к Yandex SpeechKit (роль ai.speechkit-tts.user или область yc.ai.speechkitStt.execute)";
        if (code == 429) return "Лимит Yandex SpeechKit исчерпан";
        try {
            org.json.JSONObject obj = new org.json.JSONObject(body);
            if (obj.has("error_message")) return "Yandex: " + obj.optString("error_message");
            if (obj.has("message")) return "Yandex: " + obj.optString("message");
        } catch (Exception ignored) {
        }
        String plain = body.replaceAll("\\s+", " ").trim();
        if (plain.length() > 200) plain = plain.substring(0, 200) + "…";
        return "Yandex HTTP " + code + (plain.isEmpty() ? "" : ": " + plain);
    }

    private static byte[] readAll(InputStream input) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            int total = 0;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > 15 * 1024 * 1024) throw new IOException("Слишком большой ответ Yandex");
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }
}
