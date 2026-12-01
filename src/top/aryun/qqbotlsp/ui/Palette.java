package top.aryun.qqbotlsp.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;

/**
 * 原生 Android 17 观感：跟随系统深浅色，API 31+ 取 Material You 动态主色，
 * 其余颜色全部由主色和中性色推导。没有一张图片资源，QQ 进程里也能直接用。
 */
public final class Palette {

    public final boolean dark;
    public final int background;
    public final int surface;
    public final int surface2;
    public final int text;
    public final int muted;
    public final int line;
    public final int primary;
    public final int onPrimary;
    public final int primaryContainer;
    public final int onPrimaryContainer;
    public final int success;
    public final int warning;
    public final int danger;

    private Palette(boolean dark, int background, int surface, int surface2, int text,
                    int muted, int line, int primary, int onPrimary, int primaryContainer,
                    int onPrimaryContainer, int success, int warning, int danger) {
        this.dark = dark;
        this.background = background;
        this.surface = surface;
        this.surface2 = surface2;
        this.text = text;
        this.muted = muted;
        this.line = line;
        this.primary = primary;
        this.onPrimary = onPrimary;
        this.primaryContainer = primaryContainer;
        this.onPrimaryContainer = onPrimaryContainer;
        this.success = success;
        this.warning = warning;
        this.danger = danger;
    }

    public static Palette of(Context context) {
        boolean dark = isDark(context);
        int accent = frameworkColor(context, dark
                ? android.R.color.system_accent1_300
                : android.R.color.system_accent1_600, dark ? 0xFFA8C7FA : 0xFF0B57D0);

        if (dark) {
            return new Palette(true,
                    0xFF0D0F14, 0xFF161920, 0xFF20242D,
                    0xFFF4F5F7, 0xFF9AA1AD, 0xFF2A2F3A,
                    accent, readableOn(accent),
                    blend(accent, 0xFF000000, 0.72f),
                    blend(accent, 0xFFFFFFFF, 0.82f),
                    0xFF6DD58C, 0xFFFFB95C, 0xFFFFB4AB);
        }
        return new Palette(false,
                0xFFF5F7FB, 0xFFFFFFFF, 0xFFEEF1F7,
                0xFF111318, 0xFF626873, 0xFFE1E5ED,
                accent, readableOn(accent),
                blend(accent, 0xFFFFFFFF, 0.88f),
                blend(accent, 0xFF000000, 0.58f),
                0xFF137333, 0xFFA15C00, 0xFFBA1A1A);
    }

    public static boolean isDark(Context context) {
        int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private static int frameworkColor(Context context, int resId, int fallback) {
        try {
            return context.getResources().getColor(resId, context.getTheme());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static int blend(int from, int to, float amount) {
        float f = Math.max(0f, Math.min(1f, amount));
        int a = (int) (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f);
        int r = (int) (Color.red(from) + (Color.red(to) - Color.red(from)) * f);
        int g = (int) (Color.green(from) + (Color.green(to) - Color.green(from)) * f);
        int b = (int) (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f);
        return Color.argb(a, r, g, b);
    }

    public static int alpha(int color, float alpha) {
        return Color.argb((int) (255 * Math.max(0f, Math.min(1f, alpha))),
                Color.red(color), Color.green(color), Color.blue(color));
    }

    public static int readableOn(int color) {
        double luminance = (0.2126 * linear(Color.red(color))
                + 0.7152 * linear(Color.green(color))
                + 0.0722 * linear(Color.blue(color)));
        return luminance > 0.42 ? 0xFF101318 : 0xFFFFFFFF;
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
