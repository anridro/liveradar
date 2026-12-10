package io.github.anridro.liveradar;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;

/** Уведомления о начале и окончании эфира. */
public final class Notifier {
    private Notifier() { }

    static final String CH_LIVE = "live";
    static final String CH_END = "end";

    static void ensureChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel live = new NotificationChannel(CH_LIVE, "Начало эфира", NotificationManager.IMPORTANCE_HIGH);
        live.setDescription("Канал начал прямой эфир");
        nm.createNotificationChannel(live);
        NotificationChannel end = new NotificationChannel(CH_END, "Конец эфира", NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(end);
    }

    static PendingIntent open(Context c, String url, int code) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public static void live(Context c, Channel ch, Result r) {
        if (Store.inQuiet(c)) return;   // режим тишины: эфир виден в приложении и виджете, но без уведомления
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return;
        ensureChannels(c);
        String name = r.displayName(ch);
        StringBuilder text = new StringBuilder(r.title == null || r.title.isEmpty() ? "Начался прямой эфир" : r.title);
        StringBuilder sub = new StringBuilder(Palette.platformShort(r.platform));
        if (r.viewers != null) sub.append(" · 👁 ").append(r.viewers);
        if (r.category != null) sub.append(" · ").append(r.category);
        Bitmap av = Avatars.load(c, r.avatar);
        int id = ch.key.hashCode();
        Notification.Builder b = new Notification.Builder(c, CH_LIVE)
                .setSmallIcon(R.drawable.ic_stat_live)
                .setColor(Palette.platformColor(r.platform))
                .setContentTitle("🔴 " + name + " в эфире")
                .setContentText(text)
                .setSubText(sub)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(open(c, r.url != null ? r.url : ch.pageUrl(), id))
                .setWhen(r.startedAt > 0 ? r.startedAt : System.currentTimeMillis())
                .setShowWhen(true);
        if (av != null) b.setLargeIcon(av);
        nm.notify(id, b.build());
    }

    public static void ended(Context c, Channel ch, Result prev) {
        if (Store.inQuiet(c)) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) return;
        ensureChannels(c);
        int id = ch.key.hashCode();
        String dur = prev.startedAt > 0 ? " (шёл " + Util.duration(System.currentTimeMillis() - prev.startedAt) + ")" : "";
        Notification.Builder b = new Notification.Builder(c, CH_END)
                .setSmallIcon(R.drawable.ic_stat_live)
                .setContentTitle("⚫ " + prev.displayName(ch) + ": эфир закончился" + dur)
                .setContentText(prev.title == null ? "" : prev.title)
                .setAutoCancel(true)
                .setContentIntent(open(c, ch.pageUrl(), id));
        nm.notify(id, b.build());
    }

    public static void cancel(Context c, Channel ch) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(ch.key.hashCode());
    }
}
