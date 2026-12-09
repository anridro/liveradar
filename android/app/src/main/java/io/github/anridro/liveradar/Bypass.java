package io.github.anridro.liveradar;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Обход блокировок: встроенный ByeDPI (https://github.com/hufrea/byedpi, лицензия MIT).
 * Запускается локальный SOCKS5-прокси 127.0.0.1:порт, через него идут проверки LiveRadar.
 * Трафик никуда не уходит — ByeDPI только по-особому режет и отправляет пакеты, чтобы их не замедлял DPI.
 */
public final class Bypass {
    private Bypass() { }

    public static final int MODE_AUTO = 0, MODE_ON = 1, MODE_OFF = 2;
    public static final String[] MODE_NAMES = {"Авто (рекомендуется)", "Всегда включён", "Выключен"};
    static final long NEEDED_TTL = 6 * 3600_000L; // после стольких часов снова пробуем напрямую
    static final String FAKE_SNI = "www.iana.org";
    static final String TEST_URL = "https://www.youtube.com/robots.txt";

    /** Наборы параметров ByeDPI — пробуются по очереди, первый рабочий запоминается. */
    static final String[] STRATEGIES = {
            "-d1 -s1+s -r1+s -a1",
            "-o1 -d1 -r1+s -a1",
            "-d1 -d3:5:3+s -r1+s -a1",
            "-f-1 -t8 -n {sni} -a1",
            "-o1 -a1 -At,r,s -f-1 -a1 -At,r,s -d1+sm -a1",
            "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s20+s -a1",
            "-q1 -r25+s -a1",
            "-n {sni} -Qr -f-1 -r1+s -a1",
            "-d1 -s1+s -r1+s -f-1 -t8 -a1",
            "-o1 -s4 -s6 -a1",
            "-s4+s -r9+s -a1",
            "-d7 -a1",
    };

    static Process proc;
    static int port;

    static SharedPreferences prefs(Context c) {
        return Store.prefs(c);
    }

    public static int mode(Context c) {
        return prefs(c).getInt("bypassMode", MODE_AUTO);
    }

    public static void setMode(Context c, int m) {
        prefs(c).edit().putInt("bypassMode", m).apply();
    }

    public static String customCmd(Context c) {
        return prefs(c).getString("bypassCmd", "");
    }

    public static void setCustomCmd(Context c, String cmd) {
        prefs(c).edit().putString("bypassCmd", cmd == null ? "" : cmd.trim()).remove("bypassStrategy").apply();
    }

    /** Использовался ли обход при последней проверке. */
    public static boolean lastUsed(Context c) {
        return prefs(c).getBoolean("bypassLastUsed", false);
    }

    public static String status(Context c) {
        SharedPreferences p = prefs(c);
        if (!available(c)) return "недоступен на этом устройстве";
        if (mode(c) == MODE_OFF) return "выключен";
        String s = p.getString("bypassStrategy", "");
        if (p.getBoolean("bypassLastUsed", false)) return "работает" + (s.isEmpty() ? "" : " (" + s + ")");
        return mode(c) == MODE_ON ? "включён" : "не нужен: YouTube открывается напрямую";
    }

    static File binary(Context c) {
        return new File(c.getApplicationInfo().nativeLibraryDir, "libciadpi.so");
    }

    public static boolean available(Context c) {
        if (!BuildConfig.BYPASS) return false;
        File f = binary(c);
        return f.exists() && f.canExecute();
    }

    /** Нужен ли обход прямо сейчас (без сетевых проверок). */
    static boolean wanted(Context c) {
        int m = mode(c);
        if (m == MODE_OFF || !available(c)) return false;
        if (m == MODE_ON) return true;
        return System.currentTimeMillis() - prefs(c).getLong("bypassNeededAt", 0) < NEEDED_TTL;
    }

    static void markNeeded(Context c, boolean needed) {
        prefs(c).edit().putLong("bypassNeededAt", needed ? System.currentTimeMillis() : 0).apply();
    }

    static void markUsed(Context c, boolean used) {
        prefs(c).edit().putBoolean("bypassLastUsed", used).apply();
    }

    // ---------- процесс ByeDPI ----------
    static synchronized Proxy start(Context c, String cmd) throws IOException {
        stop();
        try (ServerSocket ss = new ServerSocket(0)) {
            port = ss.getLocalPort();
        }
        List<String> args = new ArrayList<>(Arrays.asList(binary(c).getAbsolutePath(), "-i", "127.0.0.1", "-p", String.valueOf(port)));
        for (String a : cmd.replace("{sni}", FAKE_SNI).trim().split("\\s+")) if (!a.isEmpty()) args.add(a);
        ProcessBuilder pb = new ProcessBuilder(args).redirectErrorStream(true);
        proc = pb.start();
        // Ждём, пока прокси начнёт принимать соединения.
        long until = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < until) {
            if (!proc.isAlive()) {
                String out = readAll(proc.getInputStream());
                proc = null;
                throw new IOException("ByeDPI не запустился" + (out.isEmpty() ? "" : ": " + out.trim()));
            }
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", port), 300);
                return new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", port));
            } catch (IOException e) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException ie) {
                    break;
                }
            }
        }
        stop();
        throw new IOException("ByeDPI не отвечает");
    }

    public static synchronized void stop() {
        if (proc == null) return;
        Process p = proc;
        proc = null;
        p.destroy();
        try {
            if (!p.waitFor(1, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (InterruptedException ignored) {
            p.destroyForcibly();
        }
    }

    static String readAll(InputStream in) {
        try {
            byte[] buf = new byte[2048];
            int n = in.read(buf);
            return n > 0 ? new String(buf, 0, n) : "";
        } catch (IOException e) {
            return "";
        }
    }

    /** Открывается ли YouTube через данный прокси (null — напрямую). */
    static boolean works(Proxy proxy) {
        try {
            Http.requestVia(proxy, "GET", TEST_URL, null, null, 7000);
            return true;
        } catch (Http.StatusException e) {
            return e.code < 500; // сайт ответил — соединение есть
        } catch (IOException e) {
            return false;
        }
    }

    /** Похоже ли исключение на блокировку/обрыв сети, а не на ошибку сайта. */
    public static boolean isNetworkError(Throwable e) {
        return e instanceof java.net.SocketTimeoutException
                || e instanceof java.net.ConnectException
                || e instanceof java.net.NoRouteToHostException
                || e instanceof javax.net.ssl.SSLException
                || (e instanceof java.net.SocketException && !(e instanceof java.net.BindException));
    }

    /**
     * Запускает ByeDPI с рабочими параметрами. Сначала — запомненные/свои, затем перебор.
     * Возвращает прокси или null, если ничего не помогло.
     */
    static Proxy startWorking(Context c) {
        List<String> order = new ArrayList<>();
        String custom = customCmd(c);
        if (!custom.isEmpty()) order.add(custom);
        else {
            String saved = prefs(c).getString("bypassStrategy", "");
            if (!saved.isEmpty()) order.add(saved);
            for (String s : STRATEGIES) if (!order.contains(s)) order.add(s);
        }
        for (String cmd : order) {
            try {
                Proxy p = start(c, cmd);
                if (works(p)) {
                    if (custom.isEmpty()) prefs(c).edit().putString("bypassStrategy", cmd).apply();
                    return p;
                }
            } catch (IOException ignored) { }
        }
        stop();
        return null;
    }

    /** Сеанс проверки: решает, идти напрямую или через ByeDPI. */
    public static final class Session implements AutoCloseable {
        final Context c;
        boolean active;

        Session(Context c) {
            this.c = c;
        }

        /** Включить обход (если ещё не включён). true — включён и YouTube открывается. */
        public boolean enable() {
            if (active) return true;
            Proxy p = startWorking(c);
            if (p == null) return false;
            Http.proxy = p;
            active = true;
            return true;
        }

        public boolean isActive() {
            return active;
        }

        /** Вызывается, когда при прямом соединении были сетевые ошибки. */
        public boolean tryRecover() {
            if (active || mode(c) == MODE_OFF || !available(c)) return false;
            if (works(null)) return false; // напрямую всё открывается — дело не в блокировке
            boolean ok = enable();
            if (ok) markNeeded(c, true);
            return ok;
        }

        @Override
        public void close() {
            Http.proxy = null;
            if (active) stop();
            markUsed(c, active);
            active = false;
        }
    }

    public static Session open(Context c) {
        Session s = new Session(c.getApplicationContext());
        if (wanted(c)) {
            if (!s.enable() && mode(c) == MODE_AUTO) markNeeded(c, false);
        }
        return s;
    }
}
