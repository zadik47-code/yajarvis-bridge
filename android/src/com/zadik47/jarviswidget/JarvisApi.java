package com.zadik47.jarviswidget;

import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

final class JarvisApi {
    private static final int TIMEOUT_MS = 4000;
    private static final int MAX_BODY = 2 * 1024 * 1024;

    private JarvisApi() {}

    static String basicAuth(String user, String password) {
        String raw = user + ":" + password;
        return "Basic " + Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
    }

    static String login(String baseUrl, String user, String password, String panelPassword) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + "/api/login").openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            applyHeaders(conn, user, password, null);
            conn.setRequestProperty("Content-Type", "application/json");

            byte[] body = new JSONObject().put("password", panelPassword)
                    .toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body);
            }

            int code = conn.getResponseCode();
            if (code == 200) {
                StringBuilder cookie = new StringBuilder();
                for (Map.Entry<String, List<String>> entry : conn.getHeaderFields().entrySet()) {
                    if (entry.getKey() == null || !"Set-Cookie".equalsIgnoreCase(entry.getKey())) continue;
                    for (String value : entry.getValue()) {
                        String pair = value.split(";", 2)[0].trim();
                        if (pair.isEmpty()) continue;
                        if (cookie.length() > 0) cookie.append("; ");
                        cookie.append(pair);
                    }
                }
                if (cookie.length() == 0) throw new IOException("Панель не выдала cookie сессии");
                readAll(conn.getInputStream());
                return cookie.toString();
            }
            throw new IOException(errorText(conn, code));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static byte[] getBytes(String baseUrl, String user, String password, String cookie, String path) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(120000);
            conn.setUseCaches(false);
            conn.setRequestMethod("GET");
            applyHeaders(conn, user, password, cookie);
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException(errorText(conn, code));
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n, total = 0;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > 64 * 1024 * 1024) throw new IOException("Бэкап слишком большой");
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String get(String baseUrl, String user, String password, String cookie, String path) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            applyHeaders(conn, user, password, cookie);

            int code = conn.getResponseCode();
            if (code == 200) return readAll(conn.getInputStream());
            throw new IOException(errorText(conn, code));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String put(String baseUrl, String user, String password, String cookie, String path, JSONObject body) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(20000);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("PUT");
            conn.setDoOutput(true);
            applyHeaders(conn, user, password, cookie);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] bytes = (body == null ? new JSONObject() : body).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            int code = conn.getResponseCode();
            if (code == 200) return readAll(conn.getInputStream());
            throw new IOException(errorText(conn, code));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String post(String baseUrl, String user, String password, String cookie, String path, JSONObject body) throws Exception {
        return postWithTimeout(baseUrl, user, password, cookie, path, body, TIMEOUT_MS, TIMEOUT_MS);
    }

    static String postWait(String baseUrl, String user, String password, String cookie, String path, JSONObject body) throws Exception {
        return postWithTimeout(baseUrl, user, password, cookie, path, body, 10000, 90000);
    }

    private static String postWithTimeout(String baseUrl, String user, String password, String cookie,
                                          String path, JSONObject body, int connectMs, int readMs) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            applyHeaders(conn, user, password, cookie);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] bytes = (body == null ? new JSONObject() : body).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(bytes);
            }
            int code = conn.getResponseCode();
            if (code == 200) return readAll(conn.getInputStream());
            throw new IOException(errorText(conn, code));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void applyHeaders(HttpURLConnection conn, String user, String password, String cookie) {
        if (password != null && !password.isEmpty()) {
            conn.setRequestProperty("Authorization", basicAuth(user, password));
        }
        conn.setRequestProperty("X-Jarvis", "1");
        conn.setRequestProperty("User-Agent", "JarvisWidget/1.0");
        conn.setRequestProperty("tuna-skip-browser-warning", "1");
        if (cookie != null && !cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
    }

    private static String errorText(HttpURLConnection conn, int code) {
        String body = "";
        try {
            InputStream err = conn.getErrorStream();
            if (err != null) body = readAll(err);
        } catch (Exception ignored) {
        }
        if (code == 401) return "401. Проверьте пароль панели, а для Tuna — Basic Auth.";
        if (code == 403) return "403. Нет доступа к панели или неверный X-Jarvis.";
        if (code == 428) return "428. Пароль панели ещё не задан.";
        if (code == 429) return "429. Слишком много попыток входа, подождите.";
        try {
            JSONObject obj = new JSONObject(body);
            if (obj.has("error")) return "HTTP " + code + ": " + obj.optString("error");
        } catch (Exception ignored) {
        }
        String plain = body.replaceAll("\\s+", " ").trim();
        if (plain.length() > 240) plain = plain.substring(0, 240) + "…";
        return "HTTP " + code + (plain.isEmpty() ? "" : ": " + plain);
    }

    private static String readAll(InputStream input) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            int total = 0;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BODY) throw new IOException("Ответ панели слишком большой");
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
