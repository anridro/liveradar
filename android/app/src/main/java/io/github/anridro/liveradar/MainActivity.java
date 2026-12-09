package io.github.anridro.liveradar;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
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
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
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
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final int REQ_IMPORT = 10;
    static final int REQ_EXPORT = 11;
    static final int[] INTERVALS = {15, 30, 60, 120, 180};

    Palette pal;
    LinearLayout header, listBox;
    TextView status;
    EditText input;
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService bg = Executors.newFixedThreadPool(3);
    final List<Object[]> timers = new ArrayList<>(); // {TextView, String prefix, Long startedAt}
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
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    Button button(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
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

    AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, pal.dark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
    }

    // ---------- жизненный цикл ----------
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        pal = new Palette(Store.theme(this));
        buildUi();
        Notifier.ensureChannels(this);
        CheckJob.schedule(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        handleShare(getIntent());
        if (System.currentTimeMillis() - Store.lastCheck(this) > 3 * 60_000 && !Store.channels(this).isEmpty()) {
            Checker.checkAsync(this);
        }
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
        ui.post(tick);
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
        bg.shutdown();
    }

    // ---------- интерфейс ----------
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
        root.setBackgroundColor(pal.bg);

        // Шапка
        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{pal.btn, pal.accent});
        hg.setCornerRadii(new float[]{0, 0, 0, 0, dp(22), dp(22), dp(22), dp(22)});
        header.setBackground(hg);
        header.setPadding(dp(16), dp(12), dp(8), dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        top.addView(logo, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView title = text(getString(R.string.app_name), 21, pal.btnFg, true);
        title.setPadding(dp(10), 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView refresh = text("⟳", 24, pal.btnFg, true);
        refresh.setPadding(dp(12), dp(4), dp(12), dp(4));
        refresh.setOnClickListener(v -> checkNow());
        top.addView(refresh);
        final TextView more = text("⋮", 24, pal.btnFg, true);
        more.setPadding(dp(12), dp(4), dp(12), dp(4));
        more.setOnClickListener(v -> showMenu(more));
        top.addView(more);
        header.addView(top);

        status = text("", 12.5f, pal.btnFg, false);
        status.setAlpha(0.9f);
        status.setPadding(dp(2), dp(6), dp(8), 0);
        header.addView(status);
        root.addView(header);

        // Добавление канала
        LinearLayout add = new LinearLayout(this);
        add.setGravity(Gravity.CENTER_VERTICAL);
        add.setPadding(dp(12), dp(12), dp(12), dp(4));
        input = new EditText(this);
        input.setHint("@ник, ссылка YouTube, twitch.tv/…, kick.com/…");
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        add.addView(addBtn, lp);
        root.addView(add);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(12), dp(8), dp(12), dp(24));
        scroll.addView(listBox);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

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
            header.setPadding(dp(16), dp(12) + t, dp(8), dp(14));
            v.setPadding(0, 0, 0, b);
            return ins;
        });
        setContentView(root);
    }

    void render() {
        if (listBox == null) return;
        List<Channel> channels = Store.channels(this);
        Map<String, Result> res = Store.results(this);
        listBox.removeAllViews();
        timers.clear();

        List<Channel> live = Store.liveSorted(channels, res);
        long last = Store.lastCheck(this);
        StringBuilder st = new StringBuilder();
        if (Checker.isRunning()) st.append("Проверяю… · ");
        st.append("В эфире: ").append(live.size()).append(" из ").append(channels.size())
                .append(" · каждые ").append(Store.interval(this)).append(" мин.");
        if (last > 0) st.append(" · ").append(Util.hhmm(last));
        if (Bypass.lastUsed(this)) st.append(" · обход блокировок");
        status.setText(st);

        if (channels.isEmpty()) {
            TextView e = text("Добавьте каналы: введите @ник или ссылку на канал YouTube, twitch.tv/ник или kick.com/ник."
                    + "\n\nМожно «Поделиться» ссылкой на канал из приложения YouTube, Twitch или Kick — LiveRadar добавит его сам."
                    + "\n\nСписок из файла — в меню ⋮ → «Импорт из файла».", 14, pal.muted, false);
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
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.leftMargin = dp(8);
            head.addView(cnt, cl);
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

        // Остальные каналы
        List<Channel> rest = new ArrayList<>();
        for (Channel ch : channels) {
            Result r = res.get(ch.key);
            if (r == null || !r.live) rest.add(ch);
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
        TextView hint = text("Нажмите на канал, чтобы открыть его. Долгое нажатие — удалить.", 11.5f, pal.muted, false);
        hint.setPadding(dp(4), dp(16), dp(4), 0);
        listBox.addView(hint);
    }

    View divider(int color) {
        View d = new View(this);
        d.setBackgroundColor(color);
        d.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return d;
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
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(dp(44), dp(44));
        al.rightMargin = dp(10);
        row.addView(av, al);
        loadAvatar(av, r.avatar);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text(Palette.platformShort(ch.platform), 9.5f,
                "kick".equals(ch.platform) ? Color.BLACK : Color.WHITE, true);
        badge.setBackground(round(Palette.platformColor(ch.platform), 20));
        badge.setPadding(dp(6), dp(1), dp(6), dp(1));
        nameRow.addView(badge);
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
        } else {
            col.addView(text(r.checkedAt > 0 ? "не в эфире" : "ещё не проверялся", 12.5f, muted, false));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        row.setOnClickListener(v -> openUrl(r.live && r.url != null ? r.url : ch.pageUrl()));
        row.setOnLongClickListener(v -> {
            dialog().setTitle("Удалить канал?")
                    .setMessage(r.displayName(ch) + "\n" + ch.pageUrl())
                    .setPositiveButton("Удалить", (d, w) -> {
                        Store.remove(this, ch.key);
                        Notifier.cancel(this, ch);
                        render();
                        LiveWidget.updateAll(this);
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            return true;
        });
        return row;
    }

    void loadAvatar(final ImageView iv, final String url) {
        if (url == null) return;
        iv.setTag(url);
        Bitmap c = Avatars.cached(this, url);
        if (c != null) {
            iv.setImageBitmap(c);
            return;
        }
        bg.execute(() -> {
            final Bitmap b = Avatars.load(getApplicationContext(), url);
            if (b != null) ui.post(() -> {
                if (url.equals(iv.getTag())) iv.setImageBitmap(b);
            });
        });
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

    void checkNow() {
        if (Store.channels(this).isEmpty()) {
            toast("Сначала добавьте каналы");
            return;
        }
        status.setText("Проверяю…");
        Checker.checkAsync(this);
    }

    // ---------- добавление ----------
    void addFromInput() {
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
        status.setText("Добавляю…");
        bg.execute(() -> {
            final Store.AddReport rep = Store.addMany(getApplicationContext(), items, replace);
            ui.post(() -> {
                render();
                if (showReport || !rep.invalid.isEmpty() || items.size() > 1) {
                    dialog().setTitle("Добавление каналов").setMessage(rep.summary()).setPositiveButton("OK", null).show();
                } else if (rep.duplicates > 0) {
                    toast("Этот канал уже в списке");
                } else if (!rep.added.isEmpty()) {
                    toast("Добавлен: " + rep.added.get(0).label);
                }
                if (!rep.added.isEmpty() || replace) Checker.checkAsync(this);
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

    // ---------- меню ----------
    void showMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        Menu m = pm.getMenu();
        m.add(0, 1, 1, "Добавить списком…");
        m.add(0, 2, 2, "Импорт из файла…");
        m.add(0, 3, 3, "Экспорт в файл…");
        m.add(0, 4, 4, "Поделиться списком");
        m.add(0, 5, 5, "Интервал проверки: " + Store.interval(this) + " мин.");
        m.add(0, 6, 6, "Сообщать о конце эфира").setCheckable(true).setChecked(Store.notifyEnd(this));
        m.add(0, 7, 7, "Оформление: " + Palette.NAMES[Math.min(Store.theme(this), Palette.NAMES.length - 1)]);
        m.add(0, 8, 8, "Добавить виджет на экран");
        m.add(0, 9, 9, "Работа в фоне…");
        if (BuildConfig.BYPASS) m.add(0, 10, 10, "Обход блокировок…");
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: batchDialog(); break;
                case 2: startImport(); break;
                case 3: startExport(); break;
                case 4: shareList(); break;
                case 5: intervalDialog(); break;
                case 6:
                    Store.setNotifyEnd(this, !Store.notifyEnd(this));
                    toast(Store.notifyEnd(this) ? "Буду сообщать о конце эфира" : "Не буду сообщать о конце эфира");
                    break;
                case 7: themeDialog(); break;
                case 8: pinWidget(); break;
                case 9: backgroundDialog(); break;
                case 10: bypassDialog(); break;
                default: return false;
            }
            return true;
        });
        pm.show();
    }

    void batchDialog() {
        final EditText et = new EditText(this);
        et.setHint("https://www.youtube.com/@nick1\n@nick2\nhttps://www.twitch.tv/nick3\nkick:nick4");
        et.setMinLines(5);
        et.setGravity(Gravity.TOP);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_VARIATION_URI);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog().setTitle("Добавить списком")
                .setMessage("По одной ссылке в строке (можно через пробел или запятую). Всё после # — комментарий.")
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
                    .setMessage("Добавить каналы из файла к текущему списку или заменить список?")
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
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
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

    void intervalDialog() {
        String[] labels = new String[INTERVALS.length];
        int cur = 0;
        for (int i = 0; i < INTERVALS.length; i++) {
            labels[i] = INTERVALS[i] < 60 ? INTERVALS[i] + " мин." : (INTERVALS[i] / 60) + " ч.";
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

    void themeDialog() {
        dialog().setTitle("Оформление")
                .setSingleChoiceItems(Palette.NAMES, Store.theme(this), (d, w) -> {
                    Store.setTheme(this, w);
                    d.dismiss();
                    recreate();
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
                            if (w2 != Bypass.MODE_OFF) checkNow();
                        })
                        .setNegativeButton("Отмена", null).show())
                .setNeutralButton("Свои параметры…", (d, w) -> customBypassDialog())
                .setNegativeButton("Закрыть", null)
                .show();
    }

    void customBypassDialog() {
        final EditText et = new EditText(this);
        et.setText(Bypass.customCmd(this));
        et.setHint("например: -d1 -s1+s -r1+s");
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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
                .setMessage("Android проверяет каналы в фоне не чаще раза в 15 минут, а в режиме экономии энергии — реже."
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
}
