package io.github.anridro.liveradar;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Хранилище: список каналов, результаты проверок, настройки. */
public final class Store {
    private Store() { }

    static final Object LOCK = new Object();

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("liveradar", Context.MODE_PRIVATE);
    }

    public static List<Channel> channels(Context c) {
        List<Channel> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("channels", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null) out.add(Channel.fromJson(o));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    public static void saveChannels(Context c, List<Channel> list) {
        JSONArray a = new JSONArray();
        for (Channel ch : list) a.put(ch.toJson());
        prefs(c).edit().putString("channels", a.toString()).apply();
    }

    public static Map<String, Result> results(Context c) {
        Map<String, Result> out = new HashMap<>();
        try {
            JSONObject o = new JSONObject(prefs(c).getString("results", "{}"));
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject r = o.optJSONObject(k);
                if (r != null) out.put(k, Result.fromJson(r));
            }
        } catch (JSONException ignored) { }
        return out;
    }

    public static void saveResults(Context c, Map<String, Result> map) {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, Result> e : map.entrySet()) {
            try {
                o.put(e.getKey(), e.getValue().toJson());
            } catch (JSONException ignored) { }
        }
        prefs(c).edit().putString("results", o.toString()).putLong("lastCheck", System.currentTimeMillis()).apply();
    }

    public static long lastCheck(Context c) {
        return prefs(c).getLong("lastCheck", 0);
    }

    public static int interval(Context c) {
        return prefs(c).getInt("interval", 15);
    }

    public static void setInterval(Context c, int minutes) {
        prefs(c).edit().putInt("interval", Math.max(15, minutes)).apply();
    }

    public static int theme(Context c) {
        return prefs(c).getInt("theme", 0);
    }

    public static void setTheme(Context c, int idx) {
        prefs(c).edit().putInt("theme", idx).apply();
    }

    public static boolean notifyEnd(Context c) {
        return prefs(c).getBoolean("notifyEnd", false);
    }

    public static void setNotifyEnd(Context c, boolean v) {
        prefs(c).edit().putBoolean("notifyEnd", v).apply();
    }

    /** Итог пакетного добавления. */
    public static class AddReport {
        public final List<Channel> added = new ArrayList<>();
        public int duplicates;
        public final List<String> invalid = new ArrayList<>();

        public String summary() {
            StringBuilder sb = new StringBuilder("Добавлено: " + added.size());
            if (duplicates > 0) sb.append("\nУже были в списке: ").append(duplicates);
            if (!invalid.isEmpty()) {
                sb.append("\nНе распознано: ").append(invalid.size());
                for (int i = 0; i < Math.min(8, invalid.size()); i++) sb.append("\n  • ").append(invalid.get(i));
                if (invalid.size() > 8) sb.append("\n  … и ещё ").append(invalid.size() - 8);
            }
            return sb.toString();
        }
    }

    /** Добавляет каналы (вызывать не из главного потока: /c/-ссылки разрешаются через сеть). */
    public static AddReport addMany(Context c, List<String> raw, boolean replace) {
        AddReport rep = new AddReport();
        List<Channel> resolved = new ArrayList<>();
        for (String s : raw) {
            try {
                resolved.add(ChannelInput.resolve(s));
            } catch (Exception e) {
                rep.invalid.add(s + " — " + Util.errorText(e));
            }
        }
        synchronized (LOCK) {
            List<Channel> list = replace ? new ArrayList<>() : channels(c);
            for (Channel ch : resolved) {
                boolean dup = false;
                for (Channel x : list) if (x.key.equalsIgnoreCase(ch.key)) { dup = true; break; }
                if (dup) rep.duplicates++;
                else {
                    list.add(ch);
                    rep.added.add(ch);
                }
            }
            saveChannels(c, list);
            if (replace) {
                Map<String, Result> res = results(c);
                Map<String, Result> keep = new HashMap<>();
                for (Channel ch : list) if (res.containsKey(ch.key)) keep.put(ch.key, res.get(ch.key));
                saveResults(c, keep);
            }
        }
        return rep;
    }

    public static void remove(Context c, String key) {
        synchronized (LOCK) {
            List<Channel> list = channels(c);
            Iterator<Channel> it = list.iterator();
            while (it.hasNext()) if (it.next().key.equals(key)) it.remove();
            saveChannels(c, list);
            Map<String, Result> res = results(c);
            res.remove(key);
            saveResults(c, res);
        }
    }

    public static String exportText(Context c) {
        List<Channel> list = channels(c);
        StringBuilder sb = new StringBuilder("# LiveRadar — " + list.size() + " каналов\n");
        for (Channel ch : list) sb.append(ch.pageUrl()).append('\n');
        return sb.toString();
    }

    /** Эфиры по убыванию зрителей; без данных о зрителях — в конце, раньше начавшиеся выше. */
    public static List<Channel> liveSorted(List<Channel> channels, final Map<String, Result> res) {
        List<Channel> live = new ArrayList<>();
        for (Channel ch : channels) {
            Result r = res.get(ch.key);
            if (r != null && r.live) live.add(ch);
        }
        Collections.sort(live, (a, b) -> {
            Result ra = res.get(a.key), rb = res.get(b.key);
            int d = Long.compare(rb.viewersNum, ra.viewersNum);
            if (d != 0) return d;
            long sa = ra.startedAt > 0 ? ra.startedAt : Long.MAX_VALUE;
            long sb = rb.startedAt > 0 ? rb.startedAt : Long.MAX_VALUE;
            return Long.compare(sa, sb);
        });
        return live;
    }
}
