package top.aryun.qqbotlsp.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 纯平台控件的小型 UI 工具，不依赖 AndroidX，QQ 进程内也能加载。 */
public final class Ui {

    private Ui() {
    }

    public static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    public static void space(LinearLayout parent, int heightDp) {
        View v = new View(parent.getContext());
        parent.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(parent.getContext(), heightDp)));
    }

    public static GradientDrawable round(Context c, int fill, float radiusDp) {
        return round(c, fill, radiusDp, 0, 0);
    }

    public static GradientDrawable round(Context c, int fill, float radiusDp,
                                         int strokeColor, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) {
            d.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor);
        }
        return d;
    }

    public static GradientDrawable roundTop(Context c, int fill, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        float r = dp(c, radiusDp);
        d.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        return d;
    }

    public static GradientDrawable circle(Context c, int fill, int sizeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        d.setSize(dp(c, sizeDp), dp(c, sizeDp));
        return d;
    }

    public static GradientDrawable backgroundGradient(Context c, Palette p) {
        int second = Palette.blend(p.background, p.primary, p.dark ? 0.12f : 0.065f);
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{p.background, second});
        d.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        return d;
    }

    public static void ripple(View v, int color) {
        android.graphics.drawable.Drawable bg = v.getBackground();
        if (bg == null) {
            return;
        }
        v.setBackground(new RippleDrawable(
                ColorStateList.valueOf(Palette.alpha(color, 0.14f)), bg, null));
    }

    public static TextView text(Context c, CharSequence value, float sizeSp, int color) {
        return text(c, value, sizeSp, color, false);
    }

    public static TextView text(Context c, CharSequence value, float sizeSp, int color,
                                boolean bold) {
        TextView v = new TextView(c);
        v.setText(value);
        v.setTextSize(sizeSp);
        v.setTextColor(color);
        v.setLineSpacing(0f, 1.12f);
        v.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        v.setIncludeFontPadding(false);
        return v;
    }

    public static TextView sectionLabel(Context c, Palette p, String value) {
        TextView v = text(c, value, 11.5f, p.muted, true);
        v.setLetterSpacing(0.14f);
        v.setAllCaps(true);
        return v;
    }

    public static TextView pill(Context c, Palette p, String value, boolean primary) {
        TextView v = text(c, value, 14f, primary ? p.onPrimary : p.text, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(c, 46));
        v.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        v.setBackground(round(c, primary ? p.primary : p.surface2, 23));
        ripple(v, primary ? p.onPrimary : p.primary);
        v.setClickable(true);
        v.setFocusable(true);
        return v;
    }

    public static TextView quietButton(Context c, Palette p, String value) {
        TextView v = text(c, value, 13.5f, p.primary, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(c, 40));
        v.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        v.setBackground(round(c, Color.TRANSPARENT, 20));
        ripple(v, p.primary);
        v.setClickable(true);
        v.setFocusable(true);
        return v;
    }

    public static LinearLayout card(Context c, Palette p) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(c, 20), dp(c, 20), dp(c, 20), dp(c, 20));
        card.setBackground(round(c, p.surface, 26, p.line, 0.8f));
        card.setElevation(dp(c, 1));
        return card;
    }

    public static EditText input(Context c, Palette p, String hint, boolean secret) {
        EditText v = new EditText(c);
        v.setHint(hint);
        v.setTextSize(15f);
        v.setTextColor(p.text);
        v.setHintTextColor(Palette.blend(p.muted, p.surface, 0.2f));
        v.setSingleLine(true);
        v.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        v.setBackground(round(c, p.surface2, 16, p.line, 0.6f));
        v.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        v.setInputType(secret
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT);
        v.setSelectAllOnFocus(false);
        return v;
    }

    public static EditText multilineInput(Context c, Palette p, String hint, int lines) {
        EditText v = input(c, p, hint, false);
        v.setSingleLine(false);
        v.setMinLines(lines);
        v.setMaxLines(lines + 2);
        v.setGravity(Gravity.TOP | Gravity.START);
        v.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        v.setImeOptions(EditorInfo.IME_ACTION_NONE);
        return v;
    }

    public static void divider(Context c, Palette p, LinearLayout parent) {
        View line = new View(c);
        line.setBackgroundColor(p.line);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        lp.topMargin = dp(c, 16);
        lp.bottomMargin = dp(c, 16);
        parent.addView(line, lp);
    }

    public static void edgeToEdge(Activity activity, Palette p) {
        Window window = activity.getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            // 必须先拿到 DecorView：PhoneWindow.getInsetsController() 在 DecorView
            // 还没创建时会直接 NPE（Android 16 上实测）。
            View decor = window.getDecorView();
            WindowInsetsController controller = decor == null
                    ? null : decor.getWindowInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(p.dark ? 0 : mask, mask);
            } else {
                int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
                if (!p.dark) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                            | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                window.getDecorView().setSystemUiVisibility(flags);
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!p.dark) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            window.getDecorView().setSystemUiVisibility(flags);
        }
    }

    /** 保留调用方已有 padding，把系统栏和刘海额外加进去。 */
    public static void applyInsets(View view, final boolean includeBottom) {
        final int left = view.getPaddingLeft();
        final int top = view.getPaddingTop();
        final int right = view.getPaddingRight();
        final int bottom = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int l = 0, t = 0, r = 0, b = 0;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    l = bars.left;
                    t = bars.top;
                    r = bars.right;
                    b = bars.bottom;
                } else {
                    l = insets.getSystemWindowInsetLeft();
                    t = insets.getSystemWindowInsetTop();
                    r = insets.getSystemWindowInsetRight();
                    b = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(left + l, top + t, right + r,
                        bottom + (includeBottom ? b : 0));
                return insets;
            }
        });
        view.requestApplyInsets();
    }

    public static int statusBarHeight(Context c) {
        int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) {
            return c.getResources().getDimensionPixelSize(id);
        }
        return dp(c, 24);
    }
}
