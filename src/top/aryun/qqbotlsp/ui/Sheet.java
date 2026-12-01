package top.aryun.qqbotlsp.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;


/**
 * 自绘底部面板：没有 AlertDialog / PopupWindow / 系统标题栏，纯 Canvas 画圆角、手柄与按钮。
 *
 * 原生的 AlertDialog 在 QQ 里是旧 Material 样式（直角、系统字体、蓝线按钮），
 * 和 Android 17 的圆角浮动面板完全不像，所以这里全部自己画。
 */
public final class Sheet {

    /** 面板里的一个动作。 */
    public interface Action {
        void run();
    }

    private final Context context;
    private final Palette palette;
    private final FrameLayout host;
    private final FrameLayout panelRoot;
    private final SheetBody body;

    private Sheet(Context context, Palette palette, FrameLayout host) {
        this.context = context;
        this.palette = palette;
        this.host = host;
        panelRoot = new FrameLayout(context);
        // 统一标记：返回键 / 打开新面板时能把这层浮层清掉，避免一层层叠着
        panelRoot.setTag("qqbot-overlay");
        panelRoot.setClickable(true);
        panelRoot.setFocusable(true);

        View scrim = new View(context);
        scrim.setBackgroundColor(Palette.alpha(0xFF000000, 0.45f));
        scrim.setOnClickListener(v -> dismiss());
        panelRoot.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        ScrollView scroll = new ScrollView(context);
        scroll.setBackground(new Drawable(context, palette));
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        body = new SheetBody(context, palette);
        scroll.addView(body, new ScrollView.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        sheetLp.leftMargin = Ui.dp(context, 8);
        sheetLp.rightMargin = Ui.dp(context, 8);
        sheetLp.bottomMargin = Ui.dp(context, 8);
        panelRoot.addView(scroll, sheetLp);
        host.addView(panelRoot, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    public static Sheet show(Context context, Palette palette, FrameLayout host,
                             String title, String message) {
        return showOn(context, palette, host, title, message);
    }

    /** 直接挂在指定容器上（不抢 QQ 的悬浮窗）。 */
    public static Sheet showOn(Context context, Palette palette, FrameLayout host,
                               String title, String message) {
        Sheet sheet = new Sheet(context, palette, host);
        sheet.body.title(title);
        if (message != null && !message.isEmpty()) {
            sheet.body.message(message);
        }
        return sheet;
    }

    public Sheet field(String hint, String initial, boolean secret, TextConsumer out) {
        body.field(hint, initial, secret, out);
        return this;
    }

    public Sheet action(String label, Action action) {
        body.action(label, () -> {
            dismiss();
            action.run();
        });
        return this;
    }

    /** 一组按钮：标题 + 列表式选项，点一项即关面板并执行。 */
    public Sheet buttons(String title, String[] labels, java.util.function.IntConsumer onPick) {
        body.title(title == null ? "" : title);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            body.option(labels[i], () -> {
                dismiss();
                onPick.accept(index);
            });
        }
        return this;
    }

    /** 塞进一段任意内容（例如格式化后的 JSON）。 */
    public Sheet content(android.view.View view) {
        body.content(view);
        return this;
    }

    public Sheet cancel(String label) {
        body.cancel(label, this::dismiss);
        return this;
    }

    public interface TextConsumer {
        void accept(SheetInput value);
    }

    public void dismiss() {
        if (panelRoot.getParent() != null) {
            host.removeView(panelRoot);
        }
    }

    /** 面板的输入框，值在字段里持续更新。 */
    public static final class SheetInput {
        private String value = "";

        public String value() {
            return value;
        }
    }

    /** 背景：把圆角、手柄、内容都画在同一层，避免叠加多个 drawable。 */
    private static final class Drawable extends android.graphics.drawable.Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;

        Drawable(Context context, Palette palette) {
            density = context.getResources().getDisplayMetrics().density;
            paint.setColor(palette.surface);
        }

        @Override
        public void draw(Canvas canvas) {
            float r = 28 * density;
            canvas.drawRoundRect(0, 0, getBounds().width(), getBounds().height(),
                    r, r, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.OPAQUE;
        }
    }

    /** 面板内容：标题、正文、输入框、动作按钮，全部自绘。 */
    static final class SheetBody extends LinearLayout {
        private final Context context;
        private final Palette palette;
        private final java.util.ArrayList<SheetInput> inputs = new java.util.ArrayList<>();

        SheetBody(Context context, Palette palette) {
            super(context);
            this.context = context;
            this.palette = palette;
            setOrientation(VERTICAL);
            setPadding(Ui.dp(context, 20), Ui.dp(context, 10),
                    Ui.dp(context, 20), Ui.dp(context, 20));
            View handle = new View(context);
            handle.setBackground(Ui.round(context, palette.line, 2));
            LayoutParams handleLp = new LayoutParams(Ui.dp(context, 38), Ui.dp(context, 4));
            handleLp.gravity = Gravity.CENTER_HORIZONTAL;
            addView(handle, handleLp);
        }

        SheetBody title(String text) {
            android.widget.TextView view = Ui.text(context, text, 20f, palette.text, true);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 16);
            addView(view, lp);
            return this;
        }

        SheetBody message(String text) {
            android.widget.TextView view = Ui.text(context, text, 13f, palette.muted);
            view.setLineSpacing(Ui.dp(context, 2), 1.08f);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 8);
            addView(view, lp);
            return this;
        }

        SheetBody field(String hint, String initial, boolean secret, TextConsumer out) {
            SheetInput state = new SheetInput();
            state.value = initial == null ? "" : initial;
            inputs.add(state);
            android.widget.EditText input = Ui.input(context, palette, hint, secret);
            input.setText(state.value);
            input.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(android.text.Editable s) {
                    state.value = s.toString();
                    if (out != null) {
                        out.accept(state);
                    }
                }
            });
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 12);
            addView(input, lp);
            return this;
        }

        SheetBody option(String label, Runnable run) {
            android.widget.TextView view = Ui.text(context, label, 15f, palette.text, true);
            view.setPadding(Ui.dp(context, 14), Ui.dp(context, 14),
                    Ui.dp(context, 14), Ui.dp(context, 14));
            view.setBackground(Ui.round(context, palette.surface2, 16));
            view.setClickable(true);
            view.setFocusable(true);
            Ui.ripple(view, palette.primary);
            view.setOnClickListener(v -> run.run());
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 8);
            addView(view, lp);
            return this;
        }

        SheetBody content(android.view.View view) {
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 12);
            addView(view, lp);
            return this;
        }

        SheetBody action(String label, Runnable run) {
            android.widget.TextView view = Ui.pill(context, palette, label, true);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 10);
            view.setOnClickListener(v -> run.run());
            addView(view, lp);
            return this;
        }

        SheetBody cancel(String label, Runnable run) {
            android.widget.TextView view = Ui.pill(context, palette, label, false);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(context, 8);
            view.setOnClickListener(v -> run.run());
            addView(view, lp);
            return this;
        }
    }

}
