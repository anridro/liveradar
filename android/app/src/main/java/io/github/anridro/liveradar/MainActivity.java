package io.github.anridro.liveradar;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final int REQ_IMPORT = 10;
    static final int REQ_EXPORT = 11;
    static final int TAB_LIVE = 0, TAB_SETTINGS = 1;
    static final int[] INTERVALS = {5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60, 90, 120, 180};
    /** Пункты меню ⋮: ключ и название. */
    static final String[][] MENU = {
            {"batch", "Добавить списком…"},
            {"import", "Импорт из файла…"},
            {"export", "Экспорт в файл…"},
            {"share", "Поделиться списком"},
            {"widget", "Добавить виджет на экран"},
            {"background", "Работа в фоне…"},
            {"bypass", "Обход блокировок…"},
            {"diag", "Самодиагностика и отчёт об ошибке…"},
            {"update", "Проверить обновления"},
            {"settings", "Настройки"},
    };
    /** Цвета для выбора. */
    static final int[] SWATCHES = {
            0xFFFFFFFF, 0xFFF5F5F7, 0xFFFFF8EE, 0xFFF2F8FC, 0xFFF7F5FC, 0xFFFFF4F5,
            0xFF24272E, 0xFF16181D, 0xFF0F1310, 0xFF101828, 0xFF1E1B2E, 0xFF000000,
            0xFFE0182D, 0xFFFF3B5C, 0xFFE8457C, 0xFFFF6A1A, 0xFFFFB020, 0xFFF5D90A,
            0xFF53FC18, 0xFF22C55E, 0xFF14B8A6, 0xFF0A84C6, 0xFF4C8DFF, 0xFF9146FF,
            0xFFFFE4E8, 0xFFEFE6FF, 0xFFE1F1FB, 0xFFE6F7E9, 0xFF2A1D24, 0xFF17261A,
    };

    Palette pal;
    float fs = 1f;
    int tab = TAB_LIVE;
    LinearLayout header, content, listBox, settingsBox;
    TextView status, tabLive, tabSettings, pauseBtn, stopBtn;
    ScrollView scroll;
    EditText input;
    String busy; // текст «Проверяю ссылки…» на время добавления
    long lastAuto;
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService bg = Executors.newFixedThreadPool(3);
    final List<Object[]> timers = new ArrayList<>(); // {TextView, String prefix, Long startedAt}
    final List<Object[]> agoLabels = new ArrayList<>(); // {TextView, Long checkedAt}
    boolean receiverOn;

    final BroadcastReceiver updated = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            render();
        }
    };

    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            for (Object[] t : timers) {
                ((TextView) t[0]).setText(t[1] + "⏱ " + Util.duration(now - (Long) t[2]));
            }
            for (Object[] t : agoLabels) ((TextView) t[0]).setText(Util.ago((Long) t[1]));
            // Пока приложение открыто — проверяем по расписанию сами.
            long interval = Store.interval(MainActivity.this) * 60_000L;
            if (!Checker.isRunning() && busy == null && Store.autoChecks(MainActivity.this)
                    && now - Store.lastCheck(MainActivity.this) >= interval
                    && now - lastAuto > 60_000 && !Store.channels(MainActivity.this).isEmpty()) {
                lastAuto = now;
                Checker.checkAsync(MainActivity.this);
            }
            ui.postDelayed(this, 1000);
        }
    };

    // ---------- размеры и элементы ----------
    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * fs);
        t.setTextColor(color);
        t.setTypeface(pal.face, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    Button button(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setTypeface(pal.face, Typeface.BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14 * fs);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(14), dp(9), dp(14), dp(9));
        GradientDrawable d;
        if (primary) {
            d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{pal.btn, pal.btn2});
            b.setTextColor(pal.btnFg);
        } else {
            d = new GradientDrawable();
            d.setColor(pal.btnGhost);
            d.setStroke(dp(1.5f), pal.btnOutline);
            b.setTextColor(pal.btnOutline);
        }
        d.setCornerRadius(dp(12));
        b.setBackground(d);
        return b;
    }

    LinearLayout.LayoutParams wrap(int left, int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(left);
        lp.topMargin = dp(top);
        return lp;
    }

    /** Экран ещё на месте: окно можно показывать. */
    boolean alive() {
        return !isFinishing() && !isDestroyed();
    }

    /** Диалог не показывается, если экран уже закрыт или пересоздаётся (поворот, смена темы, выход):
     *  иначе Android падает с BadTokenException, когда фоновая работа заканчивается после закрытия экрана. */
    AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, pal.dark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert) {
            @Override
            public AlertDialog show() {
                AlertDialog d = create();
                if (!alive()) return d;
                try {
                    d.show();
                } catch (android.view.WindowManager.BadTokenException ignored) { }
                return d;
            }
        };
    }

    // ---------- жизненный цикл ----------
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) tab = state.getInt("tab", TAB_LIVE);
        loadLook();
        buildUi();
        Notifier.ensureChannels(this);
        CheckJob.schedule(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        handleShare(getIntent());
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShare(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(Checker.ACTION_UPDATED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(updated, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(updated, f);
        receiverOn = true;
        render();
        if (Updater.due(this)) checkUpdate(false);
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Android 10+ отдаёт буфер обмена только окну в фокусе
        if (hasFocus) ui.postDelayed(this::offerClipboard, 300);
    }

    /** Если в буфере обмена есть новые ссылки на каналы — предлагаем добавить (один раз на каждый текст). */
    void offerClipboard() {
        if (!alive() || busy != null) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence cs = clip.getItemAt(0).coerceToText(this);
            if (cs == null) return;
            String text = cs.toString();
            if (text.trim().isEmpty() || text.length() > 200000) return;
            int hash = text.hashCode();
            android.content.SharedPreferences sp = Store.prefs(this);
            if (sp.getInt("clipOffered", 0) == hash) return;
            java.util.Set<String> have = new java.util.HashSet<>();
            for (Channel ch : Store.channels(this)) { have.add(ch.key); have.add(ch.url); }
            final List<String> fresh = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String t : ChannelInput.split(text)) {
                if (!ChannelInput.looksLikeRef(t)) continue;
                Channel n = ChannelInput.normalize(t);
                if (n == null) continue;
                String id = n.key != null ? n.key : n.url;
                if (id == null || have.contains(id) || (n.url != null && have.contains(n.url)) || !seen.add(id)) continue;
                fresh.add(t);
            }
            sp.edit().putInt("clipOffered", hash).apply();
            if (fresh.isEmpty()) return;
            StringBuilder sb = new StringBuilder("В буфере обмена найдено новых ссылок на каналы: " + fresh.size() + "\n");
            for (int i = 0; i < Math.min(5, fresh.size()); i++) sb.append("\n• ").append(fresh.get(i));
            if (fresh.size() > 5) sb.append("\n… и ещё ").append(fresh.size() - 5);
            sb.append("\n\nДобавить их? Каждая ссылка будет проверена.");
            dialog().setTitle("Добавить из буфера обмена?").setMessage(sb.toString())
                    .setPositiveButton("Добавить", (d, w) -> addAll(fresh, false, true))
                    .setNegativeButton("Нет", null).show();
        } catch (Exception ignored) { }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (receiverOn) unregisterReceiver(updated);
        receiverOn = false;
        ui.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacksAndMessages(null);
        bg.shutdown();   // уже начатая работа доделается; её ответ проверяет alive()
    }

    @Override
    public void onBackPressed() {
        if (tab == TAB_SETTINGS) showTab(TAB_LIVE);
        else super.onBackPressed();
    }

    void loadLook() {
        pal = Palette.of(this);
        fs = Store.fontScale(this) / 100f;
    }

    /** Пересобрать экран (после смены темы или шрифта), сохранив вкладку и прокрутку. */
    void rebuild() {
        final int y = scroll != null ? scroll.getScrollY() : 0;
        loadLook();
        buildUi();
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }

    // ---------- каркас: шапка, вкладки ----------
    @SuppressWarnings("deprecation")
    void buildUi() {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(pal.bg);
        View decor = getWindow().getDecorView();
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (pal.btnFg != 0xFFFFFFFF) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (!pal.dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(flags);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(pal.backdrop());

        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                pal.effect == Palette.FX_IOS ? new int[]{pal.btn, pal.btn}
                        : pal.effect == Palette.FX_GLASS ? new int[]{Palette.alpha(pal.btn, 25), Palette.alpha(pal.accent, 25)}
                        : new int[]{pal.btn, pal.accent});
        hg.setCornerRadii(new float[]{0, 0, 0, 0, dp(22), dp(22), dp(22), dp(22)});
        header.setBackground(hg);
        header.setPadding(dp(16), dp(12), dp(8), dp(12));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView title = text(getString(R.string.app_name), 19, pal.btnFg, true);
        title.setPadding(dp(10), 0, 0, 0);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        pauseBtn = text("⏸", 21, pal.btnFg, true);
        pauseBtn.setPadding(dp(9), dp(2), dp(9), dp(2));
        pauseBtn.setContentDescription("Пауза проверок");
        pauseBtn.setOnClickListener(v -> pauseClick());
        top.addView(pauseBtn);
        stopBtn = text("⏹", 21, pal.btnFg, true);
        stopBtn.setPadding(dp(9), dp(2), dp(9), dp(2));
        stopBtn.setContentDescription("Остановить проверки");
        stopBtn.setOnClickListener(v -> stopClick());
        top.addView(stopBtn);
        TextView refresh = text("⟳", 24, pal.btnFg, true);
        refresh.setPadding(dp(12), dp(2), dp(12), dp(2));
        refresh.setOnClickListener(v -> checkNow());
        top.addView(refresh);
        final TextView more = text("⋮", 24, pal.btnFg, true);
        more.setPadding(dp(12), dp(2), dp(12), dp(2));
        more.setOnClickListener(v -> showMenu(more));
        top.addView(more);
        header.addView(top);

        status = text("", 12.5f, pal.btnFg, false);
        status.setAlpha(0.92f);
        status.setPadding(dp(2), dp(4), dp(8), dp(8));
        header.addView(status);

        // Вкладки
        LinearLayout tabs = new LinearLayout(this);
        GradientDrawable tb = round(0x33000000, 14);
        tabs.setBackground(tb);
        tabs.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabLive = text("Эфиры", 14, pal.btnFg, true);
        tabSettings = text("Настройки", 14, pal.btnFg, true);
        for (TextView t : new TextView[]{tabLive, tabSettings}) {
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(7), 0, dp(7));
            tabs.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        tabLive.setOnClickListener(v -> showTab(TAB_LIVE));
        tabSettings.setOnClickListener(v -> showTab(TAB_SETTINGS));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.rightMargin = dp(8);
        header.addView(tabs, tl);
        root.addView(header);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Отступы под строку состояния, панель навигации и клавиатуру.
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int t, b;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                t = i.top;
                b = i.bottom;
            } else {
                t = ins.getSystemWindowInsetTop();
                b = ins.getSystemWindowInsetBottom();
            }
            header.setPadding(dp(16), dp(12) + t, dp(8), dp(12));
            v.setPadding(0, 0, 0, b);
            return ins;
        });
        setContentView(root);
        showTab(tab);
    }

    void showTab(int t) {
        tab = t;
        tabLive.setBackground(t == TAB_LIVE ? round(0x40FFFFFF, 11) : null);
        tabSettings.setBackground(t == TAB_SETTINGS ? round(0x40FFFFFF, 11) : null);
        tabLive.setAlpha(t == TAB_LIVE ? 1f : 0.75f);
        tabSettings.setAlpha(t == TAB_SETTINGS ? 1f : 0.75f);
        content.removeAllViews();
        timers.clear();
        agoLabels.clear();
        listBox = null;
        settingsBox = null;

        if (t == TAB_LIVE) {
            content.addView(addRow());
            scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            listBox = new LinearLayout(this);
            listBox.setOrientation(LinearLayout.VERTICAL);
            listBox.setPadding(dp(12), dp(8), dp(12), dp(24));
            scroll.addView(listBox);
            content.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        } else {
            scroll = new ScrollView(this);
            settingsBox = new LinearLayout(this);
            settingsBox.setOrientation(LinearLayout.VERTICAL);
            settingsBox.setPadding(dp(12), dp(12), dp(12), dp(32));
            scroll.addView(settingsBox);
            content.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        }
        render();
    }

    View addRow() {
        LinearLayout add = new LinearLayout(this);
        add.setGravity(Gravity.CENTER_VERTICAL);
        add.setPadding(dp(12), dp(12), dp(12), dp(4));
        input = new EditText(this);
        input.setHint("@ник, ссылка YouTube, twitch.tv/…, kick.com/…");
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14 * fs);
        input.setTextColor(pal.fg);
        input.setHintTextColor(pal.muted);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        GradientDrawable ib = round(pal.input, 12);
        ib.setStroke(dp(1.5f), pal.line);
        input.setBackground(ib);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setOnEditorActionListener((v, actionId, ev) -> {
            addFromInput();
            return true;
        });
        add.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button addBtn = button("Добавить", true);
        addBtn.setOnClickListener(v -> addFromInput());
        add.addView(addBtn, wrap(8, 0));
        return add;
    }

    void updateStatus(List<Channel> channels, int liveCount) {
        if (status == null) return;
        long last = Store.lastCheck(this);
        StringBuilder st = new StringBuilder();
        boolean stopped = Store.stopped(this), paused = !stopped && Store.pausedUntil(this) > System.currentTimeMillis();
        if (pauseBtn != null) {
            pauseBtn.setText(paused ? "▶" : "⏸");
            pauseBtn.setContentDescription(paused ? "Продолжить проверки" : "Пауза проверок");
            pauseBtn.setVisibility(stopped ? View.GONE : View.VISIBLE);
            stopBtn.setText(stopped ? "▶" : "⏹");
            stopBtn.setContentDescription(stopped ? "Включить проверки" : "Остановить проверки");
        }
        if (stopped) st.append("⏹ проверки остановлены · ");
        else if (paused) st.append("⏸ пауза до ").append(Util.hhmm(Store.pausedUntil(this))).append(" · ");
        if (Store.inQuiet(this)) st.append("🌙 тишина до ").append(Store.hm(Store.quietTo(this))).append(" · ");
        String upd = Updater.known(this);
        if (!upd.isEmpty()) st.append("доступна версия ").append(upd).append(" · ");
        if (busy != null) st.append(busy).append(" · ");
        else if (Checker.isRunning()) st.append("Проверяю… · ");
        st.append("В эфире: ").append(liveCount).append(" из ").append(channels.size())
                .append(" · каждые ").append(intervalLabel(Store.interval(this)));
        int ytN = 0;
        for (Channel ch : channels) if ("youtube".equals(ch.platform)) ytN++;
        String ytPace = YtApi.text(this, ytN);
        if (ytPace.isEmpty() || !YtApi.active(this, System.currentTimeMillis())) {
            String pg = YtPace.text(this, ytN);
            ytPace = ytPace.isEmpty() ? pg : ytPace + (pg.isEmpty() ? "" : " · " + pg);
        }
        if (!ytPace.isEmpty()) st.append(" · ").append(ytPace);
        if (last > 0) st.append(" · ").append(Util.hhmm(last));
        if (Bypass.lastUsed(this)) st.append(" · обход блокировок");
        status.setText(st);
    }

    void render() {
        if (content == null) return;
        List<Channel> channels = Store.channels(this);
        Map<String, Result> res = Store.results(this);
        List<Channel> live = Store.liveVisible(this, channels, res);
        updateStatus(channels, live.size());
        if (tab == TAB_LIVE) renderLive(Store.withoutDuplicates(channels, res), res, live);
        else renderSettings(channels, res);
    }

    // ---------- вкладка «Эфиры» ----------
    void renderLive(List<Channel> channels, Map<String, Result> res, List<Channel> live) {
        if (listBox == null) return;
        listBox.removeAllViews();
        timers.clear();
        agoLabels.clear();

        if (channels.isEmpty()) {
            TextView e = text("Добавьте каналы: введите @ник или ссылку на канал YouTube, twitch.tv/ник или kick.com/ник."
                    + "\n\nПеред добавлением LiveRadar проверяет, что канал существует, — ошибочные ссылки не попадут в список."
                    + "\n\nМожно «Поделиться» ссылкой на канал из приложения YouTube, Twitch или Kick — LiveRadar добавит его сам."
                    + "\n\nСписок из файла, правка и удаление ссылок — на вкладке «Настройки».", 14, pal.muted, false);
            e.setPadding(dp(6), dp(16), dp(6), 0);
            listBox.addView(e);
            return;
        }

        // Островок эфиров
        LinearLayout island = new LinearLayout(this);
        island.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable ibg = round(live.isEmpty() ? pal.card : pal.island, 16);
        if (live.isEmpty()) ibg.setStroke(dp(1.5f), pal.line, dp(5), dp(4));
        else ibg.setStroke(dp(2), pal.accent);
        island.setBackground(ibg);
        island.setClipToOutline(true);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(12), dp(9), dp(12), dp(9));
        if (live.isEmpty()) {
            head.addView(text("Сейчас никто не в эфире", 13, pal.muted, false));
        } else {
            GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{pal.accent, pal.accentSoft});
            float r = dp(15);
            hg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            head.setBackground(hg);
            head.addView(text("🔴 В эфире", 15, pal.accentFg, true));
            TextView cnt = text(String.valueOf(live.size()), 12, pal.accent, true);
            cnt.setBackground(round(pal.accentFg, 20));
            cnt.setPadding(dp(8), dp(1), dp(8), dp(1));
            head.addView(cnt, wrap(8, 0));
            View sp = new View(this);
            head.addView(sp, new LinearLayout.LayoutParams(0, 1, 1));
            if (live.size() > 1) {
                TextView sort = text("по зрителям ↓", 11, pal.accentFg, false);
                sort.setAlpha(0.9f);
                head.addView(sort);
            }
        }
        island.addView(head);
        for (int i = 0; i < live.size(); i++) {
            if (i > 0) island.addView(divider(pal.islandLine));
            Channel ch = live.get(i);
            island.addView(item(ch, res.get(ch.key), true));
        }
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        il.bottomMargin = dp(14);
        listBox.addView(island, il);

        List<Channel> rest = new ArrayList<>();
        int hidden = 0;
        for (Channel ch : channels) {
            Result r = res.get(ch.key);
            if (r == null || !r.live) rest.add(ch);
            else if (Store.dismissed(this, ch.key, r)) hidden++;
        }
        if (hidden > 0) {
            TextView hv = text("Скрыто эфиров: " + hidden + " · показать снова", 12, pal.link, false);
            hv.setPadding(dp(4), 0, 0, dp(10));
            hv.setOnClickListener(v -> {
                Store.undismissAll(this);
                render();
                LiveWidget.updateAll(this);
            });
            listBox.addView(hv);
        }
        if (!rest.isEmpty()) {
            TextView rt = text("ОСТАЛЬНЫЕ КАНАЛЫ · " + rest.size(), 11, pal.muted, true);
            rt.setLetterSpacing(0.05f);
            rt.setPadding(dp(4), 0, 0, dp(4));
            listBox.addView(rt);
            for (int i = 0; i < rest.size(); i++) {
                if (i > 0) listBox.addView(divider(pal.line));
                Channel ch = rest.get(i);
                Result r = res.get(ch.key);
                listBox.addView(item(ch, r == null ? new Result() : r, false));
            }
        }
        TextView hint = text("Нажмите на канал, чтобы открыть его. ✕ на эфире скрывает его до конца этой трансляции. "
                + "Долгое нажатие — изменить ссылку. Удалить канал можно на вкладке «Настройки».", 11.5f, pal.muted, false);
        hint.setPadding(dp(4), dp(16), dp(4), 0);
        listBox.addView(hint);
    }

    View divider(int color) {
        View d = new View(this);
        d.setBackgroundColor(color);
        d.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return d;
    }

    TextView badge(String platform) {
        TextView badge = text(Palette.platformShort(platform), 9.5f, "kick".equals(platform) ? Color.BLACK : Color.WHITE, true);
        badge.setBackground(round(Palette.platformColor(platform), 20));
        badge.setPadding(dp(6), dp(1), dp(6), dp(1));
        return badge;
    }

    View item(final Channel ch, final Result r, boolean inIsland) {
        int fg = inIsland ? pal.islandFg : pal.fg;
        int muted = inIsland ? pal.islandMuted : pal.muted;
        int link = inIsland ? pal.islandLink : pal.link;

        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(10), dp(10), dp(10), dp(10));
        row.setGravity(Gravity.CENTER_VERTICAL);

        final ImageView av = new ImageView(this);
        av.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(44 * fs), dp(44 * fs));
        al.rightMargin = dp(10);
        row.addView(av, al);
        loadAvatar(av, r.avatar);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.addView(badge(ch.platform));
        TextView name = text(r.displayName(ch), 15, fg, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(6), 0, 0, 0);
        nameRow.addView(name);
        col.addView(nameRow);

        if (r.error != null) {
            col.addView(text("ошибка: " + r.error, 12.5f, pal.err, false));
        } else if (r.live) {
            TextView t = text(r.title == null || r.title.isEmpty() ? "—" : r.title, 13, link, true);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(t);
            StringBuilder pre = new StringBuilder();
            if (r.viewers != null) pre.append("👁 ").append(r.viewers).append("  ");
            if (r.category != null) pre.append(r.category).append("  ");
            TextView info = text(pre.toString(), 12, muted, false);
            col.addView(info);
            if (r.startedAt > 0) timers.add(new Object[]{info, pre.toString(), r.startedAt});
            info.setText(pre + (r.startedAt > 0 ? "⏱ " + Util.duration(System.currentTimeMillis() - r.startedAt) : ""));
        } else if (r.checkedAt > 0) {
            col.addView(text("не в эфире", 12.5f, muted, false));
        }
        // Метка времени последней проверки
        TextView ago = text(Util.ago(r.checkedAt), 11, muted, false);
        ago.setAlpha(0.8f);
        col.addView(ago);
        agoLabels.add(new Object[]{ago, r.checkedAt});

        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (inIsland) {
            // Крестик скрывает только этот эфир; канал остаётся в списке, следующий эфир снова будет виден.
            TextView x = text("✕", 16, muted, true);
            x.setPadding(dp(10), dp(6), dp(4), dp(6));
            x.setContentDescription("Скрыть до конца эфира");
            x.setOnClickListener(v -> {
                Store.dismiss(this, ch.key, r.videoId);
                render();
                LiveWidget.updateAll(this);
                toast("Скрыто до конца эфира. Канал остался в списке.");
            });
            row.addView(x);
        }

        row.setOnClickListener(v -> openUrl(r.live && r.url != null ? r.url : ch.pageUrl()));
        row.setOnLongClickListener(v -> {
            channelActions(ch, r);
            return true;
        });
        return row;
    }

    void channelActions(final Channel ch, final Result r) {
        dialog().setTitle(r.displayName(ch))
                .setItems(r.live ? new String[]{"Открыть", "Изменить ссылку…", "Скрыть до конца эфира"}
                        : new String[]{"Открыть", "Изменить ссылку…"}, (d, w) -> {
                    if (w == 0) openUrl(r.live && r.url != null ? r.url : ch.pageUrl());
                    else if (w == 1) editChannel(ch);
                    else {
                        Store.dismiss(this, ch.key, r.videoId);
                        render();
                        LiveWidget.updateAll(this);
                    }
                })
                .show();
    }

    void confirmRemove(final Channel ch, Result r) {
        dialog().setTitle("Удалить канал?")
                .setMessage((r != null ? r.displayName(ch) + "\n" : "") + ch.pageUrl()
                        + "\n\nКанал пропадёт из списка, LiveRadar перестанет за ним следить.")
                .setPositiveButton("Удалить", (d, w) -> {
                    Store.remove(this, ch.key);
                    Notifier.cancel(this, ch);
                    render();
                    LiveWidget.updateAll(this);
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    void editChannel(final Channel ch) {
        final EditText et = new EditText(this);
        et.setText(ch.pageUrl());
        et.setSelectAllOnFocus(true);
        et.setSingleLine(true);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14 * fs);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog().setTitle("Изменить ссылку")
                .setMessage("Новая ссылка тоже будет проверена.")
                .setView(box)
                .setPositiveButton("Сохранить", (d, w) -> {
                    final String v = et.getText().toString().trim();
                    if (v.isEmpty()) return;
                    setBusy("Проверяю ссылку…");
                    bg.execute(() -> {
                        final String err = Store.replaceChannel(getApplicationContext(), ch.key, v);
                        ui.post(() -> {
                            if (!alive()) {
                                sendBroadcast(new Intent(Checker.ACTION_UPDATED).setPackage(getPackageName()));
                                return;
                            }
                            setBusy(null);
                            if (err != null) {
                                dialog().setTitle("Ссылка не сохранена").setMessage(v + "\n\n" + err)
                                        .setPositiveButton("OK", null).show();
                            } else {
                                toast("Ссылка изменена");
                                LiveWidget.updateAll(this);
                            }
                            render();
                        });
                    });
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    void loadAvatar(final ImageView iv, final String url) {
        if (url == null) return;
        iv.setTag(url);
        Bitmap c = Avatars.cached(this, url);
        if (c != null) {
            iv.setImageBitmap(c);
            return;
        }
        try {
            bg.execute(() -> {
                final Bitmap b = Avatars.load(getApplicationContext(), url);
                if (b != null) ui.post(() -> {
                    if (alive() && url.equals(iv.getTag())) iv.setImageBitmap(b);
                });
            });
        } catch (Exception ignored) { } // экран уже закрыт
    }

    void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("Не удалось открыть ссылку");
        }
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    void setBusy(String s) {
        busy = s;
        render();
    }

    void checkNow() {
        if (Store.channels(this).isEmpty()) {
            toast("Сначала добавьте каналы");
            return;
        }
        if (Checker.isRunning()) {
            toast("Проверка уже идёт");
            return;
        }
        status.setText("Проверяю…");
        Checker.checkAsync(this);
    }

    // ---------- добавление ----------
    void addFromInput() {
        if (input == null) return;
        String s = input.getText().toString().trim();
        if (s.isEmpty()) return;
        input.setText("");
        addAll(ChannelInput.split(s), false, false);
    }

    void addAll(final List<String> items, final boolean replace, final boolean showReport) {
        if (items.isEmpty()) {
            toast("Список пуст");
            return;
        }
        if (busy != null) {
            toast("Подождите, идёт проверка ссылок");
            return;
        }
        setBusy("Проверяю ссылки…");
        bg.execute(() -> {
            final Store.AddReport rep = Store.addMany(getApplicationContext(), items, replace,
                    (done, total) -> ui.post(() -> {
                        if (!alive()) return;
                        busy = "Проверяю ссылки: " + done + " из " + total;
                        render();
                    }));
            ui.post(() -> {
                LiveWidget.updateAll(getApplicationContext());
                if (!alive()) {
                    // экран закрылся, пока проверялись ссылки: каналы уже сохранены, сообщаем коротко
                    // и даём новому экрану (если он открыт) перерисовать список
                    sendBroadcast(new Intent(Checker.ACTION_UPDATED).setPackage(getPackageName()));
                    if (!rep.added.isEmpty()) Toast.makeText(getApplicationContext(), "Добавлено каналов: " + rep.added.size(), Toast.LENGTH_LONG).show();
                    return;
                }
                busy = null;
                render();
                if (showReport || !rep.invalid.isEmpty() || items.size() > 1) {
                    dialog().setTitle("Добавление каналов").setMessage(rep.summary()).setPositiveButton("OK", null).show();
                } else if (rep.duplicates > 0) {
                    toast("Этот канал уже в списке");
                } else if (!rep.added.isEmpty()) {
                    toast("Добавлен: " + rep.added.get(0).label);
                }
            });
        });
    }

    void handleShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        intent.setAction(Intent.ACTION_MAIN);
        if (text == null) return;
        List<String> found = new ArrayList<>();
        for (String part : text.split("\\s+")) {
            if (ChannelInput.normalize(part) != null && (part.contains("/") || part.startsWith("@"))) found.add(part);
        }
        if (found.isEmpty()) {
            dialog().setTitle("Канал не найден")
                    .setMessage("В ссылке нет канала:\n" + text
                            + "\n\nДля YouTube поделитесь ссылкой на сам канал (открыть канал → ⋮ → «Поделиться»), а не на видео.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        addAll(found, false, false);
    }

    // ---------- меню ⋮ ----------
    void showMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        Menu m = pm.getMenu();
        int n = 0;
        for (int i = 0; i < MENU.length; i++) {
            String key = MENU[i][0];
            if ("bypass".equals(key) && !BuildConfig.BYPASS) continue;
            if (!Store.menuItem(this, key)) continue;
            m.add(0, i, i, MENU[i][1]);
            n++;
        }
        if (n == 0) m.add(0, MENU.length - 1, MENU.length - 1, "Настройки");
        pm.setOnMenuItemClickListener(item -> {
            menuAction(MENU[item.getItemId()][0]);
            return true;
        });
        pm.show();
    }

    void menuAction(String key) {
        switch (key) {
            case "batch": batchDialog(); break;
            case "import": startImport(); break;
            case "export": startExport(); break;
            case "share": shareList(); break;
            case "widget": pinWidget(); break;
            case "background": backgroundDialog(); break;
            case "bypass": bypassDialog(); break;
            case "diag": diagDialog(); break;
            case "update": checkUpdate(true); break;
            default: showTab(TAB_SETTINGS);
        }
    }

    void batchDialog() {
        final EditText et = new EditText(this);
        et.setHint("https://www.youtube.com/@nick1\n@nick2\nhttps://www.twitch.tv/nick3\nkick:nick4");
        et.setMinLines(5);
        et.setGravity(Gravity.TOP);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * fs);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog().setTitle("Добавить списком")
                .setMessage("По одной ссылке в строке (можно через пробел или запятую). Всё после # — комментарий. "
                        + "Каждая ссылка проверяется — несуществующие каналы не добавятся.")
                .setView(box)
                .setPositiveButton("Добавить все", (d, w) -> addAll(ChannelInput.split(et.getText().toString()), false, true))
                .setNegativeButton("Отмена", null)
                .show();
    }

    void startImport() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/plain", "application/json", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_IMPORT);
        } catch (Exception e) {
            toast("Нет приложения для выбора файлов");
        }
    }

    void startExport() {
        String date = new SimpleDateFormat("yyyy-MM-dd", Util.RU).format(new Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain")
                .putExtra(Intent.EXTRA_TITLE, "liveradar-channels-" + date + ".txt");
        try {
            startActivityForResult(i, REQ_EXPORT);
        } catch (Exception e) {
            toast("Нет приложения для сохранения файлов");
        }
    }

    void shareList() {
        Intent s = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Store.exportText(this));
        startActivity(Intent.createChooser(s, "Список каналов"));
    }

    @Override
    protected void onActivityResult(int req, int code, Intent data) {
        super.onActivityResult(req, code, data);
        if (code != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (req == REQ_EXPORT) {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os == null) throw new java.io.IOException("нет доступа");
                os.write(Store.exportText(this).getBytes(StandardCharsets.UTF_8));
                toast("Экспортировано каналов: " + Store.channels(this).size());
            } catch (Exception e) {
                toast("Ошибка экспорта: " + Util.errorText(e));
            }
        } else if (req == REQ_IMPORT) {
            final List<String> items;
            try {
                items = parseImport(readText(uri));
            } catch (Exception e) {
                toast("Ошибка чтения файла: " + Util.errorText(e));
                return;
            }
            if (items.isEmpty()) {
                toast("В файле нет ссылок");
                return;
            }
            dialog().setTitle("Импорт: " + items.size() + " строк")
                    .setMessage("Каждая ссылка будет проверена. Добавить каналы к текущему списку или заменить список?")
                    .setPositiveButton("Добавить", (d, w) -> addAll(items, false, true))
                    .setNeutralButton("Заменить список", (d, w) -> addAll(items, true, true))
                    .setNegativeButton("Отмена", null)
                    .show();
        }
    }

    String readText(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.IOException("нет доступа");
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
                if (sb.length() > 1_000_000) break;
            }
            return sb.toString().replace("﻿", "");
        }
    }

    /** .txt (строки) или .json (массив строк / {channels:[{url}]}) — как в расширении. */
    static List<String> parseImport(String text) {
        String t = text.trim();
        if (t.startsWith("[") || t.startsWith("{")) {
            try {
                JSONArray arr = t.startsWith("[") ? new JSONArray(t) : new JSONObject(t).optJSONArray("channels");
                List<String> out = new ArrayList<>();
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    Object o = arr.opt(i);
                    if (o instanceof String) out.add((String) o);
                    else if (o instanceof JSONObject) {
                        String u = ((JSONObject) o).optString("url", ((JSONObject) o).optString("key", ""));
                        if (!u.isEmpty()) out.add(u);
                    }
                }
                return out;
            } catch (Exception ignored) { }
        }
        return ChannelInput.split(text);
    }

    static String intervalLabel(int m) {
        if (m < 60) return m + " мин.";
        return m % 60 == 0 ? (m / 60) + " ч." : (m / 60) + " ч " + (m % 60) + " мин.";
    }

    void intervalDialog() {
        String[] labels = new String[INTERVALS.length];
        int cur = -1;
        for (int i = 0; i < INTERVALS.length; i++) {
            labels[i] = intervalLabel(INTERVALS[i]) + (INTERVALS[i] < 15 ? "  (в режиме сна — реже)" : "");
            if (INTERVALS[i] == Store.interval(this)) cur = i;
        }
        dialog().setTitle("Проверять каждые")
                .setSingleChoiceItems(labels, cur, (d, w) -> {
                    Store.setInterval(this, INTERVALS[w]);
                    CheckJob.schedule(this);
                    d.dismiss();
                    render();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    void pinWidget() {
        AppWidgetManager mgr = getSystemService(AppWidgetManager.class);
        if (mgr != null && mgr.isRequestPinAppWidgetSupported()) {
            mgr.requestPinAppWidget(new ComponentName(this, LiveWidget.class), null, null);
        } else {
            dialog().setTitle("Виджет")
                    .setMessage("Долго нажмите на пустое место рабочего стола → «Виджеты» → LiveRadar и перетащите виджет на экран.")
                    .setPositiveButton("OK", null).show();
        }
    }

    void bypassDialog() {
        dialog().setTitle("Обход блокировок (ByeDPI)")
                .setMessage("Если YouTube не открывается напрямую (например, замедлен провайдером), LiveRadar сам "
                        + "включает встроенный ByeDPI и подбирает рабочие параметры. Это не VPN: трафик никуда не "
                        + "пересылается и не шифруется, обход работает только для проверок LiveRadar."
                        + "\n\nСейчас: " + Bypass.status(this))
                .setPositiveButton("Режим…", (d, w) -> dialog().setTitle("Обход блокировок")
                        .setSingleChoiceItems(Bypass.MODE_NAMES, Bypass.mode(this), (d2, w2) -> {
                            Bypass.setMode(this, w2);
                            d2.dismiss();
                            render();
                            if (w2 != Bypass.MODE_OFF) checkNow();
                        })
                        .setNegativeButton("Отмена", null).show())
                .setNeutralButton("Свои параметры…", (d, w) -> customBypassDialog())
                .setNegativeButton("Закрыть", null)
                .show();
    }

    void ytKeyDialog() {
        final EditText et = new EditText(this);
        et.setHint(YtApi.key(this).isEmpty() ? "AIza…" : "ключ задан — введите новый, чтобы заменить");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setSingleLine(true);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * fs);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog.Builder b = dialog().setTitle("Ключ YouTube API")
                .setMessage("С ключом YouTube проверяется через официальный YouTube Data API, а не по страницам — "
                        + "YouTube не будет ограничивать ваш IP-адрес.\n\nКлюч бесплатный: Google Cloud Console → создать проект → "
                        + "включить «YouTube Data API v3» → «Учётные данные» → «Создать ключ API». Бесплатно 10 000 единиц в сутки, "
                        + "интервал проверки YouTube подберётся сам.\n\nКлюч хранится только на этом телефоне и отправляется только в Google.")
                .setView(box)
                .setPositiveButton("Сохранить", (d, w) -> {
                    String k = et.getText().toString().trim();
                    if (k.isEmpty()) return;
                    YtApi.setKey(this, k);
                    toast("Ключ сохранён, проверяю");
                    render();
                    Checker.checkAsync(this);
                })
                .setNegativeButton("Отмена", null);
        if (!YtApi.key(this).isEmpty()) b.setNeutralButton("Убрать ключ", (d, w) -> {
            YtApi.setKey(this, "");
            toast("Ключ убран: YouTube снова проверяется по страницам");
            render();
        });
        b.show();
    }

    void customBypassDialog() {
        final EditText et = new EditText(this);
        et.setText(Bypass.customCmd(this));
        et.setHint("например: -d1 -s1+s -r1+s");
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * fs);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog().setTitle("Параметры ByeDPI")
                .setMessage("Для опытных: параметры командной строки ByeDPI (как в приложении ByeByeDPI). "
                        + "Оставьте пустым — LiveRadar подберёт сам.")
                .setView(box)
                .setPositiveButton("Сохранить", (d, w) -> {
                    Bypass.setCustomCmd(this, et.getText().toString());
                    checkNow();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    void backgroundDialog() {
        dialog().setTitle("Работа в фоне")
                .setMessage("Пока LiveRadar открыт, каналы проверяются точно по расписанию. В фоне Android может "
                        + "откладывать проверки, особенно в режиме экономии энергии и при интервале меньше 15 минут."
                        + "\n\nЧтобы уведомления приходили вовремя, разрешите LiveRadar работать без ограничений: "
                        + "в списке найдите LiveRadar и выберите «Не экономить» / «Без ограничений»."
                        + "\n\nНа Xiaomi, Huawei, Samsung также включите «Автозапуск» для LiveRadar в настройках телефона.")
                .setPositiveButton("Открыть настройки", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Exception e) {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    }
                })
                .setNegativeButton("Закрыть", null)
                .show();
    }

    // ---------- вкладка «Настройки» ----------
    LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bgd = round(pal.card, 16);
        bgd.setStroke(dp(1), pal.line);
        c.setBackground(bgd);
        c.setPadding(dp(14), dp(12), dp(14), dp(14));
        TextView t = text(title, 13, pal.accent == pal.bg ? pal.fg : (Palette.contrast(pal.accent, pal.card) >= 3 ? pal.accent : pal.fg), true);
        t.setLetterSpacing(0.04f);
        t.setPadding(0, 0, 0, dp(6));
        c.addView(t);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        settingsBox.addView(c, lp);
        return c;
    }

    /** Строка настройки: название, пояснение, справа — значение; нажатие — действие. */
    View settingRow(LinearLayout parent, String title, String sub, String value, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 14.5f, pal.fg, false));
        if (sub != null) col.addView(text(sub, 12, pal.muted, false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null) {
            TextView v = text(value + "  ›", 13.5f, pal.btnOutline, true);
            row.addView(v);
        }
        if (click != null) row.setOnClickListener(click);
        parent.addView(row);
        return row;
    }

    CheckBox check(LinearLayout parent, String title, boolean on) {
        CheckBox cb = new CheckBox(this);
        cb.setText(title);
        cb.setChecked(on);
        cb.setTextColor(pal.fg);
        cb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f * fs);
        cb.setButtonTintList(ColorStateList.valueOf(pal.btn));
        cb.setPadding(dp(4), dp(6), 0, dp(6));
        parent.addView(cb);
        return cb;
    }

    void renderSettings(List<Channel> channels, Map<String, Result> res) {
        if (settingsBox == null) return;
        final int y = scroll != null ? scroll.getScrollY() : 0;
        settingsBox.removeAllViews();

        // Каналы
        LinearLayout cc = card("КАНАЛЫ · " + channels.size());
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        Button b1 = button("+ Списком", true);
        b1.setOnClickListener(v -> batchDialog());
        Button b2 = button("Импорт", false);
        b2.setOnClickListener(v -> startImport());
        Button b3 = button("Экспорт", false);
        b3.setOnClickListener(v -> startExport());
        Button b4 = button("Поделиться", false);
        b4.setOnClickListener(v -> shareList());
        btns.addView(b1);
        btns.addView(b2, wrap(6, 0));
        btns.addView(b3, wrap(6, 0));
        btns.addView(b4, wrap(6, 0));
        hs.addView(btns);
        cc.addView(hs);
        if (busy != null) {
            TextView bt = text(busy, 12.5f, pal.muted, false);
            bt.setPadding(0, dp(8), 0, 0);
            cc.addView(bt);
        }
        final List<List<Channel>> dups = Store.duplicateGroups(channels, res);
        if (!dups.isEmpty()) {
            int extra = 0;
            StringBuilder sb = new StringBuilder();
            for (List<Channel> g : dups) {
                extra += g.size() - 1;
                Result r0 = res.get(g.get(0).key);
                sb.append("\n• ").append(r0 != null ? r0.displayName(g.get(0)) : g.get(0).label).append(": ");
                for (int i = 0; i < g.size(); i++) sb.append(i > 0 ? "  ·  " : "").append(g.get(i).pageUrl().replaceFirst("^https://(www\\.)?", ""));
            }
            final int ex = extra;
            TextView dw = text("Найдены повторы: " + dups.size() + " канал(ов) добавлены несколько раз, лишних записей: " + extra + sb, 12.5f, pal.err, false);
            dw.setPadding(0, dp(10), 0, dp(4));
            cc.addView(dw);
            Button dd = button("Убрать повторы", true);
            dd.setOnClickListener(v -> dialog().setTitle("Убрать повторы?")
                    .setMessage("Будет удалено лишних записей: " + ex + ". В каждой группе останется первая ссылка, канал продолжит отслеживаться.")
                    .setPositiveButton("Убрать", (d, w) -> {
                        java.util.Set<String> keys = Store.duplicateExtras(channels, res);
                        int n = Store.removeKeys(this, keys);
                        toast("Удалено повторов: " + n);
                        render();
                        LiveWidget.updateAll(this);
                    })
                    .setNegativeButton("Отмена", null).show());
            cc.addView(dd, wrap(0, 4));
        }
        if (channels.isEmpty()) {
            TextView e = text("Список пуст. Добавьте каналы на вкладке «Эфиры» или кнопками выше.", 13, pal.muted, false);
            e.setPadding(0, dp(10), 0, 0);
            cc.addView(e);
        }
        for (int i = 0; i < channels.size(); i++) {
            final Channel ch = channels.get(i);
            final Result r = res.get(ch.key);
            cc.addView(divider(pal.line));
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout nr = new LinearLayout(this);
            nr.setGravity(Gravity.CENTER_VERTICAL);
            nr.addView(badge(ch.platform));
            TextView nm = text(r != null ? r.displayName(ch) : ch.label, 14, pal.fg, true);
            nm.setSingleLine(true);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            nm.setPadding(dp(6), 0, 0, 0);
            nr.addView(nm);
            col.addView(nr);
            TextView url = text(ch.pageUrl().replaceFirst("^https://(www\\.)?", ""), 11.5f, pal.muted, false);
            url.setSingleLine(true);
            url.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            col.addView(url);
            TextView ago = text((r != null && r.error != null ? "ошибка: " + r.error + " · " : "")
                    + Util.ago(r != null ? r.checkedAt : 0), 11, r != null && r.error != null ? pal.err : pal.muted, false);
            col.addView(ago);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(iconBtn("✎", v -> editChannel(ch)));
            if (i > 0) row.addView(iconBtn("↑", v -> { Store.move(this, ch.key, -1); render(); }));
            if (i < channels.size() - 1) row.addView(iconBtn("↓", v -> { Store.move(this, ch.key, 1); render(); }));
            row.addView(iconBtn("✕", v -> confirmRemove(ch, r)));
            cc.addView(row);
        }
        if (channels.size() > 1) {
            Button del = button("Удалить все каналы", false);
            del.setTextColor(pal.err);
            del.setOnClickListener(v -> dialog().setTitle("Удалить все каналы?")
                    .setMessage("Будет удалено каналов: " + channels.size() + ". Сначала можно сохранить список кнопкой «Экспорт».")
                    .setPositiveButton("Удалить все", (d, w) -> {
                        Store.removeAll(this);
                        render();
                        LiveWidget.updateAll(this);
                    })
                    .setNegativeButton("Отмена", null).show());
            cc.addView(del, wrap(0, 10));
        }

        // Проверка
        LinearLayout pc = card("ПРОВЕРКА И УВЕДОМЛЕНИЯ");
        settingRow(pc, "Интервал проверки", "от 5 минут до 3 часов", intervalLabel(Store.interval(this)), v -> intervalDialog());
        settingRow(pc, "Ключ YouTube API", "необязательно: YouTube через API, без ограничений по IP",
                YtApi.key(this).isEmpty() ? "нет" : "задан", v -> ytKeyDialog());
        CheckBox endCb = check(pc, "Сообщать о конце эфира", Store.notifyEnd(this));
        endCb.setOnCheckedChangeListener((v, on) -> Store.setNotifyEnd(this, on));
        // Режим тишины
        CheckBox qCb = check(pc, "Режим тишины: без уведомлений в одно и то же время", Store.quietOn(this));
        qCb.setOnCheckedChangeListener((v, on) -> {
            Store.setQuiet(this, on, Store.quietFrom(this), Store.quietTo(this));
            render();
        });
        if (Store.quietOn(this)) {
            settingRow(pc, "Тишина с", "каждый день; проверки идут, эфиры видны в приложении", Store.hm(Store.quietFrom(this)),
                    v -> quietTime(true));
            settingRow(pc, "Тишина до", Store.inQuiet(this) ? "🌙 сейчас время тишины" : "", Store.hm(Store.quietTo(this)),
                    v -> quietTime(false));
        }
        settingRow(pc, "Работа в фоне", "чтобы Android не откладывал проверки", "", v -> backgroundDialog());
        if (BuildConfig.BYPASS) {
            settingRow(pc, "Обход блокировок (ByeDPI)", Bypass.status(this), Bypass.MODE_NAMES[Bypass.mode(this)].replace(" (рекомендуется)", ""),
                    v -> bypassDialog());
        }
        settingRow(pc, "Виджет на рабочий стол", "список эфиров с кнопкой обновления", "", v -> pinWidget());

        // Оформление
        LinearLayout lc = card("ОФОРМЛЕНИЕ");
        lc.addView(text("Готовые темы", 13, pal.muted, false));
        HorizontalScrollView ths = new HorizontalScrollView(this);
        ths.setHorizontalScrollBarEnabled(false);
        LinearLayout themes = new LinearLayout(this);
        int curTheme = Store.customColors(this) != null ? -1 : Store.theme(this);
        for (int i = 0; i < Palette.NAMES.length; i++) {
            final int idx = i;
            Button tb = button(Palette.NAMES[i], i == curTheme);
            GradientDrawable sw = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Palette.PRESETS[i][0], Palette.PRESETS[i][1], Palette.PRESETS[i][3]});
            sw.setCornerRadius(dp(12));
            sw.setStroke(dp(i == curTheme ? 3 : 1), i == curTheme ? pal.btn : pal.line);
            tb.setBackground(sw);
            tb.setTextColor(Palette.onColor(Palette.PRESETS[i][1]));
            tb.setShadowLayer(3, 0, 1, 0x66000000);
            tb.setOnClickListener(v -> {
                Store.setTheme(this, idx);
                rebuild();
            });
            themes.addView(tb, wrap(i == 0 ? 0 : 6, 0));
        }
        ths.addView(themes);
        LinearLayout.LayoutParams tsl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsl.topMargin = dp(6);
        tsl.bottomMargin = dp(8);
        lc.addView(ths, tsl);

        lc.addView(text("Свои цвета" + (curTheme == -1 ? " (выбраны)" : ""), 13, pal.muted, false));
        final String[] names = {"Фон", "Островок эфиров и шапка", "Фон островка", "Кнопки"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            int col = currentColors()[i];
            LinearLayout row = (LinearLayout) settingRow(lc, names[i], String.format("#%06X", col & 0xFFFFFF), null,
                    v -> colorDialog(names[idx], currentColors()[idx], c -> {
                        int[] cs = currentColors();
                        cs[idx] = c;
                        Store.setCustomColors(this, cs);
                        rebuild();
                    }));
            View sw = new View(this);
            GradientDrawable sd = round(col, 10);
            sd.setStroke(dp(1), pal.line);
            sw.setBackground(sd);
            row.addView(sw, new LinearLayout.LayoutParams(dp(40), dp(28)));
        }

        // Шрифт
        final TextView fsLabel = text("Размер шрифта: " + Store.fontScale(this) + "%", 14.5f, pal.fg, false);
        fsLabel.setPadding(0, dp(10), 0, 0);
        lc.addView(fsLabel);
        SeekBar sb = new SeekBar(this);
        sb.setMax(9); // 70…160 с шагом 10
        sb.setProgress((Store.fontScale(this) - 70) / 10);
        sb.setProgressTintList(ColorStateList.valueOf(pal.btn));
        sb.setThumbTintList(ColorStateList.valueOf(pal.btn));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                fsLabel.setText("Размер шрифта: " + (70 + p * 10) + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) { }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                Store.setFontScale(MainActivity.this, 70 + s.getProgress() * 10);
                rebuild();
            }
        });
        lc.addView(sb);

        // Шрифт, эффект и прозрачность — поверх выбранной темы
        settingRow(lc, "Шрифт", Store.fontFace(this) < 0 ? "как в теме" : "свой", Palette.FONT_NAMES[fontIndex()], v ->
                dialog().setTitle("Шрифт").setSingleChoiceItems(Palette.FONT_NAMES, fontIndex(), (d, w) -> {
                    Store.setLook(this, "fontFace", w);
                    d.dismiss();
                    rebuild();
                }).setNegativeButton("Отмена", null).show());
        settingRow(lc, "Эффект", "стекло, Аэро (как Windows 7), iOS", Palette.FX_NAMES[pal.effect], v ->
                dialog().setTitle("Эффект").setSingleChoiceItems(Palette.FX_NAMES, pal.effect, (d, w) -> {
                    Store.setLook(this, "effect", w);
                    d.dismiss();
                    rebuild();
                }).setNegativeButton("Отмена", null).show());
        final TextView opLabel = text(pal.effect == Palette.FX_NONE ? "Прозрачность карточек: включите эффект"
                : "Прозрачность карточек: " + pal.opacity + "%", 14.5f, pal.fg, false);
        opLabel.setPadding(0, dp(10), 0, 0);
        lc.addView(opLabel);
        SeekBar ob = new SeekBar(this);
        ob.setMax(14); // 0…70 с шагом 5
        ob.setProgress(pal.opacity / 5);
        ob.setEnabled(pal.effect != Palette.FX_NONE);
        ob.setProgressTintList(ColorStateList.valueOf(pal.btn));
        ob.setThumbTintList(ColorStateList.valueOf(pal.btn));
        ob.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                opLabel.setText("Прозрачность карточек: " + p * 5 + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) { }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                Store.setLook(MainActivity.this, "opacity", s.getProgress() * 5);
                rebuild();
            }
        });
        lc.addView(ob);

        Button reset = button("Сбросить оформление", false);
        reset.setOnClickListener(v -> {
            Store.setTheme(this, 0);
            Store.resetLook(this);
            Store.setFontScale(this, 100);
            rebuild();
        });
        lc.addView(reset, wrap(0, 8));

        // Меню
        LinearLayout mc = card("МЕНЮ ⋮");
        mc.addView(text("Какие пункты показывать в меню ⋮ в шапке:", 13, pal.muted, false));
        for (String[] it : MENU) {
            final String key = it[0];
            if ("bypass".equals(key) && !BuildConfig.BYPASS) continue;
            CheckBox cb = check(mc, it[1].replace("…", ""), Store.menuItem(this, key));
            cb.setOnCheckedChangeListener((v, on) -> Store.setMenuItem(this, key, on));
        }

        // О приложении
        LinearLayout ac = card("О ПРИЛОЖЕНИИ");
        ac.addView(text(getString(R.string.app_name) + (BuildConfig.BYPASS ? " — со встроенным обходом блокировок" : ""), 14, pal.fg, true));
        ac.addView(text("Версия " + BuildConfig.VERSION_NAME + ", сборка " + BuildConfig.VERSION_CODE
                + (BuildConfig.BYPASS ? " (BIG)" : " (Lite)") + "\nYouTube, Twitch и Kick: кто сейчас в эфире."
                + (BuildConfig.BYPASS ? "\nByeDPI © hufrea, лицензия MIT" : ""), 12.5f, pal.muted, false));
        String upd = Updater.known(this);
        long uc = Store.prefs(this).getLong("updateChecked", 0);
        settingRow(ac, upd.isEmpty() ? "Проверить обновления" : "Доступна версия " + upd,
                uc > 0 ? "проверено " + Util.dateTime(uc).substring(0, 16) : "ещё не проверялось", "", v -> checkUpdate(true));
        settingRow(ac, "Самодиагностика и отчёт об ошибке", "журнал ошибок: " + Diag.count(this)
                + " · отчёт можно отправить на GitHub", "", v -> diagDialog());
        TextView gh = text("Репозиторий: github.com/anridro/liveradar", 13.5f, pal.link, true);
        gh.setPadding(0, dp(8), 0, dp(4));
        gh.setOnClickListener(v -> openUrl(Diag.REPO));
        ac.addView(gh);
        TextView is = text("Сообщения об ошибках и пожелания: github.com/anridro/liveradar/issues", 12.5f, pal.link, false);
        is.setPadding(0, dp(2), 0, dp(4));
        is.setOnClickListener(v -> openUrl(Diag.REPO + "/issues"));
        ac.addView(is);
        final String crash = Crash.last(this);
        if (!crash.isEmpty()) {
            TextView ct = text("Последняя ошибка приложения:", 13, pal.err, true);
            ct.setPadding(0, dp(10), 0, dp(4));
            ac.addView(ct);
            TextView cx = text(crash.length() > 700 ? crash.substring(0, 700) + "…" : crash, 10.5f, pal.muted, false);
            cx.setTypeface(Typeface.MONOSPACE);
            cx.setTextIsSelectable(true);
            ac.addView(cx);
            LinearLayout cb = new LinearLayout(this);
            Button copy = button("Скопировать", false);
            copy.setOnClickListener(v -> {
                ClipboardManager cm = getSystemService(ClipboardManager.class);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("LiveRadar", crash));
                toast("Скопировано — пришлите разработчику");
            });
            Button clr = button("Очистить", false);
            clr.setOnClickListener(v -> {
                Crash.clear(this);
                render();
            });
            cb.addView(copy);
            cb.addView(clr, wrap(6, 0));
            ac.addView(cb, wrap(0, 8));
        }
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }

    void quietTime(final boolean from) {
        int cur = from ? Store.quietFrom(this) : Store.quietTo(this);
        new android.app.TimePickerDialog(this, (tp, h, m) -> {
            int v = h * 60 + m;
            Store.setQuiet(this, true, from ? v : Store.quietFrom(this), from ? Store.quietTo(this) : v);
            render();
        }, cur / 60, cur % 60, true).show();
    }

    int fontIndex() {
        int f = Store.fontFace(this);
        if (f >= 0) return Math.min(f, Palette.FONT_NAMES.length - 1);
        return pal.font;
    }

    // ---------- пауза и остановка проверок ----------
    void pauseClick() {
        if (Store.pausedUntil(this) > System.currentTimeMillis()) {
            Store.setPausedUntil(this, 0);
            toast("Проверки продолжены");
            render();
            return;
        }
        final int[] mins = {30, 60, 180, 480, 1440};
        dialog().setTitle("Пауза проверок")
                .setItems(new String[]{"30 минут", "1 час", "3 часа", "8 часов", "Сутки"}, (d, w) -> {
                    long until = System.currentTimeMillis() + mins[w] * 60_000L;
                    Store.setPausedUntil(this, until);
                    toast("Пауза до " + Util.hhmm(until) + ". Кнопка ⟳ проверяет и на паузе.");
                    render();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    void stopClick() {
        if (Store.stopped(this)) {
            Store.setStopped(this, false);
            Store.setPausedUntil(this, 0);
            CheckJob.schedule(this);
            toast("Проверки снова включены");
            render();
            return;
        }
        dialog().setTitle("Остановить проверки?")
                .setMessage("LiveRadar перестанет проверять каналы в фоне и не будет присылать уведомления, пока вы не нажмёте ▶. "
                        + "Кнопка ⟳ по-прежнему проверяет вручную.")
                .setPositiveButton("Остановить", (d, w) -> {
                    Store.setStopped(this, true);
                    CheckJob.schedule(this);   // снимает фоновые задания
                    toast("Проверки остановлены");
                    render();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ---------- обновления ----------
    void checkUpdate(final boolean manual) {
        if (manual) toast("Проверяю обновления…");
        bg.execute(() -> {
            Updater.Info info;
            String err = null;
            try {
                info = Updater.check(getApplicationContext());
            } catch (Throwable e) {
                info = null;
                err = Util.errorText(e);
                if (manual) Diag.add(getApplicationContext(), "обновления", err);
            }
            final Updater.Info fi = info;
            final String fe = err;
            ui.post(() -> {
                if (!alive()) return;
                render();
                if (fi == null) {
                    if (manual) toast("Не удалось проверить обновления: " + fe);
                    return;
                }
                if (!fi.newer) {
                    if (manual) toast("Установлена последняя версия " + BuildConfig.VERSION_NAME);
                    return;
                }
                // Сами предлагаем один раз на каждую новую версию.
                if (!manual && fi.version.equals(Store.prefs(this).getString("updateOffered", ""))) return;
                Store.prefs(this).edit().putString("updateOffered", fi.version).apply();
                String notes = fi.notes.replace("**", "").trim();
                if (notes.length() > 600) notes = notes.substring(0, 600) + "…";
                dialog().setTitle("Доступна версия " + fi.version)
                        .setMessage("Установлена " + BuildConfig.VERSION_NAME + ". Скачайте APK и откройте его, чтобы обновить."
                                + (notes.isEmpty() ? "" : "\n\n" + notes))
                        .setPositiveButton("Скачать", (d, w) -> openUrl(fi.apkUrl != null ? fi.apkUrl : fi.pageUrl))
                        .setNeutralButton("Что нового", (d, w) -> openUrl(fi.pageUrl))
                        .setNegativeButton("Позже", null)
                        .show();
            });
        });
    }

    // ---------- самодиагностика ----------
    void diagDialog() {
        toast("Провожу самодиагностику…");
        bg.execute(() -> {
            final String report = Diag.selfTest(getApplicationContext());
            ui.post(() -> {
                if (!alive()) return;
                TextView t = text(report, 11, pal.fg, false);
                t.setTypeface(Typeface.MONOSPACE);
                t.setTextIsSelectable(true);
                t.setPadding(dp(20), dp(8), dp(20), dp(8));
                ScrollView sv = new ScrollView(this);
                sv.addView(t);
                dialog().setTitle("Самодиагностика")
                        .setView(sv)
                        .setPositiveButton("Отправить на GitHub", (d, w) -> sendReport(report))
                        .setNeutralButton("Скопировать", (d, w) -> {
                            copy(report);
                            toast("Отчёт скопирован");
                        })
                        .setNegativeButton("Закрыть", null)
                        .show();
            });
        });
    }

    void copy(String s) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("LiveRadar", s));
    }

    void sendReport(final String report) {
        dialog().setTitle("Отчёт на GitHub")
                .setMessage("Откроется страница отчёта об ошибке на GitHub с уже заполненным отчётом (нужен аккаунт GitHub). "
                        + "Опишите, что произошло, и нажмите «Create». Отчёт виден всем: в нём нет имён ваших каналов, "
                        + "но проверьте текст перед отправкой. Полный отчёт также скопирован в буфер обмена.")
                .setPositiveButton("Открыть GitHub", (d, w) -> {
                    copy(report);
                    openUrl(Diag.issueUrl("Ошибка в Android " + Diag.edition(), report));
                })
                .setNeutralButton("Очистить журнал", (d, w) -> {
                    Diag.clear(this);
                    Crash.clear(this);
                    toast("Журнал ошибок очищен");
                    render();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    TextView iconBtn(String s, View.OnClickListener l) {
        TextView t = text(s, 17, pal.btnOutline, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(9), dp(6), dp(9), dp(6));
        t.setOnClickListener(l);
        return t;
    }

    int[] currentColors() {
        int[] c = Store.customColors(this);
        if (c != null) return c.clone();
        return Palette.PRESETS[Math.max(0, Math.min(Palette.PRESETS.length - 1, Store.theme(this)))].clone();
    }

    interface ColorPick {
        void picked(int color);
    }

    void colorDialog(String title, int current, final ColorPick cb) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(6);
        final AlertDialog[] dlg = new AlertDialog[1];
        for (final int col : SWATCHES) {
            View sw = new View(this);
            GradientDrawable sd = round(col, 10);
            sd.setStroke(dp(col == current ? 3 : 1), col == current ? 0xFF4C8DFF : 0x55888888);
            sw.setBackground(sd);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = dp(38);
            lp.height = dp(38);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            sw.setOnClickListener(v -> {
                if (dlg[0] != null) dlg[0].dismiss();
                cb.picked(col);
            });
            grid.addView(sw, lp);
        }
        box.addView(grid);
        final EditText hex = new EditText(this);
        hex.setHint("или код цвета, например #E0182D");
        hex.setText(String.format("#%06X", current & 0xFFFFFF));
        hex.setSingleLine(true);
        box.addView(hex);
        dlg[0] = dialog().setTitle(title)
                .setView(box)
                .setPositiveButton("Применить код", (d, w) -> {
                    String v = hex.getText().toString().trim().replace("#", "");
                    try {
                        if (v.length() == 3) v = "" + v.charAt(0) + v.charAt(0) + v.charAt(1) + v.charAt(1) + v.charAt(2) + v.charAt(2);
                        if (v.length() != 6) throw new NumberFormatException();
                        cb.picked(0xFF000000 | Integer.parseInt(v.toUpperCase(Locale.ROOT), 16));
                    } catch (NumberFormatException e) {
                        toast("Неверный код цвета");
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }
}
