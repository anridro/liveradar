package io.github.anridro.liveradar;

import android.content.Context;

import java.io.PrintWriter;
import java.io.StringWriter;

/** Журнал сбоев: последняя ошибка видна в Настройках → «О приложении». */
public final class Crash {
    private Crash() { }

    public static void log(Context c, Throwable e) {
        try {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            String text = new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Util.RU).format(new java.util.Date())
                    + " · " + BuildConfig.VERSION_NAME + (BuildConfig.BYPASS ? " BIG" : " Lite")
                    + " · Android " + android.os.Build.VERSION.RELEASE + "\n" + sw;
            if (text.length() > 6000) text = text.substring(0, 6000);
            Store.prefs(c).edit().putString("lastCrash", text).commit();
            String[] ls = sw.toString().split("\n", 3);
            Diag.add(c, "сбой приложения", ls.length > 1 ? ls[0] + " " + ls[1].trim() : ls[0]);
        } catch (Throwable ignored) { }
    }

    public static String last(Context c) {
        return Store.prefs(c).getString("lastCrash", "");
    }

    public static void clear(Context c) {
        Store.prefs(c).edit().remove("lastCrash").apply();
    }

    /** Ловит падения приложения, записывает и передаёт системе. */
    public static void install(final Context app) {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            log(app, e);
            if (prev != null) prev.uncaughtException(t, e);
        });
    }
}
