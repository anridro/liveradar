package io.github.anridro.liveradar;

import android.graphics.Color;

/** Цвета оформления (как темы в расширении). */
public final class Palette {
    public static final String[] NAMES = {"Радар", "Ночь", "Twitch", "Kick", "Океан", "Закат", "Графит"};
    // panel, accent, island, button
    static final int[][] PRESETS = {
            {0xFFFFFFFF, 0xFFE0182D, 0xFFFFF4F5, 0xFFE0182D},
            {0xFF16181D, 0xFFFF3B5C, 0xFF2A1D24, 0xFFFF3B5C},
            {0xFFF7F5FC, 0xFF9146FF, 0xFFEFE6FF, 0xFF9146FF},
            {0xFF0F1310, 0xFF53FC18, 0xFF17261A, 0xFF53FC18},
            {0xFFF2F8FC, 0xFF0A84C6, 0xFFE1F1FB, 0xFF0A84C6},
            {0xFFFFFAF3, 0xFFFF6A1A, 0xFFFFF0E2, 0xFFE8457C},
            {0xFF24272E, 0xFFFFB020, 0xFF33302A, 0xFF4C8DFF},
    };

    public final boolean dark;
    public final int bg, fg, muted, line, card, input, link;
    public final int accent, accentFg, accentSoft;
    public final int island, islandFg, islandMuted, islandLine, islandLink;
    public final int btn, btnFg, btn2, btnOutline, btnGhost, err;

    /** Тема из настроек: свои цвета или готовая тема. */
    public static Palette of(android.content.Context c) {
        int[] custom = Store.customColors(c);
        return new Palette(custom != null ? custom : PRESETS[Math.max(0, Math.min(PRESETS.length - 1, Store.theme(c)))]);
    }

    public Palette(int idx) {
        this(PRESETS[Math.max(0, Math.min(PRESETS.length - 1, idx))]);
    }

    /** p: фон, островок (акцент), фон островка, кнопки. */
    public Palette(int[] p) {
        int panel = p[0];
        accent = p[1];
        island = p[2];
        btn = p[3];
        dark = lum(panel) < 0.2;
        bg = panel;
        fg = dark ? 0xFFE9EAEE : 0xFF1D1F24;
        muted = dark ? 0xFF9AA0AB : 0xFF6B7280;
        line = dark ? mix(panel, 0xFFFFFFFF, 0.12) : mix(panel, 0xFF000000, 0.09);
        card = dark ? mix(panel, 0xFFFFFFFF, 0.06) : mix(panel, 0xFF000000, 0.035);
        input = dark ? mix(panel, 0xFFFFFFFF, 0.08) : 0xFFFFFFFF;
        link = dark ? 0xFF7FB4FF : 0xFF0B62C4;
        accentFg = onColor(accent);
        accentSoft = mix(accent, panel, 0.55);
        boolean islandDark = lum(island) < 0.2;
        islandFg = islandDark ? 0xFFECEEF2 : 0xFF1D1F24;
        islandMuted = islandDark ? 0xFFA7ACB6 : 0xFF5F6570;
        islandLine = mix(island, accent, 0.22);
        islandLink = contrast(accent, island) >= 3 ? accent : islandFg;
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
