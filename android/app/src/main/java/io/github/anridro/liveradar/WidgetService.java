package io.github.anridro.liveradar;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Строки списка в виджете. */
public class WidgetService extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext());
    }

    static class Factory implements RemoteViewsFactory {
        final Context c;
        List<Channel> live = new ArrayList<>();
        Map<String, Result> res = new HashMap<>();

        Factory(Context c) {
            this.c = c;
        }

        @Override public void onCreate() { }

        @Override
        public void onDataSetChanged() {
            res = Store.results(c);
            live = Store.liveVisible(c, Store.channels(c), res);
        }

        @Override public void onDestroy() { }

        @Override
        public int getCount() {
            return live.size();
        }

        @Override
        public RemoteViews getViewAt(int pos) {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_item);
            if (pos >= live.size()) return v;
            Channel ch = live.get(pos);
            Result r = res.get(ch.key);
            if (r == null) return v;

            v.setTextViewText(R.id.i_badge, Palette.platformShort(ch.platform));
            int badge = "twitch".equals(ch.platform) ? R.drawable.badge_tw
                    : "kick".equals(ch.platform) ? R.drawable.badge_kick : R.drawable.badge_yt;
            v.setInt(R.id.i_badge, "setBackgroundResource", badge);
            v.setTextColor(R.id.i_badge, "kick".equals(ch.platform) ? 0xFF000000 : 0xFFFFFFFF);
            v.setTextViewText(R.id.i_name, r.displayName(ch));
            v.setTextViewText(R.id.i_viewers, r.viewers != null ? "👁 " + r.viewers : "");
            v.setTextViewText(R.id.i_title, r.title == null ? "" : r.title);

            StringBuilder info = new StringBuilder();
            if (r.startedAt > 0) info.append("⏱ с ").append(Util.hhmm(r.startedAt));
            if (r.category != null) {
                if (info.length() > 0) info.append(" · ");
                info.append(r.category);
            }
            v.setTextViewText(R.id.i_info, info.toString());

            Bitmap av = Avatars.cached(c, r.avatar);
            if (av != null) v.setImageViewBitmap(R.id.i_avatar, av);
            else v.setImageViewResource(R.id.i_avatar, R.mipmap.ic_launcher);

            String url = r.url != null ? r.url : ch.pageUrl();
            v.setOnClickFillInIntent(R.id.i_root, new Intent().setData(Uri.parse(url)));
            return v;
        }

        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int pos) { return pos < live.size() ? live.get(pos).key.hashCode() : pos; }
        @Override public boolean hasStableIds() { return true; }
    }
}
