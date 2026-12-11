package io.github.anridro.liveradar;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Проверка канала YouTube по странице /streams (ytInitialData). */
public final class YouTube {
    private YouTube() { }

    static final Pattern VIEWERS_HINT = Pattern.compile("зрител|смотр|watching|viewers", Pattern.CASE_INSENSITIVE);
    static final Pattern NUMBER_RE = Pattern.compile("\\d[\\d\\s.,  ]*(?:\\s*(?:тыс\\.?|млн|млрд|K|M|B))?", Pattern.CASE_INSENSITIVE);
    static final Pattern LIVE_TEXT = Pattern.compile("В ЭФИРЕ|^LIVE$|EN VIVO|DIREKT", Pattern.CASE_INSENSITIVE);

    static Map<String, String> headers() {
        Map<String, String> h = new HashMap<>();
        // Пропускаем страницу согласия на cookies (бывает в Европе).
        h.put("Cookie", "SOCS=CAI; CONSENT=YES+1");
        return h;
    }

    static String extractJsonVar(String html, String marker) {
        int start = html.indexOf(marker);
        if (start == -1) return null;
        int js = html.indexOf('{', start + marker.length());
        if (js == -1) return null;
        int depth = 0;
        boolean inStr = false, esc = false;
        for (int i = js; i < html.length(); i++) {
            char ch = html.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (ch == '\\') esc = true;
                else if (ch == '"') inStr = false;
            } else if (ch == '"') {
                inStr = true;
            } else if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) return html.substring(js, i + 1);
            }
        }
        return null;
    }

    /** Начало ytInitialData в странице (-1 — нет). */
    static int dataStart(String html) {
        int i = html.indexOf("var ytInitialData");
        if (i < 0) i = html.indexOf("window[\"ytInitialData\"]");
        return i;
    }

    /** Объект JSON, начинающийся с '{' в позиции brace (с учётом строк и экранирования). */
    static String objectAt(String html, int brace) {
        int depth = 0;
        boolean inStr = false, esc = false;
        for (int i = brace; i < html.length(); i++) {
            char ch = html.charAt(i);
            if (inStr) {
                if (esc) esc = false;
                else if (ch == '\\') esc = true;
                else if (ch == '"') inStr = false;
            } else if (ch == '"') {
                inStr = true;
            } else if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) return html.substring(brace, i + 1);
            }
        }
        return null;
    }

    /**
     * Небольшие куски ytInitialData с нужным ключом — вместо разбора всей страницы целиком
     * (полный разбор занимал десятки мегабайт памяти и на слабых телефонах ронял приложение).
     */
    static List<JSONObject> pieces(String html, int from, String key, int max) {
        List<JSONObject> out = new ArrayList<>();
        String needle = "\"" + key + "\":{";
        int i = from;
        while (out.size() < max && (i = html.indexOf(needle, i)) != -1) {
            int brace = i + needle.length() - 1;
            String obj = objectAt(html, brace);
            if (obj == null) break;
            try {
                out.add(new JSONObject(obj));
            } catch (JSONException ignored) { }
            i = brace + obj.length();
        }
        return out;
    }

    /** Путь вида "a.b.c" (массивы — числом). */
    static Object path(Object o, String p) {
        for (String k : p.split("\\.")) {
            if (o instanceof JSONObject) o = ((JSONObject) o).opt(k);
            else if (o instanceof JSONArray) {
                try {
                    o = ((JSONArray) o).opt(Integer.parseInt(k));
                } catch (NumberFormatException e) {
                    return null;
                }
            } else return null;
            if (o == null) return null;
        }
        return o;
    }

    static String pathStr(Object o, String p) {
        Object v = path(o, p);
        return v instanceof String ? (String) v : null;
    }

    static boolean lockupIsLive(JSONObject lockup) {
        JSONArray ov = (JSONArray) opt(path(lockup, "contentImage.thumbnailViewModel.overlays"), JSONArray.class);
        if (ov == null) return false;
        for (int i = 0; i < ov.length(); i++) {
            JSONObject o = ov.optJSONObject(i);
            if (o == null) continue;
            JSONArray badges = (JSONArray) opt(path(o, "thumbnailBottomOverlayViewModel.badges"), JSONArray.class);
            if (badges == null) badges = (JSONArray) opt(path(o, "thumbnailOverlayBadgeViewModel.thumbnailBadges"), JSONArray.class);
            if (badges == null) continue;
            for (int b = 0; b < badges.length(); b++) {
                JSONObject vm = (JSONObject) opt(path(badges.opt(b), "thumbnailBadgeViewModel"), JSONObject.class);
                if (vm == null) continue;
                if ("THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE".equals(vm.optString("badgeStyle"))) return true;
                if (LIVE_TEXT.matcher(vm.optString("text")).find()) return true;
            }
        }
        return false;
    }

    static Object opt(Object v, Class<?> cls) {
        return cls.isInstance(v) ? v : null;
    }

    static String clean(String s) {
        return s.replace(' ', ' ').replace(' ', ' ').trim();
    }

    static String viewersFromRows(JSONArray rows) {
        if (rows == null) return null;
        for (int i = 0; i < rows.length(); i++) {
            JSONArray parts = (JSONArray) opt(path(rows.opt(i), "metadataParts"), JSONArray.class);
            if (parts == null) continue;
            for (int p = 0; p < parts.length(); p++) {
                String t = pathStr(parts.opt(p), "text.content");
                if (t != null && VIEWERS_HINT.matcher(t).find()) {
                    Matcher m = NUMBER_RE.matcher(t);
                    if (m.find()) return clean(m.group());
                }
            }
        }
        return null;
    }

    static String runsText(JSONObject o) {
        if (o == null) return "";
        if (o.has("simpleText")) return o.optString("simpleText");
        JSONArray runs = o.optJSONArray("runs");
        StringBuilder sb = new StringBuilder();
        if (runs != null) for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text"));
        }
        return sb.toString();
    }

    public static Result parse(String html) throws IOException {
        int start = dataStart(html);
        if (start < 0) throw new IOException("страница канала не распознана");
        Result r = new Result();
        r.platform = "youtube";
        java.util.regex.Matcher cm = java.util.regex.Pattern.compile("\"externalId\":\"(UC[\\w-]{22})\"").matcher(html);
        if (cm.find()) r.channelId = cm.group(1);

        List<JSONObject> headers = pieces(html, start, "pageHeaderViewModel", 1);
        if (!headers.isEmpty()) {
            JSONObject h = headers.get(0);
            JSONArray src = (JSONArray) opt(path(h, "image.decoratedAvatarViewModel.avatar.avatarViewModel.image.sources"), JSONArray.class);
            if (src != null) {
                int bestW = -1;
                for (int i = 0; i < src.length(); i++) {
                    JSONObject s = src.optJSONObject(i);
                    if (s == null) continue;
                    if (s.optInt("width") > bestW) {
                        bestW = s.optInt("width");
                        String u = s.optString("url");
                        r.avatar = u.startsWith("//") ? "https:" + u : u;
                    }
                }
            }
            JSONArray rows = (JSONArray) opt(path(h, "metadata.contentMetadataViewModel.metadataRows"), JSONArray.class);
            if (rows != null) for (int i = 0; i < rows.length() && r.handle == null; i++) {
                JSONArray parts = (JSONArray) opt(path(rows.opt(i), "metadataParts"), JSONArray.class);
                if (parts == null) continue;
                for (int p = 0; p < parts.length(); p++) {
                    String t = pathStr(parts.opt(p), "text.content");
                    if (t != null && t.startsWith("@")) { r.handle = t; break; }
                }
            }
            r.channelTitle = pathStr(h, "title.dynamicTextViewModel.text.content");
        }

        for (JSONObject lockup : pieces(html, start, "lockupViewModel", 40)) {
            if (!lockupIsLive(lockup)) continue;
            JSONObject meta = (JSONObject) opt(path(lockup, "metadata.lockupMetadataViewModel"), JSONObject.class);
            r.live = true;
            r.videoId = lockup.optString("contentId", null);
            r.title = meta == null ? "" : pathStr(meta, "title.content");
            if (meta != null) {
                r.viewers = viewersFromRows((JSONArray) opt(path(meta, "metadata.contentMetadataViewModel.metadataRows"), JSONArray.class));
            }
            break;
        }

        if (!r.live) {
            for (JSONObject v : pieces(html, start, "videoRenderer", 40)) {
                boolean live = false;
                JSONArray ov = v.optJSONArray("thumbnailOverlays");
                if (ov != null) for (int i = 0; i < ov.length(); i++) {
                    if ("LIVE".equals(pathStr(ov.opt(i), "thumbnailOverlayTimeStatusRenderer.style"))) live = true;
                }
                JSONArray badges = v.optJSONArray("badges");
                if (badges != null) for (int i = 0; i < badges.length(); i++) {
                    if ("BADGE_STYLE_TYPE_LIVE_NOW".equals(pathStr(badges.opt(i), "metadataBadgeRenderer.style"))) live = true;
                }
                if (!live) continue;
                r.live = true;
                r.videoId = v.optString("videoId", null);
                r.title = runsText(v.optJSONObject("title"));
                Matcher m = NUMBER_RE.matcher(runsText(v.optJSONObject("viewCountText")));
                if (m.find()) r.viewers = clean(m.group());
                break;
            }
        }
        if (r.title == null) r.title = "";
        r.viewersNum = Util.viewersNum(r.viewers);
        if (r.live && r.videoId != null) r.url = "https://www.youtube.com/watch?v=" + r.videoId;
        return r;
    }

    public static Result check(Channel ch) throws IOException {
        String html = Http.get(ch.url, headers());
        Result r = parse(html);
        r.upcoming = YtPace.hasUpcoming(html);
        return r;
    }

    /** Время начала эфира со страницы просмотра. */
    public static long streamStart(String videoId) {
        try {
            String html = Http.get("https://www.youtube.com/watch?v=" + videoId, headers());
            Matcher m = Pattern.compile("\"liveBroadcastDetails\":\\{[^}]*?\"startTimestamp\":\"([^\"]+)\"").matcher(html);
            if (!m.find()) {
                m = Pattern.compile("\"startTimestamp\":\"([^\"]+)\"").matcher(html);
                if (!m.find()) return 0;
            }
            return Util.parseTime(m.group(1));
        } catch (IOException e) {
            return 0;
        }
    }
}
