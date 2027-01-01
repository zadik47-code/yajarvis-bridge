package com.zadik47.jarviswidget;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class ElevenApi {
    static class Voice {
        String id;
        String name;
        String description;
    }

    private ElevenApi() {}

    static List<Voice> fetchVoices(String apiKey) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://api.elevenlabs.io/v1/voices").openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("xi-api-key", apiKey);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "JarvisWidget/1.0");
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException(errorText(conn, code));
            String body = new String(readAll(conn.getInputStream()), StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(body);
            JSONArray array = root.optJSONArray("voices");
            List<Voice> voices = new ArrayList<>();
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item == null) continue;
                    Voice voice = new Voice();
                    voice.id = item.optString("voice_id", "");
                    voice.name = item.optString("name", voice.id);
                    voice.description = item.optString("description", "");
                    if (!voice.id.isEmpty()) voices.add(voice);
                }
            }
            return voices;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static byte[] synthesize(String apiKey, String voiceId, String text) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("https://api.elevenlabs.io/v1/text-to-speech/" + voiceId).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("xi-api-key", apiKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "audio/mpeg");
            conn.setRequestProperty("User-Agent", "JarvisWidget/1.0");
            JSONObject body = new JSONObject();
            body.put("text", text);
            body.put("model_id", "eleven_multilingual_v2");
            body.put("voice_settings", new JSONObject()
                    .put("stability", 0.5)
                    .put("similarity_boost", 0.75));
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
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

    private static String errorText(HttpURLConnection conn, int code) {
        String body = "";
        try {
            InputStream err = conn.getErrorStream();
            if (err != null) body = new String(readAll(err), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        if (code == 401) {
            try {
                JSONObject obj = new JSONObject(body);
                JSONObject detail = obj.optJSONObject("detail");
                if (detail != null) {
                    String msg = detail.optString("message", "");
                    String status = detail.optString("status", "");
                    if (status.contains("missing_permissions") || msg.contains("voices_read")
                            || msg.contains("permission")) {
                        return "Ключ верный, но не хватает прав. Включи Voices (Read) и Text to Speech.";
                    }
                }
            } catch (Exception ignored) {
            }
            return "Неверный API-ключ ElevenLabs";
        }
        if (code == 429) return "Лимит ElevenLabs исчерпан";
        if (code == 422) return "ElevenLabs отклонил параметры запроса";
        if (code == 400) {
            try {
                JSONObject obj = new JSONObject(body);
                JSONObject detail = obj.optJSONObject("detail");
                if (detail != null) {
                    String msg = detail.optString("message", "");
                    if (msg.contains("51") || msg.contains("characters")) {
                        return "Ключ ElevenLabs неполный. Он должен быть 51 символ.";
                    }
                }
            } catch (Exception ignored) {
            }
        }
        try {
            JSONObject obj = new JSONObject(body);
            if (obj.has("detail")) return "ElevenLabs: " + obj.optString("detail");
            if (obj.has("message")) return "ElevenLabs: " + obj.optString("message");
        } catch (Exception ignored) {
        }
        String plain = body.replaceAll("\\s+", " ").trim();
        if (plain.length() > 200) plain = plain.substring(0, 200) + "…";
        return "ElevenLabs HTTP " + code + (plain.isEmpty() ? "" : ": " + plain);
    }

    private static byte[] readAll(InputStream input) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            int total = 0;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > 15 * 1024 * 1024) throw new IOException("Слишком большой ответ ElevenLabs");
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }
}
