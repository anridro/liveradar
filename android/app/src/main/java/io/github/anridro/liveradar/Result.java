package io.github.anridro.liveradar;

import org.json.JSONException;
import org.json.JSONObject;

/** Результат последней проверки канала. */
public class Result {
    public String platform;
    public boolean live;
    public String avatar;
    public String handle;
    public String channelTitle;
    public String title;
    public String viewers;      // как показывать: «3 371», «1,2 тыс.»
    public long viewersNum = -1; // для сортировки
    public long startedAt;      // мс, 0 — неизвестно
    public String videoId;      // идентификатор эфира (для уведомлений)
    public String category;
    public String url;          // ссылка на эфир
    public String error;
    public long checkedAt;
    public String notifiedVideoId;
    public String channelId;     // YouTube: UC… — чтобы находить один канал под разными ссылками
    // YouTube, безопасный темп (YtPace): id видео из RSS-ленты, когда открывали страницу, есть ли запланированный эфир
    public String feedIds;
    public long feedBad, pageAt;
    public boolean upcoming;
    /** Не сохраняется: в этот раз хватило ленты, страницу не открывали. */
    public transient boolean viaFeed;
    /** Не сохраняется: ошибка была сетевой (похоже на блокировку). */
    public transient boolean netError;

    public String displayName(Channel ch) {
        if (handle != null && !handle.isEmpty()) return handle;
        if (channelTitle != null && !channelTitle.isEmpty()) return channelTitle;
        return ch.label;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("platform", platform);
            o.put("live", live);
            o.put("avatar", avatar);
            o.put("handle", handle);
            o.put("channelTitle", channelTitle);
            o.put("title", title);
            o.put("viewers", viewers);
            o.put("viewersNum", viewersNum);
            o.put("startedAt", startedAt);
            o.put("videoId", videoId);
            o.put("category", category);
            o.put("url", url);
            o.put("error", error);
            o.put("checkedAt", checkedAt);
            o.put("notifiedVideoId", notifiedVideoId);
            o.put("channelId", channelId);
            o.put("feedIds", feedIds);
            o.put("feedBad", feedBad);
            o.put("pageAt", pageAt);
            o.put("upcoming", upcoming);
        } catch (JSONException ignored) { }
        return o;
    }

    private static String str(JSONObject o, String k) {
        return o.isNull(k) ? null : o.optString(k, null);
    }

    public static Result fromJson(JSONObject o) {
        Result r = new Result();
        r.platform = str(o, "platform");
        r.live = o.optBoolean("live");
        r.avatar = str(o, "avatar");
        r.handle = str(o, "handle");
        r.channelTitle = str(o, "channelTitle");
        r.title = str(o, "title");
        r.viewers = str(o, "viewers");
        r.viewersNum = o.optLong("viewersNum", -1);
        r.startedAt = o.optLong("startedAt", 0);
        r.videoId = str(o, "videoId");
        r.category = str(o, "category");
        r.url = str(o, "url");
        r.error = str(o, "error");
        r.checkedAt = o.optLong("checkedAt", 0);
        r.notifiedVideoId = str(o, "notifiedVideoId");
        r.channelId = str(o, "channelId");
        r.feedIds = str(o, "feedIds");
        r.feedBad = o.optLong("feedBad", 0);
        r.pageAt = o.optLong("pageAt", 0);
        r.upcoming = o.optBoolean("upcoming");
        return r;
    }
}
