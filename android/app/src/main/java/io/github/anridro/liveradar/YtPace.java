package io.github.anridro.liveradar;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * YouTube: безопасный темп запросов (как в расширении и NAS).
 * YouTube ограничивает адрес, с которого идут сотни запросов в час (HTTP 403/429, капча). Поэтому:
 * 1) интервал YouTube не меньше безопасного для числа каналов; 2) после отказов он удваивается (до ×8)
 * и плавно возвращается; 3) запросы идут по одному с паузой; 4) сначала читается лёгкая RSS-лента
 * канала, а тяжёлая страница канала — только когда нужно.
 */
public final class YtPace {
    private YtPace() { }

    static final int MAX_LEVEL = 3;
    static final long FULL_EVERY_MS = 30 * 60_000L;   // страницу канала всё равно открываем не реже раза в 30 мин
    static final long FEED_RETRY_MS = 6 * 3_600_000L; // лента не открылась — 6 ч обходимся без неё
    static final Pattern FEED_ID = Pattern.compile("<yt:videoId>([\\w-]{11})</yt:videoId>");
    static final Pattern UC = Pattern.compile("UC[\\w-]{22}");
    static final Pattern UPCOMING = Pattern.compile("\"upcomingEventData\"|_UPCOMING\"|\"UPCOMING\"");

    /** Счётчики текущего круга. */
    static final AtomicInteger pages = new AtomicInteger(), feeds = new AtomicInteger(), blocks = new AtomicInteger(), skipped = new AtomicInteger();

    static void resetStats() { pages.set(0); feeds.set(0); blocks.set(0); skipped.set(0); }

    static int safeMinutes(int n) { return n <= 20 ? 5 : n <= 40 ? 10 : n <= 80 ? 15 : 20; }

    static int level(Context c) { return Math.max(0, Math.min(MAX_LEVEL, Store.prefs(c).getInt("ytLevel", 0))); }

    static int period(Context c, int n) {
        return Math.max(Store.interval(c), safeMinutes(n)) << level(c);
    }

    /** Пора ли проверять YouTube. Ручная проверка — сразу, если YouTube сейчас не ограничивает. */
    static boolean due(Context c, long now, boolean manual) {
        long next = Store.prefs(c).getLong("ytNextAt", 0);
        if (next == 0 || now >= next) return true;
        return manual && level(c) == 0;
    }

    /** Итог круга: меняем уровень замедления и время следующей проверки YouTube. */
    static void afterRound(Context c, int n, long start) {
        int lv = level(c), p = pages.get(), f = feeds.get(), b = blocks.get(), s = skipped.get();
        boolean blocked = s > 0 || (b >= 2 && b * 5 >= Math.max(1, p + f));
        int before = lv;
        if (blocked) lv = Math.min(MAX_LEVEL, lv + 1);
        else if (lv > 0 && b == 0 && p + f > 0) lv--;
        SharedPreferences.Editor e = Store.prefs(c).edit().putInt("ytLevel", lv)
                .putString("ytLast", "страниц " + p + ", лент " + f + ", отказов " + b + ", пропущено " + s);
        e.apply();
        int per = period(c, n);
        Store.prefs(c).edit().putLong("ytNextAt", start + per * 60_000L - 45_000L).apply();
        if (lv > before) Diag.add(c, "проверка youtube", "YouTube ограничил запросы — проверяю YouTube реже: раз в " + per + " мин");
    }

    /** Пауза перед запросом: проверка растягивается примерно на половину интервала. */
    static long gap(int n, int periodMin, long maxMs) {
        double ms = periodMin * 60_000.0 * 0.5 / Math.max(1, n);
        double base = Math.max(1200, Math.min(maxMs, ms));
        return Math.round(base * (0.7 + Math.random() * 0.6));
    }

    static String channelId(Channel ch, Result prev) {
        if (prev != null && prev.channelId != null) return prev.channelId;
        Matcher m = UC.matcher((ch.key == null ? "" : ch.key) + " " + (ch.url == null ? "" : ch.url));
        return m.find() ? m.group() : null;
    }

    static String feedUrl(String cid) { return "https://www.youtube.com/feeds/videos.xml?channel_id=" + cid; }

    static List<String> parseFeed(String xml) {
        List<String> ids = new ArrayList<>();
        Matcher m = FEED_ID.matcher(xml == null ? "" : xml);
        while (m.find() && ids.size() < 15) ids.add(m.group(1));
        return ids;
    }

    static boolean feedUsable(Result prev, long now) { return prev == null || prev.feedBad == 0 || now - prev.feedBad >= FEED_RETRY_MS; }

    /** Нужна ли страница канала: был в эфире, есть запланированный эфир, новое видео в ленте или страница давно не открывалась. */
    static boolean needPage(Result prev, List<String> feed, long now) {
        if (prev == null || prev.checkedAt == 0 || prev.live || prev.upcoming || prev.error != null) return true;
        if (prev.pageAt == 0 || now - prev.pageAt >= FULL_EVERY_MS) return true;
        if (feed == null || feed.isEmpty()) return true;
        List<String> old = new ArrayList<>();
        if (prev.feedIds != null) for (String s : prev.feedIds.split(",")) old.add(s);
        for (int i = 0; i < Math.min(5, feed.size()); i++) if (!old.contains(feed.get(i))) return true;
        return false;
    }

    static boolean hasUpcoming(String html) { return html != null && UPCOMING.matcher(html).find(); }

    static boolean isBlock(Throwable e) {
        return e instanceof Http.StatusException && (((Http.StatusException) e).code == 403 || ((Http.StatusException) e).code == 429)
                || (e != null && e.getMessage() != null && (e.getMessage().contains("ytInitialData") || e.getMessage().contains("не распознана")));
    }

    static boolean isBlockText(String err) { return err != null && (err.contains("HTTP 403") || err.contains("HTTP 429") || err.contains("ytInitialData") || err.contains("не распознана") || err.contains("ограничил запросы")); }

    /** Строка для экрана и отчёта; пустая, если YouTube идёт с обычным интервалом. */
    static String text(Context c, int n) {
        if (n == 0) return "";
        int per = period(c, n), lv = level(c);
        if (lv > 0) return "YouTube: раз в " + per + " мин (замедлено ×" + (1 << lv) + ": YouTube ограничивал запросы)";
        if (per > Store.interval(c)) return "YouTube: раз в " + per + " мин (безопасный темп для " + n + " каналов)";
        return "";
    }

    static String lastRound(Context c) { return Store.prefs(c).getString("ytLast", ""); }
}
