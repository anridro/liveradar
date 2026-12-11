package io.github.anridro.liveradar;

import android.app.NotificationManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Самодиагностика и журнал ошибок.
 * Журнал: последние 60 ошибок (сбои приложения, ошибки проверок каналов, обновлений) с временем и источником.
 * Отчёт: версия, устройство, разрешения, сеть, доступность площадок, обход блокировок, журнал.
 * Имена каналов в отчёт не попадают: он публикуется на GitHub в открытом виде.
 */
public final class Diag {
    private Diag() { }

    static final int MAX = 60;
    public static final String REPO = "https://github.com/anridro/liveradar";

    public static final class Entry {
        public long at;
        public String src;
        public String msg;
    }

    /** Добавить ошибку. Повтор той же ошибки подряд не дублируется, а увеличивает счётчик. */
    public static void add(Context c, String src, String msg) {
        if (msg == null || msg.isEmpty()) return;
        if (msg.length() > 1500) msg = msg.substring(0, 1500) + "…";
        synchronized (Store.LOCK) {
            try {
                JSONArray a = new JSONArray(Store.prefs(c).getString("diagLog", "[]"));
                if (a.length() > 0) {
                    JSONObject last = a.getJSONObject(a.length() - 1);
                    if (src.equals(last.optString("s")) && msg.equals(last.optString("m"))) {
                        last.put("t", System.currentTimeMillis());
                        last.put("n", last.optInt("n", 1) + 1);
                        Store.prefs(c).edit().putString("diagLog", a.toString()).apply();
                        return;
                    }
                }
                JSONObject o = new JSONObject();
                o.put("t", System.currentTimeMillis());
                o.put("s", src);
                o.put("m", msg);
                a.put(o);
                JSONArray out = new JSONArray();
                for (int i = Math.max(0, a.length() - MAX); i < a.length(); i++) out.put(a.get(i));
                Store.prefs(c).edit().putString("diagLog", out.toString()).apply();
            } catch (Exception ignored) { }
        }
    }

    public static List<String> lines(Context c) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Store.prefs(c).getString("diagLog", "[]"));
            for (int i = a.length() - 1; i >= 0; i--) {
                JSONObject o = a.getJSONObject(i);
                int n = o.optInt("n", 1);
                out.add(Util.dateTime(o.optLong("t")) + " · " + o.optString("s") + (n > 1 ? " (×" + n + ")" : "")
                        + "\n" + o.optString("m"));
            }
        } catch (Exception ignored) { }
        return out;
    }

    public static int count(Context c) {
        try {
            return new JSONArray(Store.prefs(c).getString("diagLog", "[]")).length();
        } catch (Exception e) {
            return 0;
        }
    }

    public static void clear(Context c) {
        Store.prefs(c).edit().remove("diagLog").apply();
    }

    public static String edition() {
        return (BuildConfig.BYPASS ? "BIG " : "Lite ") + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
    }

    /** Время запроса к адресу или текст ошибки. */
    static String probe(String url, Map<String, String> h, String body) {
        long t = System.currentTimeMillis();
        try {
            if (body != null) Http.post(url, h, body);
            else Http.get(url, h);
            return "ok, " + (System.currentTimeMillis() - t) + " мс";
        } catch (Throwable e) {
            return "ОШИБКА: " + Util.errorText(e) + " (" + (System.currentTimeMillis() - t) + " мс)";
        }
    }

    /** Полная самодиагностика (долго: сетевые запросы — не из главного потока). */
    public static String selfTest(Context ctx) {
        Context c = ctx.getApplicationContext();
        StringBuilder sb = new StringBuilder();
        sb.append("LiveRadar ").append(edition()).append('\n');
        sb.append("Устройство: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Время: ").append(Util.dateTime(System.currentTimeMillis())).append("\n\n");

        sb.append("— Разрешения и фон\n");
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        sb.append("Уведомления: ").append(nm != null && nm.areNotificationsEnabled() ? "разрешены" : "ЗАПРЕЩЕНЫ").append('\n');
        PowerManager pm = c.getSystemService(PowerManager.class);
        sb.append("Экономия батареи для LiveRadar: ")
                .append(pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName()) ? "отключена (хорошо)" : "включена — Android может откладывать проверки")
                .append('\n');

        sb.append("\n— Проверки\n");
        List<Channel> chs = Store.channels(c);
        Map<String, Result> res = Store.results(c);
        Map<String, Integer> byPlat = new HashMap<>();
        Map<String, Integer> errPlat = new HashMap<>();
        Map<String, String> errText = new HashMap<>();
        for (Channel ch : chs) {
            byPlat.put(ch.platform, (byPlat.containsKey(ch.platform) ? byPlat.get(ch.platform) : 0) + 1);
            Result r = res.get(ch.key);
            if (r != null && r.error != null) {
                errPlat.put(ch.platform, (errPlat.containsKey(ch.platform) ? errPlat.get(ch.platform) : 0) + 1);
                errText.put(ch.platform, r.error);
            }
        }
        sb.append("Каналов: ").append(chs.size()).append(' ').append(byPlat).append('\n');
        for (String p : errPlat.keySet()) {
            sb.append("С ошибкой (").append(p).append("): ").append(errPlat.get(p)).append(", например: ").append(errText.get(p)).append('\n');
        }
        sb.append("Интервал: ").append(Store.interval(c)).append(" мин; состояние: ").append(Store.checkState(c)).append('\n');
        int ytN = 0;
        for (Channel ch : Store.channels(c)) if ("youtube".equals(ch.platform)) ytN++;
        sb.append("Ключ YouTube API: ").append(YtApi.key(c).isEmpty() ? "не задан" : "задан").append('\n');
        if (!YtApi.text(c, ytN).isEmpty()) sb.append(YtApi.text(c, ytN)).append('\n');
        if (ytN > 0) {
            String t = YtPace.text(c, ytN);
            sb.append(t.isEmpty() ? "YouTube: раз в " + YtPace.period(c, ytN) + " мин" : t);
            if (!YtPace.lastRound(c).isEmpty()) sb.append("; последний круг: ").append(YtPace.lastRound(c));
            sb.append('\n');
        }
        sb.append("Режим тишины: ").append(Store.quietOn(c) ? Store.hm(Store.quietFrom(c)) + "–" + Store.hm(Store.quietTo(c))
                + (Store.inQuiet(c) ? " (сейчас тишина)" : "") : "выключен").append('\n');
        long last = Store.lastCheck(c);
        sb.append("Последняя проверка: ").append(last > 0 ? Util.dateTime(last) : "не было").append('\n');

        sb.append("\n— Сеть\n");
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        String net = "нет данных";
        if (cm != null) {
            Network n = cm.getActiveNetwork();
            NetworkCapabilities cap = n != null ? cm.getNetworkCapabilities(n) : null;
            if (cap == null) net = "НЕТ ПОДКЛЮЧЕНИЯ";
            else {
                List<String> t = new ArrayList<>();
                if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) t.add("Wi-Fi");
                if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) t.add("мобильная");
                if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) t.add("VPN");
                if (cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) t.add("Ethernet");
                net = (t.isEmpty() ? "есть" : String.join(", ", t))
                        + (cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? "" : ", интернет не подтверждён");
            }
        }
        sb.append("Подключение: ").append(net).append('\n');
        if (BuildConfig.BYPASS) sb.append("Обход блокировок: ").append(Bypass.status(c)).append('\n');
        sb.append("YouTube: ").append(probe("https://www.youtube.com/robots.txt", null, null)).append('\n');
        Map<String, String> tw = new HashMap<>();
        tw.put("Client-Id", "kimne78kx3ncx6brgo4mv6wki5h1ko");
        tw.put("Content-Type", "text/plain;charset=UTF-8");
        sb.append("Twitch: ").append(probe("https://gql.twitch.tv/gql", tw, "{\"query\":\"query{user(login:\\\"twitch\\\"){id}}\"}")).append('\n');
        Map<String, String> kh = new HashMap<>();
        kh.put("Accept", "application/json");
        sb.append("Kick: ").append(probe("https://kick.com/api/v2/channels/kick", kh, null)).append('\n');
        sb.append("GitHub (обновления): ").append(probe("https://api.github.com/repos/anridro/liveradar", null, null)).append('\n');

        String crash = Crash.last(c);
        if (!crash.isEmpty()) sb.append("\n— Последний сбой приложения\n").append(crash).append('\n');

        List<String> log = lines(c);
        sb.append("\n— Журнал ошибок (").append(log.size()).append(", новые сверху)\n");
        for (int i = 0; i < Math.min(log.size(), 25); i++) sb.append(log.get(i)).append('\n');
        return sb.toString();
    }

    /** Ссылка на форму отчёта на GitHub с заполненными полями (длина адреса ограничена, текст обрезается). */
    public static String issueUrl(String title, String report) {
        String r = report;
        if (r.length() > 5500) r = r.substring(0, 5500) + "\n… (полный текст скопирован в буфер обмена — вставьте его ниже)";
        return REPO + "/issues/new?template=bug.yml"
                + "&title=" + Uri.encode(title)
                + "&app=" + Uri.encode("Android " + edition())
                + "&log=" + Uri.encode(r);
    }
}
