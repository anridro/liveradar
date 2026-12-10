package io.github.anridro.liveradar;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.RemoteViews;

import java.util.List;

/** Виджет «Сейчас в эфире». */
public class LiveWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "io.github.anridro.liveradar.WIDGET_REFRESH";

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) mgr.updateAppWidget(id, build(context, id));
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.w_list);
        CheckJob.schedule(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (ACTION_REFRESH.equals(intent.getAction())) {
            CheckJob.runNow(context, true);
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            for (int id : ids(context)) {
                RemoteViews v = build(context, id);
                v.setTextViewText(R.id.w_updated, "обновляю…");
                mgr.updateAppWidget(id, v);
            }
        }
    }

    static int[] ids(Context c) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, LiveWidget.class));
    }

    static RemoteViews build(Context c, int widgetId) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_live);

        List<Channel> live = Store.liveVisible(c, Store.channels(c), Store.results(c));
        v.setTextViewText(R.id.w_title, live.isEmpty() ? c.getString(R.string.app_name) : "🔴 В эфире: " + live.size());
        long last = Store.lastCheck(c);
        v.setTextViewText(R.id.w_updated, Checker.isRunning() ? "обновляю…" : last > 0 ? Util.hhmm(last) : "");

        Intent svc = new Intent(c, WidgetService.class)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        svc.setData(Uri.parse(svc.toUri(Intent.URI_INTENT_SCHEME)));
        v.setRemoteAdapter(R.id.w_list, svc);
        v.setEmptyView(R.id.w_list, R.id.w_empty);

        // Нажатие на эфир — открыть трансляцию (ссылку подставляет WidgetService).
        int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent tpl = PendingIntent.getActivity(c, 100, new Intent(Intent.ACTION_VIEW),
                PendingIntent.FLAG_UPDATE_CURRENT | mutable);
        v.setPendingIntentTemplate(R.id.w_list, tpl);

        PendingIntent refresh = PendingIntent.getBroadcast(c, 101,
                new Intent(c, LiveWidget.class).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_refresh, refresh);

        PendingIntent app = PendingIntent.getActivity(c, 102, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.w_title, app);
        v.setOnClickPendingIntent(R.id.w_empty, app);
        return v;
    }

    public static void updateAll(Context c) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        int[] ids = ids(c);
        if (ids.length == 0) return;
        for (int id : ids) mgr.updateAppWidget(id, build(c, id));
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.w_list);
    }
}
