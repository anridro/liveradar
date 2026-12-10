package io.github.anridro.liveradar;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Фоновая проверка через JobScheduler (Android запускает её не чаще раза в 15 минут). */
public class CheckJob extends JobService {
    static final int PERIODIC_ID = 1;
    static final int ONCE_ID = 2;

    @Override
    public boolean onStartJob(final JobParameters params) {
        new Thread(() -> {
            try {
                Checker.checkAll(getApplicationContext());
            } catch (Throwable e) {
                Crash.log(getApplicationContext(), e);
            } finally {
                jobFinished(params, false);
            }
        }, "liveradar-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }

    /**
     * Фоновые проверки. JobScheduler не умеет чаще 15 минут — для 5 и 10 минут добавляется будильник
     * (AlarmManager); в режиме сна Android всё равно может откладывать проверки.
     */
    public static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        int min = Store.interval(c);
        if (min < 15) AlarmReceiver.set(c, min);
        else AlarmReceiver.cancel(c);
        long ms = Math.max(15, min) * 60_000L;
        JobInfo job = new JobInfo.Builder(PERIODIC_ID, new ComponentName(c, CheckJob.class))
                .setPeriodic(ms)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build();
        JobInfo cur = js.getPendingJob(PERIODIC_ID);
        if (cur == null || cur.getIntervalMillis() != ms) js.schedule(job);
    }

    /** Разовая проверка как можно скорее (из виджета). */
    public static void runNow(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        js.schedule(new JobInfo.Builder(ONCE_ID, new ComponentName(c, CheckJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(5_000)
                .build());
    }
}
