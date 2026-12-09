package io.github.anridro.liveradar;

import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Проверка всех каналов: результаты, уведомления, обновление виджета. */
public final class Checker {
    private Checker() { }

    public static final String ACTION_UPDATED = "io.github.anridro.liveradar.UPDATED";
    static final Object RUN = new Object();
    static volatile boolean running;

    public static boolean isRunning() {
        return running;
    }

    static Result checkOne(Context c, Channel ch, Result prev) {
        if (prev == null) prev = new Result();
        try {
            Result r;
            if ("twitch".equals(ch.platform)) r = Streams.twitch(ch.name());
            else if ("kick".equals(ch.platform)) r = Streams.kick(ch.name());
            else r = YouTube.check(ch);
            r.platform = ch.platform;
            if (!r.live) r.url = null;
            r.notifiedVideoId = prev.notifiedVideoId;
            r.checkedAt = System.currentTimeMillis();
            if (r.avatar == null) r.avatar = prev.avatar;

            if (r.live && r.videoId != null) {
                if ("youtube".equals(ch.platform)) {
                    if (r.videoId.equals(prev.videoId) && prev.startedAt > 0) r.startedAt = prev.startedAt;
                    else r.startedAt = YouTube.streamStart(r.videoId);
                }
                if (!r.videoId.equals(r.notifiedVideoId)) {
                    r.notifiedVideoId = r.videoId;
                    Notifier.live(c, ch, r);
                }
            } else if (prev.live && !r.live && prev.error == null && Store.notifyEnd(c)) {
                Notifier.ended(c, ch, prev);
            }
            if (r.live) Avatars.load(c, r.avatar); // для виджета
            return r;
        } catch (Exception e) {
            Result r = new Result();
            r.platform = ch.platform;
            r.avatar = prev.avatar;
            r.handle = prev.handle;
            r.channelTitle = prev.channelTitle;
            r.notifiedVideoId = prev.notifiedVideoId;
            r.error = Util.errorText(e);
            r.netError = Bypass.isNetworkError(e);
            r.checkedAt = System.currentTimeMillis();
            return r;
        }
    }

    /** Синхронная проверка (не из главного потока). */
    public static void checkAll(Context ctx) {
        final Context c = ctx.getApplicationContext();
        synchronized (RUN) {
            running = true;
            broadcast(c);
            try {
                List<Channel> channels = Store.channels(c);
                final Map<String, Result> prev = Store.results(c);
                Map<String, Result> fresh;
                try (Bypass.Session bypass = Bypass.open(c)) {
                    fresh = runAll(c, channels, prev);
                    // Сетевые ошибки напрямую — возможно, блокировка: включаем обход и проверяем их снова.
                    List<Channel> failed = new ArrayList<>();
                    for (Channel ch : channels) {
                        Result r = fresh.get(ch.key);
                        if (r != null && r.netError) failed.add(ch);
                    }
                    if (!failed.isEmpty() && !bypass.isActive() && bypass.tryRecover()) {
                        fresh.putAll(runAll(c, failed, prev));
                    }
                }
                synchronized (Store.LOCK) {
                    // Каналы могли удалить/добавить во время проверки.
                    Map<String, Result> merged = new HashMap<>();
                    Map<String, Result> cur = Store.results(c);
                    for (Channel ch : Store.channels(c)) {
                        Result r = fresh.containsKey(ch.key) ? fresh.get(ch.key) : cur.get(ch.key);
                        if (r != null) merged.put(ch.key, r);
                    }
                    Store.saveResults(c, merged);
                }
            } finally {
                running = false;
                LiveWidget.updateAll(c);
                broadcast(c);
            }
        }
    }

    static Map<String, Result> runAll(final Context c, List<Channel> channels, final Map<String, Result> prev) {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<Result>> fut = new ArrayList<>();
        for (final Channel ch : channels) {
            fut.add(pool.submit((Callable<Result>) () -> checkOne(c, ch, prev.get(ch.key))));
        }
        Map<String, Result> fresh = new HashMap<>();
        for (int i = 0; i < channels.size(); i++) {
            try {
                fresh.put(channels.get(i).key, fut.get(i).get(90, TimeUnit.SECONDS));
            } catch (Exception e) {
                Result r = prev.get(channels.get(i).key);
                if (r != null) fresh.put(channels.get(i).key, r);
            }
        }
        pool.shutdownNow();
        return fresh;
    }

    /** Проверка в фоновом потоке (из интерфейса). */
    public static void checkAsync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        new Thread(() -> checkAll(c), "liveradar-check").start();
    }

    static void broadcast(Context c) {
        c.sendBroadcast(new Intent(ACTION_UPDATED).setPackage(c.getPackageName()));
    }
}
