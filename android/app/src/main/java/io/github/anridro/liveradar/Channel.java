package io.github.anridro.liveradar;

import org.json.JSONException;
import org.json.JSONObject;

/** Отслеживаемый канал. key: "@nick", "channel/UC…", "twitch:login", "kick:slug". */
public class Channel {
    public String key;
    public String url;
    public String label;
    public String platform; // youtube | twitch | kick
    /** Для старых ссылок /c/ и /user/: адрес, который нужно разрешить в channel id. */
    public String resolveUrl;

    public Channel(String key, String url, String label, String platform) {
        this.key = key;
        this.url = url;
        this.label = label;
        this.platform = platform;
    }

    public static Channel resolveLater(String url) {
        Channel c = new Channel(null, null, null, "youtube");
        c.resolveUrl = url;
        return c;
    }

    /** Ник/логин без префикса площадки. */
    public String name() {
        int i = key.indexOf(':');
        if (i >= 0 && !"youtube".equals(platform)) return key.substring(i + 1);
        return key;
    }

    /** Ссылка на канал (для открытия, когда эфира нет). */
    public String pageUrl() {
        return url.replaceAll("/streams$", "");
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("key", key);
            o.put("url", url);
            o.put("label", label);
            o.put("platform", platform);
        } catch (JSONException ignored) { }
        return o;
    }

    public static Channel fromJson(JSONObject o) {
        String key = o.optString("key");
        String platform = o.optString("platform", "");
        if (platform.isEmpty()) {
            platform = key.startsWith("twitch:") ? "twitch" : key.startsWith("kick:") ? "kick" : "youtube";
        }
        return new Channel(key, o.optString("url"), o.optString("label", key), platform);
    }
}
