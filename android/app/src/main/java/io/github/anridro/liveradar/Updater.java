package io.github.anridro.liveradar;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/** Проверка обновлений: последний выпуск «android-v…» на GitHub и APK своей версии (Lite или BIG). */
public final class Updater {
    private Updater() { }

    public static final class Info {
        public String version;   // «1.3.0»
        public String apkUrl;    // прямая ссылка на APK своей версии
        public String pageUrl;   // страница выпуска
        public String notes;
        public boolean newer;
    }

    /** Сравнение «1.2.10» и «1.3»: >0, если a новее b. */
    static int cmp(String a, String b) {
        String[] x = a.split("[.-]"), y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    static int num(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Запрос к GitHub (не из главного потока). */
    public static Info check(Context c) throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "application/vnd.github+json");
        JSONArray a = new JSONArray(Http.get(Diag.REPO.replace("https://github.com/", "https://api.github.com/repos/") + "/releases?per_page=30", h));
        String want = BuildConfig.BYPASS ? "BIG" : "Lite";
        for (int i = 0; i < a.length(); i++) {
            JSONObject r = a.getJSONObject(i);
            String tag = r.optString("tag_name");
            if (r.optBoolean("draft") || r.optBoolean("prerelease") || !tag.startsWith("android-v")) continue;
            Info info = new Info();
            info.version = tag.substring("android-v".length());
            info.pageUrl = r.optString("html_url", Diag.REPO + "/releases");
            info.notes = r.optString("body", "");
            JSONArray as = r.optJSONArray("assets");
            if (as != null) for (int j = 0; j < as.length(); j++) {
                JSONObject f = as.getJSONObject(j);
                String n = f.optString("name");
                if (n.endsWith(".apk") && n.contains("-" + want + "-")) info.apkUrl = f.optString("browser_download_url");
            }
            info.newer = cmp(info.version, BuildConfig.VERSION_NAME) > 0;
            Store.prefs(c).edit().putLong("updateChecked", System.currentTimeMillis())
                    .putString("updateLatest", info.newer ? info.version : "").apply();
            return info;
        }
        throw new java.io.IOException("на GitHub нет выпусков для Android");
    }

    /** Пора ли проверить обновления автоматически (раз в сутки). */
    public static boolean due(Context c) {
        return System.currentTimeMillis() - Store.prefs(c).getLong("updateChecked", 0) > 24 * 3600_000L;
    }

    /** Известная новая версия (по последней проверке) или пусто. */
    public static String known(Context c) {
        String v = Store.prefs(c).getString("updateLatest", "");
        return v.isEmpty() || cmp(v, BuildConfig.VERSION_NAME) <= 0 ? "" : v;
    }
}
