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

    static Result copy(Result r) { return Result.fromJson(r.toJson()); }

    /**
     * YouTube: сначала лёгкая RSS-лента; если по ней ничего не изменилось — прежний статус без запроса страницы
     * (возвращается копия prev с viaFeed = true). Иначе null и заполненные feed/feedBad для страницы.
     */
    static Result ytFeedStep(Channel ch, Result prev, List<String>[] feedOut, long[] feedBadOut) throws java.io.IOException {
        long now = System.currentTimeMillis();
        String cid = YtPace.channelId(ch, prev);
        feedBadOut[0] = prev.feedBad;
        if (cid != null && YtPace.feedUsable(prev, now)) {
            try {
                feedOut[0] = YtPace.parseFeed(Http.get(YtPace.feedUrl(cid), YouTube.headers()));
                feedBadOut[0] = 0;
                YtPace.feeds.incrementAndGet();
            } catch (java.io.IOException e) {
                if (YtPace.isBlock(e)) throw e;
                feedBadOut[0] = now;   // у некоторых каналов ленты нет — тогда обходимся страницей
            }
        }
        if (YtPace.needPage(prev, feedOut[0], now)) return null;
        Result r = copy(prev);
        r.feedIds = android.text.TextUtils.join(",", feedOut[0]);
        r.feedBad = feedBadOut[0];
        r.checkedAt = now;
        r.error = null;
        r.viaFeed = true;
        return r;
    }

    static Result checkOne(Context c, Channel ch, Result prev) {
        return checkOne(c, ch, prev, null);
    }

    /** pre — результат, уже полученный через YouTube Data API (тогда на сайт не ходим). */
    @SuppressWarnings("unchecked")
    static Result checkOne(Context c, Channel ch, Result prev, Result pre) {
        if (prev == null) prev = new Result();
        try {
            boolean yt = "youtube".equals(ch.platform);
            List<String>[] feed = new List[1];
            long[] feedBad = new long[1];
            if (yt && pre == null) {
                Result same = ytFeedStep(ch, prev, feed, feedBad);
                if (same != null) return same;
                if (feed[0] != null) Thread.sleep(400 + (long) (Math.random() * 600));
                YtPace.pages.incrementAndGet();
            }
            Result r = pre != null ? pre : fetch(ch);
            if (yt && pre == null) {
                r.pageAt = System.currentTimeMillis();
                r.feedIds = feed[0] != null ? android.text.TextUtils.join(",", feed[0]) : prev.feedIds;
                r.feedBad = feedBad[0];
            }
            if (!r.live) r.url = null;
            r.notifiedVideoId = prev.notifiedVideoId;
            r.checkedAt = System.currentTimeMillis();
            if (r.avatar == null) r.avatar = prev.avatar;
            if (r.channelId == null) r.channelId = prev.channelId;

            if (r.live && r.videoId != null) {
                if ("youtube".equals(ch.platform)) {
                    if (r.startedAt > 0) { /* время начала пришло из API */ }
                    else if (r.videoId.equals(prev.videoId) && prev.startedAt > 0) r.startedAt = prev.startedAt;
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
            if ("youtube".equals(ch.platform) && YtPace.isBlock(e)) {
                // YouTube ограничил запросы: статус прежний, чтобы не было ложных «завершил эфир»
                Result r = copy(prev);
                r.error = "YouTube временно ограничил запросы (" + Util.errorText(e) + "), статус с прошлой проверки";
                r.checkedAt = System.currentTimeMillis();
                return r;
            }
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
                    fresh = runAll(c, channels, prev, manual);
                    // Сетевые ошибки напрямую — возможно, блокировка: включаем обход и проверяем их снова.
                    List<Channel> failed = new ArrayList<>();
                    for (Channel ch : channels) {
                        Result r = fresh.get(ch.key);
                        if (r != null && r.netError) failed.add(ch);
                    }
                    if (!failed.isEmpty() && !bypass.isActive() && bypass.tryRecover()) {
                        fresh.putAll(runAll(c, failed, prev, true));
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

    static Map<String, Result> runAll(final Context c, List<Channel> channels, final Map<String, Result> prev, boolean manual) {
        // Twitch и Kick — параллельно, YouTube — по одному с паузой и в безопасном темпе (YtPace)
        List<Channel> other = new ArrayList<>(), allYt = new ArrayList<>();
        for (Channel ch : channels) ("youtube".equals(ch.platform) ? allYt : other).add(ch);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        List<Future<Result>> fut = new ArrayList<>();
        for (final Channel ch : other) {
            fut.add(pool.submit((Callable<Result>) () -> checkOne(c, ch, prev.get(ch.key))));
        }
        Map<String, Result> fresh = new HashMap<>();
        long start = System.currentTimeMillis();
        boolean ytNow = !allYt.isEmpty() && YtPace.due(c, start, manual);
        List<Channel> yt = new ArrayList<>();
        // новые каналы (ещё ни разу не проверены) — сразу, остальные YouTube — когда подойдёт их время
        for (Channel ch : allYt) {
            Result p = prev.get(ch.key);
            if (ytNow || p == null || p.checkedAt == 0) yt.add(ch);
        }
        // Свой ключ YouTube API: YouTube — через API, по страницам — только то, что API не смог
        Map<String, Result> api = new HashMap<>();
        boolean apiRan = false;
        if (!allYt.isEmpty() && YtApi.active(c, start)) {
            boolean anyNew = false;
            for (Channel ch : allYt) { Result p = prev.get(ch.key); if (p == null || p.checkedAt == 0) anyNew = true; }
            if (YtApi.due(c, start, manual) || anyNew) {
                try {
                    api = YtApi.checkAll(YtApi.key(c), allYt, prev);
                    apiRan = true;
                    YtApi.ok(c);
                } catch (YtApi.Fatal f) {
                    YtApi.failed(c, start, f);
                } catch (Throwable e) {
                    YtApi.failed(c, start, new YtApi.Fatal("net", Util.errorText(e)));
                }
                YtApi.scheduled(c, start, allYt.size());
            }
            if (YtApi.active(c, start)) {
                // API работает: по страницам — только каналы, которые он не смог, и новые (если API не запускали)
                List<Channel> rest = new ArrayList<>();
                for (Channel ch : allYt) {
                    Result p = prev.get(ch.key);
                    if (apiRan ? !api.containsKey(ch.key) : (p == null || p.checkedAt == 0)) rest.add(ch);
                }
                yt = rest;
                ytNow = false;   // темп «по страницам» не трогаем
            }
        }
        for (Channel ch : allYt) {
            Result pre = api.get(ch.key);
            if (pre != null) fresh.put(ch.key, checkOne(c, ch, prev.get(ch.key), pre));
        }
        int period = YtPace.period(c, allYt.size());
        YtPace.resetStats();
        int row = 0;
        for (int i = 0; i < yt.size(); i++) {
            if (row >= 3) { YtPace.skipped.addAndGet(yt.size() - i); break; }   // остальные — с прежним статусом
            if (i > 0) {
                try {
                    Thread.sleep(manual ? 800 + (long) (Math.random() * 700) : YtPace.gap(yt.size(), period, 3000));
                } catch (InterruptedException e) { break; }
            }
            Channel ch = yt.get(i);
            Result r = checkOne(c, ch, prev.get(ch.key));
            if (YtPace.isBlockText(r.error)) { row++; YtPace.blocks.incrementAndGet(); }
            else if (r.error == null) row = 0;
            fresh.put(ch.key, r);
        }
        if (ytNow && !yt.isEmpty()) YtPace.afterRound(c, allYt.size(), start);
        for (int i = 0; i < other.size(); i++) {
            try {
                fresh.put(other.get(i).key, fut.get(i).get(90, TimeUnit.SECONDS));
            } catch (Throwable e) {
                Result r = prev.get(other.get(i).key);
                if (r != null) fresh.put(other.get(i).key, r);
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
