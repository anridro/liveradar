package io.github.anridro.liveradar;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;

public final class Util {
    private Util() { }

    public static final Locale RU = new Locale("ru", "RU");

    /** ISO-время или «2026-12-09 15:00:00» (UTC) → мс. 0 — не распознано. */
    public static long parseTime(String s) {
        if (s == null) return 0;
        String v = s.trim();
        if (v.isEmpty()) return 0;
        try { return Instant.parse(v).toEpochMilli(); } catch (DateTimeParseException ignored) { }
        try { return OffsetDateTime.parse(v).toInstant().toEpochMilli(); } catch (DateTimeParseException ignored) { }
        try {
            String w = v.replace(' ', 'T');
            if (!w.endsWith("Z")) w = w + "Z";
            return Instant.parse(w).toEpochMilli();
        } catch (DateTimeParseException ignored) { }
        return 0;
    }

    public static String formatNumber(long n) {
        return NumberFormat.getIntegerInstance(RU).format(n).replace(' ', ' ');
    }

    /** «3 371», «1,2 тыс.», «12K» → число. -1 — неизвестно. */
    public static long viewersNum(String v) {
        if (v == null || v.isEmpty()) return -1;
        String s = v.toLowerCase(RU).replaceAll("[\\s  ]", "");
        double mult = 1;
        if (s.matches(".*(млрд|b)$") || s.contains("млрд")) mult = 1e9;
        else if (s.contains("млн") || s.endsWith("m")) mult = 1e6;
        else if (s.contains("тыс") || s.endsWith("k")) mult = 1e3;
        s = s.replaceAll("[^\\d.,]", "");
        if (mult > 1) s = s.replace(',', '.');
        else s = s.replaceAll("[.,]", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+(\\.\\d+)?").matcher(s);
        if (!m.find()) return -1;
        s = m.group();
        try {
            return Math.round(Double.parseDouble(s) * mult);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static String duration(long ms) {
        if (ms < 0) ms = 0;
        long total = ms / 1000;
        long h = total / 3600, m = (total % 3600) / 60, s = total % 60;
        return h > 0
                ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    /** «только что», «5 мин назад», «2 ч назад», «вчера 14:05». */
    public static String ago(long ts) {
        if (ts <= 0) return "ещё не проверялся";
        long m = (System.currentTimeMillis() - ts) / 60000;
        if (m < 1) return "проверено только что";
        if (m < 60) return "проверено " + m + " мин назад";
        if (m < 24 * 60) return "проверено " + (m / 60) + " ч " + (m % 60) + " мин назад";
        return "проверено " + new java.text.SimpleDateFormat("d MMM HH:mm", RU).format(new java.util.Date(ts));
    }

    public static String dateTime(long ts) {
        return new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", RU).format(new java.util.Date(ts));
    }

    public static String hhmm(long ts) {
        return new java.text.SimpleDateFormat("HH:mm", RU).format(new java.util.Date(ts));
    }

    public static String errorText(Throwable e) {
        if (e instanceof Http.StatusException && ((Http.StatusException) e).code == 404) return "не найден (404)";
        if (e instanceof java.net.SocketTimeoutException) {
            return e.getMessage() != null && e.getMessage().startsWith("сеть") ? e.getMessage() : "таймаут";
        }
        if (e instanceof java.net.UnknownHostException) return "нет сети";
        if (e instanceof java.net.ConnectException) return "нет соединения";
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }
}
