package io.github.anridro.liveradar;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * YouTube Data API со своим ключом пользователя (необязательно, как в расширении и на NAS).
 * С ключом YouTube проверяется через официальный API, а не по страницам: IP-адрес не страдает.
 * Расход квоты за круг: 1 ед. на канал (последние 5 роликов) + 1 ед. на каждые 50 роликов.
 */
public final class YtApi {
    private YtApi() { }

    static final String BASE = "https://www.googleapis.com/youtube/v3/";
    static final int PER_CH = 5;

    /** Ошибка, после которой API в этом круге больше не спрашиваем. */
    static class Fatal extends IOException {
        final String kind;   // quota | key
        Fatal(String kind, String msg) { super(msg); this.kind = kind; }
    }

    static int units(int n) { return n + (n * PER_CH + 49) / 50; }

    static int minutes(int n) {
        if (n == 0) return 5;
        return Math.max(5, (int) Math.ceil(1440.0 / (9000.0 / units(n))));
    }

    public static String key(Context c) { return Store.prefs(c).getString("ytKey", ""); }

    public static void setKey(Context c, String key) {
        Store.prefs(c).edit().putString("ytKey", key == null ? "" : key.trim()).remove("ytApiOff").remove("ytApiNext").remove("ytApiErr").apply();
    }

    static boolean active(Context c, long now) {
        return !key(c).isEmpty() && now >= Store.prefs(c).getLong("ytApiOff", 0);
    }

    static boolean due(Context c, long now, boolean manual) {
        return manual || now >= Store.prefs(c).getLong("ytApiNext", 0);
    }

    static void scheduled(Context c, long start, int n) {
        Store.prefs(c).edit().putLong("ytApiNext", start + Math.max(Store.interval(c), minutes(n)) * 60_000L - 45_000L).apply();
    }

    static void failed(Context c, long start, Fatal f) {
        long off = start + ("quota".equals(f.kind) ? 6 * 3_600_000L : "key".equals(f.kind) ? 3_600_000L : 10 * 60_000L);
        Store.prefs(c).edit().putLong("ytApiOff", off).putString("ytApiErr", f.getMessage()).apply();
        Diag.add(c, "youtube api", f.getMessage());
    }

    static void ok(Context c) { Store.prefs(c).edit().remove("ytApiErr").apply(); }

    /** Строка для экрана и отчёта; пустая, если ключа нет. */
    static String text(Context c, int n) {
        if (key(c).isEmpty() || n == 0) return "";
        long off = Store.prefs(c).getLong("ytApiOff", 0);
        if (off > System.currentTimeMillis()) {
            return Store.prefs(c).getString("ytApiErr", "Ключ YouTube API не работает") + " — до " + Util.hhmm(off) + " проверяю по страницам";
        }
        return "YouTube через API: раз в " + Math.max(Store.interval(c), minutes(n)) + " мин, ~" + units(n) + " ед. квоты";
    }

    static JSONObject get(String key, String path, String query) throws IOException {
        String url = BASE + path + "?" + query + "&key=" + URLEncoder.encode(key, "UTF-8");
        try {
            return new JSONObject(Http.get(url, null));
        } catch (Http.StatusException e) {
            String reason = "", msg = "";
            try {
                JSONObject err = new JSONObject(e.body == null ? "{}" : e.body).optJSONObject("error");
                if (err != null) {
                    msg = err.optString("message", "");
                    JSONArray errs = err.optJSONArray("errors");
                    if (errs != null && errs.length() > 0) reason = errs.getJSONObject(0).optString("reason", "");
                }
            } catch (Exception ignored) { }
            if (reason.matches("quotaExceeded|dailyLimitExceeded")) throw new Fatal("quota", "YouTube API: дневной лимит ключа исчерпан");
            if ((reason + msg).matches("(?is).*(keyInvalid|API key not valid|keyExpired).*")) throw new Fatal("key", "YouTube API: ключ недействителен");
            if (e.code == 403) throw new Fatal("key", "YouTube API: доступ запрещён (включите YouTube Data API v3 для ключа)");
            if (e.code == 404) return null;   // у канала нет роликов
            throw new IOException("YouTube API: ошибка " + e.code);
        } catch (org.json.JSONException e) {
            throw new IOException("YouTube API: непонятный ответ");
        }
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /**
     * Проверка каналов YouTube по ключу. Возвращает готовые результаты (без уведомлений) по key канала;
     * каналы, которые API не смог проверить, в ответ не попадают — их проверяют по страницам.
     */
    static Map<String, Result> checkAll(String key, List<Channel> list, Map<String, Result> prev) throws IOException {
        Map<String, Result> out = new HashMap<>();
        Map<String, String[]> info = new HashMap<>();   // key → {cid, title, avatar, handle}
        Map<String, List<String>> vids = new HashMap<>();
        for (Channel ch : list) {
            Result p = prev.get(ch.key);
            try {
                String cid = YtPace.channelId(ch, p);
                String title = p != null ? p.channelTitle : null, avatar = p != null ? p.avatar : null, handle = p != null ? p.handle : null;
                if (cid == null || title == null) {
                    String q;
                    if (cid != null) q = "part=snippet&id=" + cid;
                    else if (ch.key.startsWith("@")) q = "part=snippet&forHandle=" + enc(ch.key);
                    else continue;   // не знаем, как спросить — проверим по странице
                    JSONObject j = get(key, "channels", q);
                    JSONArray items = j == null ? null : j.optJSONArray("items");
                    if (items == null || items.length() == 0) continue;
                    JSONObject it = items.getJSONObject(0), sn = it.optJSONObject("snippet");
                    cid = it.optString("id", cid);
                    if (sn != null) {
                        if (title == null) title = sn.optString("title", null);
                        if (handle == null && sn.has("customUrl")) handle = sn.optString("customUrl", null);
                        JSONObject th = sn.optJSONObject("thumbnails");
                        JSONObject d = th == null ? null : th.optJSONObject("default");
                        if (avatar == null && d != null) avatar = d.optString("url", null);
                    }
                }
                if (cid == null) continue;
                info.put(ch.key, new String[]{cid, title, avatar, handle});
                JSONObject j = get(key, "playlistItems", "part=contentDetails&maxResults=" + PER_CH + "&playlistId=UU" + cid.substring(2));
                List<String> ids = new ArrayList<>();
                JSONArray items = j == null ? null : j.optJSONArray("items");
                if (items != null) for (int i = 0; i < items.length(); i++) {
                    JSONObject cd = items.getJSONObject(i).optJSONObject("contentDetails");
                    if (cd != null && cd.has("videoId")) ids.add(cd.getString("videoId"));
                }
                vids.put(ch.key, ids);
            } catch (Fatal f) {
                throw f;
            } catch (Exception e) {
                info.remove(ch.key);   // этот канал — по странице
            }
        }
        Set<String> all = new LinkedHashSet<>();
        for (List<String> l : vids.values()) all.addAll(l);
        List<String> allList = new ArrayList<>(all);
        Map<String, JSONObject> byId = new HashMap<>();
        for (int i = 0; i < allList.size(); i += 50) {
            String ids = android.text.TextUtils.join(",", allList.subList(i, Math.min(allList.size(), i + 50)));
            JSONObject j = get(key, "videos", "part=snippet,liveStreamingDetails&id=" + ids);
            JSONArray items = j == null ? null : j.optJSONArray("items");
            if (items != null) for (int k = 0; k < items.length(); k++) {
                JSONObject v = items.optJSONObject(k);
                if (v != null) byId.put(v.optString("id"), v);
            }
        }
        for (Channel ch : list) {
            String[] in = info.get(ch.key);
            if (in == null || !vids.containsKey(ch.key)) continue;
            Result r = new Result();
            r.platform = "youtube";
            r.channelId = in[0];
            r.channelTitle = in[1];
            r.avatar = in[2];
            r.handle = in[3];
            for (String id : vids.get(ch.key)) {
                JSONObject v = byId.get(id);
                if (v == null) continue;
                JSONObject sn = v.optJSONObject("snippet");
                String lbc = sn == null ? "" : sn.optString("liveBroadcastContent", "");
                if ("upcoming".equals(lbc)) r.upcoming = true;
                if ("live".equals(lbc) && !r.live) {
                    r.live = true;
                    r.videoId = id;
                    r.title = sn.optString("title", "");
                    r.url = "https://www.youtube.com/watch?v=" + id;
                    JSONObject d = v.optJSONObject("liveStreamingDetails");
                    if (d != null) {
                        if (d.has("concurrentViewers")) {
                            r.viewersNum = d.optLong("concurrentViewers", -1);
                            if (r.viewersNum >= 0) r.viewers = String.format(java.util.Locale.forLanguageTag("ru"), "%,d", r.viewersNum).replace(',', ' ');
                        }
                        if (d.has("actualStartTime")) r.startedAt = Util.parseTime(d.optString("actualStartTime"));
                    }
                }
            }
            out.put(ch.key, r);
        }
        return out;
    }
}
