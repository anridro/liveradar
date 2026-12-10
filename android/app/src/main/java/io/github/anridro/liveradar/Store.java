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
        pruneDismissed(c, map);
    }

    public static long lastCheck(Context c) {
        return prefs(c).getLong("lastCheck", 0);
    }

    public static int interval(Context c) {
        return prefs(c).getInt("interval", 15);
    }

    public static void setInterval(Context c, int minutes) {
        prefs(c).edit().putInt("interval", Math.max(5, minutes)).apply();
    }

    /** Масштаб шрифта, %: 80…150. */
    public static int fontScale(Context c) {
        return prefs(c).getInt("fontScale", 100);
    }

    public static void setFontScale(Context c, int pct) {
        prefs(c).edit().putInt("fontScale", Math.max(70, Math.min(160, pct))).apply();
    }

    /** Свои цвета темы: фон, островок, фон островка, кнопки (или null). */
    public static int[] customColors(Context c) {
        String v = prefs(c).getString("themeColors", "");
        String[] p = v.split(",");
        if (p.length != 4) return null;
        try {
            int[] out = new int[4];
            for (int i = 0; i < 4; i++) out[i] = (int) Long.parseLong(p[i].trim(), 16);
            return out;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static void setCustomColors(Context c, int[] colors) {
        if (colors == null) {
            prefs(c).edit().remove("themeColors").apply();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format("%08X", colors[i]));
        }
        prefs(c).edit().putString("themeColors", sb.toString()).apply();
    }

    /** Пункты меню ⋮, которые показывать. */
    public static boolean menuItem(Context c, String key) {
        return prefs(c).getBoolean("menu_" + key, true);
    }

    public static void setMenuItem(Context c, String key, boolean on) {
        prefs(c).edit().putBoolean("menu_" + key, on).apply();
    }

    /** Свои настройки поверх темы: шрифт, эффект, прозрачность карточек (-1 — как в теме). */
    public static int fontFace(Context c) { return prefs(c).getInt("fontFace", -1); }
    public static int effect(Context c) { return prefs(c).getInt("effect", -1); }
    public static int opacity(Context c) { return prefs(c).getInt("opacity", -1); }
    public static void setLook(Context c, String key, int v) { prefs(c).edit().putInt(key, v).apply(); }
    public static void resetLook(Context c) { prefs(c).edit().remove("fontFace").remove("effect").remove("opacity").apply(); }

    public static int theme(Context c) {
        return prefs(c).getInt("theme", 0);
    }

    public static void setTheme(Context c, int idx) {
        // готовая тема задаёт свой шрифт и эффект: сбрасываем ручные настройки
        prefs(c).edit().putInt("theme", idx).remove("themeColors").remove("fontFace").remove("effect").remove("opacity").apply();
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
            if (duplicates > 0) sb.append("\nУже были в списке (в том числе под другой ссылкой): ").append(duplicates);
            if (!invalid.isEmpty()) {
                sb.append("\nНе распознано: ").append(invalid.size());
                for (int i = 0; i < Math.min(8, invalid.size()); i++) sb.append("\n  • ").append(invalid.get(i));
                if (invalid.size() > 8) sb.append("\n  … и ещё ").append(invalid.size() - 8);
            }
            return sb.toString();
        }
    }

    /**
     * Добавляет каналы, предварительно проверив, что они существуют (вызывать не из главного потока).
     * Несуществующие и недоступные ссылки не добавляются — они попадают в отчёт.
     */
    public static AddReport addMany(Context c, List<String> raw, boolean replace, Checker.Progress progress) {
        AddReport rep = new AddReport();
        List<Channel> existing = replace ? new ArrayList<>() : channels(c);
        List<Channel> toProbe = new ArrayList<>();
        for (String s : raw) {
            Channel ch;
            try {
                ch = ChannelInput.resolve(s);
            } catch (Exception e) {
                rep.invalid.add(s + " — " + Util.errorText(e));
                continue;
            }
            boolean dup = false;
            for (Channel x : existing) if (x.key.equalsIgnoreCase(ch.key)) { dup = true; break; }
            for (Channel x : toProbe) if (x.key.equalsIgnoreCase(ch.key)) { dup = true; break; }
            if (dup) rep.duplicates++;
            else toProbe.add(ch);
        }
        Map<String, Result> probed = toProbe.isEmpty() ? new HashMap<>() : Checker.probeMany(c, toProbe, progress);
        List<Channel> ok = new ArrayList<>();
        for (Channel ch : toProbe) {
            Result r = probed.get(ch.key);
            if (r == null) rep.invalid.add(ch.pageUrl() + " — не удалось проверить");
            else if (r.error != null) {
                rep.invalid.add(ch.pageUrl() + " — " + (r.netError ? "нет связи, попробуйте позже" : r.error));
            } else {
                if (r.handle != null && "youtube".equals(ch.platform)) ch.label = r.handle;
                ok.add(ch);
            }
        }
        synchronized (LOCK) {
            List<Channel> list = replace ? new ArrayList<>() : channels(c);
            Map<String, Result> res = replace ? new HashMap<>() : results(c);
            // тот же канал под другой ссылкой: сравниваем channelId/ник проверенного канала с уже известными
            java.util.Set<String> ids = new java.util.HashSet<>();
            for (Channel x : list) ids.addAll(tokens(x, res.get(x.key)));
            List<Channel> uniq = new ArrayList<>();
            for (Channel ch : ok) {
                List<String> tk = tokens(ch, probed.get(ch.key));
                boolean dup = false;
                for (String t : tk) if (ids.contains(t)) { dup = true; break; }
                if (dup) { rep.duplicates++; continue; }
                ids.addAll(tk);
                uniq.add(ch);
            }
            ok = uniq;
            if (replace) {
                Map<String, Result> old = results(c);
                for (Channel ch : ok) if (old.containsKey(ch.key)) res.put(ch.key, old.get(ch.key));
            }
            for (Channel ch : ok) {
                boolean dup = false;
                for (Channel x : list) if (x.key.equalsIgnoreCase(ch.key)) { dup = true; break; }
                if (dup) { rep.duplicates++; continue; }
                list.add(ch);
                rep.added.add(ch);
                res.put(ch.key, probed.get(ch.key));
            }
            saveChannels(c, list);
            saveResults(c, res);
        }
        return rep;
    }

    /** Замена ссылки канала (с проверкой). null — успешно, иначе текст ошибки. */
    public static String replaceChannel(Context c, String oldKey, String raw) {
        Channel ch;
        try {
            ch = ChannelInput.resolve(raw);
        } catch (Exception e) {
            return Util.errorText(e);
        }
        synchronized (LOCK) {
            for (Channel x : channels(c)) {
                if (x.key.equalsIgnoreCase(ch.key) && !x.key.equals(oldKey)) return "этот канал уже есть в списке";
            }
        }
        List<Channel> one = new ArrayList<>();
        one.add(ch);
        Result r = Checker.probeMany(c, one, null).get(ch.key);
        if (r == null) return "не удалось проверить";
        if (r.error != null) return r.netError ? "нет связи, попробуйте позже" : r.error;
        if (r.handle != null && "youtube".equals(ch.platform)) ch.label = r.handle;
        synchronized (LOCK) {
            List<Channel> list = channels(c);
            Map<String, Result> res = results(c);
            boolean found = false;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).key.equals(oldKey)) {
                    list.set(i, ch);
                    found = true;
                    break;
                }
            }
            if (!found) list.add(ch);
            res.remove(oldKey);
            res.put(ch.key, r);
            saveChannels(c, list);
            saveResults(c, res);
        }
        return null;
    }

    /** Сдвинуть канал вверх (-1) или вниз (+1). */
    public static void move(Context c, String key, int dir) {
        synchronized (LOCK) {
            List<Channel> list = channels(c);
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).key.equals(key)) {
                    int j = i + dir;
                    if (j < 0 || j >= list.size()) return;
                    Channel t = list.get(i);
                    list.set(i, list.get(j));
                    list.set(j, t);
                    saveChannels(c, list);
                    return;
                }
            }
        }
    }

    public static void removeAll(Context c) {
        synchronized (LOCK) {
            saveChannels(c, new ArrayList<>());
            saveResults(c, new HashMap<>());
        }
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

    // ---------- повторы: один канал, добавленный разными ссылками (@ник и /channel/UC…) ----------
    /** Признаки канала: channelId (UC…), @ник без учёта регистра, идущий эфир. Записи с общим признаком — один канал. */
    static List<String> tokens(Channel ch, Result r) {
        List<String> t = new ArrayList<>();
        if (!"youtube".equals(ch.platform)) { t.add(ch.key.toLowerCase(java.util.Locale.ROOT)); return t; }
        if (r != null && r.channelId != null) t.add("yt:" + r.channelId);
        if (ch.key.startsWith("channel/UC")) t.add("yt:" + ch.key.substring(8));
        if (r != null && r.handle != null) t.add("yth:" + r.handle.replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT));
        if (ch.key.startsWith("@")) {
            String k = ch.key;
            try { k = java.net.URLDecoder.decode(k, "UTF-8"); } catch (Exception ignored) { }
            t.add("yth:" + k.replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT));
        }
        if (r != null && r.live && r.videoId != null) t.add("v:" + r.videoId);
        if (t.isEmpty()) t.add(ch.key.toLowerCase(java.util.Locale.ROOT));
        return t;
    }

    /** Первый признак — для сравнения нового канала с уже добавленными. */
    static String identity(Channel ch, Result r) {
        return tokens(ch, r).get(0);
    }

    /** Группы повторов: в каждой первая запись — основная, остальные лишние. */
    public static List<List<Channel>> duplicateGroups(List<Channel> channels, Map<String, Result> res) {
        int n = channels.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        Map<String, Integer> seen = new HashMap<>();
        for (int i = 0; i < n; i++) {
            for (String t : tokens(channels.get(i), res.get(channels.get(i).key))) {
                Integer j = seen.get(t);
                if (j == null) { seen.put(t, i); continue; }
                int a = find(parent, i), b = find(parent, j);
                if (a != b) parent[Math.max(a, b)] = Math.min(a, b);
            }
        }
        Map<Integer, List<Channel>> by = new java.util.TreeMap<>();
        for (int i = 0; i < n; i++) {
            int root = find(parent, i);
            if (!by.containsKey(root)) by.put(root, new ArrayList<>());
            by.get(root).add(channels.get(i));
        }
        List<List<Channel>> out = new ArrayList<>();
        for (List<Channel> g : by.values()) if (g.size() > 1) out.add(g);
        return out;
    }

    static int find(int[] p, int i) {
        while (p[i] != i) { p[i] = p[p[i]]; i = p[i]; }
        return i;
    }

    public static java.util.Set<String> duplicateExtras(List<Channel> channels, Map<String, Result> res) {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (List<Channel> g : duplicateGroups(channels, res)) for (int i = 1; i < g.size(); i++) s.add(g.get(i).key);
        return s;
    }

    /** Каналы без повторов (для показа). */
    public static List<Channel> withoutDuplicates(List<Channel> channels, Map<String, Result> res) {
        java.util.Set<String> ex = duplicateExtras(channels, res);
        if (ex.isEmpty()) return channels;
        List<Channel> out = new ArrayList<>();
        for (Channel ch : channels) if (!ex.contains(ch.key)) out.add(ch);
        return out;
    }

    public static int removeKeys(Context c, java.util.Set<String> keys) {
        synchronized (LOCK) {
            List<Channel> list = channels(c);
            int before = list.size();
            Iterator<Channel> it = list.iterator();
            while (it.hasNext()) if (keys.contains(it.next().key)) it.remove();
            saveChannels(c, list);
            Map<String, Result> res = results(c);
            for (String k : keys) res.remove(k);
            saveResults(c, res);
            return before - list.size();
        }
    }

    public static String exportText(Context c) {
        List<Channel> list = channels(c);
        StringBuilder sb = new StringBuilder("# LiveRadar — " + list.size() + " каналов\n");
        for (Channel ch : list) sb.append(ch.pageUrl()).append('\n');
        return sb.toString();
    }

    // ---------- пауза и остановка проверок ----------
    /** До какого времени проверки на паузе (0 — не на паузе). */
    public static long pausedUntil(Context c) {
        return prefs(c).getLong("pausedUntil", 0);
    }

    public static void setPausedUntil(Context c, long t) {
        prefs(c).edit().putLong("pausedUntil", t).apply();
    }

    /** Проверки остановлены, пока их не включат снова. */
    public static boolean stopped(Context c) {
        return prefs(c).getBoolean("stopped", false);
    }

    public static void setStopped(Context c, boolean v) {
        prefs(c).edit().putBoolean("stopped", v).apply();
    }

    /** Автоматические проверки разрешены (ручная проверка кнопкой ⟳ работает всегда). */
    public static boolean autoChecks(Context c) {
        return !stopped(c) && System.currentTimeMillis() >= pausedUntil(c);
    }

    public static String checkState(Context c) {
        if (stopped(c)) return "остановлены";
        long p = pausedUntil(c);
        if (p > System.currentTimeMillis()) return "пауза до " + Util.hhmm(p);
        return "работают";
    }

    // ---------- режим тишины: каждый день в одно и то же время без уведомлений ----------
    public static boolean quietOn(Context c) {
        return prefs(c).getBoolean("quietOn", false);
    }

    /** Начало и конец тишины, минуты от полуночи (по умолчанию 23:00–08:00). */
    public static int quietFrom(Context c) {
        return prefs(c).getInt("quietFrom", 23 * 60);
    }

    public static int quietTo(Context c) {
        return prefs(c).getInt("quietTo", 8 * 60);
    }

    public static void setQuiet(Context c, boolean on, int from, int to) {
        prefs(c).edit().putBoolean("quietOn", on).putInt("quietFrom", from).putInt("quietTo", to).apply();
    }

    /** Сейчас время тишины (интервал может переходить через полночь). */
    public static boolean inQuiet(Context c) {
        if (!quietOn(c)) return false;
        java.util.Calendar k = java.util.Calendar.getInstance();
        int now = k.get(java.util.Calendar.HOUR_OF_DAY) * 60 + k.get(java.util.Calendar.MINUTE);
        int a = quietFrom(c), b = quietTo(c);
        if (a == b) return false;
        return a < b ? now >= a && now < b : now >= a || now < b;
    }

    public static String hm(int m) {
        return String.format(java.util.Locale.ROOT, "%02d:%02d", m / 60, m % 60);
    }

    // ---------- скрытые эфиры (крестик на плашке: до конца этого эфира) ----------
    static String dismissKey(String key, String videoId) {
        return key + "\n" + (videoId == null ? "" : videoId);
    }

    public static void dismiss(Context c, String key, String videoId) {
        synchronized (LOCK) {
            java.util.Set<String> s = new java.util.HashSet<>(prefs(c).getStringSet("dismissed", new java.util.HashSet<>()));
            s.add(dismissKey(key, videoId));
            prefs(c).edit().putStringSet("dismissed", s).apply();
        }
    }

    public static void undismissAll(Context c) {
        prefs(c).edit().remove("dismissed").apply();
    }

    /** Скрыт ли этот эфир. Скрытие действует, пока идёт тот же эфир (тот же videoId). */
    public static boolean dismissed(Context c, String key, Result r) {
        if (r == null || !r.live) return false;
        return prefs(c).getStringSet("dismissed", java.util.Collections.<String>emptySet()).contains(dismissKey(key, r.videoId));
    }

    /** Убрать отметки об эфирах, которые уже закончились. */
    static void pruneDismissed(Context c, Map<String, Result> res) {
        java.util.Set<String> s = prefs(c).getStringSet("dismissed", null);
        if (s == null || s.isEmpty()) return;
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (Map.Entry<String, Result> e : res.entrySet()) {
            Result r = e.getValue();
            if (r != null && r.live && s.contains(dismissKey(e.getKey(), r.videoId))) keep.add(dismissKey(e.getKey(), r.videoId));
        }
        if (keep.size() != s.size()) prefs(c).edit().putStringSet("dismissed", keep).apply();
    }

    /** Эфиры для показа: без скрытых крестиком. */
    public static List<Channel> liveVisible(Context c, List<Channel> channels, Map<String, Result> res) {
        List<Channel> out = new ArrayList<>();
        for (Channel ch : liveSorted(withoutDuplicates(channels, res), res)) if (!dismissed(c, ch.key, res.get(ch.key))) out.add(ch);
        return out;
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
