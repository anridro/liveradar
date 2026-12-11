package io.github.anridro.liveradar;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Простые HTTP-запросы без сторонних библиотек. */
public final class Http {
    private Http() { }

    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36";
    static final int TIMEOUT = 20000;
    /** Общий срок на весь запрос: при «замедленном» интернете страница может грузиться бесконечно. */
    static final long DEADLINE = 45000;
    /** Больше не читаем (страница YouTube ~1–2 МБ). */
    static final int MAX_BYTES = 6 * 1024 * 1024;

    /** Прокси на время проверки (обход блокировок); null — напрямую. */
    public static volatile java.net.Proxy proxy;

    public static class StatusException extends IOException {
        public final int code;
        /** Начало текста ответа с ошибкой (для YouTube API — причина отказа). */
        public final String body;
        public StatusException(int code) {
            this(code, null);
        }
        public StatusException(int code, String body) {
            super("HTTP " + code);
            this.code = code;
            this.body = body;
        }
    }

    public static String get(String url, Map<String, String> headers) throws IOException {
        return new String(request("GET", url, headers, null), StandardCharsets.UTF_8);
    }

    public static String post(String url, Map<String, String> headers, String body) throws IOException {
        return new String(request("POST", url, headers, body.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
    }

    public static byte[] bytes(String url) throws IOException {
        return request("GET", url, null, null);
    }

    static byte[] request(String method, String url, Map<String, String> headers, byte[] body) throws IOException {
        return requestVia(proxy, method, url, headers, body, TIMEOUT);
    }

    static byte[] requestVia(java.net.Proxy via, String method, String url, Map<String, String> headers, byte[] body,
                             int timeout) throws IOException {
        URL u = new URL(url);
        HttpURLConnection c = (HttpURLConnection) (via != null ? u.openConnection(via) : u.openConnection());
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8");
            if (headers != null) {
                for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
            }
            if (body != null) {
                c.setDoOutput(true);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body);
                }
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) {
                String err = null;
                try (InputStream es = c.getErrorStream()) {
                    if (es != null) {
                        ByteArrayOutputStream eo = new ByteArrayOutputStream();
                        byte[] eb = new byte[4096];
                        int en;
                        while ((en = es.read(eb)) > 0 && eo.size() < 16384) eo.write(eb, 0, en);
                        err = new String(eo.toByteArray(), StandardCharsets.UTF_8);
                    }
                } catch (Exception ignored) { }
                throw new StatusException(code, err);
            }
            long until = System.currentTimeMillis() + DEADLINE;
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BYTES) throw new IOException("слишком большой ответ");
                    if (System.currentTimeMillis() > until) {
                        throw new java.net.SocketTimeoutException("сеть слишком медленная");
                    }
                }
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }
}
