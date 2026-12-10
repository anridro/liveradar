package io.github.anridro.liveradar;

import android.graphics.Color;

/** Цвета оформления (как темы в расширении). */
public final class Palette {
    public static final String[] NAMES = {"Радар", "Ночь", "Twitch", "Kick", "Океан", "Закат", "Графит",
            "Терминал", "Linux", "Старая бумага", "Стекло", "Аэро", "iOS", "Макинтош"};
    public static final int FONT_DEFAULT = 0, FONT_MONO = 1, FONT_SERIF = 2, FONT_CONDENSED = 3, FONT_LIGHT = 4, FONT_MAC = 5;
    public static final String[] FONT_NAMES = {"Системный", "Моноширинный (терминал)", "С засечками (книга)", "Узкий (Linux)", "Тонкий (iOS)", "Плотный (Макинтош)"};
    public static final int FX_NONE = 0, FX_GLASS = 1, FX_AERO = 2, FX_IOS = 3;
    public static final String[] FX_NAMES = {"Нет", "Стекло", "Аэро", "iOS"};
    /** Прозрачность карточек по умолчанию для эффекта, %. */
    static final int[] FX_OPACITY = {0, 45, 35, 25};
    // panel, accent, island, button[, цвет текста (0 — подобрать), шрифт, эффект]
    static final int[][] PRESETS = {
            {0xFFFFFFFF, 0xFFE0182D, 0xFFFFF4F5, 0xFFE0182D},
            {0xFF16181D, 0xFFFF3B5C, 0xFF2A1D24, 0xFFFF3B5C},
            {0xFFF7F5FC, 0xFF9146FF, 0xFFEFE6FF, 0xFF9146FF},
            {0xFF0F1310, 0xFF53FC18, 0xFF17261A, 0xFF53FC18},
            {0xFFF2F8FC, 0xFF0A84C6, 0xFFE1F1FB, 0xFF0A84C6},
            {0xFFFFFAF3, 0xFFFF6A1A, 0xFFFFF0E2, 0xFFE8457C},
            {0xFF24272E, 0xFFFFB020, 0xFF33302A, 0xFF4C8DFF},
            {0xFF0B0F0B, 0xFF33FF66, 0xFF0F1D12, 0xFF33FF66, 0xFFB6FFC6, FONT_MONO},   // Терминал
            {0xFF2C001E, 0xFFE95420, 0xFF3E0B2C, 0xFFE95420, 0xFFF4EEF1, FONT_CONDENSED}, // Linux (цвета Ubuntu)
            {0xFFF3E8CF, 0xFF8B4A1C, 0xFFE8D7B0, 0xFF7A4A1E, 0xFF3B2A18, FONT_SERIF},  // Старая бумага
            {0xFF1B2233, 0xFF7C5CFF, 0xFF2A2F4A, 0xFF22C3EE, 0xFFF2F4FF, FONT_DEFAULT, FX_GLASS}, // Стекло
            {0xFFDCEBF7, 0xFF2A7FD4, 0xFFE9F3FB, 0xFF3C8FDE, 0, FONT_DEFAULT, FX_AERO},          // Аэро (Windows 7)
            {0xFFF2F2F7, 0xFFFF3B30, 0xFFFFFFFF, 0xFF007AFF, 0, FONT_LIGHT, FX_IOS},           // iOS
            {0xFFE4E4E4, 0xFF3C3CBE, 0xFFFFFFFF, 0xFF4A4A4A, 0xFF000000, FONT_MAC},   // Макинтош (классическая Mac OS)
    };
    public final int effect, opacity;

    public final boolean dark;
    public final int bg, fg, muted, line, card, input, link;
    public final int accent, accentFg, accentSoft;
    public final int island, islandFg, islandMuted, islandLine, islandLink;
    public final int btn, btnFg, btn2, btnOutline, btnGhost, err;
    public final android.graphics.Typeface face;
    public final int font;

    /** Тема из настроек: свои цвета или готовая тема. */
    public static Palette of(android.content.Context c) {
        int[] custom = Store.customColors(c);
        int[] p = custom != null ? custom : PRESETS[Math.max(0, Math.min(PRESETS.length - 1, Store.theme(c)))];
        int[] q = java.util.Arrays.copyOf(p, 7);
        if (p.length < 7) { if (p.length < 5) q[4] = 0; if (p.length < 6) q[5] = FONT_DEFAULT; q[6] = FX_NONE; }
        // свои настройки поверх темы: шрифт, эффект, прозрачность (-1 — как в теме)
        int f = Store.fontFace(c), fx = Store.effect(c), op = Store.opacity(c);
        if (f >= 0) q[5] = f;
        if (fx >= 0) q[6] = fx;
        return new Palette(q, op >= 0 ? op : FX_OPACITY[Math.max(0, Math.min(3, q[6]))]);
    }

    public Palette(int[] p) {
        this(p, p.length > 6 ? FX_OPACITY[Math.max(0, Math.min(3, p[6]))] : 0);
    }

    /** Подложка экрана для эффектов (на неё просвечивают полупрозрачные карточки). */
    public android.graphics.drawable.Drawable backdrop() {
        int[] c;
        if (effect == FX_GLASS) c = new int[]{mix(0xFF10131F, accent, 0.45), 0xFF151A2E, mix(0xFF2B1D48, btn, 0.35)};
        else if (effect == FX_AERO) c = new int[]{0xFF4D9FE8, 0xFFA9D4F5, 0xFFE9F5FD};
        else if (effect == FX_IOS) c = new int[]{0xFFE9E9F2, 0xFFDDE3EF, 0xFFCFD8EA};
        else return new android.graphics.drawable.ColorDrawable(bg);
        return new android.graphics.drawable.GradientDrawable(effect == FX_AERO
                ? android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                : android.graphics.drawable.GradientDrawable.Orientation.TL_BR, c);
    }

    static int alpha(int color, int opacityPct) {
        int a = Math.round(255 * (100 - Math.max(0, Math.min(90, opacityPct))) / 100f);
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public Palette(int idx) {
        this(PRESETS[Math.max(0, Math.min(PRESETS.length - 1, idx))]);
    }

    /** p: фон, островок (акцент), фон островка, кнопки[, текст, шрифт, эффект]; op — прозрачность карточек, %. */
    public Palette(int[] p, int op) {
        int panel = p[0];
        accent = p[1];
        effect = p.length > 6 ? p[6] : FX_NONE;
        opacity = effect == FX_NONE ? 0 : Math.max(0, Math.min(70, op));
        island = alpha(p[2], opacity);
        btn = p[3];
        dark = lum(panel) < 0.2;
        bg = panel;
        fg = p.length > 4 && p[4] != 0 ? p[4] : (dark ? 0xFFE9EAEE : 0xFF1D1F24);
        font = p.length > 5 && p[5] >= 0 && p[5] < FONT_NAMES.length ? p[5] : FONT_DEFAULT;
        face = font == FONT_MONO ? android.graphics.Typeface.MONOSPACE
                : font == FONT_SERIF ? android.graphics.Typeface.SERIF
                : font == FONT_CONDENSED ? android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL)
                : font == FONT_MAC ? android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                : font == FONT_LIGHT ? android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                : android.graphics.Typeface.DEFAULT;
        muted = dark ? 0xFF9AA0AB : 0xFF6B7280;
        line = dark ? mix(panel, 0xFFFFFFFF, 0.12) : mix(panel, 0xFF000000, 0.09);
        card = alpha(dark ? mix(panel, 0xFFFFFFFF, 0.06) : mix(panel, 0xFF000000, 0.035), opacity);
        input = dark ? mix(panel, 0xFFFFFFFF, 0.08) : 0xFFFFFFFF;
        link = dark ? 0xFF7FB4FF : 0xFF0B62C4;
        accentFg = onColor(accent);
        accentSoft = mix(accent, panel, 0.55);
        int islandOpaque = p[2];
        boolean islandDark = lum(islandOpaque) < 0.2;
        islandFg = islandDark ? 0xFFECEEF2 : 0xFF1D1F24;
        islandMuted = islandDark ? 0xFFA7ACB6 : 0xFF5F6570;
        islandLine = mix(islandOpaque, accent, 0.22);
        islandLink = contrast(accent, islandOpaque) >= 3 ? accent : islandFg;
        btnFg = onColor(btn);
        btn2 = mix(btn, accent, 0.5);
        btnOutline = contrast(btn, panel) >= 2.5 ? btn : fg;
        btnGhost = mix(btn, panel, 0.88);
        err = dark ? 0xFFFF8080 : 0xFFB00020;
    }

    static double lum(int c) {
        double[] v = {Color.red(c) / 255.0, Color.green(c) / 255.0, Color.blue(c) / 255.0};
        for (int i = 0; i < 3; i++) v[i] = v[i] <= 0.03928 ? v[i] / 12.92 : Math.pow((v[i] + 0.055) / 1.055, 2.4);
        return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2];
    }

    static double contrast(int a, int b) {
        double x = lum(a), y = lum(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    static int onColor(int c) {
        return contrast(c, 0xFFFFFFFF) >= contrast(c, 0xFF111111) ? 0xFFFFFFFF : 0xFF111111;
    }

    static int mix(int a, int b, double t) {
        return Color.rgb(
                (int) Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    public static int platformColor(String platform) {
        if ("twitch".equals(platform)) return 0xFF9146FF;
        if ("kick".equals(platform)) return 0xFF53FC18;
        return 0xFFE0182D;
    }

    public static String platformShort(String platform) {
        if ("twitch".equals(platform)) return "Twitch";
        if ("kick".equals(platform)) return "Kick";
        return "YT";
    }
}
