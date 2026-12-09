package io.github.anridro.liveradar;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Проверка Twitch и Kick. */
public final class Streams {
    private Streams() { }

    static final String TWITCH_CLIENT_ID = "kimne78kx3ncx6brgo4mv6wki5h1ko"; // публичный Client-ID сайта twitch.tv

    public static Result twitch(String login) throws IOException {
        String q = "query { user(login: " + JSONObject.quote(login) + ") { login displayName profileImageURL(width: 150) "
                + "broadcastSettings { title } stream { id createdAt viewersCount game { displayName } } } }";
        Map<String, String> h = new HashMap<>();
        h.put("Client-Id", TWITCH_CLIENT_ID);
        h.put("Content-Type", "text/plain;charset=UTF-8");
        String body;
        try {
            body = new JSONObject().put("query", q).toString();
        } catch (JSONException e) {
            throw new IOException(e);
        }
        String text = Http.post("https://gql.twitch.tv/gql", h, body);
        try {
            Object parsed = text.trim().startsWith("[") ? new JSONArray(text).opt(0) : new JSONObject(text);
            JSONObject j = (JSONObject) parsed;
            JSONObject data = j == null ? null : j.optJSONObject("data");
            if (data == null) {
                JSONArray errs = j == null ? null : j.optJSONArray("errors");
                String msg = errs != null && errs.optJSONObject(0) != null ? errs.optJSONObject(0).optString("message") : "нет данных";
                throw new IOException("Twitch: " + msg);
            }
            JSONObject u = data.optJSONObject("user");
            if (u == null) throw new IOException("Twitch: канал не найден");
            JSONObject st = u.optJSONObject("stream");
            String lg = u.optString("login", login).toLowerCase(Locale.ROOT);
            String name = u.optString("displayName", lg);
            Result r = new Result();
            r.platform = "twitch";
            r.live = st != null;
            r.avatar = u.isNull("profileImageURL") ? null : u.optString("profileImageURL", null);
            r.handle = name;
            r.channelTitle = name;
            JSONObject bs = u.optJSONObject("broadcastSettings");
            r.title = bs == null || bs.isNull("title") ? "" : bs.optString("title", "");
            if (st != null) {
                if (!st.isNull("viewersCount")) {
                    r.viewersNum = st.optLong("viewersCount", -1);
                    if (r.viewersNum >= 0) r.viewers = Util.formatNumber(r.viewersNum);
                }
                r.startedAt = Util.parseTime(st.optString("createdAt", null));
                r.videoId = "tw-" + st.optString("id");
                JSONObject g = st.optJSONObject("game");
                r.category = g == null || g.isNull("displayName") ? null : g.optString("displayName", null);
                r.url = "https://www.twitch.tv/" + lg;
            }
            return r;
        } catch (JSONException | ClassCastException e) {
            throw new IOException("Twitch: неожиданный ответ");
        }
    }

    public static Result kick(String slug) throws IOException {
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "application/json");
        String text;
        try {
            text = Http.get("https://kick.com/api/v2/channels/" + URLEncoder.encode(slug, "UTF-8"), h);
        } catch (Http.StatusException e) {
            if (e.code == 404) throw new IOException("Kick: канал не найден");
            if (e.code == 403 || e.code == 429) throw new IOException("Kick: доступ закрыт (HTTP " + e.code + ")");
            throw new IOException("Kick: HTTP " + e.code);
        }
        JSONObject j;
        try {
            j = new JSONObject(text);
        } catch (JSONException e) {
            throw new IOException("Kick: доступ закрыт (проверка Cloudflare)");
        }
        JSONObject user = j.optJSONObject("user");
        if (!j.has("slug") && user == null) throw new IOException("Kick: неожиданный ответ");
        JSONObject ls = j.optJSONObject("livestream");
        if (ls != null && ls.has("is_live") && !ls.optBoolean("is_live", true)) ls = null;
        String sl = j.optString("slug", slug).toLowerCase(Locale.ROOT);
        String name = user != null ? user.optString("username", sl) : sl;
        Result r = new Result();
        r.platform = "kick";
        r.live = ls != null;
        r.avatar = user == null || user.isNull("profile_pic") ? null : user.optString("profile_pic", null);
        r.handle = name;
        r.channelTitle = name;
        r.title = "";
        if (ls != null) {
            r.title = ls.isNull("session_title") ? "" : ls.optString("session_title", "");
            if (!ls.isNull("viewer_count")) {
                r.viewersNum = ls.optLong("viewer_count", -1);
                if (r.viewersNum >= 0) r.viewers = Util.formatNumber(r.viewersNum);
            }
            String st = ls.isNull("start_time") ? ls.optString("created_at", null) : ls.optString("start_time", null);
            r.startedAt = Util.parseTime(st);
            r.videoId = "kick-" + (ls.has("id") ? ls.optString("id") : String.valueOf(r.startedAt / 60000));
            JSONArray cats = ls.optJSONArray("categories");
            if (cats != null && cats.optJSONObject(0) != null) r.category = cats.optJSONObject(0).optString("name", null);
            r.url = "https://kick.com/" + sl;
        }
        return r;
    }
}
