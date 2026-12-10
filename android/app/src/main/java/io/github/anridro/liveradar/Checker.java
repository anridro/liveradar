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

    /** Запрос к площадке без побочных действий. */
    static Result fetch(Channel ch) throws Exception {
        Result r;
        if ("twitch".equals(ch.platform)) r = Streams.twitch(ch.name());
        else if ("kick".equals(ch.platform)) r = Streams.kick(ch.name());
        else r = YouTube.check(ch);
        r.platform = ch.platform;
        return r;
    }

    static Result errorResult(Channel ch, Result prev, Throwable e) {
        Result r = new Result();
        r.platform = ch.platform;
        if (prev != null) {
            r.avatar = prev.avatar;
            r.handle = prev.handle;
            r.channelTitle = prev.channelTitle;
            r.notifiedVideoId = prev.notifiedVideoId;
            r.channelId = prev.channelId;
        }
        r.error = e instanceof OutOfMemoryError ? "не хватило памяти" : Util.errorText(e);
        r.netError = Bypass.isNetworkError(e);
        r.checkedAt = System.currentTimeMillis();
        return r;
    }

    static Result checkOne(Context c, Channel ch, Result prev) {
        if (prev == null) prev = new Result();
        try {
            Result r = fetch(ch);
            if (!r.live) r.url = null;
            r.notifiedVideoId = prev.notifiedVideoId;
            r.checkedAt = System.currentTimeMillis();
            if (r.avatar == null) r.avatar = prev.avatar;
            if (r.channelId == null) r.channelId = prev.channelId;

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
        } catch (Throwable e) {
            return errorResult(ch, prev, e);
        }
    }

    /**
     * Проверка канала перед добавлением: существует ли он. Ошибка — в r.error.
     * Уведомление о текущем эфире не присылается (канал только что добавили).
     */
    static Result probeOne(Channel ch) {
        try {
            Result r = fetch(ch);
            if ("youtube".equals(ch.platform) && r.channelTitle == null && r.handle == null && r.avatar == null) {
                throw new java.io.IOException("это не страница канала");
            }
            if (r.live && r.videoId != null && "youtube".equals(ch.platform)) r.startedAt = YouTube.streamStart(r.videoId);
            if (!r.live) r.url = null;
            r.notifiedVideoId = r.videoId;
            r.checkedAt = System.currentTimeMillis();
            return r;
        } catch (Http.StatusException e) {
            Result r = errorResult(ch, null, e);
            if (e.code == 404) r.error = "канал не найден";
            return r;
        } catch (Throwable e) {
            return errorResult(ch, null, e);
        }
    }

    public interface Progress {
        void step(int done, int total);
    }

    /** Проверка новых каналов (с обходом блокировок в версии BIG). */
    public static Map<String, Result> probeMany(Context ctx, List<Channel> list, Progress progress) {
        final Context c = ctx.getApplicationContext();
        synchronized (RUN) {
            Map<String, Result> out = new HashMap<>();
            try (Bypass.Session bypass = Bypass.open(c)) {
                out.putAll(probeAll(list, progress));
                List<Channel> failed = new ArrayList<>();
                for (Channel ch : list) {
                    Result r = out.get(ch.key);
                    if (r != null && r.netError) failed.add(ch);
                }
                if (!failed.isEmpty() && !bypass.isActive() && bypass.tryRecover()) out.putAll(probeAll(failed, progress));
            } catch (Throwable e) {
                Crash.log(c, e);
            }
            return out;
        }
    }

    static Map<String, Result> probeAll(List<Channel> list, final Progress progress) {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Future<Result>> fut = new ArrayList<>();
        for (final Channel ch : list) fut.add(pool.submit((Callable<Result>) () -> probeOne(ch)));
        Map<String, Result> out = new HashMap<>();
        for (int i = 0; i < list.size(); i++) {
            try {
                out.put(list.get(i).key, fut.get(i).get(120, TimeUnit.SECONDS));
            } catch (Throwable e) {
                out.put(list.get(i).key, errorResult(list.get(i), null, e));
            }
            if (progress != null) progress.step(i + 1, list.size());
        }
        pool.shutdownNow();
        return out;
    }

    /** Синхронная проверка (не из главного потока). */
    public static void checkAll(Context ctx) {
        checkAll(ctx, true);
    }

    /** manual = false: проверка по расписанию, её не делаем на паузе и после «Стоп». */
    public static void checkAll(Context ctx, boolean manual) {
        final Context c = ctx.getApplicationContext();
        if (!manual && !Store.autoChecks(c)) return;
        synchronized (RUN) {
            running = true;
            broadcast(c);
            try {
                List<Channel> channels = Store.channels(c);
                final Map<String, Result> prev = Store.results(c);
                Map<String, Result> fresh;
                try (Bypass.Session bypass = Bypass.open(c)) {
                    // повторы одного канала (добавлен разными ссылками) не проверяем: лишние запросы и двойные уведомления
                    java.util.Set<String> extras = Store.duplicateExtras(channels, prev);
                    List<Channel> todo = new ArrayList<>();
                    for (Channel ch : channels) if (!extras.contains(ch.key)) todo.add(ch);
                    channels = todo;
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
                        // в журнал — новые ошибки (без имени канала: журнал уходит в публичный отчёт)
                        Result was = prev.get(ch.key);
                        if (r != null && r.error != null && fresh.containsKey(ch.key)
                                && (was == null || !r.error.equals(was.error))) {
                            Diag.add(c, "проверка " + ch.platform, r.error);
                        }
                    }
                    Store.saveResults(c, merged);
                }
            } catch (Throwable e) {
                Crash.log(c, e);
                Diag.add(c, "проверка", Util.errorText(e));
            } finally {
                running = false;
                LiveWidget.updateAll(c);
                broadcast(c);
            }
        }
    }

    static Map<String, Result> runAll(final Context c, List<Channel> channels, final Map<String, Result> prev) {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Future<Result>> fut = new ArrayList<>();
        for (final Channel ch : channels) {
            fut.add(pool.submit((Callable<Result>) () -> checkOne(c, ch, prev.get(ch.key))));
        }
        Map<String, Result> fresh = new HashMap<>();
        for (int i = 0; i < channels.size(); i++) {
            try {
                fresh.put(channels.get(i).key, fut.get(i).get(90, TimeUnit.SECONDS));
            } catch (Throwable e) {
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
        if (running) return;
        new Thread(() -> checkAll(c), "liveradar-check").start();
    }

    static void broadcast(Context c) {
        c.sendBroadcast(new Intent(ACTION_UPDATED).setPackage(c.getPackageName()));
    }
}
